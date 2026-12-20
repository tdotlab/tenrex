# CodexLab

Android test app: Termux renamed to `com.tenrex` (ten characters, the same length as
`com.termux`) with a native Codex chat front end and Codex itself inside, plus the build
files and notes for unreleased 32-bit Codex work. Repository: `tdotlab/codex-lab`, licensed GPLv3 (see `LICENSE`; the front end is Termux-derived).
Codex source changes live as commits in `tdotlab/codex-armv7-source` (local clone
`../CodexArmv7Source`).

## Status

2026-12-04. The app is called Tenrex (T's pick; it was Abrax from 0.4 to 0.7). New APKs are named
`tenrex-<version>-<arch>.apk`; the 0.6.1 and 0.7 ones built before the rename keep `abrax-`, and
older ones `codexlab-`. The rename (launcher label, launcher icon, welcome text, Codex client
name, skill folder) is in the source and compiles (checked 2026-12-04 in a cloud builder: arm64 only,
with a stand-in bootstrap and stand-in Codex binaries, so that APK is not usable). No real APK has the rename yet. Versions: a minor number
(0.7) marks a build worth keeping; small iterations between them are patch builds (0.6.1,
0.6.2).

0.7.2 (on the branch `claude/project-thread-z2utwd`, built by CI, not yet on a phone) is the
chat batch T asked for after trying another agent app on an iPhone: a turn's tool calls go into
one collapsible box instead of a box per call, pictures and files Codex makes show in the chat,
and the composer can attach photos, videos, camera shots and files.

0.7.3 (branch `claude/project-thread-4b2tlt`) moves the app to its own package, `com.tenrex`, so
it installs beside the old `com.cdxlab` builds (T keeps one as a spare Termux) instead of
upgrading them. It is a fresh install: nothing carries over from a `com.cdxlab` app. The
bootstrap was not recompiled: `rename-bootstrap.py` rewrites the `com.cdxlab` one at the same
length (see GitHub Actions). Checked under QEMU in Termux's Docker image for both arches, the
renamed bootstrap side by side with the original: `dpkg --verify` clean, apt, python, perl, git,
curl and bash run the same, and nothing names `com.cdxlab`. Not yet on a phone.

0.7 is the batch T asked for after 0.6.1: chats reload after an app-server restart instead of
failing with "thread not found", a retried reply no longer leaves its half-written text behind,
slash commands, search of past chats (drawer and a Codex skill), and OpenSSH on port 8023,
plus the fixes from a read-through of the whole front end ([AUDIT.md](AUDIT.md)).
Only the arm64 APK of 0.7 is built, and it has not been installed on a phone. The same front
end was tried on the A10e in an armv7 test build (older Codex payload, since deleted): slash
menu, drawer search, `/search`, Back, and `sshd` start, answer on 8023 and stop. Not tried:
any live chat feature (restart reload, retry rows, chat slash commands, search with results).
The armv7 0.7 APK waits on a rebuilt Codex (patches 11-14): its final link hung for over two
hours after C: had filled up, and was stopped.

0.6.1 added a launcher icon of its own in place of Termux's (an A on a violet tile; later a T with an amber cursor, which was dropped in 0.7.4 for an
amber `>_` prompt, chevron plus block cursor, centred on near-black). 0.6 cut the extra-keys bar to one slim row that no longer swipes. 0.5 was
T's 0.4 feedback: short labels ("Luna · Med"), a model sheet that fits and stays open, a
Settings sheet (usage left or used), the folder chip cut to its name, and the terminal
restyled with Termux's drawer replaced by ours. Each armv7 build was installed and tested on
the A10e over ADB; 0.6.1's two APKs are in its Downloads. Not yet on the S25. 0.4 (one launcher entry, Chat and Terminal tabs) ran on T's S25
and T's notes on it drove 0.5. APKs and bootstraps are not in Git.

