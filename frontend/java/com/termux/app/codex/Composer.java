package com.termux.app.codex;

import android.graphics.Typeface;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The message box: the input, its chips, the mic and the send or stop button. */
final class Composer {

    private final CodexChatActivity mActivity;
    final View mView;
    EditText mInput;
    TextView mChipModel, mChipMode, mChipFolder;
    private SendView mSend;
    private View mMic;
    Dictation mDictation;

    Composer(CodexChatActivity activity) {
        mActivity = activity;
        mView = buildComposer();
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** The send button and the hint, for a turn that is running or not. */
    void update(boolean w) {
        boolean typed = mInput.getText().toString().trim().length() > 0;
        if (w && !typed) {
            mSend.setStop(true);
            mSend.setContentDescription("Stop");
        } else {
            mSend.setStop(false);
            mSend.setContentDescription(w ? "Steer" : "Send");
        }
        mSend.setAlpha(w || typed ? 1f : 0.35f);
        mInput.setHint(w ? "Steer Codex (sends right away)" : mActivity.mThreadId == null ? "Ask Codex anything" : "Reply to Codex");
    }

    /** The input in a rounded box; under it the chips, the mic and send, or the dictation row. */
    private View buildComposer() {
        LinearLayout outer = Ui.column(mActivity);
        outer.setPadding(dp(10), dp(4), dp(10), dp(10));
        LinearLayout box = Ui.column(mActivity);
        box.setBackground(Ui.round(mActivity, Ui.SURFACE, 22, Ui.BORDER));
        outer.addView(box, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mInput = new EditText(mActivity);
        mInput.setTextColor(Ui.TEXT);
        mInput.setHintTextColor(Ui.FAINT);
        mInput.setTextSize(16);
        mInput.setMaxLines(6);
        mInput.setMinHeight(dp(40));
        mInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mInput.setBackground(null);
        mInput.setPadding(dp(16), dp(12), dp(16), dp(4));
        mInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { mActivity.updateWorking(); }
        });
        box.addView(mInput, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout tools = Ui.row(mActivity);
        tools.setPadding(dp(8), dp(2), dp(8), dp(8));
        // No scrolling: the chips share what is left of the row, and the last one (the folder)
        // ellipsizes into whatever space remains.
        LinearLayout chips = Ui.row(mActivity);
        mChipModel = chip(chips, v -> mActivity.mModels.pickModel());
        mChipMode = chip(chips, v -> mActivity.mApprovals.pickMode());
        mChipFolder = chip(chips, v -> mActivity.mFolder.pickFolder());
        mChipFolder.setEllipsize(TextUtils.TruncateAt.END);
        tools.addView(chips, Ui.weight());
        mMic = new MicView(mActivity);
        mMic.setContentDescription("Dictate");
        mMic.setBackground(Ui.ripple(mActivity, Ui.SURFACE, 18, 0));
        mMic.setOnClickListener(v -> mDictation.startDictation());
        tools.addView(mMic, new LinearLayout.LayoutParams(dp(36), dp(36)));
        Ui.margins(mMic, dp(4), 0, dp(6), 0);
        // Phones without a speech recognition service get no mic at all.
        if (!SpeechRecognizer.isRecognitionAvailable(mActivity)) mMic.setVisibility(View.GONE);
        mSend = new SendView(mActivity);
        mSend.setBackground(Ui.ripple(mActivity, Ui.ACCENT, 18, 0));
        mSend.setOnClickListener(v -> mActivity.send());
        tools.addView(mSend, new LinearLayout.LayoutParams(dp(36), dp(36)));
        if (mMic.getVisibility() == View.GONE) Ui.margins(mSend, dp(6), 0, 0, 0);
        box.addView(tools, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout dict = Ui.row(mActivity);
        dict.setPadding(dp(14), dp(2), dp(8), dp(8));
        WaveView wave = new WaveView(mActivity);
        dict.addView(wave, new LinearLayout.LayoutParams(0, dp(32), 1f));
        TextView cancel = roundButton("✕", Ui.SURFACE2, Ui.TEXT, "Cancel dictation");
        cancel.setOnClickListener(v -> mDictation.stopDictation(false));
        TextView done = roundButton("✓", Ui.ACCENT, 0xFF000000, "Done");
        done.setOnClickListener(v -> mDictation.finishDictation());
        dict.addView(cancel, new LinearLayout.LayoutParams(dp(36), dp(36)));
        dict.addView(done, new LinearLayout.LayoutParams(dp(36), dp(36)));
        Ui.margins(cancel, dp(10), 0, dp(6), 0);
        dict.setVisibility(View.GONE);
        box.addView(dict, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mDictation = new Dictation(mActivity, mInput, tools, dict, wave);
        return outer;
    }

    private TextView roundButton(String glyph, int fill, int color, String description) {
        TextView t = Ui.text(mActivity, 16, color);
        t.setText(glyph);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setContentDescription(description);
        t.setBackground(Ui.ripple(mActivity, fill, 18, 0));
        return t;
    }

    /** The small chips inside the composer box. */
    private TextView chip(LinearLayout parent, View.OnClickListener l) {
        TextView c = Ui.text(mActivity, 12, Ui.MUTED);
        c.setSingleLine(true);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(9), dp(7), dp(9), dp(7));
        c.setBackground(Ui.ripple(mActivity, Ui.SURFACE2, 13, 0));
        c.setOnClickListener(l);
        parent.addView(c);
        Ui.margins(c, 0, 0, dp(6), 0);
        return c;
    }
}
