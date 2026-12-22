package com.termux.app.codex;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONObject;
import org.junit.Test;
import org.robolectric.Robolectric;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The seams that used to show: the terminal, sharing, crashes, the notification, thinking. */
public class OneAppTest extends ChatTestCase {

    private static void texts(View v, List<String> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView && ((TextView) v).length() > 0) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), out);
    }

    private List<String> screen() {
        FakeCodex.settle();
        List<String> out = new ArrayList<>();
        texts(field("mRoot", View.class), out);
        return out;
    }

    private static View find(View v, String text) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = find(((ViewGroup) v).getChildAt(i), text);
            if (f != null) return f;
        }
        return null;
    }

    private void tap(String text) {
        View v = find(field("mRoot", View.class), text);
        if (v == null) throw new AssertionError(text + " is not on screen: " + screen());
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        v.performClick();
    }

    private static String item(String type, String id, String more) {
        return "{\"type\":\"" + type + "\",\"id\":\"" + id + "\"" + more + "}";
    }

    private static final String WORK = "{\"thread\":{\"id\":\"t1\",\"turns\":[{\"id\":\"u1\",\"status\":\"completed\",\"items\":["
        + item("reasoning", "r1", ",\"summary\":[\"**Looking around**\\n\\nThe *folder* first.\"],\"content\":[]")
        + "," + item("commandExecution", "c1", ",\"command\":\"ls\",\"commandActions\":[],\"status\":\"completed\",\"exitCode\":0,\"aggregatedOutput\":\"\"")
        + "," + item("reasoning", "r2", ",\"summary\":[\"**Adding up**\"],\"content\":[]")
        + "," + item("agentMessage", "m1", ",\"text\":\"Done.\",\"phase\":\"final_answer\"") + "]}]},\"cwd\":\"/x\"}";

    @Test public void thinkingIsPartOfTheWorkAndReadsAsText() throws Exception {
        open();
        resume("t1", WORK);
        assertFalse(String.join("|", screen()).contains("Looking around"));
        tap("Ran 1 command");
        String open = String.join("|", screen());
        assertTrue(open, open.contains("Looking around\nThe folder first.") && open.contains("Adding up"));
        assertFalse(open, open.contains("**"));
        tap("Ran 1 command");
        assertFalse(String.join("|", screen()).contains("Adding up"));
    }

    @Test public void alwaysShowThinking() throws Exception {
        open();
        resume("t1", WORK);
        mChat.getSharedPreferences("codexlab", 0).edit().putBoolean("showThinking", true).commit();
        mChat.mTranscript.thinkingChanged();
        String s = String.join("|", screen());
        assertTrue(s, s.contains("Looking around") && s.contains("Adding up") && !s.contains("|ls"));
        tap("Ran 1 command"); // open, everything is there once
        List<ChatItem> rows = mChat.mTranscript.mItems;
        assertEquals(5, rows.size());
        assertEquals(ChatItem.COMMAND, rows.get(2).kind);
        tap("Ran 1 command");
        assertEquals(4, mChat.mTranscript.mItems.size());
        mChat.getSharedPreferences("codexlab", 0).edit().putBoolean("showThinking", false).commit();
        mChat.mTranscript.thinkingChanged();
        assertEquals(2, mChat.mTranscript.mItems.size());
    }

    /** Thinking that arrives in a closed group goes under what is showing already, not past it. */
    @Test public void liveThinkingLandsInItsGroup() throws Exception {
        mCodexPrefs(true);
        open();
        resume("t1", FakeCodex.thread("t1"));
        for (String m : new String[]{
            "{\"method\":\"turn/started\",\"params\":{\"threadId\":\"t1\",\"turn\":{\"id\":\"u1\"}}}",
            started(item("reasoning", "r1", ",\"summary\":[],\"content\":[]")),
            "{\"method\":\"item/reasoning/summaryTextDelta\",\"params\":{\"threadId\":\"t1\",\"turnId\":\"u1\",\"itemId\":\"r1\",\"delta\":\"First thought\"}}",
            started(item("commandExecution", "c1", ",\"command\":\"ls\",\"commandActions\":[],\"status\":\"inProgress\"")),
            started(item("reasoning", "r2", ",\"summary\":[],\"content\":[]"))}) mCodex.run().write(new JSONObject(m));
        FakeCodex.until("it is there", () -> shows("First thought") && mChat.mTranscript.mItems.size() == 3);
        List<ChatItem> rows = mChat.mTranscript.mItems;
        assertEquals(ChatItem.GROUP, rows.get(0).kind);
        assertEquals("r1", rows.get(1).id);
        assertEquals("r2", rows.get(2).id);
        assertTrue(CodexClient.get().working() > 0);
        assertEquals("Codex is working", Status.title());
    }

    private void mCodexPrefs(boolean thinking) {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("codexlab", 0).edit().putBoolean("showThinking", thinking).commit();
    }

    private static String started(String item) {
        return "{\"method\":\"item/started\",\"params\":{\"threadId\":\"t1\",\"turnId\":\"u1\",\"item\":" + item + "}}";
    }

    @Test public void sharedTextWaitsInTheBox() throws Exception {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "a recipe");
        mController = Robolectric.buildActivity(TestActivity.class, share).setup();
        mChat = mController.get();
        FakeCodex.settle();
        assertEquals("a recipe", box());
        mChat.showTab(true, true);
        mController.newIntent(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "and another"));
        assertEquals("a recipe\n\nand another", box());
        assertFalse(mChat.mTerminalTab);
    }

    @Test public void anotherAppCannotHaveUsAttachOurOwnFiles() throws Exception {
        open();
        mController.newIntent(new Intent(Intent.ACTION_SEND).setType("*/*")
            .putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse("file:///data/data/com.tenrex/files/home/.codex/auth.json")));
        FakeCodex.settle();
        assertFalse(field("mComposer", Composer.class).copying());
        assertTrue(field("mComposer", Composer.class).attachments().isEmpty());
    }

    @Test public void theShortcutOpensTheTerminal() throws Exception {
        open();
        assertFalse(mChat.mFake.shown);
        mController.newIntent(new Intent("com.tenrex.app.TERMINAL"));
        assertTrue(mChat.mTerminalTab && mChat.mFake.shown);
        assertTrue(screen().contains("Terminal 1"));
        mChat.onBackPressed();
        assertFalse(mChat.mTerminalTab || mChat.mFake.shown);
    }

    @Test public void theTabItWasOnComesBack() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("codexlab", 0).edit().putBoolean("terminalTab", true).commit();
        open();
        assertTrue(mChat.mTerminalTab && mChat.mFake.shown);
    }

    @Test public void aCrashIsShownBeforeAnythingElseStarts() throws Exception {
        Crash.save(org.robolectric.RuntimeEnvironment.getApplication(), Thread.currentThread(), new IllegalStateException("boom"));
        mController = Robolectric.buildActivity(TestActivity.class).setup();
        mChat = mController.get();
        String s = String.join("|", screen());
        assertTrue(s, s.contains("Tenrex crashed last time") && s.contains("boom"));
        assertFalse(s, s.toLowerCase().contains("termux.dev"));
        assertNull(mCodex.run());
        tap("Carry on");
        FakeCodex.until("Codex starts", () -> CodexClient.get().getState() == CodexClient.State.READY);
        assertNull(Crash.last(mChat));
    }

    @Test public void commandsWithoutTheShellAroundThem() {
        String sh = "/data/data/com.tenrex/files/usr/bin/bash -lc ";
        assertEquals("ls -la ~ | head", Ui.command(sh + "'ls -la ~ | head'"));
        assertEquals("ls", Ui.command(sh + "ls"));
        assertEquals("echo \"it's $HOME\"", Ui.command(sh + "\"echo \\\"it's \\$HOME\\\"\""));
        assertEquals("echo 'a b'", Ui.command(sh + "'echo '\"'\"'a b'\"'\"''"));
        assertEquals(sh + "'ls' more", Ui.command(sh + "'ls' more"));
        assertEquals("git status", Ui.command("git status"));
        assertEquals("The question is room", Ui.plain("The question is *room*"));
    }

    @Test public void theNotificationInWords() {
        assertEquals("Tap to open", Status.text(0, 0, false, false));
        assertEquals("1 terminal open", Status.text(1, 0, false, false));
        assertEquals("2 terminals open · 1 background program · SSH is on · keeping the phone awake", Status.text(2, 1, true, true));
        assertEquals("SSH is on", Status.text(0, 0, true, false));
    }

    @Test public void theNotificationSaysCodexWaits() throws Exception {
        open();
        assertEquals("Codex is ready", Status.title());
        resume("t1", FakeCodex.thread("t1"));
        mCodex.run().write(new JSONObject("{\"id\":77,\"method\":\"item/commandExecution/requestApproval\",\"params\":{\"threadId\":\"t1\",\"turnId\":\"u1\",\"itemId\":\"c1\",\"command\":\"ls\"}}"));
        FakeCodex.until("it asks", () -> CodexClient.get().asking() == 1);
        assertEquals("Codex is waiting for your answer", Status.title());
    }
}
