#!/usr/bin/env bash
# Creates (or recreates) the update server container. Runs on the server itself, e.g.
#   scp -P 12121 scripts/update-server/nginx.conf bingzi@frp-end.com:ustc-scheduler-update/nginx.conf
#   ssh -p 12121 bingzi@frp-end.com 'bash -s' < scripts/update-server/setup.sh
# Needs Docker and nginx.conf already copied to $DIR. Published files stay in $DIR/site.
set -euo pipefail

DIR="${UPDATE_DIR:-$HOME/ustc-scheduler-update}"
PORT="${UPDATE_PORT:-18480}"
TLS_PORT="${UPDATE_TLS_PORT:-18443}"
HOST="${UPDATE_HOST:-frp-end.com}"
IMAGE="${UPDATE_IMAGE:-m.daocloud.io/docker.io/library/nginx:1.28-alpine}"
NAME=ustc-scheduler-update

mkdir -p "$DIR/site/apk" "$DIR/tls"
test -f "$DIR/nginx.conf" || { echo "缺少 $DIR/nginx.conf，先用 scp 上传" >&2; exit 1; }

# Our own certificate for the TLS port, made once and kept. The app pins it, so replacing it
# needs an app update first: never delete tls/. Valid 20 years; the key never leaves this host.
if [[ ! -f "$DIR/tls/cert.pem" ]]; then
    (umask 077 && openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 7300 \
        -subj "/CN=$HOST" -addext "subjectAltName=DNS:$HOST" \
        -keyout "$DIR/tls/key.pem" -out "$DIR/tls/cert.pem" 2>/dev/null)
    # key.pem stays 0600; nginx's master process (root in the container) reads it at startup.
    chmod 644 "$DIR/tls/cert.pem"
    echo "已生成 $DIR/tls/cert.pem（把它复制到 app/src/main/res/raw/update_cert_self.pem）"
fi

docker pull "$IMAGE" >/dev/null
docker rm -f "$NAME" >/dev/null 2>&1 || true
# Loopback only: the SakuraFrp client on this host is the sole way in. Read-only root and site.
docker run -d --name "$NAME" --restart unless-stopped \
    -p "127.0.0.1:$PORT:80" -p "127.0.0.1:$TLS_PORT:443" \
    --read-only --tmpfs /var/cache/nginx --tmpfs /run --tmpfs /tmp \
    --memory 64m \
    -v "$DIR/site:/usr/share/nginx/html:ro" \
    -v "$DIR/nginx.conf:/etc/nginx/conf.d/default.conf:ro" \
    -v "$DIR/tls:/etc/nginx/tls:ro" \
    "$IMAGE" >/dev/null

sleep 1
code=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/update.json" || true)
tls=$(curl -s -o /dev/null -w '%{http_code}' --cacert "$DIR/tls/cert.pem" --resolve "$HOST:$TLS_PORT:127.0.0.1" "https://$HOST:$TLS_PORT/update.json" || true)
echo "容器 $NAME 已启动：http://127.0.0.1:$PORT/ 返回 $code，https://127.0.0.1:$TLS_PORT/ 返回 $tls（未发布时是 404）"
