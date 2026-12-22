package com.termux.app.codex;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.termux.app.codex.Json.message;
import static com.termux.app.codex.Json.obj;
import static com.termux.app.codex.Json.put;
import static com.termux.app.codex.Json.str;

/**
 * Codex's slash commands, typed in the message box: the app-server has a request for most of
 * them, the rest open one of our own pickers. "!command" runs a shell command in the chat.
 * An unknown /word is not a command: it goes to Codex as text (a path, say).
 */
final class SlashCommands {

    static final class Command {
        final String name, alias, args, help;

        Command(String name, String alias, String args, String help) {
            this.name = name;
            this.alias = alias;
            this.args = args;
            this.help = help;
        }

        /** Whether tapping it in the menu runs it, or only fills in "/name " for the rest. */
        boolean takesText() { return args != null && !args.startsWith("["); }
    }

    static final Command[] ALL = {
        new Command("new", null, null, "Start a new chat"),
        new Command("compact", null, null, "Summarize the chat so far to free up context"),
        new Command("review", null, "[focus]", "Review the uncommitted changes, or what you name"),
        new Command("init", null, null, "Write an AGENTS.md for this folder"),
        new Command("fork", null, null, "Copy this chat into a new one"),
        new Command("rename", null, "name", "Rename this chat"),
        new Command("search", null, "[words]", "Search past chats"),
        new Command("model", null, null, "Pick the model and reasoning"),
        new Command("approvals", "permissions", null, "Pick what Codex may do without asking"),
        new Command("folder", "cd", null, "Pick the folder Codex works in"),
    };

    /** Upstream's /init prompt (codex-rs/tui/assets/prompt_for_init_command.md, Apache-2.0). */
    private static final String INIT_PROMPT =
        "Generate a file named AGENTS.md that serves as a contributor guide for this repository.\n"
        + "Before writing, check whether AGENTS.md already exists in the current working directory. If it does, do not overwrite or modify it.\n"
        + "Your goal is to produce a clear, concise, and well-structured document with descriptive headings and actionable explanations for each section.\n"
        + "Follow the outline below, but adapt as needed — add sections if relevant, and omit those that do not apply to this project.\n\n"
        + "Document Requirements\n\n"
        + "- Title the document \"Repository Guidelines\".\n"
        + "- Use Markdown headings (#, ##, etc.) for structure.\n"
        + "- Keep the document concise. 200-400 words is optimal.\n"
        + "- Keep explanations short, direct, and specific to this repository.\n"
        + "- Provide examples where helpful (commands, directory paths, naming patterns).\n"
        + "- Maintain a professional, instructional tone.\n\n"
        + "Recommended Sections\n\n"
        + "Project Structure & Module Organization\n\n"
        + "- Outline the project structure, including where the source code, tests, and assets are located.\n\n"
        + "Build, Test, and Development Commands\n\n"
        + "- List key commands for building, testing, and running locally (e.g., npm test, make build).\n"
        + "- Briefly explain what each command does.\n\n"
        + "Coding Style & Naming Conventions\n\n"
        + "- Specify indentation rules, language-specific style preferences, and naming patterns.\n"
        + "- Include any formatting or linting tools used.\n\n"
        + "Testing Guidelines\n\n"
        + "- Identify testing frameworks and coverage requirements.\n"
        + "- State test naming conventions and how to run tests.\n\n"
        + "Commit & Pull Request Guidelines\n\n"
        + "- Summarize commit message conventions found in the project’s Git history.\n"
        + "- Outline pull request requirements (descriptions, linked issues, screenshots, etc.).\n\n"
        + "(Optional) Add other sections if relevant, such as Security & Configuration Tips, Architecture Overview, or Agent-Specific Instructions.\n";

    private final CodexChatActivity mActivity;

    SlashCommands(CodexChatActivity activity) { mActivity = activity; }

    private static Command find(String name) {
        for (Command c : ALL) if (c.name.equals(name) || name.equals(c.alias)) return c;
        return null;
    }

    private static String word(String text) {
        int sp = 1;
        while (sp < text.length() && !Character.isWhitespace(text.charAt(sp))) sp++;
        return text.substring(1, sp).toLowerCase(Locale.ROOT);
    }

    /** Whether the text is a command (or a shell command) rather than a message. */
    boolean isCommand(String text) {
        if (text.startsWith("!")) return text.length() > 1;
        return text.startsWith("/") && find(word(text)) != null;
    }

    /** The commands for the menu while "/prefix" is being typed (nothing once there is a space). */
    List<Command> matches(String text) {
        List<Command> out = new ArrayList<>();
        if (!text.startsWith("/")) return out;
        for (int i = 1; i < text.length(); i++) if (Character.isWhitespace(text.charAt(i))) return out;
        String p = text.substring(1).toLowerCase(Locale.ROOT);
        for (Command c : ALL) {
            if (c.name.startsWith(p) || (c.alias != null && c.alias.startsWith(p))) out.add(c);
        }
        return out;
    }

