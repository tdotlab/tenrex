package com.termux.app.codex;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The approval mode shown is the one Codex runs with. */
public class ApprovalModeTest extends ChatTestCase {

    private static final int DEFAULT = 0, ASK = 1, FULL = 2;

    private static final String CODEX_DEFAULTS = "{\"thread\":{\"id\":\"probe\"},\"approvalPolicy\":\"on-request\","
        + "\"sandbox\":" + FakeCodex.READ_ONLY + ",\"activePermissionProfile\":{\"id\":\":read-only\"}}";

    /** Answers the question for Codex's own defaults, if it is asked, and returns the turn. */
    private JSONObject turnAfterDefaults() throws Exception {
        JSONObject probe = mCodex.expect("thread/start");
        assertTrue("must not be saved as a chat", FakeCodex.params(probe).optBoolean("ephemeral"));
        assertFalse(FakeCodex.params(probe).has("approvalPolicy"));
        mCodex.reply(probe, CODEX_DEFAULTS);
        return mCodex.expect("turn/start");
    }

    private static String sandbox(JSONObject turn) {
        JSONObject p = FakeCodex.params(turn);
        if (!p.isNull("permissions")) return p.optString("permissions");
        JSONObject s = p.optJSONObject("sandboxPolicy");
        return s == null ? null : s.optString("type");
    }

    private static String approval(JSONObject turn) { return FakeCodex.params(turn).optString("approvalPolicy", null); }

    private void finish(JSONObject turn, String id) throws Exception {
        mCodex.reply(turn, FakeCodex.turn(id));
        mCodex.tell("turn/completed", "{\"threadId\":\"t1\",\"turn\":{\"id\":\"" + id + "\",\"status\":\"completed\"}}");
        FakeCodex.until("the turn is over", () -> !mChat.busy());
    }

    @Test public void backToDefaultTakesFullAccessAway() throws Exception {
        open();
        mode(FULL);
        mChat.sendText("one");
        JSONObject start = mCodex.expect("thread/start");
        assertEquals("danger-full-access", FakeCodex.params(start).optString("sandbox"));
        mCodex.reply(start, FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        JSONObject turn = mCodex.expect("turn/start");
        assertEquals("never", approval(turn));
        finish(turn, "a");

        mode(DEFAULT);
        mChat.sendText("two");
        turn = turnAfterDefaults();
        assertEquals("on-request", approval(turn));
        assertEquals(":read-only", sandbox(turn));
    }

    @Test public void askFirstTakesFullAccessAwayToo() throws Exception {
        open();
        resume("t1", FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        mode(ASK);
        mChat.sendText("one");
        JSONObject turn = turnAfterDefaults();
        assertEquals("untrusted", approval(turn));
        assertEquals(":read-only", sandbox(turn));
    }

    /** Codex keeps the policy in the chat's file: one from last week still has it. */
    @Test public void oldChatWithFullAccessLosesItInDefault() throws Exception {
        open();
        resume("t1", FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        mChat.sendText("one");
        JSONObject turn = turnAfterDefaults();
        assertEquals("on-request", approval(turn));
        assertEquals(":read-only", sandbox(turn));
    }

    @Test public void strictestWhenCodexWillNotTell() throws Exception {
        open();
        resume("t1", FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        mChat.sendText("one");
        mCodex.error(mCodex.expect("thread/start"), "no");
        JSONObject turn = mCodex.expect("turn/start");
        assertEquals("on-request", approval(turn));
        assertEquals("readOnly", sandbox(turn));
    }

    @Test public void reviewGetsTheModeAsWell() throws Exception {
        open();
        resume("t1", FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        mChat.mSlash.run("/review");
        mCodex.reply(mCodex.expect("thread/start"), CODEX_DEFAULTS);
        JSONObject set = mCodex.expect("thread/settings/update");
        assertEquals("on-request", approval(set));
        assertEquals(":read-only", sandbox(set));
        mCodex.reply(set, "{}");
        mCodex.expect("review/start");
    }

    @Test public void defaultLeavesAnOrdinaryChatAlone() throws Exception {
        open();
        mChat.sendText("one");
        JSONObject start = mCodex.expect("thread/start");
        assertFalse(FakeCodex.params(start).has("approvalPolicy"));
        mCodex.reply(start, FakeCodex.thread("t1"));
        JSONObject turn = mCodex.expect("turn/start");
        assertNull(approval(turn));
        assertNull(sandbox(turn));
        assertEquals("only the chat itself", 1, mCodex.count("thread/start"));
    }

    /** config.toml may ask for full access: then Default means that, and nothing is asked. */
    @Test public void configWithFullAccessStays() throws Exception {
        open();
        mChat.sendText("one");
        mCodex.reply(mCodex.expect("thread/start"), FakeCodex.threadWith("t1", "never", FakeCodex.FULL));
        JSONObject turn = mCodex.expect("turn/start");
        assertFalse("on-request".equals(approval(turn)));
        assertFalse("readOnly".equals(sandbox(turn)));
        assertEquals(1, mCodex.count("thread/start"));
    }
}
