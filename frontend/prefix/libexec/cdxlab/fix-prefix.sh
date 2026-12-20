#!/data/data/com.tenrex/files/usr/bin/sh
# Remove dpkg-perl and dpkg-scanpackages from an installed prefix, for prefixes made by an
# older Tenrex whose bootstrap shipped them. dpkg-perl Depends on clang, which the bootstrap
# lacks, so apt refused every install. Same effect as `dpkg --remove`, without needing a
# working dpkg: delete the files in info/NAME.list, the info files, and the status stanza.
# Safe to run again; does nothing when neither package is installed.
PREFIX=${PREFIX:-/data/data/com.tenrex/files/usr}
DPKG=$PREFIX/var/lib/dpkg
[ -f "$DPKG/status" ] || exit 0
for p in dpkg-perl dpkg-scanpackages; do
    grep -q "^Package: $p\$" "$DPKG/status" || continue
    if [ -f "$DPKG/info/$p.list" ]; then
        while IFS= read -r f; do
            [ -f "$f" ] || [ -L "$f" ] && rm -f "$f"
        done < "$DPKG/info/$p.list"
        # empty directories the package owned, deepest first
        sort -r "$DPKG/info/$p.list" | while IFS= read -r f; do
            [ -d "$f" ] && [ ! -L "$f" ] && rmdir "$f" 2>/dev/null
        done
    fi
    rm -f "$DPKG/info/$p".*
    sed -i "/^Package: $p\$/,/^\$/d" "$DPKG/status"
    echo "removed $p"
done
exit 0
