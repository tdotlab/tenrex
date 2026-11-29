package com.termux.app;

import android.content.Intent;

import com.termux.app.codex.CodexChatActivity;

/** The Codex Lab launcher entry: the chat front end, wired to Termux's bootstrap and service. */
public final class CodexActivity extends CodexChatActivity {

    @Override
    protected void ensureBootstrap(Runnable done) {
        TermuxInstaller.setupBootstrapIfNeeded(this, done);
    }

    @Override
    protected void openTerminal() {
        startActivity(new Intent(this, TermuxActivity.class));
    }

    @Override
    protected void startBackgroundService() {
        startService(new Intent(this, TermuxService.class));
    }
}
