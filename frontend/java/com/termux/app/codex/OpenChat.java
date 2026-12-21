package com.termux.app.codex;

import org.json.JSONObject;

import java.util.List;

/**
 * The chat on the screen. Opening another one puts a new object in its place, so the answer to a
 * request can tell whether the chat it was for is still the one shown, and leave the screen alone
 * if not.
 */
final class OpenChat {

    /** Something to do once Codex has the chat loaded. */
    interface Use { void with(OpenChat chat); }

    static final class Waiting {
        final ChatItem message; // the message it sends, if any
        final Use use;

        Waiting(ChatItem message, Use use) {
            this.message = message;
            this.use = use;
        }
    }

    String id;              // null for a new chat, until thread/start answers
    String cwd;
    List<Waiting> starting; // not null while thread/start is on its way

    // Kept by ApprovalMode.
    boolean policyChanged;  // it runs with something other than Codex's defaults
    JSONObject defaults;    // those defaults once known: the fields a turn takes
}
