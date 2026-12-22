"""Drives an emulator over adb: finds things on screen by their words, taps, types, takes pictures."""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "com.tenrex"
SHOTS = os.environ.get("SHOTS", "shots")
os.makedirs(SHOTS, exist_ok=True)
problems = []


def adb(*args, check=False, timeout=120, raw=False):
    p = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and p.returncode:
        raise SystemExit("adb %s: %s" % (" ".join(args), p.stderr.decode()))
    return p.stdout if raw else (p.stdout + p.stderr).decode("utf-8", "replace").strip()


def sh(cmd, **k):
    return adb("shell", cmd, **k)


def app(cmd):
    """As the app's own user, in its files folder."""
    return sh("run-as %s sh -c 'cd files; %s'" % (PKG, cmd.replace("'", "'\\''")))


def nodes():
    for _ in range(4):
        said = sh("rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml 2>&1")
        x = adb("exec-out", "cat", "/data/local/tmp/ui.xml", raw=True)
        try:
            root = ET.fromstring(x)
        except ET.ParseError:
            print("no screen dump:", (said or "").strip()[:200], flush=True)
            time.sleep(1)
            continue
        out = []
        for n in root.iter("node"):
            b = list(map(int, re.findall(r"\d+", n.get("bounds"))))
            out.append((n.get("text") or "", n.get("content-desc") or "", b, n))
        # The emulator's own launcher sometimes stalls while it starts; that is not ours to fail on.
        stalled = [t for t, _, _, _ in out if "isn't responding" in t]
        if stalled and "Tenrex" not in stalled[0]:
            for t, _, b, _ in out:
                if t == "Close app":
                    sh("input tap %d %d" % ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2))
            time.sleep(2)
            launch()
            continue
        return out
    return []


def words():
    return [t or d for t, d, _, _ in nodes() if t or d]


def seen(what, timeout=15):
    """The box of the first thing whose text or description is what (or matches, for a regex)."""
    end = time.time() + timeout
    while True:
        for t, d, b, _ in nodes():
            if what.search(t) or what.search(d) if hasattr(what, "search") else what in (t, d):
                return b
        if time.time() > end:
            return None


def expect(what, timeout=15, why=""):
    b = seen(what, timeout)
    name = what.pattern if hasattr(what, "search") else what
    if b is None:
        problems.append("%s not on screen%s; there was: %s" % (name, " (" + why + ")" if why else "", " | ".join(words())[:500]))
        print("MISSING", problems[-1], flush=True)
        shot("missing-%d" % len(problems))
        if len(problems) >= 8:
            done("stopped early")
    else:
        print("ok     ", name, flush=True)
    return b


def check(ok, what):
    print("ok     " if ok else "WRONG  ", what, flush=True)
    if not ok:
        problems.append(what)
    return ok


def tap(what, timeout=15, hold=False):
    b = what if isinstance(what, list) else expect(what, timeout)
    if b is None:
        return False
    x, y = (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
    sh("input swipe %d %d %d %d 900" % (x, y, x, y) if hold else "input tap %d %d" % (x, y))
    time.sleep(0.8)
    return True


def type_text(s):
    sh("input text '%s'" % s.replace("'", "'\\''").replace(" ", "%s"))
    time.sleep(0.6)


def key(k):
    sh("input keyevent " + k)
    time.sleep(0.8)


def launch():
    sh("am start -n %s/%s.app.TermuxActivity" % (PKG, PKG))
    time.sleep(2)


def shot(name):
    png = adb("exec-out", "screencap", "-p", raw=True)
    path = os.path.join(SHOTS, name + ".png")
    open(path, "wb").write(png)
    print("shot   ", name, flush=True)


def done(name):
    for line in ("logcat -d -b crash | tail -60",):
        crash = sh(line)
        if re.search("Process: %s|>>> %s" % (PKG, PKG), crash) and "shell-induced crash" not in crash:
            problems.append("the app crashed")
            print(crash)
    print("\n%s: %s" % (name, "all of it held" if not problems else "%d problem(s)" % len(problems)))
    for p in problems:
        print(" -", p)
    sys.exit(1 if problems else 0)