| File | Version | Codex inside | APK SHA-256 |
| --- | --- | --- | --- |
| `abrax-0.7-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.7` (1180700) | Termux's 0.172.0 | `561e934e...8afc51` |
| `abrax-0.6.1-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.6.1` (1180601) | Termux's 0.172.0 | `ee4cade4...694c459a` |
| `abrax-0.6.1-armv7.apk` (`armeabi-v7a`) | `0.118.0+lab.0.6.1` (1180601) | ours, 0.174.0-alpha.9 | `f6d7fb84...0e79c9c` |
| `codexlab-0.6-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.6` (118006) | Termux's 0.172.0 | `ad699c8e...4477f1` |
| `codexlab-0.6-armv7.apk` (`armeabi-v7a`) | `0.118.0+lab.0.6` (118006) | ours, 0.174.0-alpha.9 | `8d2abefe...39063c` |
| `codexlab-0.5-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.5` (118005) | Termux's 0.172.0 | `62e99228...50d6dd` |
| `codexlab-0.5-armv7.apk` (`armeabi-v7a`) | `0.118.0+lab.0.5` (118005) | ours, 0.174.0-alpha.9 | `8d514dde...3d9004` |
| `codexlab-0.4-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.4` (118004) | Termux's 0.172.0 | `d80d95d8...4eec9e` |
| `codexlab-0.4-armv7.apk` (`armeabi-v7a`) | `0.118.0+lab.0.4` (118004) | ours, 0.174.0-alpha.9 | `43117798...962f82` |
| `codexlab-0.3-arm64.apk` (`arm64-v8a`) | `0.118.0+lab.0.3` (118003) | Termux's 0.172.0 | `240d1658...efff18` |
| `codexlab-0.3-armv7.apk` (`armeabi-v7a`) | `0.118.0+lab.0.3` (118003) | ours, 0.174.0-alpha.9 | `1481d4a4...6e5fbc` |
| `codexlab-arm64-debug.apk` | 0.118.0 (118) | none | `65451780...d0bc2` |
| `codexlab-armv7-debug.apk` | 0.118.0 (118) | none | `3150c19a...f257ed` |

The two older APKs are the terminal-only builds T installed on 2026-11-28 (on the S25,
proot-distro Debian with Hermes runs inside the arm64 one). All of them use Termux's public test
key, so each newer one installs over the older ones and keeps the prefix. The armv7 Codex is the published
0.174.0-alpha.9 build: none of the four unreleased patches below are in it.

Bootstraps: `bootstrap-aarch64.zip` `984762a4...3e1a74`, `bootstrap-arm.zip`
`0b9e65d2...41f3`.

## The app

`frontend/` is compiled into `termux-app` by `build-app.sh`. It is written against
`com.termux` names and renamed with the rest of the tree.

- There is one activity. `frontend/patch-termux.py` makes Termux's own `TermuxActivity`
  extend `codex/CodexChatActivity`, which moves the terminal into a stack under a shared
  header with a Chat | Terminal pill. The chat tab hides the terminal and the terminal tab
  hides the chat. One drawer serves both: chats in the chat tab; terminal sessions (switch,
  new, rename, close) in the terminal tab. Termux's own session drawer is never shown;
  anything that opens it (the DRAWER extra key, copy mode) is redirected to ours. The last
  tab is remembered. Back closes drawers and dictation first, then terminal to chat, then
  leaves the app (it never finishes the activity, so the terminal sessions survive). If the
  activity is created in the background (launched over a locked screen), Android refuses to
  start the terminal service; the patch binds it in `onResume` instead of giving up. First launch runs
  Termux's bootstrap install, then `CodexOverlay` copies `assets/cdxlab/prefix/` into the
  prefix (Codex, `codex-code-mode-host`, the apt hook). It repeats after every APK update, so
  upgrading the app upgrades Codex even though the bootstrap is never extracted twice.
- `CodexClient` runs `codex app-server` as a child process in the Termux environment and
  speaks its JSON-RPC over stdio.
