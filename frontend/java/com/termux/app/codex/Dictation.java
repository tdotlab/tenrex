package com.termux.app.codex;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.widget.EditText;

import java.util.ArrayList;

/** Speech to text in the composer, restarted between pauses until the user ends it. */
final class Dictation {

    static final int REQ_MIC = 7301;

    private final CodexChatActivity mActivity;
    private final Handler mMain; // the activity's, so its onDestroy cancels what is posted here
    private final EditText mInput;
    private final View mComposerTools, mDictTools;
    private final WaveView mWave;

    private SpeechRecognizer mRecognizer;
    private boolean mListening;
    private String mDictBase = "", mDictDone = "";
    private boolean mDictStopping;
    private final Runnable mDictGiveUp = () -> stopDictation(true);

    /** While listening, {@code dictTools} (the level meter and its buttons) replaces {@code composerTools}. */
    Dictation(CodexChatActivity activity, EditText input, View composerTools, View dictTools, WaveView wave) {
        mActivity = activity;
        mInput = input;
        mComposerTools = composerTools;
        mDictTools = dictTools;
        mWave = wave;
        mMain = activity.mMain;
    }

    boolean listening() { return mListening; }

    void startDictation() {
        if (mListening) return;
        if (Build.VERSION.SDK_INT >= 23 && mActivity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mActivity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(mActivity)) { mActivity.toast("This phone has no speech recognition service"); return; }
        mDictBase = mInput.getText().toString();
        mDictDone = "";
        mListening = true;
        mDictStopping = false;
        mComposerTools.setVisibility(View.GONE);
        mDictTools.setVisibility(View.VISIBLE);
        mWave.reset();
        listen();
    }

    private void listen() {
        if (!mListening) return;
        if (mRecognizer == null) {
            mRecognizer = SpeechRecognizer.createSpeechRecognizer(mActivity);
            mRecognizer.setRecognitionListener(mDictListener);
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, mActivity.getPackageName());
        try {
            mRecognizer.startListening(i);
        } catch (Exception e) {
            mActivity.toast("Could not start dictation");
            stopDictation(true);
        }
    }

    /** The recognizer ends after a pause; keep going until the user taps a button. */
    private void relisten() {
        mMain.postDelayed(() -> { if (mListening && !mDictStopping) listen(); }, 200);
    }

    /** ✓: let the recognizer deliver what it has, then stop. */
    void finishDictation() {
        if (!mListening) return;
        mDictStopping = true;
        try { if (mRecognizer != null) mRecognizer.stopListening(); } catch (Exception ignored) {}
        mMain.postDelayed(mDictGiveUp, 2500);
    }

    /** Ends dictation now. With {@code keep}, what was heard stays in the box; otherwise it is undone. */
    void stopDictation(boolean keep) {
        mMain.removeCallbacks(mDictGiveUp);
        if (mRecognizer != null) {
            try { mRecognizer.cancel(); } catch (Exception ignored) {}
            try { mRecognizer.destroy(); } catch (Exception ignored) {}
            mRecognizer = null;
        }
        if (!mListening) return;
        mListening = false;
        mDictStopping = false;
        if (!keep) setInput(mDictBase);
        mDictTools.setVisibility(View.GONE);
        mComposerTools.setVisibility(View.VISIBLE);
    }

    private void showDictation(String partial) {
        setInput(joinWords(joinWords(mDictBase, mDictDone), partial));
    }

    private void setInput(String s) {
        mInput.setText(s);
        mInput.setSelection(s.length());
    }

    private static String joinWords(String a, String b) {
        if (b == null || b.isEmpty()) return a;
        if (a.isEmpty()) return b;
        return Character.isWhitespace(a.charAt(a.length() - 1)) ? a + b : a + " " + b;
    }

    private static String firstResult(Bundle b) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? "" : r.get(0);
    }

    private final RecognitionListener mDictListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override
        public void onRmsChanged(float rms) {
            if (mWave != null) mWave.add(Math.max(0f, Math.min(1f, (rms + 2f) / 12f)));
        }

        @Override
        public void onPartialResults(Bundle b) {
            if (mListening) showDictation(firstResult(b));
        }

        @Override
        public void onResults(Bundle b) {
            if (!mListening) return;
            mDictDone = joinWords(mDictDone, firstResult(b));
            showDictation("");
            if (mDictStopping) stopDictation(true);
            else relisten();
        }

        @Override
        public void onError(int error) {
            if (!mListening) return;
            if (mDictStopping) { stopDictation(true); return; }
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    relisten();
                    return;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    mActivity.toast("Dictation needs the microphone permission");
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    mActivity.toast("Dictation needs a network connection");
                    break;
                default:
                    mActivity.toast("Dictation stopped (error " + error + ")");
            }
            stopDictation(true);
        }
    };
}
