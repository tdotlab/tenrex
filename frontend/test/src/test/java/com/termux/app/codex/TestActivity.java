package com.termux.app.codex;

import android.os.Bundle;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** The chat with nothing behind the Terminal tab. */
public class TestActivity extends CodexChatActivity {

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        FrameLayout terminal = new FrameLayout(this);
        root.addView(terminal);
        setContentView(root);
        installChat(terminal);
    }

    @Override protected void ensureBootstrap(Runnable done) { done.run(); }
    @Override protected void startBackgroundService() {}
    @Override protected String terminalTitle() { return ""; }
    @Override protected String terminalSubtitle() { return ""; }
    @Override protected void newTerminalSession() {}
    @Override protected void onTerminalTabShown(boolean shown) {}
    @Override protected int terminalSessionCount() { return 0; }
    @Override protected int terminalCurrentSession() { return 0; }
    @Override protected String terminalSessionLabel(int i) { return ""; }
    @Override protected String terminalSessionDetail(int i) { return ""; }
    @Override protected void switchTerminalSession(int i) {}
    @Override protected void closeTerminalSession(int i) {}
    @Override protected void renameTerminalSession(int i, String name) {}
    @Override protected void openTerminalSettings() {}
    @Override protected boolean terminalExtraKeysShown() { return false; }
    @Override protected void setTerminalExtraKeysShown(boolean shown) {}
}
