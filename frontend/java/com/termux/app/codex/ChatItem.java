package com.termux.app.codex;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One row of the conversation. Mutable: streaming deltas land here. */
final class ChatItem {

    static final int USER = 0, ASSISTANT = 1, REASONING = 2, COMMAND = 3, FILES = 4,
        TOOL = 5, PLAN = 6, NOTICE = 7, APPROVAL = 8, QUESTION = 9, GROUP = 10, IMAGE = 11;

    private static long sNextKey = 1;

    final long key = sNextKey++;
    final int kind;
    String id;                 // server item id, or null for local rows
    String clientId;           // our clientUserMessageId for user rows
    final StringBuilder text = new StringBuilder();
    String title;              // command line, tool name, notice title
    final StringBuilder output = new StringBuilder();
    boolean outputTrimmed;
    String status = "";        // inProgress, completed, failed, declined...
    Integer exitCode;
    long startedAt = System.currentTimeMillis();
    long durationMs = -1;
    JSONArray changes;         // fileChange
    JSONArray steps;           // plan
    boolean expanded;
    boolean error;             // NOTICE severity

    // Grouping: a turn's tool calls live in one GROUP row, shown when it is expanded.
    String turnId;
    ChatItem group;            // the GROUP this row belongs to, or null at the top level
    final List<ChatItem> children = new ArrayList<>(); // GROUP: its rows, in order
    String phase;              // agentMessage: commentary, partial_answer, final_answer or null
    boolean candidate;         // a phase-less message that a later tool call can pull into the group

    // Files: IMAGE rows, a USER row's attachments, the paths an assistant message names.
    String path;               // IMAGE: the saved file
    String imageData;          // IMAGE: base64 bytes when there is no file
    List<String> files;        // USER attachments; ASSISTANT files that exist
    String filesFor;           // ASSISTANT: the text the files were found in

    // APPROVAL / QUESTION
    Object requestId;
    String requestMethod;
    JSONObject requestParams;
    boolean resolved;
    String resolution;

    ChatItem(int kind) { this.kind = kind; }

    boolean running() { return "inProgress".equals(status); }

    void appendOutput(String delta) {
        output.append(delta);
        // Keep the tail; a chatty build log should not grow the heap without bound.
        if (output.length() > 96_000) {
            output.delete(0, output.length() - 64_000);
            outputTrimmed = true;
        }
    }

    static String lastLines(CharSequence s, int lines) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\n') end--;
        int i = end, seen = 0;
        while (i > 0) {
            if (s.charAt(i - 1) == '\n' && ++seen == lines) break;
            i--;
        }
        return s.subSequence(i, end).toString();
    }
}
