package com.termux.app.codex;

import android.app.Dialog;
import android.graphics.Typeface;
import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.termux.app.codex.Json.message;
import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;
import static com.termux.app.codex.Sheets.field;
import static com.termux.app.codex.Sheets.panel;
import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetRow;

/** The side drawer: chats or terminal sessions to match the tab, usage, and Settings, Log, Restart. */
final class ChatDrawer {

    private final CodexChatActivity mActivity;
    private final CodexClient mClient = CodexClient.get();
    private LinearLayout mThreadList, mSessionList;
    private View mDrawerChatItems, mDrawerTermItems;
    private TextView mDrawerListLabel, mUsage;
    private EditText mSearch;
    private int mListSeq;               // a reply to an older list or search request is dropped
    private final Runnable mSearchNow = this::loadThreads;
    final View mView;

    ChatDrawer(CodexChatActivity activity) {
        mActivity = activity;
        mView = buildDrawer();
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    private View buildDrawer() {
        LinearLayout d = Ui.column(mActivity);
        d.setBackgroundColor(Ui.SURFACE);
        d.setClickable(true);
        TextView head = Ui.text(mActivity, 20, Ui.TEXT);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setText(CodexChatActivity.APP_NAME);
        head.setPadding(dp(16), dp(18), dp(16), dp(10));
        d.addView(head);
        // The same drawer serves both tabs: chats in the chat tab, terminal sessions in the other.
        LinearLayout chatItems = Ui.column(mActivity);
        chatItems.addView(drawerItem("New chat", v -> { mActivity.mDrawer.closeDrawer(Gravity.START); mActivity.newChat(); }));
        chatItems.addView(drawerItem("Terminal", v -> mActivity.showTab(true, true)));
        mDrawerChatItems = chatItems;
        d.addView(chatItems);
        LinearLayout termItems = Ui.column(mActivity);
        termItems.addView(drawerItem("New terminal", v -> { mActivity.mDrawer.closeDrawer(Gravity.START); mActivity.newTerminalSession(); }));
        termItems.addView(drawerItem("Chat", v -> mActivity.showTab(false, true)));
        mDrawerTermItems = termItems;
        d.addView(termItems);
        d.addView(Sheets.divider(mActivity));
        mDrawerListLabel = Ui.text(mActivity, 12, Ui.FAINT);
        mDrawerListLabel.setText("CHATS");
        mDrawerListLabel.setLetterSpacing(0.08f);
        mDrawerListLabel.setPadding(dp(16), dp(12), dp(16), dp(6));
        d.addView(mDrawerListLabel);
        mSearch = field(mActivity, "Search chats", false);
        mSearch.setTextSize(14);
        mSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                mActivity.mMain.removeCallbacks(mSearchNow);
                mActivity.mMain.postDelayed(mSearchNow, 350);
            }
        });
        mSearch.setOnEditorActionListener((v, action, ev) -> {
            mActivity.mMain.removeCallbacks(mSearchNow);
            loadThreads();
            return false;
        });
        d.addView(mSearch, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(mSearch, dp(12), 0, dp(12), dp(6));
        ScrollView scroll = new ScrollView(mActivity);
        LinearLayout lists = Ui.column(mActivity);
        mThreadList = Ui.column(mActivity);
        mSessionList = Ui.column(mActivity);
        lists.addView(mThreadList);
        lists.addView(mSessionList);
        scroll.addView(lists);
        d.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        d.addView(Sheets.divider(mActivity));
        mUsage = Ui.text(mActivity, 12, Ui.MUTED);
        mUsage.setPadding(dp(16), dp(10), dp(16), dp(4));
        d.addView(mUsage);
        // Equal widths so a large font can't push a button off the edge, and the navigation bar's
        // height under it when the window draws behind it.
        final LinearLayout row = Ui.row(mActivity);
        row.setPadding(dp(12), dp(6), dp(12), dp(16));
        row.addView(smallAction("Settings", v -> mActivity.openSettings()));
        row.addView(smallAction("Log", v -> showLog()));
        row.addView(smallAction("Restart", v -> mActivity.restartCodex()));
        d.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setOnApplyWindowInsetsListener((v, insets) -> {
            row.setPadding(dp(12), dp(6), dp(12), dp(16) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        return d;
    }

    /** Shows the drawer's chat half or terminal half to match the tab. */
    void styleDrawer() {
        if (mDrawerChatItems == null) return;
        mDrawerChatItems.setVisibility(mActivity.mTerminalTab ? View.GONE : View.VISIBLE);
        mDrawerTermItems.setVisibility(mActivity.mTerminalTab ? View.VISIBLE : View.GONE);
        mThreadList.setVisibility(mActivity.mTerminalTab ? View.GONE : View.VISIBLE);
        mSearch.setVisibility(mActivity.mTerminalTab ? View.GONE : View.VISIBLE);
        mSessionList.setVisibility(mActivity.mTerminalTab ? View.VISIBLE : View.GONE);
        mDrawerListLabel.setText(mActivity.mTerminalTab ? "TERMINALS" : "CHATS");
        if (mActivity.mTerminalTab) renderSessions();
    }

    /** The recent chats, or the ones matching the search field (titles and what was said). */
    void loadThreads() {
        final String q = mSearch.getText().toString().trim();
        final int seq = ++mListSeq;
        JSONObject p = obj("sortKey", "updated_at");
        if (!q.isEmpty()) put(p, "searchTerm", q);
        put(p, "limit", q.isEmpty() ? 50 : 30);
        mClient.request(q.isEmpty() ? "thread/list" : "thread/search", p, (r, e) -> {
            if (seq != mListSeq) return;
            mThreadList.removeAllViews();
            JSONArray data = r == null ? null : r.optJSONArray("data");
            if (data == null || data.length() == 0) {
                TextView t = Ui.text(mActivity, 13, Ui.FAINT);
                t.setText(r == null ? (e == null ? "Codex is not running" : message(e)) : q.isEmpty() ? "No chats yet" : "No chats match");
                t.setPadding(dp(16), dp(8), dp(16), dp(8));
                mThreadList.addView(t);
                return;
            }
            for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                if (q.isEmpty()) mThreadList.addView(threadRow(o, null));
                else if (o.optJSONObject("thread") != null) mThreadList.addView(threadRow(o.optJSONObject("thread"), str(o, "snippet")));
            }
        });
    }

    /** Fills the search field (the drawer is opening) and puts the keyboard on it if empty. */
    void openSearch(String q) {
        mSearch.setText(q);
        mSearch.setSelection(mSearch.length());
        if (!q.isEmpty()) return;
        mSearch.requestFocus();
        // After the drawer has opened: while it moves, the activity hides the keyboard.
        mActivity.mMain.postDelayed(() -> {
            InputMethodManager im = (InputMethodManager) mActivity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(mSearch, InputMethodManager.SHOW_IMPLICIT);
        }, 400);
    }

    private View threadRow(JSONObject t, String snippet) {
        final String id = t.optString("id");
        LinearLayout row = Ui.column(mActivity);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        row.setBackground(Ui.ripple(mActivity, id.equals(mActivity.mThreadId) ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
        TextView title = Ui.text(mActivity, 14, Ui.TEXT);
        String name = str(t, "name");
        if (name == null || name.isEmpty()) name = str(t, "preview");
        if (name == null || name.trim().isEmpty()) name = "Untitled chat";
        title.setText(name.trim().replace('\n', ' '));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = Ui.text(mActivity, 12, Ui.FAINT);
        long ts = t.optLong("updatedAt", t.optLong("createdAt", 0));
        if (ts > 0 && ts < 100_000_000_000L) ts *= 1000;
        String when = ts > 0 ? relative(ts) : "";
        String cwd = Ui.shortPath(str(t, "cwd"));
        sub.setText(when + (cwd.isEmpty() ? "" : "  ·  " + cwd));
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.START);
        row.addView(title);
        if (snippet != null && !snippet.trim().isEmpty()) {
            TextView s = Ui.text(mActivity, 12, Ui.MUTED);
            s.setText(snippet.trim().replace('\n', ' '));
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(s);
            Ui.margins(s, 0, dp(3), 0, 0);
        }
        row.addView(sub);
        Ui.margins(sub, 0, dp(3), 0, 0);
        row.setOnClickListener(v -> {
            mActivity.mDrawer.closeDrawer(Gravity.START);
            mActivity.resume(id);
        });
        return row;
    }

    void renderSessions() {
        if (mSessionList == null) return;
        mSessionList.removeAllViews();
        int n = mActivity.terminalSessionCount();
        int cur = mActivity.terminalCurrentSession();
        if (n == 0) {
            TextView t = Ui.text(mActivity, 14, Ui.FAINT);
            t.setText("No terminals running.");
            t.setPadding(dp(16), dp(10), dp(16), dp(10));
            mSessionList.addView(t);
            return;
        }
        for (int i = 0; i < n; i++) {
            final int which = i;
            LinearLayout row = Ui.row(mActivity);
            row.setPadding(dp(16), dp(10), dp(6), dp(10));
            row.setBackground(Ui.ripple(mActivity, i == cur ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
            LinearLayout col = Ui.column(mActivity);
            TextView t = Ui.text(mActivity, 15, Ui.TEXT);
            t.setText(mActivity.terminalSessionLabel(i));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            if (i == cur) t.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(t);
            String detail = mActivity.terminalSessionDetail(i);
            if (detail != null && !detail.isEmpty()) {
                TextView h = Ui.mono(mActivity, 12, Ui.MUTED);
                h.setText(detail);
                h.setSingleLine(true);
                h.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(h);
                Ui.margins(h, 0, dp(2), 0, 0);
            }
            row.addView(col, Ui.weight());
            TextView more = Ui.text(mActivity, 18, Ui.MUTED);
            more.setText("⋯");
            more.setGravity(Gravity.CENTER);
            more.setContentDescription("Terminal options");
            more.setBackground(Ui.ripple(mActivity, i == cur ? Ui.SURFACE2 : Ui.SURFACE, 16, 0));
            more.setOnClickListener(v -> sessionActions(which));
            row.addView(more, new LinearLayout.LayoutParams(dp(36), dp(36)));
            row.setOnClickListener(v -> { mActivity.switchTerminalSession(which); mActivity.mDrawer.closeDrawer(Gravity.START); });
            row.setOnLongClickListener(v -> { sessionActions(which); return true; });
            mSessionList.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void sessionActions(final int i) {
        LinearLayout root = sheetBody(mActivity, mActivity.terminalSessionLabel(i), null);
        final Dialog d = sheet(root);
        sheetRow(root, "Rename", null, false, false, v -> {
            d.dismiss();
            final EditText name = field(mActivity, "Name", false);
            name.setText(mActivity.terminalSessionLabel(i));
            name.selectAll();
            Dialog p = panel(mActivity, "Rename terminal", null, name, "Rename", () -> {
                mActivity.renameTerminalSession(i, name.getText().toString().trim());
                renderSessions();
            }, null, null);
            // The field's keyboard would otherwise stay up over the drawer.
            p.setOnDismissListener(x -> mActivity.mMain.post(mActivity::hideKeyboard));
            p.show();
        });
        sheetRow(root, "Close", "Ends whatever is running in it", false, true, v -> {
            d.dismiss();
            mActivity.closeTerminalSession(i);
        });
        d.show();
    }

    void showUsage(JSONObject rateLimits, boolean used) {
        if (rateLimits == null) { mUsage.setText(""); return; }
        StringBuilder sb = new StringBuilder();
        appendWindow(sb, rateLimits.optJSONObject("primary"), used);
        appendWindow(sb, rateLimits.optJSONObject("secondary"), used);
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

    private void showLog() {
        String log = mClient.getLog();
        if (log.length() > 40_000) log = log.substring(log.length() - 40_000);
        final String text = log.isEmpty() ? "(empty)" : log;
        TextView t = Ui.mono(mActivity, 11, Ui.MUTED);
        t.setText(text);
        t.setTextIsSelectable(true);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        final ScrollView s = new ScrollView(mActivity);
        s.setBackground(Ui.round(mActivity, Ui.CODE_BG, 10, Ui.BORDER));
        s.addView(t);
        s.post(() -> s.fullScroll(View.FOCUS_DOWN));
        s.setLayoutParams(Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
            (int) (mActivity.getResources().getDisplayMetrics().heightPixels * 0.55f)));
        panel(mActivity, "Codex log", null, s, "Close", () -> {}, "Copy", () -> mActivity.copy(text)).show();
    }

    private View drawerItem(String label, View.OnClickListener l) {
        TextView t = Ui.text(mActivity, 15, Ui.TEXT);
        t.setText(label);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(Ui.ripple(mActivity, Ui.SURFACE, 0, 0));
        t.setOnClickListener(l);
        return t;
    }

    private View smallAction(String label, View.OnClickListener l) {
        TextView t = Ui.chip(mActivity, label);
        t.setGravity(Gravity.CENTER);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }
}
