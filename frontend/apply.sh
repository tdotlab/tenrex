#!/bin/bash
# Turns a clean termux-app checkout into Tenrex's source, before the package rename.
#   apply.sh FRONTEND TERMUX_APP
set -euo pipefail
front=$(cd "$1" && pwd)
cd "$2"
python3 "$front/patch-termux.py" .
python3 "$front/patch-manifest.py" app/src/main/AndroidManifest.xml
cp -r "$front/java/." app/src/main/java/
cp -r "$front/res/." app/src/main/res/
