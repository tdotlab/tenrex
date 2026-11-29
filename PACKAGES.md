# What goes in our app

The running list for T's own Termux app (currently the `com.cdxlab` test build). When T picks
something, add it under "Next build". Listing it here changes no build: `bootstrap.sh`
(`EXTRA=`) is edited when the next build is actually ordered.

## Where it is headed

T's picture (2026-11-28): one app that is both the terminal and a graphical front end for
Codex, not just a renamed Termux with Codex preinstalled. T is also interested in the Android
development itself. Nothing of the front end is designed or built. Codex's `app-server`
JSON-RPC protocol is the obvious thing for a UI to talk to; [Mobile
Codex](https://github.com/nokryong/mobile-codex) (GPL-3.0, arm64 only) already does that on
Android, with command output views but no full terminal emulator (its README, 2026-11-28).

## Next build

| Item | arm64 | 32-bit ARM | Notes |
| --- | --- | --- | --- |
| OpenSSH (`openssh`) | yes | yes | Neither is built yet. Main Termux already uses port 8022, so ours needs another default. |
| QEMU | yes | wanted | Not needed in the APK to use it: proot-distro Debian packages it, 32-bit ARM included ([trixie, 10.0](https://packages.debian.org/trixie/qemu-system-x86)); not yet tried on either phone. Building it into the app is straightforward only on arm64: Termux's recipes exclude `arm` and `i686`, and QEMU 11.0 [dropped all 32-bit hosts](https://www.qemu.org/docs/master/about/removed-features.html). Emulated targets not chosen. |
| Codex, with `codex-code-mode-host` | Termux's recipe | our build | The step after the app itself (README, Remaining). `termux-packages` has `packages/codex` (0.172.0 on 2026-11-28, excludes `arm` and `i686`), untried here; whether it ships the host is unchecked. |

## In the current APKs

Added by us: openssl, ca-certificates, git, ripgrep, proot-distro.

Termux's own base set: apt, bash, libbz2, command-not-found, proot, coreutils, dash, diffutils, findutils, gawk, grep, gzip, less, procps, psmisc, sed, tar, termux-core, termux-exec, termux-keyring, termux-tools, util-linux, ed, debianutils, dos2unix, inetutils, lsof, nano, net-tools, patch, unzip.

## Left out

Hermes (T, 2026-11-28): it installs in proot-distro Debian, so it stays out of the APK.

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
