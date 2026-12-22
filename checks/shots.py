#!/usr/bin/env python3
"""Carries the walk's pictures through a workflow log.

    shots.py pack FOLDER          print every picture as a small JPEG in base64
    shots.py unpack LOG FOLDER    write them back out of a saved log
"""
import base64
import glob
import io
import os
import re
import sys

if sys.argv[1] == "pack":
    from PIL import Image
    for f in sorted(glob.glob(os.path.join(sys.argv[2], "*.png"))):
        im = Image.open(f).convert("RGB")
        im = im.resize((540, im.height * 540 // im.width), Image.LANCZOS)
        jpg = io.BytesIO()
        im.save(jpg, "JPEG", quality=62)
        b = base64.b64encode(jpg.getvalue()).decode()
        name = os.path.basename(f)[:-4]
        for i in range(0, len(b), 4000):
            print("SHOT", name, b[i:i + 4000])
else:
    out = {}
    for line in open(sys.argv[2], errors="replace"):
        m = re.search(r"SHOT (\S+) (\S+)$", line.rstrip())
        if m:
            out[m[1]] = out.get(m[1], "") + m[2]
    os.makedirs(sys.argv[3], exist_ok=True)
    for name, b in out.items():
        open(os.path.join(sys.argv[3], name + ".jpg"), "wb").write(base64.b64decode(b))
        print(name)
