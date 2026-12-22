package com.termux.app.codex;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import static com.termux.app.codex.Json.message;
import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;
import static com.termux.app.codex.Sheets.field;
import static com.termux.app.codex.Sheets.panel;

/** The sign-in screen over an empty chat, and signing out. */
final class SignInScreen {

    private final CodexChatActivity mActivity;
    private final CodexClient mClient = CodexClient.get();
    private TextView mSignInStatus;
    final View mView;

    SignInScreen(CodexChatActivity activity) {
        mActivity = activity;
        mView = buildSignIn();
        mView.setVisibility(View.GONE);
    }

    private int dp(float v) { return Ui.dp(mActivity, v); }

    boolean visible() { return mView.getVisibility() == View.VISIBLE; }

    void failed(String error) {
        mSignInStatus.setText("Sign-in failed" + (error == null ? "" : ": " + error));
    }

    void show(boolean show) {
        mView.setVisibility(show ? View.VISIBLE : View.GONE);
        mSignInStatus.setOnClickListener(null);
        if (show) mSignInStatus.setText("");
        mActivity.updateEmpty();
    }

    private void loginChatGpt() {
        mSignInStatus.setOnClickListener(null); // an earlier code is no longer what it copies
        mSignInStatus.setText("Opening the browser");
        mClient.request("account/login/start", obj("type", "chatgpt"), (r, e) -> {
            if (r == null) { mSignInStatus.setText("Could not start sign-in: " + message(e)); return; }
            String url = str(r, "authUrl");
            if (url == null) return;
            mSignInStatus.setText("Finish signing in in the browser, then come back here.");
            try {
                mActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ex) {
                mActivity.copy(url);
                mSignInStatus.setText("No browser found. The sign-in link is on the clipboard.");
            }
        });
    }

    private void loginDeviceCode() {
        mSignInStatus.setText("Asking for a code");
        mClient.request("account/login/start", obj("type", "chatgptDeviceCode"), (r, e) -> {
            if (r == null) { mSignInStatus.setText("Could not start sign-in: " + message(e)); return; }
            final String url = str(r, "verificationUrl");
            final String code = str(r, "userCode");
            mSignInStatus.setText("Open " + url + " on any device and enter\n\n" + code + "\n\nTap here to copy the code.");
            mSignInStatus.setOnClickListener(v -> mActivity.copy(code));
        });
    }

    private void loginApiKey() {
        final EditText e = field(mActivity, "sk-...", true);
        panel(mActivity, "OpenAI API key", "Codex keeps it in this app's home, as a terminal login would.", e, "Sign in", () -> {
            String key = e.getText().toString().trim();
            if (key.isEmpty()) return;
            JSONObject p = obj("type", "apiKey");
            put(p, "apiKey", key);
            mClient.request("account/login/start", p, (r, err) -> {
                if (r == null) mSignInStatus.setText("Sign-in failed: " + message(err));
            });
        }, null, null).show();
    }

    void signOut() {
        panel(mActivity, "Sign out of Codex?", "This removes the saved login from this app.", null, "Sign out",
            () -> mClient.request("account/logout", new JSONObject(), (r, e) -> {
                mActivity.newChat();
                show(true);
            }), null, null).show();
    }

    private View buildSignIn() {
        LinearLayout c = Ui.column(mActivity);
        c.setGravity(Gravity.CENTER);
        c.setBackgroundColor(Ui.BG);
        c.setPadding(dp(32), 0, dp(32), 0);
        c.setClickable(true);
        TextView t = Ui.text(mActivity, 22, Ui.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText("Sign in to Codex");
        TextView s = Ui.text(mActivity, 14, Ui.MUTED);
        s.setText("Use your ChatGPT plan, or an OpenAI API key.");
        c.addView(t);
        c.addView(s);
        Ui.margins(s, 0, dp(8), 0, dp(20));
        TextView b1 = Ui.button(mActivity, "Sign in with ChatGPT", true);
        b1.setOnClickListener(v -> loginChatGpt());
        TextView b2 = Ui.button(mActivity, "Use a code on another device", false);
        b2.setOnClickListener(v -> loginDeviceCode());
        TextView b3 = Ui.button(mActivity, "Use an API key", false);
        b3.setOnClickListener(v -> loginApiKey());
        for (TextView b : new TextView[]{b1, b2, b3}) {
            c.addView(b, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.margins(b, 0, 0, 0, dp(10));
        }
        mSignInStatus = Ui.text(mActivity, 14, Ui.TEXT);
        mSignInStatus.setGravity(Gravity.CENTER);
        mSignInStatus.setTextIsSelectable(false);
        c.addView(mSignInStatus, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(mSignInStatus, 0, dp(12), 0, 0);
        return c;
    }
}
