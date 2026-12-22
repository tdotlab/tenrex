package com.termux.app.codex;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.termux.app.codex.Json.str;
import static com.termux.app.codex.Json.put;

/** What Codex asks of the user (approvals, questions) and the answers sent back. */
final class ServerRequests implements ChatAdapter.Actions {

    private final CodexChatActivity mActivity;
    private final CodexClient mClient = CodexClient.get();

    ServerRequests(CodexChatActivity activity) { mActivity = activity; }

    /** Whether a request is for the user, so that it can wait for them. */
    static boolean asksUser(String method) {
        switch (method) {
            case "item/commandExecution/requestApproval":
            case "item/fileChange/requestApproval":
            case "item/permissions/requestApproval":
            case "item/tool/requestUserInput":
                return true;
            default:
                return false;
        }
    }

    /** A request for the open chat: shown as a card, or answered right away. */
    void show(Object id, String method, JSONObject p) {
        // Opening a chat sends its open questions again; the card may still be there.
        for (ChatItem c : mActivity.mTranscript.all()) {
            if (c.requestId != null && !c.resolved && String.valueOf(c.requestId).equals(String.valueOf(id))) return;
        }
        switch (method) {
            case "item/commandExecution/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                JSONObject net = p.optJSONObject("networkApprovalContext");
                if (net != null) {
                    c.title = "Allow network access?";
                    c.text.append(net.optString("host"));
                } else {
                    c.title = "Run this command?";
                    String cmd = Ui.command(str(p, "command"));
                    if (cmd != null) c.text.append(cmd);
                }
                String reason = str(p, "reason");
                if (reason != null) c.output.append(reason);
                mActivity.mTranscript.add(c);
                break;
            }
            case "item/fileChange/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                c.title = "Apply these edits?";
                ChatItem files = mActivity.mTranscript.mById.get(str(p, "itemId"));
                if (files != null && files.changes != null) {
                    for (int i = 0; i < files.changes.length(); i++) {
                        JSONObject ch = files.changes.optJSONObject(i);
                        if (ch == null) continue;
                        if (c.text.length() > 0) c.text.append('\n');
                        c.text.append(Ui.shortPath(ch.optString("path")));
                    }
                }
                String reason = str(p, "reason");
                String root = str(p, "grantRoot");
                if (reason != null) c.output.append(reason);
                if (root != null) c.output.append(c.output.length() > 0 ? "\n" : "").append("Also allows writes under ").append(Ui.shortPath(root));
                mActivity.mTranscript.add(c);
                break;
            }
            case "item/permissions/requestApproval": {
                ChatItem c = request(ChatItem.APPROVAL, id, method, p);
                c.title = "Grant more access?";
                c.text.append(describePermissions(p.optJSONObject("permissions")));
                String reason = str(p, "reason");
                if (reason != null) c.output.append(reason);
                mActivity.mTranscript.add(c);
                break;
            }
            case "item/tool/requestUserInput": {
                mActivity.mTranscript.add(request(ChatItem.QUESTION, id, method, p));
                break;
            }
            case "mcpServer/elicitation/request": {
                JSONObject res = new JSONObject();
                put(res, "action", "decline");
                put(res, "content", JSONObject.NULL);
                put(res, "_meta", JSONObject.NULL);
                mClient.respond(id, res);
                mActivity.mTranscript.notice("Declined a form request from MCP server " + p.optString("serverName", ""), false);
                break;
            }
            default:
                mClient.respondError(id, CodexChatActivity.APP_NAME + " does not handle " + method + " yet");
        }
        mActivity.updateWorking();
    }

    private ChatItem request(int kind, Object id, String method, JSONObject p) {
        ChatItem c = new ChatItem(kind);
        c.requestId = id;
        c.requestMethod = method;
        c.requestParams = p;
        return c;
    }

    private static String describePermissions(JSONObject perms) {
        if (perms == null) return "";
        StringBuilder sb = new StringBuilder();
        JSONObject net = perms.optJSONObject("network");
        if (net != null && net.optBoolean("enabled", true)) sb.append("Network access");
        JSONObject fs = perms.optJSONObject("fileSystem");
        if (fs != null) {
            JSONArray w = fs.optJSONArray("write");
            JSONArray r = fs.optJSONArray("read");
            if (w != null) for (int i = 0; i < w.length(); i++) sb.append(sb.length() > 0 ? "\n" : "").append("Write ").append(Ui.shortPath(w.optString(i)));
            if (r != null) for (int i = 0; i < r.length(); i++) sb.append(sb.length() > 0 ? "\n" : "").append("Read ").append(Ui.shortPath(r.optString(i)));
        }
        return sb.length() > 0 ? sb.toString() : perms.toString();
    }

    @Override
    public void onDecision(ChatItem item, Object decision, String label) {
        JSONObject res = new JSONObject();
        boolean yes = ChatAdapter.isPositive(decision);
        if ("item/permissions/requestApproval".equals(item.requestMethod)) {
            JSONObject asked = item.requestParams == null ? null : item.requestParams.optJSONObject("permissions");
            put(res, "permissions", !yes || asked == null ? new JSONObject() : asked);
            put(res, "scope", "acceptForSession".equals(decision) ? "session" : "turn");
        } else {
            put(res, "decision", decision);
        }
        mClient.respond(item.requestId, res);
        item.resolved = true;
        item.resolution = (yes ? "✓ " : "✕ ") + label;
        mActivity.mTranscript.dirty(item);
        mActivity.updateWorking();
    }

    @Override
    public void onAnswer(ChatItem item, JSONObject answers) {
        JSONObject res = new JSONObject();
        put(res, "answers", answers);
        mClient.respond(item.requestId, res);
        item.resolved = true;
        item.resolution = "Answered";
        mActivity.mTranscript.dirty(item);
        mActivity.updateWorking();
    }

    @Override
    public void onCopy(String text) { mActivity.copy(text); }
}
