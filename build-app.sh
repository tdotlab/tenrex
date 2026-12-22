#!/bin/bash
# Builds the Tenrex APK: strips termux-app down to its terminal and service (frontend/apply.sh),
# renames it, puts our bootstrap and Codex in and builds a debug APK for one architecture.
#
# Runs inside the builder container as user "builder" (run-app.sh), after bootstrap.sh; or anywhere
# with an Android SDK and NDK, with these set (checks/build.sh does):
#   ARCH        aarch64 (default), arm, or x86_64: the bootstrap's and Codex's
#   ABI         the app's own native code, ARCH's unless given
#   WORK        where termux-app is checked out     BOOTSTRAP  bootstrap-ARCH.zip
#   FRONT       frontend/                           PAYLOAD    codex-CARCH, debs/, lib/
set -euo pipefail

PKG=com.tenrex
LEAF=${PKG#com.}
NAME="Tenrex"
ARCH=${ARCH:-aarch64}
case $ARCH in
    aarch64) ABI=${ABI:-arm64-v8a}; CARCH=aarch64 ;;
    arm) ABI=${ABI:-armeabi-v7a}; CARCH=armv7 ;;
    x86_64) ABI=${ABI:-x86_64}; CARCH=x86_64 ;;   # emulators only
    *) echo "unsupported ARCH $ARCH" >&2; exit 1 ;;
esac
WORK=${WORK:-/home/builder}
BOOTSTRAP=${BOOTSTRAP:-/home/builder/termux-packages/bootstrap-$ARCH.zip}
FRONT=${FRONT:-/home/builder/cdxlab-frontend}
PAYLOAD=${PAYLOAD:-/home/builder/cdxlab-payload}
export ANDROID_HOME=${ANDROID_HOME:-$(echo /home/builder/lib/android-sdk-*)}
export ANDROID_SDK_ROOT=$ANDROID_HOME

TERMUX_APP_REF=${TERMUX_APP_REF:-8629e632fcb95da272221be327db653fb24befe9}

cd "$WORK"
if [ ! -d termux-app/.git ]; then
    git init -q termux-app
    git -C termux-app remote add origin https://github.com/termux/termux-app
fi
cd termux-app
if [ "$(git rev-parse -q --verify HEAD 2>/dev/null)" != "$TERMUX_APP_REF" ]; then
    git fetch -q --depth 1 origin "$TERMUX_APP_REF"
    git checkout -q --force FETCH_HEAD
fi
git log -1 --format='termux-app %H %cs'
# Reapply the edits from a clean tree each run (ignored build output is kept).
git reset -q --hard
git clean -qfd

mods="app terminal-emulator terminal-view termux-shared"

# LAB_VERSION is major.minor[.patch], and the version Android shows. versionCode only ever rises:
# 0.8.0 is 1180800 (118000 + major*100 + minor until 0.6, so every 0.6.x and later is above those).
LAB_VERSION=${LAB_VERSION:-0.8.0}
IFS=. read -r v_major v_minor v_patch <<< "$LAB_VERSION"
lab_code=$((1180000 + v_major * 10000 + v_minor * 100 + ${v_patch:-0}))
sed -i -E "s/versionCode 118$/versionCode $lab_code/; s/versionName \"0.118.0\"/versionName \"$LAB_VERSION\"/" app/build.gradle
grep -q "versionCode $lab_code" app/build.gradle
grep -q "versionName \"$LAB_VERSION\"" app/build.gradle

# The app itself, written against com.termux names and renamed with the rest below.
bash "$FRONT/apply.sh" "$FRONT" .

# com.termux:termux-am-library and its com.termux.am classes are a third-party
# dependency; renaming them would break the build.
grep -rIl -e 'com\.termux' -e 'com/termux' -e 'com_termux' $mods --exclude-dir=build |
    xargs perl -pi -e "
        s/com\\.termux(?!:termux-am-library|\\.am\\b|\\.termuxam)/$PKG/g;
        s/\"com\\/termux\\//\"com\\/$LEAF\\//g;
        s/Java_com_termux_/Java_com_${LEAF}_/g;"
find $mods -type d -path '*/com/termux' -not -path '*/build/*' | while read -r d; do
    mv "$d" "${d%/termux}/$LEAF"
done

sed -i "s/<!ENTITY TERMUX_APP_NAME \"Termux\">/<!ENTITY TERMUX_APP_NAME \"$NAME\">/" \
    app/src/main/res/values/strings.xml termux-shared/src/main/res/values/strings.xml
