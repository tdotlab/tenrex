# CodexLab

Throwaway Android test app, Termux renamed to `com.cdxlab` (ten characters, the same length
as `com.termux`), plus the build files and notes for unreleased 32-bit Codex work. Private
repository: `tdotlab/codex-lab`. Codex source changes live as commits in
`tdotlab/codex-armv7-source` (local clone `../CodexArmv7Source`).

## Status

2026-11-28, label "Codex Lab", no Codex inside. Both include `proot-distro`; package name,
ABI, signature (32-bit) and embedded bootstrap checked. T opened both on 2026-11-28 and
reports they work; on the S25, proot-distro Debian with Hermes runs inside the arm64 one.
APKs and bootstraps are not in Git.

| File | Size | APK SHA-256 | Bootstrap SHA-256 |
| --- | --- | --- | --- |
| `codexlab-arm64-debug.apk` (`arm64-v8a`) | 154 MB | `65451780...d0bc2` | `bootstrap-aarch64.zip` `98476298...3e1a74` |
| `codexlab-armv7-debug.apk` (`armeabi-v7a`) | 148 MB | `3150c19a...f257ed` | `bootstrap-arm.zip` `0b9e65d2...41f3` |

## Build

From Git Bash, with Docker Desktop running. `ARCH` is `aarch64` (default) or `arm`:

```
ARCH=arm bash run.sh       # bootstrap packages, hours
ARCH=arm bash run-app.sh   # APK, a few minutes
bash build-both.sh         # both architectures in turn, copying results here
```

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

`build-app.sh` renames `termux-app` (first built from `8629e632`; it takes upstream's default
branch on a fresh clone), embeds the bootstrap and builds a debug APK signed with Termux's
public test key. The only `com.termux` names left in the code are the third-party
`termux-am-library` classes. Log: `/home/builder/app.log`; output:
`termux-app/app/build/outputs/apk/debug/` in the builder.

It deletes `app/build` first and then checks that the APK contains the bootstrap: the native
build does not notice a changed bootstrap file, and one rebuild on 2026-11-28 silently
produced the previous APK.

## Remaining

What the next build gets, and what the current one holds: [PACKAGES.md](PACKAGES.md).

Add Codex. The installed Codex binary holds four `com.termux`
strings; same-length byte patching is untested. Both apps' `sshd` default to port 8022, and
`openssh` is not in this bootstrap.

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

## Build containers (removed 2026-11-28)

`codex-wake`, `cdxlab-builder` and their volumes were deleted to free disk. Their source
changes were first compared with the saved repos (all matched), and the build logs are in
`C:\Users\ringd\tools\junk\cdxlab-build-logs-2026-11-28`. Neither rebuild below has been
tried since.

To rebuild `codex-code-mode-host`, make a new container from `codex-armv7-build` with:

- a `codex-armv7-source` checkout at `/src`, volume `codex-armv7-work` at `/work` (NDK and
  OpenSSL), and an empty volume at `/build`;
- as root, i386 libc and libclang 21 from apt.llvm.org (the script names the packages);
- a `cargo fetch` with `CARGO_HOME=/build/cargo`, since the script builds `--offline`.

`build-host.sh` recreates `/src/v8-armv7`. The first build compiles V8 again (about 2 h).

For an APK from a saved bootstrap, do not start with `run.sh`, which begins the hours-long
compile. Create the builder with the `docker volume create`, `docker run` and `chown`
lines from `run.sh`, `docker cp` `bootstrap-<arch>.zip` into
`/home/builder/termux-packages`, then use `run-app.sh`. It signs with the same public test
key, so the APK should upgrade the installed app. It clones `termux-app` at upstream's
default branch; the current APKs came from `8629e632`.

## Docker resources

Kept: image `ghcr.io/termux/package-builder` (10 GB, pulled for this; remove when the
experiment ends). The desktop Codex build's `codex-armv7-build` image and
`codex-armv7-work` volume are also needed for the first rebuild above.

`termux-app` is GPLv3-only. Anything distributed from it has to follow that.
