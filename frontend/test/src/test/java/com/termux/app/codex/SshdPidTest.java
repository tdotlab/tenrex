package com.termux.app.codex;

import com.termux.shared.termux.TermuxConstants;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import static org.junit.Assert.assertEquals;

/** The switch in Settings stops the pid in sshd's file, so that had better be sshd. */
@RunWith(RobolectricTestRunner.class)
public class SshdPidTest {

    @Rule public final TemporaryFolder mTmp = new TemporaryFolder();

    private long pidOf(Process p) { return p.pid(); }

    private int found(long pid) throws Exception {
        TermuxConstants.TERMUX_PREFIX_DIR_PATH = mTmp.getRoot().getPath();
        File f = new File(mTmp.getRoot(), "var/run/sshd.pid");
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), (pid + "\n").getBytes(StandardCharsets.UTF_8));
        return SettingsSheet.sshdPid();
    }

    @Test public void onlySshd() throws Exception {
        File sshd = new File(mTmp.getRoot(), "sshd");
        Files.copy(new File("/bin/sleep").toPath(), sshd.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
        Process real = new ProcessBuilder(sshd.getPath(), "30").start();
        Process other = new ProcessBuilder("/bin/sleep", "30").start();
        try {
            Thread.sleep(200);
            assertEquals(pidOf(real), found(pidOf(real)));
            assertEquals("the pid went to something else", 0, found(pidOf(other)));
        } finally {
            real.destroy();
            other.destroy();
        }
        real.waitFor();
        assertEquals("gone", 0, found(pidOf(real)));
    }
}
