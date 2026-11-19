FROM m.daocloud.io/docker.io/library/debian:trixie-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl default-jre-headless gh python3 unzip \
    && rm -rf /var/lib/apt/lists/*

RUN curl --proto '=https' --fail --silent --show-error --max-time 180 \
        https://dl.google.com/android/repository/build-tools_r35_linux.zip -o /tmp/build-tools.zip \
    && echo '2cfaa0bbb2336e9ec18ed3ecea84fa2e2af607bc  /tmp/build-tools.zip' | sha1sum -c - \
    && unzip -q /tmp/build-tools.zip -d /tmp/android \
    && tools="$(find /tmp/android -name aapt2 -printf '%h' -quit)" \
    && install -d /opt/android/lib /opt/android/lib64 \
    && install -m 755 "$tools/aapt2" "$tools/zipalign" /opt/android/ \
    && install -m 644 "$tools/lib64/libc++.so" /opt/android/lib64/ \
    && install -m 644 "$tools/lib/apksigner.jar" /opt/android/lib/ \
    && rm -rf /tmp/build-tools.zip /tmp/android

WORKDIR /opt/ustc-publisher
COPY --chmod=0444 release-worker.py update_cert_*.pem ./
COPY --chown=1000:1000 lib/ lib/
ENV HOME=/tmp GH_CONFIG_DIR=/run/ustc-publisher/gh GH_PROMPT_DISABLED=1 PYTHONUNBUFFERED=1 LD_LIBRARY_PATH=/opt/android/lib64
USER 1000:1000
ENTRYPOINT ["python3", "/opt/ustc-publisher/release-worker.py"]
CMD ["--config", "/run/ustc-publisher/config.json", "--interval", "120"]
