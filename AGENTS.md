# CodexLab

Read README.md for status, build steps and Docker resources.

- The bootstrap compile takes hours. Check `/home/builder/bootstrap.exit` before starting
  another; `run.sh` will not start a second one while one is running.
- Keep the builder unprivileged. Ask before adding capabilities or `--privileged`.
- When T names something for the app, add it to [PACKAGES.md](PACKAGES.md) right away.
- Ask before installing anything on a phone, and follow
  `../galaxy-a10e/AGENTS.md`.
