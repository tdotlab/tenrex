#!/bin/bash
# Builds a Tenrex for an emulator, on a GitHub runner (checks/tools.sh first).
#   build.sh x86_64 OUT.apk     Intel throughout: Termux's own bootstrap (ours are ARM only) and OpenAI's
#                               Linux build of the same Codex version, which is static and runs on Android
#   build.sh arm OUT.apk        what a 32-bit phone gets: our bootstrap and our Codex. With ABI=x86 the
#                               app's own small native library is Intel and the rest stays ARM
# SRC=<another checkout> builds that one's app over the same Linux side.
set -euo pipefail
arch=$1
out=$(realpath -m "$2")
here=$(cd "$(dirname "$0")/.." && pwd)
SRC=$(cd "${SRC:-$here}" && pwd)
set -a; . "$SRC/ci/apk.env"; set +a
PKG=$(sed -n 's/^PKG=//p' "$here/build-app.sh")
WORK=${WORK:-$PWD/work}
mkdir -p "$WORK/payload"
cd "$WORK"
get() { # URL FILE SHA256
    [ -f "$2" ] || curl -fsSL --retry 4 -o "$2" "$1"
    echo "$3  $2" | sha256sum -c
}
releases=https://github.com/tdotlab/codex-logged-in-armv7/releases/download
boot=$WORK/bootstrap-$arch.zip
if [ "$arch" = x86_64 ]; then
    get https://github.com/termux/termux-packages/releases/download/bootstrap-2026.02.12-r1%2Bapt.android-7/bootstrap-x86_64.zip \
        official.zip b7fd0f2e3a4de534be3144f9f91acc768630fc463eaf134ab2e64c545e834f7a
    [ -f "$boot" ] || { python3 "$here/rename-bootstrap.py" official.zip "$boot" com.termux "$PKG"
        python3 "$here/fix-bootstrap.py" "$boot" "/data/data/$PKG/files/usr" x86_64; }
    if [ ! -f payload/codex-x86_64 ]; then
        curl -fsSL --retry 4 "https://github.com/openai/codex/releases/download/$CODEX_AARCH64_SOURCE/codex-x86_64-unknown-linux-musl.tar.gz" | tar xz
        mv codex-x86_64-unknown-linux-musl payload/codex-x86_64
    fi
else
    [ -f "$boot" ] || { curl -fsSL --retry 4 -o "$boot" "$releases/$BOOTSTRAP_TAG/bootstrap-arm.zip"
        python3 "$here/fix-bootstrap.py" "$boot" "/data/data/$PKG/files/usr" arm $DROP_PACKAGES; }
    if [ ! -f payload/codex-armv7 ]; then
        curl -fsSL --retry 4 -o payload/codex-armv7 "$releases/$CODEX_ARMV7_TAG/codex"
        python3 "$here/frontend/prefix/libexec/cdxlab/retarget.py" payload/codex-armv7
    fi
fi
chmod 755 payload/codex-*

export ARCH=$arch WORK BOOTSTRAP=$boot FRONT=$SRC/frontend PAYLOAD=$WORK/payload LAB_VERSION
script=$SRC/build-app.sh
if ! grep -q '^WORK=' "$script"; then
    # 0.7 and earlier only knew the build container's paths, and ARM.
    sed -E "s#^cd /home/builder\$#cd $WORK#; s#^export ANDROID_HOME=.*#true#; s#^BOOTSTRAP=.*#BOOTSTRAP=$boot#
        s#^(FRONT|PAYLOAD)=.*#true#; s#^    aarch64\) ABI=.*#    x86_64) ABI=x86_64 ;;#
        s#case .ARCH in aarch64\) CARCH.*#CARCH=x86_64#" "$script" > old-build-app.sh
    script=$PWD/old-build-app.sh
fi
bash "$script"
cp termux-app/app/build/outputs/apk/debug/*_"${ABI:-$([ "$arch" = arm ] && echo armeabi-v7a || echo x86_64)}".apk "$out"
ls -l "$out"
