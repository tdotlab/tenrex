package com.termux.app.codex;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.IBinder;

import com.termux.app.TermuxService;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.terminal.io.BellHandler;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalSession;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Properties;

/**
 * The open terminals. The shells live in TermuxService and outlast the activity and any screen;
 * this is the activity's hold on them: which one is current, starting and closing them, the bell,
 * the clipboard, and the few commands (termux-setup-storage, termux-reload-settings) that ask the
 * app for something. TerminalPage draws the current one.
 */
final class Terminals extends TermuxTerminalSessionActivityClient implements ServiceConnection {

    static final int MAX = 8;

    private final TenrexActivity a;
    final TermuxAppSharedPreferences prefs;
    final TermuxAppSharedProperties props;
    private TermuxService mService;
    private TerminalSession mCurrent;
    private TerminalPage mPage;
    private boolean mBound, mVisible, mReceiving;
    private final ArrayList<Runnable> mWaiting = new ArrayList<>();
    private final java.util.HashMap<TerminalSession, String> mFirst = new java.util.HashMap<>();
    private SoundPool mBell;
    private int mBellId;

    Terminals(TenrexActivity activity) {
        a = activity;
        prefs = TermuxAppSharedPreferences.build(activity);
        TermuxAppSharedProperties p = TermuxAppSharedProperties.getProperties();
        props = p != null ? p : TermuxAppSharedProperties.init(activity);
    }

    // ------------------------------------------------------------------ the service

