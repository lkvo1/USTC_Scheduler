#!/usr/bin/env bash
# Run on the release host with the staged dist/, nginx.conf and this script.
set -euo pipefail
stage="$(cd "$(dirname "$0")" && pwd)"
release="$HOME/ustc-scheduler-update"
site="$release/site/web"
container=ustc-scheduler-update
exec 9>"$release/.web-deploy.lock"
flock 9
test -s "$stage/dist/index.html"
test -s "$stage/dist/woke-drive.zip"
test -d "$stage/dist/assets"
test -d "$stage/dist/fonts"
# Only the web location may differ from the live release configuration.
sed -e '/# BEGIN scheduler web/,/# END scheduler web/d' -e '/^[[:space:]]*#/d' "$stage/nginx.conf" > "$stage/base.conf"
sed -e '/# BEGIN scheduler web/,/# END scheduler web/d' -e '/^[[:space:]]*#/d' "$release/nginx.conf" > "$stage/live.conf"
diff -B -Z "$stage/base.conf" "$stage/live.conf" >/dev/null || {
    echo "线上配置还有其他差异，已停止部署。" >&2
    exit 1
}
mkdir -p "$site/assets" "$site/fonts"
install -m 644 "$stage"/dist/assets/* "$site/assets/"
install -m 644 "$stage"/dist/fonts/* "$site/fonts/"
for file in shell.png woke-drive.zip index.html; do
    install -m 644 "$stage/dist/$file" "$site/.$file.next"
    mv -f "$site/.$file.next" "$site/$file"
done
if ! cmp -s "$stage/nginx.conf" "$release/nginx.conf"; then
    cp "$release/nginx.conf" "$stage/previous.conf"
    # Update the existing inode because the running container bind-mounts this file.
    cat "$stage/nginx.conf" > "$release/nginx.conf"
    if ! docker exec "$container" nginx -t || ! docker exec "$container" nginx -s reload; then
        cat "$stage/previous.conf" > "$release/nginx.conf"
        docker exec "$container" nginx -s reload
        exit 1
    fi
fi
curl -fsS --retry 5 --retry-all-errors http://127.0.0.1:18480/web/index.html -o /dev/null
curl -fsS http://127.0.0.1:18480/update.json -o /dev/null
echo "网页版已部署。"
