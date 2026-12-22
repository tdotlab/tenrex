package com.termux.app.codex;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.drawerlayout.widget.DrawerLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.termux.app.codex.Json.message;
import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;

/**
 * The chat front end. Everything Codex does arrives as app-server notifications; this class
 * routes them, runs the open chat's turns and lays out the screen. The parts of that screen
 * live beside it: {@link Transcript}, {@link Composer}, {@link ChatDrawer}, {@link ServerRequests},
 * {@link SignInScreen}, {@link SettingsSheet}, {@link ModelChoice}, {@link ApprovalMode} and
 * {@link WorkingFolder}.
 * One activity, a Chat tab and a Terminal tab. What needs Termux's classes (the shells and the view
 * that paints them) is behind {@link TerminalTab}, which the subclass brings.
 */
public abstract class CodexChatActivity extends androidx.appcompat.app.AppCompatActivity implements CodexClient.Listener, Setup.Listener {

    abstract TerminalTab createTerminal();

    static final String APP_NAME = "Tenrex";

    final Handler mMain = new Handler(Looper.getMainLooper());
    private final CodexClient mClient = CodexClient.get();
    private final Set<String> mFinishedTurns = new HashSet<>();
    private final Set<String> mWarned = new HashSet<>();

    private SharedPreferences mPrefs;
    ModelChoice mModels;
    ApprovalMode mApprovals;
    WorkingFolder mFolder;

    Transcript mTranscript;
    private ServerRequests mRequests;
    SignInScreen mSignIn;
    private Composer mComposer;
    private ChatDrawer mChats;
    DrawerLayout mDrawer;
    private TextView mTitle, mSubtitle, mBanner, mStatusText, mStatusTime;
    private TextView mTabChat, mTabTerminal, mPlus;
    private View mStatusBar, mEmpty, mChatColumn, mMainColumn;
    private FrameLayout mRoot;          // everything; the setup and crash pages go over the rest
    private View mOverlay;
    private final Rect mInsets = new Rect();
    TerminalTab mTerminal;
    boolean mTerminalTab;
    private boolean mTerminalReady;     // the Linux side is there: a shell can start
    private boolean mStarted;           // set up, and the chat has been let loose
    private Intent mAsked;              // a share or the Terminal shortcut, until there is a chat for it

