# Gotchas

Things that already cost time. Fix the entry if the world changes; do not delete it silently.

## Package rename

The package id must be exactly 10 characters (like `com.termux`) so byte-patching binaries
works. In termux-am's `am.apk` the app name sits in a sorted dex string table between
`com.android.shell` and `com.termux`; a name outside that range makes ART reject the dex
(`com.tnxlab` fails; `com.tenrex`, `com.lmxlab`, `com.hermit` pass). `rename-bootstrap.py`
fixes the dex checksum and SHA-1 but cannot fix the ordering. `retarget.py`'s apt hook does
not fix dex checksums if it ever rewrites a termux-am deb.

## The bootstrap

`ci-bootstrap-f1cec3c` ships `dpkg-perl` (Depends on `clang`, not installed): apt then refuses
every install with "Unmet dependencies". Its second stage ran with empty
`TERMUX_PACKAGE_MANAGER` and `TERMUX_PACKAGE_ARCH`, so no postinst ran on first launch. Both
were faults of Termux's `build-bootstraps.sh` as we call it: it packs every `.deb` the compile
produced, build dependencies included, and fills the two variables from ones it never set. The
recipe edits it since 2026-12-21; `fix-bootstrap.py` still repairs older bootstraps. Never trust a green recipe exit code: search the
unpacked zip for `/data/data/com.termux` after a rebuild (the `termux-tools` problem passed
a successful exit).

An app updated in place keeps the first-install prefix; the bootstrap is never extracted
twice. Test bootstrap changes with a fresh install.

Bootstrap stage gotchas: `nano-editor.org` times out from runners (nano comes from
`ftp.gnu.org`); Maven Central returns 429 (the stage script retries); the workflow token once
refused a tag (the release falls back to `main`).

## Codex binaries

Termux's repo dropped codex 0.174.0 (all mirrors 404). 0.179.0 needs `libssl.so.4` (OpenSSL
4) and will not run on a bootstrap with OpenSSL 3; a newer arm64 Codex needs a newer bootstrap.
Where 0.174.0 comes from now: BUILD.md.

`pkg upgrade` has replaced OpenSSL 3 with 4 since December 2026, and removes `libssl.so.3`.
Anything we ship that links it stops starting that day, so Codex must not use the prefix's copy.
Packages from Termux's repo that link OpenSSL (openssh, for one) want 4: installed onto our
bootstrap without an upgrade they do not start, which is why openssh is built into it.

Codex keeps a chat's approval and sandbox settings in the chat's file. A chat once given full
access keeps it, over restarts too, until a request says otherwise; sending only
`approvalPolicy` is not enough, because commands then run without a sandbox to refuse them.
See Approval modes in ARCHITECTURE.md.

## Build and CI

- Actions artifact storage fills up: each APK run adds roughly 400 MB (two APKs). Prune old artifacts before running again. Upload failures read "Artifact storage
  quota has been hit" and break every repo on the account, not just this one.
- Docker Hub returns 429 from the cloud boxes: pull via `mirror.gcr.io/library/<image>` (or
  `mirror.gcr.io/termux/termux-docker`). Docker is installed but the daemon is not running;
  start it with `dockerd >/tmp/dockerd.log 2>&1 &` as root.
- From the cloud session: `gh release download` uses GraphQL, which is blocked; use REST
  (`releases/tags/<tag>`, then `assets/<id>` with `Accept: application/octet-stream`).
  Creating releases is refused (403): dispatch the workflow instead (REST
  `actions/workflows/apk.yml/dispatches`), which publishes the prerelease from inside Actions.
  Actions API paths for workflow permissions are blocked by the proxy; runs, jobs and logs
  work, logs only after a job ends.
- Push with `[skip ci]` when the tags a workflow needs do not exist yet.
- Android's packager leaves out assets in folders whose name starts with `_`. Python's
  `__pycache__` got into `overlay.txt` that way without being in the APK, and the app stopped
  installing there (0.7.2 to 0.7.5). `build-app.sh` removes it and `ci/check-apk.py` compares.
- `build/fetch.sh` in the recipe repo runs `git clean -fdq` on the prepared checkout.

## Emulation checks (no phone needed)

Termux's own docker image plus qemu-user-static reproduces first launch well enough to test
bootstrap and prefix changes; `ci/start-prefix.sh` does it for an APK. By hand: `apt-get install qemu-user-static`, start `dockerd`, pull
`mirror.gcr.io/termux/termux-docker:aarch64` (or `:arm`), `docker export` to a directory,
mount `binfmt_misc` as root and register `qemu-aarch64` with flags `POF` (no
`--privileged`). Extract the bootstrap zip (`assets/bootstrap.zip` in the APK; up to 0.7.6 inside
`lib/<abi>/libtermux-bootstrap.so`, from the first `PK` header) into `data/data/com.tenrex/files/usr`, apply
`SYMLINKS.txt` (target is the left column, link the right), copy the overlay assets,
`chown` to 1000 and run with `chroot --userspec=1000:1000` (Termux scripts refuse root, and a
root run leaves a stale second-stage `.lock`). Create `data/data/com.tenrex/cache`. The
second stage takes about 2 minutes under qemu. proot plus qemu 8.2 fails on `faccessat2`.

## Front end

`account/read` reports `requiresOpenaiAuth: true` even when signed in, so sign-in shows only
when `account` is null. Approval requests offer `accept`, an "always allow this command
prefix" amendment and `cancel`, not `decline` or `acceptForSession`. The arm64 Codex
(0.172.0/0.174.0) has not been probed for these.
When the activity is created in the background (launched over a locked screen) Android
refuses to start the terminal service; `Terminals.connect()` runs again in `onResume`.

Android 11 pads a dialog's window by its theme's old background even when that is replaced, which left
a strip under every sheet: `Ui.underBars` sets the padding to 0. Android has more than one path to an
app's folder (`/data/data/X`, `/data/user/0/X`), so compare inodes, not names (`Setup.checkPlace`).
Robolectric's `Os.chmod` and `symlink` do nothing.

## 32-bit specifics

On a phone Codex runs commands with Android's own `/system/bin/sh` (what `getpwuid` names), under our
`LD_PRELOAD`. So the armv7 APK on a 64-bit phone fails at every command: a 64-bit shell cannot load the
32-bit library. The 32-bit walk shows the same ("exit 1"), its emulator being a 64-bit one; a real 32-bit
phone has a 32-bit shell.

V8 for armv7 has no prebuilt; code mode needs a source build (about 2 h). `Temporal` and
`WebAssembly` are `undefined` in a code cell on the phone. See [CODEX-ARMV7.md](CODEX-ARMV7.md).
