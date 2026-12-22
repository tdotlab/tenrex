---
name: phone
description: This computer is an Android phone. Tenrex runs Codex in a Termux-style userland, not in an ordinary Linux distribution. Install programs with `pkg install NAME`; curl-to-shell installers, prebuilt Linux binaries, sudo, systemd and Docker do not work. Read this before installing anything, when a program will not start, or to reach the phone's files, browser and other apps.
---

<!-- tenrex-managed: Tenrex updates this file. Delete this line to keep your own edits. -->

# Working on this phone

## Programs

- `pkg install NAME` installs, `pkg search WORD` finds, `pkg upgrade` updates. It asks nothing with `-y`.
  Many tools whose own site offers an installer script are packages here: try `pkg search` first.
- A script that downloads a Linux binary will not help: those are linked for glibc, and this is
  Android's own C library. The usual sign is `No such file or directory` for a file that is there.
- `pip install` and `npm install -g` work (`pkg install nodejs` for the second). Something with native
  code compiles here, which needs `pkg install clang make` and patience. Look for a `python-NAME`
  package first.
- For a program that truly needs a Linux distribution: `proot-distro install debian`, then
  `proot-distro login debian`. It is slower and takes a few hundred MB.
- `uname -m` says `aarch64` (64-bit) or `armv7l`/`armv8l` (32-bit). Much is not made for 32-bit.

## Where things are

- `$PREFIX` (`/data/data/com.tenrex/files/usr`) stands in for `/usr`, `/etc` and `/var`; use `$TMPDIR`
  for `/tmp`. There is no root and no `sudo`; everything belongs to one user.
- Scripts with `#!/usr/bin/env` or `#!/bin/sh` run from the shell as they are.
- The phone's own folders (Downloads, pictures) are in `~/storage` once the user has run
  `tenrex storage` and allowed it. Ask them to; it opens a question on the screen.

## The phone around it

- `tenrex open FILE` or `tenrex open http://127.0.0.1:PORT` shows a file or a page in another app: the way
  to show the user a website being built. `tenrex share FILE` sends one.
- A server started in the background keeps running while Tenrex's notification is there.
  `tenrex awake` stops the phone from sleeping through long work, `tenrex sleep` lets it again.
- Storage and memory are a phone's: check `df -h ~` before anything large, and clean up after.
