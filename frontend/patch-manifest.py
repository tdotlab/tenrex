"""Adds the microphone permission for chat dictation. Runs on termux-app's
AndroidManifest.xml before the package rename. The chat lives in TermuxActivity
(see patch-termux.py), so there is no second activity or launcher entry."""
import sys

path = sys.argv[1]
s = open(path).read()
anchor = '    <uses-permission android:name="android.permission.INTERNET" />\n'
assert s.count(anchor) == 1, "INTERNET permission not found"
if "android.permission.RECORD_AUDIO" not in s:
    s = s.replace(anchor, anchor + '    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n')
open(path, "w", newline="\n").write(s)
