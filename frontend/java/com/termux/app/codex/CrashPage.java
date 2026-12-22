package com.termux.app.codex;

import android.content.Intent;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shown on the launch after a crash: what broke, with ways to copy it out and carry on. */
final class CrashPage {

    private CrashPage() {}

    static View build(final CodexChatActivity a, final String report, final Runnable carryOn) {
        final int match = ViewGroup.LayoutParams.MATCH_PARENT, wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 20), Ui.dp(a, 28), Ui.dp(a, 20), Ui.dp(a, 20));
        TextView title = Ui.text(a, 22, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Tenrex crashed last time");
        col.addView(title);
        TextView t = Ui.text(a, 14, Ui.MUTED);
        t.setLineSpacing(0, 1.25f);
        t.setText("Here's what broke. Copy or share it so it can be fixed, then carry on. Your chats and files are untouched.");
        col.addView(t);
        Ui.margins(t, 0, Ui.dp(a, 8), 0, Ui.dp(a, 16));

        ScrollView sv = new ScrollView(a);
        sv.setBackground(Ui.round(a, Ui.CODE_BG, 12, Ui.BORDER));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        TextView m = Ui.mono(a, 11, Ui.MUTED);
        m.setText(report);
        m.setTextIsSelectable(true);
        m.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        hs.addView(m);
        sv.addView(hs);
        col.addView(sv, new LinearLayout.LayoutParams(match, 0, 1f));

        LinearLayout row = Ui.row(a);
        TextView carry = Ui.button(a, "Carry on", true);
        carry.setOnClickListener(v -> { Crash.clear(a); carryOn.run(); });
        TextView copy = Ui.button(a, "Copy", false);
        copy.setOnClickListener(v -> a.copy(report));
        TextView share = Ui.button(a, "Share", false);
        share.setOnClickListener(v -> a.startActivity(Intent.createChooser(
            new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report), "Share crash report")));
        row.addView(carry);
        row.addView(copy);
        row.addView(share);
        Ui.margins(copy, Ui.dp(a, 8), 0, 0, 0);
        Ui.margins(share, Ui.dp(a, 8), 0, 0, 0);
        col.addView(row, new LinearLayout.LayoutParams(match, wrap));
        Ui.margins(row, 0, Ui.dp(a, 16), 0, 0);
        return col;
    }
}
