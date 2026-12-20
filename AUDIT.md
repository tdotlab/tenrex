# 32-bit Codex audit (2026-11-28)

Source read: 0.174.0-alpha.9 plus the release patches, in the `codex-wake` container (since
removed; the source is in `codex-armv7-source`).
Phone: a 32-bit ARMv7 test phone, read-only checks. Changes are compiled and tested on x86-64 only; nothing
has been run or benchmarked on the phone; the one change made there is under Hooks prompt.

## Hooks prompt

`config.toml` on the phone holds no hook trust records. "Continue without trusting" saves
nothing, so the prompt returns at every start. The four hooks are Supermemory's, all `node`
scripts: SessionStart, UserPromptSubmit, PreToolUse (auto-allows its read-only memory tools) and
Stop.

- "Trust all" is saved. The hash covers the event, matcher and command settings, not the script
  file, so a changed script stays trusted (`hooks/src/engine/discovery.rs`, `hook_hash`).
- Trusting makes them run. `node -e 0` alone takes about 0.6 s on this phone.
- By code reading, disabling a hook does not silence the prompt: `hook_needs_review`
  (`tui/src/hooks_rpc.rs`) ignores `enabled`.
- Turning the whole feature off empties the list (`hooks/src/registry.rs`, `list_hooks`).
  Checked on the phone through `codex app-server`, `hooks/list`: 4 untrusted hooks as configured,
  0 with `--disable hooks`. The TUI prompt itself was not run with the flag.
- No Supermemory login was found on the phone (no key in the SSH environment, no
  `credentials.json` under the home folder, four levels deep).
- Applied 2026-11-28 at the maintainer's word, on the phone: `hooks.json` renamed to `hooks.json.off`, the
  Supermemory server removed from `config.toml` (backup `config.toml.bak-2026-11-28`). `hooks/list`
  then returned 0 hooks.

## Lag

Measured: 1.7 GB RAM with about 1 GB of swap in use. One running Codex held 144 MB resident and
95 MB swapped, 27 threads. Idle `node` is about 23 MB, and the Supermemory MCP server is a `node`
process (its own memory was not measured). `codex --version` takes under 0.1 s. Idle CPU was not
measured: the process exited mid-sample.

| Cause | Evidence | Change |
| --- | --- | --- |
| Redraws capped at 120 fps; streaming commits on the same tick | `tui/src/tui/frame_rate_limiter.rs`, `COMMIT_ANIMATION_TICK` in `tui/src/app.rs` | 30 fps on Android |
| Status line redraws every 32 ms while working | `tui/src/status_indicator_widget.rs` | no build needed: `animations = false` under `[tui]` |
| Diagnostic database records TRACE | 10,489 rows spanning 6.9 h: 57% TRACE, 21% DEBUG; `state/src/log_db.rs` | INFO on Android (makes `/feedback` logs thinner) |
| Rust code built without NEON | target features are `+v7,+thumb2,+vfp3d16`; the CPU has NEON | `-C target-feature=+neon`; NDK r24+ already requires NEON |

The effect of each change on felt lag is unmeasured. The log change is probably small. Upstream
tracks the logging writes in openai/codex#29674.

Not worth chasing: the release profile (thin LTO, 4 codegen units) is the one upstream's
`Cargo.toml` sets.

## Code mode (missing from the build)

- Every model in the phone's cached list is `code_mode_only`, `gpt-6-luna` included. Patch 07
  drops them to direct tools.
- Only a second binary is missing. `v8` is not in `codex-cli`'s dependency graph; it belongs to
  `codex-code-mode-host`, which Codex looks for beside its own executable
  (`install-context/src/lib.rs`). The `code_mode_host` feature is on by default.
- rusty_v8 publishes no 32-bit ARM prebuilt (denoland/rusty_v8#1993), so V8 152.2.0 is built
  from source. Done 2026-11-28: the host binary cross-compiles and links (docs/CODEX-ARMV7.md, Code mode).
  crates.io `v8` was enough; OpenAI's fork was not needed. Only plugin UI isolates insist on
  the V8 sandbox (`code-mode-runtime/src/ui/mod.rs`), so those will refuse to start on 32-bit.
- Runs on the phone (2026-11-28, from a separate test folder): JIT works, 21 MB peak host
  memory in one small test, approvals still apply to nested commands. Numbers in docs/CODEX-ARMV7.md.

## Next build

Done in source and tested on x86-64 (commits in `codex-armv7-source`, exports in
`patches/`):

1. Remember "continue without trusting" until a hook changes; skip disabled hooks.
2. 30 fps cap on Android.
3. INFO-level diagnostic database on Android.
4. Exit-notice patch, renamed to `notify_on_process_exit`.
5. Code mode host binary.

Still to do at the phone compile: NEON (`-C target-feature=+neon` in the armv7 RUSTFLAGS of
the `codex` build). Then one compile of `codex` with patches 1-4, only on the maintainer's word.

Not yet audited: repeated config and certificate loading seen in the logs, memory use, the sandbox
fence.

# Front end audit (2026-11-29)

All of `frontend/java` read (about 5,000 lines) before 0.7. Fixed in 0.7:

- `Transcript.remove` left removed rows in its id index, dirty set and plan references, and
  notified the list once per row during bulk removal; it now clears all three, notifies once
  and updates the empty state.
- `CodexClient` kept the dead app-server's stdin after the process exited; a late write went
  to a closed pipe. It is cleared on exit.
- After answering a question card, every option dimmed; the picked one now stays bright.
- `SettingsSheet` used `Os.getpwuid`, which is not public API and failed to compile against
  the SDK; the SSH hint derives the `u0_aNNN` name from the uid instead.
- The drawer search showed snippets with line breaks; they are flattened to one line.

Checked and left alone: Back closes the drawer, then dictation, then Terminal to Chat, then
leaves (on the 32-bit test phone, 0.7); `/search` from the slash menu opens the drawer with the keyboard on
the search field (32-bit test phone). The thread-not-found retry, turn bookkeeping (`expectTurn`, the 5 s
give-up) and `thread/unsubscribe` on leave read correctly but need a signed-in session with a
restarted app-server to exercise, which was not done on the test phone.
