# Tenrex

An Android app: [Termux](https://github.com/termux/termux-app) renamed to `com.tenrex`
(ten characters, the same length as `com.termux`, so prebuilt binaries can be byte-patched),
with a native chat front end for the [Codex](https://github.com/openai/codex) CLI and Codex
itself inside. One activity, two tabs: Chat and Terminal, sharing one set of files and
packages. Also holds the build files and notes for unreleased 32-bit (armv7) Codex work.

Licensed GPLv3 (see `LICENSE`); the front end is Termux-derived. Status: 0.7.5, built by
CI, not yet run on a phone. APKs and bootstraps are never committed.

## Read next

| Doc | What it holds |
| --- | --- |
| [docs/STATUS.md](docs/STATUS.md) | What is true right now: versions, what was verified, known problems, next actions. |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | How the app, prefix and Codex fit together, class by class. |
| [docs/BUILD.md](docs/BUILD.md) | Building an APK locally and in GitHub Actions; bootstrap rename and repair. |
| [docs/GOTCHAS.md](docs/GOTCHAS.md) | Traps that already cost time. Read before changing the build. |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Why things are the way they are. |
| [docs/ROADMAP.md](docs/ROADMAP.md) | What is wanted next. |
| [docs/CODEX-ARMV7.md](docs/CODEX-ARMV7.md) | 32-bit Codex patches, code mode, and how to rebuild them. |
| [PACKAGES.md](PACKAGES.md) | Running list of what goes in the app and fixes waiting for the next version. |
| [AUDIT.md](AUDIT.md) | Notes from reading the Codex source for the 32-bit fork. |
| [AGENTS.md](AGENTS.md) | Short map and rules for agents working in this repo. |

## Quick facts

Termux base: `termux-app` pinned at `8629e632` (0.118.0). Version names look like
`0.118.0+lab.<LAB_VERSION>`; the code is `1180000 + major*10000 + minor*100 + patch`.
Both architectures are built: `arm` (armv7, `armeabi-v7a`) and `aarch64` (`arm64-v8a`).
The heavy inputs (bootstrap zips, armv7 Codex) come from prereleases of the public
`tdotlab/codex-logged-in-armv7`; this repo assembles the APK in about a minute of CI
(`.github/workflows/apk.yml`, inputs `ci/apk.env`). To build one, see
[docs/BUILD.md](docs/BUILD.md).

## Related repositories

`tdotlab/codex-logged-in-armv7` (public): bootstrap and armv7 Codex release recipe.
`tdotlab/codex-armv7-source` (private fork): Codex source plus the 32-bit patches.
`tdotlab/lemux`: the Hermes-agent sister app, built from the same Termux-fork method.
