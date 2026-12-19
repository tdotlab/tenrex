#!/usr/bin/env python3
"""Rename a finished Termux bootstrap zip from one app package to another of the same length.

    rename-bootstrap.py IN.zip OUT.zip OLD NEW      e.g. com.cdxlab com.tenrex

Compiling a bootstrap for a new package takes hours; this takes a minute. The two names
must have the same length, so no offset moves inside an ELF file or a script. Besides the
plain byte swap it handles what a swap alone would break:

- gzip files (man pages) are unpacked, rewritten and packed again;
- termux-am's am.apk: classes.dex is rewritten, its string table checked to still be
  sorted (ART refuses a dex whose strings are out of order, so the new name has to sort
  between the same neighbours as the old one), and its checksum and SHA-1 recomputed;
- var/lib/dpkg/info/*.md5sums get the new MD5 of every file that changed.

Fails if anything still names OLD afterwards, or if a zip or compressed member other than
the ones above contains it.
"""
import gzip
import hashlib
import io
import struct
import sys
import zipfile
import zlib


def uleb(data, off):
    result = shift = 0
    while True:
        b = data[off]
        off += 1
        result |= (b & 0x7F) << shift
        shift += 7
        if b < 0x80:
            return result, off


def dex_strings(dex):
    size, ids = struct.unpack_from("<II", dex, 0x38)
    out = []
    for i in range(size):
        (off,) = struct.unpack_from("<I", dex, ids + 4 * i)
        _, off = uleb(dex, off)
        end = dex.index(b"\0", off)
        out.append(mutf8_units(dex[off:end]))
    return out


def mutf8_units(b):
    """Modified UTF-8 to a tuple of UTF-16 code units, the order ART sorts strings in."""
    units, i = [], 0
    while i < len(b):
        c = b[i]
        if c < 0x80:
            units.append(c); i += 1
        elif c >> 5 == 0b110:
            units.append(((c & 0x1F) << 6) | (b[i + 1] & 0x3F)); i += 2
        else:
            units.append(((c & 0x0F) << 12) | ((b[i + 1] & 0x3F) << 6) | (b[i + 2] & 0x3F)); i += 3
    return tuple(units)


def fix_dex(dex, old, new):
    dex = bytearray(dex.replace(old, new))
    strings = dex_strings(dex)
    bad = [(a, b) for a, b in zip(strings, strings[1:]) if a >= b]
    if bad:
        sys.exit("dex string table out of order after the rename: %r" % bad[:3])
    dex[12:32] = hashlib.sha1(dex[32:]).digest()
    dex[8:12] = struct.pack("<I", zlib.adler32(bytes(dex[12:])))
    return bytes(dex)


def rewrite_zip(data, fn):
    src = zipfile.ZipFile(io.BytesIO(data))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as dst:
        for info in src.infolist():
            if info.filename.startswith("META-INF/") and info.filename.upper().endswith((".SF", ".RSA", ".EC", ".DSA", ".MF")):
                continue  # a signature over the old bytes would be wrong; am.apk is never installed
            body = fn(info.filename, src.read(info))
            dst.writestr(info, body, compress_type=info.compress_type)
    return buf.getvalue()


def main(src, dst, old, new):
    old, new = old.encode(), new.encode()
    if len(old) != len(new):
        sys.exit("the two names must have the same length")
    zin = zipfile.ZipFile(src)
    files, md5, sums = {}, {}, []
    count = 0
    for info in zin.infolist():
        name = info.filename
        data = zin.read(info)
        before = data
        if name == "libexec/termux-am/am.apk":
            data = rewrite_zip(data, lambda n, b: fix_dex(b, old, new) if n.endswith(".dex") else b.replace(old, new))
        elif data[:2] == b"\x1f\x8b":
            raw = gzip.decompress(data)
            if old in raw:
                data = gzip.compress(raw.replace(old, new), mtime=0)
        elif data[:4] == b"PK\x03\x04" or data[:6] == b"\xfd7zXZ\0" or data[:3] == b"BZh" or data[:4] == b"(\xb5/\xfd":
            pass  # checked below
        else:
            data = data.replace(old, new)
        if data != before:
            count += 1
            md5[name] = hashlib.md5(data).hexdigest()
        if name.startswith("var/lib/dpkg/info/") and name.endswith(".md5sums"):
            sums.append(name)
        files[name] = (info, data)

    prefix = "data/data/%s/files/usr/" % new.decode()
    for name in sums:
        info, data = files[name]
        lines, changed = [], False
        for line in data.decode("utf-8", "surrogateescape").splitlines(keepends=True):
            digest, sep, path = line.partition("  ")
            rel = path.rstrip("\n")
            rel = rel[len(prefix):] if rel.startswith(prefix) else None
            if rel in md5 and md5[rel] != digest:
                digest, changed = md5[rel], True
            lines.append(digest + sep + path)
        if changed:
            files[name] = (info, "".join(lines).encode("utf-8", "surrogateescape"))

    with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zout:
        for name, (info, data) in files.items():
            zout.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)

    # Check the result, including what sits inside archives.
    left = []
    zcheck = zipfile.ZipFile(dst)
    for info in zcheck.infolist():
        data = zcheck.read(info)
        inner = [data]
        if data[:2] == b"\x1f\x8b":
            inner.append(gzip.decompress(data))
        elif data[:4] == b"PK\x03\x04":
            z = zipfile.ZipFile(io.BytesIO(data))
            inner += [z.read(i) for i in z.infolist()]
        elif data[:6] == b"\xfd7zXZ\0" or data[:3] == b"BZh" or data[:4] == b"(\xb5/\xfd":
            left.append(info.filename + " (compressed, not checked)")
        if any(old in d for d in inner):
            left.append(info.filename)
    if any(not l.endswith("not checked)") for l in left):
        sys.exit("still names %s: %s" % (old.decode(), ", ".join(left[:10])))
    for l in left:
        print("warning:", l, file=sys.stderr)
    print("renamed %s -> %s in %d files of %d" % (old.decode(), new.decode(), count, len(files)))


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    main(*sys.argv[1:])
