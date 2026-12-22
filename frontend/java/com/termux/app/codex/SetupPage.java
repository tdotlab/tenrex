package com.termux.app.codex;

import android.content.Intent;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Drawn over everything while {@link Setup} works: one progress bar, or what stopped it. */
final class SetupPage implements Setup.Listener {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final CodexChatActivity a;
    private final Runnable mOpenTerminal;
    private LinearLayout mBody;
    private TextView mTitle, mText, mStep;
    private BarView mBar;
    private Setup.Step mDrawn;
    private boolean mDetails;
    final View mView;

    /** openTerminal: a way out when only Codex could not be installed. */
    SetupPage(CodexChatActivity activity, Runnable openTerminal) {
        a = activity;
        mOpenTerminal = openTerminal;
        mView = build();
        render();
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private View build() {
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setClickable(true);
        LinearLayout col = Ui.column(a);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(28), dp(28), dp(28), dp(56));
        ImageView mark = new ImageView(a);
        // The launcher's own icon, so the app and its first screen are plainly the same thing.
        try { mark.setImageDrawable(a.getPackageManager().getApplicationIcon(a.getPackageName())); } catch (Exception ignored) {}
        col.addView(mark, new LinearLayout.LayoutParams(dp(72), dp(72)));
        mTitle = Ui.text(a, 22, Ui.TEXT);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setGravity(Gravity.CENTER);
        col.addView(mTitle);
        Ui.margins(mTitle, 0, dp(20), 0, 0);
        mText = Ui.text(a, 14, Ui.MUTED);
        mText.setGravity(Gravity.CENTER);
        mText.setLineSpacing(0, 1.3f);
        col.addView(mText);
        Ui.margins(mText, 0, dp(10), 0, 0);
        mBody = Ui.column(a);
        col.addView(mBody, new LinearLayout.LayoutParams(MATCH, WRAP));
        Ui.margins(mBody, 0, dp(26), 0, 0);
        scroll.addView(col, new FrameLayout.LayoutParams(MATCH, WRAP));
        return scroll;
    }

    @Override
    public void setup() {
        if (Setup.step() != mDrawn) render();
        if (mBar != null) mBar.set(Setup.percent());
    }

    private void render() {
        mDrawn = Setup.step();
        mBody.removeAllViews();
        mBar = null;
        if (mDrawn == Setup.Step.FAILED) { problem(); return; }
        boolean update = Setup.updating();
        mTitle.setText(update ? "Updating Tenrex" : "Setting up Tenrex");
        mText.setText(update ? "Putting the new Codex in place. Your chats, sign-in and files stay as they are."
            : "Unpacking Codex and the Linux tools it works with. This happens once and downloads nothing.");
        mBar = new BarView(a);
        mBar.set(Setup.percent());
        mBody.addView(mBar, new LinearLayout.LayoutParams(MATCH, dp(5)));
        Ui.margins(mBar, dp(16), dp(4), dp(16), 0);
        mStep = Ui.text(a, 13, Ui.TEXT);
        mStep.setGravity(Gravity.CENTER);
        mStep.setText(mDrawn == Setup.Step.PACKAGES ? "Getting its programs ready"
            : mDrawn == Setup.Step.CODEX ? "Copying Codex" : mDrawn == Setup.Step.DONE ? "Ready" : "Unpacking the Linux side");
        mBody.addView(mStep, new LinearLayout.LayoutParams(MATCH, WRAP));
        Ui.margins(mStep, 0, dp(14), 0, 0);
        TextView leave = Ui.text(a, 12, Ui.FAINT);
        leave.setText("You can leave the app. It keeps going.");
        leave.setGravity(Gravity.CENTER);
        mBody.addView(leave, new LinearLayout.LayoutParams(MATCH, WRAP));
        Ui.margins(leave, 0, dp(6), 0, 0);
    }

    private void problem() {
        mTitle.setText(Setup.problem());
        mText.setText(Setup.advice());
        button("Try again", true, () -> Setup.start(a));
        if (Setup.needsRoom()) { button("Open storage settings", false, this::openStorage); return; }
        if (Setup.systemReady()) button("Open the terminal", false, mOpenTerminal);
        TextView more = Ui.text(a, 13, Ui.MUTED);
        more.setText(mDetails ? "Hide details" : "Show details");
        more.setGravity(Gravity.CENTER);
        more.setPadding(dp(16), dp(14), dp(16), dp(12));
        more.setOnClickListener(v -> { mDetails = !mDetails; render(); });
        mBody.addView(more, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (!mDetails) return;
        TextView log = Ui.mono(a, 11, Ui.MUTED);
        log.setPadding(dp(12), dp(10), dp(12), dp(10));
        log.setTextIsSelectable(true);
        log.setBackground(Ui.round(a, Ui.CODE_BG, 12, Ui.BORDER));
        log.setText(Setup.log().trim());
        mBody.addView(log, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void button(String label, boolean primary, Runnable then) {
        TextView b = Ui.button(a, label, primary);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        b.setOnClickListener(v -> then.run());
        mBody.addView(b, new LinearLayout.LayoutParams(MATCH, WRAP));
        Ui.margins(b, 0, 0, 0, dp(10));
    }

    private void openStorage() {
        for (String page : new String[]{"android.os.storage.action.MANAGE_STORAGE", Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_SETTINGS}) {
            try { a.startActivity(new Intent(page)); return; } catch (Exception ignored) {}
        }
    }
}
