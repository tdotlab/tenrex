package com.termux.app.codex;

import android.content.Context;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** A chat screen on a fake Codex, started and signed in. */
@RunWith(RobolectricTestRunner.class)
public abstract class ChatTestCase {

    @Rule public final TemporaryFolder mTmp = new TemporaryFolder();

    FakeCodex mCodex;
    ActivityController<TestActivity> mController;
    TestActivity mChat;

    @Before public void setUpCodex() throws Exception {
        Field one = CodexClient.class.getDeclaredField("sInstance");
        one.setAccessible(true);
        one.set(null, null); // it lives as long as the app; here, as long as the test
        mCodex = new FakeCodex(mTmp.getRoot());
        Context ctx = RuntimeEnvironment.getApplication();
        Files.write(new File(CodexOverlay.prefix() + "/var/lib/cdxlab/overlay.stamp").toPath(),
            CodexOverlay.stampFor(ctx).getBytes(StandardCharsets.UTF_8));
    }

    @After public void tearDownCodex() throws Exception { mCodex.close(); }

    void open() {
        mController = Robolectric.buildActivity(TestActivity.class).setup();
        mChat = mController.get();
        FakeCodex.until("Codex is ready", () -> CodexClient.get().getState() == CodexClient.State.READY
            && mCodex.count("account/rateLimits/read") > 0);
        FakeCodex.settle();
    }

    /** Opens a chat that exists already. */
    void resume(String id, String answer) throws Exception {
        mChat.resume(id);
        mCodex.reply(mCodex.expect("thread/resume"), answer);
        FakeCodex.until("the chat is open", () -> mChat.mTranscript != null && !bannerShown());
    }

    boolean bannerShown() { return field("mBanner", android.view.View.class).getVisibility() == android.view.View.VISIBLE; }

    <T> T field(String name, Class<T> type) {
        try {
            Field f = CodexChatActivity.class.getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(mChat));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    String box() { return field("mComposer", Composer.class).mInput.getText().toString(); }

    void type(String text) { field("mComposer", Composer.class).mInput.setText(text); }

    /** The mode picked in the sheet, by its label. */
    void mode(int which) throws Exception {
        android.content.SharedPreferences p = mChat.getSharedPreferences("codexlab", 0);
        p.edit().putInt("mode", which).commit();
        Field f = ApprovalMode.class.getDeclaredField("mMode");
        f.setAccessible(true);
        f.set(mChat.mApprovals, which);
    }

    static String said(JSONObject turnStart) {
        return FakeCodex.params(turnStart).optJSONArray("input").optJSONObject(0).optString("text");
    }

    boolean shows(String text) {
        for (ChatItem c : mChat.mTranscript.all()) if (c.text.toString().contains(text)) return true;
        return false;
    }
}
