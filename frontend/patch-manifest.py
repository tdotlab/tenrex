#!/usr/bin/env python3
"""Cuts termux-app's manifest down to one activity, one service and the few parts behind it, and
adds what Tenrex needs (microphone, camera and file sharing). Runs on AndroidManifest.xml before
the package rename. Every cut is asserted.

sharedUserId stays as it is: Android refuses an update that changes it.
"""
import re
import sys

path = sys.argv[1]
s = open(path, encoding="utf-8").read()


def drop(pattern, what):
    global s
    s, n = re.subn(pattern, "", s, flags=re.S)
    assert n == 1, f"patch-manifest: expected one {what}, found {n}"


def swap(old, new):
    global s
    assert s.count(old) == 1, f"patch-manifest: expected one {old[:60]!r}, found {s.count(old)}"
    s = s.replace(old, new)


def element(tag, name):
    """A whole element, by its android:name, which comes first in it."""
    start = r'\n[ \t]*<%s\s+android:name="%s"' % (tag, re.escape(name))
    return r'%s(?:[^>]*/>|[^>]*(?<!/)>.*?</%s>)' % (start, tag)


# Termux's own pages, and the entry points for its plugin apps (they only work with Termux itself).
drop(element("activity", ".app.activities.HelpActivity"), "HelpActivity")
drop(element("activity", ".app.activities.SettingsActivity"), "SettingsActivity")
drop(element("activity", ".shared.activities.ReportActivity"), "ReportActivity")
drop(element("activity", ".app.api.file.FileReceiverActivity"), "FileReceiverActivity")
drop(element("activity-alias", ".app.api.file.FileShareReceiverActivity"), "FileShareReceiverActivity")
drop(element("activity-alias", ".app.api.file.FileViewReceiverActivity"), "FileViewReceiverActivity")
drop(element("activity-alias", ".HomeActivity"), "HomeActivity")
drop(element("receiver", ".shared.activities.ReportActivity$ReportActivityBroadcastReceiver"), "report receiver")
drop(element("service", ".app.RunCommandService"), "RunCommandService")
# Android TV: no banner, no second launcher entry.
drop(r'\n[ \t]*<intent-filter>\s*<action android:name="android.intent.action.MAIN" />\s*<category android:name="android.intent.category.LEANBACK_LAUNCHER" />\s*</intent-filter>', "TV launcher")
drop(r'\n[ \t]*<uses-feature\s+android:name="android.software.leanback"\s+android:required="false" />', "leanback feature")
swap('        android:banner="@drawable/banner"\n', "")

# Other apps can no longer ask for this one; termux-open's file provider still checks it.
swap('android:protectionLevel="dangerous"', 'android:protectionLevel="signature"')

swap('android:theme="@style/Theme.TermuxApp.DayNight.DarkActionBar"',
     'android:theme="@style/Theme.Tenrex"')
swap('android:theme="@style/Theme.TermuxActivity.DayNight.NoActionBar"', 'android:theme="@style/Theme.Tenrex"')

# Dictation.
swap('    <uses-permission android:name="android.permission.INTERNET" />\n',
     '    <uses-permission android:name="android.permission.INTERNET" />\n'
     '    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n')

# Android's share sheet: text and files go into the message box of the open chat.
swap('''            <meta-data
                android:name="android.app.shortcuts"''', '''            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="*/*" />
            </intent-filter>

            <meta-data
                android:name="android.app.shortcuts"''')

# Files the chat opens, shares, or lets the camera write: one grant at a time.
swap("    </application>", '''        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${TERMUX_PACKAGE_NAME}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/cdxlab_file_paths" />
        </provider>
    </application>''')

left = re.findall(r'<(?:activity|activity-alias|service|receiver|provider)\s+android:name="([^"]+)"', s)
want = [".app.TermuxActivity", ".filepicker.TermuxDocumentsProvider", ".app.TermuxOpenReceiver$ContentProvider",
        ".app.TermuxOpenReceiver", ".app.event.SystemEventReceiver", ".app.TermuxService",
        "androidx.core.content.FileProvider"]
assert left == want, f"patch-manifest: left with {left}"
s = re.sub(r"\n{3,}", "\n\n", s)
open(path, "w", encoding="utf-8", newline="\n").write(s)
