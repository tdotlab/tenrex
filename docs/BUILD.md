# Build and CI

How to produce a Tenrex APK, where each input comes from, and how to check it. Read
[GOTCHAS.md](GOTCHAS.md) before changing anything here.

## Build

Local path (any machine with Docker and bash; this was the original route, now secondary to CI). `ARCH` is `aarch64` (default) or `arm`.

```
ARCH=arm OUT=tenrex-0.8.0-armv7.apk LAB_VERSION=0.8.0 bash run-app.sh   # APK, about 1 min
ARCH=arm bash run.sh                     # bootstrap packages, hours
VERSION=0.8.0 bash build-both.sh           # both bootstraps, then both APKs
```

### GitHub Actions

The maintainer's desktop builder has been out of service since 2026-12-04 (hardware fault), so builds now come from GitHub Actions. The
public `tdotlab/codex-logged-in-armv7` repo (free minutes) builds the heavy parts and publishes
them as untested prereleases: `ci-bootstrap-<commit>` (both bootstrap zips, compiled from source
in three chained stages of under 5 h each) and `ci-codex-<version>-<revision>-<commit>` (the armv7
Codex). Its `bootstrap/bootstrap.sh` is the same file as this repo's, with `PKG` defaulting to
`com.tenrex`; keep the two in step. Here, `.github/workflows/apk.yml` only assembles the APKs:
it downloads the release assets named in `ci/apk.env`, takes the arm64 Codex 0.174.0 (pinned by
SHA-256), retargets both binaries, and runs `run-app.sh` in the builder image. A push to
`main` that touches `ci/apk.env` or the app sources builds both APKs as artifacts (kept 30 days); on
any other branch it does so only when the commit message has `[apk]`. A manual run also
publishes them as prerelease `tenrex-<version>`. CI has no armv7 code-mode host, so those APKs
fall back to direct tools.

Termux's repo has dropped the arm64 0.174.0 for 0.179.0, which links OpenSSL 4 (`libssl.so.4`);
our bootstraps have OpenSSL 3. `ci/codex-aarch64.sh` therefore takes `codex` and
`codex-code-mode-host` from this repo's release `CODEX_AARCH64_TAG`, or, while that does not
exist, out of the `tenrex-arm64` artifact of run `CODEX_AARCH64_RUN` (kept until March 2027),
and checks both hashes. `.github/workflows/codex-aarch64.yml` makes the release from the
artifact on the first push to `main` that touches it. The binaries carry `com.cdxlab`, which the
workflow turns back into `com.termux` before retargeting.

That arm64 Codex loads `libssl.so.3` from the prefix, which `pkg upgrade` replaces with
OpenSSL 4. `ci/bundle-openssl.py` copies the bootstrap's two OpenSSL libraries to
`$PREFIX/lib/ssl3` and points the binaries there (their run path, edited in place). The armv7
Codex has OpenSSL linked in from revision 4.

Two checks run on each APK before it is uploaded. `ci/check-apk.py APK BOOTSTRAP.zip` reads the
files: every dependency present, second stage filled in, every library Codex needs found.
`ci/start-prefix.sh APK BOOTSTRAP.zip ARCH` installs them in Termux's docker image under QEMU as
a first launch does, then starts Codex (and a chat over the app-server), apt and sshd, and
Codex once more with the prefix's OpenSSL removed.

### Tests

```
gradle -p frontend/test test          # the chat against a fake app-server; JDK 17 to 21, no Android SDK
python3 -m unittest discover tests    # the build scripts
```

`.github/workflows/checks.yml` runs both on pull requests. `frontend/test` compiles the real
`frontend/java` with small stand-ins for the androidx and Termux classes it touches, and runs it
in Robolectric.

### The walk

`.github/workflows/walk.yml` goes through the app on emulators on every push to a branch that
changes it (`checks/walk.py`): too little storage, setup, sign-in page, a chat with thinking,
commands and an approval, settings, the terminal, swiping the app away, sharing into it, a crash and
Quit; and an update from the version before with a chat in it. It fails if the word Termux shows
anywhere. Codex is the real one; `checks/model.py` stands in for the model, so nothing is signed in.

| Walk | Linux side | Codex | Android |
| --- | --- | --- | --- |
| new install, update | Termux's official x86_64 bootstrap, renamed | OpenAI's static Linux build of the same version | 15 |
| 32-bit, 32-bit terminal | ours for `arm` | ours for armv7 | 11, 720x1560 |