- The code is in `frontend/java/com/termux/app/codex/`. `CodexChatActivity` holds the
  lifecycle, tabs, header, threads, sending and routing of server events, and owns one object
  for each other piece: `Transcript` (the rows; `ChatAdapter` draws them, `ChatItem` is one),
  `Composer` (with `Dictation`), `ChatDrawer`, `ServerRequests` (approvals and questions),
  `ModelChoice`, `ApprovalMode`, `WorkingFolder`, `SettingsSheet` and `SignInScreen`.
  Shared parts are `Sheets` (bottom sheets and dialogs), `Ui`, `Json` and the small views.
- The chat: thread list and new chat in a drawer, live streaming of messages, reasoning
  summaries, commands with output, file changes and plans; steer while a turn runs, stop;
  approval cards built from the server's own `availableDecisions`; model, effort, approval
  mode and folder pickers as bottom sheets (model and reasoning in one sheet, a folder
  browser with recent folders and New folder); dictation from the composer's mic
  (Android's `SpeechRecognizer`, restarted between pauses, with a level meter, ✕ to discard
  and ✓ to keep); sign-in by browser, device code or API key; rate limits and
  context left. Server warnings show once each. Labels are short ("Luna · Med"; the newest
  model of a name gets the bare name, older ones their version) with the raw ids inside the
  sheet. Settings (drawer) holds the rarely touched switches: usage shown as left or used,
  short or full labels, extra keys, Termux's own terminal settings, sign out.
- Grouping (`Transcript`): a turn's work (thinking, commands, edits, tool calls and the
  `commentary` messages between them) goes into one GROUP row: "Working for 12s" with the
  latest step while it runs, "Worked for 1m 4s" with a tally ("Ran 3 commands · read 2 files
  · edited 1 file") when done; a tap opens it. Rows inside a closed group are not in the
  adapter's list (`Transcript.all()` walks them too). A user message, an approval, a plan
  card or the final answer ends the box; a phase-less message stays out as the answer
  unless another tool call follows it. A turn with one box gives it the turn's duration.
- Files in the chat (`Files`, `ImageViewer`): `imageGeneration` items are IMAGE rows (the
  saved file, or the base64 when there is none), `imageView` rows open the picture, and an
  answer's paths to existing pictures and documents (not source files; at most 6) become
  thumbnails and chips under it. Tap opens the full-screen viewer or another app, long press
  shares; both go through the app's own FileProvider (`<package>.fileprovider`, added by
  `patch-manifest.py`, paths in `res/xml/cdxlab_file_paths.xml`), not Termux's `.files`
  provider, which needs `allow-external-apps`.
- Attachments (`Composer`): + opens Photos and videos (the system photo picker on Android 13,
  else any gallery), Camera (`ACTION_IMAGE_CAPTURE` into a FileProvider URI) or Files
  (`ACTION_OPEN_DOCUMENT`). Picks are copied to `~/attachments` at once and shown in a strip
  above the input. A message carries them as an `[Attached files]` list of paths at the end of
  its text, plus a `localImage` input per picture so the model sees it; history turns that
  list back into thumbnails and chips. A message that fails puts its files back.
- Slash commands (`SlashCommands`): typing `/` opens a menu above the box. `/compact`,
  `/review [focus]`, `/init`, `/fork` and `/rename name` go to the app-server's own requests
  (`thread/compact/start`, `review/start`, `thread/fork`, `thread/name/set`); `/new`, `/model`,
  `/approvals` (`/permissions`), `/folder` (`/cd`) and `/search` open our pickers.
  `!command` runs a shell command in the chat folder through `thread/shellCommand`
  (unsandboxed, like everything here). An unknown `/word` is sent to Codex as text.
- Past chats: a search field at the top of the drawer queries `thread/search` (titles and
  message text, with a snippet per hit). For Codex itself, `CodexOverlay.installSkills`
  copies `prefix/share/cdxlab/skills/past-chats` to `~/.agents/skills/tenrex-past-chats`,
  which tells it where the rollouts are and how to search the `.jsonl.zst` ones with `rg -z`.
  It is refreshed on each start while it keeps its `tenrex-managed:` line.
