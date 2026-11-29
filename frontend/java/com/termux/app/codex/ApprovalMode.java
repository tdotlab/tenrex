package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.widget.LinearLayout;

import org.json.JSONObject;

import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;
import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetRow;

/** How much Codex may do without asking: the saved mode, its sheet and what it sends. */
final class ApprovalMode {

    private static final String[] MODES = {"Default", "Ask first", "Full access"};
    private static final String[] MODES_SHORT = {"Default", "Ask", "Full"};
    private static final String[] MODE_HINTS = {
        "Follow ~/.codex/config.toml",
        "Approve anything not known to be safe",
        "Run anything without asking. There is no sandbox on Android."
    };

    private final CodexChatActivity mActivity;
    private final SharedPreferences mPrefs;
    private int mMode;
    boolean mModeSent;

    ApprovalMode(CodexChatActivity activity, SharedPreferences prefs) {
        mActivity = activity;
        mPrefs = prefs;
        mMode = prefs.getInt("mode", 0);
    }

    String label(boolean full) { return full ? MODES[mMode] : MODES_SHORT[mMode]; }

    /** Full access, worth showing in amber. */
    boolean unrestricted() { return mMode == 2; }

    void pickMode() {
        LinearLayout root = sheetBody(mActivity, "Approvals", null);
        final Dialog d = sheet(root);
        for (int i = 0; i < MODES.length; i++) {
            final int which = i;
            sheetRow(root, MODES[i], MODE_HINTS[i], mMode == i, i == 2, v -> {
                mMode = which;
                mPrefs.edit().putInt("mode", mMode).apply();
                mActivity.refreshChips();
                d.dismiss();
            });
        }
        d.show();
    }

    void putMode(JSONObject p, boolean turn) {
        if (mMode == 1) {
            put(p, "approvalPolicy", "untrusted");
        } else if (mMode == 2) {
            put(p, "approvalPolicy", "never");
            if (turn) put(p, "sandboxPolicy", obj("type", "dangerFullAccess"));
            else put(p, "sandbox", "danger-full-access");
        } else if (mModeSent) {
            put(p, "approvalPolicy", "on-request");
        }
        if (mMode != 0) mModeSent = true;
    }
}
