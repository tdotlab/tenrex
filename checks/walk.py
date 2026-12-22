#!/usr/bin/env python3
"""Goes through Tenrex on an emulator the way someone new to it would, taking pictures.

    walk.py fresh TENREX.apk            a first install, through everything
    walk.py update OLD.apk TENREX.apk   the old version set up and used, then updated in place

Needs one emulator on adb with model.py running next to it (.github/workflows/walk.yml does both).
TERMINAL=0 leaves the terminal out, SLOW=4 waits four times as long.
"""
import json
import os
import re
import sys
import time

from phone import PKG, adb, app, check, done, expect, key, launch, nodes, seen, sh, shot, tap, type_text, words

SLOW = int(os.environ.get("SLOW", "1"))  # stretches the waits that depend on the phone's speed
TERMUX = re.compile("termux", re.I)
MODEL_LOG = os.environ.get("MODEL_LOG", "model.log")
# Codex is the real one; its model is model.py. There is no sandbox on an emulator either way.
CONFIG = """model = "gpt-6-luna"
model_provider = "practice"
sandbox_mode = "danger-full-access"
approval_policy = "on-request"
[model_providers.practice]
name = "practice"
base_url = "http://127.0.0.1:8399/v1"
wire_api = "responses"
supports_websockets = false
"""


def no_termux(where):
    said = [w for w in words() if TERMUX.search(w)]
    check(not said, "nobody says Termux on %s %s" % (where, said or ""))


def prepare():
    adb("root")
    time.sleep(4)  # adbd restarts, and drops whatever was forwarded before
    adb("wait-for-device")
    adb("reverse", "tcp:8399", "tcp:8399", check=True)
    for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        sh("settings put global %s 0" % s)
    sh("chmod 755 /data/local/tmp")
    sh("settings put global hide_error_dialogs 1")  # a slow emulator's launcher is not our problem
    adb("uninstall", PKG)
    sh("logcat -c; logcat -b crash -c")


def allow():
    """Android's own question about notifications."""
    b = seen(re.compile("^Allow$"), 3)
    if b:
        tap(b)


def configure():
    with open("config.toml", "w") as f:
        f.write(CONFIG)
    adb("push", "config.toml", "/data/local/tmp/config.toml", check=True)
    app("mkdir -p home/.codex; cat /data/local/tmp/config.toml > home/.codex/config.toml")
    check("model_provider = \"practice\"" in app("cat home/.codex/config.toml"), "Codex is pointed at the stand-in model")


def composer():
    for t, d, b, n in nodes():
        if n.get("class") == "android.widget.EditText":
            return b


def keyboard_away():
    if "mInputShown=true" in sh("dumpsys input_method | grep mInputShown"):
        key("BACK")
        time.sleep(1)


def say(text):
    tap(composer())
    type_text(text)
    tap("Send")


def shade():
    sh("cmd statusbar expand-notifications")
    time.sleep(2)


def notes():
    """What Tenrex's notification says."""
    ours = [r for r in sh("dumpsys notification --noredact").split("NotificationRecord(") if "pkg=" + PKG in r]
    return re.findall(r"android\.(?:title|text)=\S+ \((.*?)\)", "\n".join(ours))


def note(want, timeout=20):
    end = time.time() + timeout * SLOW
    while time.time() < end:
        if want in " | ".join(notes()):
            break
        time.sleep(0.5)
    check(want in " | ".join(notes()), "the notification says %r: %s" % (want, notes()))


def unfold():
    """Opens every folded notification, for the buttons on ours."""
    for _ in range(4):
        b = [b for t, d, b, _ in nodes() if d == "Expand"]
        if not b or seen("Quit", 1):
            return
        tap(b[-1])


def ticks():
    out = app("wc -l < home/ticks 2>/dev/null")
    return int(out) if out.isdigit() else 0


def size():
    return tuple(map(int, re.findall(r"\d+", sh("wm size"))[-2:]))


def room():
    """One turn: thinking, two commands, an answer."""
    say("What is taking up room on this phone?")
    time.sleep(1)
    shot("06-working")
    seen(re.compile("Looking at the home folder"), 10 * SLOW)
    expect(re.compile("is nearly empty"), 40 * SLOW)
    time.sleep(2)
    keyboard_away()
    time.sleep(1)
    shot("07-answered")
    print(" | ".join(words())[:800])


