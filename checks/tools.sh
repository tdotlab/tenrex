#!/bin/bash
# The SDK pieces termux-app wants, on a GitHub runner (which has the SDK itself and its licences).
#   tools.sh [extra sdkmanager package...]
set -euo pipefail
mgr=$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager
"$mgr" --install "platforms;android-36" "build-tools;36.0.0" "ndk;29.0.14206865" "$@" >/dev/null
echo "JAVA_HOME=$JAVA_HOME_21_X64" >> "$GITHUB_ENV"
mkdir -p work
