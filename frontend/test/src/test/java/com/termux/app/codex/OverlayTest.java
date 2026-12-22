package com.termux.app.codex;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.AssetManager;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Putting the APK's files into the prefix, from an APK with two of them. */
@RunWith(RobolectricTestRunner.class)
public class OverlayTest {

    @Rule public final TemporaryFolder mTmp = new TemporaryFolder();
    private Context mCtx;
    private File mPrefix;

    @Before public void setUp() throws Exception {
        File apk = mTmp.newFile("test.apk");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(apk))) {
            put(z, "overlay.txt", "644 14 share/first\n755 21 bin/codex\n");
            put(z, "prefix/share/first", "not a program\n");
            put(z, "prefix/bin/codex", "#!/bin/sh\necho codex\n");
        }
        AssetManager assets = AssetManager.class.getConstructor().newInstance();
        AssetManager.class.getMethod("addAssetPath", String.class).invoke(assets, apk.getPath());
        mCtx = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public AssetManager getAssets() { return assets; }
        };
        mPrefix = new File(mTmp.getRoot(), "usr");
        TermuxConstants.TERMUX_PREFIX_DIR_PATH = mPrefix.getPath();
        TermuxConstants.TERMUX_HOME_DIR_PATH = new File(mTmp.getRoot(), "home").getPath();
    }

    private static void put(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry("assets/cdxlab/" + name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(mPrefix, rel).toPath()), StandardCharsets.UTF_8);
    }

    private void noLeftovers(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) {
            assertFalse("left behind: " + f, f.getName().endsWith(".cdxlab-new"));
            noLeftovers(f);
        }
    }

    @Test public void installs() throws Exception {
        assertFalse(CodexOverlay.isCurrent(mCtx));
        CodexOverlay.install(mCtx, null);
        assertEquals("not a program\n", read("share/first"));
        assertEquals("#!/bin/sh\necho codex\n", read("bin/codex"));
        assertEquals(CodexOverlay.stampFor(mCtx), read("var/lib/cdxlab/overlay.stamp"));
        noLeftovers(mPrefix);
    }

    /** The app swiped away mid-install and opened again: a second screen installs as well. */
    @Test public void twoAtOnceBothSucceed() throws Exception {
        for (int round = 0; round < 40; round++) {
            new File(mPrefix, "var/lib/cdxlab/overlay.stamp").delete();
            AtomicReference<Throwable> failed = new AtomicReference<>();
            Thread[] ts = new Thread[4];
            for (int i = 0; i < ts.length; i++) {
                ts[i] = new Thread(() -> {
                    try { CodexOverlay.install(mCtx, null); } catch (Throwable t) { failed.set(t); }
                });
            }
            for (Thread t : ts) t.start();
            for (Thread t : ts) t.join();
            assertNull(String.valueOf(failed.get()), failed.get());
            assertEquals("#!/bin/sh\necho codex\n", read("bin/codex"));
        }
        noLeftovers(mPrefix);
    }

    @Test public void packagesOfAnOlderVersionGo() throws Exception {
        File old = new File(mPrefix, "var/cache/cdxlab/debs/openssh_1_arm.deb");
        assertTrue(old.getParentFile().mkdirs());
        assertTrue(old.createNewFile());
        CodexOverlay.install(mCtx, null);
        assertFalse(old.exists());
    }

    @Test public void aFailedInstallLeavesNothingBehind() throws Exception {
        File inTheWay = new File(mPrefix, "bin/codex"); // a folder cannot be replaced by a file
        assertTrue(new File(inTheWay, "x").mkdirs());
        try {
            CodexOverlay.install(mCtx, null);
            org.junit.Assert.fail("installed over a folder");
        } catch (Exception expected) {}
        assertFalse(new File(mPrefix, "var/lib/cdxlab/overlay.stamp").exists());
        noLeftovers(mPrefix);
    }
}
