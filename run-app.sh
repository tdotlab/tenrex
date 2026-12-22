#!/bin/bash
# Host side (Git Bash). Builds the APK for ARCH (aarch64 or arm) in the existing builder
# container. With OUT=name.apk, copies the result here; an existing file is never replaced.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })
NAME=cdxlab-builder
ARCH=${ARCH:-aarch64}
case $ARCH in aarch64) ABI=arm64-v8a; CARCH=aarch64 ;; arm) ABI=armeabi-v7a; CARCH=armv7 ;;
    *) echo "unsupported ARCH $ARCH" >&2; exit 1 ;; esac
OUT=${OUT:-}
if [ -n "$OUT" ] && [ -e "$HERE/$OUT" ]; then
    echo "$OUT exists; pick another name" >&2
    exit 1
fi

docker start "$NAME" >/dev/null
if docker exec "$NAME" pgrep -f "[b]uild-app.sh" >/dev/null; then
    echo "app build already running"
else
    docker cp "$HERE/build-app.sh" "$NAME:/home/builder/build-app.sh"
    # The front end and this architecture's Codex binaries.
    docker exec "$NAME" rm -rf /home/builder/cdxlab-frontend /home/builder/cdxlab-payload
    docker cp "$HERE/frontend" "$NAME:/home/builder/cdxlab-frontend"
    docker exec "$NAME" mkdir -p /home/builder/cdxlab-payload
    docker cp "$HERE/payload/codex-$CARCH" "$NAME:/home/builder/cdxlab-payload/codex-$CARCH"
    # Optional: without it Codex falls back to direct tools (patch 07 of the armv7 build).
    if [ -f "$HERE/payload/codex-code-mode-host-$CARCH" ]; then
        docker cp "$HERE/payload/codex-code-mode-host-$CARCH" "$NAME:/home/builder/cdxlab-payload/"
    fi
    # Libraries for the prefix's lib folder (ci/bundle-openssl.py: the 64-bit Codex's OpenSSL).
    if [ -d "$HERE/payload/lib-$CARCH" ]; then
        docker cp "$HERE/payload/lib-$CARCH" "$NAME:/home/builder/cdxlab-payload/lib"
    fi
    # Termux packages the bootstrap lacks (fetch-debs.py), installed with dpkg on first launch.
    [ -d "$HERE/payload/debs-$ARCH" ] || { echo "payload/debs-$ARCH missing: run fetch-debs.py $ARCH" >&2; exit 1; }
    docker cp "$HERE/payload/debs-$ARCH" "$NAME:/home/builder/cdxlab-payload/debs"
    docker exec -u 0 "$NAME" chown -R builder:builder /home/builder/cdxlab-frontend \
        /home/builder/cdxlab-payload /home/builder/build-app.sh
    # Detached, so the build keeps going if this shell or session ends.
    docker exec "$NAME" rm -f /home/builder/app.exit
    docker exec -d -e ARCH="$ARCH" -e LAB_VERSION="${LAB_VERSION:-0.8.0}" "$NAME" bash -c '
        bash /home/builder/build-app.sh > /home/builder/app.log 2>&1
        echo $? > /home/builder/app.exit'
fi
# Waiting here is only for the notification; stopping it leaves the build running.
docker exec "$NAME" bash -c '
    while [ ! -f /home/builder/app.exit ]; do sleep 15; done
    tail -n 40 /home/builder/app.log
    exit "$(cat /home/builder/app.exit)"'
if [ -n "$OUT" ]; then
    apk=$(docker exec "$NAME" bash -c "ls /home/builder/termux-app/app/build/outputs/apk/debug/*$ABI.apk")
    docker cp "$NAME:$apk" "$HERE/$OUT"
    (cd "$HERE" && sha256sum "$OUT" && ls -l "$OUT")
fi
