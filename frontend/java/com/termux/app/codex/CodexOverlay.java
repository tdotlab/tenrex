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
    static final String MOTD = "\nAbrax terminal.\n\nPackages, from Termux's repositories:\n"
        + "  pkg search <query>\n  pkg install <package>\n  pkg upgrade\n\n";

    /** Termux's welcome (links to termux.dev, its community, donations) becomes a short one of
     *  ours. Checked on every start, since a termux-tools upgrade puts the stock one back; an
     *  older text of ours is updated too. Anything else is left alone, and ~/.termux/motd.sh
     *  overrides all of it. */
    public static void quietMotd() {
        File f = new File(prefix() + "/etc/motd");
        String now = readText(f);
        if (now == null || now.equals(MOTD.trim())) return;
        if (!now.contains("termux.dev") && !now.startsWith("Abrax terminal.")) return;
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(MOTD.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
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

    /** Blocking; call off the main thread. Throws with a readable message on failure. */
    public static void install(Context ctx, Progress progress) throws Exception {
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
            try (InputStream in = am.open(ASSET_ROOT + "/" + rel); OutputStream out = new FileOutputStream(tmp)) {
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
            }
            Os.chmod(tmp.getPath(), mode);
            if (!tmp.renameTo(dest)) throw new Exception("cannot replace " + dest);
        }
        File stamp = stampFile();
        File sp = stamp.getParentFile();
        if (sp != null) sp.mkdirs();
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(stampFor(ctx).getBytes(StandardCharsets.UTF_8));
        }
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

    static String readText(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 1 << 20)];
            int n = in.read(b);
            return n <= 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }
}