    OpenChat mChat = new OpenChat();
    String mThreadId;                   // mChat's id
    private final Set<String> mOtherThreads = new HashSet<>(); // chats we know and are not showing
    private String mThreadName, mTurnId;
    private boolean mAwaiting;          // sent, turn not started yet
    private long mTurnStartedAt;
    private long mContextUsedPct = -1;
    private JSONObject mRateLimits;
    private boolean mTriedResume, mRestartWanted;
    private boolean mStopping;          // interrupt sent, the turn has not ended yet
    private boolean mDetached;          // the open chat is not loaded in the running app-server
    private String mRetry;              // the server is retrying a request: shown in the status bar
    private String mLastError;          // the last error notice, so a failed turn does not repeat it
    private int mExpectSeq;             // expectTurn(): drops a stale give-up
    SlashCommands mSlash;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mPrefs = getSharedPreferences("codexlab", MODE_PRIVATE);
        mModels = new ModelChoice(this, mPrefs);
        mApprovals = new ApprovalMode(this, mPrefs);
        mFolder = new WorkingFolder(this, mPrefs);
        Crash.install(this);
        Ui.underBars(getWindow());
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        mTerminal = createTerminal();
        mRoot = new FrameLayout(this);
        mRoot.setBackgroundColor(Ui.BG);
        mRoot.addView(buildUi(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mRoot.setOnApplyWindowInsetsListener((v, i) -> {
            mInsets.set(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(), i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            if (Build.VERSION.SDK_INT >= 28 && i.getDisplayCutout() != null) {
                android.view.DisplayCutout hole = i.getDisplayCutout();
                mInsets.set(Math.max(mInsets.left, hole.getSafeInsetLeft()), Math.max(mInsets.top, hole.getSafeInsetTop()),
                    Math.max(mInsets.right, hole.getSafeInsetRight()), Math.max(mInsets.bottom, hole.getSafeInsetBottom()));
            }
            inset();
            return i.consumeSystemWindowInsets();
        });
        setContentView(mRoot);
        Status.appOpen(true);
        if (savedInstanceState == null) mAsked = getIntent();
        showTab(mPrefs.getBoolean("terminalTab", false), false);
        refreshChips();
        refreshHeader();
        updateWorking();
        mClient.addListener(this);
        String crash = Crash.last(this);
        if (crash == null) begin();
        else overlay(CrashPage.build(this, crash, () -> { overlay(null); begin(); }));
    }

    /** The app draws behind the system's bars, so that nothing is cut off at the edges; what must
     *  not be under them is moved in here. */
    private void inset() {
        Rect i = mInsets;
        mMainColumn.setPadding(i.left, i.top, i.right, i.bottom);
        mChats.mView.setPadding(i.left, i.top, 0, i.bottom);
        if (mOverlay != null) mOverlay.setPadding(i.left, i.top, i.right, i.bottom);
    }

    /** A page over everything else, or null for none. */
    private void overlay(View page) {
        if (mOverlay != null) mRoot.removeView(mOverlay);
        mOverlay = null;
        if (page != null) {
            hideKeyboard();
            FrameLayout f = new FrameLayout(this);
            f.setBackgroundColor(Ui.BG);
            f.setClickable(true);
            f.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mOverlay = f;
            mRoot.addView(f, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            inset();
        }
        // Behind a page nothing can be reached, by a screen reader or a keyboard either.
        mDrawer.setVisibility(page == null ? View.VISIBLE : View.INVISIBLE);
    }

    // ------------------------------------------------------------------ first launch

    /** Not set up yet, or an update brought a newer Codex: do that first. Any other launch goes
     *  straight to the chat. */
    private void begin() {
        if (Setup.ready(this) && !Setup.running()) { started(); return; }
        Setup.listen(this);
        Setup.start(this);
        mSetupPage = new SetupPage(this, () -> {
            // Only Codex is missing; the terminal does not need it.
            mTerminalReady = true;
            overlay(null);
            banner("Codex isn't installed. Tap to try again.", true);
            if (mTerminalTab) mTerminal.shown(true);
            else showTab(true, true);
        });
        overlay(mSetupPage.mView);
    }

    private SetupPage mSetupPage;

    @Override
    public void setup() {
        if (mSetupPage == null || isFinishing() || isDestroyed()) return;
        mSetupPage.setup();
        if (Setup.step() != Setup.Step.DONE) return;
        Setup.unlisten(this);
        mSetupPage = null;
        overlay(null);
        hideBanner();
        started();
    }

    private void started() {
        mStarted = true;
        mTerminalReady = true;
        CodexOverlay.quietMotd();
        CodexOverlay.installSkills();
        CodexOverlay.installPackagesAsync(this);
        if (mTerminalTab) mTerminal.shown(true);
        startCodex();
        deliver();
    }

    // ------------------------------------------------------------------ asked for from outside

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        mAsked = intent;
        if (mStarted) deliver();
    }

    /** The Terminal shortcut, or text and files from Android's share sheet: those go in the message
     *  box of the chat that is open, to be sent or thrown away. */
    private void deliver() {
        Intent i = mAsked;
        mAsked = null;
        String action = i == null ? null : i.getAction();
        if (action == null) return;
        if (action.endsWith(".TERMINAL")) { showTab(true, true); return; }
        boolean one = action.equals(Intent.ACTION_SEND);
        if (!one && !action.equals(Intent.ACTION_SEND_MULTIPLE)) return;
        showTab(false, true);
        List<Uri> files = new ArrayList<>();
        if (one) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) files.add(u);
        } else {
            ArrayList<Uri> us = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null) files.addAll(us);
        }
        // Another app must not have us read our own files by path.
        for (int n = files.size() - 1; n >= 0; n--) if (!"content".equals(files.get(n).getScheme())) files.remove(n);
        CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null && text.length() > 0) mComposer.insert(text.toString());
        mComposer.attach(files);
    }

    @Override
    protected void onPause() {
        if (mComposer != null) mComposer.mDictation.stopDictation(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (mComposer != null) mComposer.mDictation.stopDictation(false);
        mClient.removeListener(this);
        Setup.unlisten(this);
        Status.appOpen(false);
        mMain.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mOverlay != null) { moveTaskToBack(true); return; }
        if (mDrawer != null && mDrawer.isDrawerOpen(Gravity.START)) { mDrawer.closeDrawer(Gravity.START); return; }
        if (mComposer != null && mComposer.mDictation.listening()) { mComposer.mDictation.stopDictation(true); return; }
        if (mTerminalTab) { showTab(false, true); return; }
        moveTaskToBack(true);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != Dictation.REQ_MIC) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) mComposer.mDictation.startDictation();
        else toast("Dictation needs the microphone permission");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (mComposer != null) mComposer.onActivityResult(requestCode, resultCode, data);
    }

    // ------------------------------------------------------------------ tabs

    final void showChatTab() { if (mTerminalTab) showTab(false, true); }

    void showTab(boolean terminal, boolean user) {
        if (mChatColumn == null) return;
        boolean changed = terminal != mTerminalTab;
        mTerminalTab = terminal;
        mPrefs.edit().putBoolean("terminalTab", terminal).apply();
        if (terminal) {
            mComposer.mDictation.stopDictation(true);
            mComposer.mInput.clearFocus();
            mChatColumn.setVisibility(View.GONE);
            ((ViewGroup) mTerminal.view()).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            mTerminal.view().setVisibility(View.VISIBLE);
        } else {
            // INVISIBLE, not GONE: the terminal keeps its size, so what runs in it is not told of a
            // new one each time. Blocking focus keeps the keyboard with the chat.
            ((ViewGroup) mTerminal.view()).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            mTerminal.view().setVisibility(View.INVISIBLE);
            mChatColumn.setVisibility(View.VISIBLE);
        }
        mDrawer.closeDrawer(Gravity.START, false);
        mChats.styleDrawer();
        styleTab(mTabChat, !terminal);
        styleTab(mTabTerminal, terminal);
        mPlus.setContentDescription(terminal ? "New terminal" : "New chat");
        refreshHeader();
        if (changed && mTerminalReady) mTerminal.shown(terminal);
        if (!terminal && changed) hideKeyboard();
    }

    private void styleTab(TextView t, boolean selected) {
        t.setTextColor(selected ? 0xFF000000 : Ui.MUTED);
        t.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setBackground(selected ? Ui.round(this, Ui.ACCENT, 14, 0) : null);
    }

    /** The terminals, or their titles, changed. */
    final void refreshTerminalHeader() {
        if (!mTerminalTab) return;
        refreshHeader();
        if (mDrawer != null && mDrawer.isDrawerOpen(Gravity.START)) mChats.renderSessions();
    }

    final void openAppDrawer() {
        if (mDrawer != null) mDrawer.openDrawer(Gravity.START);
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View v = getCurrentFocus();
        if (imm != null) imm.hideSoftInputFromWindow(v != null ? v.getWindowToken() : mDrawer.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ starting Codex

    private void startCodex() {
        if (mClient.getState() == CodexClient.State.READY) { onReady(); return; }
        if (mClient.getState() == CodexClient.State.STARTING) { banner("Starting Codex", false); return; }
        banner("Starting Codex", false);
        mClient.start(CodexOverlay.codexPath(), CodexOverlay.home(), CodexOverlay.environment(this), versionName());
    }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    void restartCodex() {
        if (mClient.getState() == CodexClient.State.READY || mClient.getState() == CodexClient.State.STARTING) {
            mRestartWanted = true;
            mClient.stop();
        } else if (Setup.ready(this)) {
            startCodex();
        } else {
            begin(); // the terminal was opened past a setup that had failed
        }
    }

    // ------------------------------------------------------------------ client events

    @Override
    public void onStateChanged(CodexClient.State state, String detail) {
        if (state == CodexClient.State.READY) {
            onReady();
        } else if (state == CodexClient.State.EXITED) {
            // Whatever was running died with the server; a new one must load the chat again.
            endTurnState();
            if (mThreadId != null) mDetached = true;
            updateWorking();
            if (mRestartWanted) { mRestartWanted = false; startCodex(); return; }
            banner(detail + ". Tap to restart.", true);
        } else if (state == CodexClient.State.STARTING) {
            banner("Starting Codex", false);
        }
    }

    private void onReady() {
        hideBanner();
        mClient.request("account/read", new JSONObject(), (r, e) -> {
            if (mClient.getState() != CodexClient.State.READY) return; // it stopped before it answered
            JSONObject acct = r == null ? null : r.optJSONObject("account");
            boolean needed = r == null || r.optBoolean("requiresOpenaiAuth", true);
            if (acct == null && needed && r != null) {
                mSignIn.show(true);
            } else {
                mSignIn.show(false);
                afterSignedIn();
            }
        });
    }

    private void afterSignedIn() {
        mModels.loadModels(null);
        readRateLimits();
        if (mThreadId == null && !mTriedResume) {
            mTriedResume = true;
            String last = mPrefs.getString("lastThread", null);
            if (last != null) resume(last);
        } else if (mThreadId != null && (mDetached || mTranscript.mItems.isEmpty())) {
            // After a restart: reload the chat, with anything that happened while we were gone.
            String id = mThreadId;
            mThreadId = null;
            mDetached = false;
            resume(id);
        }
    }

    @Override
    public void onNotification(String method, JSONObject p) {
        String tid = str(p, "threadId");
        // Only the open chat's events; a chat we left may still be streaming. While a new chat's
        // thread/start is on its way the id is not known yet, so those pass.
        if (tid != null && !tid.equals(mThreadId)
            && !(mThreadId == null && mAwaiting && !mOtherThreads.contains(tid))) return;
        if (mRetry != null && method.startsWith("item/")) mRetry = null;
        switch (method) {
            case "turn/started": {
                JSONObject t = p.optJSONObject("turn");
                if (t == null) break;
                String id = t.optString("id");
                if (!mFinishedTurns.contains(id)) {
                    mTurnId = id;
                    mAwaiting = false;
                    mTurnStartedAt = System.currentTimeMillis();
                    updateWorking();
                }
                break;
            }
            case "turn/completed": onTurnCompleted(p.optJSONObject("turn")); break;
            case "item/started": mTranscript.applyItem(p.optJSONObject("item"), 1, str(p, "turnId")); break;
            case "item/completed": mTranscript.applyItem(p.optJSONObject("item"), 2, str(p, "turnId")); break;
            case "item/agentMessage/delta": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.ASSISTANT);
                c.text.append(p.optString("delta"));
                if (c.status.isEmpty()) c.status = "inProgress";
                mTranscript.dirty(c);
                break;
            }
            case "item/reasoning/summaryTextDelta": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.REASONING);
                mTranscript.summaryMode(c);
                c.text.append(p.optString("delta"));
                mTranscript.dirty(c);
                break;
            }
            case "item/reasoning/summaryPartAdded": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.REASONING);
                mTranscript.summaryMode(c);
                if (c.text.length() > 0) c.text.append("\n\n");
                break;
            }
            case "item/reasoning/textDelta": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.REASONING);
                if (!"summary".equals(c.title)) { c.text.append(p.optString("delta")); mTranscript.dirty(c); }
                break;
            }
            case "item/commandExecution/outputDelta": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.COMMAND);
                c.appendOutput(p.optString("delta"));
                mTranscript.dirty(c);
                break;
            }
            case "item/plan/delta": {
                ChatItem c = mTranscript.byId(str(p, "itemId"), ChatItem.PLAN);
                c.text.append(p.optString("delta"));
                mTranscript.dirty(c);
                break;
            }
            case "turn/plan/updated": mTranscript.updatePlan(p); break;
            case "thread/tokenUsage/updated": {
                JSONObject tu = p.optJSONObject("tokenUsage");
                if (tu == null) break;
                long win = tu.optLong("modelContextWindow", 0);
                JSONObject last = tu.optJSONObject("last");
                if (win > 0 && last != null) {
                    long used = last.optLong("totalTokens", 0);
                    long pct = Math.max(0, Math.min(100, used * 100 / win));
                    mContextUsedPct = pct;
                    refreshHeader();
                }
                break;
            }
            case "thread/name/updated": {
                mThreadName = str(p, "threadName");
                refreshHeader();
                break;
            }
            case "thread/closed":
                // Unloaded by the server; the next message loads it again first.
                if (mThreadId != null) mDetached = true;
                break;
            case "error": {
                JSONObject err = p.optJSONObject("error");
                String msg = err == null ? "Unknown error" : err.optString("message", "Unknown error");
                if (p.optBoolean("willRetry")) {
                    // A dropped stream is retried from the start: the half-written rows go, and
                    // the status bar says so instead of a red notice per attempt.
                    List<ChatItem> rows = mTranscript.all();
                    for (int i = rows.size() - 1; i >= 0; i--) {
                        ChatItem c = rows.get(i);
                        if (c.running() && (c.kind == ChatItem.ASSISTANT || c.kind == ChatItem.REASONING)) mTranscript.remove(c);
                    }
                    mRetry = msg.length() > 70 ? msg.substring(0, 69) + "…" : msg;
                    updateWorking();
                } else {
                    mLastError = msg;
                    mTranscript.notice(msg, true);
                }
                break;
            }
            case "warning": {
                // Server warnings (missing helpers, skill budget) repeat on every thread; show each once.
                String msg = str(p, "message");
                // The 32-bit build has none and uses its tools directly; nobody can do anything about it.
                if (msg != null && msg.startsWith("Code Mode is unavailable")) break;
                if (msg != null && !msg.isEmpty() && mWarned.add(msg)) {
                    ChatItem c = new ChatItem(ChatItem.NOTICE);
                    c.text.append(msg);
                    c.status = "warning";
                    mTranscript.add(c);
                }
                break;
            }
            case "account/login/completed": {
                if (p.optBoolean("success")) {
                    mSignIn.show(false);
                    afterSignedIn();
                } else {
                    mSignIn.failed(str(p, "error"));
                }
                break;
            }
            case "account/updated": {
                if (mSignIn.visible()) onReady();
                break;
            }
            case "account/rateLimits/updated": {
                mRateLimits = p.optJSONObject("rateLimits");
                refreshUsage();
                break;
            }
            case "serverRequest/resolved": {
                Object rid = p.opt("requestId");
                for (ChatItem c : mTranscript.all()) {
                    if (c.requestId != null && !c.resolved && String.valueOf(c.requestId).equals(String.valueOf(rid))) {
                        c.resolved = true;
                        c.resolution = "Answered";
                        mTranscript.dirty(c);
                    }
                }
                break;
            }
            default: break;
        }
    }

    private void onTurnCompleted(JSONObject turn) {
        if (turn == null) return;
        String id = turn.optString("id");
        mFinishedTurns.add(id);
        if (mTurnId == null || mTurnId.equals(id)) {
            mTurnId = null;
            mAwaiting = false;
            mStopping = false;
            mRetry = null;
        }
        long now = System.currentTimeMillis();
        for (ChatItem c : mTranscript.all()) {
            if (c.running() && (c.kind == ChatItem.REASONING || c.kind == ChatItem.ASSISTANT
                    || c.kind == ChatItem.TOOL || c.kind == ChatItem.IMAGE)) {
                c.status = "completed";
                if (c.kind == ChatItem.REASONING && c.durationMs < 0) c.durationMs = now - c.startedAt;
                mTranscript.dirty(c);
            }
        }
        long took = turn.optLong("durationMs", -1);
        if (took < 0 && mTurnStartedAt > 0) took = now - mTurnStartedAt;
        mTranscript.endTurn(id, took);
        String status = turn.optString("status");
        if ("failed".equals(status)) {
            JSONObject err = turn.optJSONObject("error");
            String msg = err == null ? "The turn failed" : err.optString("message", "The turn failed");
            if (!msg.equals(mLastError)) mTranscript.notice(msg, true); // "error" already showed it
        } else if ("interrupted".equals(status)) {
            mTranscript.notice("Stopped", false);
        }
        mLastError = null;
        updateWorking();
    }

    /** Turn state after the server went away: nothing is running, nothing can be answered. */
    private void endTurnState() {
        mTurnId = null;
        mAwaiting = false;
        mStopping = false;
        mRetry = null;
        mTranscript.endTurn(null, -1);
        for (ChatItem c : mTranscript.all()) {
            if (c.running()) { c.status = "completed"; mTranscript.dirty(c); }
            if ((c.kind == ChatItem.APPROVAL || c.kind == ChatItem.QUESTION) && !c.resolved) {
                c.resolved = true;
                c.resolution = "Codex restarted";
                mTranscript.dirty(c);
            }
        }
    }

    @Override
    public void onServerRequest(Object id, String method, JSONObject p) {
        String tid = str(p, "threadId");
        if (tid != null && !tid.equals(mThreadId)) {
            // A question for the user waits: the server sends it again when that chat is opened.
            if (ServerRequests.asksUser(method)) toast("Another chat is waiting for your answer");
            else mClient.respondError(id, "That chat is not open in " + APP_NAME);
            return;
        }
        mRequests.show(id, method, p);
    }

    // ------------------------------------------------------------------ threads

    void newChat() {
        leave();
        clearChat();
        mThreadId = null;
        mPrefs.edit().remove("lastThread").apply();
        refreshHeader();
        mComposer.mInput.requestFocus();
    }

    void resume(String id) {
        if (id.equals(mThreadId) && !mTranscript.mItems.isEmpty()) return;
        if (!id.equals(mThreadId)) leave();
        clearChat();
        mThreadId = id;
        final OpenChat chat = mChat;
        chat.id = id;
        refreshHeader();
        banner("Opening chat", false);
        mClient.request("thread/resume", obj("threadId", id), (r, e) -> {
            if (chat != mChat) return;
            hideBanner();
            if (e != null || r == null) {
                // Codex stopped: the chat is fine, and is opened again with the next start.
                if (mClient.getState() != CodexClient.State.READY) { mDetached = true; return; }
                clearChat();
                mThreadId = null;
                mPrefs.edit().remove("lastThread").apply();
                refreshHeader();
                mTranscript.notice("Could not open that chat: " + message(e), true);
                return;
            }
            applyThreadResponse(r, false);
            mApprovals.chatOpened(chat, r, false);
            loadHistory(r.optJSONObject("thread"));
        });
    }

    /** Stops streaming the chat we are leaving, so the server can unload it and free memory.
     *  One that is still working keeps going and is left alone. */
    private void leave() {
        if (mThreadId == null || mTurnId != null || mAwaiting || mDetached) return;
        if (mClient.getState() != CodexClient.State.READY) return;
        mClient.request("thread/unsubscribe", obj("threadId", mThreadId), (r, e) -> {});
    }

    /** Loads the open chat into the server again (after it was unloaded) without its history. */
    private void reattach(OpenChat chat, ChatItem u, OpenChat.Use then) {
        JSONObject p = obj("threadId", chat.id);
        put(p, "excludeTurns", true);
        mClient.request("thread/resume", p, (r, e) -> {
            if (r == null) { failed(chat, u, e); return; }
            chat.cwd = str(r, "cwd");
            mApprovals.chatOpened(chat, r, false);
            if (chat == mChat) {
                mDetached = false;
                applyThreadResponse(r, true);
            }
            then.with(chat);
        });
    }

    /** Runs then once the open chat is loaded in the server (reattaching first if needed). */
    void withThread(OpenChat.Use then) {
        if (mDetached) reattach(mChat, null, then);
        else then.with(mChat);
    }

    /** keepFolder: a folder picked since the request still applies to the next turn. */
    private void applyThreadResponse(JSONObject r, boolean keepFolder) {
        JSONObject t = r.optJSONObject("thread");
        if (t != null) {
            mThreadId = t.optString("id");
            mChat.id = mThreadId;
            String name = str(t, "name");
            if (name != null) mThreadName = name;
        }
        mModels.mServerModel = str(r, "model");
        mModels.mServerEffort = str(r, "reasoningEffort");
        String cwd = str(r, "cwd");
        mChat.cwd = cwd;
        if (!keepFolder || !mFolder.mCwdDirty) {
            if (cwd != null) mFolder.mCwd = cwd;
            mFolder.mCwdDirty = false;
        }
        if (mThreadId != null) mPrefs.edit().putString("lastThread", mThreadId).apply();
        refreshChips();
        refreshHeader();
    }

    private void loadHistory(JSONObject thread) {
        JSONArray turns = thread == null ? null : thread.optJSONArray("turns");
        mTranscript.mBulk = true;
        try {
            if (turns != null) {
                for (int i = 0; i < turns.length(); i++) {
                    JSONObject turn = turns.optJSONObject(i);
                    if (turn == null) continue;
                    JSONArray items = turn.optJSONArray("items");
                    String tid = turn.optString("id", null);
                    if (items != null) for (int j = 0; j < items.length(); j++) mTranscript.applyItem(items.optJSONObject(j), 0, tid);
                    String st = turn.optString("status");
                    if (!"inProgress".equals(st)) mTranscript.endTurn(tid, turn.optLong("durationMs", -1));
                    if ("failed".equals(st)) {
                        JSONObject err = turn.optJSONObject("error");
                        mTranscript.notice(err == null ? "The turn failed" : err.optString("message"), true);
                    } else if ("interrupted".equals(st)) {
                        mTranscript.notice("Stopped", false);
                    } else if ("inProgress".equals(st)) {
                        mTurnId = turn.optString("id");
                        mTurnStartedAt = System.currentTimeMillis();
                    }
                }
            }
        } finally {
            mTranscript.mBulk = false;
        }
        mTranscript.mAdapter.notifyDataSetChanged();
        updateEmpty();
        updateWorking();
        refreshHeader();
        if (!mTranscript.mItems.isEmpty()) mTranscript.mList.scrollToPosition(mTranscript.mItems.size() - 1);
    }

    private void clearChat() {
        if (mThreadId != null) mOtherThreads.add(mThreadId);
        mChat = new OpenChat();
        mExpectSeq++;
        mFolder.mCwdDirty = false;
        mTranscript.clear();
        mFinishedTurns.clear();
        mTurnId = null;
        mAwaiting = false;
        mContextUsedPct = -1;
        mThreadName = null;
        mModels.mServerModel = null;
        mModels.mServerEffort = null;
        mStopping = false;
        mRetry = null;
        mLastError = null;
        mDetached = false;
        updateEmpty();
        updateWorking();
    }

    // ------------------------------------------------------------------ sending

    void send() {
        String text = mComposer.mInput.getText().toString().trim();
        List<String> files = mComposer.attachments();
        if (mComposer.copying()) { toast("Still copying the attachments"); return; }
        if (text.isEmpty() && files.isEmpty()) {
            if (mTurnId != null) interrupt();
            return;
        }
        boolean taken = files.isEmpty() && mSlash.isCommand(text) ? mSlash.run(text) : sendText(text, files);
        if (taken) {
            mComposer.mInput.setText("");
            mComposer.clearAttachments();
        }
    }

    CodexClient client() { return mClient; }

    boolean busy() { return working(); }

    /** A request that starts a turn of its own (compact, review, a shell command) is on its way. */
    void expectTurn() {
        mAwaiting = true;
        updateWorking();
    }

    /** Its answer: the turn, if it came with one; otherwise turn/started follows shortly. */
    void turnRequested(OpenChat chat, JSONObject r, JSONObject e) {
        if (r == null) { failed(chat, null, e); return; }
        if (chat != mChat) return;
        JSONObject t = r.optJSONObject("turn");
        if (t != null && mTurnId == null && !mFinishedTurns.contains(t.optString("id"))) {
            mTurnId = t.optString("id");
            mTurnStartedAt = System.currentTimeMillis();
        }
        if (mTurnId != null) {
            mAwaiting = false;
            updateWorking();
            return;
        }
        // If no turn shows up after all, stop saying "Sending".
        final int seq = ++mExpectSeq;
        mMain.postDelayed(() -> {
            if (seq != mExpectSeq || mTurnId != null || !mAwaiting) return;
            mAwaiting = false;
            updateWorking();
        }, 5000);
    }

    /** Runs then with a chat open and loaded, starting a new one if there is none. */
    void ensureThread(OpenChat.Use then) {
        if (mThreadId == null) startThread(null, then);
        else withThread(then);
    }

    void setThreadName(String name) {
        mThreadName = name;
        refreshHeader();
    }

    void openChatSearch(String q) {
        hideKeyboard();
        mDrawer.openDrawer(Gravity.START);
        mChats.openSearch(q);
    }

    /** Toasts why not, if Codex cannot take a request now. */
    boolean ready() {
        if (mClient.getState() != CodexClient.State.READY) {
            toast("Codex is not running yet");
            return false;
        }
        if (mSignIn.visible()) {
            toast("Sign in first");
            return false;
        }
        return true;
    }

    /** Sends a message to the open chat (starting one if needed); false if Codex is not ready. */
    boolean sendText(String text) { return sendText(text, new ArrayList<>()); }

    /** files: attachments already copied into the home folder, sent as paths (and pictures). */
    boolean sendText(String text, List<String> files) {
        if (!ready()) return false;
        final ChatItem u = new ChatItem(ChatItem.USER);
        u.text.append(text);
        u.files = new ArrayList<>(files);
        u.clientId = UUID.randomUUID().toString();
        u.status = "pending";
        mTranscript.add(u);
        mTranscript.stickToBottom();
        if (mThreadId == null) {
            mAwaiting = true;
            updateWorking();
            startThread(u, chat -> startTurn(chat, u, false));
        } else if (mDetached) {
            mAwaiting = true;
            updateWorking();
            reattach(mChat, u, chat -> startTurn(chat, u, false));
        } else if (mTurnId != null) {
            steer(mChat, u);
        } else {
            startTurn(mChat, u, false);
        }
        refreshHeader();
        return true;
    }

    /** Whatever is sent before the new chat has its id waits for it, in order. If the user has
     *  moved on by then it still goes to that chat, only without touching the screen. */
    private void startThread(ChatItem u, OpenChat.Use then) {
        final OpenChat chat = mChat;
        if (chat.starting != null) { chat.starting.add(new OpenChat.Waiting(u, then)); return; }
        chat.starting = new ArrayList<>();
        chat.starting.add(new OpenChat.Waiting(u, then));
        JSONObject p = new JSONObject();
        if (mModels.mModel != null) put(p, "model", mModels.mModel);
        put(p, "cwd", mFolder.mCwd);
        mApprovals.putStart(p);
        final boolean defaults = !p.has("approvalPolicy");
        mClient.request("thread/start", p, (r, e) -> {
            List<OpenChat.Waiting> waiting = chat.starting;
            chat.starting = null;
            JSONObject t = r == null ? null : r.optJSONObject("thread");
            if (t == null) {
                // Last first: each puts its text ahead of what is in the box already.
                for (int i = waiting.size() - 1; i >= 0; i--) failed(chat, waiting.get(i).message, e);
                return;
            }
            chat.id = t.optString("id");
            chat.cwd = str(r, "cwd");
            mApprovals.chatOpened(chat, r, defaults);
            if (chat == mChat) applyThreadResponse(r, true);
            else mOtherThreads.add(chat.id);
            for (OpenChat.Waiting w : waiting) w.use.with(chat);
        });
    }

    private void startTurn(OpenChat chat, ChatItem u, boolean retried) {
        if (chat == mChat) {
            mAwaiting = true;
            mExpectSeq++;
            updateWorking();
        }
        mApprovals.prepare(chat, () -> sendTurn(chat, u, retried));
    }

    private void sendTurn(OpenChat chat, ChatItem u, boolean retried) {
        JSONObject p = obj("threadId", chat.id);
        put(p, "input", input(u.text.toString(), u.files));
        put(p, "clientUserMessageId", u.clientId);
        if (mModels.mModel != null) put(p, "model", mModels.mModel);
        if (mModels.mEffort != null) put(p, "effort", mModels.mEffort);
        final String cwd = chat == mChat && mFolder.mCwdDirty ? mFolder.mCwd : null;
        if (cwd != null) put(p, "cwd", cwd);
        mApprovals.putTurn(chat, p);
        mClient.request("turn/start", p, (r, e) -> {
            if (r == null) {
                // The server lost the chat (unloaded, or restarted under us): load it, try once more.
                if (!retried && message(e).contains("thread not found")) {
                    reattach(chat, u, c -> startTurn(c, u, true));
                    return;
                }
                failed(chat, u, e);
                return;
            }
            if (chat != mChat) return;
            if (cwd != null) {
                chat.cwd = cwd;
                if (cwd.equals(mFolder.mCwd)) mFolder.mCwdDirty = false;
            }
            JSONObject t = r.optJSONObject("turn");
            if (t != null && mTurnId == null && !mFinishedTurns.contains(t.optString("id"))) {
                mTurnId = t.optString("id");
                mTurnStartedAt = System.currentTimeMillis();
            }
            mAwaiting = false;
            updateWorking();
        });
    }

    /** Gives the chat the approval mode ahead of a request that cannot carry it, then runs then. */
    void applyMode(OpenChat chat, Runnable then) {
        mApprovals.prepare(chat, () -> {
            JSONObject p = obj("threadId", chat.id);
            mApprovals.putTurn(chat, p);
            if (p.length() == 1) { then.run(); return; }
            mClient.request("thread/settings/update", p, (r, e) -> {
                if (r == null) failed(chat, null, e);
                else then.run();
            });
        });
    }

    private void steer(OpenChat chat, ChatItem u) {
        JSONObject p = obj("threadId", chat.id);
        put(p, "input", input(u.text.toString(), u.files));
        put(p, "clientUserMessageId", u.clientId);
        put(p, "expectedTurnId", mTurnId);
        mClient.request("turn/steer", p, (r, e) -> {
            if (r != null) return;
            // The turn ended in between: start a new one.
            if (chat != mChat || mTurnId == null) startTurn(chat, u, false);
            else failed(chat, u, e);
        });
    }

    private void interrupt() {
        if (mThreadId == null || mTurnId == null) return;
        JSONObject p = obj("threadId", mThreadId);
        put(p, "turnId", mTurnId);
        mStopping = true;
        updateWorking();
        final OpenChat chat = mChat;
        mClient.request("turn/interrupt", p, (r, e) -> {
            if (e == null || chat != mChat) return;
            mStopping = false;
            updateWorking();
            toast("Could not stop: " + message(e));
        });
    }

    /** A request failed: u (the message it carried, if any) goes back into the box, ahead of
     *  anything typed since. */
    void failed(OpenChat chat, ChatItem u, JSONObject e) {
        if (u != null) {
            if (chat == mChat) mTranscript.remove(u);
            String typed = mComposer.mInput.getText().toString();
            mComposer.mInput.setText(typed.trim().isEmpty() || u.text.length() == 0 ? u.text + typed : u.text + "\n\n" + typed);
            mComposer.mInput.setSelection(mComposer.mInput.length());
            if (u.files != null && !u.files.isEmpty()) mComposer.restoreAttachments(u.files);
        }
        if (chat != mChat) {
            toast((u != null ? "Not sent to the other chat: " : "") + message(e));
            return;
        }
        mAwaiting = false;
        mTranscript.notice((u != null ? "Not sent: " : "") + message(e), true);
        updateWorking();
    }

    /** The turn's input: the text with a list of the attached files, and each picture itself. */
    private static JSONArray input(String text, List<String> files) {
        List<java.io.File> fs = new ArrayList<>();
        if (files != null) for (String f : files) fs.add(new java.io.File(f));
        String body = fs.isEmpty() ? text : (text.isEmpty() ? "" : text + "\n\n") + Files.attachedBlock(fs);
        JSONObject o = new JSONObject();
        put(o, "type", "text");
        put(o, "text", body);
        put(o, "text_elements", new JSONArray());
        JSONArray a = new JSONArray().put(o);
        for (java.io.File f : fs) {
            if (!Files.isImage(f.getPath())) continue;
            JSONObject img = new JSONObject();
            put(img, "type", "localImage");
            put(img, "path", f.getAbsolutePath());
            a.put(img);
        }
        return a;
    }

    // ------------------------------------------------------------------ status and header

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (!working()) return;
            for (ChatItem c : mTranscript.all()) {
                if (c.running() && (c.kind == ChatItem.COMMAND || c.kind == ChatItem.REASONING
                        || c.kind == ChatItem.GROUP)) mTranscript.dirty(c);
            }
            updateWorking();
        }
    };

    private boolean working() { return mTurnId != null || mAwaiting; }

    void updateWorking() {
        if (mStatusBar == null) return;
        boolean w = working();
        mStatusBar.setVisibility(w ? View.VISIBLE : View.GONE);
        mComposer.update(w);
        if (!w) { mMain.removeCallbacks(mTick); return; }
        String now = currentActivity();
        // Nothing moves until they answer, the clock included; the answer calls this again.
        boolean waiting = WAITING.equals(now);
        mStatusText.setText(now);
        mStatusTime.setText(mTurnId == null || waiting ? "" : Ui.duration(System.currentTimeMillis() - mTurnStartedAt));
        mMain.removeCallbacks(mTick);
        if (!waiting) mMain.postDelayed(mTick, 1000);
    }

    private static final String WAITING = "Waiting for you";

    private String currentActivity() {
        if (mStopping) return "Stopping…";
        if (mRetry != null) return mRetry;
        if (mTurnId == null) return "Sending…";
        List<ChatItem> rows = mTranscript.all();
        for (ChatItem c : rows) {
            if ((c.kind == ChatItem.APPROVAL || c.kind == ChatItem.QUESTION) && !c.resolved) return WAITING;
        }
        for (int i = rows.size() - 1; i >= 0; i--) {
            ChatItem c = rows.get(i);
            if (!c.running()) continue;
            switch (c.kind) {
                case ChatItem.REASONING: {
                    String last = Ui.plain(ChatItem.lastLines(c.text, 1));
                    return last.isEmpty() || last.length() > 60 ? "Thinking…" : last;
                }
                case ChatItem.COMMAND: return "Running " + (c.text.length() > 0 ? c.text.toString() : c.title);
                case ChatItem.FILES: return "Editing files…";
                case ChatItem.TOOL: return c.title;
                case ChatItem.ASSISTANT: return "Writing…";
                case ChatItem.IMAGE: return "Generating image…";
                default: break;
            }
        }
        return "Working…";
    }

    private void banner(String text, boolean actionable) {
        mBanner.setText(text);
        mBanner.setTextColor(actionable ? Ui.AMBER : Ui.MUTED);
        mBanner.setVisibility(View.VISIBLE);
        mBanner.setOnClickListener(actionable ? v -> restartCodex() : null);
    }

    private void hideBanner() { mBanner.setVisibility(View.GONE); }

    boolean fullLabels() { return mPrefs.getBoolean("fullLabels", false); }
    /** Thinking stays in the open instead of folding away with the work around it. */
    boolean showThinking() { return mPrefs.getBoolean("showThinking", false); }
    boolean showUsed() { return mPrefs.getBoolean("usageUsed", false); }

    private String contextLabel() {
        if (mContextUsedPct < 0) return null;
        return showUsed() ? mContextUsedPct + "% context used" : (100 - mContextUsedPct) + "% context left";
    }

    void refreshHeader() {
        if (mTitle == null) return;
        if (mTerminalTab) {
            mTitle.setText(mTerminal.title());
            mSubtitle.setText(mTerminal.subtitle());
            return;
        }
        String title = mThreadName;
        if (title == null || title.isEmpty()) {
            for (ChatItem c : mTranscript.mItems) if (c.kind == ChatItem.USER) { title = c.text.toString(); break; }
        }
        if (title == null || title.isEmpty()) title = mThreadId == null ? "New chat" : "Chat";
        mTitle.setText(title.replace('\n', ' '));
        List<String> parts = new ArrayList<>();
        String m = mModels.modelLabel();
        if (m != null) parts.add(m);
        parts.add(mFolder.folderLabel());
        String c = contextLabel();
        if (c != null) parts.add(c);
        mSubtitle.setText(TextUtils.join("  ·  ", parts));
    }

    void refreshChips() {
        if (mComposer == null) return;
        String m = mModels.modelLabel();
        mComposer.mChipModel.setText(m == null ? "Model" : m);
        mComposer.mChipMode.setText(mApprovals.label(fullLabels()));
        mComposer.mChipMode.setTextColor(mApprovals.unrestricted() ? Ui.AMBER : Ui.MUTED);
        mComposer.mChipFolder.setText(mFolder.folderLabel());
        refreshHeader();
    }

    private void readRateLimits() {
        mClient.request("account/rateLimits/read", new JSONObject(), (r, e) -> {
            if (r == null) return;
            mRateLimits = r.optJSONObject("rateLimits");
            refreshUsage();
        });
    }

    void refreshUsage() {
        if (mChats != null) mChats.showUsage(mRateLimits, showUsed());
    }

    void updateEmpty() {
        if (mEmpty == null) return;
        mEmpty.setVisibility(mTranscript.mItems.isEmpty() && !mSignIn.visible() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ views

    private View buildUi() {
        mDrawer = new DrawerLayout(this);
        mDrawer.setBackgroundColor(Ui.BG);
        mDrawer.setScrimColor(0x99000000);

        LinearLayout main = Ui.column(this);
        main.setBackgroundColor(Ui.BG);
        mMainColumn = main;

        // One header for both tabs: menu, title, the Chat | Terminal switch, new.
        LinearLayout bar = Ui.row(this);
        bar.setPadding(dp(4), dp(6), dp(4), dp(6));
        TextView menu = icon("☰", "Menu");
        menu.setOnClickListener(v -> mDrawer.openDrawer(Gravity.START));
        LinearLayout titles = Ui.column(this);
        mTitle = Ui.text(this, 16, Ui.TEXT);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        mSubtitle = Ui.text(this, 12, Ui.MUTED);
        mSubtitle.setSingleLine(true);
        mSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(mTitle);
        titles.addView(mSubtitle);
        Ui.margins(mSubtitle, 0, dp(3), 0, 0);
        titles.setOnClickListener(v -> { if (mTerminalTab && mTerminal.count() > 0) mTerminal.textMenu(); });
        LinearLayout pill = Ui.row(this);
        pill.setBackground(Ui.round(this, Ui.SURFACE, 17, Ui.BORDER));
        pill.setPadding(dp(3), dp(3), dp(3), dp(3));
        mTabChat = tab("Chat");
        mTabTerminal = tab("Terminal");
        mTabChat.setOnClickListener(v -> showTab(false, true));
        mTabTerminal.setOnClickListener(v -> showTab(true, true));
        pill.addView(mTabChat);
        pill.addView(mTabTerminal);
        mPlus = icon("+", "New chat");
        mPlus.setTextSize(24);
        mPlus.setOnClickListener(v -> {
            if (mTerminalTab) mTerminal.add();
            else newChat();
            refreshHeader();
        });
        bar.addView(menu);
        bar.addView(titles, Ui.weight());
        bar.addView(pill);
        Ui.margins(pill, dp(8), 0, dp(2), 0);
        bar.addView(mPlus);
        main.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        main.addView(Sheets.divider(this));

        FrameLayout stack = new FrameLayout(this);
        stack.addView(mTerminal.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout chat = Ui.column(this);
        chat.setBackgroundColor(Ui.BG);
        chat.setClickable(true);
        SwipeFrame swipe = new SwipeFrame(this, this::openAppDrawer);
        swipe.addView(chat, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mChatColumn = swipe;
        stack.addView(swipe, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        main.addView(stack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mBanner = Ui.text(this, 13, Ui.MUTED);
        mBanner.setPadding(dp(16), dp(9), dp(16), dp(9));
        mBanner.setBackgroundColor(Ui.SURFACE);
        mBanner.setVisibility(View.GONE);
        chat.addView(mBanner, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout body = new FrameLayout(this);
        mRequests = new ServerRequests(this);
        mTranscript = new Transcript(this, mMain, mRequests);
        body.addView(mTranscript.mList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mEmpty = buildEmpty();
        body.addView(mEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        mSignIn = new SignInScreen(this);
        body.addView(mSignIn.mView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        chat.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout status = Ui.row(this);
        status.setPadding(dp(16), dp(6), dp(10), dp(6));
        ProgressBar spin = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spin.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= 21) spin.setIndeterminateTintList(ColorStateList.valueOf(Ui.MUTED));
        mStatusText = Ui.text(this, 13, Ui.MUTED);
        mStatusText.setSingleLine(true);
        mStatusText.setEllipsize(TextUtils.TruncateAt.END);
        mStatusTime = Ui.mono(this, 12, Ui.FAINT);
        TextView stop = Ui.chip(this, "Stop");
        stop.setOnClickListener(v -> interrupt());
        status.addView(spin, new LinearLayout.LayoutParams(dp(16), dp(16)));
        status.addView(mStatusText, Ui.weight());
        status.addView(mStatusTime);
        status.addView(stop);
        Ui.margins(mStatusText, dp(10), 0, dp(8), 0);
        Ui.margins(mStatusTime, 0, 0, dp(10), 0);
        mStatusBar = status;
        chat.addView(status, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mSlash = new SlashCommands(this);
        mComposer = new Composer(this);
        chat.addView(mComposer.mView, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mDrawer.addView(main, new DrawerLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        DrawerLayout.LayoutParams dl = new DrawerLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT);
        dl.gravity = Gravity.START;
        mChats = new ChatDrawer(this);
        mDrawer.addView(mChats.mView, dl);
        mDrawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerStateChanged(int state) {
                // The keyboard would sit over the drawer; tapping the terminal brings it back.
                if (state != DrawerLayout.STATE_IDLE && !mDrawer.isDrawerOpen(Gravity.START)) hideKeyboard();
            }

            @Override
            public void onDrawerOpened(View drawerView) {
                if (mTerminalTab) mChats.renderSessions();
                if (mClient.getState() == CodexClient.State.READY) {
                    mChats.loadThreads();
                    readRateLimits();
                }
            }
        });
        return mDrawer;
    }

    private View buildEmpty() {
        LinearLayout c = Ui.column(this);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(32), 0, dp(32), dp(40));
        TextView t = Ui.text(this, 22, Ui.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText("What are we building?");
        t.setGravity(Gravity.CENTER);
        TextView s = Ui.text(this, 14, Ui.MUTED);
        s.setGravity(Gravity.CENTER);
        s.setLineSpacing(0, 1.3f);
        s.setText("Codex works in the same Linux world as the Terminal tab. Install anything there with pkg; Codex sees it, and chats started with codex in the terminal show up in the list.");
        TextView open = Ui.button(this, "Open the terminal", false);
        open.setOnClickListener(v -> showTab(true, true));
        c.addView(t);
        c.addView(s);
        c.addView(open);
        Ui.margins(s, 0, dp(10), 0, dp(18));
        return c;
    }

    private TextView tab(String label) {
        TextView t = Ui.text(this, 13, Ui.MUTED);
        t.setText(label);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        return t;
    }

    private TextView icon(String glyph, String description) {
        TextView t = Ui.text(this, 20, Ui.TEXT);
        t.setText(glyph);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(description);
        t.setBackground(Ui.ripple(this, Ui.BG, 20, 0));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return t;
    }

    void openSettings() { new SettingsSheet(this, mPrefs).open(); }

    // ------------------------------------------------------------------ helpers

    private int dp(float v) { return Ui.dp(this, v); }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Codex", text));
        toast("Copied");
    }
}
