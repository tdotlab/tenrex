#!/bin/bash
# codex-aarch64.sh OUT: puts the 64-bit Codex (codex, codex-code-mode-host) in OUT, checked
# against CODEX_AARCH64_RUN_SHA256. Settings are in ci/apk.env. It comes from the release
# CODEX_AARCH64_TAG of this repository; until that exists, out of the APK that the run
# CODEX_AARCH64_RUN kept as an artifact, which GitHub deletes after 90 days.
# RUN=1 skips the release (.github/workflows/codex-aarch64.yml, which makes it).
set -euo pipefail
out=${1:?where to put them}
. "$(dirname "$0")/apk.env"
mkdir -p "$out"
if [ -z "${RUN:-}" ] && gh release download "$CODEX_AARCH64_TAG" -D "$out" -p codex -p codex-code-mode-host --clobber; then
    echo "from release $CODEX_AARCH64_TAG"
else
    echo "from the APK of run $CODEX_AARCH64_RUN"
    tmp=$(mktemp -d)
    gh run download "$CODEX_AARCH64_RUN" -n tenrex-arm64 -D "$tmp"
    for f in codex codex-code-mode-host; do
        unzip -p "$tmp"/*.apk "assets/cdxlab/prefix/bin/$f" > "$out/$f"
    done
    rm -rf "$tmp"
fi
set -- $CODEX_AARCH64_RUN_SHA256
printf '%s  %s\n' "$1" "$out/codex" "$2" "$out/codex-code-mode-host" | sha256sum -c
