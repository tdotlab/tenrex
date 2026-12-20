# Tenrex: agent map

Start with [docs/STATUS.md](docs/STATUS.md) (what is true now), then
[docs/BUILD.md](docs/BUILD.md) and [docs/GOTCHAS.md](docs/GOTCHAS.md) before touching the
build. [README.md](README.md) lists every doc.

- Work is batched into versions; do not build one APK per fix. Push work-in-progress to
  GitHub as you go: cloud containers are throwaway and nothing survives unpushed.
- The bootstrap compile takes hours and runs in CI (public recipe repo). If you run it
  locally, check `/home/builder/bootstrap.exit` first; `run.sh` will not start a second one.
- Keep the builder unprivileged. Ask before adding capabilities or `--privileged`.
- When the maintainer names something for the app, add it to [PACKAGES.md](PACKAGES.md) at
  once.
- Ask before installing anything on a phone.
- This repo may be public: no personal details in code, docs or commits.
- When something material changes (version, CI inputs, known problems), update
  docs/STATUS.md in the same commit. Fix the existing doc; do not add a duplicate.
