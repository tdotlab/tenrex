package com.termux.app.codex;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.widget.LinearLayout;

import org.json.JSONObject;

import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;
import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Sheets.sheet;
import static com.termux.app.codex.Sheets.sheetBody;
import static com.termux.app.codex.Sheets.sheetRow;

/**
 * How much Codex may do without asking: the saved mode, its sheet and what it sends.
 *
 * <p>Codex keeps a chat's approval and sandbox policy, and writes both into the chat's file. So a
 * chat that ran with full access keeps it, over restarts too, until it is told otherwise: the
 * Default mode has to send Codex's own defaults back, not just stay silent.
 */
final class ApprovalMode {

    static final int DEFAULT = 0, ASK = 1, FULL = 2;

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

    ApprovalMode(CodexChatActivity activity, SharedPreferences prefs) {
        mActivity = activity;
        mPrefs = prefs;
        mMode = prefs.getInt("mode", DEFAULT);
    }

    String label(boolean full) { return full ? MODES[mMode] : MODES_SHORT[mMode]; }

    /** Full access, worth showing in amber. */
    boolean unrestricted() { return mMode == FULL; }

    void pickMode() {
        LinearLayout root = sheetBody(mActivity, "Approvals", null);
        final Dialog d = sheet(root);
        for (int i = 0; i < MODES.length; i++) {
            final int which = i;
            sheetRow(root, MODES[i], MODE_HINTS[i], mMode == i, i == FULL, v -> {
                setMode(which);
                d.dismiss();
            });
        }
        d.show();
    }

    void setMode(int mode) {
        mMode = mode;
        mPrefs.edit().putInt("mode", mode).apply();
        mActivity.refreshChips();
    }

    /** What thread/start and thread/resume say the chat runs with. started: a new chat, which has
     *  Codex's defaults unless {@link #putStart} asked for something else. */
    void chatOpened(OpenChat chat, JSONObject r, boolean started) {
        String box = str(r.optJSONObject("sandbox"), "type");
        chat.policyChanged = !"on-request".equals(str(r, "approvalPolicy"))
            || !("readOnly".equals(box) || "workspaceWrite".equals(box));
        chat.defaults = started && mMode == DEFAULT ? fields(r) : null;
    }

    /** The mode for a chat that is being started. */
    void putStart(JSONObject p) {
        if (mMode == ASK) {
            put(p, "approvalPolicy", "untrusted");
        } else if (mMode == FULL) {
            put(p, "approvalPolicy", "never");
            put(p, "sandbox", "danger-full-access");
        }
    }

    /** Runs then once {@link #putTurn} has what it needs. */
    void prepare(OpenChat chat, Runnable then) {
        if (mMode == FULL || !chat.policyChanged || chat.defaults != null) { then.run(); return; }
        // Codex works its defaults out from config.toml and the folder's trust. The way to learn
        // them is to start a chat that says nothing; this one is never saved or shown.
        JSONObject p = obj("cwd", chat.cwd);
        put(p, "ephemeral", true);
        mActivity.client().request("thread/start", p, (r, e) -> {
            chat.defaults = r == null ? strictest() : fields(r);
            String id = r == null ? null : str(r.optJSONObject("thread"), "id");
            if (id != null) mActivity.client().request("thread/unsubscribe", obj("threadId", id), null);
            then.run();
        });
    }

    /** Codex's defaults when there is no config.toml: used if it will not tell. */
    private static JSONObject strictest() {
        JSONObject d = obj("approvalPolicy", "on-request");
        JSONObject box = obj("type", "readOnly");
        put(box, "networkAccess", false);
        put(d, "sandboxPolicy", box);
        return d;
    }

    private static JSONObject fields(JSONObject r) {
        JSONObject d = obj("approvalPolicy", r.opt("approvalPolicy"));
        // A named profile, where there is one, says more than the sandbox it boils down to.
        String profile = str(r.optJSONObject("activePermissionProfile"), "id");
        if (profile != null) put(d, "permissions", profile);
        else put(d, "sandboxPolicy", r.opt("sandbox"));
        return d;
    }

    /** The mode for a turn (or the settings) of a chat; after {@link #prepare}. */
    void putTurn(OpenChat chat, JSONObject p) {
        if (mMode == FULL) {
            put(p, "approvalPolicy", "never");
            put(p, "sandboxPolicy", obj("type", "dangerFullAccess"));
            chat.policyChanged = true;
            return;
        }
        if (chat.policyChanged && chat.defaults != null) {
            for (String k : new String[]{"approvalPolicy", "permissions", "sandboxPolicy"}) {
                if (chat.defaults.has(k)) put(p, k, chat.defaults.opt(k));
            }
        }
        if (mMode == ASK) {
            put(p, "approvalPolicy", "untrusted");
            chat.policyChanged = true;
        }
    }
}
