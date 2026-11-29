package com.termux.app.codex;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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
 * The Termux specifics (bootstrap, service, terminal) live in the subclass.
 */
public abstract class CodexChatActivity extends Activity implements CodexClient.Listener {

    protected abstract void ensureBootstrap(Runnable done);
    protected abstract void openTerminal();
    protected abstract void startBackgroundService();

    private static final int FLUSH_MS = 70;
    private static final Object PAYLOAD = new Object();
    private static final String[] MODES = {"Default", "Ask first", "Full access"};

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
    private TextView mTitle, mSubtitle, mBanner, mStatusText, mStatusTime, mSend, mUsage, mSignInStatus;
    private TextView mChipModel, mChipEffort, mChipMode, mChipFolder;
    private View mStatusBar, mEmpty, mSignIn;
    private EditText mInput;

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
    private String mContext = "";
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
        setContentView(buildUi());
        refreshChips();
        refreshHeader();
        updateWorking();
        mClient.addListener(this);
        banner("Preparing the Linux environment", false);
        ensureBootstrap(this::afterBootstrap);
    }

    @Override
    protected void onDestroy() {
        mClient.removeListener(this);
        mMain.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mDrawer.isDrawerOpen(Gravity.START)) mDrawer.closeDrawer(Gravity.START);
        else super.onBackPressed();
    }

    private void afterBootstrap() {
        try { startBackgroundService(); } catch (Exception ignored) {}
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
                    long left = Math.max(0, Math.min(100, 100 - used * 100 / win));
                    mContext = left + "% context left";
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
                if (msg != null && !msg.isEmpty() && mWarned.add(msg)) notice(msg, false);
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
            mClient.respondError(id, "That chat is not open in Codex Lab");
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
                mClient.respondError(id, "Codex Lab does not handle " + method + " yet");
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
                    if (phase == 2 && c.durationMs < 0) c.durationMs = now - c.startedAt;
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

    private void stickToBottom() {
        mList.post(() -> {
            int last = mItems.size() - 1;
            if (last < 0) return;
            if (mLayout.findLastVisibleItemPosition() < last) mList.scrollToPosition(last);
            mList.post(() -> mList.scrollBy(0, Math.max(1, mList.getHeight() * 4)));
        });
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
        mContext = "";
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
        String when = ts > 0 ? DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() : "";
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
            mSend.setText("■");
            mSend.setContentDescription("Stop");
        } else {
            mSend.setText("↑");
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
        if (mTurnId == null) return "Sending";
        for (ChatItem c : mItems) {
            if ((c.kind == ChatItem.APPROVAL || c.kind == ChatItem.QUESTION) && !c.resolved) return "Waiting for you";
        }
        for (int i = mItems.size() - 1; i >= 0; i--) {
            ChatItem c = mItems.get(i);
            if (!c.running()) continue;
            switch (c.kind) {
                case ChatItem.REASONING: {
                    String last = ChatItem.lastLines(c.text, 1).replace("**", "").trim();
                    return last.isEmpty() || last.length() > 60 ? "Thinking" : last;
                }
                case ChatItem.COMMAND: return "Running " + (c.text.length() > 0 ? c.text.toString() : c.title);
                case ChatItem.FILES: return "Editing files";
                case ChatItem.TOOL: return c.title;
                case ChatItem.ASSISTANT: return "Writing";
                default: break;
            }
        }
        return "Working";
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

    private String displayModel() {
        String m = mModel != null ? mModel : mServerModel;
        for (int i = 0; m != null && i < mModels.length(); i++) {
            JSONObject o = mModels.optJSONObject(i);
            if (o != null && (m.equals(o.optString("model")) || m.equals(o.optString("id")))) {
                String d = str(o, "displayName");
                if (d != null && !d.isEmpty()) return d;
            }
        }
        return m;
    }

    private void refreshHeader() {
        if (mTitle == null) return;
        String title = mThreadName;
        if (title == null || title.isEmpty()) {
            for (ChatItem c : mItems) if (c.kind == ChatItem.USER) { title = c.text.toString(); break; }
        }
        if (title == null || title.isEmpty()) title = mThreadId == null ? "New chat" : "Chat";
        mTitle.setText(title.replace('\n', ' '));
        List<String> parts = new ArrayList<>();
        String m = displayModel();
        String e = mEffort != null ? mEffort : mServerEffort;
        if (m != null) parts.add(e == null ? m : m + " " + e);
        parts.add(Ui.shortPath(mCwd));
        if (!mContext.isEmpty()) parts.add(mContext);
        mSubtitle.setText(TextUtils.join("  ·  ", parts));
    }

    private void refreshChips() {
        if (mChipModel == null) return;
        String m = displayModel();
        mChipModel.setText(m == null ? "Model" : m);
        String e = mEffort != null ? mEffort : mServerEffort;
        mChipEffort.setText(e == null ? "Effort" : e);
        mChipMode.setText(MODES[mMode]);
        mChipMode.setTextColor(mMode == 2 ? Ui.AMBER : Ui.MUTED);
        mChipFolder.setText(Ui.shortPath(mCwd));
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
        appendWindow(sb, mRateLimits.optJSONObject("primary"));
        appendWindow(sb, mRateLimits.optJSONObject("secondary"));
        mUsage.setText(sb.toString());
    }

    private static void appendWindow(StringBuilder sb, JSONObject w) {
        if (w == null) return;
        long mins = w.optLong("windowDurationMins", 0);
        String name = mins <= 0 ? "Limit" : mins < 1440 ? (mins / 60) + "h limit" : mins >= 10000 ? "Weekly limit" : (mins / 1440) + "d limit";
        if (sb.length() > 0) sb.append('\n');
        sb.append(name).append(": ").append(Math.round(w.optDouble("usedPercent", 0))).append("% used");
        long resets = w.optLong("resetsAt", 0);
        if (resets > 0) {
            if (resets < 100_000_000_000L) resets *= 1000;
            sb.append(", resets ").append(DateUtils.getRelativeTimeSpanString(resets, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
        }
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
        final List<String> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        ids.add(null);
        labels.add("Config default");
        for (int i = 0; i < mModels.length(); i++) {
            JSONObject m = mModels.optJSONObject(i);
            String id = m.optString("model", m.optString("id"));
            ids.add(id);
            String d = str(m, "displayName");
            labels.add(d == null || d.isEmpty() ? id : d);
        }
        dialog().setTitle("Model").setItems(labels.toArray(new String[0]), (d, which) -> {
            mModel = ids.get(which);
            mPrefs.edit().putString("model", mModel).apply();
            if (mModel == null) mPrefs.edit().remove("model").apply();
            refreshChips();
        }).show();
    }

    private void pickEffort() {
        String m = mModel != null ? mModel : mServerModel;
        final List<String> efforts = new ArrayList<>();
        for (int i = 0; i < mModels.length(); i++) {
            JSONObject o = mModels.optJSONObject(i);
            if (o == null || m == null || !(m.equals(o.optString("model")) || m.equals(o.optString("id")))) continue;
            JSONArray s = o.optJSONArray("supportedReasoningEfforts");
            for (int j = 0; s != null && j < s.length(); j++) {
                JSONObject eo = s.optJSONObject(j);
                if (eo != null) efforts.add(eo.optString("reasoningEffort"));
            }
        }
        if (efforts.isEmpty()) { efforts.add("low"); efforts.add("medium"); efforts.add("high"); efforts.add("xhigh"); }
        efforts.add(0, null);
        List<String> labels = new ArrayList<>();
        for (String e : efforts) labels.add(e == null ? "Model default" : e);
        dialog().setTitle("Reasoning effort").setItems(labels.toArray(new String[0]), (d, which) -> {
            mEffort = efforts.get(which);
            if (mEffort == null) mPrefs.edit().remove("effort").apply();
            else mPrefs.edit().putString("effort", mEffort).apply();
            refreshChips();
        }).show();
    }

    private void pickMode() {
        String[] labels = {
            "Default: follow ~/.codex/config.toml",
            "Ask first: approve anything not known to be safe",
            "Full access: run anything without asking. There is no sandbox on Android."
        };
        dialog().setTitle("Approvals").setItems(labels, (d, which) -> {
            mMode = which;
            mPrefs.edit().putInt("mode", mMode).apply();
            refreshChips();
        }).show();
    }

    private void pickFolder() {
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(mCwd);
        e.setTextColor(Ui.TEXT);
        e.setTypeface(Ui.MONO);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        dialog().setTitle("Working folder").setView(f)
            .setPositiveButton("Use", (d, w) -> setCwd(e.getText().toString().trim()))
            .setNeutralButton("Home", (d, w) -> setCwd(CodexOverlay.home()))
            .setNegativeButton("Cancel", null).show();
    }

    private void setCwd(String path) {
        if (path.startsWith("~")) path = CodexOverlay.home() + path.substring(1);
        File f = new File(path);
        if (!f.isDirectory()) { toast("No such folder: " + path); return; }
        mCwd = f.getAbsolutePath();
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
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint("sk-...");
        e.setTextColor(Ui.TEXT);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        dialog().setTitle("OpenAI API key").setView(f).setPositiveButton("Sign in", (d, w) -> {
            String key = e.getText().toString().trim();
            if (key.isEmpty()) return;
            JSONObject p = obj("type", "apiKey");
            put(p, "apiKey", key);
            mClient.request("account/login/start", p, (r, err) -> {
                if (r == null) mSignInStatus.setText("Sign-in failed: " + message(err));
            });
        }).setNegativeButton("Cancel", null).show();
    }

    private void signOut() {
        dialog().setTitle("Sign out of Codex?").setMessage("This removes the saved login from this app.")
            .setPositiveButton("Sign out", (d, w) -> mClient.request("account/logout", new JSONObject(), (r, e) -> {
                newChat();
                showSignIn(true);
            })).setNegativeButton("Cancel", null).show();
    }

    private void showLog() {
        String log = mClient.getLog();
        if (log.length() > 40_000) log = log.substring(log.length() - 40_000);
        final String text = log.isEmpty() ? "(empty)" : log;
        TextView t = Ui.mono(this, 11, Ui.MUTED);
        t.setText(text);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView s = new ScrollView(this);
        s.addView(t);
        s.post(() -> s.fullScroll(View.FOCUS_DOWN));
        dialog().setTitle("Codex log").setView(s).setPositiveButton("Close", null)
            .setNeutralButton("Copy", (d, w) -> copy(text)).show();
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

    private View buildUi() {
        mDrawer = new DrawerLayout(this);
        mDrawer.setBackgroundColor(Ui.BG);
        mDrawer.setScrimColor(0x99000000);

        LinearLayout main = Ui.column(this);
        main.setBackgroundColor(Ui.BG);

        LinearLayout bar = Ui.row(this);
        bar.setPadding(dp(4), dp(6), dp(4), dp(6));
        TextView menu = icon("☰", "Chats");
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
        TextView plus = icon("+", "New chat");
        plus.setTextSize(24);
        plus.setOnClickListener(v -> newChat());
        TextView term = icon(">_", "Terminal");
        term.setTypeface(Ui.MONO, Typeface.BOLD);
        term.setTextSize(15);
        term.setOnClickListener(v -> openTerminal());
        bar.addView(menu);
        bar.addView(titles, Ui.weight());
        bar.addView(plus);
        bar.addView(term);
        main.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        main.addView(divider());

        mBanner = Ui.text(this, 13, Ui.MUTED);
        mBanner.setPadding(dp(16), dp(9), dp(16), dp(9));
        mBanner.setBackgroundColor(Ui.SURFACE);
        mBanner.setVisibility(View.GONE);
        main.addView(mBanner, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
        main.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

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
        main.addView(status, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Ui.row(this);
        chips.setPadding(dp(12), dp(4), dp(12), dp(2));
        mChipModel = chip(chips, v -> pickModel());
        mChipEffort = chip(chips, v -> pickEffort());
        mChipMode = chip(chips, v -> pickMode());
        mChipFolder = chip(chips, v -> pickFolder());
        chipScroll.addView(chips);
        main.addView(chipScroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout composer = Ui.row(this);
        composer.setGravity(Gravity.BOTTOM);
        composer.setPadding(dp(12), dp(6), dp(12), dp(10));
        mInput = new EditText(this);
        mInput.setTextColor(Ui.TEXT);
        mInput.setHintTextColor(Ui.FAINT);
        mInput.setTextSize(16);
        mInput.setMaxLines(6);
        mInput.setMinHeight(dp(44));
        mInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mInput.setBackground(Ui.round(this, Ui.SURFACE, 22, Ui.BORDER));
        mInput.setPadding(dp(16), dp(10), dp(16), dp(10));
        mInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { updateWorking(); }
        });
        mSend = Ui.text(this, 20, 0xFF000000);
        mSend.setGravity(Gravity.CENTER);
        mSend.setTypeface(Typeface.DEFAULT_BOLD);
        mSend.setBackground(Ui.ripple(this, Ui.ACCENT, 22, 0));
        mSend.setOnClickListener(v -> send());
        composer.addView(mInput, Ui.weight());
        composer.addView(mSend, new LinearLayout.LayoutParams(dp(44), dp(44)));
        Ui.margins(mSend, dp(8), 0, 0, 0);
        main.addView(composer, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mDrawer.addView(main, new DrawerLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        DrawerLayout.LayoutParams dl = new DrawerLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT);
        dl.gravity = Gravity.START;
        mDrawer.addView(buildDrawer(), dl);
        mDrawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(View drawerView) {
                if (mClient.getState() == CodexClient.State.READY) {
                    loadThreads();
                    readRateLimits();
                }
            }
        });
        return mDrawer;
    }

    private View buildDrawer() {
        LinearLayout d = Ui.column(this);
        d.setBackgroundColor(Ui.SURFACE);
        d.setClickable(true);
        TextView head = Ui.text(this, 18, Ui.TEXT);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setText("Codex Lab");
        head.setPadding(dp(16), dp(18), dp(16), dp(10));
        d.addView(head);
        d.addView(drawerItem("New chat", v -> { mDrawer.closeDrawer(Gravity.START); newChat(); }));
        d.addView(drawerItem("Terminal", v -> { mDrawer.closeDrawer(Gravity.START); openTerminal(); }));
        d.addView(divider());
        TextView recent = Ui.text(this, 12, Ui.FAINT);
        recent.setText("CHATS");
        recent.setLetterSpacing(0.08f);
        recent.setPadding(dp(16), dp(12), dp(16), dp(6));
        d.addView(recent);
        ScrollView scroll = new ScrollView(this);
        mThreadList = Ui.column(this);
        scroll.addView(mThreadList);
        d.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        d.addView(divider());
        mUsage = Ui.text(this, 12, Ui.MUTED);
        mUsage.setPadding(dp(16), dp(10), dp(16), dp(4));
        d.addView(mUsage);
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(8), dp(4), dp(8), dp(12));
        row.addView(smallAction("Log", v -> showLog()));
        row.addView(smallAction("Restart", v -> restartCodex()));
        row.addView(smallAction("Sign out", v -> signOut()));
        d.addView(row);
        return d;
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
        s.setText("Codex works inside this app's own Linux world. Open the terminal with >_ to install anything with pkg, or to run codex there; chats from both show up in the list.");
        TextView open = Ui.button(this, "Open terminal", false);
        open.setOnClickListener(v -> openTerminal());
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

    private TextView icon(String glyph, String description) {
        TextView t = Ui.text(this, 20, Ui.TEXT);
        t.setText(glyph);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(description);
        t.setBackground(Ui.ripple(this, Ui.BG, 20, 0));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return t;
    }

    private TextView chip(LinearLayout parent, View.OnClickListener l) {
        TextView c = Ui.chip(this, "");
        c.setOnClickListener(l);
        parent.addView(c);
        Ui.margins(c, 0, 0, dp(8), 0);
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
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), dp(6), 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Ui.BORDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return v;
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert);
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
