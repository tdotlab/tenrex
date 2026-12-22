package com.termux.app.codex;

import android.content.Intent;

import com.termux.shared.android.PermissionUtils;

/**
 * The app's one activity (TermuxActivity is the launcher's name for it): the chat, with the
 * terminals behind its Terminal tab. This half is what needs Termux's classes; the shells and the
 * notification live in TermuxService.
 */
public abstract class TenrexActivity extends CodexChatActivity {

    private Terminals mTerminals;
    private TerminalPage mPage;

    @Override
    TerminalTab createTerminal() {
        mTerminals = new Terminals(this);
        mTerminals.connect();
        mPage = new TerminalPage(this, mTerminals);
        return mPage;
    }

    @Override
    protected void onStart() {
        super.onStart();
        mTerminals.onStart();
        mPage.visible(true);
    }

    @Override
    protected void onStop() {
        mPage.visible(false);
        mTerminals.onStop();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mTerminals.connect();
    }

    @Override
    protected void onDestroy() {
        mTerminals.onDestroy();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) mTerminals.storage(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) mTerminals.storage(true);
    }

    /** Runs on the main thread if the activity is still alive. */
    void ui(Runnable r) {
        mMain.post(() -> { if (!isFinishing() && !isDestroyed()) r.run(); });
    }
}
