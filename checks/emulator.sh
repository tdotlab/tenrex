#!/bin/bash
# Starts an emulator on a GitHub runner and waits for it.
#   emulator.sh API [linux]     linux: lets it run an ordinary static Linux program from an app
set -euo pipefail
api=$1
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules >/dev/null
sudo udevadm control --reload-rules && sudo udevadm trigger --name-match=kvm
bin=$ANDROID_HOME/cmdline-tools/latest/bin
image="system-images;android-$api;google_apis;x86_64"
"$bin/sdkmanager" --install "$image" emulator platform-tools >/dev/null
export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$bin/avdmanager" create avd -n walk -k "$image" -d pixel_7 --force >/dev/null
printf 'hw.ramSize=4096\nhw.keyboard=yes\ndisk.dataPartition.size=8G\n' >> "$ANDROID_AVD_HOME/walk.avd/config.ini"
nohup "$ANDROID_HOME/emulator/emulator" -avd walk -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -accel on > emulator.log 2>&1 &
timeout 60 "$ANDROID_HOME/platform-tools/adb" wait-for-device
for _ in $(seq 150); do
    [ "$("$ANDROID_HOME/platform-tools/adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
    sleep 2
done
"$ANDROID_HOME/platform-tools/adb" shell input keyevent 82
echo "$ANDROID_HOME/platform-tools" >> "$GITHUB_PATH"
if [ "${2:-}" = linux ]; then
    # OpenAI's Linux build of Codex makes system calls that Android's filter for apps stops. Android
    # leaves the filter off if SELinux was permissive when it started: so permissive, and start again.
    adb=$ANDROID_HOME/platform-tools/adb
    "$adb" root; sleep 4; "$adb" wait-for-device
    "$adb" shell 'setenforce 0; setprop sys.boot_completed 0; stop; start'
    for _ in $(seq 90); do
        [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
        sleep 2
    done
    sleep 10
    "$adb" shell input keyevent 82
    "$adb" shell getenforce
fi
