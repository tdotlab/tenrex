#!/bin/bash
# start-prefix.sh APK BOOTSTRAP.zip ARCH: does what a first launch does with an APK's files, in
# Termux's own docker image under QEMU, then starts what the app needs: Codex (also over the
# protocol the chat uses), apt and sshd. Then it takes the prefix's OpenSSL away, as Termux's
# move to a new one does, and starts Codex again. No sign-in, no model, no Android app.
# OFFLINE=1 skips the one step that downloads (a package with apt).
# Needs docker, unzip, python3 and qemu-user-static with its binfmt handler registered.
set -euo pipefail
apk=${1:?} bootstrap=${2:?}
case ${3:?} in aarch64) platform=linux/arm64 ;; arm) platform=linux/arm ;; *) exit 1 ;; esac
image=${IMAGE:-termux/termux-docker:$3}
PKG=$(sed -n 's/^PKG=//p' "$(dirname "$0")/../build-app.sh")
APP=/data/data/$PKG
P=$APP/files/usr
work=$(mktemp -d)
name=tenrex-start-$$
trap 'docker rm -f $name >/dev/null 2>&1 || true; rm -rf "$work"' EXIT

mkdir -p "$work/files/usr" "$work/files/home" "$work/cache" "$work/apk"
unzip -q "$bootstrap" -d "$work/files/usr"
unzip -q "$apk" 'assets/cdxlab/*' -d "$work/apk"
python3 - "$work/files/usr" "$work/apk/assets/cdxlab" <<'PY'
import os, shutil, sys
usr, assets = sys.argv[1:]
# The app's own installer: these are programs, SYMLINKS.txt is "target<-link".
for top in ("bin", "libexec", "lib/apt/methods", "lib/apt/apt-helper"):
    top = os.path.join(usr, top)
    for d, _, fs in os.walk(top) if os.path.isdir(top) else [(os.path.dirname(top), 0, [os.path.basename(top)])]:
        for f in fs:
            if os.path.exists(os.path.join(d, f)):
                os.chmod(os.path.join(d, f), 0o700)
for line in open(os.path.join(usr, "SYMLINKS.txt"), encoding="utf-8"):
    target, link = line.rstrip("\n").split("\u2190")
    link = os.path.join(usr, link)
    os.makedirs(os.path.dirname(link), exist_ok=True)
    os.symlink(target, link)
os.remove(os.path.join(usr, "SYMLINKS.txt"))
# CodexOverlay.
for line in open(os.path.join(assets, "overlay.txt")):
    mode, _, rel = line.rstrip("\n").split(" ", 2)
    dest = os.path.join(usr, rel)
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    shutil.copyfile(os.path.join(assets, "prefix", rel), dest)
    os.chmod(dest, int(mode, 8))
PY

docker run -d --name "$name" --platform "$platform" --security-opt seccomp=unconfined --user 0 \
    --entrypoint /data/data/com.termux/files/usr/bin/sleep "$image" 3000 >/dev/null
docker exec "$name" /data/data/com.termux/files/usr/bin/mkdir -p "$APP"
tar -C "$work" --owner=1000 --group=1000 -cf - files cache | docker cp - "$name:$APP"
docker exec "$name" /data/data/com.termux/files/usr/bin/chown 1000:1000 "$APP"

app() { # as the app: its user and its environment. Not with env, which needs the OpenSSL that goes.
    local v=() e
    for e in PREFIX="$P" HOME="$APP/files/home" PATH="$P/bin" TMPDIR="$P/tmp" LANG=en_US.UTF-8 TERM=xterm-256color \
        ANDROID_ROOT=/system ANDROID_DATA=/data TERMUX__PREFIX="$P" TERMUX__ROOTFS="$APP/files" \
        TERMUX_APP__DATA_DIR="$APP" LD_PRELOAD="$P/lib/libtermux-exec-ld-preload.so"; do v+=(-e "$e"); done
    docker exec -i --user 1000:1000 -w "$APP/files/home" "${v[@]}" "$name" "$P/bin/bash" -c "$1"
}
codex='
    codex --version || exit 1
    coproc SERVER { codex app-server 2>/dev/null; }
    echo "{\"id\":1,\"method\":\"initialize\",\"params\":{\"clientInfo\":{\"name\":\"start\",\"version\":\"0\"}}}" >&${SERVER[1]}
    echo "{\"method\":\"initialized\"}" >&${SERVER[1]}
    echo "{\"id\":2,\"method\":\"thread/start\",\"params\":{}}" >&${SERVER[1]}
    while read -rt 60 -u ${SERVER[0]} line; do
        case $line in *\"id\":2,\"result\"*) echo "the app-server starts a chat"; kill $SERVER_PID; exit 0 ;; esac
    done
    echo "no answer from the app-server"; exit 1'

echo "== second stage"
app "bash $P/etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh" >"$work/stage.log" 2>&1 ||
    { cat "$work/stage.log"; exit 1; }
grep -c "package postinst" "$work/stage.log" | sed 's/$/ packages configured/'
# The image has no getprop, which a phone does.
if grep -v getprop "$work/stage.log" | grep -E "unary operator|not found|CANNOT LINK"; then exit 1; fi
echo "== the app's own steps"
app "sh $P/libexec/cdxlab/fix-prefix.sh; ls $P/var/cache/cdxlab/debs/*.deb 2>/dev/null | xargs -r dpkg --install --skip-same-version --refuse-downgrade"
echo "== codex"
app "$codex"
echo "== apt"
app 'apt-get check && dpkg --audit'
if [ -z "${OFFLINE:-}" ]; then # from Termux's repository, through the hook that renames it
    app 'apt-get update -qq && apt-get install -y -qq tree && tree --version && ! grep -c com.termux $PREFIX/bin/tree'
fi
echo "== sshd"
app 'ls $PREFIX/etc/ssh/ssh_host_*_key && sshd -t && sshd -T | grep -ix "port 8023"'
echo "== codex after an OpenSSL upgrade"
docker exec --user 1000:1000 "$name" "$P/bin/bash" -c "rm -f $P/lib/libssl.so* $P/lib/libcrypto.so*"
app "$codex"
echo "== ok"