- Reconnecting: when `codex app-server` exits or unloads the open chat, the chat is marked
  detached and the next send reloads it with `thread/resume` first (a `thread not found`
  answer also triggers one reload and retry). Retried streams drop their half-written rows and
  show the retry in the status bar instead of a red line per attempt. Leaving a chat that is
  not working sends `thread/unsubscribe` so the server can unload it.
- SSH: the APK carries Termux's `openssh` and the libraries the bootstrap lacks
  (`fetch-debs.py`, verified against the index's SHA-256 and retargeted); the app installs
  them with `dpkg` after each update (log `var/log/cdxlab-packages.log`). `sshd` listens on
  8023 (`etc/ssh/sshd_config.d/cdxlab.conf`), so main Termux keeps 8022. Settings, SSH starts
  and stops it and shows the `ssh -p 8023 user@address` line.
- The Terminal tab is Termux's terminal engine (`terminal-emulator`, `TerminalView`)
  restyled: the app's colours (`colors.properties` still overrides), extra keys in the app's
  palette in one 34dp row (ESC, TAB, CTRL, ALT, -, /, arrows; swipe up on an arrow for
  HOME, END, PGUP, PGDN, on - and / for | and ~; no swipe to Termux's text-input page; an
  `extra-keys` line in `termux.properties` still overrides), a 9dp default font instead of 12dp (pinch zoom still sets and remembers it), no
  session-switch toasts, and a short Tenrex welcome in place of Termux's `motd` (rewritten on
  start while it is the stock text; `~/.termux/motd.sh` overrides). Still Termux's: the
  long-press menu, its Settings screen and its dialogs. Everything installed there is
  visible to Codex and the reverse.
- `pkg install` works: `prefix/etc/apt/apt.conf.d/99cdxlab-retarget` runs
  `libexec/cdxlab/retarget.py --apt-hook` on every `.deb` before dpkg unpacks it, rewriting
  `com.termux` to `com.tenrex` at the same length. Tested in the builder on Termux's `tree`
  and `jq` for arm (17 and 37 replacements, `dpkg-deb` reads both, no `com.termux` left).
  It needs `python3`, which the bootstrap has; without it apt prints a warning and installs
  unpatched.

What the probe found that the code follows: `account/read` reports
`requiresOpenaiAuth: true` even when signed in, so sign-in is shown only when `account` is
null; approval requests offer `accept`, an "always allow this command prefix" amendment and
`cancel`, not `decline` or `acceptForSession` (the card falls back to those three only when the
list is missing). The arm64 Codex is older (0.172.0) and has not been probed.

## Build

From Git Bash, with Docker Desktop running. `ARCH` is `aarch64` (default) or `arm`.

```
ARCH=arm OUT=tenrex-0.7-armv7.apk LAB_VERSION=0.7 bash run-app.sh   # APK, about 1 min
ARCH=arm bash run.sh                     # bootstrap packages, hours
VERSION=0.7 bash build-both.sh           # both bootstraps, then both APKs
```

### GitHub Actions

The desktop builder is out of service since 2026-12-04, so builds now come from GitHub Actions. The
public `tdotlab/codex-logged-in-armv7` repo (free minutes) builds the heavy parts and publishes
them as untested prereleases: `ci-bootstrap-<commit>` (both bootstrap zips, compiled from source
in three chained stages of under 5 h each) and `ci-codex-<version>-<revision>-<commit>` (the armv7
Codex). Its `bootstrap/bootstrap.sh` is a copy of this repo's, with `PKG` defaulting to
`com.tenrex`; keep the two in step. Here, `.github/workflows/apk.yml` only assembles the APKs:
it downloads the release assets named in `ci/apk.env`, takes the arm64 Codex 0.174.0 (pinned by
SHA-256), retargets both binaries, and runs `run-app.sh` in the builder image. Termux's repo has
since dropped 0.174.0 for 0.179.0, which links `libssl.so.4` (OpenSSL 4) and will not start on
`ci-bootstrap-f1cec3c` (OpenSSL 3). Until a newer bootstrap exists, `CODEX_AARCH64_RUN` points
at the 0.7.2 APK run: the workflow pulls `codex` and `codex-code-mode-host` out of its
`tenrex-arm64` artifact (kept until about March 2027), checks both hashes, and turns
`com.cdxlab` back into `com.termux` before retargeting. Unset it to fall back to the Termux deb. A push to `ci/apk.env` or the app sources builds both APKs as artifacts; a manual
run also publishes them as prerelease `tenrex-<version>`. CI has no armv7 code-mode host, so those
APKs fall back to direct tools.

