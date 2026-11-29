package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetRow;
import static com.termux.app.codex.Sheets.sheetSection;

/** Which model and reasoning level the next turn uses: the labels for it and the sheet that changes it. */
final class ModelChoice {

    private final CodexChatActivity mActivity;
    private final SharedPreferences mPrefs;
    private final CodexClient mClient = CodexClient.get();

    private JSONArray mModels = new JSONArray();
    String mModel, mEffort;             // user overrides, null = config default
    String mServerModel, mServerEffort; // what the server reports for the open chat

    ModelChoice(CodexChatActivity activity, SharedPreferences prefs) {
        mActivity = activity;
        mPrefs = prefs;
        mModel = prefs.getString("model", null);
        mEffort = prefs.getString("effort", null);
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    void loadModels(Runnable then) {
        mClient.request("model/list", obj("limit", 100), (r, e) -> {
            if (r != null) {
                JSONArray data = r.optJSONArray("data");
                JSONArray keep = new JSONArray();
                for (int i = 0; data != null && i < data.length(); i++) {
                    JSONObject m = data.optJSONObject(i);
                    if (m != null && !m.optBoolean("hidden")) keep.put(m);
                }
                mModels = keep;
                mActivity.refreshChips();
            }
            if (then != null) then.run();
        });
    }

    void pickModel() {
        if (mModels.length() == 0) {
            loadModels(() -> { if (mModels.length() > 0) pickModel(); else mActivity.toast("No models available yet"); });
            return;
        }
        // Nothing in here closes the sheet except Done, Back and a tap above it. The model list
        // scrolls inside a bounded height so the reasoning row and Done always stay on screen.
        LinearLayout root = sheetBody(mActivity, null, null);
        final Dialog d = sheet(root);
        LinearLayout head = Ui.row(mActivity);
        head.setPadding(dp(20), dp(2), dp(14), dp(6));
        TextView title = Ui.text(mActivity, 17, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Model and reasoning");
        TextView done = Ui.button(mActivity, "Done", true);
        done.setOnClickListener(v -> d.dismiss());
        head.addView(title, Ui.weight());
        head.addView(done);
        root.addView(head, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout list = Ui.column(mActivity);
        MaxHeightScroll scroll = new MaxHeightScroll(mActivity);
        scroll.max = (int) (mActivity.getResources().getDisplayMetrics().heightPixels * 0.88f) - dp(230);
        scroll.addView(list);
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Sheets.divider(mActivity));
        LinearLayout reasoning = Ui.column(mActivity);
        root.addView(reasoning, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderModelSheet(list, reasoning);
        d.show();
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
        FlowLayout chips = new FlowLayout(mActivity, dp(8));
        chips.setPadding(dp(20), 0, dp(20), 0);
        effortChip(chips, "default", mEffort == null, v -> { setEffort(null); renderModelSheet(list, reasoning); });
        String hint = def == null ? null : "default is " + spelledEffort(def);
        for (final String[] e : efforts) {
            boolean sel = e[0].equals(mEffort);
            if (sel && e[1] != null) hint = e[1];
            effortChip(chips, spelledEffort(e[0]), sel, v -> { setEffort(e[0]); renderModelSheet(list, reasoning); });
        }
        reasoning.addView(chips, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView h = Ui.text(mActivity, 12, Ui.MUTED);
        h.setText(hint == null ? "" : hint);
        h.setMinLines(2); // one line or two, the sheet should not jump between levels
        h.setPadding(dp(20), dp(10), dp(20), dp(4));
        reasoning.addView(h);
    }

    private static String spelledEffort(String e) {
        return "xhigh".equals(e) ? "extra high" : e;
    }

    private void effortChip(ViewGroup parent, String label, boolean selected, View.OnClickListener l) {
        TextView c = Ui.text(mActivity, 14, selected ? 0xFF000000 : Ui.TEXT);
        c.setText(label);
        c.setSingleLine(true);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(14), dp(8), dp(14), dp(8));
        c.setBackground(Ui.ripple(mActivity, selected ? Ui.ACCENT : Ui.SURFACE2, 16, 0));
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
        mActivity.refreshChips();
    }

    private void setEffort(String e) {
        mEffort = e;
        if (e == null) mPrefs.edit().remove("effort").apply();
        else mPrefs.edit().putString("effort", e).apply();
        mActivity.refreshChips();
    }

    /** "Luna · Med", or the plain ids with the full-labels setting. Null before anything is known. */
    String modelLabel() {
        String m = mModel != null ? mModel : mServerModel;
        String e = mEffort != null ? mEffort : mServerEffort;
        if (m == null) return null;
        if (mActivity.fullLabels()) return e == null ? m : m + " · " + e;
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
}
