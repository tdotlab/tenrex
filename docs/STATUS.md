# Status

Current as of 2026-12-22, version 0.7.6. Keep this file to what is true now; history is in
Git. Whoever changes the build or the app updates this in the same commit.

## Where the code is

`main` holds what this file describes. The older branches
(`claude/project-thread-*`) are already contained in it and can be ignored. The app source is
Termux-derived, so everything distributed from it is GPLv3. A push to `main` that touches
`frontend/`, `ci/apk.env` or the build scripts starts an APK build (about 400 MB of
artifacts, kept 30 days), so put `[skip ci]` in the commit message of docs and config-only merges.

## What exists

Tenrex 0.7.6: Termux with a native Codex chat front end (Chat and Terminal tabs in one
activity), Codex inside, OpenSSH on port 8023, slash commands, past-chat search, grouped
tool calls, attachments, and a prompt-style launcher icon. Package `com.tenrex` (since 0.7.3;
before that `com.cdxlab`, and `com.termux`-derived builds under the names Abrax and CodexLab
before the app was named). Features are described in [ARCHITECTURE.md](ARCHITECTURE.md).

APKs are built by GitHub Actions (`.github/workflows/apk.yml`, inputs in `ci/apk.env`).
Latest CI run for 0.7.6: `50976495553` (artifacts `tenrex-armv7`, `tenrex-arm64`). Artifacts
expire; APKs and bootstraps are never committed. The account's artifact quota has been full
more than once: delete old artifacts before a new run (see [GOTCHAS.md](GOTCHAS.md)).

New in 0.7.6, all of it fixes:

- The app never finished installing its own files. The APKs built on GitHub (0.7.2 to 0.7.5) list
  a Python cache file that the packager leaves out, and the installer stops at the first file it
  cannot find: a fresh 0.7.5 gets no Codex and no SSH, and the ones before it no `retarget.py`.
- Full access could not be switched off: a chat that once had it kept it, whatever the picker
  said, also after a restart.
- Answers and approvals landing in the wrong chat after switching, two quick first messages
  making two chats, message text lost when sending failed, an approval in a chat not on screen
  refused without being shown.
- Codex stops when `pkg upgrade` replaces OpenSSL 3: both builds now have their own.
- A bootstrap compiled for `com.tenrex` with the two old faults fixed at the source and 79 stray
  build packages gone ([PACKAGES.md](../PACKAGES.md)).

## Verified and not verified

| Claim | Evidence |
| --- | --- |
| The chat does what it should | `frontend/test`: 26 tests of the real classes against a fake app-server, in Robolectric. Most fail on 0.7.5. |
| Full access really ends | Also tried on the real armv7 Codex (revision 3) under QEMU with a stand-in model server: 0.7.5's requests still ran commands unasked, 0.7.6's ask. |
| The APK's files work together | Each APK build installs its files in Termux's docker image under QEMU as a first launch does (`ci/start-prefix.sh`). Run `50976495553`, both architectures: second stage, `apt install`, `sshd` configured on 8023, `codex` and a chat over the app-server, and Codex again after the prefix's OpenSSL is removed. An SSH login on 8023 was also tried, on arm. Not covered: the Android app itself, a sign-in, a real model. |
| 0.7.5 `fix-prefix.sh` heals an old-bootstrap prefix | Emulated: an old prefix reproduces "Unmet dependencies" and installs after the script runs. |
| Anything 0.5+ on a phone | The 0.4 build ran on a 64-bit phone and its feedback drove 0.5; 0.5, 0.6 and 0.6.1 armv7 builds were installed and tested on a 32-bit test phone over ADB. The maintainer updated a phone in place from 0.7.3 to 0.7.4 and saw missing `retarget.py`, `line 290 [: =: unary operator` and dpkg-perl/clang errors. 0.7.6 explains the first (the cache file above, seen in the APKs) and 0.7.5 and 0.7.6 address the rest. 0.7.5 and 0.7.6 have not been run on a phone. |
| Slash commands, search with results | Not tried on any phone. |
| Stop button, DRAWER extra-key redirect, 9dp default font on a fresh install | Not checked on any 0.5+ build. |

## Known problems

arm64 Codex is pinned to 0.174.0, which Termux no longer offers; 0.179.0 needs OpenSSL 4. The
only copy is the `tenrex-arm64` artifact of run `47465689320`, which expires in March 2027.
The first push to `main` that touches `.github/workflows/codex-aarch64.yml` or `ci/apk.env`
saves it as the release `codex-aarch64-0.174.0`; check that it is there.

armv7 APKs have no code-mode host (CI does not build one), so code-mode-only models fall
back to direct tools. The armv7 Codex is revision 4 of 0.174.0-alpha.9, a CI build with patches
11-14 (see [CODEX-ARMV7.md](CODEX-ARMV7.md)).

Updating the app in place keeps the old prefix: the bootstrap is only extracted on first
install. A fresh install of the newest APK is the cleanest test of a bootstrap change.

Termux seams still showing: terminal long-press menu, Termux's own settings screen, and its
dialogs. Durations in the chat come from the phone's clock, not the server's timestamps.

## Next actions

1. Install 0.7.6 fresh (not as an update) on a phone and check: first launch completes, `pkg
   install` works, chat sends a turn, a chat switched from Full access back to Default asks
   again, SSH starts, the launcher icon looks centred. Ask the maintainer before installing
   anything on a phone.
2. See [ROADMAP.md](ROADMAP.md) for everything after.
