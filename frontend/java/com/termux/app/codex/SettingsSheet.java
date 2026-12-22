package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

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
            boolean thinking = mActivity.showThinking();
            settingRow(list, "Always show thinking", "Codex's thoughts stay in the chat when its work folds away", thinking ? "on" : "off", v -> {
                mPrefs.edit().putBoolean("showThinking", !mActivity.showThinking()).apply();
                mActivity.mTranscript.thinkingChanged();
                render[0].run();
            });
            sheetSection(list, "TERMINAL");
            final TerminalTab term = mActivity.mTerminal;
            textSizeRow(list, term);
            boolean keys = term.keysShown();
            settingRow(list, "Extra keys", "The ESC, CTRL, arrows row above the keyboard", keys ? "on" : "off", v -> {
                term.showKeys(!term.keysShown());
                render[0].run();
            });
            boolean lit = term.screenOn();
            settingRow(list, "Keep the screen on", "While the terminal is showing", lit ? "on" : "off", v -> {
                term.setScreenOn(!term.screenOn());
                render[0].run();
            });
            settingRow(list, "Phone storage", "Downloads, pictures and the rest as folders in ~/storage, for Codex too", "›", v -> {
                d.dismiss();
                term.storage();
            });
            sheetSection(list, "SSH");
            sshRow(list, render[0]);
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

    // ------------------------------------------------------------------ SSH server

    static final int SSH_PORT = 8023; // also in etc/ssh/sshd_config.d/cdxlab.conf

    /** The running sshd's pid from its pid file, or 0. Android kills sshd without a word, and its
     *  pid can go to another of our processes: Codex, say, which the switch would then stop. */
    static int sshdPid() {
        String t = CodexOverlay.readText(new File(CodexOverlay.prefix() + "/var/run/sshd.pid"));
        try {
            int pid = Integer.parseInt(t.trim());
            String name = CodexOverlay.readText(new File("/proc/" + pid + "/comm"));
            return "sshd".equals(name) ? pid : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private void sshRow(LinearLayout list, Runnable render) {
        if (!new File(CodexOverlay.sshdPath()).canExecute()) {
            boolean coming = CodexOverlay.packages().length > 0;
            settingRow(list, "SSH server", coming ? "Being installed; open Settings again in a minute"
                : "Not installed. In the terminal: pkg upgrade, then pkg install openssh", coming ? "…" : "off", null);
            return;
        }
        final int pid = sshdPid();
        String hint = pid != 0
            ? "ssh -p " + SSH_PORT + " " + userName() + "@" + wifiAddress()
            : "Port " + SSH_PORT + ". Log in with a key in ~/.ssh/authorized_keys, or set a password with passwd in the terminal";
        settingRow(list, "SSH server", hint, pid != 0 ? "on" : "off", v -> {
            v.setEnabled(false);
            final android.content.Context app = mActivity.getApplicationContext();
            new Thread(() -> {
                if (pid != 0) {
                    try { android.system.Os.kill(pid, android.system.OsConstants.SIGTERM); } catch (Exception ignored) {}
                } else {
                    try {
                        ProcessBuilder pb = new ProcessBuilder(CodexOverlay.sshdPath())
                            .directory(new File(CodexOverlay.home())).redirectErrorStream(true);
                        pb.environment().clear();
                        pb.environment().putAll(CodexOverlay.environment(app));
                        Process p = pb.start();
                        p.getOutputStream().close();
                        String out = readAll(p.getInputStream());
                        if (p.waitFor() != 0 && !out.isEmpty()) mActivity.mMain.post(() -> mActivity.toast("sshd: " + out));
                    } catch (Exception e) {
                        final String m = String.valueOf(e.getMessage());
                        mActivity.mMain.post(() -> mActivity.toast("Could not start sshd: " + m));
                    }
                }
                // sshd writes its pid file after it forks; give it a moment either way.
                try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                Status.changed();
                mActivity.mMain.post(render);
            }, "cdxlab-sshd").start();
        });
    }

    private static String readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8").trim();
    }

    private static String userName() {
        // Android names app users u<user>_a<app> (getpwuid is not public API). Termux's sshd
        // takes any name, so this only makes the hint look like the real one.
        int uid = android.os.Process.myUid();
        int app = uid % 100000;
        return app >= 10000 ? "u" + (uid / 100000) + "_a" + (app - 10000) : "user";
    }

    /** The first site-local IPv4 address (Wi-Fi, usually), or a placeholder. */
    private static String wifiAddress() {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "<phone-ip>";
    }

    /** The terminal's text size, with a button each way. */
    private void textSizeRow(LinearLayout list, final TerminalTab term) {
        LinearLayout row = Ui.row(mActivity);
        row.setPadding(dp(20), dp(8), dp(20), dp(8));
        LinearLayout col = Ui.column(mActivity);
        TextView t = Ui.text(mActivity, 15, Ui.TEXT);
        t.setText("Text size");
        final TextView h = Ui.text(mActivity, 12, Ui.MUTED);
        h.setText(term.textSize() + " · pinching the terminal does the same");
        col.addView(t);
        col.addView(h);
        Ui.margins(h, 0, dp(3), 0, 0);
        row.addView(col, Ui.weight());
        for (final boolean larger : new boolean[]{false, true}) {
            TextView b = Ui.text(mActivity, 18, Ui.TEXT);
            b.setText(larger ? "+" : "−");
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(larger ? "Larger text" : "Smaller text");
            b.setBackground(Ui.ripple(mActivity, Ui.SURFACE2, 12, 0));
            b.setOnClickListener(v -> {
                term.stepText(larger);
                h.setText(term.textSize() + " · pinching the terminal does the same");
            });
            row.addView(b, new LinearLayout.LayoutParams(dp(40), dp(36)));
            Ui.margins(b, dp(8), 0, 0, 0);
        }
        list.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        if (l != null) row.setOnClickListener(l);
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
