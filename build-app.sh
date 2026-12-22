#!/bin/bash
# Runs inside the builder container as user "builder", after bootstrap.sh.
# Renames termux-app to the test ID, embeds our bootstrap and builds a debug APK for one
# architecture. ARCH: aarch64 (default) or arm.
set -euo pipefail

PKG=com.tenrex
LEAF=${PKG#com.}
NAME="Tenrex"
ARCH=${ARCH:-aarch64}
case $ARCH in
    aarch64) ABI=arm64-v8a ;;
    arm) ABI=armeabi-v7a ;;
    *) echo "unsupported ARCH $ARCH" >&2; exit 1 ;;
esac
BOOTSTRAP=/home/builder/termux-packages/bootstrap-$ARCH.zip
export ANDROID_HOME=$(echo /home/builder/lib/android-sdk-*)
export ANDROID_SDK_ROOT=$ANDROID_HOME

TERMUX_APP_REF=${TERMUX_APP_REF:-8629e632fcb95da272221be327db653fb24befe9}

cd /home/builder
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

# Our own version on top of upstream 0.118.0, so an upgrade shows in app info and versionCode
# keeps rising. LAB_VERSION is major.minor[.patch]: 0.6.1 -> 0.118.0+lab.0.6.1, code 1180601
# (118000 + major*100 + minor until 0.6, so every 0.6.x and later is above those).
LAB_VERSION=${LAB_VERSION:-0.7}
IFS=. read -r v_major v_minor v_patch <<< "$LAB_VERSION"
lab_code=$((1180000 + v_major * 10000 + v_minor * 100 + ${v_patch:-0}))
sed -i -E "s/versionCode 118$/versionCode $lab_code/; s/versionName \"0.118.0\"/versionName \"0.118.0+lab.$LAB_VERSION\"/" app/build.gradle
grep -q "versionCode $lab_code" app/build.gradle

# The chat front end, written against com.termux names and renamed with the rest below.
# It lives in TermuxActivity itself (patch-termux.py): one launcher entry, Chat and Terminal
# tabs. run-app.sh copies frontend/ and payload/ in.
FRONT=/home/builder/cdxlab-frontend
PAYLOAD=/home/builder/cdxlab-payload
cp -r "$FRONT/java/." app/src/main/java/
cp -r "$FRONT/res/." app/src/main/res/   # the Tenrex launcher icon
python3 "$FRONT/patch-termux.py" .
python3 "$FRONT/patch-manifest.py" app/src/main/AndroidManifest.xml
grep -q 'android.permission.RECORD_AUDIO' app/src/main/AndroidManifest.xml
grep -q "fileprovider" app/src/main/AndroidManifest.xml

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

# Embed our bootstrap instead of downloading upstream's com.termux ones. One architecture.
cp "$BOOTSTRAP" "app/src/main/cpp/bootstrap-$ARCH.zip"
sum=$(sha256sum "$BOOTSTRAP" | cut -d' ' -f1)
for other in aarch64 arm i686 x86_64; do
    [ $other = $ARCH ] || sed -i -E "/downloadBootstrap\(\"$other\"/d" app/build.gradle
done
sed -i -E "s/(downloadBootstrap\(\"$ARCH\", )\"[0-9a-f]+\"/\1\"$sum\"/" app/build.gradle
sed -i "s/include 'x86', 'x86_64', 'armeabi-v7a', 'arm64-v8a'/include '$ABI'/; s/universalApk true/universalApk false/" app/build.gradle
sed -i "s/abiFilters 'x86', 'x86_64', 'armeabi-v7a', 'arm64-v8a'/abiFilters '$ABI'/" terminal-emulator/build.gradle

grep -q "$sum" app/build.gradle
grep -q "include '$ABI'$" app/build.gradle
grep -q "$NAME" app/src/main/res/values/strings.xml
if grep -rInP 'com\.termux(?!:termux-am-library|\.am\b|\.termuxam)|"com/termux/|Java_com_termux_' $mods --exclude-dir=build; then
    echo "old package name left behind" >&2
    exit 1
fi

# Codex and the files it needs in the prefix, installed by CodexOverlay on first launch and
# after each update. Added after the rename check: retarget.py names com.termux on purpose.
case $ARCH in aarch64) CARCH=aarch64 ;; arm) CARCH=armv7 ;; esac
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

# The native build does not notice a changed .incbin file and would keep an old bootstrap.
rm -rf app/build app/.cxx
for try in 1 2 3; do
    ./gradlew --no-daemon --console=plain :app:assembleDebug 2>&1 | tee /tmp/gradle.log && break
    # Maven Central turns busy builders away for a while; anything else is a real failure.
    if [ "$try" = 3 ] || ! grep -q "status code 429" /tmp/gradle.log; then exit 1; fi
    sleep 90
done
python3 - app/build/outputs/apk/debug/*"$ABI".apk "lib/$ABI/libtermux-bootstrap.so" "$BOOTSTRAP" <<'PY'
import sys, zipfile
apk, lib, bootstrap = sys.argv[1:]
if open(bootstrap, "rb").read() not in zipfile.ZipFile(apk).read(lib):
    sys.exit("APK does not contain " + bootstrap)
print("bootstrap embedded:", bootstrap)
PY
ls -l app/build/outputs/apk/debug/
