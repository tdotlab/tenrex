# Decisions

Short records of choices that are not obvious from the code, newest last. Add a line when a
decision is made; do not rewrite history, supersede it with a new entry.

## 2026-11-28: repackage Termux debs instead of compiling Codex

`com.cdxlab` (later `com.tenrex`) is the same length as `com.termux`, so rewriting the path
inside an official Termux `.deb` leaves every offset intact. Codex and the code-mode hosts
are taken from Termux's package (arm64) or our own build (armv7) and retargeted with
`retarget.py`; later `pkg install` goes through an apt hook that does the same. Compiling
Codex per phone was out of reach on the builder's disk.

## 2026-11-29: one activity, Chat and Terminal tabs

`TermuxActivity` is patched to extend `CodexChatActivity` rather than adding a second
activity, so terminal sessions survive switching tabs and one launcher entry is enough. The
chat talks to `codex app-server` over stdio instead of scraping the TUI.

## 2026-11-29: batch fixes into versions

Changes wait in PACKAGES.md ("Fixes and features waiting") and are built when the
maintainer asks for a version, not one build per bug. Minor numbers mark builds worth
keeping; patch numbers are iterations.

## 2026-12-04: builds move to GitHub Actions

The maintainer's desktop failed a memory test, so heavy builds run in Actions: the public
recipe repo (`tdotlab/codex-logged-in-armv7`, free minutes) builds the bootstrap (three
chained stages, each under the 6 h job cap) and the armv7 Codex and publishes untested
prereleases; this repo only assembles APKs from those tags (`ci/apk.env`). Nothing compiled in CI
is marked tested.

## 2026-12-04: the app is Tenrex

Renamed from Abrax (a working name since 0.4). The x is deliberate, in the line of codex and
termux. Names are short, odd real words with the meaning off to one side.

## 2026-12-19: own package id, com.tenrex

So Tenrex installs beside the maintainer's older `com.cdxlab` builds, which stay as a spare
Termux. It is a fresh install; nothing carries over. The name had to sort between
`com.android.shell` and `com.termux` in termux-am's dex string table (see GOTCHAS).

## 2026-12-19: rename the existing bootstrap, do not recompile

`rename-bootstrap.py` rewrites the `com.cdxlab` bootstrap to `com.tenrex` in about 15 s
instead of a multi-hour rebuild, controlled by `BOOTSTRAP_PKG` in `ci/apk.env`. A bootstrap
built natively for the app's package needs no rename.

## 2026-12-20: workaround the bootstrap faults in the APK build

`fix-bootstrap.py` (0.7.4) removes `dpkg-perl`/`dpkg-scanpackages` and fills the empty
`TERMUX_PACKAGE_*` variables at build time; `fix-prefix.sh` (0.7.5) does the same to a
prefix that an in-place update left behind. The recipe fix is deferred because it needs a
multi-hour rebuild and its root cause is unverified.

## 2026-12-20: icon

A purple big-letter icon was rejected. The launcher icon is an amber `>_` prompt (chevron
plus block cursor) on flat near-black, centred in the adaptive-icon safe zone.

## 2026-12-21: fix the bootstrap in the recipe, and give Codex its own OpenSSL

Supersedes the workaround of 2026-12-20 (which, in `fix-prefix.sh`, only ever removed the two
packages; it never filled the variables, whose moment is the first launch). The recipe now
packs the dependency closure and tells the second stage what it needs. Both Codex builds stopped
relying on the prefix's OpenSSL because `pkg upgrade` replaces it: linked in for armv7, a private
copy in `lib/ssl3` for arm64, whose binary is not ours to relink. Bumping the bootstrap to
OpenSSL 4 instead would have broken the arm64 Codex we pin.

## 2026-12-22: one app, not Termux with a chat on it

The maintainer's word on the sister app applies here too: strip Termux down as far as it takes, but
keep it a working computer, with packages, SSH and programs in the background. So 0.8 deletes
Termux's screens instead of restyling them and writes its own around the emulator and the service,
the way Lemux 0.6 does. `~/.termux/termux.properties`, fonts and colours keep working, and so do the
`termux-*` commands: packages' scripts call them. The Linux side became a plain asset, because as a
native library Android keeps a second copy of it. Version names lost Termux's `0.118.0+lab.`; the
terminal says `TENREX_VERSION`, and `TERMUX_VERSION` stays because scripts test for it. Left out of
what Lemux has: agents, profiles, channels, routines and its colours, which belong to Hermes.

## Standing rules

Ask before installing anything on a phone. Keep the builder unprivileged; ask before
`--privileged`. Add anything the maintainer names for the app to PACKAGES.md at once. The
repo may go public: keep personal details out of docs and commits.
