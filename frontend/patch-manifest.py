"""Adds the Codex chat activity as its own launcher entry and renames the terminal's entry.
Runs on termux-app's AndroidManifest.xml before the package rename."""
import sys

path = sys.argv[1]
s = open(path).read()

anchor = '        <activity\n            android:name=".app.TermuxActivity"'
assert s.count(anchor) == 1, "TermuxActivity not found"
codex = """        <activity
            android:name=".app.CodexActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|smallestScreenSize|density|screenLayout|keyboard|keyboardHidden|navigation"
            android:label="Codex Lab"
            android:launchMode="singleTask"
            android:resizeableActivity="true"
            android:taskAffinity="com.termux.codex"
            android:theme="@android:style/Theme.Material.NoActionBar"
            android:windowSoftInputMode="adjustResize"
            tools:targetApi="n">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

"""
s = s.replace(anchor, codex + anchor)

i = s.index('android:name=".app.TermuxActivity"')
old = 'android:label="@string/application_name"'
j = s.index(old, i)
s = s[:j] + 'android:label="Lab Terminal"' + s[j + len(old):]
open(path, "w").write(s)
