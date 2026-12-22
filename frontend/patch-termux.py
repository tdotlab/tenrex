#!/usr/bin/env python3
"""Strip termux-app down to what Tenrex is built on, and hook Tenrex into what is left.

What stays is the part that makes this a computer: the terminal emulator and the view that paints
it, the foreground service that holds shells and background programs, the shell environment, and
the small pieces behind termux-open, termux-am and Android's file picker. Termux's own activity,
settings, help, reports, dialogs, plugin entry points and their resources go; frontend/java holds
Tenrex's. Run by apply.sh on the termux-app checkout (argument: its root), before the rename.
Every anchor is asserted: an upstream change fails the build instead of half-patching.
The sister app, Lemux (tdotlab/lemux), is cut out of termux-app the same way; a fix to an anchor
here probably belongs there too.
"""
import os
import re
import shutil
import sys

root = sys.argv[1]
src = ""


def sub(old, new, count=1):
    global src
    n = src.count(old)
    assert n == count, f"patch-termux: expected {count} of {old[:60]!r}, found {n}"
    src = src.replace(old, new)


def patch_file(rel, edits):
    global src
    path = f"{root}/{rel}"
    src = open(path, encoding="utf-8").read()
    for old, new in edits:
        sub(old, new)
    open(path, "w", encoding="utf-8", newline=chr(10)).write(src)


def cut(rel, start, end, new=""):
    """Replaces everything from start up to (not including) end, each of which must occur once."""
    global src
    path = f"{root}/{rel}"
    src = open(path, encoding="utf-8").read()
    assert src.count(start) == 1, f"patch-termux: {rel}: start {start[:60]!r} found {src.count(start)} times"
    a = src.index(start)
    b = src.find(end, a + len(start))
    assert b > a, f"patch-termux: {rel}: end {end[:60]!r} not found"
    src = src[:a] + new + src[b:]
    open(path, "w", encoding="utf-8", newline=chr(10)).write(src)


APP = "app/src/main/java/com/termux"
SHARED = "termux-shared/src/main/java/com/termux/shared"

# ---------------------------------------------------------------- what goes

# TermuxActivity and TermuxTerminalSessionActivityClient go too, but Tenrex has its own under the
# same names (apply.sh copies those in after this runs).
GONE = [
    f"{APP}/app/TermuxActivity.java",
    f"{APP}/app/TermuxInstaller.java",
    f"{APP}/app/RunCommandService.java",
    f"{APP}/app/activities",
    f"{APP}/app/api",
    f"{APP}/app/fragments",
    f"{APP}/app/models",
    f"{APP}/app/terminal/TermuxActivityRootView.java",
    f"{APP}/app/terminal/TermuxSessionsListViewController.java",
    f"{APP}/app/terminal/TermuxTerminalSessionActivityClient.java",
    f"{APP}/app/terminal/TermuxTerminalViewClient.java",
    f"{APP}/app/terminal/io",
    "app/src/main/cpp",
    "app/src/main/res/layout",
    "app/src/main/res/xml",
    "app/src/main/res/values-night",
    "app/src/main/res/values/attrs.xml",
    "app/src/main/res/values/colors.xml",
    "app/src/main/res/values/styles.xml",
    "app/src/main/res/values/themes.xml",
    "app/src/main/res/drawable",
    "app/src/main/res/mipmap-hdpi", "app/src/main/res/mipmap-mdpi", "app/src/main/res/mipmap-xhdpi",
    "app/src/main/res/mipmap-xxhdpi", "app/src/main/res/mipmap-xxxhdpi",
    "app/src/test/java/com/termux",
]
for rel in GONE:
    path = f"{root}/{rel}"
    assert os.path.exists(path), f"patch-termux: {rel} is gone already"
    shutil.rmtree(path) if os.path.isdir(path) else os.remove(path)

# ---------------------------------------------------------------- the terminal's look

