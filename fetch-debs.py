#!/usr/bin/env python3
"""Fetch Termux packages the bootstrap lacks, verified and retargeted for com.tenrex.

    python fetch-debs.py ARCH [PACKAGE...]     ARCH: aarch64 or arm; default package openssh

Resolves dependencies against the bootstrap's own dpkg database (bootstrap-ARCH.zip here),
downloads only what is missing from Termux's main repository, checks each SHA256 against the
index and rewrites the .debs with frontend/prefix/libexec/cdxlab/retarget.py. Output:
payload/debs-ARCH/, which run-app.sh copies into the APK; the app installs them with dpkg.
"""
import hashlib
import io
import gzip
import os
import re
import shutil
import sys
import urllib.request
import zipfile

REPO = "https://packages-cf.termux.dev/apt/termux-main"
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "frontend", "prefix", "libexec", "cdxlab"))
import retarget  # noqa: E402


def stanzas(text):
    for block in text.split("\n\n"):
        fields, key = {}, None
        for line in block.splitlines():
            if line[:1] in (" ", "\t") and key:
                fields[key] += "\n" + line.strip()
            elif ":" in line:
                key, _, value = line.partition(":")
                fields[key] = value.strip()
        if "Package" in fields:
            yield fields


def depends(fields):
    """Names only; Termux uses no alternatives that matter here, so take the first of each."""
    out = []
    for part in fields.get("Depends", "").split(","):
        part = part.split("|")[0].strip()
        if part:
            out.append(re.split(r"[\s(]", part)[0])
    return out


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "Debian APT-HTTP/1.3 (fetch-debs)"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def main(argv):
    if not argv or argv[0] not in ("aarch64", "arm"):
        sys.exit(__doc__)
    arch, wanted = argv[0], argv[1:] or ["openssh"]
    status = zipfile.ZipFile(os.path.join(HERE, "bootstrap-%s.zip" % arch)).read("var/lib/dpkg/status").decode()
    installed = {f["Package"]: f.get("Version") for f in stanzas(status) if "installed" in f.get("Status", "")}
    index = gzip.decompress(get("%s/dists/stable/main/binary-%s/Packages.gz" % (REPO, arch))).decode()
    repo = {f["Package"]: f for f in stanzas(index)}
    provides = {}
    for f in repo.values():
        for p in f.get("Provides", "").split(","):
            p = re.split(r"[\s(]", p.strip())[0]
            if p:
                provides.setdefault(p, f["Package"])

    need, seen, todo = [], set(), list(wanted)
    while todo:
        name = todo.pop(0)
        if name in seen or name in installed:
            continue
        seen.add(name)
        real = name if name in repo else provides.get(name)
        if real is None:
            sys.exit("%s: not in the %s index" % (name, arch))
        if real in installed or real in need:
            continue
        need.append(real)
        todo.extend(depends(repo[real]))
    for name in need:
        for dep in depends(repo[name]):
            if dep in installed and dep in repo and installed[dep] != repo[dep]["Version"]:
                print("note: %s needs %s; bootstrap has %s, repo %s" % (name, dep, installed[dep], repo[dep]["Version"]))

    out = os.path.join(HERE, "payload", "debs-" + arch)
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out)
    total = 0
    for name in need:
        f = repo[name]
        data = get(REPO + "/" + f["Filename"])
        if hashlib.sha256(data).hexdigest() != f["SHA256"]:
            sys.exit("%s: SHA256 does not match the index" % name)
        path = os.path.join(out, os.path.basename(f["Filename"]))
        with open(path, "wb") as fh:
            fh.write(data)
        n = retarget.retarget_deb(path)
        total += len(data)
        print("%-24s %-14s %8d bytes  %d replacements" % (name, f["Version"], len(data), n))
    print("%d packages, %.1f MB, in %s" % (len(need), total / 1e6, out))


if __name__ == "__main__":
    main(sys.argv[1:])
