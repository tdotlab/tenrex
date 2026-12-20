# What goes in our app

The running list for the maintainer's own Termux app (Tenrex, package `com.tenrex`). When the maintainer picks
something, add it under "Next build". Listing it here changes no build: `bootstrap.sh`
(`EXTRA=`) is edited when the next build is actually ordered.

## Where it is headed

The maintainer's picture (2026-11-28): one app that is both the terminal and a graphical front end for
Codex, not just a renamed Termux with Codex preinstalled. The maintainer is also interested in the Android
development itself. Built 2026-11-28 as the 0.3 APKs: a native chat over `codex app-server`
beside the full terminal (docs/ARCHITECTURE.md). 0.3 ran on a 64-bit phone; 0.4 (2026-11-29) merges
the two into one activity with Chat and Terminal tabs.

Names the maintainer has given: the app is **Tenrex** (2026-12-04; it was Abrax, a working name, from 0.4
to 0.7), spelled with an x on purpose, in the line of codex and termux. The package is
`com.tenrex` from 0.7.3 (2026-12-19), so Tenrex installs beside the old `com.cdxlab` builds,
which stay installed as a spare Termux. **Lemux** is the name for the future Hermes app, which
stays out of this APK.

Keep our Codex fork current with upstream (maintainer, 2026-11-29). Steps: `ARMV7.md` in
`codex-armv7-source`. Checked that day: newest upstream tag `rust-v0.174.0-alpha.9`, our base.

## Next build

| Item | arm64 | 32-bit ARM | Notes |
| --- | --- | --- | --- |
| QEMU | yes | wanted | arm64: Termux publishes `qemu-system-x86-64-headless` 11.1.3 (45 packages with dependencies, 453 MiB installed). 32-bit: Termux's recipes exclude `arm`, and QEMU 11.0 [dropped all 32-bit hosts](https://www.qemu.org/docs/master/about/removed-features.html). On the 32-bit test phone a patched Debian `qemu-user-static` 7.2.22 runs natively in main Termux (kept on the phone, not here); that is user mode, which runs x86 programs and cannot boot a machine. System QEMU from proot-distro Debian ([armhf, trixie 10.0](https://packages.debian.org/trixie/qemu-system-x86)) is untried. Emulated targets not chosen. |

### Fixes and features waiting for the next version

Collect them here; build only when the maintainer asks for a version (2026-11-29: not one per bug).
The rename to Tenrex is in the source (2026-12-04) and ships with the next build. The five
listed after 0.6.1 (reload after an app-server restart, retried replies, OpenSSH on 8023,
slash commands, searching past chats) went into 0.7 (docs/ARCHITECTURE.md); nothing else waits.

## Route: repackage instead of compile (used for Codex in 0.3)

`com.tenrex` (like `com.cdxlab` before it) is the same length as `com.termux`, so rewriting the path inside an official
Termux `.deb` should leave every offset intact. Checked on 2026-11-28 against Termux's
aarch64 index:

- `codex` 0.172.0 is a 92.6 MB download (361 MiB installed). Its dependencies (git, libc++,
  openssl) are already in our bootstrap at the same versions. Termux's recipe builds and
  installs `codex-code-mode-host` too.
- OpenSSH needs 7 more packages, 2.3 MB (carried from 0.7).
- Our four unreleased 32-bit patches are not in Termux's build.
- Termux publishes no `codex` for `arm`. Our own 32-bit build is rewritten the same way.
- Done in 0.3 for Codex and both code-mode hosts (`payload/`), and for anything later
  installed with `pkg` through the apt hook (docs/ARCHITECTURE.md). Not yet run on a phone.

Compiling Codex from source on the old desktop ran short of room (its Docker disk had about 24 GB free on 2026-11-28). The space freed inside Docker reaches
the host only after its disk file is compacted (not done).

## In the current APKs

Added by us: openssl, ca-certificates, git, ripgrep, proot-distro. In 0.3, outside the
bootstrap: `codex`, `codex-code-mode-host` and the apt retarget hook. In 0.7: `openssh`,
`openssh-sftp-server` and their missing dependencies (krb5, ldns, libedit, libresolv-wrapper,
termux-auth), installed with `dpkg` on first start; `sshd` on port 8023.

Termux's own base set: apt, bash, libbz2, command-not-found, proot, coreutils, dash, diffutils, findutils, gawk, grep, gzip, less, procps, psmisc, sed, tar, termux-core, termux-exec, termux-keyring, termux-tools, util-linux, ed, debianutils, dos2unix, inetutils, lsof, nano, net-tools, patch, unzip.

## Left out

Hermes (maintainer, 2026-11-28): it installs in proot-distro Debian, so it stays out of the APK.

## Trim candidates

`build-bootstraps.sh` unpacks every non-static `.deb` the compile produced, build
dependencies included, so the APKs carry things nobody asked for: git's GUI and SVN side
packages, Tk and X11 libraries, Doxygen, DocBook, SWIG, Subversion, Tor and Java
certificates. Nothing has been removed or tested without them.

## Everything installed (175 packages, same on both)

```
apr, apr-util, apt, apt-ftparchive, apt-transport-tor, attr, bash, bash-completion,
blk-utils, brotli, bzip2, ca-certificates, ca-certificates-java, command-not-found,
coreutils, curl, dash, db, debianutils, dialog, diffutils, docbook-xml, docbook-xsl,
dos2unix, doxygen, dpkg, dpkg-perl, dpkg-scanpackages, ed, fdisk, file, findutils,
fontconfig, fontconfig-utils, freetype, gawk, gdbm, git, git-gitk, git-gui, git-svn, gnupg,
gnutls, gpgv, grep, gzip, iconv, inetutils, less, libacl, libandroid-glob,
libandroid-posix-semaphore, libandroid-selinux, libandroid-shmem, libandroid-support,
libandroid-utimes, libassuan, libblkid, libbz2, libc++, libcap-ng, libcrypt, libcurl, libdb,
libevent, libexpat, libfdisk, libffi, libgcrypt, libgmp, libgnutls, libgpg-error, libiconv,
libidn2, libksba, liblz4, liblzma, libmagic, libmd, libmount, libmpfr, libnettle,
libnghttp2, libnghttp3, libngtcp2, libnpth, libpng, libsmartcols, libsqlite, libsqlite-tcl,
libssh2, libtalloc, libtasn1, libtirpc, libunbound, libunistring, libusb, libuuid, libx11,
libxau, libxcb, libxdmcp, libxext, libxft, libxml2, libxml2-python, libxml2-utils,
libxrender, libxslt, libxss, lsof, lz4, make, mount-utils, nano, ncurses, ncurses-ui-libs,
ncurses-utils, net-tools, nettle, openssl, openssl-tool, p11-kit, patch, pcre2, pcre2grep,
perl, pinentry, procps, proot, proot-distro, psmisc, python, python-ensurepip-wheels,
python-pip, python-tkinter, python-xcbgen, pyunbound, pzstd, readline, resolv-conf, ripgrep,
scdaemon, sed, serf, sqlite, subversion, subversion-perl, swig, tar, tcl, termux-am,
termux-am-socket, termux-core, termux-exec, termux-keyring, termux-licenses, termux-tools,
tk, tor, ttf-dejavu, unbound, unzip, utf8proc, util-linux, uuid-utils, xcb-proto,
xorg-util-macros, xorgproto, xsltproc, xtrans, xxhash, xz-utils, zlib, zstd
```
