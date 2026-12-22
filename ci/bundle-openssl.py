#!/usr/bin/env python3
"""Give Codex its own OpenSSL, so that upgrading the prefix's cannot stop it.

    bundle-openssl.py BOOTSTRAP.zip LIBDIR BINARY...

Termux's 64-bit Codex needs libssl.so.3. The bootstrap has it, but Termux's repository is on
OpenSSL 4, and a "pkg upgrade" replaces it. This copies OpenSSL 3 out of the bootstrap to
LIBDIR (lib/ssl3 in the prefix) and points each BINARY that needs it there, in place of the
prefix's lib in its runpath. The rest of its libraries still come from the prefix.
"""
import os
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from elf import ANDROID, Elf, set_runpath  # noqa: E402

LIBS = ("libssl.so.3", "libcrypto.so.3")


def main(bootstrap, libdir, binaries):
    zin = zipfile.ZipFile(bootstrap)
    os.makedirs(libdir, exist_ok=True)
    for name in LIBS:
        data = set_runpath(zin.read("lib/" + name), "$ORIGIN")
        other = [n for n in Elf(data).needed if n not in ANDROID and n not in LIBS]
        if other:
            sys.exit("%s needs %s as well" % (name, ", ".join(other)))
        with open(os.path.join(libdir, name), "wb") as f:
            f.write(data)
    for path in binaries:
        with open(path, "rb") as f:
            data = f.read()
        if not set(Elf(data).needed) & set(LIBS):
            print("%s: does not use OpenSSL 3" % path)
            continue
        data = set_runpath(data, "$ORIGIN/../lib/ssl3:$ORIGIN/../lib")
        with open(path, "wb") as f:
            f.write(data)
        print("%s: %s" % (path, Elf(data).runpath))


if __name__ == "__main__":
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], sys.argv[3:])