# The terminal's colours: the app's background and text instead of pure black and white
# (foreground, background, cursor). A colors.properties file still overrides them.
patch_file("terminal-emulator/src/main/java/com/termux/terminal/TerminalColorScheme.java", [
    ("        0xffffffff, 0xff000000, 0xffffffff};", "        0xffececec, 0xff0f0f0f, 0xffececec};"),
])

# Default font 9dp instead of 12dp: about 66 columns on a 360dp phone instead of 49.
# Pinch-zoom still changes it and is remembered.
patch_file("termux-shared/src/main/java/com/termux/shared/termux/settings/preferences/TermuxAppSharedPreferences.java", [
    ("int defaultFontSize = Math.round(12 * dipInPixels);", "int defaultFontSize = Math.round(9 * dipInPixels);"),
])

# Extra keys: one slim row instead of two. HOME, END, PGUP and PGDN move to swipe-up popups on
# the arrows, | and ~ on - and /. An extra-keys line in termux.properties still overrides.
patch_file("termux-shared/src/main/java/com/termux/shared/termux/settings/properties/TermuxPropertyConstants.java", [
    ("""    public static final String DEFAULT_IVALUE_EXTRA_KEYS = "[['ESC','/',{key: '-', popup: '|'},'HOME','UP','END','PGUP'], ['TAB','CTRL','ALT','LEFT','DOWN','RIGHT','PGDN']]"; // Double row""",
     """    public static final String DEFAULT_IVALUE_EXTRA_KEYS = "[['ESC','TAB','CTRL','ALT',{key: '-', popup: '|'},{key: '/', popup: '~'},{key: 'LEFT', popup: 'HOME'},{key: 'DOWN', popup: 'PGDN'},{key: 'UP', popup: 'PGUP'},{key: 'RIGHT', popup: 'END'}]]"; // Tenrex: single row"""),
])

# Ctrl and Alt show that they are held: a lit key, not only a slightly whiter label.
patch_file(f"{SHARED}/termux/extrakeys/SpecialButtonState.java", [
    ("            button.setTextColor(value ? mExtraKeysView.getButtonActiveTextColor() : mExtraKeysView.getButtonTextColor());",
     """            button.setTextColor(value ? mExtraKeysView.getButtonActiveTextColor() : mExtraKeysView.getButtonTextColor());
            button.setBackgroundColor(value ? mExtraKeysView.getButtonActiveBackgroundColor() : mExtraKeysView.getButtonBackgroundColor());"""),
])
patch_file(f"{SHARED}/termux/extrakeys/ExtraKeysView.java", [
    ("""                        case MotionEvent.ACTION_UP:
                            view.setBackgroundColor(mButtonBackgroundColor);
                            stopScheduledExecutors();
""", """                        case MotionEvent.ACTION_UP:
                            view.setBackgroundColor(mButtonBackgroundColor);
                            stopScheduledExecutors();
                            // Tenrex: a key locked by a long press stays lit
                            if (isSpecialButton(buttonInfo) && mSpecialButtons.get(SpecialButton.valueOf(buttonInfo.getKey())).isActive)
                                view.setBackgroundColor(mButtonActiveBackgroundColor);
"""),
])

# Before a shell has started the view is the app's background, not a black flash.
patch_file("terminal-view/src/main/java/com/termux/view/TerminalView.java", [
    ("            canvas.drawColor(0XFF000000);", "            canvas.drawColor(0XFF0F0F0F);"),
])

# ---------------------------------------------------------------- the service

