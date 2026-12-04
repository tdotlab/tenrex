---
name: past-chats
description: Search and read the user's earlier Codex chats on this phone. Use when they ask what was said or done before, mention "last time", "that chat", "we talked about", or want something found in their chat history.
---

<!-- tenrex-managed: Tenrex updates this file. Delete this line to keep your own edits. -->

# Past chats

Every chat is saved as a rollout file, one JSON object per line:

- `~/.codex/sessions/YYYY/MM/DD/rollout-<time>-<id>.jsonl`
- `~/.codex/archived_sessions/` for archived chats

Files older than seven days are compressed to `.jsonl.zst`. Always search both forms.

## Find a chat

`rg -z` reads the compressed files too. Search the user's and Codex's words, newest first:

```sh
rg -z -i -l 'WORDS' ~/.codex/sessions ~/.codex/archived_sessions | sort -r | head -20
```

Narrow by date with the folder path (`~/.codex/sessions/2026/11`), or show the matching
lines with `rg -z -i -o '.{0,120}WORDS.{0,120}'`.

## Read one

Each line is `{"timestamp", "type", "payload"}`. The conversation itself is in
`event_msg` lines whose `payload.type` is `user_message` or `agent_message`; the text is
`payload.message`. The first line (`session_meta`) has the folder (`cwd`) and start time.

```sh
f=PATH; case $f in *.zst) zstd -dcq "$f";; *) cat "$f";; esac \
  | rg '"type":"(user_message|agent_message)"'
```

Rollouts can be large: filter like this rather than printing whole files.

## Rules

Quote briefly and say which chat and date it came from. These files can hold anything the
user typed, keys included: never repeat a secret from them.