`BOOTSTRAP_PKG` in `ci/apk.env` names the package the bootstrap was built for. When it differs
from `PKG` in `build-app.sh`, the workflow runs `rename-bootstrap.py OLD.zip NEW.zip OLD NEW`
first (about 15 s). It swaps the name byte for byte (same length only), repacks gzipped man
pages, fixes the MD5s in `var/lib/dpkg/info/*.md5sums`, and rewrites termux-am's `am.apk`
with a valid dex checksum and SHA-1. A new name must also sort between the same neighbours in
that dex's string table (`com.android.shell` < name < `com.termux`), or ART rejects `am`:
`com.tenrex` does, `com.tnxlab` would not. `ci-bootstrap-f1cec3c` is still the `com.cdxlab`
build; a bootstrap compiled for `com.tenrex` needs no rename (set `BOOTSTRAP_PKG` to it).

After the rename, `fix-bootstrap.py BOOTSTRAP.zip PREFIX ARCH DROP...` repairs two faults of
`ci-bootstrap-f1cec3c`: it ships `dpkg-perl`, which Depends on `clang` (not installed), so apt
refused every install ("Unmet dependencies"); and its second stage has empty
`TERMUX_PACKAGE_MANAGER`/`TERMUX_PACKAGE_ARCH`, so no postinst ran on first launch (no
editor/pager alternatives, no Python bytecode). `DROP_PACKAGES` in `ci/apk.env` lists what goes
(`dpkg-perl dpkg-scanpackages`); the script removes them as `dpkg --remove` would and sets
the two variables to `apt` and the arch. It refuses if a package that stays depends on one that
goes. Checked on both bootstraps (arm, aarch64). The real fix belongs in the bootstrap recipe
in `codex-logged-in-armv7`; until then this runs on every build.

An app updated in place keeps the prefix its first install made, so a phone that ran 0.7.3 still has
`dpkg-perl` after updating. `frontend/prefix/libexec/cdxlab/fix-prefix.sh` (run by the app after each
update, log in `var/log/cdxlab-fix-prefix.log`) removes it from an installed prefix the same way. The
apt hook (`99cdxlab-retarget`) skips with a warning if `retarget.py` is missing instead of failing
apt. Checked 0.7.5 in an emulated arm64 prefix (qemu, termux-docker rootfs): fresh bootstrap plus
second stage is clean and `apt install` works; an old-bootstrap prefix reproduces "Unmet
dependencies" and installs after the script runs.

`run-app.sh` copies `build-app.sh`, `frontend/` and `payload/` into the builder, runs the
build detached and waits. With `OUT` it copies the APK here and refuses to replace an
existing file. `LAB_VERSION` (major.minor[.patch], default 0.7) sets `versionName` `0.118.0+lab.<v>`
and a rising `versionCode` (1180000 + major*10000 + minor*100 + patch; builds up to 0.6 used
118000 + major*100 + minor, all lower). Log: `/home/builder/app.log`, exit code `/home/builder/app.exit`.

