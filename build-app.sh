#!/bin/bash
# Runs inside the builder container as user "builder", after bootstrap.sh.
# Renames termux-app to the test ID, embeds our bootstrap and builds a debug APK for one
# architecture. ARCH: aarch64 (default) or arm.
set -euo pipefail

PKG=com.cdxlab
LEAF=${PKG#com.}
NAME="Codex Lab"
ARCH=${ARCH:-aarch64}
case $ARCH in
    aarch64) ABI=arm64-v8a ;;
    arm) ABI=armeabi-v7a ;;
    *) echo "unsupported ARCH $ARCH" >&2; exit 1 ;;
esac
BOOTSTRAP=/home/builder/termux-packages/bootstrap-$ARCH.zip
export ANDROID_HOME=$(echo /home/builder/lib/android-sdk-*)
export ANDROID_SDK_ROOT=$ANDROID_HOME

cd /home/builder
[ -d termux-app/.git ] || git clone -q --depth 1 https://github.com/termux/termux-app
cd termux-app
git log -1 --format='termux-app %H %cs'
# Reapply the edits from a clean tree each run (ignored build output is kept).
git reset -q --hard
git clean -qfd

mods="app terminal-emulator terminal-view termux-shared"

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

# The native build does not notice a changed .incbin file and would keep an old bootstrap.
rm -rf app/build app/.cxx
./gradlew --no-daemon --console=plain :app:assembleDebug
python3 - app/build/outputs/apk/debug/*"$ABI".apk "lib/$ABI/libtermux-bootstrap.so" "$BOOTSTRAP" <<'PY'
import sys, zipfile
apk, lib, bootstrap = sys.argv[1:]
if open(bootstrap, "rb").read() not in zipfile.ZipFile(apk).read(lib):
    sys.exit("APK does not contain " + bootstrap)
print("bootstrap embedded:", bootstrap)
PY
ls -l app/build/outputs/apk/debug/
