#!/usr/bin/env bash
# Publishes the current version as an in-app update (docs/modules/app-update.md):
#   1. builds the release APK and checks it carries the release signature, not the debug one;
#   2. signs update.json with the manifest key, using the notes in release/releases.json;
#   3. uploads the APK, then swaps update.json in one rename, on the update server.
# Usage: bash scripts/publish-update.sh [--dry-run]    (--dry-run stops after step 2)
set -euo pipefail
cd "$(dirname "$0")/.."

SSH_HOST="${UPDATE_SSH_HOST:-bingzi@frp-end.com}"
SSH_PORT="${UPDATE_SSH_PORT:-12121}"
REMOTE_DIR="${UPDATE_REMOTE_DIR:-ustc-scheduler-update/site}"
export JAVA_HOME="${JAVA_HOME:-D:/DevTools/jdk-17}"
DRY_RUN=0
[[ "${1:-}" == "--dry-run" ]] && DRY_RUN=1

die() { echo "错误：$*" >&2; exit 1; }
prop() { grep -E "^$2=" "$1" | head -1 | cut -d= -f2- | tr -d '\r'; }
ssh_run() { ssh -o BatchMode=yes -p "$SSH_PORT" "$SSH_HOST" "$@"; }

SDK=$(prop local.properties sdk.dir)
SIGNING=$(prop local.properties releaseSigning)
[[ -n "$SIGNING" && -f "$SIGNING" ]] || die "local.properties 里没有 releaseSigning=，或它指向的文件不存在"
KEY=$(prop "$SIGNING" manifestKey)
[[ -n "$KEY" && -f "$KEY" ]] || die "$SIGNING 里没有 manifestKey=，或私钥文件不存在"
PUBLIC_KEY=$(prop gradle.properties updatePublicKey)
[[ -n "$PUBLIC_KEY" ]] || die "gradle.properties 里没有 updatePublicKey"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
APK=app/build/outputs/apk/release/app-release.apk
OUT=build/update-site
TOOL=tools/update-publisher/build/install/update-publisher/bin/update-publisher

echo "== 构建 release 包"
./gradlew :app:assembleRelease --console=plain -q
badging=$("$BUILD_TOOLS/aapt2" dump badging "$APK" | head -1 | tr -d '\r')
PACKAGE=$(grep -o "name='[^']*'" <<<"$badging" | head -1 | cut -d"'" -f2)
VERSION_CODE=$(grep -o "versionCode='[0-9]*'" <<<"$badging" | cut -d"'" -f2)
VERSION_NAME=$(grep -o "versionName='[^']*'" <<<"$badging" | cut -d"'" -f2)
[[ -n "$PACKAGE" && -n "$VERSION_CODE" && -n "$VERSION_NAME" ]] || die "读不出安装包的包名和版本：$badging"

certs=$("$JAVA_HOME/bin/java" -jar "$BUILD_TOOLS/lib/apksigner.jar" verify --print-certs "$APK" | tr -d '\r') || die "安装包签名校验失败"
grep -q "certificate DN: CN=Android Debug" <<<"$certs" && die "release 包是 debug 签名，检查 releaseSigning 配置"
echo "$certs" | grep -E "certificate DN|certificate SHA-256"

echo "== 生成并签名 update.json（$VERSION_NAME，versionCode $VERSION_CODE）"
./gradlew :tools:update-publisher:installDist --console=plain -q
"$TOOL" package \
    --apk "$APK" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --package "$PACKAGE" \
    --releases release/releases.json --key "$KEY" --public-key "$PUBLIC_KEY" --out "$OUT"

if [[ $DRY_RUN == 1 ]]; then
    echo "== --dry-run：没有上传，生成的文件在 $OUT/"
    exit 0
fi

echo "== 上传到 $SSH_HOST:$REMOTE_DIR"
# Refuse to go backwards: the highest versionCode in the published manifest must be lower.
published=$(ssh_run "cat '$REMOTE_DIR/update.json' 2>/dev/null || true" | grep -o 'versionCode\\": [0-9]*' | grep -o '[0-9]*$' | sort -n | tail -1 || true)
if [[ -n "$published" && "$published" -ge "$VERSION_CODE" ]]; then
    die "服务器上已经是 versionCode $published，不能发布 $VERSION_CODE。先在 app/build.gradle.kts 里提高版本号"
fi
ssh_run "mkdir -p '$REMOTE_DIR/apk'"
scp -o BatchMode=yes -P "$SSH_PORT" "$OUT"/apk/*.apk "$SSH_HOST:$REMOTE_DIR/apk/"
scp -o BatchMode=yes -P "$SSH_PORT" "$OUT/update.json" "$SSH_HOST:$REMOTE_DIR/update.json.new"
# The rename makes the new manifest appear at once; only the three newest APKs are kept.
ssh_run "cd '$REMOTE_DIR' && mv -f update.json.new update.json && ls -1t apk/*.apk | tail -n +4 | xargs -r rm -f && ls -l update.json apk"
echo "== 已发布 $VERSION_NAME，从公网地址核对"
BASE_URL=$(prop gradle.properties updateBaseUrl)
TRUST=$(ls app/src/main/res/raw/update_cert_*.pem | paste -sd, -)
if ! "$TOOL" check --base-url "$BASE_URL" --public-key "$PUBLIC_KEY" --package "$PACKAGE" --trust "$TRUST"; then
    echo "提示：$BASE_URL 现在访问不到，手机也就收不到更新。检查 SakuraFrp 隧道（TCP 直通，本地 127.0.0.1:18443）是否在线。" >&2
fi
