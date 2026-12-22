# Roadmap

What is wanted, roughly in order. Edit freely; the maintainer's current word beats this file.
Model hints are for whoever picks the work up: Opus-class for toolchain, linker and
cross-compile debugging; Sonnet-class for normal app and CI work; Haiku-class for doc edits.

## Now

Phone-test 0.7.6 (fresh install, 64-bit and 32-bit). Needs a person with a phone; an agent
cannot do it. What to look at: STATUS.md, Next actions.

## Next

A newer arm64 Codex needs a bootstrap with OpenSSL 4 (`libssl.so.4`): bump
`TERMUX_PACKAGES_REF` in the recipe repo, rebuild (about an hour), then point
`ci/codex-aarch64.sh` and `CODEX_AARCH64_*` at the new Termux package. `ci/bundle-openssl.py` keeps
Codex's own copy either way. Opus-class.

## Later

NEON in the armv7 Codex (Rust 1.100 marks it unstable on that target). Server-side
timestamps for turn durations (`startedAtMs`/`completedAtMs`). Replace the remaining Termux
seams (terminal long-press menu, settings screen, dialogs). Keep the Codex fork current with
upstream (steps in `ARMV7.md` in `codex-armv7-source`). A system QEMU for the 32-bit
Termux (user-mode `qemu-user-static` works on the old phone; system emulation is untried).

## Not planned

The Hermes agent app is a separate project (Lemux, `tdotlab/lemux`) and stays out of this
APK.