The 32-bit ones run ARM programs through QEMU on an Intel emulator (`checks/arm-emulator.sh`). ARM
native code cannot open a terminal there, so the second has that one small library in Intel. It takes
SELinux being permissive, so a denial that only a real phone gives would not show. The pictures are
in the log; `python3 checks/shots.py unpack LOG FOLDER` writes them out.

### The bootstrap

`BOOTSTRAP_PKG` in `ci/apk.env` names the package the bootstrap was built for. When it differs
from `PKG` in `build-app.sh`, the workflow runs `rename-bootstrap.py OLD.zip NEW.zip OLD NEW`
first (about 15 s). It swaps the name byte for byte (same length only), repacks gzipped man
pages, fixes the MD5s in `var/lib/dpkg/info/*.md5sums`, and rewrites termux-am's `am.apk`
with a valid dex checksum and SHA-1. A new name must also sort between the same neighbours in
that dex's string table (`com.android.shell` < name < `com.termux`), or ART rejects `am`:
`com.tenrex` does, `com.tnxlab` would not. `ci-bootstrap-f1cec3c` is a `com.cdxlab` build;
later ones are compiled for `com.tenrex` and need no rename.

After the rename, `fix-bootstrap.py BOOTSTRAP.zip PREFIX ARCH DROP...` repairs two faults of
`ci-bootstrap-f1cec3c`: it ships `dpkg-perl`, which Depends on `clang` (not installed), so apt
refused every install ("Unmet dependencies"); and its second stage has empty
`TERMUX_PACKAGE_MANAGER`/`TERMUX_PACKAGE_ARCH`, so no postinst ran on first launch (no
editor/pager alternatives, no Python bytecode). `DROP_PACKAGES` lists what goes
(`dpkg-perl dpkg-scanpackages` for that bootstrap); the script removes them as `dpkg --remove` would and sets
the two variables to `apt` and the arch. It refuses if a package that stays depends on one that
goes. The recipe has both fixes since 2026-12-21, so on later bootstraps the script finds
nothing to do.

An app updated in place keeps the prefix its first install made, so a phone that ran 0.7.3 still has
`dpkg-perl` after updating. `frontend/prefix/libexec/cdxlab/fix-prefix.sh` (run by the app after each
update, log in `var/log/cdxlab-fix-prefix.log`) removes it from an installed prefix the same way. The
apt hook (`99cdxlab-retarget`) skips with a warning if `retarget.py` is missing instead of failing
apt. Checked 0.7.5 in an emulated arm64 prefix (qemu, termux-docker rootfs): fresh bootstrap plus
second stage is clean and `apt install` works; an old-bootstrap prefix reproduces "Unmet
dependencies" and installs after the script runs.

`run-app.sh` copies `build-app.sh`, `frontend/` and `payload/` into the builder, runs the
build detached and waits. With `OUT` it copies the APK here and refuses to replace an
existing file. `LAB_VERSION` (major.minor[.patch]) is the `versionName` (`0.118.0+lab.<v>` until 0.7.6)
and sets a rising `versionCode` (1180000 + major*10000 + minor*100 + patch; builds up to 0.6 used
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
`ca-certificates`, `git`, `ripgrep`, `proot-distro`, `openssh` and `python`, and edits the fetched
`termux-packages` tree (all of it in `docs/BOOTSTRAP-RECIPE.md` of the recipe repo). Among others it copies the NDK toolchain where upstream uses fuse-overlayfs,
replaces the stale `bzip2` package name with `libbz2`, and exports the app paths to
`termux-tools`, whose configure otherwise falls back to `com.termux` and leaves `pkg` and the
login script pointing at the wrong app; and it packs only the packages asked for and their
dependencies, where upstream's script takes every package the compile produced. The tree is fetched at upstream `master` unless
`TERMUX_PACKAGES_REF` is set; the first run used `b86aa10b` (2026-11-28).

After a rebuild, search the unpacked zip for `/data/data/com.termux`; a successful exit code
alone did not catch the `termux-tools` problem. Expected leftovers are comments, examples and
documentation in `termux-exec` and `proot-distro`, plus one error message in `proot`.

`build-app.sh` checks out `termux-app` at `8629e632` (`TERMUX_APP_REF`), applies `frontend/`
(`apply.sh`: strip, hook, our code and resources), renames everything, adds the bootstrap as the
stored asset `bootstrap.zip` with its unpacked size, and the Codex assets, and builds a debug APK
signed with Termux's public test key. Every edit to upstream's files is asserted, so a new
`TERMUX_APP_REF` fails loudly instead of leaving a seam. The only `com.termux` names left in the code
are the third-party `termux-am-library` classes; the assets are added after that check because
`retarget.py` names `com.termux` on purpose.
It then checks that the APK holds exactly the bootstrap it was given.