    /** Runs a command; true if it was taken (the box is cleared), false to keep the text. */
    boolean run(String text) {
        if (text.startsWith("!")) return shell(text.substring(1).trim());
        String name = word(text);
        String arg = text.substring(1 + name.length()).trim();
        Command c = find(name);
        if (c == null) return false;
        switch (c.name) {
            case "new": mActivity.newChat(); return true;
            case "model": mActivity.mModels.pickModel(); return true;
            case "approvals": mActivity.mApprovals.pickMode(); return true;
            case "folder": mActivity.mFolder.pickFolder(); return true;
            case "search": mActivity.openChatSearch(arg); return true;
            case "compact": return compact();
            case "review": return review(arg);
            case "init": return init();
            case "fork": return fork();
            case "rename": return rename(arg);
            default: return false;
        }
    }

    /** The open chat, loaded, with no turn running; or a toast saying why not. */
    private boolean idleChat(String what) {
        if (!mActivity.ready()) return false;
        if (mActivity.mThreadId == null) { mActivity.toast("Nothing to " + what + " yet"); return false; }
        if (mActivity.busy()) { mActivity.toast("Wait for Codex to finish, or stop it"); return false; }
        return true;
    }

    private boolean compact() {
        if (!idleChat("compact")) return false;
        mActivity.expectTurn();
        mActivity.withThread(chat -> mActivity.client().request("thread/compact/start",
            obj("threadId", chat.id), (r, e) -> mActivity.turnRequested(chat, r, e)));
        return true;
    }

    private boolean review(String focus) {
        if (!mActivity.ready()) return false;
        if (mActivity.busy()) { mActivity.toast("Wait for Codex to finish, or stop it"); return false; }
        mActivity.expectTurn();
        mActivity.ensureThread(chat -> mActivity.applyMode(chat, () -> {
            JSONObject target = new JSONObject();
            if (focus.isEmpty()) {
                put(target, "type", "uncommittedChanges");
            } else {
                put(target, "type", "custom");
                put(target, "instructions", focus);
            }
            JSONObject p = obj("threadId", chat.id);
            put(p, "target", target);
            mActivity.client().request("review/start", p, (r, e) -> mActivity.turnRequested(chat, r, e));
        }));
        return true;
    }

    private boolean init() {
        String cwd = mActivity.mFolder.mCwd;
        if (cwd != null && new File(cwd, "AGENTS.md").exists()) {
            mActivity.toast("This folder already has an AGENTS.md");
            return true;
        }
        return mActivity.sendText(INIT_PROMPT);
    }

    private boolean fork() {
        if (!idleChat("fork")) return false;
        mActivity.withThread(chat -> mActivity.client().request("thread/fork", obj("threadId", chat.id), (r, e) -> {
            JSONObject t = r == null ? null : r.optJSONObject("thread");
            String id = str(t, "id");
            if (id == null) { mActivity.toast("Could not fork: " + message(e)); return; }
            if (chat != mActivity.mChat) { mActivity.toast("Forked: the copy is in the chat list"); return; }
            mActivity.resume(id);
            mActivity.toast("Forked: this is the copy");
        }));
        return true;
    }

    private boolean rename(String name) {
        if (name.isEmpty()) { mActivity.toast("Type a name after /rename"); return false; }
        if (!mActivity.ready()) return false;
        if (mActivity.mThreadId == null) { mActivity.toast("Nothing to rename yet"); return false; }
        mActivity.withThread(chat -> {
            JSONObject p = obj("threadId", chat.id);
            put(p, "name", name);
            mActivity.client().request("thread/name/set", p, (r, e) -> {
                if (r == null) { mActivity.toast("Could not rename: " + message(e)); return; }
                if (chat == mActivity.mChat) mActivity.setThreadName(name);
            });
        });
        return true;
    }

    /** "!ls": runs in the chat's folder, unsandboxed, and shows up in the chat like Codex's own. */
    private boolean shell(String command) {
        if (command.isEmpty() || !mActivity.ready()) return false;
        boolean idle = !mActivity.busy();
        if (idle) mActivity.expectTurn();
        mActivity.ensureThread(chat -> {
            JSONObject p = obj("threadId", chat.id);
            put(p, "command", command);
            mActivity.client().request("thread/shellCommand", p, (r, e) -> {
                if (idle) mActivity.turnRequested(chat, r, e);
                else if (r == null) mActivity.toast("Could not run it: " + message(e));
            });
        });
        return true;
    }
}
