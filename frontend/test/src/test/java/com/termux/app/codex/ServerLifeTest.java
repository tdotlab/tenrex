package com.termux.app.codex;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Codex stopping and starting again under the chat. */
public class ServerLifeTest extends ChatTestCase {

    private static CodexClient.State state() { return CodexClient.get().getState(); }

    private int alive() {
        int n = 0;
        synchronized (mCodex) { for (FakeCodex.Run r : mCodex.runs) if (!r.over) n++; }
        return n;
    }

    @Test public void restartWhileStartingLeavesOneCodex() throws Exception {
        String hello = mCodex.routine.remove("initialize");
        mController = org.robolectric.Robolectric.buildActivity(TestActivity.class).setup();
        mChat = mController.get();
        mCodex.expect("initialize"); // no answer: it is still starting
        mCodex.routine.put("initialize", hello);
        mChat.restartCodex();
        FakeCodex.until("the second one is ready", () -> state() == CodexClient.State.READY);
        FakeCodex.settle();
        assertEquals(2, mCodex.runs.size());
        assertEquals(1, alive());
        mChat.sendText("one");
        mCodex.expect("thread/start"); // and it is the one we talk to
    }

    @Test public void codexThatRefusesIsStopped() throws Exception {
        mCodex.routine.remove("initialize");
        mController = org.robolectric.Robolectric.buildActivity(TestActivity.class).setup();
        mChat = mController.get();
        mCodex.error(mCodex.expect("initialize"), "bad config");
        FakeCodex.until("it is reported", () -> state() == CodexClient.State.EXITED);
        FakeCodex.until("it is gone", () -> alive() == 0);
        assertTrue(CodexClient.get().getStateDetail().contains("bad config"));
    }

    @Test public void aStopWhileAChatOpensKeepsTheChat() throws Exception {
        open();
        mChat.getSharedPreferences("codexlab", 0).edit().putString("lastThread", "t1").commit();
        mChat.resume("t1");
        mCodex.expect("thread/resume");
        mCodex.run().die();
        FakeCodex.until("it is noticed", () -> state() == CodexClient.State.EXITED);
        FakeCodex.settle();
        assertEquals("t1", mChat.mThreadId);
        assertEquals("t1", mChat.getSharedPreferences("codexlab", 0).getString("lastThread", null));
        mChat.restartCodex();
        JSONObject again = mCodex.expect("thread/resume");
        assertEquals("t1", FakeCodex.params(again).optString("threadId"));
    }

    @Test public void aStopMidMessageGivesItBack() throws Exception {
        open();
        resume("t1", FakeCodex.thread("t1"));
        mChat.sendText("important");
        mCodex.expect("turn/start");
        type("next");
        mCodex.run().die();
        FakeCodex.until("it is noticed", () -> state() == CodexClient.State.EXITED);
        FakeCodex.until("the text is back", () -> box().startsWith("important"));
        assertEquals("important\n\nnext", box());
        assertFalse(mChat.busy());
    }

    @Test public void aStopBeforeTheAccountIsKnownIsNotASignIn() throws Exception {
        String account = mCodex.routine.remove("account/read");
        mController = org.robolectric.Robolectric.buildActivity(TestActivity.class).setup();
        mChat = mController.get();
        mCodex.expect("account/read");
        mCodex.routine.put("account/read", account);
        mChat.getSharedPreferences("codexlab", 0).edit().putString("lastThread", "t1").commit();
        mCodex.run().die();
        FakeCodex.until("it is noticed", () -> state() == CodexClient.State.EXITED);
        FakeCodex.settle();
        mChat.restartCodex();
        assertEquals("t1", FakeCodex.params(mCodex.expect("thread/resume")).optString("threadId"));
    }
}