`payload/` (gitignored) holds the four binaries, stripped and already rewritten for
`com.tenrex` with `retarget.py`: `codex-aarch64` (Termux's package), `codex-armv7` (ours),
and `codex-code-mode-host-{aarch64,armv7}`. The code-mode hosts are optional; without one,
Codex uses direct tools.

`run.sh` creates the `cdxlab-builder` container, starts `bootstrap.sh` inside it detached,
then waits. Stopping the wait leaves the compile running. Log: `/home/builder/bootstrap.log`;
exit code: `/home/builder/bootstrap.exit`. Output: `bootstrap-<arch>.zip` in
`/home/builder/termux-packages`. Both architectures share one prefix, so switching needs the
cleanup step in `build-both.sh`.

The build is an ordinary unprivileged container. `bootstrap.sh` adds `openssl`,
`ca-certificates`, `git`, `ripgrep` and `proot-distro`, and makes three edits to the fetched
`termux-packages` tree: it copies the NDK toolchain where upstream uses fuse-overlayfs,
replaces the stale `bzip2` package name with `libbz2`, and exports the app paths to
`termux-tools`, whose configure otherwise falls back to `com.termux` and leaves `pkg` and the
login script pointing at the wrong app. The tree is fetched at upstream `master` unless
`TERMUX_PACKAGES_REF` is set; the first run used `b86aa10b` (2026-11-28).

After a rebuild, search the unpacked zip for `/data/data/com.termux`; a successful exit code
alone did not catch the `termux-tools` problem. Expected leftovers are comments, examples and
documentation in `termux-exec` and `proot-distro`, plus one error message in `proot`.

`build-app.sh` checks out `termux-app` at `8629e632` (`TERMUX_APP_REF`), adds the front end,
its manifest entry (`frontend/patch-manifest.py`) and the launcher icon (`frontend/res/`, an
adaptive icon over Termux's; the pre-Android 8 PNGs are still Termux's), renames everything, embeds the
bootstrap and the Codex assets, and builds a debug APK signed with Termux's public test key.
The only `com.termux` names left in the code are the third-party `termux-am-library` classes;
the assets are added after that check because `retarget.py` names `com.termux` on purpose.
It deletes `app/build` first and then checks that the APK contains the bootstrap: the native
build does not notice a changed bootstrap file, and one rebuild on 2026-11-28 silently
produced the previous APK.

## Remaining

For 0.7: rebuild the armv7 Codex with patches 11-14 (`../codex-termux-armv7`, where the
revision 3 changes are still uncommitted; delete the armv7 release `target` first, since the
disk-full runs may have left damaged artifacts), build `tenrex-0.7-armv7.apk` with it, install
on the A10e, and test the live chat features with `gpt-6-luna`. T installs on the S25.

Not checked on any 0.5+ build: the stop button, the DRAWER extra key's redirect, and the 9dp
default font on a fresh install. Termux seams still showing: the terminal's long-press menu
(copy, paste, More), Termux's own settings screen (reached from ours), and its dialogs.

Not done: NEON in the armv7 Codex (Rust 1.100 marks it unstable there); durations come from
the phone's clock rather than the server's `startedAtMs`/`completedAtMs`.

Bugs and requests waiting for the next version: [PACKAGES.md](PACKAGES.md).

## Audit and next build

Changes are batched into one phone compile: see [AUDIT.md](AUDIT.md).

## Patches

Exports of the commits after tag `armv7-0.174.0-alpha.9-2` in `codex-armv7-source`; edit
there, then re-export. `android-perf.patch` covers two commits. None is in the public build
repo or compiled into a phone `codex` yet. `v8-152.2.0-android-arm.patch` is different: it
patches the downloaded `v8` crate and lives only here.

- `notify-on-process-exit.patch`: Codex tells the model when a background command
  exits, instead of the model polling. Off by default: `--enable notify_on_process_exit`.
  On x86-64 with a mock model its 5 tests pass, plus the `codex-features` tests and 177
  related `codex-core` unit tests; 14 older `unified_exec` integration tests fail
  identically with and without it (sandbox cases in an unprivileged container).
- `hooks-review-dismissal.patch`: "Continue without trusting" is remembered (by hook
  key and hash, in `~/.codex/hooks_review_dismissed.json`) until a hook changes;
  disabled hooks never prompt; Esc skips without remembering.
- `android-perf.patch`: 30 fps redraw cap on Android (streaming keeps its 120 Hz commit
  tick) and an INFO-level diagnostic database on Android.
- `code-mode-armv7.patch` and `v8-152.2.0-android-arm.patch`: see Code mode below.

TUI tests on x86-64 (2026-11-28): 139 pass across `startup_hooks_review`,
`frame_rate_limiter` and `streaming`, including three new hook tests;
`android_filter_stops_at_info` passes in `codex-state`.

## Code mode

`code-mode/out/codex-code-mode-host` (SHA-256 `df2ac4fa...2994a7`, 41.5 MB, ELF32 ARM,
2026-11-28) is the second binary Codex looks for beside its executable. Built with
`code-mode/build-host.sh` (see Build containers below), about 2 h at 4 jobs the first time.

Runs on the A10e (2026-11-28), from `~/codex-lab-test/bin/` beside a copy of the installed
`codex`; `$PREFIX/bin` is unchanged. With `gpt-6-luna` under `codex exec`, JavaScript
executed correctly, a 200 million iteration loop took 525 ms (so the JIT works), the host
peaked at 21 MB resident, and a nested `exec_command` was rejected by the approval gate.
T then ran it in the interactive TUI the same day and reported that a script running
commands gave the expected output. Not tried: long sessions.

Install would be: copy it next to `codex` in `$PREFIX/bin`, `chmod +x`. With it present
patch 07's fallback no longer applies and `code_mode_only` models use it; if it breaks at
runtime they fail closed, and deleting the file restores direct tools.

What it took, all in the script: V8 152.2.0 from source (no armv7 prebuilt exists); the
crate's Android CPU mapping fixed for `arm`; no V8 sandbox (needs 64-bit pointer
compression); Temporal off (`Temporal` global missing; its Rust sources are not in the
crate); stand-ins for files the crate omits (NDK path, `android_ndk_version`, test-runner
`.pydeps`, ICU data, which Codex replaces at startup anyway); two 32-bit fixes in
rusty_v8 (cppgc 16-byte alignment, a `TypeId` alignment assert); i386 libc and libclang 21
in the container; linked at API 29 because Chromium builds V8 for it, so Android 10+.

