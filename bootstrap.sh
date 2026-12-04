#!/bin/bash
# Runs inside the Termux package builder container as user "builder".
# Builds the bootstrap for the renamed test app, all from source.
# ARCH: aarch64 (default, 64-bit phones such as the S25 Ultra) or arm (32-bit).
set -euo pipefail

PKG=com.cdxlab
ARCH=${ARCH:-aarch64}
# Codex needs openssl and ca-certificates; git and ripgrep are what it reaches for.
# proot-distro gets a normal Linux userland (apt and all) inside the renamed app.
EXTRA=openssl,ca-certificates,git,ripgrep,proot-distro

cd /home/builder/termux-packages
if [ ! -d .git ]; then
    git init -q
    git remote add origin https://github.com/termux/termux-packages
    git fetch -q --depth 1 origin "${TERMUX_PACKAGES_REF:-master}"
    git checkout -q FETCH_HEAD
fi
sed -i "s/^TERMUX_APP__PACKAGE_NAME=\"com\.termux\"$/TERMUX_APP__PACKAGE_NAME=\"$PKG\"/" scripts/properties.sh
grep -q "^TERMUX_APP__PACKAGE_NAME=\"$PKG\"$" scripts/properties.sh
git log -1 --format='termux-packages %H %cs'

# Upstream overlays a writable view of the NDK toolchain with fuse-overlayfs, which
# needs /dev/fuse and CAP_SYS_ADMIN. Copy the toolchain instead (about 2.1 GB).
tc=scripts/build/toolchain/termux_setup_toolchain_30.sh
python3 - "$tc" <<'PY'
import re, sys
path = sys.argv[1]
src = open(path).read()
marker = "# cdxlab: plain copy"
if marker not in src:
    new = (
        '\t' + marker + '\n'
        '\tif [ ! -e "${TERMUX_STANDALONE_TOOLCHAIN}/.cdxlab-copied" ]; then\n'
        '\t\tcp -a "${NDK}/toolchains/llvm/prebuilt/linux-x86_64/." "${TERMUX_STANDALONE_TOOLCHAIN}/"\n'
        '\t\ttouch "${TERMUX_STANDALONE_TOOLCHAIN}/.cdxlab-copied"\n'
        '\tfi\n'
    )
    pattern = r'\tif ! mountpoint -q "\$\{TERMUX_STANDALONE_TOOLCHAIN\}"; then\n\t\tfuse-overlayfs.*?\n\tfi\n'
    src, count = re.subn(pattern, lambda m: new, src, flags=re.S)
    if count != 1:
        sys.exit("overlay block not found; upstream changed " + path)
    open(path, "w").write(src)
PY

# Upstream's list still names bzip2, which is now a subpackage of libbz2.
sed -i 's/^\([[:space:]]*\)PACKAGES+=("bzip2")$/\1PACKAGES+=("libbz2")/' scripts/build-bootstraps.sh
grep -q 'PACKAGES+=("libbz2")' scripts/build-bootstraps.sh

# nano-editor.org stopped answering GitHub's runners (2026-12-04), and its dist/latest/ path
# drops each release when the next one ships. GNU hosts the same tarball; the recipe's
# SHA256 still checks it.
sed -i 's|^TERMUX_PKG_SRCURL="https://nano-editor.org/dist/latest/|TERMUX_PKG_SRCURL="https://ftp.gnu.org/gnu/nano/|' packages/nano/build.sh
grep -q '^TERMUX_PKG_SRCURL="https://ftp.gnu.org/gnu/nano/' packages/nano/build.sh

# termux-tools' configure reads the app paths from the environment and otherwise
# assumes com.termux; upstream never exports them, so a renamed build must.
tools=packages/termux-tools/build.sh
if ! grep -q '# cdxlab: export app paths' "$tools"; then
    sed -i 's/^termux_step_pre_configure() {$/&\n\t# cdxlab: export app paths\n\texport TERMUX_APP_PACKAGE TERMUX_BASE_DIR TERMUX_CACHE_DIR TERMUX_PREFIX TERMUX_ANDROID_HOME/' "$tools"
    rm -f /data/data/.built-packages/termux-tools
fi
grep -q '# cdxlab: export app paths' "$tools"
rm -f "bootstrap-$ARCH.zip"

exec ./scripts/build-bootstraps.sh --architectures "$ARCH" --add "$EXTRA"
