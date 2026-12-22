package com.termux.app.codex;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours and small view factories. Dark, quiet, monochrome: the content is the colour. */
final class Ui {
    static final int BG = 0xFF0F0F0F;
    static final int SURFACE = 0xFF181818;
    static final int SURFACE2 = 0xFF242424;
    static final int BORDER = 0xFF2C2C2C;
    static final int TEXT = 0xFFECECEC;
    static final int MUTED = 0xFF9A9A9A;
    static final int FAINT = 0xFF626262;
    static final int ACCENT = 0xFFFFFFFF;
    static final int GREEN = 0xFF4CC38A;
    static final int RED = 0xFFF0645A;
    static final int AMBER = 0xFFE5B454;
    static final int CODE_BG = 0xFF151515;
    static final int RIPPLE = 0x33FFFFFF;

    static final Typeface MONO = Typeface.MONOSPACE;

    /** Lays a window out behind the system's bars. What must not be under them is moved in by an
     *  insets listener on its content. */
    static void underBars(android.view.Window w) {
        w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 28) {
            // Or a phone with a camera hole keeps the window below it.
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        // Android 11 leaves a dialog the margin its theme's own background had.
        w.getDecorView().setPadding(0, 0, 0, 0);
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable round(Context c, int fill, float radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0) d.setStroke(dp(c, 1), strokeColor);
        return d;
    }

    static RippleDrawable ripple(Context c, int fill, float radiusDp, int strokeColor) {
        GradientDrawable shape = round(c, fill, radiusDp, strokeColor);
        GradientDrawable mask = round(c, 0xFFFFFFFF, radiusDp, 0);
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), shape, mask);
    }

    static TextView text(Context c, float sp, int color) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.18f);
        return t;
    }

    static TextView mono(Context c, float sp, int color) {
        TextView t = text(c, sp, color);
        t.setTypeface(MONO);
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    /** A pill-shaped tappable label. */
    static TextView chip(Context c, String label) {
        TextView t = text(c, 13, MUTED);
        t.setText(label);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(c, 11), dp(c, 6), dp(c, 11), dp(c, 6));
        t.setBackground(ripple(c, SURFACE, 14, BORDER));
        return t;
    }

    static TextView button(Context c, String label, boolean primary) {
        TextView t = text(c, 14, primary ? 0xFF000000 : TEXT);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        t.setBackground(ripple(c, primary ? ACCENT : SURFACE2, 10, primary ? 0 : BORDER));
        return t;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    static void margins(View v, int l, int t, int r, int b) {
        if (v.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
            ((android.view.ViewGroup.MarginLayoutParams) v.getLayoutParams()).setMargins(l, t, r, b);
        }
    }

    static String duration(long ms) {
        if (ms < 0) return "";
        long s = ms / 1000;
        if (s < 1) return String.format(java.util.Locale.US, "%.1fs", ms / 1000.0);
        if (s < 60) return s + "s";
        return (s / 60) + "m " + (s % 60) + "s";
    }

    private static final java.util.regex.Pattern SHELL = java.util.regex.Pattern.compile("^\\S*/(?:ba|da|z)?sh -l?c (?=\\S)");

    /** A command as it was meant: Codex reports the shell it went through, with the whole quoted
     *  after it ("/data/.../bash -lc 'ls -la'"), which on a phone is all there is room for. */
    static String command(String s) {
        if (s == null) return null;
        java.util.regex.Matcher m = SHELL.matcher(s);
        if (!m.find()) return s;
        StringBuilder out = new StringBuilder();
        char in = 0;
        for (int i = m.end(); i < s.length(); i++) {
            char c = s.charAt(i);
            if (in == '\'') {
                if (c == '\'') in = 0; else out.append(c);
            } else if (c == '\\' && i + 1 < s.length() && (in == 0 || "\\\"$`".indexOf(s.charAt(i + 1)) >= 0)) {
                out.append(s.charAt(++i));
            } else if (in == '"') {
                if (c == '"') in = 0; else out.append(c);
            } else if (c == '\'' || c == '"') {
                in = c;
            } else if (Character.isWhitespace(c)) {
                return s; // more than the one word: not what we thought it was
            } else {
                out.append(c);
            }
        }
        return in == 0 && out.length() > 0 ? out.toString() : s;
    }

    /** A thought's or a message's line as plain text, for places that draw no markdown. */
    static String plain(String s) { return s.replaceAll("^\\s*[-*] ", "").replace("*", "").replace("`", "").trim(); }

    static String shortPath(String path) {
        if (path == null) return "";
        String home = CodexOverlay.home();
        if (path.equals(home)) return "~";
        if (path.startsWith(home + "/")) return "~" + path.substring(home.length());
        return path;
    }
}
