package com.termux.app.codex;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.res.AssetManager;
import android.system.Os;

import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Copies the files this APK adds to the Termux prefix (Codex, its code-mode host, the apt
 * retarget hook) out of assets/cdxlab/prefix. Runs again only when the APK changes, so an
 * upgraded app updates Codex even though the bootstrap is never extracted twice.
 */
public final class CodexOverlay {

    public interface Progress { void onProgress(String what, long done, long total); }

    private static final String ASSET_ROOT = "cdxlab/prefix";
    private static final String LIST = "cdxlab/overlay.txt";

    public static String prefix() { return TermuxConstants.TERMUX_PREFIX_DIR_PATH; }
    public static String home() { return TermuxConstants.TERMUX_HOME_DIR_PATH; }
    public static String codexPath() { return prefix() + "/bin/codex"; }

    // Lines under 40 columns, so a phone at a large font does not wrap them.
    static final String MOTD = "\nTenrex terminal. Codex works in these\nsame files.\n\n"
        + "  pkg install NAME   add a program\n  pkg search WORD    look for one\n"
        + "  tenrex             more commands\n\n";

    /** Termux's welcome (links to termux.dev, its community, donations) becomes a short one of
     *  ours. Checked on every start, since a termux-tools upgrade puts the stock one back; an
     *  older text of ours is updated too. Anything else is left alone, and ~/.termux/motd.sh
     *  overrides all of it. */
    public static void quietMotd() {
        File f = new File(prefix() + "/etc/motd");
        String now = readText(f);
        if (now == null || now.equals(MOTD.trim())) return;
        if (!now.contains("termux.dev") && !now.startsWith("Tenrex terminal.")
            && !now.startsWith("Abrax terminal.")) return;
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(MOTD.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private static final String SKILL_MARK = "tenrex-managed:";
    /** The app was called Abrax before the rename: a copy it installed is removed on update. */
    private static final String OLD_SKILL_MARK = "abrax-managed:";
    private static final String[] SKILLS = { "past-chats", "phone" };

    /** Our Codex skills (shipped in share/cdxlab/skills) go to ~/.agents/skills/tenrex-NAME,
     *  where Codex finds user skills. Refreshed while they carry our marker line; once the
     *  user deletes it, the file is theirs and left alone. */
    public static void installSkills() {
        for (String name : SKILLS) {
            File src = new File(prefix() + "/share/cdxlab/skills/" + name + "/SKILL.md");
            String want = readText(src);
            if (want.isEmpty()) continue;
            File old = new File(home() + "/.agents/skills/abrax-" + name + "/SKILL.md");
            if (old.exists() && readText(old).contains(OLD_SKILL_MARK)) {
                old.delete();
                File oldDir = old.getParentFile();
                if (oldDir != null) oldDir.delete();
            }
            File dest = new File(home() + "/.agents/skills/tenrex-" + name + "/SKILL.md");
            if (dest.exists()) {
                String now = readText(dest);
                if (now.equals(want) || !now.contains(SKILL_MARK)) continue;
            }
            File dir = dest.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) continue;
            File tmp = new File(dest.getPath() + ".cdxlab-new");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write((want + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                continue;
            }
            if (!tmp.renameTo(dest)) tmp.delete();
        }
    }

    private static File stampFile() { return new File(prefix() + "/var/lib/cdxlab/overlay.stamp"); }

    static String stampFor(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName + "/" + pi.lastUpdateTime;
        } catch (Exception e) {
            return "unknown";
        }
    }

    public static boolean isCurrent(Context ctx) {
        return new File(codexPath()).canExecute() && stampFor(ctx).equals(readText(stampFile()));
    }

    /** Bytes of everything in the list, in the 4 KB blocks they take up, and of the largest file.
     *  Null when the APK carries no list. */
    static long[] size(Context ctx) {
        long total = 0, largest = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(ctx.getAssets().open(LIST), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.trim().split(" ", 3);
                if (f.length != 3) continue;
                long n = (Long.parseLong(f[1]) + 4095) / 4096 * 4096;
                total += n;
                largest = Math.max(largest, n);
            }
        } catch (Exception e) {
            return null;
        }
        return new long[]{total, largest};
    }

    private static final Object INSTALL_LOCK = new Object();

    /** Blocking; call off the main thread. Throws with a readable message on failure. One at a
     *  time: the app closed and opened again mid-install would write the same files twice over. */
    public static void install(Context ctx, Progress progress) throws Exception {
        synchronized (INSTALL_LOCK) {
            if (!isCurrent(ctx)) copyFiles(ctx, progress);
        }
    }