sed -i "s/manifestPlaceholders.TERMUX_APP_NAME = \"Termux\"/manifestPlaceholders.TERMUX_APP_NAME = \"$NAME\"/" app/build.gradle
sed -i "s/TERMUX_APP_NAME = \"Termux\";/TERMUX_APP_NAME = \"$NAME\";/" \
    termux-shared/src/main/java/com/$LEAF/shared/termux/TermuxConstants.java

# The Linux side is a plain file in the APK, stored and not squeezed again: Setup reads it as a
# stream. Termux links it into a native library, which Android then keeps a second copy of.
assets=app/src/main/assets
mkdir -p $assets
cp "$BOOTSTRAP" $assets/bootstrap.zip
# What it takes up unpacked, in 4 KB blocks, for the free space check.
python3 - "$BOOTSTRAP" > $assets/sizes.properties <<'PY'
import sys, zipfile
print("system=%d" % sum((i.file_size + 4095) // 4096 * 4096 or 4096 for i in zipfile.ZipFile(sys.argv[1]).infolist()))
PY
cat $assets/sizes.properties
sed -i "s/include 'x86', 'x86_64', 'armeabi-v7a', 'arm64-v8a'/include '$ABI'/; s/universalApk true/universalApk false/" app/build.gradle
sed -i "s/abiFilters 'x86', 'x86_64', 'armeabi-v7a', 'arm64-v8a'/abiFilters '$ABI'/" terminal-emulator/build.gradle

grep -q "include '$ABI'$" app/build.gradle
grep -q "$NAME" app/src/main/res/values/strings.xml
if grep -rInP 'com\.termux(?!:termux-am-library|\.am\b|\.termuxam)|"com/termux/|Java_com_termux_' $mods --exclude-dir=build; then
    echo "old package name left behind" >&2
    exit 1
fi

# Codex and the files it needs in the prefix, installed by CodexOverlay on first launch and
# after each update. Added after the rename check: retarget.py names com.termux on purpose.
A=app/src/main/assets/cdxlab
rm -rf "$A"
mkdir -p "$A/prefix/bin"
cp "$PAYLOAD/codex-$CARCH" "$A/prefix/bin/codex"
if [ -f "$PAYLOAD/codex-code-mode-host-$CARCH" ]; then
    cp "$PAYLOAD/codex-code-mode-host-$CARCH" "$A/prefix/bin/codex-code-mode-host"
else
    echo "warning: no codex-code-mode-host for $CARCH; code mode falls back to direct tools"
fi
cp -r "$FRONT/prefix/." "$A/prefix/"
# Python leaves its cache beside retarget.py when a build script imports it. The packager skips
# folders that start with _, so it would be in the list below but not in the APK, and the app
# stops installing at the first file it cannot find.
find "$A/prefix" -name __pycache__ -prune -exec rm -rf {} +
if [ -d "$PAYLOAD/lib" ]; then
    mkdir -p "$A/prefix/lib"
    cp -r "$PAYLOAD/lib/." "$A/prefix/lib/"
fi
# There may be none: a bootstrap that has openssh needs nothing more.
if compgen -G "$PAYLOAD/debs/*.deb" >/dev/null; then
    mkdir -p "$A/prefix/var/cache/cdxlab/debs"
    cp "$PAYLOAD"/debs/*.deb "$A/prefix/var/cache/cdxlab/debs/"
fi
(cd "$A/prefix" && find . -type f | sed 's|^\./||' | sort | while read -r f; do
    case $f in bin/*|libexec/*) mode=755 ;; *) mode=644 ;; esac
    echo "$mode $(stat -c %s "$f") $f"
done) | sort -k2,2n > "$A/overlay.txt"  # small files first: the apt hook and its script never land apart
cat "$A/overlay.txt"

rm -rf app/build app/.cxx
for try in 1 2 3; do
    ./gradlew --no-daemon --console=plain :app:assembleDebug 2>&1 | tee /tmp/gradle.log && break
    # Maven Central turns busy builders away for a while; anything else is a real failure.
    if [ "$try" = 3 ] || ! grep -q "status code 429" /tmp/gradle.log; then exit 1; fi
    sleep 90
done
python3 - app/build/outputs/apk/debug/*"$ABI".apk "$BOOTSTRAP" <<'PY'
import sys, zipfile
apk, bootstrap = sys.argv[1:]
z = zipfile.ZipFile(apk)
info = z.getinfo("assets/bootstrap.zip")
if info.compress_type != zipfile.ZIP_STORED:
    sys.exit("assets/bootstrap.zip is compressed")
if z.read(info) != open(bootstrap, "rb").read():
    sys.exit("APK does not contain " + bootstrap)
print("bootstrap embedded:", bootstrap, info.file_size, "bytes")
PY
ls -l app/build/outputs/apk/debug/
