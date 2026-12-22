#!/usr/bin/env python3
"""A stand-in for the model, on the machine the emulator runs on. Codex in the app is the real one and
talks to this over the Responses API (walk.py's config.toml points it here), so the chat shows real
thinking, commands and approvals without an account.

    model.py LOG        listens on 8399 and keeps what it is asked in LOG
"""
import http.server
import json
import sys
import time

PORT = 8399
LOG = open(sys.argv[1], "a", buffering=1)


def think(*parts):
    return {"type": "reasoning", "summary": [{"type": "summary_text", "text": p} for p in parts]}


def run(cmd, **more):
    return {"type": "function_call", "name": "exec_command", "arguments": json.dumps(dict(cmd=cmd, **more))}


def say(text):
    return {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": text}]}


# What was asked -> what is done, one list per request of the turn.
ANSWERS = [
    ("room", [
        [think("**Looking at the home folder**\n\nThe question is what takes up *room* here, so I'll list the folder first and "
               "then measure the Linux side."), run("ls -la ~ | head -20")],
        [think("**Measuring**\n\nHidden folders can be the large ones. `du` settles it."), run("du -sh $PREFIX 2>/dev/null")],
        [say("Your home folder is nearly empty. The **Linux side** is what takes up room:\n\n"
             "- Programs and libraries, in `$PREFIX`\n- Codex itself, about a third of it\n\nNothing there is worth deleting.")],
    ]),
    ("tree", [
        [think("**Installing tree**\n\nThis is Termux's userland, so `pkg` is the way."),
         run("sleep 3; echo installed", sandbox_permissions="require_escalated", justification="Install the tree package?")],
        [say("`tree` is ready.")],
    ]),
]


class Model(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def do_GET(self):
        self.send_response(404)
        self.send_header("content-length", "0")
        self.end_headers()

    def event(self, e):
        self.wfile.write(("event: %s\ndata: %s\n\n" % (e["type"], json.dumps(e))).encode())
        self.wfile.flush()

    def do_POST(self):
        asked = json.loads(self.rfile.read(int(self.headers.get("content-length", 0))) or b"{}")
        LOG.write(json.dumps(asked) + "\n")
        items = asked.get("input", [])
        turns = [i for i, x in enumerate(items) if x.get("role") == "user"]
        said = json.dumps(items[turns[-1]]) if turns else ""
        step = sum(1 for x in items[turns[-1]:] if x.get("type", "").endswith("_output")) if turns else 0
        for word, steps in ANSWERS:
            if word in said:
                out = steps[min(step, len(steps) - 1)]
                break
        else:
            out = [say("Hello from the stand-in model.")]
        self.send_response(200)
        self.send_header("content-type", "text/event-stream")
        self.send_header("connection", "close")
        self.end_headers()
        self.event({"type": "response.created", "response": {"id": "r1"}})
        for n, item in enumerate(out):
            item = dict(item, id="i%d" % time.time_ns())
            if item["type"] == "function_call":
                item["call_id"] = "c%d" % time.time_ns()
            blank = dict(item, summary=[]) if "summary" in item else dict(item, content=[]) if "content" in item else item
            self.event({"type": "response.output_item.added", "output_index": n, "item": blank})
            for i, part in enumerate(item.get("summary", [])):
                self.event({"type": "response.reasoning_summary_part.added", "item_id": item["id"], "output_index": n, "summary_index": i})
                for w in part["text"].split(" "):
                    self.event({"type": "response.reasoning_summary_text.delta", "item_id": item["id"], "output_index": n,
                                "summary_index": i, "delta": w + " "})
                    time.sleep(0.12)
            for part in item.get("content", []):
                for w in part["text"].split(" "):
                    self.event({"type": "response.output_text.delta", "item_id": item["id"], "output_index": n, "content_index": 0, "delta": w + " "})
                    time.sleep(0.04)
            self.event({"type": "response.output_item.done", "output_index": n, "item": item})
        self.event({"type": "response.completed", "response": {"id": "r1", "usage": {
            "input_tokens": 4200, "input_tokens_details": None, "output_tokens": 80, "output_tokens_details": None, "total_tokens": 4280}}})
        self.close_connection = True


http.server.ThreadingHTTPServer(("0.0.0.0", PORT), Model).serve_forever()