SERVICE = f"{APP}/app/TermuxService.java"
patch_file(SERVICE, [
    # codex/Terminals binds to it from another package.
    ("    class LocalBinder extends Binder {", "    public class LocalBinder extends Binder {"),
    ("""        runStartForeground();

        SystemEventReceiver.registerPackageUpdateEvents(this);
""", """        com.termux.app.codex.Background.attach(this);
        runStartForeground();

        SystemEventReceiver.registerPackageUpdateEvents(this);
"""),
    ("""        SystemEventReceiver.unregisterPackageUpdateEvents(this);

        runStopForeground();
""", """        SystemEventReceiver.unregisterPackageUpdateEvents(this);

        com.termux.app.codex.Background.detach(this);
        runStopForeground();
"""),
    # Quit stops Codex and SSH as well as the shells, and the service goes once it has.
    ("""        mWantsToStop = true;
        killAllTermuxExecutionCommands();
        requestStopService();
""", """        mWantsToStop = true;
        killAllTermuxExecutionCommands();
        com.termux.app.codex.Background.quit(this, this::requestStopService);
"""),
    # Commands sent by Termux's plugin apps. They need Termux's own package, so none can reach us.
    ("""                case TERMUX_SERVICE.ACTION_SERVICE_EXECUTE:
                    Logger.logDebug(LOG_TAG, "ACTION_SERVICE_EXECUTE intent received");
                    actionServiceExecute(intent);
                    break;
""", ""),
    ("""        // No need to recreate the activity since it likely just started and theme should already have applied
        TermuxActivity.updateTermuxActivityStyling(this, false);

""", ""),
    ("    private synchronized void updateNotification() {\n        if (mWakeLock == null && ",
     "    public synchronized void updateNotification() {\n        if (!com.termux.app.codex.Background.wanted() && mWakeLock == null && "),
])
cut(SERVICE, "    private Notification buildNotification() {", "    /** Update the shown foreground service notification", """    private Notification buildNotification() {
        return com.termux.app.codex.Background.notification(this, getTermuxSessionsSize(),
            mShellManager.mTermuxTasks.size(), mWakeLock != null);
    }

    private void setupNotificationChannel() {
        com.termux.app.codex.Background.channel(this);
    }

""")
cut(SERVICE, """    /** Process {@link TERMUX_SERVICE#ACTION_SERVICE_EXECUTE} intent""", "    /** Create a TermuxTask. */")
cut(SERVICE, "    /** Execute a shell command in a foreground {@link TermuxSession}. */", "    /**\n     * Create a {@link TermuxSession}.")
cut(SERVICE, "    private ShellCreateMode processShellCreateMode(", "    /** If {@link TermuxActivity} has not bound to the {@link TermuxService} yet")
cut(SERVICE, "    private void setCurrentStoredTerminalSession(", "    public synchronized boolean isTermuxSessionsEmpty()")
src = open(f"{root}/{SERVICE}", encoding="utf-8").read()
body = re.sub(r"^import .*$", "", src, flags=re.M)
src = re.sub(r"^import (?:static )?[\w.]+?\.(\w+);\n",
             lambda m: m.group(0) if re.search(r"\b%s\b" % m.group(1), body) else "", src, flags=re.M)
open(f"{root}/{SERVICE}", "w", encoding="utf-8", newline=chr(10)).write(src)

# ---------------------------------------------------------------- crashes and errors

# Tenrex keeps its own crash report and shows it on the next launch (codex/Crash). It is always dark.
patch_file(f"{APP}/app/TermuxApplication.java", [
    ("        TermuxCrashUtils.setDefaultCrashHandler(this);", "        com.termux.app.codex.Crash.install(this);"),
    ("import com.termux.shared.termux.crash.TermuxCrashUtils;\n", ""),
    ("        // Set NightMode.APP_NIGHT_MODE\n        TermuxThemeUtils.setAppNightMode(properties.getNightMode());\n\n", ""),
    ("import com.termux.shared.termux.theme.TermuxThemeUtils;\n", ""),
    ("        TermuxAppSharedProperties properties = TermuxAppSharedProperties.init(context);", "        TermuxAppSharedProperties.init(context);"),
])
# These raised notifications that opened Termux's report page, with links to its issue tracker.
for rel, name in ((f"{SHARED}/termux/plugins/TermuxPluginUtils.java", "sendPluginCommandErrorNotification"),
                  (f"{SHARED}/termux/crash/TermuxCrashUtils.java", "sendCrashReportNotification")):
    path = f"{root}/{rel}"
    src = open(path, encoding="utf-8").read()
    # The last overload does the work; the others only fill in its arguments.
    at = src.rindex(f"public static void {name}(")
    note = "        // Note: Do not change currentPackageContext or termuxPackageContext passed to functions or things will break\n"
    at = src.index(note, at)
    src = src[:at] + "        Logger.logErrorExtended(logTag, message); // Tenrex: to the log only\n        if (message != null || title == null) return;\n" + src[at + len(note):]
    open(path, "w", encoding="utf-8", newline=chr(10)).write(src)

