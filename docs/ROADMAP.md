# Roadmap

What is wanted, roughly in order. Edit freely; the maintainer's current word beats this file.
Model hints are for whoever picks the work up: Opus-class for toolchain, linker and
cross-compile debugging; Sonnet-class for normal app and CI work; Haiku-class for doc edits.

## Now

Phone-test 0.7.5 (fresh install, 64-bit phone), then merge `claude/project-thread-syj7c7`
to `main`. Needs a person with a phone; an agent cannot do it.

## Next

Rebuild the armv7 Codex with patches 11-14 and ship `tenrex-<version>-armv7.apk` with it.
The previous attempt stopped when the final link hung after the build disk filled. Patches 11-14 are pushed on branch `desktop-patches-11-14` in both `codex-logged-in-armv7` and `codex-armv7-source` (rev 3 was never built or tested); clear any old armv7 release `target` directory first, since disk-full runs can leave damaged artifacts. Needs a
build box with plenty of disk (CI runners are free for the public recipe repo; a cold build
is hours). See [CODEX-ARMV7.md](CODEX-ARMV7.md). Opus-class.

Fix the bootstrap recipe in `tdotlab/codex-logged-in-armv7` so the shipped bootstrap needs
neither `fix-bootstrap.py` nor `fix-prefix.sh`: drop `dpkg-perl`'s clang dependency, and find
why the second stage runs with empty `TERMUX_PACKAGE_MANAGER`/`ARCH` (guess, unverified:
`termux-tools` `configure.ac` tests `${VAR+set}` and sees exported-empty variables). Costs a
multi-hour rebuild; build with `PKG=com.tenrex` so `rename-bootstrap.py` is no longer needed.
Opus-class.

A newer arm64 Codex needs a bootstrap with OpenSSL 4 (`libssl.so.4`). That is the same
bootstrap rebuild, so do both together and unpin `CODEX_AARCH64_RUN` from `ci/apk.env`.

Trim the bootstrap: it carries 175 packages including git GUI/SVN side packages, Tk, X11,
Doxygen, DocBook, SWIG, Subversion and Tor (see "Trim candidates" in
[PACKAGES.md](../PACKAGES.md)). Nothing has been removed or tested without them.

## Later

NEON in the armv7 Codex (Rust 1.100 marks it unstable on that target). Server-side
timestamps for turn durations (`startedAtMs`/`completedAtMs`). Replace the remaining Termux
seams (terminal long-press menu, settings screen, dialogs). Keep the Codex fork current with
upstream (steps in `ARMV7.md` in `codex-armv7-source`). A system QEMU for the 32-bit
Termux (user-mode `qemu-user-static` works on the old phone; system emulation is untried).

## Not planned

The Hermes agent app is a separate project (Lemux, `tdotlab/lemux`) and stays out of this
APK.
