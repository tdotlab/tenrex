#!/data/data/com.cdxlab/files/usr/bin/python3
"""Retarget Termux packages and binaries from com.termux to com.cdxlab.

The two names have the same length, so replacing one with the other moves no offset
inside an ELF file or a Rust string. Only path-like uses are replaced: "com.termux"
followed by a dot, colon or letter (com.termux.api, com.termux:termux-am-library) names
another app or a library and is left alone.

    retarget.py FILE...          rewrite plain files in place
    retarget.py --deb DEB...     rewrite .deb archives in place (names, links, contents,
                                 maintainer scripts); used as an apt Pre-Install-Pkgs hook
    retarget.py --apt-hook       read .deb paths from stdin (apt's version 1 hook format)
"""
import hashlib
import io
import os
import re
import sys
import tarfile

OLD = b"com.termux"
NEW = b"com.cdxlab"
PATTERN = re.compile(rb"com\.termux(?![.:A-Za-z0-9_])")


def retarget_bytes(data):
    if OLD not in data:
        return data, 0
    out, n = PATTERN.subn(NEW, data)
    return out, n


def retarget_str(s):
    if s is None or "com.termux" not in s:
        return s
    return retarget_bytes(s.encode("utf-8", "surrogateescape"))[0].decode("utf-8", "surrogateescape")


def retarget_file(path):
    with open(path, "rb") as f:
        data = f.read()
    out, n = retarget_bytes(data)
    if n:
        mode = os.stat(path).st_mode
        tmp = path + ".retarget"
        with open(tmp, "wb") as f:
            f.write(out)
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    return n


def retarget_tar(raw, md5=None, sums=None):
    """Takes a compressed or plain tar, returns a plain tar and the replacement count.
    With md5 (a dict), records the MD5 of each file under its name. With sums, replaces
    the md5sums member's lines for the files listed there."""
    src = tarfile.open(fileobj=io.BytesIO(raw), mode="r:*")
    buf = io.BytesIO()
    dst = tarfile.open(fileobj=buf, mode="w", format=tarfile.GNU_FORMAT)
    count = 0
    for m in src:
        name, link = retarget_str(m.name), retarget_str(m.linkname)
        count += (name != m.name) + (link != m.linkname)
        m.name, m.linkname = name, link
        if m.isfile():
            data, n = retarget_bytes(src.extractfile(m).read())
            count += n
            if md5 is not None:
                md5[name.lstrip("./")] = hashlib.md5(data).hexdigest()
            if sums and name.lstrip("./") == "md5sums":
                lines = []
                for line in data.decode("utf-8", "surrogateescape").splitlines():
                    digest, _, path = line.partition("  ")
                    lines.append("%s  %s" % (sums.get(path, digest), path))
                data = ("\n".join(lines) + "\n").encode("utf-8", "surrogateescape")
            m.size = len(data)
            dst.addfile(m, io.BytesIO(data))
        else:
            dst.addfile(m)
    dst.close()
    return buf.getvalue(), count


def read_ar(path):
    with open(path, "rb") as f:
        if f.read(8) != b"!<arch>\n":
            raise ValueError(path + ": not a .deb")
        members = []
        while True:
            head = f.read(60)
            if len(head) < 60:
                break
            name = head[:16].decode().strip().rstrip("/")
            size = int(head[48:58].decode().strip())
            data = f.read(size)
            if size % 2:
                f.read(1)
            members.append((name, data))
    return members


def write_ar(path, members):
    tmp = path + ".retarget"
    with open(tmp, "wb") as f:
        f.write(b"!<arch>\n")
        for name, data in members:
            head = "%-16s%-12s%-6s%-6s%-8s%-10s`\n" % (name, "0", "0", "0", "100644", len(data))
            f.write(head.encode())
            f.write(data)
            if len(data) % 2:
                f.write(b"\n")
    os.replace(tmp, path)


def retarget_deb(path):
    members = read_ar(path)
    md5, done, total = {}, {}, 0
    # data first, so control's md5sums can be updated to the rewritten files
    for name, data in sorted(members, key=lambda m: not m[0].startswith("data.tar")):
        if name.startswith(("control.tar", "data.tar")):
            is_data = name.startswith("data.tar")
            data, n = retarget_tar(data, md5=md5 if is_data else None, sums=None if is_data else md5)
            total += n
            done[name] = (name.split(".tar")[0] + ".tar", data)
    out = [done.get(name, (name, data)) for name, data in members]
    if total:
        write_ar(path, out)
    return total


def main(argv):
    if argv[:1] == ["--apt-hook"]:
        debs = [l.strip() for l in sys.stdin if l.strip().endswith(".deb")]
        mode = "deb"
    elif argv[:1] == ["--deb"]:
        debs, mode = argv[1:], "deb"
    else:
        debs, mode = argv, "file"
    for p in debs:
        n = retarget_deb(p) if mode == "deb" else retarget_file(p)
        if n:
            print("retarget: %s (%d)" % (os.path.basename(p), n), file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