`Temporal` and `WebAssembly` are both `undefined` in a code cell on the phone; why
`WebAssembly` is has not been checked.

## Build containers

`cdxlab-builder` (label `scratch=cdxlab`) and its volume `cdxlab-work` were deleted on
2026-11-28 to free disk, then recreated the same day for the front-end builds; the bootstraps
were copied back in from here. They are running now. `codex-wake` stays removed; its source
changes matched the saved repos, and the old build logs were kept on the desktop.

To rebuild `codex-code-mode-host`, make a new container from `codex-armv7-build` with:

- a `codex-armv7-source` checkout at `/src`, volume `codex-armv7-work` at `/work` (NDK and
  OpenSSL), and an empty volume at `/build`;
- as root, i386 libc and libclang 21 from apt.llvm.org (the script names the packages);
- a `cargo fetch` with `CARGO_HOME=/build/cargo`, since the script builds `--offline`.

`build-host.sh` recreates `/src/v8-armv7`. The first build compiles V8 again (about 2 h).

To recreate the builder without the hours-long compile, do not start with `run.sh`. Use its
`docker volume create`, `docker run` and `chown` lines, `docker cp` `bootstrap-<arch>.zip`
into `/home/builder/termux-packages`, then use `run-app.sh`.

## Docker resources

Kept: image `ghcr.io/termux/package-builder` (10 GB, pulled for this; remove when the
experiment ends), the `cdxlab-builder` container and `cdxlab-work` volume while the app is
being worked on. The desktop Codex build's `codex-armv7-build` image and `codex-armv7-work`
volume are also needed for the code-mode rebuild above.

`termux-app` is GPLv3-only. Anything distributed from it has to follow that.
