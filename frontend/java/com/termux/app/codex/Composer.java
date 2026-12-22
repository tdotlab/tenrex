package com.termux.app.codex;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The message box: the input, its chips, the mic and the send or stop button, and the slash
 *  command menu over it. */
final class Composer {

    private final CodexChatActivity mActivity;
    final View mView;
    EditText mInput;
    TextView mChipModel, mChipMode, mChipFolder;
    private SendView mSend;
    private View mMic;
    private MaxHeightScroll mSuggestScroll;
    private LinearLayout mSuggest;
    Dictation mDictation;

    // Attachments: copied into ~/attachments as soon as they are picked, sent as paths.
    private static final int REQ_MEDIA = 0x7A01, REQ_CAMERA = 0x7A02, REQ_FILES = 0x7A03;
    private final List<String> mAttachments = new ArrayList<>();
    private int mCopying;
    private HorizontalScrollView mStripScroll;
    private LinearLayout mStrip;

    Composer(CodexChatActivity activity) {
        mActivity = activity;
        mView = buildComposer();
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    /** The send button and the hint, for a turn that is running or not. */
    void update(boolean w) {
        boolean typed = mInput.getText().toString().trim().length() > 0 || !mAttachments.isEmpty();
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
        mSuggestScroll = new MaxHeightScroll(mActivity);
        mSuggestScroll.max = dp(230);
        mSuggestScroll.setBackground(Ui.round(mActivity, Ui.SURFACE, 16, Ui.BORDER));
        mSuggest = Ui.column(mActivity);
        mSuggest.setPadding(0, dp(4), 0, dp(4));
        mSuggestScroll.addView(mSuggest);
        mSuggestScroll.setVisibility(View.GONE);
        outer.addView(mSuggestScroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(mSuggestScroll, 0, 0, 0, dp(6));

        LinearLayout box = Ui.column(mActivity);
        box.setBackground(Ui.round(mActivity, Ui.SURFACE, 22, Ui.BORDER));
        outer.addView(box, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mStripScroll = new HorizontalScrollView(mActivity);
        mStripScroll.setHorizontalScrollBarEnabled(false);
        mStripScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mStrip = Ui.row(mActivity);
        mStrip.setPadding(dp(12), dp(12), dp(12), 0);
        mStripScroll.addView(mStrip);
        mStripScroll.setVisibility(View.GONE);
        box.addView(mStripScroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
            @Override public void afterTextChanged(Editable s) {
                mActivity.updateWorking();
                suggest(s.toString());
            }
        });
        box.addView(mInput, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout tools = Ui.row(mActivity);
        tools.setPadding(dp(8), dp(2), dp(8), dp(8));
        // No scrolling: the chips share what is left of the row, and the last one (the folder)
        // ellipsizes into whatever space remains.
        TextView attach = roundButton("+", Ui.SURFACE2, Ui.TEXT, "Attach photos, videos or files");
        attach.setTextSize(20);
        attach.setTypeface(Typeface.DEFAULT);
        attach.setOnClickListener(v -> pickAttachment());
        tools.addView(attach, new LinearLayout.LayoutParams(dp(32), dp(32)));
        Ui.margins(attach, 0, 0, dp(6), 0);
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

    /** The commands matching "/prefix" while it is typed; tapping one runs it or fills it in. */
    private void suggest(String text) {
        List<SlashCommands.Command> m = mActivity.mSlash.matches(text);
        mSuggest.removeAllViews();
        mSuggestScroll.setVisibility(m.isEmpty() ? View.GONE : View.VISIBLE);
        for (final SlashCommands.Command c : m) {
            LinearLayout row = Ui.column(mActivity);
            row.setPadding(dp(14), dp(8), dp(14), dp(8));
            row.setBackground(Ui.ripple(mActivity, Ui.SURFACE, 0, 0));
            TextView name = Ui.mono(mActivity, 14, Ui.TEXT);
            name.setText("/" + c.name + (c.args == null ? "" : " " + c.args));
            TextView help = Ui.text(mActivity, 12, Ui.MUTED);
            help.setText(c.alias == null ? c.help : c.help + " (also /" + c.alias + ")");
            row.addView(name);
            row.addView(help);
            Ui.margins(help, 0, dp(2), 0, 0);
            row.setOnClickListener(v -> {
                String cmd = "/" + c.name;
                if (c.takesText()) {
                    mInput.setText(cmd + " ");
                    mInput.setSelection(mInput.length());
                } else if (mActivity.mSlash.run(cmd)) {
                    mInput.setText("");
                }
            });
            mSuggest.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    // ---------------------------------------------------------------- attachments

    List<String> attachments() { return new ArrayList<>(mAttachments); }

    boolean copying() { return mCopying > 0; }

    void clearAttachments() {
        mAttachments.clear();
        refreshStrip();
    }

    /** A message that did not go out: its files come back, ahead of anything picked since. */
    void restoreAttachments(List<String> paths) {
        List<String> back = new ArrayList<>(paths);
        for (String p : mAttachments) if (!back.contains(p)) back.add(p);
        mAttachments.clear();
        mAttachments.addAll(back);
        refreshStrip();
    }

    private void pickAttachment() {
        LinearLayout body = Sheets.sheetBody(mActivity, "Attach", null);
        final Dialog[] d = new Dialog[1];
        Sheets.sheetRow(body, "Photos and videos", "From your gallery", false, false, v -> { d[0].dismiss(); pickMedia(); });
        Sheets.sheetRow(body, "Camera", "Take a photo", false, false, v -> { d[0].dismiss(); takePhoto(); });
        Sheets.sheetRow(body, "Files", "Documents, archives, anything", false, false, v -> { d[0].dismiss(); pickFiles(); });
        d[0] = Sheets.sheet(body);
        d[0].show();
    }

    private void pickMedia() {
        // The system photo picker where there is one (Android 13, or newer Play system updates).
        Intent pick = new Intent("android.provider.action.PICK_IMAGES")
            .putExtra("android.provider.extra.PICK_IMAGES_MAX", 10);
        if (Build.VERSION.SDK_INT >= 33 && launch(pick, REQ_MEDIA)) return;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (!launch(Intent.createChooser(i, "Photos and videos"), REQ_MEDIA)) toast("No gallery app found");
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (!launch(i, REQ_FILES)) toast("No file picker found");
    }

    private void takePhoto() {
        File f = Files.newCameraFile();
        Uri u;
        try {
            u = Files.uri(mActivity, f);
        } catch (IllegalArgumentException e) {
            toast("The camera cannot write here");
            return;
        }
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("photo", u));
        // The camera can outlive us on a small phone: keep the path where a new activity finds it.
        prefs().edit().putString("cameraFile", f.getAbsolutePath()).apply();
        if (!launch(i, REQ_CAMERA)) toast("No camera app found");
    }

    private boolean launch(Intent i, int req) {
        try {
            mActivity.startActivityForResult(i, req);
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private SharedPreferences prefs() { return mActivity.getSharedPreferences("composer", 0); }

    /** The activity's result, if it is one of ours. */
    boolean onActivityResult(int req, int res, Intent data) {
        if (req == REQ_CAMERA) {
            String path = prefs().getString("cameraFile", null);
            prefs().edit().remove("cameraFile").apply();
            if (path == null) return true;
            File f = new File(path);
            if (res == Activity.RESULT_OK && f.length() > 0) add(path);
            else //noinspection ResultOfMethodCallIgnored
                f.delete();
            return true;
        }
        if (req != REQ_MEDIA && req != REQ_FILES) return false;
        if (res != Activity.RESULT_OK || data == null) return true;
        final List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) {
            Uri u = clip.getItemAt(i).getUri();
            if (u != null) uris.add(u);
        }
        if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
        attach(uris);
        return true;
    }

    /** Text from another app, after anything typed already. */
    void insert(String text) {
        String typed = mInput.getText().toString();
        mInput.setText(typed.trim().isEmpty() ? text : typed + (typed.endsWith("\n") ? "" : "\n\n") + text);
        mInput.setSelection(mInput.length());
        mInput.requestFocus();
    }

    /** Copies what was picked, or shared from another app, into the home folder. */
    void attach(final List<Uri> uris) {
        if (uris.isEmpty()) return;
        mCopying += uris.size();
        refreshStrip();
        final android.content.Context app = mActivity.getApplicationContext();
        new Thread(() -> {
            for (Uri u : uris) {
                String path = null, err = null;
                try {
                    path = Files.copyIn(app, u).getAbsolutePath();
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String p = path, m = err;
                mActivity.runOnUiThread(() -> {
                    mCopying--;
                    if (p != null) add(p);
                    else { refreshStrip(); toast("Could not attach: " + (m == null ? "unreadable file" : m)); }
                });
            }
        }, "attach-copy").start();
    }

    private void add(String path) {
        if (!mAttachments.contains(path)) mAttachments.add(path);
        refreshStrip();
    }

    /** Thumbnails for pictures and videos, a chip for anything else, each with a remove button. */
    private void refreshStrip() {
        mStrip.removeAllViews();
        final int size = dp(64);
        for (final String p : mAttachments) {
            View v;
            boolean video = Files.isVideo(p);
            if (Files.isImage(p) || video) {
                FrameLayout f = new FrameLayout(mActivity);
                ImageView iv = new ImageView(mActivity);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackground(Ui.round(mActivity, Ui.SURFACE2, 12, Ui.BORDER));
                iv.setClipToOutline(true);
                f.addView(iv, new FrameLayout.LayoutParams(size, size));
                if (video) {
                    TextView play = Ui.text(mActivity, 16, 0xFFFFFFFF);
                    play.setText("▶");
                    play.setShadowLayer(6, 0, 0, 0xFF000000);
                    f.addView(play, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
                }
                ImageViewer.load(iv, p, null, size, null);
                f.addView(removeButton(p), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END));
                f.setContentDescription(Files.name(p));
                v = f;
                mStrip.addView(v, new LinearLayout.LayoutParams(size, size));
            } else {
                LinearLayout chip = Ui.row(mActivity);
                chip.setPadding(dp(12), 0, dp(4), 0);
                chip.setBackground(Ui.round(mActivity, Ui.SURFACE2, 12, Ui.BORDER));
                LinearLayout col = Ui.column(mActivity);
                TextView name = Ui.text(mActivity, 13, Ui.TEXT);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                name.setMaxWidth(dp(180));
                name.setText(Files.name(p).replaceFirst("^\\d{8}-\\d{6}-(\\d+-)?", ""));
                TextView meta = Ui.text(mActivity, 11, Ui.MUTED);
                meta.setText(Files.size(new File(p).length()));
                col.addView(name);
                col.addView(meta);
                chip.addView(col);
                chip.addView(removeButton(p), new LinearLayout.LayoutParams(dp(28), dp(28)));
                Ui.margins(chip.getChildAt(1), dp(6), 0, 0, 0);
                v = chip;
                mStrip.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, size));
            }
            Ui.margins(v, 0, 0, dp(8), 0);
        }
        if (mCopying > 0) {
            TextView t = Ui.text(mActivity, 12, Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(12), 0, dp(12), 0);
            t.setText(mCopying == 1 ? "Copying…" : "Copying " + mCopying + "…");
            t.setBackground(Ui.round(mActivity, Ui.SURFACE2, 12, Ui.BORDER));
            mStrip.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, size));
        }
        mStripScroll.setVisibility(mAttachments.isEmpty() && mCopying == 0 ? View.GONE : View.VISIBLE);
        mActivity.updateWorking();
    }

    private TextView removeButton(final String path) {
        TextView x = Ui.text(mActivity, 11, Ui.TEXT);
        x.setText("✕");
        x.setGravity(Gravity.CENTER);
        x.setBackground(Ui.round(mActivity, 0xCC000000, 11, 0));
        x.setContentDescription("Remove " + Files.name(path));
        x.setOnClickListener(v -> {
            mAttachments.remove(path);
            refreshStrip();
        });
        return x;
    }

    private void toast(String s) { Toast.makeText(mActivity, s, Toast.LENGTH_SHORT).show(); }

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