    private static void copyFiles(Context ctx, Progress progress) throws Exception {
        AssetManager am = ctx.getAssets();
        List<String[]> entries = new ArrayList<>();
        long total = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(am.open(LIST), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.trim().split(" ", 3); // mode size path
                if (f.length == 3) { entries.add(f); total += Long.parseLong(f[1]); }
            }
        }
        long done = 0;
        byte[] buf = new byte[1 << 17];
        for (String[] e : entries) {
            int mode = Integer.parseInt(e[0], 8);
            String rel = e[2];
            File dest = new File(prefix(), rel);
            File parent = dest.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                throw new Exception("cannot create " + parent);
            File tmp = new File(dest.getPath() + ".cdxlab-new");
            boolean ok = false;
            try (InputStream in = am.open(ASSET_ROOT + "/" + rel); FileOutputStream out = new FileOutputStream(tmp)) {
                int n;
                long lastReport = 0;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null && done - lastReport > (4 << 20)) {
                        lastReport = done;
                        progress.onProgress(rel, done, total);
                    }
                }
                Os.chmod(tmp.getPath(), mode);
                // On disk before the stamp says so: a phone that dies now must not come back
                // with an empty codex and a stamp that calls it installed.
                out.getFD().sync();
                ok = true;
            } finally {
                if (!ok) tmp.delete(); // a full disk gets its space back
            }
            if (!tmp.renameTo(dest)) {
                tmp.delete();
                throw new Exception("cannot replace " + dest);
            }
        }
        // Packages an older APK brought and this one does not: they would be installed again.
        for (File f : packages()) {
            boolean ours = false;
            for (String[] e : entries) if (f.equals(new File(prefix(), e[2]))) ours = true;
            if (!ours) f.delete();
        }
        File stamp = stampFile();
        File sp = stamp.getParentFile();
        if (sp != null) sp.mkdirs();
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(stampFor(ctx).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The .debs this APK brought, if it did: see {@link #installPackagesAsync}. */
    static File[] packages() {
        File[] debs = new File(prefix() + "/var/cache/cdxlab/debs").listFiles((d, n) -> n.endsWith(".deb"));
        return debs == null ? new File[0] : debs;
    }

    private static final Object PACKAGES_LOCK = new Object();

    /**
     * A prefix from an older Tenrex keeps its old bootstrap, whose dpkg-perl Depends on clang
     * and so makes apt refuse every install. libexec/cdxlab/fix-prefix.sh removes it; it does
     * nothing on a prefix that does not have it.
     */
    private static void fixOldPrefix(Context ctx) {
        File script = new File(prefix() + "/libexec/cdxlab/fix-prefix.sh");
        if (!script.isFile()) return;
        try {
            new File(prefix() + "/var/log").mkdirs();
            ProcessBuilder pb = new ProcessBuilder(prefix() + "/bin/sh", script.getPath())
                .directory(new File(home())).redirectErrorStream(true)
                .redirectOutput(new File(prefix() + "/var/log/cdxlab-fix-prefix.log"));
            pb.environment().clear();
            pb.environment().putAll(environment(ctx));
            Process p = pb.start();
            p.getOutputStream().close();
            p.waitFor();
        } catch (Exception ignored) {}
    }

    public static String sshdPath() { return prefix() + "/bin/sshd"; }

    /**
     * The Termux packages the APK carries in var/cache/cdxlab/debs, for a bootstrap that lacks
     * openssh, installed with dpkg so their maintainer scripts run (host keys) and apt knows
     * them. Runs after each APK update, and on any start while sshd is missing; a
     * newer copy from pkg upgrade is never downgraded. Output: var/log/cdxlab-packages.log.
     */
    public static void installPackagesAsync(Context ctx) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            synchronized (PACKAGES_LOCK) {
                fixOldPrefix(app);
                File[] debs = packages();
                if (debs.length == 0) return;
                File stamp = new File(prefix() + "/var/lib/cdxlab/packages.stamp");
                String want = stampFor(app);
                if (want.equals(readText(stamp)) && new File(sshdPath()).canExecute()) return;
                List<String> cmd = new ArrayList<>();
                cmd.add(prefix() + "/bin/dpkg");
                cmd.add("--install");
                cmd.add("--skip-same-version");
                cmd.add("--refuse-downgrade");
                for (File f : debs) cmd.add(f.getPath());
                File log = new File(prefix() + "/var/log/cdxlab-packages.log");
                try {
                    File lp = log.getParentFile();
                    if (lp != null) lp.mkdirs();
                    ProcessBuilder pb = new ProcessBuilder(cmd).directory(new File(home()))
                        .redirectErrorStream(true).redirectOutput(log);
                    pb.environment().clear();
                    pb.environment().putAll(environment(app));
                    Process p = pb.start();
                    p.getOutputStream().close();
                    p.waitFor();
                } catch (Exception ignored) {
                    return;
                }
                // Written even when dpkg complains (a refused downgrade is not a failure); a
                // missing sshd still brings it back on the next start.
                try (OutputStream out = new FileOutputStream(stamp)) {
                    out.write(want.getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {}
            }
        }, "cdxlab-packages").start();
    }

    /** Termux's own shell environment, plus the termux-exec preload a login shell would set. */
    public static HashMap<String, String> environment(Context ctx) {
        HashMap<String, String> env = new TermuxShellEnvironment().getEnvironment(ctx, false);
        String preload = prefix() + "/lib/libtermux-exec-ld-preload.so";
        if (!new File(preload).isFile()) preload = prefix() + "/lib/libtermux-exec.so";
        if (new File(preload).isFile()) env.put("LD_PRELOAD", preload);
        String bash = prefix() + "/bin/bash";
        env.put("SHELL", new File(bash).canExecute() ? bash : prefix() + "/bin/sh");
        if (!env.containsKey("LANG")) env.put("LANG", "en_US.UTF-8");
        env.put("TERM", "xterm-256color");
        env.put("COLORTERM", "truecolor");
        env.put("CODEX_LAB", "1");
        return env;
    }

    static void writeText(File f, String text) {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    static String readText(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            // Not by the file's length: the ones in /proc say 0.
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (b.size() < 1 << 20 && (n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8").trim();
        } catch (Exception e) {
            return "";
        }
    }
}
