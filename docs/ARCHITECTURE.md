# Architecture

How Tenrex is put together. For the build and CI side see [BUILD.md](BUILD.md); for the
traps that have already cost time see [GOTCHAS.md](GOTCHAS.md).

Tenrex is Termux (pinned at upstream `termux-app` `8629e632`, 0.118.0) with every `com.termux`
name rewritten to `com.tenrex` (same length, so prebuilt binaries can be byte-patched), a
native Java chat front end for the Codex CLI patched into `TermuxActivity`, and Codex itself
shipped inside the APK. There is one activity and one prefix; the terminal and the chat see the
same files and the same installed packages.

```
 APK (com.tenrex)
 +------------------------------------------------------------------+
 | TermuxActivity (patched to extend CodexChatActivity)             |
 |   header: Chat | Terminal pill        one drawer, two meanings   |
 |   Chat tab  -> Transcript / Composer / ServerRequests / pickers  |
 |   Terminal  -> Termux terminal-emulator + TerminalView, restyled |
 +------------------------------------------------------------------+
 | CodexClient: child process `codex app-server`, JSON-RPC on stdio |
 +------------------------------------------------------------------+
 | $PREFIX = Termux bootstrap (renamed) + CodexOverlay payload:     |
 |   bin/codex, bin/codex-code-mode-host, its OpenSSL in lib/ssl3,  |
 |   apt hook, retarget.py, skills/past-chats, sshd config          |
 +------------------------------------------------------------------+
```

Repo map (what lives where):

| Path | Role |
| --- | --- |
| `frontend/java/com/termux/app/codex/` | The chat front end, one file per piece. Written against `com.termux` names; `build-app.sh` renames the tree. |
| `frontend/patch-termux.py`, `frontend/patch-manifest.py` | Patch upstream `TermuxActivity` and `AndroidManifest.xml` (activity base class, FileProvider entry). |
| `frontend/prefix/` | Files copied into the prefix by `CodexOverlay` after each APK update (apt hook, `retarget.py`, `fix-prefix.sh`, skills, sshd config). |
| `frontend/res/` | Launcher icon and the FileProvider path file. |
| `frontend/test/` | Tests of the chat against a fake app-server, run on a computer; see [BUILD.md](BUILD.md). |
| `frontend/tools/probe-app-server.py` | Probe script used to learn the real `codex app-server` protocol. |
| `build-app.sh`, `run-app.sh` | Assemble the APK (inside a builder container locally, inside the same image in CI). |
| `bootstrap.sh`, `run.sh`, `build-both.sh` | Compile the Termux bootstrap from source (hours). In CI this lives in the public recipe repo; see BUILD.md. |
| `rename-bootstrap.py`, `fix-bootstrap.py`, `fetch-debs.py` | Bootstrap package rename, bootstrap repair, extra-deb fetcher. |
| `ci/apk.env`, `.github/workflows/apk.yml` | CI inputs and the APK workflow. |
| `ci/codex-aarch64.sh`, `ci/bundle-openssl.py`, `ci/elf.py` | Fetch the 64-bit Codex; give it its own OpenSSL. |
| `ci/check-apk.py`, `ci/start-prefix.sh`, `tests/` | What an APK must pass before upload; tests of the build scripts. |
| `patches/`, `code-mode/` | Unreleased 32-bit Codex work; see [CODEX-ARMV7.md](CODEX-ARMV7.md). |
| `AUDIT.md`, `PACKAGES.md` | Front-end audit notes and the running list of what goes in the app. |

## The app, piece by piece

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
  `frontend/test` runs it all against a fake app-server, without a phone or the Android SDK
  (see [BUILD.md](BUILD.md)).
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
- Approval modes (`ApprovalMode`): Codex keeps a chat's approval and sandbox policy in the
  chat's own file, so full access outlives a restart until something else is sent. Default
  therefore sends Codex's defaults back to a chat that has other settings. They come from
  `config.toml` and the folder's trust, and are learnt by starting an `ephemeral` chat with no
  settings and reading what it got. `/review` cannot carry them, so it is preceded by
  `thread/settings/update`.
- The open chat is an `OpenChat` object, replaced whenever another chat is opened. Every request
  keeps the one it was for: an answer that comes back after the user has moved on still sends the
  message it was waiting to send, but leaves the screen alone. Approvals and questions from a chat
  that is not open are left unanswered with a toast; the server repeats them after the
  `thread/resume` that opens the chat.
- Reconnecting: when `codex app-server` exits or unloads the open chat, the chat is marked
  detached and the next send reloads it with `thread/resume` first (a `thread not found`
  answer also triggers one reload and retry). Retried streams drop their half-written rows and
  show the retry in the status bar instead of a red line per attempt. Leaving a chat that is
  not working sends `thread/unsubscribe` so the server can unload it.
- SSH: `openssh` is in the bootstrap from 0.7.6. For a bootstrap without it the APK carries
  Termux's package and the libraries it lacks (`fetch-debs.py`, verified against the index's
  SHA-256 and retargeted), and the app installs them with `dpkg` after each update (log
  `var/log/cdxlab-packages.log`). `sshd` listens on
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