def fresh(apk):
    prepare()
    adb("install", "-g", apk, check=True, timeout=300)

    print("\n== a phone with no room")
    free = int(sh("stat -f -c '%a*%S' /data").split("*")[0]) * 4096
    sh("fallocate -l %d /data/local/tmp/fill" % (free - 300_000_000), timeout=300)
    launch()
    allow()
    expect("Not enough free storage", 20)
    shot("01-no-room")
    no_termux("the storage page")
    sh("rm -f /data/local/tmp/fill")
    tap("Try again")

    print("\n== first launch")
    began = time.time()
    time.sleep(1)
    shot("02-setting-up")
    print("notification:", notes())
    no_termux("setup")
    # Says where it is while it waits, and doesn't sit out the clock once setup has given up.
    end = time.time() + 240 * SLOW
    while seen("Menu", 1) is None and time.time() < end:
        now = " | ".join(words())
        print("%4d s " % (time.time() - began), now[:400], flush=True)
        if "Try again" in now:
            print(app("cat usr/var/log/tenrex-setup.log; ls -l usr/bin/bash; usr/bin/bash --version"))
            tap("Show details", 3)
            print(" | ".join(words())[:3000])
            shot("02b-setup-failed")
            break
        time.sleep(5 * SLOW)
    expect("Menu", 5)
    print("setup took %d s here" % (time.time() - began))
    print(app("ls usr/etc/profile.d; tail -3 usr/var/log/tenrex-setup.log; ls -l usr/etc/termux/chosen_mirrors; du -sm usr; du -sm .."))
    expect(re.compile("[Ss]ign in"), 40 * SLOW, "Codex runs and wants an account")
    shot("03-sign-in")
    no_termux("the sign-in page")

    print("\n== a model to talk to")
    configure()
    tap("Menu")
    shot("04-drawer")
    no_termux("the drawer")
    tap("Restart")
    key("BACK")
    if expect("What are we building?", 40 * SLOW) is None:
        done("no chat to go on with")
    time.sleep(1)
    shot("05-empty-chat")
    no_termux("the empty chat")

    print("\n== a turn")
    room()
    no_termux("a chat")
    told = open(MODEL_LOG).read()
    check("pkg install" in told and "This computer is an Android phone" in told, "Codex is told what this computer is")
    tap(re.compile("^Worked for"))
    time.sleep(1)
    shot("08-work-open")
    expect(re.compile("Measuring"))
    expect("$ du -sh $PREFIX 2>/dev/null", 2, "the command, without the shell around it")
    check(not [w for w in words() if "**" in w], "no raw asterisks")
    tap(re.compile("^Worked for"))
    time.sleep(0.5)
    check(seen(re.compile("Measuring"), 1) is None, "the thinking folds away with the work")

    print("\n== settings")
    tap("Menu")
    tap("Settings")
    time.sleep(1)
    shot("09-settings")
    no_termux("settings")
    tap("Always show thinking")
    w, h = size()
    sh("input swipe %d %d %d %d 300" % (w // 2, h * 4 // 5, w // 2, h // 3))
    time.sleep(1)
    shot("10-settings-more")
    no_termux("the rest of settings")
    tap("Done")
    key("BACK")
    expect(re.compile("Measuring"), 10, "with Always show thinking")
    shot("11-thinking-shown")

    print("\n== an approval")
    tap("Default")
    time.sleep(1)
    shot("12-approval-modes")
    tap("Ask first")
    say("Install tree please")
    expect("Run this command?", 40 * SLOW)
    note("waiting for your answer")
    keyboard_away()
    shot("13-approval")
    tap("Allow once")
    if SLOW == 1:  # on the 32-bit emulator the command can't start (docs/GOTCHAS.md), so the turn is over too soon to see
        note("Codex is working", 5)
    expect(re.compile("is ready"), 40 * SLOW)

    if os.environ.get("TERMINAL") != "0":
        terminal()
    outside()


def terminal():
    print("\n== the terminal")
    tap("Terminal")
    time.sleep(3 * SLOW)
    shot("14-terminal")
    no_termux("the terminal")
    print(" | ".join(words()))
    type_text("echo $PREFIX; uname -m; codex --version")
    key("ENTER")
    time.sleep(3 * SLOW)
    type_text("while sleep 1; do date >> ~/ticks; done &")
    key("ENTER")
    time.sleep(3 * SLOW)
    shot("15-terminal-used")
    check(ticks() > 0, "a background program runs")
    tap("Menu")
    expect("TERMINALS")
    shot("15b-terminal-drawer")
    no_termux("the terminal's drawer")
    key("BACK")
    tap("New terminal")  # the + in the header
    time.sleep(2 * SLOW)
    expect("Terminal 2")
    type_text("clear; tenrex")
    key("ENTER")
    time.sleep(2 * SLOW)
    shot("15c-tenrex-command")
    tap(re.compile("^Terminal 2$"))  # the title
    time.sleep(1)
    shot("15d-terminal-text")
    no_termux("the terminal's sheet")
    key("BACK")

    print("\n== off screen")
    key("HOME")
    time.sleep(2)
    n = ticks()
    task = re.search(r"taskId=(\d+)[^\n]*%s" % PKG, sh("am stack list")) or re.search(r"#(\d+)[^\n]*%s" % PKG, sh("dumpsys activity recents"))
    print("task", task and task.group(1), sh("am stack remove " + task.group(1)) if task else "")
    time.sleep(12)
    check(ticks() >= n + 8, "it keeps running with the app swiped away (%d then %d)" % (n, ticks()))
    print("notification:", notes())
    shade()
    shot("16-notification")
    no_termux("the notification")
    unfold()
    tap("Keep awake")
    note("eeping the phone awake", 5)
    sh("cmd statusbar collapse")

    print("\n== back in")
    launch()
    expect("Menu", 20 * SLOW)
    time.sleep(1)
    shot("17-back")
    expect("Terminal 2", why="the same terminals")
    tap("Chat")
    expect(re.compile("is ready"), 30 * SLOW, "the same chat")
    sh("am start -a %s.app.TERMINAL -n %s/%s.app.TermuxActivity" % (PKG, PKG, PKG))
    time.sleep(2)
    expect("Terminal 2", why="the icon's Terminal shortcut")
    tap("Chat")


def outside():
    w, h = size()
    print("\n== a swipe opens the drawer")
    sh("input swipe %d %d %d %d 160" % (w // 4, h // 2, w * 3 // 4, h // 2))
    time.sleep(0.8)
    expect("New chat")
    time.sleep(1)
    shot("18-drawer-with-chats")
    key("BACK")

    print("\n== sharing into it")
    sh("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'a_recipe_from_the_browser' -n %s/%s.app.TermuxActivity" % (PKG, PKG))
    expect(re.compile("a_recipe_from_the_browser"), 10)
    shot("19-shared-text")

    print("\n== a crash")
    pid = sh("pidof " + PKG)
    sh("am crash " + PKG)
    time.sleep(3)
    check(sh("pidof " + PKG) != pid, "it did crash")
    sh("logcat -b crash -c")
    launch()
    time.sleep(1)
    shot("20-after-a-crash")
    no_termux("the crash page")
    tap("Carry on")
    expect("Menu", 20 * SLOW)
    expect(re.compile("is ready"), 40 * SLOW, "the chat comes back after a crash")

    print("\n== quit")
    key("HOME")
    shade()
    unfold()
    tap("Quit")
    time.sleep(8)
    shot("21-quit")
    left = sh("ps -A -o USER,PID,ARGS | grep %s | grep -v grep" % PKG)
    print("processes after quit:", left or "none")
    check("codex" not in left, "Codex stopped")
    n = ticks()
    time.sleep(4)
    check(ticks() == n, "the background program stopped too")
    done("fresh install")


def update(old, new):
    prepare()
    adb("install", "-g", old, check=True, timeout=300)
    launch()
    allow()
    expect(re.compile("[Ss]ign in"), 240 * SLOW, "the old version, set up")
    shot("u1-old")
    configure()
    app("echo mine > home/mine.txt; echo '{}' > home/.codex/keep-me.json")
    sh("am force-stop " + PKG)
    launch()
    if expect("What are we building?", 60 * SLOW) is None:
        done("no chat to go on with")
    say("What is taking up room on this phone?")
    expect(re.compile("is nearly empty"), 60 * SLOW)
    shot("u2-old-chat")
    print(sh("dumpsys package %s | grep -m2 version" % PKG))
    key("HOME")

    adb("install", "-r", "-g", new, check=True, timeout=300)
    began = time.time()
    launch()
    shot("u3-updating")
    print(" | ".join(words())[:300])
    expect(re.compile("is nearly empty"), 120 * SLOW, "straight to the chat it had open")
    print("update took %d s here" % (time.time() - began))
    print(sh("dumpsys package %s | grep -m2 version" % PKG))
    shot("u4-new-chat")
    no_termux("the chat")
    check(app("cat home/mine.txt") == "mine" and app("cat home/.codex/keep-me.json") == "{}", "files are still there")
    say("Install tree please")
    if seen(re.compile("Run this command"), 40 * SLOW):
        tap(re.compile("^(Allow|Yes|Run|Approve)"))
    expect(re.compile("is ready"), 40 * SLOW, "a message in the old chat")
    tap("Terminal")
    time.sleep(3 * SLOW)
    shot("u5-new-terminal")
    no_termux("the terminal")
    print(app("ls usr/bin/tenrex; head -3 usr/etc/motd; ls home/.agents/skills"))
    done("update")


if __name__ == "__main__":
    {"fresh": fresh, "update": update}[sys.argv[1]](*sys.argv[2:])
