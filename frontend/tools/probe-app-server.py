"""Drives `codex app-server` through one small turn and prints the protocol traffic in
outline (method names, item types and key names; no account details, no text bodies).
Used to check the chat front end against a real server. Ephemeral thread, model required.

    python3 probe-app-server.py MODEL [EFFORT]
"""
import json
import subprocess
import sys
import threading
import time

model = sys.argv[1]
effort = sys.argv[2] if len(sys.argv) > 2 else "low"
p = subprocess.Popen(["codex", "app-server"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                     stderr=subprocess.DEVNULL, text=True, bufsize=1)
lock = threading.Lock()
pending = {}
next_id = [1]
done = threading.Event()
seen = set()


def send(msg):
    with lock:
        p.stdin.write(json.dumps(msg) + "\n")
        p.stdin.flush()


def request(method, params, cb=None):
    i = next_id[0]
    next_id[0] += 1
    pending[i] = (method, cb)
    send({"id": i, "method": method, "params": params})


def outline(o, depth=0):
    if isinstance(o, dict):
        if depth > 1:
            return "{" + ",".join(sorted(o)) + "}"
        return "{" + ", ".join("%s: %s" % (k, outline(v, depth + 1)) for k, v in sorted(o.items())) + "}"
    if isinstance(o, list):
        return "[%d]" % len(o) + (outline(o[0], depth + 1) if o else "")
    if isinstance(o, str):
        return "str(%d)" % len(o)
    return type(o).__name__ if o is not None else "null"


def on_turn(r, e):
    print("turn/start ->", "ERROR " + str(e) if e else outline(r))


def on_thread(r, e):
    if e:
        print("thread/start ERROR", e)
        done.set()
        return
    print("thread/start ->", outline(r))
    tid = r["thread"]["id"]
    request("turn/start", {
        "threadId": tid,
        "input": [{"type": "text", "text": "Run the shell command `echo probe` and then reply with the single word: done", "text_elements": []}],
        "clientUserMessageId": "probe-1",
        "model": model,
        "effort": effort,
        "approvalPolicy": "untrusted",
        "summary": "auto",
    }, on_turn)


def on_account(r, e):
    print("account/read ->", "ERROR %s" % e if e else "account %s, requiresOpenaiAuth %s" % (
        "present" if r.get("account") else "null", r.get("requiresOpenaiAuth")))
    request("model/list", {"limit": 100}, lambda r, e: print(
        "model/list ->", "ERROR %s" % e if e else [m.get("model") for m in r.get("data", [])]))
    request("account/rateLimits/read", {}, lambda r, e: print(
        "rateLimits ->", "ERROR %s" % e if e else outline(r.get("rateLimits"))))
    request("thread/list", {"limit": 3, "sortKey": "updated_at"}, lambda r, e: print(
        "thread/list ->", "ERROR %s" % e if e else outline(r)))
    request("thread/start", {"model": model, "cwd": "/data/data/com.termux/files/home",
                             "ephemeral": True}, on_thread)


def reader():
    for line in p.stdout:
        line = line.strip()
        if not line.startswith("{"):
            continue
        m = json.loads(line)
        if "id" in m and "method" not in m:
            method, cb = pending.pop(m["id"], (None, None))
            if cb:
                cb(m.get("result"), m.get("error"))
            continue
        method = m.get("method")
        params = m.get("params") or {}
        if "id" in m:
            print("SERVER REQUEST", method, outline(params))
            if method.endswith("requestApproval"):
                send({"id": m["id"], "result": {"decision": "accept"}})
            else:
                send({"id": m["id"], "error": {"code": -32000, "message": "probe"}})
            continue
        key = method
        if method in ("item/started", "item/completed"):
            item = params.get("item", {})
            key = method + " " + item.get("type", "?")
            if key not in seen:
                print(key, outline(item))
        elif key not in seen:
            print(method, outline(params))
        seen.add(key)
        if method == "turn/completed":
            print("turn status:", params.get("turn", {}).get("status"))
            done.set()


threading.Thread(target=reader, daemon=True).start()
request("initialize", {"clientInfo": {"name": "codex_lab_probe", "title": "Codex Lab probe", "version": "0"},
                       "capabilities": {"experimentalApi": True}},
        lambda r, e: (send({"method": "initialized"}), request("account/read", {}, on_account)))
done.wait(180)
p.terminate()
print("finished" if done.is_set() else "timed out")
