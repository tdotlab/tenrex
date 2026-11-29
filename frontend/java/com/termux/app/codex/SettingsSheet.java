package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetRow;
import static com.termux.app.codex.Sheets.sheetSection;

/** The Settings sheet opened from the drawer. */
final class SettingsSheet {

    private final CodexChatActivity mActivity;
    private final SharedPreferences mPrefs;

    SettingsSheet(CodexChatActivity activity, SharedPreferences prefs) {
        mActivity = activity;
        mPrefs = prefs;
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** The small switches most people will never look for. */
    void open() {
        LinearLayout root = sheetBody(mActivity, null, null);
        final Dialog d = sheet(root);
        LinearLayout head = Ui.row(mActivity);
        head.setPadding(dp(20), dp(2), dp(14), dp(6));
        TextView title = Ui.text(mActivity, 17, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Settings");
        TextView done = Ui.button(mActivity, "Done", true);
        done.setOnClickListener(v -> d.dismiss());
        head.addView(title, Ui.weight());
        head.addView(done);
        root.addView(head, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout list = Ui.column(mActivity);
        MaxHeightScroll scroll = new MaxHeightScroll(mActivity);
        scroll.max = (int) (mActivity.getResources().getDisplayMetrics().heightPixels * 0.8f) - dp(80);
        scroll.addView(list);
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            sheetSection(list, "DISPLAY");
            boolean used = mActivity.showUsed();
            settingRow(list, "Usage and context", used ? "Shows how much is used" : "Shows how much is left", used ? "used" : "left", v -> {
                mPrefs.edit().putBoolean("usageUsed", !mActivity.showUsed()).apply();
                mActivity.refreshUsage();
                mActivity.refreshHeader();
                render[0].run();
            });
            boolean full = mActivity.fullLabels();
            settingRow(list, "Labels", full ? "gpt-6-luna · medium, full folder path" : "Luna · Med, folder name only", full ? "full" : "short", v -> {
                mPrefs.edit().putBoolean("fullLabels", !mActivity.fullLabels()).apply();
                mActivity.refreshChips();
                render[0].run();
            });
            sheetSection(list, "TERMINAL");
            boolean keys = mActivity.terminalExtraKeysShown();
            settingRow(list, "Extra keys", "The ESC, CTRL, arrows row above the keyboard", keys ? "on" : "off", v -> {
                mActivity.setTerminalExtraKeysShown(!mActivity.terminalExtraKeysShown());
                render[0].run();
            });
            settingRow(list, "Terminal settings", "Font, bell, keyboard and other terminal options", "›", v -> {
                d.dismiss();
                mActivity.openTerminalSettings();
            });
            sheetSection(list, "ACCOUNT");
            sheetRow(list, "Sign out", "Removes the saved Codex login from this app", false, true, v -> { d.dismiss(); mActivity.mSignIn.signOut(); });
            TextView ver = Ui.text(mActivity, 12, Ui.FAINT);
            ver.setText(CodexChatActivity.APP_NAME + " " + mActivity.versionName());
            ver.setPadding(dp(20), dp(16), dp(20), dp(4));
            list.addView(ver);
        };
        render[0].run();
        d.show();
    }

    private void settingRow(LinearLayout parent, String label, String hint, String value, View.OnClickListener l) {
        LinearLayout row = Ui.row(mActivity);
        row.setPadding(dp(20), dp(11), dp(20), dp(11));
        row.setBackground(Ui.ripple(mActivity, Ui.SURFACE, 0, 0));
        LinearLayout col = Ui.column(mActivity);
        TextView t = Ui.text(mActivity, 15, Ui.TEXT);
        t.setText(label);
        col.addView(t);
        if (hint != null) {
            TextView h = Ui.text(mActivity, 12, Ui.MUTED);
            h.setText(hint);
            col.addView(h);
            Ui.margins(h, 0, dp(3), 0, 0);
        }
        row.addView(col, Ui.weight());
        TextView v = Ui.text(mActivity, 14, Ui.TEXT);
        v.setText(value);
        v.setPadding(dp(10), dp(4), dp(10), dp(4));
        if (!"›".equals(value)) v.setBackground(Ui.round(mActivity, Ui.SURFACE2, 12, 0));
        row.addView(v);
        Ui.margins(v, dp(12), 0, 0, 0);
        row.setOnClickListener(l);
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
