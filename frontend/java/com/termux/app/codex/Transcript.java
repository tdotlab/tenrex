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

    // A segment is a run of a turn's work with nothing of the user's or Codex's answer in
    // between; its tool calls go into one GROUP row. A user message, an approval, an answer or a
    // new turn ends it.
    private String mSegTurn;
    private ChatItem mOpenGroup;
    private final List<ChatItem> mCandidates = new ArrayList<>();
    private ChatItem mTurnGroup;   // the turn's only group so far, for the turn's duration
    private int mTurnGroups;

    Transcript(CodexChatActivity activity, Handler main, ChatAdapter.Actions actions) {
        mActivity = activity;
        mMain = main;
        mList = new RecyclerView(mActivity);
        mLayout = new LinearLayoutManager(mActivity);
        mLayout.setStackFromEnd(true);
        mList.setLayoutManager(mLayout);
        mAdapter = new ChatAdapter(mActivity, mItems, actions, this::toggle, mActivity::showThinking);
        mList.setAdapter(mAdapter);
        RecyclerView.ItemAnimator anim = mList.getItemAnimator();
        if (anim instanceof SimpleItemAnimator) ((SimpleItemAnimator) anim).setSupportsChangeAnimations(false);
        mList.setPadding(0, dp(6), 0, dp(10));
        mList.setClipToPadding(false);
        mList.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** phase 0 = history, 1 = started, 2 = completed. turnId groups the turn's tool calls. */
    ChatItem applyItem(JSONObject it, int phase, String turnId) {
        if (it == null) return null;
        if (turnId != null && !turnId.equals(mSegTurn)) startTurn(turnId);
        String type = it.optString("type");
        String id = str(it, "id");
        long now = System.currentTimeMillis();
        ChatItem c;
        switch (type) {
            case "userMessage": {
                List<String> files = new ArrayList<>();
                String text = Files.userText(it.optJSONArray("content"), files);
                c = id == null ? null : mById.get(id);
                if (c == null) c = pendingUser(str(it, "clientId"), text);
                if (c == null) { c = new ChatItem(ChatItem.USER); add(c); }
                c.id = id;
                if (id != null) mById.put(id, c);
                c.status = "completed";
                c.text.setLength(0);
                c.text.append(text);
                if (!files.isEmpty() || c.files == null) c.files = files;
                mActivity.refreshHeader();
                break;
            }
            case "agentMessage": {
                String ph = str(it, "phase");
                c = id == null ? null : mById.get(id);
                if (c == null) {
                    c = new ChatItem(ChatItem.ASSISTANT);
                    c.id = id;
                    c.phase = ph;
                    if (id != null) mById.put(id, c);
                    place(c);
                } else if (ph != null && !ph.equals(c.phase)) {
                    c.phase = ph;
                    if (c.candidate && "commentary".equals(ph)) {
                        ChatItem g = openGroup();
                        demoteCandidates(g);
                    } else if (c.candidate && "final_answer".equals(ph)) {
                        // A declared answer stays where it is; work after it starts a new group.
                        closeSegment();
                    }
                }
                String t = str(it, "text");
                if (t != null && (phase != 1 || c.text.length() == 0)) { c.text.setLength(0); c.text.append(t); }
                c.status = phase == 1 ? "inProgress" : "completed";
                if (phase != 1) findFiles(c);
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
                c.title = Ui.command(str(it, "command"));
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
            case "imageGeneration": {
                c = ensure(ChatItem.IMAGE, id);
                String st = str(it, "status");
                c.status = st != null ? st : phase == 1 ? "inProgress" : "completed";
                c.title = str(it, "revisedPrompt");
                String saved = str(it, "savedPath");
                if (saved != null) c.path = saved;
                String data = str(it, "result");
                if (data != null && !data.isEmpty()) c.imageData = data;
                JSONObject fail = it.optJSONObject("failure");
                c.error = fail != null || "failed".equals(st);
                if (fail != null) c.text.setLength(0);
                if (fail != null) c.text.append(fail.optString("message", "Image generation failed"));
                break;
            }
            default: {
                c = ensure(ChatItem.TOOL, id);
                c.title = toolLabel(type, it);
                if ("imageView".equals(type)) c.path = str(it, "path");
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
            place(c);
        }
        return c;
    }

    /** The paths a finished assistant message names that exist, shown under it. */
    private void findFiles(ChatItem c) {
        String t = c.text.toString();
        if (t.equals(c.filesFor)) return;
        c.filesFor = t;
        c.files = Files.mentioned(t);
    }

    // ---------------------------------------------------------------- grouping

    private static boolean groupable(ChatItem c) {
        switch (c.kind) {
            case ChatItem.REASONING:
            case ChatItem.COMMAND:
            case ChatItem.FILES:
            case ChatItem.TOOL:
                return true;
            case ChatItem.ASSISTANT:
                return "commentary".equals(c.phase);
            default:
                return false;
        }
    }

    /** Puts a new row where it belongs: in the open group, or at the top level. */
    private void place(ChatItem c) {
        c.turnId = mSegTurn;
        if (groupable(c)) {
            ChatItem g = openGroup();
            demoteCandidates(g);
            attach(g, c);
        } else if (c.kind == ChatItem.ASSISTANT && !"final_answer".equals(c.phase)) {
            // Narration or the answer: we only know which once more work follows, or does not.
            c.candidate = true;
            mCandidates.add(c);
            add(c);
        } else {
            add(c);
        }
    }

    private void startTurn(String turnId) {
        closeSegment();
        mSegTurn = turnId;
        mTurnGroup = null;
        mTurnGroups = 0;
    }

    /** The turn ended: its last group stops, and takes the turn's duration if it is the only one. */
    void endTurn(String turnId, long durationMs) {
        if (turnId != null && mSegTurn != null && !turnId.equals(mSegTurn)) return;
        if (mTurnGroups == 1 && mTurnGroup != null && durationMs >= 0 && hasWork(mTurnGroup)) {
            mTurnGroup.durationMs = durationMs;
            dirty(mTurnGroup);
        }
        closeSegment();
        mSegTurn = null;
        mTurnGroup = null;
        mTurnGroups = 0;
    }

    /** A group with more than thinking in it: the turn's time is honestly its time. */
    private static boolean hasWork(ChatItem g) {
        for (ChatItem c : g.children) if (c.kind != ChatItem.REASONING) return true;
        return false;
    }

    private ChatItem openGroup() {
        if (mOpenGroup != null) return mOpenGroup;
        ChatItem g = new ChatItem(ChatItem.GROUP);
        g.turnId = mSegTurn;
        g.status = "inProgress";
        mOpenGroup = g;
        mTurnGroups++;
        mTurnGroup = g;
        int at = mCandidates.isEmpty() ? -1 : mItems.indexOf(mCandidates.get(0));
        if (at < 0) {
            insert(mItems.size(), g);
        } else {
            insert(at, g);
        }
        return g;
    }

    /** Messages that turned out to be narration between tool calls move into the group. */
    private void demoteCandidates(ChatItem g) {
        if (mCandidates.isEmpty()) return;
        for (ChatItem c : mCandidates) {
            c.candidate = false;
            int i = mItems.indexOf(c);
            if (i >= 0) {
                mItems.remove(i);
                if (!mBulk) mAdapter.notifyItemRemoved(i);
            }
            attach(g, c);
        }
        mCandidates.clear();
    }

    private void attach(ChatItem g, ChatItem c) {
        c.group = g;
        g.children.add(c);
        if (shows(g, c)) {
            int i = mItems.indexOf(g);
            if (i >= 0) {
                int at = i + 1 + rowsUnder(i);
                mItems.add(at, c);
                if (!mBulk) mAdapter.notifyItemInserted(at);
            }
        }
        dirty(g);
    }

    /** Ends the segment: the group stops taking rows, waiting messages stay where they are. */
    private void closeSegment() {
        ChatItem g = mOpenGroup;
        mOpenGroup = null;
        mCandidates.clear();
        if (g == null) return;
        if (g.running()) {
            g.status = "completed";
            if (g.durationMs < 0 && !mBulk) g.durationMs = System.currentTimeMillis() - g.startedAt;
        }
        dirty(g);
    }

    /** Whether a group's row is on screen: all of them in an open group, and the thinking in a closed
     *  one too with "Always show thinking". */
    private boolean shows(ChatItem g, ChatItem c) {
        return g.expanded || c.kind == ChatItem.REASONING && mActivity.showThinking();
    }

    /** How many of its rows are showing under the group at i. */
    private int rowsUnder(int i) {
        ChatItem g = mItems.get(i);
        int n = 0;
        while (i + 1 + n < mItems.size() && mItems.get(i + 1 + n).group == g) n++;
        return n;
    }

    /** Puts under a group the rows that belong there now. */
    private void relist(ChatItem g) {
        int i = mItems.indexOf(g);
        if (i < 0) return;
        int n = rowsUnder(i);
        mItems.subList(i + 1, i + 1 + n).clear();
        if (n > 0) mAdapter.notifyItemRangeRemoved(i + 1, n);
        List<ChatItem> show = new ArrayList<>();
        for (ChatItem c : g.children) if (shows(g, c)) show.add(c);
        mItems.addAll(i + 1, show);
        if (!show.isEmpty()) mAdapter.notifyItemRangeInserted(i + 1, show.size());
        mAdapter.notifyItemChanged(i);
    }

    /** "Always show thinking" was switched. */
    void thinkingChanged() {
        for (ChatItem c : new ArrayList<>(mItems)) if (c.kind == ChatItem.GROUP) relist(c);
    }

    /** Opens or closes a group. */
    void toggle(ChatItem g) {
        int i = mItems.indexOf(g);
        View head = i < 0 ? null : mLayout.findViewByPosition(i);
        int top = head == null ? 0 : head.getTop() - mList.getPaddingTop();
        g.expanded = !g.expanded;
        relist(g);
        // The line that was tapped stays under the finger; the list grows downwards from it.
        if (head != null) mLayout.scrollToPositionWithOffset(i, top);
        mActivity.updateEmpty();
    }
    /** Every row, those inside closed groups too, in order. */
    List<ChatItem> all() {
        List<ChatItem> out = new ArrayList<>(mItems.size());
        for (ChatItem c : mItems) {
            if (c.group != null) continue;
            out.add(c);
            if (c.kind == ChatItem.GROUP) out.addAll(c.children);
        }
        return out;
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

    /** Adds a top-level row at the end. Anything but narration or a warning ends the segment. */
    void add(ChatItem c) {
        if (!c.candidate && !"warning".equals(c.status)) closeSegment();
        insert(mItems.size(), c);
    }

    private void insert(int at, ChatItem c) {
        mItems.add(at, c);
        if (mBulk) return;
        boolean bottom = atBottom();
        mAdapter.notifyItemInserted(at);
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
        if (c.group != null) mDirty.add(c.group); // its summary line follows what it does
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
        mSegTurn = null;
        mOpenGroup = null;
        mCandidates.clear();
        mTurnGroup = null;
        mTurnGroups = 0;
    }

    /** Drops a row and every reference to it, so a later event with its id makes a new one. */
    void remove(ChatItem c) {
        if (c.id != null && mById.get(c.id) == c) mById.remove(c.id);
        mDirty.remove(c);
        mCandidates.remove(c);
        if (c == mPlanItem) { mPlanItem = null; mPlanTurn = null; }
        int i = mItems.indexOf(c);
        if (i >= 0) {
            mItems.remove(i);
            if (!mBulk) mAdapter.notifyItemRemoved(i);
        }
        ChatItem g = c.group;
        if (g != null) {
            g.children.remove(c);
            c.group = null;
            if (g.children.isEmpty()) {
                if (g == mOpenGroup) mOpenGroup = null;
                if (g == mTurnGroup) { mTurnGroup = null; mTurnGroups--; }
                remove(g);
            } else {
                dirty(g);
            }
        }
        mActivity.updateEmpty();
    }
}