# ---------------------------------------------------------------- the environment

# Scripts read TERMUX_VERSION as termux-app's version, which it stays; the app's own is Tenrex's.
patch_file(f"{SHARED}/termux/shell/command/environment/TermuxAppShellEnvironment.java", [
    ("        ShellEnvironmentUtils.putToEnvIfSet(environment, ENV_TERMUX_VERSION, PackageUtils.getVersionNameForPackage(packageInfo));",
     """        environment.put(ENV_TERMUX_VERSION, "0.118.0");
        environment.put("TENREX_VERSION", String.valueOf(PackageUtils.getVersionNameForPackage(packageInfo)));
        environment.put("TERMUX_PKG_NO_MIRROR_SELECT", "1"); // pkg keeps to the chosen server instead of testing them all"""),
])

# ---------------------------------------------------------------- strings

# Strings nothing refers to any more would still ship; keep the ones the code and manifest name.
used = set()
for d, _, files in os.walk(f"{root}/app/src/main"):
    for f in files:
        if f.endswith(".java"):
            used |= set(re.findall(r"R\.string\.(\w+)", open(os.path.join(d, f), encoding="utf-8").read()))
used |= {"application_name", "shared_user_label", "permission_run_command_label", "permission_run_command_description"}
path = f"{root}/app/src/main/res/values/strings.xml"
src = open(path, encoding="utf-8").read()
src = re.sub(r'[ \t]*<string name="(\w+)".*?</string>\n', lambda m: m.group(0) if m.group(1) in used else "", src, flags=re.S)
src = re.sub(r"[ \t]*<!--(?:(?!-->).)*-->\n", "", src, flags=re.S)
src = re.sub(r"\n{3,}", "\n\n", src)
open(path, "w", encoding="utf-8", newline=chr(10)).write(src)

# ---------------------------------------------------------------- the build

# The Linux side is built for Android 7, whatever termux-app's own floor is.
patch_file("gradle.properties", [("minSdkVersion=21", "minSdkVersion=24")])
GRADLE = "app/build.gradle"
patch_file(GRADLE, [
    ('        implementation "androidx.preference:preference:1.2.1"\n', ""),
    ('        implementation "androidx.viewpager:viewpager:1.0.0"\n', ""),
    ("""        externalNativeBuild {
            ndkBuild {
                cFlags "-std=c11", "-Wall", "-Wextra", "-Werror", "-Os", "-fno-stack-protector", "-Wl,--gc-sections"
            }
        }

""", ""),
    ("""    externalNativeBuild {
        ndkBuild {
            path "src/main/cpp/Android.mk"
        }
    }

""", ""),
    # The Linux side is an asset (codex/Setup reads it as a stream), so nothing is downloaded or
    # linked in at build time.
    ("""afterEvaluate {
    android.applicationVariants.all { variant ->
        variant.javaCompileProvider.get().dependsOn(downloadBootstraps)
    }
}
""", """android { androidResources { noCompress "zip" } }
"""),
])
cut(GRADLE, "def downloadBootstrap(", "android { androidResources")
print("patch-termux: stripped and hooked")
