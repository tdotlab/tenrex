# Codex for 32-bit ARM (armv7)

The 32-bit side of the project: patches to the Codex CLI, the code-mode host, and how to
rebuild them. The Codex source itself lives in `tdotlab/codex-armv7-source` (private fork,
upstream `rust-v0.174.0-alpha.9` plus stacked commits); the public release recipe is
`tdotlab/codex-logged-in-armv7`. Edit patches in the source repo, then re-export here.

## Patches

Exports of the commits after tag `armv7-0.174.0-alpha.9-2` in `codex-armv7-source`; edit
there, then re-export. `android-perf.patch` covers two commits. All four are in the public build
repo as patches 11-14 and in its CI builds from revision 3 on, which no phone has run. `v8-152.2.0-android-arm.patch` is different: it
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

Runs on a 32-bit ARMv7 test phone (2026-11-28), from `~/codex-lab-test/bin/` beside a copy of the installed
`codex`; `$PREFIX/bin` is unchanged. With `gpt-6-luna` under `codex exec`, JavaScript
executed correctly, a 200 million iteration loop took 525 ms (so the JIT works), the host
peaked at 21 MB resident, and a nested `exec_command` was rejected by the approval gate.
The maintainer then ran it in the interactive TUI the same day and reported that a script running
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
changes matched the saved repos, and the old build logs were kept on the maintainer's desktop (not in Git).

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
being worked on. The earlier desktop Codex build's `codex-armv7-build` image and `codex-armv7-work`
volume are also needed for the code-mode rebuild above.

`termux-app` is GPLv3-only. Anything distributed from it has to follow that.
