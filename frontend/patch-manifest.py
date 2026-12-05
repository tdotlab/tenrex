"""Adds the microphone permission for chat dictation, and the FileProvider the chat
uses to open and share files and to let the camera write a photo. Runs on
termux-app's AndroidManifest.xml before the package rename. The chat lives in
TermuxActivity (see patch-termux.py), so there is no second activity or launcher
entry."""
import sys

path = sys.argv[1]
s = open(path).read()
anchor = '    <uses-permission android:name="android.permission.INTERNET" />\n'
assert s.count(anchor) == 1, "INTERNET permission not found"
if "android.permission.RECORD_AUDIO" not in s:
    s = s.replace(anchor, anchor + '    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n')

# Termux's own .files provider needs allow-external-apps; this one only hands out the
# files the chat chooses, one grant at a time.
provider = (
    '        <provider\n'
    '            android:name="androidx.core.content.FileProvider"\n'
    '            android:authorities="${TERMUX_PACKAGE_NAME}.fileprovider"\n'
    '            android:exported="false"\n'
    '            android:grantUriPermissions="true">\n'
    '            <meta-data\n'
    '                android:name="android.support.FILE_PROVIDER_PATHS"\n'
    '                android:resource="@xml/cdxlab_file_paths" />\n'
    '        </provider>\n'
)
if ".fileprovider" not in s:
    assert s.count("    </application>") == 1, "</application> not found"
    s = s.replace("    </application>", provider + "    </application>")
open(path, "w", newline="\n").write(s)
