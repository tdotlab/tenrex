# Status

Current as of 2026-12-20, version 0.7.5. Keep this file to what is true now; history is in
Git. Whoever changes the build or the app updates this in the same commit.

## Where the code is

`main` is 0.7.5 (merged 2026-12-20 with these docs). The older branches
(`claude/project-thread-*`) are already contained in it and can be ignored. The app source is
Termux-derived, so everything distributed from it is GPLv3. A push to `main` that touches
`frontend/`, `ci/apk.env` or the build scripts starts an APK build (about 570 MB of
artifacts), so put `[skip ci]` in the commit message of docs and config-only merges.

## What exists

Tenrex 0.7.5: Termux with a native Codex chat front end (Chat and Terminal tabs in one
activity), Codex inside, OpenSSH on port 8023, slash commands, past-chat search, grouped
tool calls, attachments, and a prompt-style launcher icon. Package `com.tenrex` (since 0.7.3;
before that `com.cdxlab`, and `com.termux`-derived builds under the names Abrax and CodexLab
before the app was named). Features are described in [ARCHITECTURE.md](ARCHITECTURE.md).

APKs are built by GitHub Actions (`.github/workflows/apk.yml`, inputs in `ci/apk.env`).
Latest CI run for 0.7.5: `50608500378` (artifacts `tenrex-armv7`, `tenrex-arm64`). Artifacts
expire; APKs and bootstraps are never committed. The Actions artifact quota for the account
has been full more than once, and each APK run adds about 570 MB: delete old artifacts
before a new run (see [GOTCHAS.md](GOTCHAS.md)).

## Verified and not verified

| Claim | Evidence |
| --- | --- |
| 0.7.3+ bootstrap rename is sound (arm and aarch64) | Emulated under QEMU in Termux's docker image: `dpkg --verify` clean, apt, python, perl, git, curl, bash behave as the original, no `com.cdxlab` left. |
| 0.7.4 `fix-bootstrap.py` works | Verified in CI logs on both arches; fresh 0.7.4 prefix emulated. |
| 0.7.5 `fix-prefix.sh` heals an old-bootstrap prefix | Emulated: an old prefix reproduces "Unmet dependencies" and installs after the script runs. |
| Anything 0.5+ on a phone | The 0.4 build ran on a 64-bit phone and its feedback drove 0.5; 0.5, 0.6 and 0.6.1 armv7 builds were installed and tested on a 32-bit test phone over ADB. 0.7.x APKs are CI-built. The maintainer updated a phone in place from 0.7.3 to 0.7.4 and saw missing `retarget.py`, `line 290 [: =: unary operator` and dpkg-perl/clang errors; 0.7.5 addresses those, but why `retarget.py` was missing there is unexplained (guess: interrupted overlay copy). 0.7.5 itself has not been run on a phone. |
| Live chat features (restart reload, retry rows, slash commands, search with results) | Not tried on any phone. |
| Stop button, DRAWER extra-key redirect, 9dp default font on a fresh install | Not checked on any 0.5+ build. |

## Known problems

The bootstrap `ci-bootstrap-f1cec3c` has two faults that every build works around rather
than fixes: `dpkg-perl` depends on `clang` (apt refuses all installs), and the second stage
ran with empty `TERMUX_PACKAGE_MANAGER` and `TERMUX_PACKAGE_ARCH` (no postinst on first
launch). The root cause is not fixed in the recipe (see `tdotlab/codex-logged-in-armv7`,
`docs/BOOTSTRAP-RECIPE.md`); the workarounds are `fix-bootstrap.py` (build time) and
`frontend/prefix/libexec/cdxlab/fix-prefix.sh` (installed prefixes).

arm64 Codex is pinned to 0.174.0, pulled out of the 0.7.2 CI run's `tenrex-arm64` artifact
(run `47465689320`, expires about March 2027), because Termux dropped that version and
0.179.0 needs OpenSSL 4. When that artifact expires the build falls back to the Termux deb
and fails unless the bootstrap has been rebuilt with a newer OpenSSL. Dated deadline:
March 2027.

armv7 APKs have no code-mode host (CI does not build one), so code-mode-only models fall
back to direct tools. The armv7 Codex is the published 0.174.0-alpha.9 build; patches 11-14
(see [CODEX-ARMV7.md](CODEX-ARMV7.md)) are not in it.

Updating the app in place keeps the old prefix: the bootstrap is only extracted on first
install. A fresh install of the newest APK is the cleanest test of a bootstrap change.

Termux seams still showing: terminal long-press menu, Termux's own settings screen, and its
dialogs. Durations in the chat come from the phone's clock, not the server's timestamps.

## Next actions

1. Install 0.7.5 fresh (not as an update) on a 64-bit phone and check: first launch
   completes, `pkg install` works, chat sends a turn, the launcher icon looks centred.
   Ask the maintainer before installing anything on a phone.
2. Merge the 0.7.4/0.7.5 branch to `main` once step 1 passes.
3. Prune old Actions artifacts before the next APK run.
4. See [ROADMAP.md](ROADMAP.md) for everything after.
