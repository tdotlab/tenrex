package com.termux.app.codex;

import android.Manifest;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The chat front end. Everything Codex does arrives as app-server notifications and lands in
 * {@link ChatItem}s; the list redraws changed rows at most every {@link #FLUSH_MS}.
 * The Termux specifics (bootstrap, service, terminal) live in the subclass, which is Termux's own
 * TermuxActivity (patched by frontend/patch-termux.py): one activity, a Chat tab and a Terminal tab.
 */
public abstract class CodexChatActivity extends androidx.appcompat.app.AppCompatActivity implements CodexClient.Listener {

    protected abstract void ensureBootstrap(Runnable done);
    protected abstract void startBackgroundService();
    protected abstract String terminalTitle();
    protected abstract String terminalSubtitle();
    protected abstract void newTerminalSession();
    /** Focus (and so the keyboard) moves to the terminal when shown and leaves it when hidden. */
    protected abstract void onTerminalTabShown(boolean shown);
    // Terminal sessions, listed in our own drawer instead of Termux's.
    protected abstract int terminalSessionCount();
    protected abstract int terminalCurrentSession();
    protected abstract String terminalSessionLabel(int i);
    protected abstract String terminalSessionDetail(int i);
    protected abstract void switchTerminalSession(int i);
    protected abstract void closeTerminalSession(int i);
    protected abstract void renameTerminalSession(int i, String name);
    protected abstract void openTerminalSettings();
    protected abstract boolean terminalExtraKeysShown();
    protected abstract void setTerminalExtraKeysShown(boolean shown);

    static final String APP_NAME = "Abrax";
    private static final int FLUSH_MS = 70;
    private static final int REQ_MIC = 7301;
    private static final Object PAYLOAD = new Object();
    private static final String[] MODES = {"Default", "Ask first", "Full access"};
    private static final String[] MODES_SHORT = {"Default", "Ask", "Full"};
    private static final int FOLDER_CHIP_MAX = 14;
    private static final String[] MODE_HINTS = {
        "Follow ~/.codex/config.toml",
        "Approve anything not known to be safe",
        "Run anything without asking. There is no sandbox on Android."
    };

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final CodexClient mClient = CodexClient.get();
    private final List<ChatItem> mItems = new ArrayList<>();
    private final Map<String, ChatItem> mById = new HashMap<>();
    private final Set<ChatItem> mDirty = new LinkedHashSet<>();
    private final Set<String> mFinishedTurns = new HashSet<>();
    private final Set<String> mWarned = new HashSet<>();

    private SharedPreferences mPrefs;
    private ChatAdapter mAdapter;
    private RecyclerView mList;
    private LinearLayoutManager mLayout;
    private DrawerLayout mDrawer;
    private LinearLayout mThreadList;
    private TextView mTitle, mSubtitle, mBanner, mStatusText, mStatusTime, mUsage, mSignInStatus;
    private SendView mSend;
    private LinearLayout mSessionList;
    private View mDrawerChatItems, mDrawerTermItems;
    private TextView mDrawerListLabel;
    private View mThreadScroll;
    private TextView mChipModel, mChipMode, mChipFolder;
    private TextView mTabChat, mTabTerminal, mPlus;
    private View mStatusBar, mEmpty, mSignIn, mChatColumn, mTerminalArea;
    private EditText mInput;
    private boolean mTerminalTab;

    // dictation
    private SpeechRecognizer mRecognizer;
    private boolean mListening;
    private String mDictBase = "", mDictDone = "";
    private View mComposerTools, mDictTools;
    private WaveView mWave;
    private View mMic;

    private String mThreadId, mThreadName, mTurnId;
    private boolean mAwaiting;          // sent, turn not started yet
    private long mTurnStartedAt;
    private String mModel, mEffort;     // user overrides, null = config default
    private String mServerModel, mServerEffort;
    private String mCwd;
    private boolean mCwdDirty;
    private int mMode;
    private boolean mModeSent;
    private JSONArray mModels = new JSONArray();
    private long mContextUsedPct = -1;
    private JSONObject mRateLimits;
    private ChatItem mPlanItem;
    private String mPlanTurn;
    private boolean mFlushPosted, mBulk, mTriedResume, mRestartWanted;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mPrefs = getSharedPreferences("codexlab", MODE_PRIVATE);
        mModel = mPrefs.getString("model", null);
        mEffort = mPrefs.getString("effort", null);
        mMode = mPrefs.getInt("mode", 0);
        mCwd = mPrefs.getString("cwd", CodexOverlay.home());
        if (!new File(mCwd).isDirectory()) mCwd = CodexOverlay.home();
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Ui.BG);
            getWindow().setNavigationBarColor(Ui.BG);
        }
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    /**
     * Called by the subclass once its own layout is set: moves {@code terminalArea} (Termux's
     * terminal, extra keys and session drawer) into the tab stack under the shared header.
     */
    protected final void installChat(View terminalArea) {
        ViewGroup root = (ViewGroup) terminalArea.getParent();
        int index = root.indexOfChild(terminalArea);
        root.removeView(terminalArea);
        mTerminalArea = terminalArea;
        View shell = buildUi(terminalArea);
        ViewGroup.LayoutParams lp = root instanceof LinearLayout
            ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(shell, index, lp);
        showTab(mPrefs.getBoolean("terminalTab", false), false);
        refreshChips();
        refreshHeader();
        updateWorking();
        mClient.addListener(this);
        banner("Preparing the Linux environment", false);
        ensureBootstrap(this::afterBootstrap);
    }

    @Override
    protected void onPause() {
        stopDictation(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopDictation(false);
        mClient.removeListener(this);
        mMain.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mDrawer != null && mDrawer.isDrawerOpen(Gravity.START)) { mDrawer.closeDrawer(Gravity.START); return; }
        if (mListening) { stopDictation(true); return; }
        if (mTerminalTab) { showTab(false, true); return; }
        moveTaskToBack(true);
    }

    // ------------------------------------------------------------------ tabs

    protected final void showChatTab() { if (mTerminalTab) showTab(false, true); }

    private void showTab(boolean terminal, boolean user) {
        if (mChatColumn == null) return;
        boolean changed = terminal != mTerminalTab;
        mTerminalTab = terminal;
        mPrefs.edit().putBoolean("terminalTab", terminal).apply();
        if (terminal) {
            stopDictation(true);
            mInput.clearFocus();
            mChatColumn.setVisibility(View.GONE);
            ((ViewGroup) mTerminalArea).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            mTerminalArea.setVisibility(View.VISIBLE);
        } else {
            // INVISIBLE, not GONE: the terminal keeps its size, so a session can start behind the
            // chat. Blocking focus keeps Termux's own focus requests (and keyboard) off it.
            ((ViewGroup) mTerminalArea).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            mTerminalArea.setVisibility(View.INVISIBLE);
            mChatColumn.setVisibility(View.VISIBLE);
        }
        mDrawer.closeDrawer(Gravity.START, false);
        styleDrawer();
        styleTab(mTabChat, !terminal);
        styleTab(mTabTerminal, terminal);
        mPlus.setContentDescription(terminal ? "New terminal session" : "New chat");
        refreshHeader();
        if (changed || !user) onTerminalTabShown(terminal);
        if (!terminal && changed) hideKeyboard();
    }

    private void styleTab(TextView t, boolean selected) {
        t.setTextColor(selected ? 0xFF000000 : Ui.MUTED);
        t.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setBackground(selected ? Ui.round(this, Ui.ACCENT, 14, 0) : null);
    }

    /** The subclass calls this when sessions or their titles change. */
    protected final void refreshTerminalHeader() {
        if (!mTerminalTab) return;
        refreshHeader();
        if (mDrawer != null && mDrawer.isDrawerOpen(Gravity.START)) renderSessions();
    }

    /** Termux's own drawer is never shown; anything that opens it lands here. */
    protected final void openAppDrawer() {
        if (mDrawer != null) mDrawer.openDrawer(Gravity.START);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View v = getCurrentFocus();
        if (imm != null) imm.hideSoftInputFromWindow(v != null ? v.getWindowToken() : mDrawer.getWindowToken(), 0);
    }

    private void afterBootstrap() {
        try { startBackgroundService(); } catch (Exception ignored) {}
        CodexOverlay.quietMotd();
        if (CodexOverlay.isCurrent(this)) { startCodex(); return; }
        banner("Installing Codex", false);
        final Context ctx = getApplicationContext();
        new Thread(() -> {
            try {
                CodexOverlay.install(ctx, (what, done, total) -> mMain.post(() ->
                    banner("Installing Codex  " + (total > 0 ? done * 100 / total : 0) + "%", false)));
                mMain.post(this::startCodex);
            } catch (Exception e) {
                final String m = String.valueOf(e.getMessage());
                mMain.post(() -> banner("Could not install Codex: " + m, true));
            }
        }, "codex-install").start();
    }

    private void startCodex() {
        if (mClient.getState() == CodexClient.State.READY) { onReady(); return; }
        if (mClient.getState() == CodexClient.State.STARTING) { banner("Starting Codex", false); return; }
        banner("Starting Codex", false);
        mClient.start(CodexOverlay.codexPath(), CodexOverlay.home(), CodexOverlay.environment(this), versionName());
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    // ------------------------------------------------------------------ client events

    @Override
    public void onStateChanged(CodexClient.State state, String detail) {
        if (state == CodexClient.State.READY) {
            onReady();
        } else if (state == CodexClient.State.EXITED) {
            mTurnId = null;
            mAwaiting = false;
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
            JSONObject acct = r == null ? null : r.optJSONObject("account");
            boolean needed = r == null || r.optBoolean("requiresOpenaiAuth", true);
            if (acct == null && needed && r != null) {
                showSignIn(true);
            } else {
                showSignIn(false);
                afterSignedIn();
            }
        });
    }

    private void afterSignedIn() {
        loadModels(null);
        readRateLimits();
        if (mThreadId == null && !mTriedResume) {
            mTriedResume = true;
            String last = mPrefs.getString("lastThread", null);
            if (last != null) resume(last);
        } else if (mThreadId != null && mItems.isEmpty()) {
            String id = mThreadId;
            mThreadId = null;
            resume(id);
        }
    }

    @Override
    public void onNotification(String method, JSONObject p) {
        String tid = str(p, "threadId");
        if (tid != null && mThreadId != null && !tid.equals(mThreadId)) {
            if ("thread/name/updated".equals(method)) return;
            return; // another thread (e.g. a terminal session); the drawer shows it
        }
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
            case "item/started": applyItem(p.optJSONObject("item"), 1); break;
            case "item/completed": applyItem(p.optJSONObject("item"), 2); break;
            case "item/agentMessage/delta": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.ASSISTANT);
                c.text.append(p.optString("delta"));
                if (c.status.isEmpty()) c.status = "inProgress";
                dirty(c);
                break;
            }
            case "item/reasoning/summaryTextDelta": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.REASONING);
                summaryMode(c);
                c.text.append(p.optString("delta"));
                dirty(c);
                break;
            }
            case "item/reasoning/summaryPartAdded": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.REASONING);
                summaryMode(c);
                if (c.text.length() > 0) c.text.append("\n\n");
                break;
            }
            case "item/reasoning/textDelta": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.REASONING);
                if (!"summary".equals(c.title)) { c.text.append(p.optString("delta")); dirty(c); }
                break;
            }
            case "item/commandExecution/outputDelta": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.COMMAND);
                c.appendOutput(p.optString("delta"));
                dirty(c);
                break;
            }
            case "item/plan/delta": {
                ChatItem c = byId(str(p, "itemId"), ChatItem.PLAN);
                c.text.append(p.optString("delta"));
                dirty(c);
                break;
            }
            case "turn/plan/updated": {
                String turn = str(p, "turnId");
                if (mPlanItem == null || turn == null || !turn.equals(mPlanTurn)) {
                    mPlanItem = new ChatItem(ChatItem.PLAN);
                    mPlanTurn = turn;
                    add(mPlanItem);
                }
                mPlanItem.steps = p.optJSONArray("plan");
                mPlanItem.text.setLength(0);
                String ex = str(p, "explanation");
                if (ex != null) mPlanItem.text.append(ex);
                dirty(mPlanItem);
                break;
            }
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
            case "error": {
                JSONObject err = p.optJSONObject("error");
                String msg = err == null ? "Unknown error" : err.optString("message", "Unknown error");
                boolean retry = p.optBoolean("willRetry");
                notice(retry ? "Retrying: " + msg : msg, !retry);
                break;
            }
            case "warning": {
                // Server warnings (missing helpers, skill budget) repeat on every thread; show each once.
                String msg = str(p, "message");
                if (msg != null && !msg.isEmpty() && mWarned.add(msg)) {
                    ChatItem c = new ChatItem(ChatItem.NOTICE);
                    c.text.append(msg);
                    c.status = "warning";
                    add(c);
                }
                break;
            }
            case "account/login/completed": {
                if (p.optBoolean("success")) {
                    showSignIn(false);
                    afterSignedIn();
                } else if (mSignInStatus != null) {
                    String e = str(p, "error");
                    mSignInStatus.setText("Sign-in failed" + (e == null ? "" : ": " + e));
                }
                break;
            }
            case "account/updated": {
                if (mSignIn.getVisibility() == View.VISIBLE) onReady();
                break;
            }
            case "account/rateLimits/updated": {
                mRateLimits = p.optJSONObject("rateLimits");
                refreshUsage();
                break;
            }
            case "serverRequest/resolved": {
                Object rid = p.opt("requestId");
                for (ChatItem c : mItems) {
                    if (c.requestId != null && !c.resolved && String.valueOf(c.requestId).equals(String.valueOf(rid))) {
                        c.resolved = true;
                        c.resolution = "Answered";
                        dirty(c);
                    }
                }
                break;
            }
            default: break;
        }
    }

    private void summaryMode(ChatItem c) {
        if (!"summary".equals(c.title)) {
            c.title = "summary";
            c.text.setLength(0); // drop raw reasoning once a summary starts
        }
    }

    private void onTurnCompleted(JSONObject turn) {
        if (turn == null) return;
        String id = turn.optString("id");
        mFinishedTurns.add(id);
        if (mTurnId == null || mTurnId.equals(id)) {
            mTurnId = null;
            mAwaiting = false;
        }
        long now = System.currentTimeMillis();
        for (ChatItem c : mItems) {
            if (c.running() && (c.kind == ChatItem.REASONING || c.kind == ChatItem.ASSISTANT || c.kind == ChatItem.TOOL)) {
                c.status = "completed";
                if (c.kind == ChatItem.REASONING && c.durationMs < 0) c.durationMs = now - c.startedAt;
                dirty(c);
            }
        }
        String status = turn.optString("status");
        if ("failed".equals(status)) {
            JSONObject err = turn.optJSONObject("error");
            notice(err == null ? "The turn failed" : err.optString("message", "The turn failed"), true);
        } else if ("interrupted".equals(status)) {
            notice("Stopped", false);
        }
        updateWorking();
    }

    @Override
    public void onServerRequest(Object id, String method, JSONObject p) {
        String tid = str(p, "threadId");
        if (tid != null && mThreadId != null && !tid.equals(mThreadId)) {
            mClient.respondError(id, "That chat is not open in " + APP_NAME);
            return;
        }
        switch (method) {
            case "item/commandExecution/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                JSONObject net = p.optJSONObject("networkApprovalContext");
                if (net != null) {
                    c.title = "Allow network access?";
                    c.text.append(net.optString("host"));
                } else {
                    c.title = "Run this command?";
                    String cmd = str(p, "command");
                    if (cmd != null) c.text.append(cmd);
                }
                String reason = str(p, "reason");
                if (reason != null) c.output.append(reason);
                add(c);
                break;
            }
            case "item/fileChange/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                c.title = "Apply these edits?";
                ChatItem files = mById.get(str(p, "itemId"));
                if (files != null && files.changes != null) {
                    for (int i = 0; i < files.changes.length(); i++) {
                        JSONObject ch = files.changes.optJSONObject(i);
                        if (ch == null) continue;
                        if (c.text.length() > 0) c.text.append('\n');
                        c.text.append(Ui.shortPath(ch.optString("path")));
                    }
                }
                String reason = str(p, "reason");
                String root = str(p, "grantRoot");
                if (reason != null) c.output.append(reason);
                if (root != null) c.output.append(c.output.length() > 0 ? "\n" : "").append("Also allows writes under ").append(Ui.shortPath(root));
                add(c);
                break;
            }
            case "item/permissions/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                c.title = "Grant more access?";
                c.text.append(describePermissions(p.optJSONObject("permissions")));
                String reason = str(p, "reason");
                if (reason != null) c.output.append(reason);
                add(c);
                break;
            }
            case "item/tool/requestUserInput": {
                add(request(ChatItem.QUESTION, id, method, p));
                break;
            }
            case "mcpServer/elicitation/request": {
                JSONObject res = new JSONObject();
                put(res, "action", "decline");
                put(res, "content", JSONObject.NULL);
                put(res, "_meta", JSONObject.NULL);
                mClient.respond(id, res);
                notice("Declined a form request from MCP server " + p.optString("serverName", ""), false);
                break;
            }
            default:
                mClient.respondError(id, APP_NAME + " does not handle " + method + " yet");
        }
        updateWorking();
    }

    private ChatItem request(int kind, Object id, String method, JSONObject p) {
        ChatItem c = new ChatItem(kind);
        c.requestId = id;
        c.requestMethod = method;
        c.requestParams = p;
        return c;
    }

    private static String describePermissions(JSONObject perms) {
        if (perms == null) return "";
        StringBuilder sb = new StringBuilder();
        JSONObject net = perms.optJSONObject("network");
        if (net != null && net.optBoolean("enabled", true)) sb.append("Network access");
        JSONObject fs = perms.optJSONObject("fileSystem");
        if (fs != null) {
            JSONArray w = fs.optJSONArray("write");
            JSONArray r = fs.optJSONArray("read");
            if (w != null) for (int i = 0; i < w.length(); i++) sb.append(sb.length() > 0 ? "\n" : "").append("Write ").append(Ui.shortPath(w.optString(i)));
            if (r != null) for (int i = 0; i < r.length(); i++) sb.append(sb.length() > 0 ? "\n" : "").append("Read ").append(Ui.shortPath(r.optString(i)));
        }
        return sb.length() > 0 ? sb.toString() : perms.toString();
    }

    private final ChatAdapter.Actions mActions = new ChatAdapter.Actions() {
        @Override
        public void onDecision(ChatItem item, Object decision, String label) {
            JSONObject res = new JSONObject();
            boolean yes = ChatAdapter.isPositive(decision);
            if ("item/permissions/requestApproval".equals(item.requestMethod)) {
                JSONObject asked = item.requestParams == null ? null : item.requestParams.optJSONObject("permissions");
                put(res, "permissions", !yes || asked == null ? new JSONObject() : asked);
                put(res, "scope", "acceptForSession".equals(decision) ? "session" : "turn");
            } else {
                put(res, "decision", decision);
            }
            mClient.respond(item.requestId, res);
            item.resolved = true;
            item.resolution = (yes ? "✓ " : "✕ ") + label;
            dirty(item);
            updateWorking();
        }

        @Override
        public void onAnswer(ChatItem item, JSONObject answers) {
            JSONObject res = new JSONObject();
            put(res, "answers", answers);
            mClient.respond(item.requestId, res);
            item.resolved = true;
            item.resolution = "Answered";
            dirty(item);
            updateWorking();
        }

        @Override
        public void onCopy(String text) { copy(text); }
    };

    // ------------------------------------------------------------------ items

    /** phase 0 = history, 1 = started, 2 = completed. */
    private ChatItem applyItem(JSONObject it, int phase) {
        if (it == null) return null;
        String type = it.optString("type");
        String id = str(it, "id");
        long now = System.currentTimeMillis();
        ChatItem c;
        switch (type) {
            case "userMessage": {
                String text = userText(it.optJSONArray("content"));
                c = id == null ? null : mById.get(id);
                if (c == null) c = pendingUser(str(it, "clientId"), text);
                if (c == null) { c = new ChatItem(ChatItem.USER); add(c); }
                c.id = id;
                if (id != null) mById.put(id, c);
                c.status = "completed";
                c.text.setLength(0);
                c.text.append(text);
                refreshHeader();
                break;
            }
            case "agentMessage": {
                c = ensure(ChatItem.ASSISTANT, id);
                String t = str(it, "text");
                if (t != null && (phase != 1 || c.text.length() == 0)) { c.text.setLength(0); c.text.append(t); }
                c.status = phase == 1 ? "inProgress" : "completed";
                break;
            }
            case "reasoning": {
                c = ensure(ChatItem.REASONING, id);
                String summary = join(it.optJSONArray("summary"), "\n\n");
                String content = join(it.optJSONArray("content"), "\n\n");
                if (!summary.isEmpty()) { c.title = "summary"; c.text.setLength(0); c.text.append(summary); }
                else if (!content.isEmpty() && c.text.length() == 0) c.text.append(content);
                if (phase == 1) { c.status = "inProgress"; c.startedAt = now; }
                else {
                    // Only a start we saw gives a real duration; otherwise it reads "Thought".
                    if (phase == 2 && c.durationMs < 0 && c.running()) c.durationMs = now - c.startedAt;
                    c.status = "completed";
                }
                break;
            }
            case "commandExecution": {
                c = ensure(ChatItem.COMMAND, id);
                c.title = str(it, "command");
                c.text.setLength(0);
                c.text.append(commandLabel(it.optJSONArray("commandActions")));
                c.status = it.optString("status", phase == 1 ? "inProgress" : "completed");
                c.exitCode = it.isNull("exitCode") ? null : it.optInt("exitCode");
                if (!it.isNull("durationMs")) c.durationMs = it.optLong("durationMs");
                String out = str(it, "aggregatedOutput");
                if (out != null && phase != 1) { c.output.setLength(0); c.appendOutput(out); }
                if (phase == 1) c.startedAt = now;
                break;
            }
            case "fileChange": {
                c = ensure(ChatItem.FILES, id);
                c.changes = it.optJSONArray("changes");
                c.status = it.optString("status", phase == 1 ? "inProgress" : "completed");
                break;
            }
            case "plan": {
                c = ensure(ChatItem.PLAN, id);
                String t = str(it, "text");
                if (t != null) { c.text.setLength(0); c.text.append(t); }
                break;
            }
            case "contextCompaction":
                c = ensure(ChatItem.NOTICE, id);
                c.title = "Context compacted";
                break;
            case "enteredReviewMode":
                c = ensure(ChatItem.NOTICE, id);
                c.title = "Review started";
                break;
            case "exitedReviewMode":
                c = ensure(ChatItem.NOTICE, id);
                c.title = "Review finished";
                break;
            case "hookPrompt":
            case "functionCallOutput":
                return null;
            default: {
                c = ensure(ChatItem.TOOL, id);
                c.title = toolLabel(type, it);
                String st = str(it, "status");
                c.status = st != null ? st : phase == 1 ? "inProgress" : "completed";
                c.error = it.optJSONObject("error") != null || "failed".equals(st);
                break;
            }
        }
        if (phase != 0) dirty(c);
        return c;
    }

    private static String toolLabel(String type, JSONObject it) {
        switch (type) {
            case "mcpToolCall": return "Used " + it.optString("server") + "." + it.optString("tool");
            case "dynamicToolCall": return "Used " + it.optString("tool");
            case "webSearch": {
                String q = str(it, "query");
                return q == null || q.isEmpty() ? "Searched the web" : "Searched the web: " + q;
            }
            case "imageView": return "Viewed " + Ui.shortPath(it.optString("path"));
            case "imageGeneration": return "Generated an image";
            case "sleep": return "Waited";
            case "collabAgentToolCall": return "Sub-agent: " + it.optString("tool");
            case "subAgentActivity": return "Sub-agent " + it.optString("kind") + " " + it.optString("agentPath");
            default: return type;
        }
    }

    private static String commandLabel(JSONArray actions) {
        if (actions == null || actions.length() == 0) return "";
        StringBuilder reads = new StringBuilder();
        for (int i = 0; i < actions.length(); i++) {
            JSONObject a = actions.optJSONObject(i);
            if (a == null) return "";
            String t = a.optString("type");
            if ("read".equals(t)) {
                if (reads.length() > 0) reads.append(", ");
                reads.append(a.optString("name"));
            } else if (actions.length() == 1 && "listFiles".equals(t)) {
                String path = str(a, "path");
                return "List " + (path == null ? "files" : Ui.shortPath(path));
            } else if (actions.length() == 1 && "search".equals(t)) {
                String q = str(a, "query"), path = str(a, "path");
                return "Search " + (q == null ? "" : "“" + q + "”") + (path == null ? "" : " in " + Ui.shortPath(path));
            } else {
                return "";
            }
        }
        return reads.length() == 0 ? "" : "Read " + reads;
    }

    private static String userText(JSONArray content) {
        StringBuilder sb = new StringBuilder();
        if (content == null) return "";
        for (int i = 0; i < content.length(); i++) {
            JSONObject o = content.optJSONObject(i);
            if (o == null) continue;
            String t = o.optString("type");
            if (sb.length() > 0) sb.append('\n');
            if ("text".equals(t)) sb.append(o.optString("text"));
            else if ("localImage".equals(t)) sb.append("[image ").append(Ui.shortPath(o.optString("path"))).append(']');
            else if ("mention".equals(t) || "skill".equals(t)) sb.append('@').append(o.optString("name"));
            else sb.append('[').append(t).append(']');
        }
        return sb.toString();
    }

    private ChatItem pendingUser(String clientId, String text) {
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ChatItem c = mItems.get(i);
            if (c.kind != ChatItem.USER || c.id != null) continue;
            if (clientId != null ? clientId.equals(c.clientId) : text.equals(c.text.toString())) return c;
        }
        return null;
    }

    private ChatItem ensure(int kind, String id) {
        ChatItem c = id == null ? null : mById.get(id);
        if (c == null) {
            c = new ChatItem(kind);
            c.id = id;
            if (id != null) mById.put(id, c);
            add(c);
        }
        return c;
    }

    private ChatItem byId(String id, int kind) { return ensure(kind, id); }

    private void add(ChatItem c) {
        mItems.add(c);
        if (mBulk) return;
        boolean bottom = atBottom();
        mAdapter.notifyItemInserted(mItems.size() - 1);
        if (bottom) stickToBottom();
        updateEmpty();
    }

    private void notice(String text, boolean error) {
        ChatItem c = new ChatItem(ChatItem.NOTICE);
        c.text.append(text);
        c.error = error;
        add(c);
    }

    private void dirty(ChatItem c) {
        if (c == null || mBulk) return;
        mDirty.add(c);
        if (!mFlushPosted) {
            mFlushPosted = true;
            mMain.postDelayed(mFlush, FLUSH_MS);
        }
    }

    private final Runnable mFlush = new Runnable() {
        @Override
        public void run() {
            mFlushPosted = false;
            if (mDirty.isEmpty()) return;
            boolean bottom = atBottom();
            for (ChatItem c : mDirty) {
                int i = mItems.indexOf(c);
                if (i >= 0) mAdapter.notifyItemChanged(i, PAYLOAD);
            }
            mDirty.clear();
            if (bottom) stickToBottom();
            updateWorking();
        }
    };

    private boolean atBottom() { return mList == null || !mList.canScrollVertically(1); }

    /** Scroll exactly to the bottom of the last row: no overshoot, so no jump. */
    private void stickToBottom() {
        mList.post(() -> {
            int last = mItems.size() - 1;
            if (last < 0) return;
            View v = mLayout.findViewByPosition(last);
            if (v == null) {
                mList.scrollToPosition(last);
                mList.post(this::alignLast);
            } else {
                alignLast();
            }
        });
    }

    private void alignLast() {
        int last = mItems.size() - 1;
        View v = last < 0 ? null : mLayout.findViewByPosition(last);
        if (v == null) return;
        int bottom = v.getBottom() + ((RecyclerView.LayoutParams) v.getLayoutParams()).bottomMargin;
        int d = bottom - (mList.getHeight() - mList.getPaddingBottom());
        if (d > 0) mList.scrollBy(0, d);
    }

    private void clearChat() {
        mItems.clear();
        mById.clear();
        mDirty.clear();
        mFinishedTurns.clear();
        mAdapter.clearCache();
        mAdapter.notifyDataSetChanged();
        mTurnId = null;
        mAwaiting = false;
        mPlanItem = null;
        mPlanTurn = null;
        mContextUsedPct = -1;
        mThreadName = null;
        mServerModel = null;
        mServerEffort = null;
        mModeSent = false;
        updateEmpty();
        updateWorking();
    }

    // ------------------------------------------------------------------ threads

    private void newChat() {
        clearChat();
        mThreadId = null;
        mPrefs.edit().remove("lastThread").apply();
        refreshHeader();
        mInput.requestFocus();
    }

    private void resume(String id) {
        if (id.equals(mThreadId) && !mItems.isEmpty()) return;
        clearChat();
        mThreadId = id;
        refreshHeader();
        banner("Opening chat", false);
        mClient.request("thread/resume", obj("threadId", id), (r, e) -> {
            if (!id.equals(mThreadId)) return;
            hideBanner();
            if (e != null || r == null) {
                mThreadId = null;
                mPrefs.edit().remove("lastThread").apply();
                refreshHeader();
                notice("Could not open that chat: " + message(e), true);
                return;
            }
            applyThreadResponse(r);
            loadHistory(r.optJSONObject("thread"));
        });
    }

    private void applyThreadResponse(JSONObject r) {
        JSONObject t = r.optJSONObject("thread");
        if (t != null) {
            mThreadId = t.optString("id");
            String name = str(t, "name");
            if (name != null) mThreadName = name;
        }
        mServerModel = str(r, "model");
        mServerEffort = str(r, "reasoningEffort");
        String cwd = str(r, "cwd");
        if (cwd != null) mCwd = cwd;
        mCwdDirty = false;
        if (mThreadId != null) mPrefs.edit().putString("lastThread", mThreadId).apply();
        refreshChips();
        refreshHeader();
    }

    private void loadHistory(JSONObject thread) {
        JSONArray turns = thread == null ? null : thread.optJSONArray("turns");
        mBulk = true;
        try {
            if (turns != null) {
                for (int i = 0; i < turns.length(); i++) {
                    JSONObject turn = turns.optJSONObject(i);
                    if (turn == null) continue;
                    JSONArray items = turn.optJSONArray("items");
                    if (items != null) for (int j = 0; j < items.length(); j++) applyItem(items.optJSONObject(j), 0);
                    String st = turn.optString("status");
                    if ("failed".equals(st)) {
                        JSONObject err = turn.optJSONObject("error");
                        notice(err == null ? "The turn failed" : err.optString("message"), true);
                    } else if ("interrupted".equals(st)) {
                        notice("Stopped", false);
                    } else if ("inProgress".equals(st)) {
                        mTurnId = turn.optString("id");
                        mTurnStartedAt = System.currentTimeMillis();
                    }
                }
            }
        } finally {
            mBulk = false;
        }
        mAdapter.notifyDataSetChanged();
        updateEmpty();
        updateWorking();
        refreshHeader();
        if (!mItems.isEmpty()) mList.scrollToPosition(mItems.size() - 1);
    }

    private void loadThreads() {
        JSONObject p = obj("limit", 50);
        put(p, "sortKey", "updated_at");
        mClient.request("thread/list", p, (r, e) -> {
            mThreadList.removeAllViews();
            if (r == null) {
                TextView t = Ui.text(this, 13, Ui.FAINT);
                t.setText(e == null ? "Codex is not running" : message(e));
                t.setPadding(dp(16), dp(8), dp(16), dp(8));
                mThreadList.addView(t);
                return;
            }
            JSONArray data = r.optJSONArray("data");
            if (data == null || data.length() == 0) {
                TextView t = Ui.text(this, 13, Ui.FAINT);
                t.setText("No chats yet");
                t.setPadding(dp(16), dp(8), dp(16), dp(8));
                mThreadList.addView(t);
                return;
            }
            for (int i = 0; i < data.length(); i++) {
                JSONObject t = data.optJSONObject(i);
                if (t != null) mThreadList.addView(threadRow(t));
            }
        });
    }

    private View threadRow(JSONObject t) {
        final String id = t.optString("id");
        LinearLayout row = Ui.column(this);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        row.setBackground(Ui.ripple(this, id.equals(mThreadId) ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
        TextView title = Ui.text(this, 14, Ui.TEXT);
        String name = str(t, "name");
        if (name == null || name.isEmpty()) name = str(t, "preview");
        if (name == null || name.trim().isEmpty()) name = "Untitled chat";
        title.setText(name.trim().replace('\n', ' '));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = Ui.text(this, 12, Ui.FAINT);
        long ts = t.optLong("updatedAt", t.optLong("createdAt", 0));
        if (ts > 0 && ts < 100_000_000_000L) ts *= 1000;
        String when = ts > 0 ? relative(ts) : "";
        String cwd = Ui.shortPath(str(t, "cwd"));
        sub.setText(when + (cwd.isEmpty() ? "" : "  ·  " + cwd));
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.START);
        row.addView(title);
        row.addView(sub);
        Ui.margins(sub, 0, dp(3), 0, 0);
        row.setOnClickListener(v -> {
            mDrawer.closeDrawer(Gravity.START);
            resume(id);
        });
        return row;
    }

    // ------------------------------------------------------------------ sending

    private void send() {
        String text = mInput.getText().toString().trim();
        if (text.isEmpty()) {
            if (mTurnId != null) interrupt();
            return;
        }
        if (mClient.getState() != CodexClient.State.READY) {
            toast("Codex is not running yet");
            return;
        }
        if (mSignIn.getVisibility() == View.VISIBLE) {
            toast("Sign in first");
            return;
        }
        mInput.setText("");
        final ChatItem u = new ChatItem(ChatItem.USER);
        u.text.append(text);
        u.clientId = UUID.randomUUID().toString();
        u.status = "pending";
        add(u);
        stickToBottom();
        if (mThreadId == null) {
            mAwaiting = true;
            updateWorking();
            startThread(() -> startTurn(u), u);
        } else if (mTurnId != null) {
            steer(u);
        } else {
            startTurn(u);
        }
        refreshHeader();
    }

    private void startThread(Runnable then, ChatItem u) {
        JSONObject p = new JSONObject();
        if (mModel != null) put(p, "model", mModel);
        put(p, "cwd", mCwd);
        mModeSent = false;
        putMode(p, false);
        mClient.request("thread/start", p, (r, e) -> {
            if (r == null) { failed(u, e); return; }
            applyThreadResponse(r);
            then.run();
        });
    }

    private void startTurn(ChatItem u) {
        mAwaiting = true;
        updateWorking();
        JSONObject p = obj("threadId", mThreadId);
        put(p, "input", input(u.text.toString()));
        put(p, "clientUserMessageId", u.clientId);
        if (mModel != null) put(p, "model", mModel);
        if (mEffort != null) put(p, "effort", mEffort);
        if (mCwdDirty) { put(p, "cwd", mCwd); mCwdDirty = false; }
        putMode(p, true);
        mClient.request("turn/start", p, (r, e) -> {
            if (r == null) { failed(u, e); return; }
            JSONObject t = r.optJSONObject("turn");
            if (t != null && mTurnId == null && !mFinishedTurns.contains(t.optString("id"))) {
                mTurnId = t.optString("id");
                mTurnStartedAt = System.currentTimeMillis();
            }
            mAwaiting = false;
            updateWorking();
        });
    }

    private void steer(ChatItem u) {
        JSONObject p = obj("threadId", mThreadId);
        put(p, "input", input(u.text.toString()));
        put(p, "clientUserMessageId", u.clientId);
        put(p, "expectedTurnId", mTurnId);
        mClient.request("turn/steer", p, (r, e) -> {
            if (r != null) return;
            if (mTurnId == null) startTurn(u); // the turn ended in between: start a new one
            else failed(u, e);
        });
    }

    private void interrupt() {
        if (mThreadId == null || mTurnId == null) return;
        JSONObject p = obj("threadId", mThreadId);
        put(p, "turnId", mTurnId);
        mStatusText.setText("Stopping");
        mClient.request("turn/interrupt", p, (r, e) -> {
            if (e != null) toast("Could not stop: " + message(e));
        });
    }

    private void failed(ChatItem u, JSONObject e) {
        mAwaiting = false;
        int i = mItems.indexOf(u);
        if (i >= 0) {
            mItems.remove(i);
            mAdapter.notifyItemRemoved(i);
        }
        if (mInput.getText().length() == 0) mInput.setText(u.text);
        notice("Not sent: " + message(e), true);
        updateWorking();
    }

    private void putMode(JSONObject p, boolean turn) {
        if (mMode == 1) {
            put(p, "approvalPolicy", "untrusted");
        } else if (mMode == 2) {
            put(p, "approvalPolicy", "never");
            if (turn) put(p, "sandboxPolicy", obj("type", "dangerFullAccess"));
            else put(p, "sandbox", "danger-full-access");
        } else if (mModeSent) {
            put(p, "approvalPolicy", "on-request");
        }
        if (mMode != 0) mModeSent = true;
    }

    private static JSONArray input(String text) {
        JSONObject o = new JSONObject();
        put(o, "type", "text");
        put(o, "text", text);
        put(o, "text_elements", new JSONArray());
        return new JSONArray().put(o);
    }

    // ------------------------------------------------------------------ status

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (!working()) return;
            for (ChatItem c : mItems) {
                if (c.running() && (c.kind == ChatItem.COMMAND || c.kind == ChatItem.REASONING)) dirty(c);
            }
            updateWorking();
        }
    };

    private boolean working() { return mTurnId != null || mAwaiting; }

    private void updateWorking() {
        if (mStatusBar == null) return;
        boolean w = working();
        mStatusBar.setVisibility(w ? View.VISIBLE : View.GONE);
        boolean typed = mInput.getText().toString().trim().length() > 0;
        if (w && !typed) {
            mSend.setStop(true);
            mSend.setContentDescription("Stop");
        } else {
            mSend.setStop(false);
            mSend.setContentDescription(w ? "Steer" : "Send");
        }
        mSend.setAlpha(w || typed ? 1f : 0.35f);
        mInput.setHint(w ? "Steer Codex (sends right away)" : mThreadId == null ? "Ask Codex anything" : "Reply to Codex");
        if (!w) { mMain.removeCallbacks(mTick); return; }
        mStatusText.setText(currentActivity());
        mStatusTime.setText(mTurnId == null ? "" : Ui.duration(System.currentTimeMillis() - mTurnStartedAt));
        mMain.removeCallbacks(mTick);
        mMain.postDelayed(mTick, 1000);
    }

    private String currentActivity() {
        if (mTurnId == null) return "Sending…";
        for (ChatItem c : mItems) {
            if ((c.kind == ChatItem.APPROVAL || c.kind == ChatItem.QUESTION) && !c.resolved) return "Waiting for you";
        }
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ChatItem c = mItems.get(i);
            if (!c.running()) continue;
            switch (c.kind) {
                case ChatItem.REASONING: {
                    String last = ChatItem.lastLines(c.text, 1).replace("**", "").trim();
                    return last.isEmpty() || last.length() > 60 ? "Thinking…" : last;
                }
                case ChatItem.COMMAND: return "Running " + (c.text.length() > 0 ? c.text.toString() : c.title);
                case ChatItem.FILES: return "Editing files…";
                case ChatItem.TOOL: return c.title;
                case ChatItem.ASSISTANT: return "Writing…";
                default: break;
            }
        }
        return "Working…";
    }

    private void banner(String text, boolean actionable) {
        mBanner.setText(text);
        mBanner.setTextColor(actionable ? Ui.AMBER : Ui.MUTED);
        mBanner.setVisibility(View.VISIBLE);
        mBanner.setOnClickListener(actionable ? v -> {
            if (mClient.getState() == CodexClient.State.EXITED || mClient.getState() == CodexClient.State.STOPPED) startCodex();
            else afterBootstrap();
        } : null);
    }

    private void hideBanner() { mBanner.setVisibility(View.GONE); }

    private boolean fullLabels() { return mPrefs.getBoolean("fullLabels", false); }
    private boolean showUsed() { return mPrefs.getBoolean("usageUsed", false); }

    /** "Luna · Med", or the plain ids with the full-labels setting. Null before anything is known. */
    private String modelLabel() {
        String m = mModel != null ? mModel : mServerModel;
        String e = mEffort != null ? mEffort : mServerEffort;
        if (m == null) return null;
        if (fullLabels()) return e == null ? m : m + " · " + e;
        String s = shortModel(m);
        return e == null ? s : s + " · " + shortEffort(e);
    }

    /** gpt-6-luna -> Luna. The newest of a name gets the bare name; an older one listed beside it
     *  keeps its version (gpt-6.1-sol -> Sol 6.1 while gpt-6.2-sol is listed). */
    private String shortModel(String id) {
        String base = shortModelName(id);
        if (base.equals(id)) return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
        String v = modelVersion(id);
        for (int i = 0; i < mModels.length(); i++) {
            JSONObject o = mModels.optJSONObject(i);
            String other = o == null ? null : o.optString("model", o.optString("id"));
            if (other == null || other.equals(id) || !shortModelName(other).equals(base)) continue;
            if (compareVersions(modelVersion(other), v) > 0) return v == null ? base : base + " " + v;
        }
        return base;
    }

    /** "6.2" vs "6": numeric, part by part; a missing version sorts first. */
    private static int compareVersions(String a, String b) {
        if (a == null || b == null) return a == null ? (b == null ? 0 : -1) : 1;
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parseIntOr(x[i]) : 0, q = i < y.length ? parseIntOr(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int parseIntOr(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    /** The last word of a gpt-N-name id, capitalised; the id itself when it is not that shape. */
    private static String shortModelName(String id) {
        if (!id.startsWith("gpt-")) return id;
        String rest = id.substring(4);
        int dash = rest.lastIndexOf('-');
        if (dash < 0 || dash == rest.length() - 1) return id;
        String w = rest.substring(dash + 1);
        return Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    private static String modelVersion(String id) {
        if (!id.startsWith("gpt-")) return null;
        String rest = id.substring(4);
        int dash = rest.indexOf('-');
        return dash <= 0 ? null : rest.substring(0, dash);
    }

    private static String shortEffort(String e) {
        switch (e) {
            case "none": return "None";
            case "minimal": return "Min";
            case "low": return "Low";
            case "medium": return "Med";
            case "high": return "High";
            case "xhigh": return "XHigh";
            default: return e.isEmpty() ? e : Character.toUpperCase(e.charAt(0)) + e.substring(1);
        }
    }

    /** The folder's own name, cut to fit the chip; "~" for home. */
    private String folderLabel() {
        String p = Ui.shortPath(mCwd);
        if (fullLabels()) return p;
        String name = p.equals("~") || p.equals("/") ? p : new File(mCwd).getName();
        return name.length() <= FOLDER_CHIP_MAX ? name : name.substring(0, FOLDER_CHIP_MAX - 1) + "…";
    }

    private String contextLabel() {
        if (mContextUsedPct < 0) return null;
        return showUsed() ? mContextUsedPct + "% context used" : (100 - mContextUsedPct) + "% context left";
    }

    private void refreshHeader() {
        if (mTitle == null) return;
        if (mTerminalTab) {
            mTitle.setText(terminalTitle());
            mSubtitle.setText(terminalSubtitle());
            return;
        }
        String title = mThreadName;
        if (title == null || title.isEmpty()) {
            for (ChatItem c : mItems) if (c.kind == ChatItem.USER) { title = c.text.toString(); break; }
        }
        if (title == null || title.isEmpty()) title = mThreadId == null ? "New chat" : "Chat";
        mTitle.setText(title.replace('\n', ' '));
        List<String> parts = new ArrayList<>();
        String m = modelLabel();
        if (m != null) parts.add(m);
        parts.add(folderLabel());
        String c = contextLabel();
        if (c != null) parts.add(c);
        mSubtitle.setText(TextUtils.join("  ·  ", parts));
    }

    private void refreshChips() {
        if (mChipModel == null) return;
        String m = modelLabel();
        mChipModel.setText(m == null ? "Model" : m);
        mChipMode.setText(fullLabels() ? MODES[mMode] : MODES_SHORT[mMode]);
        mChipMode.setTextColor(mMode == 2 ? Ui.AMBER : Ui.MUTED);
        mChipFolder.setText(folderLabel());
        refreshHeader();
    }

    private void readRateLimits() {
        mClient.request("account/rateLimits/read", new JSONObject(), (r, e) -> {
            if (r == null) return;
            mRateLimits = r.optJSONObject("rateLimits");
            refreshUsage();
        });
    }

    private void refreshUsage() {
        if (mUsage == null) return;
        if (mRateLimits == null) { mUsage.setText(""); return; }
        StringBuilder sb = new StringBuilder();
        boolean used = showUsed();
        appendWindow(sb, mRateLimits.optJSONObject("primary"), used);
        appendWindow(sb, mRateLimits.optJSONObject("secondary"), used);
        mUsage.setText(sb.toString());
    }

    /** "5h limit: 72% left, resets in 2 hours", or "% used" with that setting. */
    private static void appendWindow(StringBuilder sb, JSONObject w, boolean used) {
        if (w == null) return;
        long mins = w.optLong("windowDurationMins", 0);
        String name = mins <= 0 ? "Limit" : mins < 1440 ? (mins / 60) + "h limit" : mins >= 10000 ? "Weekly limit" : (mins / 1440) + "d limit";
        if (sb.length() > 0) sb.append('\n');
        long pct = Math.max(0, Math.min(100, Math.round(w.optDouble("usedPercent", 0))));
        sb.append(name).append(": ").append(used ? pct : 100 - pct).append(used ? "% used" : "% left");
        long resets = w.optLong("resetsAt", 0);
        if (resets > 0) {
            if (resets < 100_000_000_000L) resets *= 1000;
            sb.append(", resets ").append(relative(resets));
        }
    }

    /** "just now", "5 minutes ago", "in 3 hours": DateUtils without "0 minutes ago" or "In". */
    private static String relative(long ts) {
        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) < DateUtils.MINUTE_IN_MILLIS) return "just now";
        String s = DateUtils.getRelativeTimeSpanString(ts, now, DateUtils.MINUTE_IN_MILLIS).toString();
        return s.startsWith("In ") ? "in " + s.substring(3) : s;
    }

    private void updateEmpty() {
        if (mEmpty == null) return;
        mEmpty.setVisibility(mItems.isEmpty() && mSignIn.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ pickers

    private void loadModels(Runnable then) {
        mClient.request("model/list", obj("limit", 100), (r, e) -> {
            if (r != null) {
                JSONArray data = r.optJSONArray("data");
                JSONArray keep = new JSONArray();
                for (int i = 0; data != null && i < data.length(); i++) {
                    JSONObject m = data.optJSONObject(i);
                    if (m != null && !m.optBoolean("hidden")) keep.put(m);
                }
                mModels = keep;
                refreshChips();
            }
            if (then != null) then.run();
        });
    }

    private void pickModel() {
        if (mModels.length() == 0) {
            loadModels(() -> { if (mModels.length() > 0) pickModel(); else toast("No models available yet"); });
            return;
        }
        // Nothing in here closes the sheet except Done, Back and a tap above it. The model list
        // scrolls inside a bounded height so the reasoning row and Done always stay on screen.
        LinearLayout root = sheetBody(null, null);
        final Dialog d = sheet(root);
        LinearLayout head = Ui.row(this);
        head.setPadding(dp(20), dp(2), dp(14), dp(6));
        TextView title = Ui.text(this, 17, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Model and reasoning");
        TextView done = Ui.button(this, "Done", true);
        done.setOnClickListener(v -> d.dismiss());
        head.addView(title, Ui.weight());
        head.addView(done);
        root.addView(head, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout list = Ui.column(this);
        MaxHeightScroll scroll = new MaxHeightScroll(this);
        scroll.max = (int) (getResources().getDisplayMetrics().heightPixels * 0.88f) - dp(230);
        scroll.addView(list);
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(divider());
        LinearLayout reasoning = Ui.column(this);
        root.addView(reasoning, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderModelSheet(list, reasoning);
        d.show();
    }

    /** A ScrollView that wraps its content up to {@code max} pixels, then scrolls. */
    static final class MaxHeightScroll extends ScrollView {
        int max = Integer.MAX_VALUE;
        MaxHeightScroll(Context c) { super(c); }
        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.max(0, max), MeasureSpec.AT_MOST));
        }
    }

    /** Lays children out in rows, wrapping to the next row when one is full. */
    static final class FlowLayout extends ViewGroup {
        int gap;
        FlowLayout(Context c, int gap) { super(c); this.gap = gap; }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c.getVisibility() == GONE) continue;
                c.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + c.getMeasuredWidth() > width) { x = 0; y += rowH + gap; rowH = 0; }
                x += c.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, c.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), y + rowH + getPaddingTop() + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c.getVisibility() == GONE) continue;
                if (x > 0 && x + c.getMeasuredWidth() > width) { x = 0; y += rowH + gap; rowH = 0; }
                c.layout(getPaddingLeft() + x, getPaddingTop() + y, getPaddingLeft() + x + c.getMeasuredWidth(), getPaddingTop() + y + c.getMeasuredHeight());
                x += c.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, c.getMeasuredHeight());
            }
        }
    }

    private JSONObject modelInfo(String id) {
        for (int i = 0; id != null && i < mModels.length(); i++) {
            JSONObject o = mModels.optJSONObject(i);
            if (o != null && (id.equals(o.optString("model")) || id.equals(o.optString("id")))) return o;
        }
        return null;
    }

    /** Model ids exactly as the server names them; reasoning levels written out, lowercase. */
    private void renderModelSheet(final LinearLayout list, final LinearLayout reasoning) {
        list.removeAllViews();
        sheetRow(list, "default", mServerModel == null ? "Whatever ~/.codex/config.toml says" : "config: " + mServerModel,
            mModel == null, false, v -> { setModel(null); renderModelSheet(list, reasoning); });
        for (int i = 0; i < mModels.length(); i++) {
            JSONObject m = mModels.optJSONObject(i);
            final String id = m.optString("model", m.optString("id"));
            sheetRow(list, id, str(m, "description"), id.equals(mModel), false,
                v -> { setModel(id); renderModelSheet(list, reasoning); });
        }

        reasoning.removeAllViews();
        sheetSection(reasoning, "REASONING");
        JSONObject info = modelInfo(mModel != null ? mModel : mServerModel);
        String def = info == null ? null : str(info, "defaultReasoningEffort");
        JSONArray s = info == null ? null : info.optJSONArray("supportedReasoningEfforts");
        List<String[]> efforts = new ArrayList<>();
        for (int j = 0; s != null && j < s.length(); j++) {
            JSONObject eo = s.optJSONObject(j);
            if (eo != null) efforts.add(new String[]{eo.optString("reasoningEffort"), str(eo, "description")});
        }
        if (efforts.isEmpty()) for (String e : new String[]{"low", "medium", "high", "xhigh"}) efforts.add(new String[]{e, null});
        FlowLayout chips = new FlowLayout(this, dp(8));
        chips.setPadding(dp(20), 0, dp(20), 0);
        effortChip(chips, "default", mEffort == null, v -> { setEffort(null); renderModelSheet(list, reasoning); });
        String hint = def == null ? null : "default is " + spelledEffort(def);
        for (final String[] e : efforts) {
            boolean sel = e[0].equals(mEffort);
            if (sel && e[1] != null) hint = e[1];
            effortChip(chips, spelledEffort(e[0]), sel, v -> { setEffort(e[0]); renderModelSheet(list, reasoning); });
        }
        reasoning.addView(chips, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView h = Ui.text(this, 12, Ui.MUTED);
        h.setText(hint == null ? "" : hint);
        h.setMinLines(2); // one line or two, the sheet should not jump between levels
        h.setPadding(dp(20), dp(10), dp(20), dp(4));
        reasoning.addView(h);
    }

    private static String spelledEffort(String e) {
        return "xhigh".equals(e) ? "extra high" : e;
    }

    private void effortChip(ViewGroup parent, String label, boolean selected, View.OnClickListener l) {
        TextView c = Ui.text(this, 14, selected ? 0xFF000000 : Ui.TEXT);
        c.setText(label);
        c.setSingleLine(true);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(14), dp(8), dp(14), dp(8));
        c.setBackground(Ui.ripple(this, selected ? Ui.ACCENT : Ui.SURFACE2, 16, 0));
        if (selected) c.setTypeface(Typeface.DEFAULT_BOLD);
        c.setOnClickListener(l);
        parent.addView(c);
    }

    private void setModel(String id) {
        mModel = id;
        if (id == null) mPrefs.edit().remove("model").apply();
        else mPrefs.edit().putString("model", id).apply();
        // An effort the new model does not offer would be rejected by the server.
        JSONObject info = modelInfo(id != null ? id : mServerModel);
        JSONArray s = info == null ? null : info.optJSONArray("supportedReasoningEfforts");
        if (mEffort != null && s != null && s.length() > 0) {
            boolean ok = false;
            for (int j = 0; j < s.length(); j++) {
                JSONObject eo = s.optJSONObject(j);
                if (eo != null && mEffort.equals(eo.optString("reasoningEffort"))) ok = true;
            }
            if (!ok) setEffort(null);
        }
        refreshChips();
    }

    private void setEffort(String e) {
        mEffort = e;
        if (e == null) mPrefs.edit().remove("effort").apply();
        else mPrefs.edit().putString("effort", e).apply();
        refreshChips();
    }

    private void pickMode() {
        LinearLayout root = sheetBody("Approvals", null);
        final Dialog d = sheet(root);
        for (int i = 0; i < MODES.length; i++) {
            final int which = i;
            sheetRow(root, MODES[i], MODE_HINTS[i], mMode == i, i == 2, v -> {
                mMode = which;
                mPrefs.edit().putInt("mode", mMode).apply();
                refreshChips();
                d.dismiss();
            });
        }
        d.show();
    }

    // ------------------------------------------------------------------ folder browser

    private void pickFolder() {
        File start = new File(mCwd);
        if (!start.isDirectory()) start = new File(CodexOverlay.home());
        final File[] cur = {start};
        LinearLayout root = sheetBody("Working folder", null);
        final TextView path = Ui.mono(this, 13, Ui.MUTED);
        path.setPadding(dp(20), 0, dp(20), dp(10));
        root.addView(path);
        root.addView(divider());
        final LinearLayout list = Ui.column(this);
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        int h = Math.min(dp(380), (int) (getResources().getDisplayMetrics().heightPixels * 0.5f));
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, h));
        root.addView(divider());
        LinearLayout actions = Ui.row(this);
        actions.setPadding(dp(16), dp(12), dp(16), dp(4));
        TextView home = Ui.button(this, "Home", false);
        TextView make = Ui.button(this, "New folder", false);
        TextView use = Ui.button(this, "Use this folder", true);
        actions.addView(home);
        actions.addView(make);
        Ui.margins(make, dp(8), 0, 0, 0);
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        actions.addView(use);
        root.addView(actions, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Dialog d = sheet(root);

        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            File dir = cur[0];
            path.setText(Ui.shortPath(dir.getAbsolutePath()));
            list.removeAllViews();
            scroll.scrollTo(0, 0);
            List<String> recent = recentFolders();
            recent.remove(dir.getAbsolutePath());
            if (!recent.isEmpty()) {
                sheetSection(list, "RECENT");
                for (final String r : recent) {
                    folderRow(list, Ui.shortPath(r), true, v -> { cur[0] = new File(r); render[0].run(); });
                }
                sheetSection(list, "FOLDERS");
            }
            final File parent = dir.getParentFile();
            if (parent != null) folderRow(list, "..", false, v -> { cur[0] = parent; render[0].run(); });
            File[] kids = dir.listFiles(File::isDirectory);
            if (kids == null || kids.length == 0) {
                TextView t = Ui.text(this, 14, Ui.FAINT);
                t.setText(kids == null ? "Can't read this folder." : "No folders here.");
                t.setPadding(dp(20), dp(12), dp(20), dp(12));
                list.addView(t);
                return;
            }
            Arrays.sort(kids, (a, b) -> {
                boolean ha = a.getName().startsWith("."), hb = b.getName().startsWith(".");
                if (ha != hb) return ha ? 1 : -1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
            for (final File k : kids) {
                folderRow(list, k.getName() + "/", k.getName().startsWith("."), v -> { cur[0] = k; render[0].run(); });
            }
        };
        home.setOnClickListener(v -> { cur[0] = new File(CodexOverlay.home()); render[0].run(); });
        make.setOnClickListener(v -> {
            final EditText name = field("Folder name", false);
            panel("New folder in " + Ui.shortPath(cur[0].getAbsolutePath()), null, name, "Create", () -> {
                String n = name.getText().toString().trim();
                if (n.isEmpty() || n.contains("/")) { toast("Not a folder name"); return; }
                File f = new File(cur[0], n);
                if (!f.isDirectory() && !f.mkdirs()) { toast("Could not create " + n); return; }
                cur[0] = f;
                render[0].run();
            }, null, null).show();
        });
        use.setOnClickListener(v -> { setCwd(cur[0].getAbsolutePath()); d.dismiss(); });
        render[0].run();
        d.show();
    }

    private void folderRow(LinearLayout parent, String label, boolean dim, View.OnClickListener l) {
        TextView t = Ui.mono(this, 14, dim ? Ui.MUTED : Ui.TEXT);
        t.setText(label);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.setPadding(dp(20), dp(12), dp(20), dp(12));
        t.setBackground(Ui.ripple(this, Ui.SURFACE, 0, 0));
        t.setOnClickListener(l);
        parent.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private List<String> recentFolders() {
        List<String> out = new ArrayList<>();
        for (String s : mPrefs.getString("recentCwds", "").split("\n")) {
            if (!s.isEmpty() && new File(s).isDirectory() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    private void rememberFolder(String path) {
        List<String> r = recentFolders();
        r.remove(path);
        r.add(0, path);
        while (r.size() > 5) r.remove(r.size() - 1);
        mPrefs.edit().putString("recentCwds", TextUtils.join("\n", r)).apply();
    }

    private void setCwd(String path) {
        if (path.startsWith("~")) path = CodexOverlay.home() + path.substring(1);
        File f = new File(path);
        if (!f.isDirectory()) { toast("No such folder: " + path); return; }
        rememberFolder(mCwd);
        mCwd = f.getAbsolutePath();
        rememberFolder(mCwd);
        mCwdDirty = mThreadId != null;
        mPrefs.edit().putString("cwd", mCwd).apply();
        refreshChips();
    }

    // ------------------------------------------------------------------ sign-in

    private void showSignIn(boolean show) {
        mSignIn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) mSignInStatus.setText("");
        updateEmpty();
    }

    private void loginChatGpt() {
        mSignInStatus.setText("Opening the browser");
        mClient.request("account/login/start", obj("type", "chatgpt"), (r, e) -> {
            if (r == null) { mSignInStatus.setText("Could not start sign-in: " + message(e)); return; }
            String url = str(r, "authUrl");
            if (url == null) return;
            mSignInStatus.setText("Finish signing in in the browser, then come back here.");
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ex) {
                copy(url);
                mSignInStatus.setText("No browser found. The sign-in link is on the clipboard.");
            }
        });
    }

    private void loginDeviceCode() {
        mSignInStatus.setText("Asking for a code");
        mClient.request("account/login/start", obj("type", "chatgptDeviceCode"), (r, e) -> {
            if (r == null) { mSignInStatus.setText("Could not start sign-in: " + message(e)); return; }
            final String url = str(r, "verificationUrl");
            final String code = str(r, "userCode");
            mSignInStatus.setText("Open " + url + " on any device and enter\n\n" + code + "\n\nTap here to copy the code.");
            mSignInStatus.setOnClickListener(v -> copy(code));
        });
    }

    private void loginApiKey() {
        final EditText e = field("sk-...", true);
        panel("OpenAI API key", "Codex keeps it in this app's home, as a terminal login would.", e, "Sign in", () -> {
            String key = e.getText().toString().trim();
            if (key.isEmpty()) return;
            JSONObject p = obj("type", "apiKey");
            put(p, "apiKey", key);
            mClient.request("account/login/start", p, (r, err) -> {
                if (r == null) mSignInStatus.setText("Sign-in failed: " + message(err));
            });
        }, null, null).show();
    }

    private void signOut() {
        panel("Sign out of Codex?", "This removes the saved login from this app.", null, "Sign out",
            () -> mClient.request("account/logout", new JSONObject(), (r, e) -> {
                newChat();
                showSignIn(true);
            }), null, null).show();
    }

    private void showLog() {
        String log = mClient.getLog();
        if (log.length() > 40_000) log = log.substring(log.length() - 40_000);
        final String text = log.isEmpty() ? "(empty)" : log;
        TextView t = Ui.mono(this, 11, Ui.MUTED);
        t.setText(text);
        t.setTextIsSelectable(true);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        final ScrollView s = new ScrollView(this);
        s.setBackground(Ui.round(this, Ui.CODE_BG, 10, Ui.BORDER));
        s.addView(t);
        s.post(() -> s.fullScroll(View.FOCUS_DOWN));
        s.setLayoutParams(Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
            (int) (getResources().getDisplayMetrics().heightPixels * 0.55f)));
        panel("Codex log", null, s, "Close", () -> {}, "Copy", () -> copy(text)).show();
    }

    private void restartCodex() {
        if (mClient.getState() == CodexClient.State.READY || mClient.getState() == CodexClient.State.STARTING) {
            mRestartWanted = true;
            mClient.stop();
        } else {
            startCodex();
        }
    }

    // ------------------------------------------------------------------ views

    private View buildUi(View terminalArea) {
        mDrawer = new DrawerLayout(this);
        mDrawer.setBackgroundColor(Ui.BG);
        mDrawer.setScrimColor(0x99000000);

        LinearLayout main = Ui.column(this);
        main.setBackgroundColor(Ui.BG);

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
            if (mTerminalTab) newTerminalSession();
            else newChat();
            refreshHeader();
        });
        bar.addView(menu);
        bar.addView(titles, Ui.weight());
        bar.addView(pill);
        Ui.margins(pill, dp(8), 0, dp(2), 0);
        bar.addView(mPlus);
        main.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        main.addView(divider());

        FrameLayout stack = new FrameLayout(this);
        stack.addView(terminalArea, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout chat = Ui.column(this);
        chat.setBackgroundColor(Ui.BG);
        chat.setClickable(true);
        mChatColumn = chat;
        stack.addView(chat, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        main.addView(stack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mBanner = Ui.text(this, 13, Ui.MUTED);
        mBanner.setPadding(dp(16), dp(9), dp(16), dp(9));
        mBanner.setBackgroundColor(Ui.SURFACE);
        mBanner.setVisibility(View.GONE);
        chat.addView(mBanner, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout body = new FrameLayout(this);
        mList = new RecyclerView(this);
        mLayout = new LinearLayoutManager(this);
        mLayout.setStackFromEnd(true);
        mList.setLayoutManager(mLayout);
        mAdapter = new ChatAdapter(this, mItems, mActions);
        mList.setAdapter(mAdapter);
        RecyclerView.ItemAnimator anim = mList.getItemAnimator();
        if (anim instanceof SimpleItemAnimator) ((SimpleItemAnimator) anim).setSupportsChangeAnimations(false);
        mList.setPadding(0, dp(6), 0, dp(10));
        mList.setClipToPadding(false);
        mList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        body.addView(mList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mEmpty = buildEmpty();
        body.addView(mEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        mSignIn = buildSignIn();
        mSignIn.setVisibility(View.GONE);
        body.addView(mSignIn, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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

        chat.addView(buildComposer(), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mDrawer.addView(main, new DrawerLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        DrawerLayout.LayoutParams dl = new DrawerLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT);
        dl.gravity = Gravity.START;
        mDrawer.addView(buildDrawer(), dl);
        mDrawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerStateChanged(int state) {
                // The keyboard would sit over the drawer; tapping the terminal brings it back.
                if (state != DrawerLayout.STATE_IDLE && !mDrawer.isDrawerOpen(Gravity.START)) hideKeyboard();
            }

            @Override
            public void onDrawerOpened(View drawerView) {
                if (mTerminalTab) renderSessions();
                if (mClient.getState() == CodexClient.State.READY) {
                    loadThreads();
                    readRateLimits();
                }
            }
        });
        return mDrawer;
    }

    /** The input in a rounded box; under it the chips, the mic and send, or the dictation row. */
    private View buildComposer() {
        LinearLayout outer = Ui.column(this);
        outer.setPadding(dp(10), dp(4), dp(10), dp(10));
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.round(this, Ui.SURFACE, 22, Ui.BORDER));
        outer.addView(box, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mInput = new EditText(this);
        mInput.setTextColor(Ui.TEXT);
        mInput.setHintTextColor(Ui.FAINT);
        mInput.setTextSize(16);
        mInput.setMaxLines(6);
        mInput.setMinHeight(dp(40));
        mInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mInput.setBackground(null);
        mInput.setPadding(dp(16), dp(12), dp(16), dp(4));
        mInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { updateWorking(); }
        });
        box.addView(mInput, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout tools = Ui.row(this);
        tools.setPadding(dp(8), dp(2), dp(8), dp(8));
        // No scrolling: the chips share what is left of the row, and the last one (the folder)
        // ellipsizes into whatever space remains.
        LinearLayout chips = Ui.row(this);
        mChipModel = chip(chips, v -> pickModel());
        mChipMode = chip(chips, v -> pickMode());
        mChipFolder = chip(chips, v -> pickFolder());
        mChipFolder.setEllipsize(TextUtils.TruncateAt.END);
        tools.addView(chips, Ui.weight());
        mMic = new MicView(this);
        mMic.setContentDescription("Dictate");
        mMic.setBackground(Ui.ripple(this, Ui.SURFACE, 18, 0));
        mMic.setOnClickListener(v -> startDictation());
        tools.addView(mMic, new LinearLayout.LayoutParams(dp(36), dp(36)));
        Ui.margins(mMic, dp(4), 0, dp(6), 0);
        // Phones without a speech recognition service get no mic at all.
        if (!SpeechRecognizer.isRecognitionAvailable(this)) mMic.setVisibility(View.GONE);
        mSend = new SendView(this);
        mSend.setBackground(Ui.ripple(this, Ui.ACCENT, 18, 0));
        mSend.setOnClickListener(v -> send());
        tools.addView(mSend, new LinearLayout.LayoutParams(dp(36), dp(36)));
        if (mMic.getVisibility() == View.GONE) Ui.margins(mSend, dp(6), 0, 0, 0);
        mComposerTools = tools;
        box.addView(tools, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout dict = Ui.row(this);
        dict.setPadding(dp(14), dp(2), dp(8), dp(8));
        mWave = new WaveView(this);
        dict.addView(mWave, new LinearLayout.LayoutParams(0, dp(32), 1f));
        TextView cancel = roundButton("✕", Ui.SURFACE2, Ui.TEXT, "Cancel dictation");
        cancel.setOnClickListener(v -> stopDictation(false));
        TextView done = roundButton("✓", Ui.ACCENT, 0xFF000000, "Done");
        done.setOnClickListener(v -> finishDictation());
        dict.addView(cancel, new LinearLayout.LayoutParams(dp(36), dp(36)));
        dict.addView(done, new LinearLayout.LayoutParams(dp(36), dp(36)));
        Ui.margins(cancel, dp(10), 0, dp(6), 0);
        dict.setVisibility(View.GONE);
        mDictTools = dict;
        box.addView(dict, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return outer;
    }

    private View buildDrawer() {
        LinearLayout d = Ui.column(this);
        d.setBackgroundColor(Ui.SURFACE);
        d.setClickable(true);
        TextView head = Ui.text(this, 20, Ui.TEXT);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setText(APP_NAME);
        head.setPadding(dp(16), dp(18), dp(16), dp(10));
        d.addView(head);
        // The same drawer serves both tabs: chats in the chat tab, terminal sessions in the other.
        LinearLayout chatItems = Ui.column(this);
        chatItems.addView(drawerItem("New chat", v -> { mDrawer.closeDrawer(Gravity.START); newChat(); }));
        chatItems.addView(drawerItem("Terminal", v -> showTab(true, true)));
        mDrawerChatItems = chatItems;
        d.addView(chatItems);
        LinearLayout termItems = Ui.column(this);
        termItems.addView(drawerItem("New terminal", v -> { mDrawer.closeDrawer(Gravity.START); newTerminalSession(); }));
        termItems.addView(drawerItem("Chat", v -> showTab(false, true)));
        mDrawerTermItems = termItems;
        d.addView(termItems);
        d.addView(divider());
        mDrawerListLabel = Ui.text(this, 12, Ui.FAINT);
        mDrawerListLabel.setText("CHATS");
        mDrawerListLabel.setLetterSpacing(0.08f);
        mDrawerListLabel.setPadding(dp(16), dp(12), dp(16), dp(6));
        d.addView(mDrawerListLabel);
        ScrollView scroll = new ScrollView(this);
        LinearLayout lists = Ui.column(this);
        mThreadList = Ui.column(this);
        mSessionList = Ui.column(this);
        lists.addView(mThreadList);
        lists.addView(mSessionList);
        scroll.addView(lists);
        mThreadScroll = scroll;
        d.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        d.addView(divider());
        mUsage = Ui.text(this, 12, Ui.MUTED);
        mUsage.setPadding(dp(16), dp(10), dp(16), dp(4));
        d.addView(mUsage);
        // Equal widths so a large font can't push a button off the edge, and the navigation bar's
        // height under it when the window draws behind it.
        final LinearLayout row = Ui.row(this);
        row.setPadding(dp(12), dp(6), dp(12), dp(16));
        row.addView(smallAction("Settings", v -> openSettings()));
        row.addView(smallAction("Log", v -> showLog()));
        row.addView(smallAction("Restart", v -> restartCodex()));
        d.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setOnApplyWindowInsetsListener((v, insets) -> {
            row.setPadding(dp(12), dp(6), dp(12), dp(16) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        return d;
    }

    /** Shows the drawer's chat half or terminal half to match the tab. */
    private void styleDrawer() {
        if (mDrawerChatItems == null) return;
        mDrawerChatItems.setVisibility(mTerminalTab ? View.GONE : View.VISIBLE);
        mDrawerTermItems.setVisibility(mTerminalTab ? View.VISIBLE : View.GONE);
        mThreadList.setVisibility(mTerminalTab ? View.GONE : View.VISIBLE);
        mSessionList.setVisibility(mTerminalTab ? View.VISIBLE : View.GONE);
        mDrawerListLabel.setText(mTerminalTab ? "TERMINALS" : "CHATS");
        if (mTerminalTab) renderSessions();
    }

    private void renderSessions() {
        if (mSessionList == null) return;
        mSessionList.removeAllViews();
        int n = terminalSessionCount();
        int cur = terminalCurrentSession();
        if (n == 0) {
            TextView t = Ui.text(this, 14, Ui.FAINT);
            t.setText("No terminals running.");
            t.setPadding(dp(16), dp(10), dp(16), dp(10));
            mSessionList.addView(t);
            return;
        }
        for (int i = 0; i < n; i++) {
            final int which = i;
            LinearLayout row = Ui.row(this);
            row.setPadding(dp(16), dp(10), dp(6), dp(10));
            row.setBackground(Ui.ripple(this, i == cur ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
            LinearLayout col = Ui.column(this);
            TextView t = Ui.text(this, 15, Ui.TEXT);
            t.setText(terminalSessionLabel(i));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            if (i == cur) t.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(t);
            String detail = terminalSessionDetail(i);
            if (detail != null && !detail.isEmpty()) {
                TextView h = Ui.mono(this, 12, Ui.MUTED);
                h.setText(detail);
                h.setSingleLine(true);
                h.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(h);
                Ui.margins(h, 0, dp(2), 0, 0);
            }
            row.addView(col, Ui.weight());
            TextView more = Ui.text(this, 18, Ui.MUTED);
            more.setText("⋯");
            more.setGravity(Gravity.CENTER);
            more.setContentDescription("Terminal options");
            more.setBackground(Ui.ripple(this, i == cur ? Ui.SURFACE2 : Ui.SURFACE, 16, 0));
            more.setOnClickListener(v -> sessionActions(which));
            row.addView(more, new LinearLayout.LayoutParams(dp(36), dp(36)));
            row.setOnClickListener(v -> { switchTerminalSession(which); mDrawer.closeDrawer(Gravity.START); });
            row.setOnLongClickListener(v -> { sessionActions(which); return true; });
            mSessionList.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void sessionActions(final int i) {
        LinearLayout root = sheetBody(terminalSessionLabel(i), null);
        final Dialog d = sheet(root);
        sheetRow(root, "Rename", null, false, false, v -> {
            d.dismiss();
            final EditText name = field("Name", false);
            name.setText(terminalSessionLabel(i));
            name.selectAll();
            Dialog p = panel("Rename terminal", null, name, "Rename", () -> {
                renameTerminalSession(i, name.getText().toString().trim());
                renderSessions();
            }, null, null);
            // The field's keyboard would otherwise stay up over the drawer.
            p.setOnDismissListener(x -> mMain.post(this::hideKeyboard));
            p.show();
        });
        sheetRow(root, "Close", "Ends whatever is running in it", false, true, v -> {
            d.dismiss();
            closeTerminalSession(i);
        });
        d.show();
    }

    // ------------------------------------------------------------------ settings

    /** The small switches most people will never look for. */
    private void openSettings() {
        LinearLayout root = sheetBody(null, null);
        final Dialog d = sheet(root);
        LinearLayout head = Ui.row(this);
        head.setPadding(dp(20), dp(2), dp(14), dp(6));
        TextView title = Ui.text(this, 17, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Settings");
        TextView done = Ui.button(this, "Done", true);
        done.setOnClickListener(v -> d.dismiss());
        head.addView(title, Ui.weight());
        head.addView(done);
        root.addView(head, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout list = Ui.column(this);
        MaxHeightScroll scroll = new MaxHeightScroll(this);
        scroll.max = (int) (getResources().getDisplayMetrics().heightPixels * 0.8f) - dp(80);
        scroll.addView(list);
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            sheetSection(list, "DISPLAY");
            boolean used = showUsed();
            settingRow(list, "Usage and context", used ? "Shows how much is used" : "Shows how much is left", used ? "used" : "left", v -> {
                mPrefs.edit().putBoolean("usageUsed", !showUsed()).apply();
                refreshUsage();
                refreshHeader();
                render[0].run();
            });
            boolean full = fullLabels();
            settingRow(list, "Labels", full ? "gpt-6-luna · medium, full folder path" : "Luna · Med, folder name only", full ? "full" : "short", v -> {
                mPrefs.edit().putBoolean("fullLabels", !fullLabels()).apply();
                refreshChips();
                render[0].run();
            });
            sheetSection(list, "TERMINAL");
            boolean keys = terminalExtraKeysShown();
            settingRow(list, "Extra keys", "The ESC, CTRL, arrows row above the keyboard", keys ? "on" : "off", v -> {
                setTerminalExtraKeysShown(!terminalExtraKeysShown());
                render[0].run();
            });
            settingRow(list, "Terminal settings", "Font, bell, keyboard and other terminal options", "›", v -> {
                d.dismiss();
                openTerminalSettings();
            });
            sheetSection(list, "ACCOUNT");
            sheetRow(list, "Sign out", "Removes the saved Codex login from this app", false, true, v -> { d.dismiss(); signOut(); });
            TextView ver = Ui.text(this, 12, Ui.FAINT);
            ver.setText(APP_NAME + " " + versionName());
            ver.setPadding(dp(20), dp(16), dp(20), dp(4));
            list.addView(ver);
        };
        render[0].run();
        d.show();
    }

    private void settingRow(LinearLayout parent, String label, String hint, String value, View.OnClickListener l) {
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(20), dp(11), dp(20), dp(11));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 0, 0));
        LinearLayout col = Ui.column(this);
        TextView t = Ui.text(this, 15, Ui.TEXT);
        t.setText(label);
        col.addView(t);
        if (hint != null) {
            TextView h = Ui.text(this, 12, Ui.MUTED);
            h.setText(hint);
            col.addView(h);
            Ui.margins(h, 0, dp(3), 0, 0);
        }
        row.addView(col, Ui.weight());
        TextView v = Ui.text(this, 14, Ui.TEXT);
        v.setText(value);
        v.setPadding(dp(10), dp(4), dp(10), dp(4));
        if (!"›".equals(value)) v.setBackground(Ui.round(this, Ui.SURFACE2, 12, 0));
        row.addView(v);
        Ui.margins(v, dp(12), 0, 0, 0);
        row.setOnClickListener(l);
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    private View buildSignIn() {
        LinearLayout c = Ui.column(this);
        c.setGravity(Gravity.CENTER);
        c.setBackgroundColor(Ui.BG);
        c.setPadding(dp(32), 0, dp(32), 0);
        c.setClickable(true);
        TextView t = Ui.text(this, 22, Ui.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText("Sign in to Codex");
        TextView s = Ui.text(this, 14, Ui.MUTED);
        s.setText("Use your ChatGPT plan, or an OpenAI API key.");
        c.addView(t);
        c.addView(s);
        Ui.margins(s, 0, dp(8), 0, dp(20));
        TextView b1 = Ui.button(this, "Sign in with ChatGPT", true);
        b1.setOnClickListener(v -> loginChatGpt());
        TextView b2 = Ui.button(this, "Use a code on another device", false);
        b2.setOnClickListener(v -> loginDeviceCode());
        TextView b3 = Ui.button(this, "Use an API key", false);
        b3.setOnClickListener(v -> loginApiKey());
        for (TextView b : new TextView[]{b1, b2, b3}) {
            c.addView(b, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.margins(b, 0, 0, 0, dp(10));
        }
        mSignInStatus = Ui.text(this, 14, Ui.TEXT);
        mSignInStatus.setGravity(Gravity.CENTER);
        mSignInStatus.setTextIsSelectable(false);
        c.addView(mSignInStatus, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(mSignInStatus, 0, dp(12), 0, 0);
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

    private TextView roundButton(String glyph, int fill, int color, String description) {
        TextView t = Ui.text(this, 16, color);
        t.setText(glyph);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setContentDescription(description);
        t.setBackground(Ui.ripple(this, fill, 18, 0));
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

    /** The small chips inside the composer box. */
    private TextView chip(LinearLayout parent, View.OnClickListener l) {
        TextView c = Ui.text(this, 12, Ui.MUTED);
        c.setSingleLine(true);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(9), dp(7), dp(9), dp(7));
        c.setBackground(Ui.ripple(this, Ui.SURFACE2, 13, 0));
        c.setOnClickListener(l);
        parent.addView(c);
        Ui.margins(c, 0, 0, dp(6), 0);
        return c;
    }

    private View drawerItem(String label, View.OnClickListener l) {
        TextView t = Ui.text(this, 15, Ui.TEXT);
        t.setText(label);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(Ui.ripple(this, Ui.SURFACE, 0, 0));
        t.setOnClickListener(l);
        return t;
    }

    private View smallAction(String label, View.OnClickListener l) {
        TextView t = Ui.chip(this, label);
        t.setGravity(Gravity.CENTER);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Ui.BORDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return v;
    }

    // ------------------------------------------------------------------ sheets

    /** A bottom sheet in the app's own colours, instead of the platform's gray alert boxes. */
    private Dialog sheet(View content) {
        Dialog d = new Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar);
        d.setContentView(content);
        d.setCanceledOnTouchOutside(true);
        // Where the window reaches under the navigation bar (gesture tray), lift the content.
        final int l = content.getPaddingLeft(), t = content.getPaddingTop(), r = content.getPaddingRight(), b = content.getPaddingBottom();
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(l, t, r, b + insets.getSystemWindowInsetBottom());
            return insets;
        });
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.55f);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return d;
    }

    private LinearLayout sheetBody(String title, String message) {
        LinearLayout c = Ui.column(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.SURFACE);
        float r = dp(18);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        c.setBackground(bg);
        c.setPadding(0, dp(8), 0, dp(12));
        View grip = new View(this);
        grip.setBackground(Ui.round(this, Ui.FAINT, 2, 0));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(dp(36), dp(4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = dp(8);
        c.addView(grip, gl);
        if (title != null) {
            TextView t = Ui.text(this, 17, Ui.TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setText(title);
            t.setPadding(dp(20), dp(6), dp(20), message == null ? dp(10) : dp(6));
            c.addView(t);
        }
        if (message != null) {
            TextView m = Ui.text(this, 14, Ui.MUTED);
            m.setText(message);
            m.setLineSpacing(0, 1.25f);
            m.setPadding(dp(20), 0, dp(20), dp(12));
            c.addView(m);
        }
        return c;
    }

    private void sheetSection(LinearLayout parent, String label) {
        TextView t = Ui.text(this, 11, Ui.FAINT);
        t.setText(label);
        t.setLetterSpacing(0.1f);
        t.setPadding(dp(20), dp(14), dp(20), dp(6));
        parent.addView(t);
    }

    private void sheetRow(LinearLayout parent, String label, String hint, boolean selected, boolean warn, View.OnClickListener l) {
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(20), dp(11), dp(16), dp(11));
        row.setBackground(Ui.ripple(this, selected ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
        LinearLayout col = Ui.column(this);
        TextView t = Ui.text(this, 15, warn ? Ui.AMBER : Ui.TEXT);
        t.setText(label);
        if (selected) t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        if (hint != null && !hint.isEmpty()) {
            TextView h = Ui.text(this, 12, Ui.MUTED);
            h.setText(hint);
            col.addView(h);
            Ui.margins(h, 0, dp(3), 0, 0);
        }
        row.addView(col, Ui.weight());
        TextView check = Ui.text(this, 16, Ui.TEXT);
        check.setText(selected ? "✓" : "");
        row.addView(check);
        Ui.margins(check, dp(12), 0, 0, 0);
        row.setOnClickListener(l);
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** A sheet with an optional message and view, a primary button and Cancel (or another action). */
    private Dialog panel(String title, String message, View extra, String primaryLabel, final Runnable primary,
                         String otherLabel, final Runnable other) {
        LinearLayout root = sheetBody(title, message);
        if (extra != null) {
            LinearLayout.LayoutParams lp = extra.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) extra.getLayoutParams()
                : Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(20), 0, dp(20), dp(4));
            root.addView(extra, lp);
        }
        LinearLayout buttons = Ui.row(this);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.setPadding(dp(20), dp(12), dp(20), dp(6));
        final Dialog d = sheet(root);
        TextView second = Ui.button(this, otherLabel == null ? "Cancel" : otherLabel, false);
        second.setOnClickListener(v -> { d.dismiss(); if (other != null) other.run(); });
        TextView first = Ui.button(this, primaryLabel, true);
        first.setOnClickListener(v -> { d.dismiss(); if (primary != null) primary.run(); });
        buttons.addView(second);
        buttons.addView(first);
        Ui.margins(first, dp(10), 0, 0, 0);
        root.addView(buttons, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (extra instanceof EditText) {
            Window w = d.getWindow();
            if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            extra.requestFocus();
        }
        return d;
    }

    private EditText field(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.FAINT);
        e.setTextSize(15);
        e.setBackground(Ui.round(this, Ui.SURFACE2, 10, Ui.BORDER));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT);
        return e;
    }

    // ------------------------------------------------------------------ dictation

    private boolean mDictStopping;
    private final Runnable mDictGiveUp = () -> stopDictation(true);

    private void startDictation() {
        if (mListening) return;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("This phone has no speech recognition service"); return; }
        mDictBase = mInput.getText().toString();
        mDictDone = "";
        mListening = true;
        mDictStopping = false;
        mComposerTools.setVisibility(View.GONE);
        mDictTools.setVisibility(View.VISIBLE);
        mWave.reset();
        listen();
    }

    private void listen() {
        if (!mListening) return;
        if (mRecognizer == null) {
            mRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            mRecognizer.setRecognitionListener(mDictListener);
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        try {
            mRecognizer.startListening(i);
        } catch (Exception e) {
            toast("Could not start dictation");
            stopDictation(true);
        }
    }

    /** The recognizer ends after a pause; keep going until the user taps a button. */
    private void relisten() {
        mMain.postDelayed(() -> { if (mListening && !mDictStopping) listen(); }, 200);
    }

    /** ✓: let the recognizer deliver what it has, then stop. */
    private void finishDictation() {
        if (!mListening) return;
        mDictStopping = true;
        try { if (mRecognizer != null) mRecognizer.stopListening(); } catch (Exception ignored) {}
        mMain.postDelayed(mDictGiveUp, 2500);
    }

    /** Ends dictation now. With {@code keep}, what was heard stays in the box; otherwise it is undone. */
    private void stopDictation(boolean keep) {
        mMain.removeCallbacks(mDictGiveUp);
        if (mRecognizer != null) {
            try { mRecognizer.cancel(); } catch (Exception ignored) {}
            try { mRecognizer.destroy(); } catch (Exception ignored) {}
            mRecognizer = null;
        }
        if (!mListening) return;
        mListening = false;
        mDictStopping = false;
        if (!keep) setInput(mDictBase);
        mDictTools.setVisibility(View.GONE);
        mComposerTools.setVisibility(View.VISIBLE);
    }

    private void showDictation(String partial) {
        setInput(joinWords(joinWords(mDictBase, mDictDone), partial));
    }

    private void setInput(String s) {
        mInput.setText(s);
        mInput.setSelection(s.length());
    }

    private static String joinWords(String a, String b) {
        if (b == null || b.isEmpty()) return a;
        if (a.isEmpty()) return b;
        return Character.isWhitespace(a.charAt(a.length() - 1)) ? a + b : a + " " + b;
    }

    private static String firstResult(Bundle b) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? "" : r.get(0);
    }

    private final RecognitionListener mDictListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override
        public void onRmsChanged(float rms) {
            if (mWave != null) mWave.add(Math.max(0f, Math.min(1f, (rms + 2f) / 12f)));
        }

        @Override
        public void onPartialResults(Bundle b) {
            if (mListening) showDictation(firstResult(b));
        }

        @Override
        public void onResults(Bundle b) {
            if (!mListening) return;
            mDictDone = joinWords(mDictDone, firstResult(b));
            showDictation("");
            if (mDictStopping) stopDictation(true);
            else relisten();
        }

        @Override
        public void onError(int error) {
            if (!mListening) return;
            if (mDictStopping) { stopDictation(true); return; }
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    relisten();
                    return;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    toast("Dictation needs the microphone permission");
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    toast("Dictation needs a network connection");
                    break;
                default:
                    toast("Dictation stopped (error " + error + ")");
            }
            stopDictation(true);
        }
    };

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startDictation();
        else toast("Dictation needs the microphone permission");
    }

    /** Level bars, newest on the right. */
    static final class WaveView extends View {
        private final float[] mLevels = new float[96];
        private int mHead;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();

        WaveView(Context c) {
            super(c);
            mPaint.setColor(Ui.TEXT);
        }

        void reset() {
            Arrays.fill(mLevels, 0f);
            mHead = 0;
            invalidate();
        }

        void add(float v) {
            mLevels[mHead] = v;
            mHead = (mHead + 1) % mLevels.length;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float d = getResources().getDisplayMetrics().density;
            float bar = 3 * d, gap = 2.5f * d, min = 2 * d;
            int n = Math.min(mLevels.length, (int) ((w + gap) / (bar + gap)));
            int len = mLevels.length;
            for (int i = 0; i < n; i++) {
                float v = mLevels[(mHead - n + i + 2 * len) % len];
                float bh = Math.max(min, v * h);
                float x = w - (n - i) * (bar + gap) + gap;
                mRect.set(x, (h - bh) / 2, x + bar, (h + bh) / 2);
                c.drawRoundRect(mRect, bar / 2, bar / 2, mPaint);
            }
        }
    }

    /**
     * Send (an up arrow) or stop (a rounded square), drawn on the exact centre of the button.
     * Font glyphs sit on the text baseline, which is why the old ■ looked off-centre.
     */
    static final class SendView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private final android.graphics.Path mPath = new android.graphics.Path();
        private boolean mStop;

        SendView(Context c) {
            super(c);
            mPaint.setColor(0xFF000000);
            mPaint.setStrokeCap(Paint.Cap.ROUND);
            mPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setStop(boolean stop) {
            if (stop == mStop) return;
            mStop = stop;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (mStop) {
                float s = 5.5f * d;
                mPaint.setStyle(Paint.Style.FILL);
                mRect.set(cx - s, cy - s, cx + s, cy + s);
                c.drawRoundRect(mRect, 2f * d, 2f * d, mPaint);
                return;
            }
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(2.2f * d);
            float h = 6.5f * d, w = 5.5f * d;
            c.drawLine(cx, cy + h, cx, cy - h, mPaint);
            mPath.reset();
            mPath.moveTo(cx - w, cy - h + w);
            mPath.lineTo(cx, cy - h);
            mPath.lineTo(cx + w, cy - h + w);
            c.drawPath(mPath, mPaint);
        }
    }

    /** A microphone drawn in place, so it is not an emoji. */
    static final class MicView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();

        MicView(Context c) {
            super(c);
            mPaint.setColor(Ui.TEXT);
            mPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            mPaint.setStyle(Paint.Style.FILL);
            mRect.set(cx - 3.5f * d, cy - 8.5f * d, cx + 3.5f * d, cy + 2f * d);
            c.drawRoundRect(mRect, 3.5f * d, 3.5f * d, mPaint);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(1.8f * d);
            mRect.set(cx - 6.5f * d, cy - 6f * d, cx + 6.5f * d, cy + 5f * d);
            c.drawArc(mRect, 0, 180, false, mPaint);
            c.drawLine(cx, cy + 5f * d, cx, cy + 8.5f * d, mPaint);
        }
    }

    // ------------------------------------------------------------------ helpers

    private int dp(float v) { return Ui.dp(this, v); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Codex", text));
        toast("Copied");
    }

    private static String message(JSONObject e) {
        return e == null ? "unknown error" : e.optString("message", "unknown error");
    }

    /** optString that treats JSON null as missing. */
    private static String str(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        return o.optString(key);
    }

    private static String join(JSONArray a, String sep) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    private static JSONObject obj(String k, Object v) {
        JSONObject o = new JSONObject();
        put(o, k, v);
        return o;
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) {}
    }
}
