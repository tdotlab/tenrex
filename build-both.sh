#!/bin/bash
# Host side (Git Bash). Rebuilds both bootstraps (hours), then both APKs, and copies them
# here as codexlab-$VERSION-<arch>.apk. Existing APKs are never replaced.
# For an APK-only rebuild use run-app.sh directly.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })
NAME=cdxlab-builder
VERSION=${VERSION:?set VERSION, e.g. VERSION=0.2}

fetch() { # arch label
    ARCH=$1 OUT="codexlab-$VERSION-$2.apk" LAB_VERSION=$VERSION bash "$HERE/run-app.sh"
    docker cp "$NAME:/home/builder/termux-packages/bootstrap-$1.zip" "$HERE/bootstrap-$1.zip"
}

# Attach to a compile that is already running, then run once more so that anything added
# to the package list since it started gets built (finished packages are skipped).
ARCH=aarch64 bash "$HERE/run.sh"
ARCH=aarch64 bash "$HERE/run.sh"
fetch aarch64 arm64

# The two architectures share one prefix. Clear it, and the build scraps for disk space.
docker exec "$NAME" rm -rf /home/builder/.termux-build /data/data/com.cdxlab \
    /data/data/.built-packages /data/TERMUX_ARCH
ARCH=arm bash "$HERE/run.sh"
fetch arm armv7
echo "both APKs built"
