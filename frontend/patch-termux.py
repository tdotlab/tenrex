#!/usr/bin/env python3
"""Make TermuxActivity the one Abrax activity: the chat and the terminal as two tabs.

TermuxActivity becomes a subclass of codex/CodexChatActivity. Its own layout (the terminal,
extra keys and the session drawer) is moved into the chat's tab stack by installChat(), and the
hooks the chat needs are added at the end of the class. Run on the com.termux tree, before the
rename. Every anchor is asserted: an upstream change fails the build instead of half-patching.
"""
import sys

path = sys.argv[1]
src = open(path, encoding="utf-8").read()


def sub(old, new, count=1):
    global src
    n = src.count(old)
    assert n == count, f"patch-termux: expected {count} of {old[:60]!r}, found {n}"
    src = src.replace(old, new)


# 1. The chat activity is the base class.
sub("public final class TermuxActivity extends AppCompatActivity implements ServiceConnection {",
    "public final class TermuxActivity extends com.termux.app.codex.CodexChatActivity implements ServiceConnection {")

# 2. Wrap the terminal in the chat's shell before anything looks up its views.
sub("""            mIsInvalidState = true;
            return;
        }

        setMargins();
""", """            mIsInvalidState = true;
            return;
        }

        installChat(findViewById(R.id.activity_termux_root_relative_layout));

        setMargins();
""")

# 3. One bootstrap run, shared with the chat.
sub("TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {",
    "ensureBootstrap(() -> {")

# 4. Back is handled by the chat: drawers, then terminal -> chat, then home.
sub("""    @SuppressLint("RtlHardcoded")
    @Override
    public void onBackPressed() {
        if (getDrawer().isDrawerOpen(Gravity.LEFT)) {
            getDrawer().closeDrawers();
        } else {
            finishActivityIfNotFinishing();
        }
    }
""", "")

# 5. With no terminal sessions left, return to the chat instead of closing the app.
sub("""    public void finishActivityIfNotFinishing() {
        // prevent duplicate calls to finish() if called from multiple places
""", """    public void finishActivityIfNotFinishing() {
        // Abrax: the chat lives here too. With the last session gone (and the service not
        // stopping), show the chat; the terminal tab starts a new session when it is opened.
        if (mTermuxService != null && !mTermuxService.wantsToStop()
                && mTermuxService.isTermuxSessionsEmpty() && !isFinishing()) {
            showChatTab();
            return;
        }
        // prevent duplicate calls to finish() if called from multiple places
""")

# 6. Session titles feed the shared header.
sub("""    public void termuxSessionListNotifyUpdated() {
        mTermuxSessionListViewController.notifyDataSetChanged();
""", """    public void termuxSessionListNotifyUpdated() {
        if (mTermuxSessionListViewController != null) mTermuxSessionListViewController.notifyDataSetChanged();
        refreshTerminalHeader();
""")

# 7. The hooks.
HOOKS = r'''
    // ------------------------------------------------------------------ Abrax chat hooks

    private boolean mAbraxBootstrapRunning, mAbraxBootstrapDone;
    private final java.util.ArrayList<Runnable> mAbraxBootstrapWaiters = new java.util.ArrayList<>();

    /** The installer runs once; the chat and the first terminal session both wait for it. */
    @Override
    protected void ensureBootstrap(Runnable done) {
        if (mAbraxBootstrapDone) { done.run(); return; }
        mAbraxBootstrapWaiters.add(done);
        if (mAbraxBootstrapRunning) return;
        mAbraxBootstrapRunning = true;
        TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {
            mAbraxBootstrapRunning = false;
            mAbraxBootstrapDone = true;
            java.util.ArrayList<Runnable> waiters = new java.util.ArrayList<>(mAbraxBootstrapWaiters);
            mAbraxBootstrapWaiters.clear();
            for (Runnable r : waiters) r.run();
        });
    }

    @Override
    protected void startBackgroundService() {
        startService(new Intent(this, TermuxService.class));
    }

    @Override
    protected String terminalTitle() {
        TerminalSession s = getCurrentSession();
        if (s == null) return "Terminal";
        if (s.mSessionName != null && !s.mSessionName.isEmpty()) return s.mSessionName;
        int i = mTermuxService == null ? -1 : mTermuxService.getIndexOfSession(s);
        return "Terminal " + (i < 0 ? 1 : i + 1);
    }

    @Override
    protected String terminalSubtitle() {
        if (mTermuxService == null) return "Starting";
        int n = mTermuxService.getTermuxSessionsSize();
        TerminalSession s = getCurrentSession();
        if (s == null || n == 0) return "No session. Tap + to start one.";
        int i = mTermuxService.getIndexOfSession(s);
        String where = "session " + (i + 1) + " of " + n;
        String t = s.getTitle();
        return t == null || t.isEmpty() ? where : where + "  ·  " + t;
    }

    @Override
    protected void openTerminalDrawer() { getDrawer().openDrawer(Gravity.LEFT); }

    @Override
    protected boolean terminalDrawerOpen() { return getDrawer().isDrawerOpen(Gravity.LEFT); }

    @Override
    protected void closeTerminalDrawer() { getDrawer().closeDrawers(); }

    @Override
    protected void newTerminalSession() {
        if (mTermuxService == null) return;
        ensureBootstrap(() -> {
            if (mTermuxService == null) return;
            try { mTermuxTerminalSessionActivityClient.addNewSession(false, null); }
            catch (WindowManager.BadTokenException ignored) {}
        });
    }

    @Override
    protected void onTerminalTabShown(boolean shown) {
        if (mTerminalView == null) return;
        if (shown) {
            if (mTermuxService != null && mTermuxService.isTermuxSessionsEmpty()) newTerminalSession();
            // Termux's focus listener shows the keyboard.
            mTerminalView.requestFocus();
        } else {
            mTerminalView.clearFocus();
        }
    }

    public void finishActivityIfNotFinishing() {'''

sub("\n    public void finishActivityIfNotFinishing() {", HOOKS)

open(path, "w", encoding="utf-8", newline=chr(10)).write(src)
print("patch-termux: TermuxActivity patched")
