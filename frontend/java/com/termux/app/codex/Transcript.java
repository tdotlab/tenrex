package com.termux.app.codex;

import android.content.Context;
import android.os.Handler;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.join;

/** The open chat's rows: server items turned into {@link ChatItem}s, and the list that shows them. */
final class Transcript {

    private static final int FLUSH_MS = 70;
    private static final Object PAYLOAD = new Object();

    private final CodexChatActivity mActivity;
    private final Handler mMain;
    final List<ChatItem> mItems = new ArrayList<>();
    final Map<String, ChatItem> mById = new HashMap<>();
    private final Set<ChatItem> mDirty = new LinkedHashSet<>();
    final ChatAdapter mAdapter;
    final RecyclerView mList;
    private final LinearLayoutManager mLayout;
    private ChatItem mPlanItem;
    private String mPlanTurn;
    private boolean mFlushPosted;
    boolean mBulk; // loading history: no per-row redraws

    Transcript(CodexChatActivity activity, Handler main, ChatAdapter.Actions actions) {
        mActivity = activity;
        mMain = main;
        mList = new RecyclerView(mActivity);
        mLayout = new LinearLayoutManager(mActivity);
        mLayout.setStackFromEnd(true);
        mList.setLayoutManager(mLayout);
        mAdapter = new ChatAdapter(mActivity, mItems, actions);
        mList.setAdapter(mAdapter);
        RecyclerView.ItemAnimator anim = mList.getItemAnimator();
        if (anim instanceof SimpleItemAnimator) ((SimpleItemAnimator) anim).setSupportsChangeAnimations(false);
        mList.setPadding(0, dp(6), 0, dp(10));
        mList.setClipToPadding(false);
        mList.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** phase 0 = history, 1 = started, 2 = completed. */
    ChatItem applyItem(JSONObject it, int phase) {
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
                mActivity.refreshHeader();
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

    ChatItem ensure(int kind, String id) {
        ChatItem c = id == null ? null : mById.get(id);
        if (c == null) {
            c = new ChatItem(kind);
            c.id = id;
            if (id != null) mById.put(id, c);
            add(c);
        }
        return c;
    }

    ChatItem byId(String id, int kind) { return ensure(kind, id); }

    /** turn/plan/updated: one plan card per turn, rewritten in place. */
    void updatePlan(JSONObject p) {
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
    }

    void summaryMode(ChatItem c) {
        if (!"summary".equals(c.title)) {
            c.title = "summary";
            c.text.setLength(0); // drop raw reasoning once a summary starts
        }
    }

    void add(ChatItem c) {
        mItems.add(c);
        if (mBulk) return;
        boolean bottom = atBottom();
        mAdapter.notifyItemInserted(mItems.size() - 1);
        if (bottom) stickToBottom();
        mActivity.updateEmpty();
    }

    void notice(String text, boolean error) {
        ChatItem c = new ChatItem(ChatItem.NOTICE);
        c.text.append(text);
        c.error = error;
        add(c);
    }

    void dirty(ChatItem c) {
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
            mActivity.updateWorking();
        }
    };

    private boolean atBottom() { return mList == null || !mList.canScrollVertically(1); }

    /** Scroll exactly to the bottom of the last row: no overshoot, so no jump. */
    void stickToBottom() {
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

    void clear() {
        mItems.clear();
        mById.clear();
        mDirty.clear();
        mAdapter.clearCache();
        mAdapter.notifyDataSetChanged();
        mPlanItem = null;
        mPlanTurn = null;
    }

    /** Drops a row and every reference to it, so a later event with its id makes a new one. */
    void remove(ChatItem c) {
        if (c.id != null && mById.get(c.id) == c) mById.remove(c.id);
        mDirty.remove(c);
        if (c == mPlanItem) { mPlanItem = null; mPlanTurn = null; }
        int i = mItems.indexOf(c);
        if (i >= 0) {
            mItems.remove(i);
            if (!mBulk) mAdapter.notifyItemRemoved(i);
        }
        mActivity.updateEmpty();
    }
}
