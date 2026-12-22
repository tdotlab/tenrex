package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.termux.app.codex.Sheets.field;
import static com.termux.app.codex.Sheets.panel;
import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetSection;

/** The folder new turns run in: its chip label, the folder browser and the recent list. */
final class WorkingFolder {

    private static final int FOLDER_CHIP_MAX = 14;

    private final CodexChatActivity mActivity;
    private final SharedPreferences mPrefs;
    String mCwd;
    boolean mCwdDirty; // changed under an open chat; the next turn has to say so

    WorkingFolder(CodexChatActivity activity, SharedPreferences prefs) {
        mActivity = activity;
        mPrefs = prefs;
        mCwd = prefs.getString("cwd", CodexOverlay.home());
        if (!new File(mCwd).isDirectory()) mCwd = CodexOverlay.home();
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** The folder's own name, cut to fit the chip; "~" for home. */
    String folderLabel() {
        String p = Ui.shortPath(mCwd);
        if (mActivity.fullLabels()) return p;
        String name = p.equals("~") || p.equals("/") ? p : new File(mCwd).getName();
        return name.length() <= FOLDER_CHIP_MAX ? name : name.substring(0, FOLDER_CHIP_MAX - 1) + "…";
    }

    void pickFolder() {
        File start = new File(mCwd);
        if (!start.isDirectory()) start = new File(CodexOverlay.home());
        final File[] cur = {start};
        LinearLayout root = sheetBody(mActivity, "Working folder", null);
        final TextView path = Ui.mono(mActivity, 13, Ui.MUTED);
        path.setPadding(dp(20), 0, dp(20), dp(10));
        root.addView(path);
        root.addView(Sheets.divider(mActivity));
        final LinearLayout list = Ui.column(mActivity);
        final ScrollView scroll = new ScrollView(mActivity);
        scroll.addView(list);
        int h = Math.min(dp(380), (int) (mActivity.getResources().getDisplayMetrics().heightPixels * 0.5f));
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, h));
        root.addView(Sheets.divider(mActivity));
        LinearLayout actions = Ui.row(mActivity);
        actions.setPadding(dp(16), dp(12), dp(16), dp(4));
        TextView home = Ui.button(mActivity, "Home", false);
        TextView make = Ui.button(mActivity, "New folder", false);
        TextView use = Ui.button(mActivity, "Use this folder", true);
        actions.addView(home);
        actions.addView(make);
        Ui.margins(make, dp(8), 0, 0, 0);
        actions.addView(new View(mActivity), new LinearLayout.LayoutParams(0, 1, 1f));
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
                TextView t = Ui.text(mActivity, 14, Ui.FAINT);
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
            final EditText name = field(mActivity, "Folder name", false);
            panel(mActivity, "New folder in " + Ui.shortPath(cur[0].getAbsolutePath()), null, name, "Create", () -> {
                String n = name.getText().toString().trim();
                if (n.isEmpty() || n.contains("/")) { mActivity.toast("Not a folder name"); return; }
                File f = new File(cur[0], n);
                if (!f.isDirectory() && !f.mkdirs()) { mActivity.toast("Could not create " + n); return; }
                cur[0] = f;
                render[0].run();
            }, null, null).show();
        });
        use.setOnClickListener(v -> { setCwd(cur[0].getAbsolutePath()); d.dismiss(); });
        render[0].run();
        d.show();
    }

    private void folderRow(LinearLayout parent, String label, boolean dim, View.OnClickListener l) {
        TextView t = Ui.mono(mActivity, 14, dim ? Ui.MUTED : Ui.TEXT);
        t.setText(label);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.setPadding(dp(20), dp(12), dp(20), dp(12));
        t.setBackground(Ui.ripple(mActivity, Ui.SURFACE, 0, 0));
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

    void setCwd(String path) {
        if (path.startsWith("~")) path = CodexOverlay.home() + path.substring(1);
        File f = new File(path);
        if (!f.isDirectory()) { mActivity.toast("No such folder: " + path); return; }
        rememberFolder(mCwd);
        mCwd = f.getAbsolutePath();
        rememberFolder(mCwd);
        mCwdDirty = mActivity.mThreadId != null || mActivity.mChat.starting != null;
        mPrefs.edit().putString("cwd", mCwd).apply();
        mActivity.refreshChips();
    }
}
