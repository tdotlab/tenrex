#!/bin/bash
# Runs inside the Termux package builder container as user "builder".
# Builds a Termux bootstrap for a renamed app, all from source: every path in it says
# /data/data/$PKG instead of /data/data/com.termux.
# ARCH: aarch64 (default, 64-bit phones) or arm (32-bit).
# TERMUX_PACKAGES_REF: termux-packages commit to build (default: master).
# TREE: the termux-packages checkout (default: the builder's). PATCH_ONLY=1 stops before
# the compile; tests/test_bootstrap.py uses both.
set -euo pipefail

PKG=${PKG:-com.tenrex}
ARCH=${ARCH:-aarch64}
# Codex needs openssl and ca-certificates; git and ripgrep are what it reaches for.
# proot-distro gets a normal Linux userland (apt and all) inside the renamed app.
# openssh is built here, against this bootstrap's own OpenSSL: Termux's repository moves on
# to a newer one, and an sshd from there then lacks its libcrypto.
# python runs the renamed app's apt hook (retarget.py).
EXTRA=openssl,ca-certificates,git,ripgrep,proot-distro,openssh,python

cd "${TREE:-/home/builder/termux-packages}"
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

# build-bootstraps.sh never sets TERMUX_PACKAGE_MANAGER and passes the second stage a
# $package_arch that is local to another function, so both came out empty and no package's
# postinst ran on first launch. It also unpacks every .deb in output/, build dependencies
# included: 175 packages where 96 were asked for or needed, among them a dpkg-perl whose own
# dependency (clang) was missing, which made apt refuse every install.
cat > scripts/cdxlab-closure.py <<'PY'
"""Names the packages among DIR's .debs that PACKAGE... needs, themselves included.

    cdxlab-closure.py DIR ARCH PACKAGE...

Fails when a dependency is in none of the .debs: apt refuses to install anything on top of
such a bootstrap.
"""
import glob, os, re, subprocess, sys


def names(field):
    """[[alternatives], ...] of a Depends or Provides field, versions dropped."""
    groups = [[re.split(r"[\s(:]", alt.strip())[0] for alt in group.split("|")]
              for group in field.replace("\n", " ").split(",") if group.strip()]
    return groups


debs, arch, wanted = sys.argv[1], sys.argv[2], sys.argv[3:]
depends, provides = {}, {}
for deb in sorted(glob.glob(os.path.join(debs, "*.deb"))):
    out = subprocess.run(["dpkg-deb", "-f", deb], check=True, capture_output=True, text=True).stdout
    control = dict(re.findall(r"^([A-Za-z-]+): *((?:.*(?:\n[ \t].*)*))$", out, re.M))
    name = control["Package"]
    if control["Architecture"] not in (arch, "all") or name.endswith("-static"):
        continue
    depends[name] = names(control.get("Pre-Depends", "")) + names(control.get("Depends", ""))
    for group in names(control.get("Provides", "")):
        provides.setdefault(group[0], name)

keep, missing, todo = set(), [], [([p], "asked for") for p in wanted]
while todo:
    group, why = todo.pop()
    found = [n for n in group if n in depends] or [provides[n] for n in group if n in provides]
    if not found:
        missing.append("%s (%s)" % (" | ".join(group), why))
    elif found[0] not in keep:
        keep.add(found[0])
        todo += [(g, "needed by " + found[0]) for g in depends[found[0]]]
if missing:
    sys.exit("no .deb for " + ", ".join(sorted(missing)))
print("\n".join(sorted(keep)))
print("[*] keeping %d of %d packages" % (len(keep), len(depends)), file=sys.stderr)
PY
python3 - scripts/build-bootstraps.sh <<'PY'
import sys
path = sys.argv[1]
src = open(path).read()
if "cdxlab-closure.py" not in src:
    for old, new in (
        ('\tfor deb in *.deb; do\n',
         '\tlocal needed_packages\n'
         '\tneeded_packages="$(python3 "$TERMUX_SCRIPTDIR/scripts/cdxlab-closure.py" . "$package_arch" "${PACKAGES[@]}")" || return $?\n\n'
         '\tfor deb in *.deb; do\n'),
        ('\t\tif [[ "$current_package_name" == *"-static" ]]; then\n',
         '\t\tif [[ $\'\\n\'"$needed_packages"$\'\\n\' != *$\'\\n\'"$current_package_name"$\'\\n\'* ]]; then\n'
         '\t\t\techo "[*] Skipping \'$deb\': nothing in the bootstrap needs it"\n'
         '\t\t\tcontinue\n'
         '\t\tfi\n\n'
         '\t\tif [[ "$current_package_name" == *"-static" ]]; then\n'),
        ('\t\tadd_termux_bootstrap_second_stage_files "$package_arch"\n',
         '\t\tTERMUX_PACKAGE_MANAGER=apt add_termux_bootstrap_second_stage_files "$TERMUX_ARCH"\n'),
    ):
        if src.count(old) != 1:
            sys.exit("expected one %r; upstream changed %s" % (old, path))
        src = src.replace(old, new)
    open(path, "w").write(src)
PY
rm -f "bootstrap-$ARCH.zip"
[ -z "${PATCH_ONLY:-}" ] || exit 0

exec ./scripts/build-bootstraps.sh --architectures "$ARCH" --add "$EXTRA"
