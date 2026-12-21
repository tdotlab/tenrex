package com.termux.app.codex;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Answers for a chat the user has left, and messages sent while a chat is still being made. */
public class ChatSwitchTest extends ChatTestCase {

    private static String of(JSONObject request) { return FakeCodex.params(request).optString("threadId"); }

    private static String done(String text) {
        return "{\"id\":\"old\",\"status\":\"completed\",\"items\":[{\"type\":\"agentMessage\",\"id\":\"m1\",\"text\":\"" + text + "\"}]}";
    }

    @Test public void leavingBeforeTheTurnStartsLeavesTheOtherChatAlone() throws Exception {
        open();
        resume("t1", FakeCodex.thread("t1"));
        mChat.sendText("one");
        JSONObject turn = mCodex.expect("turn/start");
        resume("t2", FakeCodex.thread("t2", done("two's answer")));
        mCodex.reply(turn, FakeCodex.turn("a"));
        FakeCodex.settle();
        assertFalse("t2 has nothing running", mChat.busy());
        mChat.sendText("two");
        assertEquals("a new turn, not a word into t1's", "t2", of(mCodex.expect("turn/start")));
        assertEquals(0, mCodex.count("turn/steer"));
    }

    @Test public void leavingWhileTheChatIsMadeSendsTheMessageAnyway() throws Exception {
        open();
        mChat.sendText("one");
        JSONObject start = mCodex.expect("thread/start");
        resume("t2", FakeCodex.thread("t2", done("two's answer")));
        mCodex.reply(start, FakeCodex.thread("t1"));
        JSONObject turn = mCodex.expect("turn/start");
        assertEquals("t1", of(turn));
        assertEquals("one", said(turn));
        assertEquals("t2 stays open", "t2", mChat.mThreadId);
        assertFalse(mChat.busy());
        assertEquals("t2", mChat.getSharedPreferences("codexlab", 0).getString("lastThread", null));
    }

    @Test public void twoQuickMessagesMakeOneChat() throws Exception {
        open();
        mChat.sendText("one");
        mChat.sendText("two");
        mCodex.reply(mCodex.expect("thread/start"), FakeCodex.thread("t1"));
        JSONObject first = mCodex.expect("turn/start"), second = mCodex.expect("turn/start");
        assertEquals("one", said(first));
        assertEquals("two", said(second));
        assertEquals("t1", of(second));
        assertEquals(1, mCodex.count("thread/start"));
    }

    @Test public void aFailedStartGivesBothMessagesBack() throws Exception {
        open();
        mChat.sendText("one");
        mChat.sendText("two");
        type("three");
        mCodex.error(mCodex.expect("thread/start"), "no room");
        FakeCodex.until("they are back", () -> box().contains("one"));
        assertEquals("one\n\ntwo\n\nthree", box());
        assertFalse(mChat.busy());
    }

    @Test public void theChatLeftStaysOutOfANewOne() throws Exception {
        open();
        resume("t1", FakeCodex.thread("t1"));
        mChat.sendText("one");
        mCodex.reply(mCodex.expect("turn/start"), FakeCodex.turn("a"));
        FakeCodex.settle();
        mChat.newChat();
        mChat.sendText("hello");
        mCodex.expect("thread/start"); // no answer yet: the new chat has no id
        assertNull(mChat.mThreadId);
        mCodex.tell("item/completed", "{\"threadId\":\"t1\",\"turnId\":\"a\",\"item\":{\"type\":\"agentMessage\",\"id\":\"m\",\"text\":\"for t1\"}}");
        FakeCodex.settle();
        assertFalse(shows("for t1"));
    }

    @Test public void aChatOpenedTwiceShowsOnce() throws Exception {
        open();
        mChat.resume("t1");
        JSONObject first = mCodex.expect("thread/resume");
        mChat.resume("t2");
        JSONObject between = mCodex.expect("thread/resume");
        mChat.resume("t1");
        JSONObject second = mCodex.expect("thread/resume");
        String t1 = FakeCodex.thread("t1", "{\"id\":\"x\",\"status\":\"failed\",\"items\":[],\"error\":{\"message\":\"broke\"}}");
        mCodex.reply(first, t1);
        mCodex.reply(between, FakeCodex.thread("t2"));
        mCodex.reply(second, t1);
        FakeCodex.settle();
        assertEquals(1, mChat.mTranscript.all().size());
    }

    private static final String APPROVAL = "{\"threadId\":\"t1\",\"turnId\":\"a\",\"itemId\":\"c\",\"command\":\"make\",\"availableDecisions\":[\"accept\",\"decline\"]}";

    @Test public void aQuestionFromAnotherChatWaitsForTheUser() throws Exception {
        open();
        resume("t1", FakeCodex.thread("t1"));
        resume("t2", FakeCodex.thread("t2"));
        mCodex.ask(7, "item/commandExecution/requestApproval", APPROVAL);
        FakeCodex.settle();
        assertNull("not refused behind the user's back", mCodex.answer(7));

        resume("t1", FakeCodex.thread("t1"));
        mCodex.ask(7, "item/commandExecution/requestApproval", APPROVAL); // the server repeats it
        mCodex.ask(7, "item/commandExecution/requestApproval", APPROVAL);
        FakeCodex.until("the card is there", () -> shows("make"));
        FakeCodex.settle();
        int cards = 0;
        for (ChatItem c : mChat.mTranscript.all()) if (c.kind == ChatItem.APPROVAL) cards++;
        assertEquals(1, cards);
    }

    @Test public void aQuestionWithTheScreenClosedWaitsToo() throws Exception {
        open();
        resume("t1", FakeCodex.thread("t1"));
        mController.pause().stop().destroy();
        mCodex.ask(7, "item/commandExecution/requestApproval", APPROVAL);
        mCodex.ask(8, "item/tool/call", "{\"threadId\":\"t1\"}"); // nobody will ever answer this one
        FakeCodex.until("the other is refused", () -> mCodex.answer(8) != null);
        assertNull(mCodex.answer(7));
    }

    @Test public void compactAndShellGoToTheirOwnChat() throws Exception {
        open();
        assertTrue(mChat.mSlash.run("!ls"));
        JSONObject start = mCodex.expect("thread/start");
        resume("t2", FakeCodex.thread("t2"));
        mCodex.reply(start, FakeCodex.thread("t1"));
        JSONObject sh = mCodex.expect("thread/shellCommand");
        assertEquals("t1", of(sh));
        mCodex.reply(sh, "{}");
        FakeCodex.settle();
        assertFalse(mChat.busy());
    }
}
