#!/usr/bin/env python3
"""Check that what an APK puts in the prefix can start and be added to, before anyone installs it.

    check-apk.py APK BOOTSTRAP.zip

Puts together the bootstrap, the APK's own files (assets/cdxlab/prefix) and the .debs among
them, then checks that

- every file the app is told to install (overlay.txt) is in the APK, or it stops there;
- every program and library finds the libraries it was linked to (Termux's packages move on:
  an openssh built for OpenSSL 4 cannot start next to the bootstrap's OpenSSL 3);
- every package has what it depends on, or apt refuses to install anything;
- the first launch's second stage knows its package manager and architecture, or it runs no
  package's postinst.
"""
import io
import os
import posixpath
import re
import sys
import tarfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.join(HERE, "..", "frontend", "prefix", "libexec", "cdxlab")]
from elf import ANDROID, Elf  # noqa: E402
import retarget  # noqa: E402

LIST = "assets/cdxlab/overlay.txt"
ASSETS = "assets/cdxlab/prefix/"
STAGE = "etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh"
# Termux's own test programs, linked to a sanitizer only its build machines have.
SKIP = re.compile(r"libexec/installed-tests/.*fsanitize")
# Termux's util-linux uses libmount without depending on it: these two start after
# `pkg install libmount`, in Termux as well. Nothing here runs them.
NO_LIBMOUNT = re.compile(r"bin/lsns|lib/python3[.0-9]*/site-packages/libmount/pylibmount\.so")


def stanzas(text):
    for block in text.split("\n\n"):
        fields = dict(re.findall(r"^([A-Za-z-]+): *(.*)$", block, re.M))
        if "Package" in fields:
            yield fields


def names(field):
    """[[alternative, ...], ...] of a Depends or Provides line, versions dropped."""
    return [[re.split(r"[\s(:]", alt.strip())[0] for alt in group.split("|")]
            for group in field.split(",") if group.strip()]


class Prefix:
    def __init__(self, path):
        self.root = path.strip("/") + "/"   # data/data/PKG/files/usr/
        self.names, self.elves, self.packages, self.stage = set(), {}, {}, None

    def add(self, name, data):
        self.names.add(name)
        if data[:4] == b"\x7fELF" and not SKIP.match(name):
            self.elves[name] = Elf(data)

    def bootstrap(self, z):
        for info in z.infolist():
            data = z.read(info)
            if info.filename == "SYMLINKS.txt":
                for line in filter(None, data.decode().splitlines()):
                    self.names.add(line.split("\u2190")[1].removeprefix("./"))
            else:
                self.add(info.filename, data)
        for f in stanzas(z.read("var/lib/dpkg/status").decode()):
            if "installed" in f.get("Status", "").split():
                self.packages[f["Package"]] = f
        self.stage = z.read(STAGE).decode()

    def deb(self, data):
        with open_tar(data, "control.tar") as t:
            member = next(m for m in t if m.name.lstrip("./") == "control")
            fields = next(stanzas(t.extractfile(member).read().decode()))
        self.packages[fields["Package"]] = fields
        with open_tar(data, "data.tar") as t:
            for m in t:
                name = m.name.removeprefix("./").removeprefix(self.root)
                if m.isfile():
                    self.add(name, t.extractfile(m).read())
                elif m.issym() or m.islnk():
                    self.names.add(name)

    def problems(self):
        for name, elf in sorted(self.elves.items()):
            here = posixpath.dirname(name)
            dirs = []
            for d in (elf.runpath or "").split(":"):
                d = d.replace("${ORIGIN}", "$ORIGIN")
                if d.startswith("$ORIGIN"):
                    dirs.append(posixpath.normpath(here + d[len("$ORIGIN"):]))
                elif d.strip("/").startswith(self.root.strip("/")):
                    dirs.append(posixpath.normpath(d.strip("/")[len(self.root):]))
            for lib in elf.needed:
                if lib == "libmount.so" and NO_LIBMOUNT.fullmatch(name):
                    continue
                if lib not in ANDROID and not any(posixpath.join(d, lib) in self.names for d in dirs):
                    yield "%s needs %s, which is not in %s" % (name, lib, ", ".join(dirs) or "its runpath (it has none)")
        have = set(self.packages)
        for f in self.packages.values():
            have |= {g[0] for g in names(f.get("Provides", ""))}
        for f in self.packages.values():
            for group in names(f.get("Pre-Depends", "")) + names(f.get("Depends", "")):
                if not have & set(group):
                    yield "package %s depends on %s, which is not there" % (f["Package"], " | ".join(group))
        for var in ("TERMUX_PACKAGE_MANAGER", "TERMUX_PACKAGE_ARCH"):
            if not re.search(r'^export %s="[^"$]+"$' % var, self.stage, re.M):
                yield "the second stage has no " + var


def open_tar(deb, start):
    name, data = next((n, d) for n, d in read_ar(deb) if n.startswith(start))
    return tarfile.open(fileobj=io.BytesIO(data), mode="r:*")


def read_ar(data):
    at = 8
    while at + 60 <= len(data):
        name, size = data[at:at + 16].decode().strip().rstrip("/"), int(data[at + 48:at + 58])
        yield name, data[at + 60:at + 60 + size]
        at += 60 + size + size % 2


def main(apk, bootstrap):
    p = Prefix("data/data/%s/files/usr" % retarget.NEW.decode())
    p.bootstrap(zipfile.ZipFile(bootstrap))
    z = zipfile.ZipFile(apk)
    ours = [n for n in z.namelist() if n.startswith(ASSETS)]
    for n in ours:
        data = z.read(n)
        if n.endswith(".deb"):
            p.deb(data)
        else:
            p.add(n[len(ASSETS):], data)
    if "bin/codex" not in p.elves:
        sys.exit("no Codex in %s" % apk)
    sizes = {i.filename: i.file_size for i in z.infolist()}
    bad = []
    for line in z.read(LIST).decode().splitlines():
        _, size, name = line.split(" ", 2)
        if sizes.get(ASSETS + name) != int(size):
            bad.append("%s is to be installed, but is not in the APK as listed" % name)
    bad += p.problems()
    for b in bad:
        print("::error::" + b)
    if bad:
        sys.exit("%d problems" % len(bad))
    print("%d packages and %d programs and libraries, nothing missing" % (len(p.packages), len(p.elves)))


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
