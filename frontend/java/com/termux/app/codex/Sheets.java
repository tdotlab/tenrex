package com.termux.app.codex;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Bottom sheets in the app's own colours, and the pieces that go in them. */
final class Sheets {

    /** A bottom sheet in the app's own colours, instead of the platform's gray alert boxes. */
    static Dialog sheet(View content) {
        Context ctx = content.getContext();
        Dialog d = new Dialog(ctx, android.R.style.Theme_Material_Dialog_NoActionBar);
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
            Ui.underBars(w);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return d;
    }

    static LinearLayout sheetBody(Context ctx, String title, String message) {
        LinearLayout c = Ui.column(ctx);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.SURFACE);
        float r = Ui.dp(ctx, 18);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        c.setBackground(bg);
        c.setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 12));
        View grip = new View(ctx);
        grip.setBackground(Ui.round(ctx, Ui.FAINT, 2, 0));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(ctx, 36), Ui.dp(ctx, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = Ui.dp(ctx, 8);
        c.addView(grip, gl);
        if (title != null) {
            TextView t = Ui.text(ctx, 17, Ui.TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setText(title);
            t.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 6), Ui.dp(ctx, 20), message == null ? Ui.dp(ctx, 10) : Ui.dp(ctx, 6));
            c.addView(t);
        }
        if (message != null) {
            TextView m = Ui.text(ctx, 14, Ui.MUTED);
            m.setText(message);
            m.setLineSpacing(0, 1.25f);
            m.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 12));
            c.addView(m);
        }
        return c;
    }

    static void sheetSection(LinearLayout parent, String label) {
        Context ctx = parent.getContext();
        TextView t = Ui.text(ctx, 11, Ui.FAINT);
        t.setText(label);
        t.setLetterSpacing(0.1f);
        t.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 14), Ui.dp(ctx, 20), Ui.dp(ctx, 6));
        parent.addView(t);
    }

    static void sheetRow(LinearLayout parent, String label, String hint, boolean selected, boolean warn, View.OnClickListener l) {
        Context ctx = parent.getContext();
        LinearLayout row = Ui.row(ctx);
        row.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 11), Ui.dp(ctx, 16), Ui.dp(ctx, 11));
        row.setBackground(Ui.ripple(ctx, selected ? Ui.SURFACE2 : Ui.SURFACE, 0, 0));
        LinearLayout col = Ui.column(ctx);
        TextView t = Ui.text(ctx, 15, warn ? Ui.AMBER : Ui.TEXT);
        t.setText(label);
        if (selected) t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        if (hint != null && !hint.isEmpty()) {
            TextView h = Ui.text(ctx, 12, Ui.MUTED);
            h.setText(hint);
            col.addView(h);
            Ui.margins(h, 0, Ui.dp(ctx, 3), 0, 0);
        }
        row.addView(col, Ui.weight());
        TextView check = Ui.text(ctx, 16, Ui.TEXT);
        check.setText(selected ? "✓" : "");
        row.addView(check);
        Ui.margins(check, Ui.dp(ctx, 12), 0, 0, 0);
        row.setOnClickListener(l);
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** A sheet with an optional message and view, a primary button and Cancel (or another action). */
    static Dialog panel(Context ctx, String title, String message, View extra, String primaryLabel, final Runnable primary,
                         String otherLabel, final Runnable other) {
        LinearLayout root = sheetBody(ctx, title, message);
        if (extra != null) {
            LinearLayout.LayoutParams lp = extra.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) extra.getLayoutParams()
                : Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 4));
            root.addView(extra, lp);
        }
        LinearLayout buttons = Ui.row(ctx);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 6));
        final Dialog d = sheet(root);
        TextView second = Ui.button(ctx, otherLabel == null ? "Cancel" : otherLabel, false);
        second.setOnClickListener(v -> { d.dismiss(); if (other != null) other.run(); });
        TextView first = Ui.button(ctx, primaryLabel, true);
        first.setOnClickListener(v -> { d.dismiss(); if (primary != null) primary.run(); });
        buttons.addView(second);
        buttons.addView(first);
        Ui.margins(first, Ui.dp(ctx, 10), 0, 0, 0);
        root.addView(buttons, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (extra instanceof EditText) {
            Window w = d.getWindow();
            if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            extra.requestFocus();
        }
        return d;
    }

    static EditText field(Context ctx, String hint, boolean secret) {
        EditText e = new EditText(ctx);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.FAINT);
        e.setTextSize(15);
        e.setBackground(Ui.round(ctx, Ui.SURFACE2, 10, Ui.BORDER));
        e.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));
        e.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT);
        return e;
    }

    static View divider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(Ui.BORDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(ctx, 1) / 2)));
        return v;
    }
}
