#!/bin/bash
# Host side (Git Bash). Builds the arm64 APK, then the 32-bit ARM one, and copies each
# APK and bootstrap into this folder, replacing the previous file of the same name.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })
NAME=cdxlab-builder

fetch() { # arch abi label
    ARCH=$1 bash "$HERE/run-app.sh"
    apk=$(docker exec "$NAME" bash -c "ls /home/builder/termux-app/app/build/outputs/apk/debug/*$2.apk")
    docker cp "$NAME:$apk" "$HERE/codexlab-$3-debug.apk"
    docker cp "$NAME:/home/builder/termux-packages/bootstrap-$1.zip" "$HERE/bootstrap-$1.zip"
    (cd "$HERE" && sha256sum "codexlab-$3-debug.apk" "bootstrap-$1.zip")
}

# Attach to a compile that is already running, then run once more so that anything added
# to the package list since it started gets built (finished packages are skipped).
ARCH=aarch64 bash "$HERE/run.sh"
ARCH=aarch64 bash "$HERE/run.sh"
fetch aarch64 arm64-v8a arm64

# The two architectures share one prefix. Clear it, and the build scraps for disk space.
docker exec "$NAME" rm -rf /home/builder/.termux-build /data/data/com.cdxlab \
    /data/data/.built-packages /data/TERMUX_ARCH
ARCH=arm bash "$HERE/run.sh"
fetch arm armeabi-v7a armv7
echo "both APKs built"