    /** Starts the background service and binds to it. Android refuses a start from the background
     *  (the app launched over a locked screen, say), so this is called again on every resume. */
    void connect() {
        try {
            Intent i = new Intent(a, TermuxService.class);
            a.startService(i);
            if (!mBound) mBound = a.bindService(i, this, 0);
        } catch (Exception e) {
            android.util.Log.w("Tenrex", "service not started yet", e);
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        if (!(binder instanceof TermuxService.LocalBinder)) return;
        mService = ((TermuxService.LocalBinder) binder).service;
        mService.setTermuxTerminalSessionClient(this);
        if (index(mCurrent) < 0) mCurrent = stored();
        ArrayList<Runnable> go = new ArrayList<>(mWaiting);
        mWaiting.clear();
        for (Runnable r : go) r.run();
        changed();
    }

    /** The service stopped itself. After Quit the app goes with it. */
    @Override
    public void onServiceDisconnected(ComponentName name) {
        boolean quit = Status.quitting() || (mService != null && mService.wantsToStop());
        mService = null;
        mCurrent = null;
        unbind();
        if (quit) a.finishAndRemoveTask();
        else changed();
    }

    private void unbind() {
        if (!mBound) return;
        mBound = false;
        try { a.unbindService(this); } catch (Exception ignored) {}
    }

    void onStart() {
        mVisible = true;
        IntentFilter f = new IntentFilter(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        f.addAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);
        a.registerReceiver(mReceiver, f);
        mReceiving = true;
    }

    void onStop() {
        mVisible = false;
        remember();
        if (mBell != null) { mBell.release(); mBell = null; }
        if (mReceiving) { a.unregisterReceiver(mReceiver); mReceiving = false; }
    }

    void onDestroy() {
        if (mService != null) mService.unsetTermuxTerminalSessionClient();
        mService = null;
        unbind();
    }

    void page(TerminalPage p) { mPage = p; }

    /** Runs once the service is there. */
    private void withService(Runnable r) {
        if (mService != null) { r.run(); return; }
        mWaiting.add(r);
        connect();
    }

    // ------------------------------------------------------------------ the list

    int count() { return mService == null ? 0 : mService.getTermuxSessionsSize(); }
    TerminalSession current() { return mCurrent; }
    int currentIndex() { return index(mCurrent); }
    private int index(TerminalSession s) { return mService == null || s == null ? -1 : mService.getIndexOfSession(s); }

    TerminalSession at(int i) {
        TermuxSession t = mService == null ? null : mService.getTermuxSession(i);
        return t == null ? null : t.getTerminalSession();
    }

    String name(int i) {
        TerminalSession s = at(i);
        if (s != null && s.mSessionName != null && !s.mSessionName.isEmpty()) return s.mSessionName;
        return "Terminal " + (i + 1);
    }

    /** What a terminal is doing, in a few words: its own title, else the folder it is in. */
    String detail(int i) {
        TerminalSession s = at(i);
        if (s == null) return "";
        if (!s.isRunning()) return "Finished";
        String t = s.getTitle();
        if (t != null && !t.trim().isEmpty()) return t.trim();
        String cwd = s.getCwd();
        return cwd == null ? "" : Ui.shortPath(cwd);
    }

    private void remember() {
        if (prefs != null) prefs.setCurrentSession(mCurrent == null ? null : mCurrent.mHandle);
    }

    private TerminalSession stored() {
        if (mService == null) return null;
        String handle = prefs == null ? null : prefs.getCurrentSession();
        TerminalSession s = handle == null ? null : mService.getTerminalSessionForHandle(handle);
        if (s != null) return s;
        TermuxSession last = mService.getLastTermuxSession();
        return last == null ? null : last.getTerminalSession();
    }

    /** Something to show: the current terminal, or a first one. */
    void ensureOne() {
        withService(() -> {
            if (mCurrent == null || index(mCurrent) < 0) mCurrent = stored();
            if (mCurrent == null) add(null);
            else changed();
        });
    }

    void select(int i) {
        TerminalSession s = at(i);
        if (s != null) setCurrentSession(s);
    }

    void step(int by) {
        int n = count();
        if (n > 0) select((currentIndex() + by + n) % n);
    }

    /** A new terminal, in the folder the current one is in. Null if there is no room for it. */
    private TerminalSession add(String name) {
        if (mService == null) return null;
        if (count() >= MAX) { a.toast(MAX + " terminals is the most. Close one first."); return null; }
        String dir = mCurrent == null || index(mCurrent) < 0 ? null : mCurrent.getCwd();
        if (dir == null) dir = props.getDefaultWorkingDirectory();
        TermuxSession t = mService.createTermuxSession(null, null, null, dir, false, name);
        if (t == null) { a.toast("Couldn't start a shell"); return null; }
        setCurrentSession(t.getTerminalSession());
        return mCurrent;
    }

    void addNew() { withService(() -> add(null)); }

    /** Runs a command in a terminal of its own, or goes back to the one already running it. */
    void run(final String command) {
        withService(() -> {
            for (int i = 0; i < count(); i++) {
                TerminalSession s = at(i);
                if (s != null && s.isRunning() && command.equals(s.mSessionName)) { setCurrentSession(s); return; }
            }
            TerminalSession s = add(command);
            if (s == null) return;
            mFirst.put(s, command);
            started();
        });
    }

    /** A shell only starts once it knows its size, and drops what is typed before that. */
    void started() {
        if (mCurrent == null || mCurrent.getEmulator() == null) return;
        String command = mFirst.remove(mCurrent);
        if (command != null) mCurrent.write(command + "\r");
    }

    void rename(int i, String name) {
        TerminalSession s = at(i);
        if (s == null) return;
        s.mSessionName = name == null || name.isEmpty() ? null : name;
        TermuxSession t = mService.getTermuxSessionForTerminalSession(s);
        if (t != null) t.getExecutionCommand().shellName = s.mSessionName;
        changed();
    }

    /** Ends what runs in it, waits for that, then takes it off the list. */
    void close(int i) {
        final TerminalSession s = at(i);
        if (s == null || s.getEmulator() == null) return; // not started: it has no process to end yet
        s.finishIfRunning();
        final int[] tries = {0};
        a.mMain.post(new Runnable() {
            @Override public void run() {
                if (s.isRunning() && tries[0]++ < 30) { a.mMain.postDelayed(this, 100); return; }
                remove(s);
            }
        });
    }

    /** Takes a finished terminal off the list; after the last one the chat comes back. */
    void remove(TerminalSession s) {
        if (mService == null || index(s) < 0) return;
        int i = mService.removeTermuxSession(s);
        int n = count();
        if (n == 0) {
            mCurrent = null;
            a.showChatTab();
        } else if (s == mCurrent) {
            select(Math.min(Math.max(i, 0), n - 1));
        }
        changed();
    }

    private void changed() {
        if (mPage != null) mPage.refresh();
    }

    // ------------------------------------------------------------------ what the shells tell us

    @Override
    public void setCurrentSession(TerminalSession s) {
        if (s == null) return;
        mCurrent = s;
        changed();
    }

    @Override public void termuxSessionListNotifyUpdated() { changed(); }

    @Override
    public void onTextChanged(TerminalSession s) {
        if (mVisible && s == mCurrent && mPage != null) mPage.text();
    }

    @Override public void onTitleChanged(TerminalSession s) { if (mVisible) changed(); }

    @Override
    public void onSessionFinished(TerminalSession s) {
        if (mService == null || mService.wantsToStop()) return;
        int code = s.getExitStatus();
        // "exit" and Ctrl+D close it. After an error it stays, so the message can be read.
        if (code == 0 || code == 130) remove(s);
        else changed();
    }

    @Override public void onCopyTextToClipboard(TerminalSession s, String text) { ShareUtils.copyTextToClipboard(a, text); }

    @Override
    public void onPasteTextFromClipboard(TerminalSession s) {
        String text = ShareUtils.getTextStringFromClipboardIfSet(a, true);
        TerminalSession to = s == null ? mCurrent : s;
        if (text != null && to != null && to.getEmulator() != null) to.getEmulator().paste(text);
    }

    @Override
    public void onBell(TerminalSession s) {
        if (!mVisible || mPage == null) return;
        int how = props.getBellBehaviour();
        if (how == TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_VIBRATE) BellHandler.getInstance(a).doBell();
        else if (how == TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP) {
            loadBell();
            if (mBell != null) mBell.play(mBellId, 1f, 1f, 1, 0, 1f);
        }
    }

    /** Loaded ahead of the first ring: a sound asked for while loading is not played. */
    void loadBell() {
        if (mBell != null || props.getBellBehaviour() != TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP) return;
        mBell = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(new AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()).build();
        try { mBellId = mBell.load(a, com.termux.shared.R.raw.bell, 1); }
        catch (Exception e) { android.util.Log.w("Tenrex", "bell", e); }
    }

    @Override public void onColorsChanged(TerminalSession s) { if (s == mCurrent) changed(); }

    @Override
    public void onTerminalCursorStateChange(boolean on) {
        if (mPage != null && (mVisible || !on)) mPage.cursor(on);
    }

    @Override
    public void setTerminalShellPid(TerminalSession s, int pid) {
        TermuxSession t = mService == null ? null : mService.getTermuxSessionForTerminalSession(s);
        if (t != null) t.getExecutionCommand().mPid = pid;
    }

    @Override public Integer getTerminalCursorStyle() { return props.getTerminalCursorStyle(); }

    // ------------------------------------------------------------------ look

    /** ~/.termux/font.ttf if there is one, else the app's own mono. */
    Typeface font() {
        File f = TermuxConstants.TERMUX_FONT_FILE;
        try { if (f.length() > 0) return Typeface.createFromFile(f); } catch (RuntimeException ignored) {}
        return Ui.MONO;
    }

    /** ~/.termux/colors.properties over the app's colours. */
    void loadColours() {
        Properties p = new Properties();
        File f = TermuxConstants.TERMUX_COLOR_PROPERTIES_FILE;
        if (f.isFile()) try (InputStream in = new FileInputStream(f)) { p.load(in); } catch (Exception ignored) {}
        try { TerminalColors.COLOR_SCHEME.updateWith(p); } catch (RuntimeException e) { a.toast("colors.properties has a bad colour"); }
        if (mCurrent != null && mCurrent.getEmulator() != null) mCurrent.getEmulator().mColors.reset();
    }

    int fontPx() { return prefs == null ? Ui.dp(a, 9) : prefs.getFontSize(); }

    int fontDp() { return Math.round(fontPx() / a.getResources().getDisplayMetrics().density); }

    void stepFont(boolean larger) {
        if (prefs != null) prefs.changeFontSize(larger);
        if (mPage != null) mPage.size();
    }

    boolean keysShown() { return prefs == null || prefs.shouldShowTerminalToolbar(); }

    void showKeys(boolean on) {
        if (prefs != null) prefs.setShowTerminalToolbar(on);
        if (mPage != null) mPage.keys();
    }

    boolean screenOn() { return prefs != null && prefs.shouldKeepScreenOn(); }

    void setScreenOn(boolean on) {
        if (prefs != null) prefs.setKeepScreenOn(on);
        if (mPage != null) mPage.awake();
    }

    // ------------------------------------------------------------------ commands that ask the app

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent i) {
            boolean storage = "storage".equals(i.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE))
                || TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS.equals(i.getAction());
            if (storage) { storage(false); return; }
            props.loadTermuxPropertiesFromDisk();
            loadColours();
            if (mPage != null) mPage.restyle();
        }
    };

    /** termux-setup-storage: ask for the phone's files, then link them under ~/storage. */
    void storage(final boolean answered) {
        new Thread(() -> {
            // After the system's own question, only check; never ask twice in a row.
            boolean ok = PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(a,
                answered ? -1 : PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION, !answered);
            if (ok) {
                String err = Setup.linkStorage(a.getApplicationContext());
                a.ui(() -> a.toast(err == null ? "Your phone's files are in ~/storage" : "Couldn't link storage: " + err));
            } else if (answered) {
                a.ui(() -> a.toast("Without that permission ~/storage stays empty"));
            }
        }, "tenrex-storage").start();
    }
}
