#!/usr/bin/env python3
"""Fix two faults of the ci-bootstrap-f1cec3c bootstraps, in place. Later ones have neither,
and are left as they are.

    fix-bootstrap.py BOOTSTRAP.zip PKG_PREFIX ARCH [DROP...]

PKG_PREFIX is the app's prefix as dpkg recorded it (/data/data/com.tenrex/files/usr).

1. They ship dpkg-perl, which depends on clang, without clang, so apt refuses every install
   until that is resolved. Each DROP package goes as dpkg --remove would take it: its files
   and links (var/lib/dpkg/info/NAME.list), its info files, its stanza in
   var/lib/dpkg/status. Refused if a package that stays depends on one that goes.
2. Their second stage has TERMUX_PACKAGE_MANAGER="" and TERMUX_PACKAGE_ARCH="" (termux-tools
   was configured without them), so no package's postinst runs on first launch: no editor
   and pager alternatives, no Python bytecode. Set to apt and ARCH, as upstream has them.
"""
import os
import re
import sys
import zipfile


def main(path, prefix, arch, names):
    prefix = prefix.rstrip("/") + "/"
    src = zipfile.ZipFile(path)
    status = src.read("var/lib/dpkg/status").decode()
    stanzas = status.rstrip("\n").split("\n\n")
    keep, gone = [], set()
    for s in stanzas:
        name = re.search(r"^Package: (\S+)$", s, re.M).group(1)
        (gone.add(name) if name in names else keep.append(s))
    for name in sorted(set(names) - gone):
        print("not installed, nothing to drop: " + name)
    for s in keep:
        deps = re.findall(r"^(?:Pre-)?Depends: (.+)$", s, re.M)
        used = {d.strip().split()[0] for line in deps for d in re.split(r"[,|]", line)}
        if used & gone:
            sys.exit("%s still depends on %s" % (s.split("\n")[0], ", ".join(sorted(used & gone))))

    drop = set()
    for name in gone:
        for line in src.read("var/lib/dpkg/info/%s.list" % name).decode().splitlines():
            # Directories are shared with other packages; only files and links go.
            if line.startswith(prefix) and not line.endswith("/"):
                drop.add(line[len(prefix):])
        drop.update(n for n in src.namelist() if n.startswith("var/lib/dpkg/info/%s." % name))
    links = src.read("SYMLINKS.txt").decode().splitlines()
    kept_links = [l for l in links if l.split("\u2190")[1].removeprefix("./") not in drop]

    stage_name = "etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh"
    stage = shipped = src.read(stage_name).decode()
    for var, value in (("TERMUX_PACKAGE_MANAGER", "apt"), ("TERMUX_PACKAGE_ARCH", arch)):
        old, new = 'export %s=""\n' % var, 'export %s="%s"\n' % (var, value)
        if stage.count(old) + stage.count(new) != 1:
            sys.exit("%s: expected one %s, empty or %s" % (stage_name, var, value))
        stage = stage.replace(old, new)
    if not gone and stage == shipped:
        print("nothing to fix")
        return

    tmp = path + ".tmp"
    removed = 0
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as out:
        for info in src.infolist():
            if info.filename in drop:
                removed += 1
                continue
            if info.filename == "var/lib/dpkg/status":
                out.writestr(info, "\n\n".join(keep) + "\n\n")
            elif info.filename == stage_name:
                out.writestr(info, stage)
            elif info.filename == "SYMLINKS.txt":
                out.writestr(info, "\n".join(kept_links) + "\n")
            else:
                out.writestr(info, src.read(info))
    os.replace(tmp, path)
    print("dropped %s: %d files, %d links" % (", ".join(sorted(gone)), removed, len(links) - len(kept_links)))
    print("second stage: TERMUX_PACKAGE_MANAGER=apt TERMUX_PACKAGE_ARCH=" + arch)


if __name__ == "__main__":
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:])
