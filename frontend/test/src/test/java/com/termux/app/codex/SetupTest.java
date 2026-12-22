package com.termux.app.codex;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.AssetManager;
import android.os.Looper;

import com.termux.shared.termux.TermuxConstants;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** The first launch and an update, from an APK with a very small Linux side. */
@RunWith(RobolectricTestRunner.class)
public class SetupTest {

    @Rule public final TemporaryFolder mTmp = new TemporaryFolder();
    private Context mCtx;
    private File mPrefix;
    private long mRoom = 10L << 30;

    @Before public void setUp() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File files = app.getFilesDir();
        mPrefix = new File(files, "usr");
        TermuxConstants.TERMUX_PREFIX_DIR_PATH = mPrefix.getPath();
        TermuxConstants.TERMUX_HOME_DIR_PATH = new File(files, "home").getPath();
        Field step = Setup.class.getDeclaredField("sStep");
        step.setAccessible(true);
        step.set(null, Setup.Step.IDLE);
    }

    private void apk(String system) throws Exception {
        ByteArrayOutputStream boot = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(boot)) {
            put(z, "bin/sh", system);
            put(z, "etc/motd", "hello\n");
            put(z, "SYMLINKS.txt", "sh\u2190./bin/bash\n");
        }
        File apk = mTmp.newFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(apk))) {
            stored(z, "assets/bootstrap.zip", boot.toByteArray());
            put(z, "assets/sizes.properties", "system=2000000\n");
            put(z, "assets/cdxlab/overlay.txt", "644 14 share/first\n755 21 bin/codex\n");
            put(z, "assets/cdxlab/prefix/share/first", "not a program\n");
            put(z, "assets/cdxlab/prefix/bin/codex", "#!/bin/sh\necho codex\n");
        }
        AssetManager assets = AssetManager.class.getConstructor().newInstance();
        AssetManager.class.getMethod("addAssetPath", String.class).invoke(assets, apk.getPath());
        Context app = RuntimeEnvironment.getApplication();
        mCtx = new ContextWrapper(app) {
            @Override public AssetManager getAssets() { return assets; }
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() {
                return new File(app.getFilesDir().getPath()) {
                    @Override public long getUsableSpace() { return mRoom; }
                };
            }
        };
    }

    private static void put(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void stored(ZipOutputStream z, String name, byte[] data) throws Exception {
        CRC32 crc = new CRC32();
        crc.update(data);
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCrc(crc.getValue());
        z.putNextEntry(e);
        z.write(data);
    }

    private String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(mPrefix, rel).toPath()), StandardCharsets.UTF_8);
    }

    /** Runs it to its end and says which steps it went through. */
    private List<Setup.Step> run() throws Exception {
        List<Setup.Step> steps = new ArrayList<>();
        Setup.Listener l = () -> { if (steps.isEmpty() || steps.get(steps.size() - 1) != Setup.step()) steps.add(Setup.step()); };
        Setup.listen(l);
        Setup.start(mCtx);
        long end = System.currentTimeMillis() + 10_000;
        while (Setup.running()) {
            assertTrue("setup never ended: " + Setup.log(), System.currentTimeMillis() < end);
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(1);
        }
        shadowOf(Looper.getMainLooper()).idle();
        Setup.unlisten(l);
        return steps;
    }

    @Test public void firstLaunch() throws Exception {
        apk("the shell\n");
        assertFalse(Setup.ready(mCtx));
        run();
        assertEquals(Setup.problem() + Setup.log(), Setup.Step.DONE, Setup.step());
        assertFalse(Setup.updating());
        assertTrue(Setup.systemReady());
        assertEquals(CodexOverlay.stampFor(mCtx), read("var/lib/cdxlab/overlay.stamp"));
        assertEquals("the shell\n", read("bin/sh"));
        assertEquals("#!/bin/sh\necho codex\n", read("bin/codex"));
        assertFalse(new File(mPrefix.getPath() + "-staging").exists());
    }

    /** 0.7 is there, with things of the person's own in it: only Codex and our files change. */
    @Test public void anUpdateKeepsEverythingElse() throws Exception {
        apk("a newer shell\n");
        File bin = new File(mPrefix, "bin");
        assertTrue(bin.mkdirs());
        Files.write(new File(bin, "codex").toPath(), "old".getBytes());
        Files.write(new File(bin, "sh").toPath(), "their shell\n".getBytes());
        File home = new File(CodexOverlay.home());
        assertTrue(home.mkdirs());
        Files.write(new File(home, "notes").toPath(), "mine".getBytes());
        List<Setup.Step> steps = run();
        assertEquals(Setup.problem() + Setup.log(), Setup.Step.DONE, Setup.step());
        assertTrue(Setup.updating());
        assertFalse(steps.contains(Setup.Step.SYSTEM));
        assertEquals("their shell\n", read("bin/sh"));
        assertEquals("#!/bin/sh\necho codex\n", read("bin/codex"));
        assertEquals("mine", new String(Files.readAllBytes(new File(home, "notes").toPath())));
    }

    @Test public void noRoomStopsBeforeAnythingIsUnpacked() throws Exception {
        apk("the shell\n");
        mRoom = 5_000_000;
        run();
        assertEquals(Setup.Step.FAILED, Setup.step());
        assertTrue(Setup.needsRoom());
        assertEquals("Not enough free storage", Setup.problem());
        assertFalse(mPrefix.exists());
        mRoom = 10L << 30; // some was cleared
        run();
        assertEquals(Setup.Step.DONE, Setup.step());
    }

    /** A small phone may have no room for two of them at once, only for one after the other. */
    @Test public void aTightUpdateTakesTheOldCodexOutFirst() throws Exception {
        apk("a newer shell\n");
        File bin = new File(mPrefix, "bin");
        assertTrue(bin.mkdirs());
        Files.write(new File(bin, "codex").toPath(), new byte[3_000_000]);
        mRoom = (40L << 20) - 1_000_000;
        run();
        assertEquals(Setup.problem(), Setup.Step.DONE, Setup.step());
        assertEquals("#!/bin/sh\necho codex\n", read("bin/codex"));
        Files.write(new File(bin, "codex").toPath(), new byte[3_000_000]);
        new File(mPrefix, "var/lib/cdxlab/overlay.stamp").delete();
        mRoom = (40L << 20) - 9_000_000; // not even that
        run();
        assertTrue(Setup.needsRoom());
        assertEquals(3_000_000, new File(bin, "codex").length());
    }

    @Test public void howMuchToClear() {
        assertNull(Setup.roomAdvice(false, 0, 0));
        assertNull(Setup.roomAdvice(false, 500_000_000, 500_000_000));
        assertEquals("Setting up takes 430 MB and this phone has 120 MB free. Clear at least 310 MB, then try again.",
            Setup.roomAdvice(false, 425_000_000, 129_000_000));
        assertEquals("The update takes 1.1 GB and this phone has 0 MB free. Clear at least 1.1 GB, then try again.",
            Setup.roomAdvice(true, 1_010_000_000, 90_000_000));
    }
}
