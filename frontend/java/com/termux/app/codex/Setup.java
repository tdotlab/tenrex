package com.termux.app.codex;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * First-launch setup, in one run: check there is room, unpack the Linux side, put Codex in it. After
 * an app update only the last part runs. One per process, so it carries on when the person leaves the
 * app and can't be started twice. {@link SetupPage} only draws what this says.
 */
final class Setup {

    private Setup() {}

    enum Step { IDLE, SYSTEM, PACKAGES, CODEX, DONE, FAILED }

    interface Listener { void setup(); }

    /** The Linux side, in the APK as a plain file, and what it takes up unpacked (build-app.sh). */
    static final String SYSTEM_ASSET = "bootstrap.zip", SIZES_ASSET = "sizes.properties";
    static final String STAGE2 = "etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh";
    /** Room left over once everything is in: for packages' own files and the first chats, or, for an
     *  update, enough to go on. */
    private static final long SPARE = 150L << 20, SPARE_UPDATE = 40L << 20;
    /** Where each part starts on the bar, on a first launch. */
    private static final int AT_PACKAGES = 45, AT_CODEX = 55;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final StringBuilder LOG = new StringBuilder();
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static volatile Step sStep = Step.IDLE;
    private static volatile int sPercent;
    private static volatile String sProblem = "", sAdvice = "";
    private static volatile boolean sNeedsRoom, sUpdating;

    static Step step() { return sStep; }
    /** 0 to 100 over the whole of setup. */
    static int percent() { return sPercent; }
    static String problem() { return sProblem; }
    static String advice() { return sAdvice; }
    /** Setup stopped because the phone is short on storage. */
    static boolean needsRoom() { return sNeedsRoom; }
    /** The Linux side was there already: a newer app is bringing its own files up to date. */
    static boolean updating() { return sUpdating; }
    static boolean running() { return sStep == Step.SYSTEM || sStep == Step.PACKAGES || sStep == Step.CODEX; }
    static String log() { synchronized (LOG) { return LOG.toString(); } }

    static void listen(Listener l) { if (!LISTENERS.contains(l)) LISTENERS.add(l); }
    static void unlisten(Listener l) { LISTENERS.remove(l); }

    private static void tell() {
        MAIN.post(() -> { for (Listener l : new ArrayList<>(LISTENERS)) l.setup(); });
    }

    private static void at(Step s, int percent) {
        boolean changed = s != sStep;
        if (!changed && percent == sPercent) return;
        sStep = s;
        sPercent = percent;
        tell();
        if (changed) Status.changed();
    }

    private static void line(String s) {
        synchronized (LOG) {
            LOG.append(s).append('\n');
            if (LOG.length() > 24_000) LOG.delete(0, LOG.length() - 16_000);
        }
    }

    private static final class Stop extends Exception {
        final String advice;
        final boolean room;
        Stop(String problem, String advice, boolean room) { super(problem); this.advice = advice; this.room = room; }
    }

    // ------------------------------------------------------------------ state

    /** The Linux side is in place (this version's Codex may not be). It is only ever renamed into
     *  place whole, so its programs being there is enough. */
    static boolean systemReady() { return new File(CodexOverlay.prefix(), "bin").isDirectory(); }

    static boolean ready(Context ctx) { return systemReady() && CodexOverlay.isCurrent(ctx); }

    /** Bytes setup still needs on this phone, counting what is only there while it works. */
    static long needed(Context ctx) {
        long[] codex = CodexOverlay.size(ctx); // all of it, its largest file
        if (codex == null) return 0;
        if (systemReady() && new File(CodexOverlay.codexPath()).isFile()) {
            // Each file is replaced once its new copy is whole, so only one is there twice.
            return codex[1] + SPARE_UPDATE;
        }
        long system = 0;
        if (!systemReady()) {
            Properties p = new Properties();
            try (InputStream in = ctx.getAssets().open(SIZES_ASSET)) { p.load(in); } catch (Exception e) { return 0; }
            try { system = Long.parseLong(p.getProperty("system", "0").trim()); } catch (NumberFormatException ignored) {}
        }
        return system + codex[0] + (systemReady() ? SPARE_UPDATE : SPARE);
    }

    static long free(Context ctx) { return ctx.getFilesDir().getUsableSpace(); }

    /** "1.7 GB", in the decimal units Android's storage settings use. */
    static String gb(long bytes) {
        return bytes < 950_000_000L ? Math.round(bytes / 1e6) + " MB" : String.format(Locale.US, "%.1f GB", bytes / 1e9);
    }

    /** What to tell someone who has {@code have} bytes free and needs {@code need}, or null if it fits. */
    static String roomAdvice(boolean update, long need, long have) {
        if (need <= 0 || have >= need) return null;
        // Rounded against us, so the numbers never contradict each other.
        long step = 10_000_000L, up = (need + step - 1) / step * step, down = have / step * step;
        if (up >= 950_000_000L) { step = 100_000_000L; up = (need + step - 1) / step * step; down = have / step * step; }
        return (update ? "The update" : "Setting up") + " takes " + gb(up) + " and this phone has " + gb(down) + " free. Clear at least "
            + gb(up - down) + ", then try again.";
    }

    private static void checkRoom(Context ctx) throws Stop {
        long need = needed(ctx), have = free(ctx);
        File old = new File(CodexOverlay.codexPath());
        if (sUpdating && have < need && have + old.length() >= need) {
            // Too little for the old Codex and the new one side by side, enough for one after the other.
            line("Taking the old Codex out first");
            //noinspection ResultOfMethodCallIgnored
            old.delete();
            return;
        }
        String advice = roomAdvice(sUpdating, need, have);
        if (advice != null) throw new Stop("Not enough free storage", advice, true);
    }

    /** What went wrong in words, if the reason was that the storage filled up on the way. */
    private static Stop explain(Context ctx, String problem, Throwable e) {
        String detail = String.valueOf(e);
        for (Throwable c = e.getCause(); c != null; c = c.getCause()) detail += "\n" + c;
        line(detail);
        if (free(ctx) < (20L << 20) || detail.contains("ENOSPC") || detail.contains("No space left"))
            return new Stop("The storage filled up", "Tenrex ran out of room part way. Free up some storage and try again; "
                + "it picks up where it can.", true);
        return new Stop(problem, "The details below say why. Trying again is safe.", false);
    }

    // ------------------------------------------------------------------ the run

    static synchronized void start(Context ctx) {
        if (running()) return;
        final Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        sProblem = sAdvice = "";
        sNeedsRoom = false;
        synchronized (LOG) { LOG.setLength(0); }
        final boolean fresh = !systemReady();
        // A setup that stopped after the Linux side was in still counts as setting up.
        sUpdating = !fresh && new File(CodexOverlay.codexPath()).isFile();
        at(fresh ? Step.SYSTEM : Step.CODEX, 0);
        new Thread(() -> {
            try {
                checkPlace(app);
                checkRoom(app);
                if (fresh) system(app);
                mkdir(new File(CodexOverlay.home()));
                if (!stage2Ran()) {
                    at(Step.PACKAGES, fresh ? AT_PACKAGES : 0);
                    line("Setting up its programs");
                    finishPackages(app);
                }
                settleMirror();
                final int from = fresh ? AT_CODEX : 0;
                at(Step.CODEX, from);
                line("Copying Codex");
                try {
                    CodexOverlay.install(app, (what, done, total) ->
                        at(Step.CODEX, from + (int) (total <= 0 ? 0 : Math.min(99 - from, done * (100 - from) / total))));
                } catch (Exception e) {
                    throw explain(app, "Couldn't install Codex", e);
                }
                at(Step.DONE, 100);
            } catch (Stop e) {
                fail(e);
            } catch (Throwable e) {
                fail(explain(app, "Setup stopped", e));
            }
        }, "tenrex-setup").start();
    }

    private static void fail(Stop e) {
        sProblem = e.getMessage();
        sAdvice = e.advice;
        sNeedsRoom = e.room;
        line(e.getMessage());
        at(Step.FAILED, sPercent);
    }

    /** Everything is compiled for one path, which only the phone's main user has. */
    private static void checkPlace(Context ctx) throws Stop {
        if (Process.myUid() / 100_000 != 0)
            throw new Stop("Tenrex can't run in this profile", "It only works in the phone's main profile, "
                + "not in a second user, a work profile or a secure folder.", false);
        File files = new File(CodexOverlay.prefix()).getParentFile();
        try {
            // Android has more than one path to the same folder.
            StructStat ours = Os.stat(files.getPath()), given = Os.stat(ctx.getFilesDir().getPath());
            if (ours.st_ino == given.st_ino && ours.st_dev == given.st_dev) return;
            line(files + " is not " + ctx.getFilesDir());
        } catch (ErrnoException e) {
            line(String.valueOf(e));
        }
        throw new Stop("Tenrex can't reach its own storage", "It has to be installed on the phone's internal storage, not a card.", false);
    }

    /** Counts what has been read, for the progress bar. */
    private static final class Counted extends FilterInputStream {
        long read;
        Counted(InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) read++; return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) read += n;
            return n;
        }
    }

    /** Unpacks into a staging folder and renames it into place, so a half-done run never counts. */
    private static void system(Context ctx) throws Stop {
        line("Unpacking the system");
        File prefix = new File(CodexOverlay.prefix()), root = new File(prefix.getPath() + "-staging");
        try {
            delete(root);
            delete(prefix);
            mkdir(root);
            //noinspection OctalInteger
            Os.chmod(root.getPath(), 0700);
            long total;
            try (AssetFileDescriptor fd = ctx.getAssets().openFd(SYSTEM_ASSET)) { total = fd.getLength(); }
            List<String[]> links = new ArrayList<>();
            byte[] buf = new byte[1 << 16];
            Counted counted = new Counted(ctx.getAssets().open(SYSTEM_ASSET, AssetManager.ACCESS_STREAMING));
            try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(counted, 1 << 16))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    String name = e.getName();
                    if (name.contains("..") && !new File(root, name).getCanonicalPath().startsWith(root.getCanonicalPath() + "/"))
                        throw new IOException("bad entry " + name);
                    if (name.equals("SYMLINKS.txt")) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(z, StandardCharsets.UTF_8));
                        String l;
                        while ((l = r.readLine()) != null) {
                            String[] p = l.split("\u2190");
                            if (p.length != 2) throw new IOException("bad link " + l);
                            links.add(p);
                        }
                        continue;
                    }
                    File to = new File(root, name);
                    if (e.isDirectory()) { mkdir(to); continue; }
                    mkdir(to.getParentFile());
                    try (FileOutputStream o = new FileOutputStream(to)) {
                        int n;
                        while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
                    }
                    //noinspection OctalInteger
                    if (executable(name)) Os.chmod(to.getPath(), 0700);
                    if (total > 0) at(Step.SYSTEM, (int) Math.min(AT_PACKAGES - 1, counted.read * AT_PACKAGES / total));
                }
            }
            if (links.isEmpty()) throw new IOException("no SYMLINKS.txt");
            for (String[] l : links) {
                File at = new File(root, l[1]);
                mkdir(at.getParentFile());
                Os.symlink(l[0], at.getPath());
            }
            if (!root.renameTo(prefix)) throw new IOException("can't rename " + root);
            TermuxShellEnvironment.writeEnvironmentToFile(ctx);
        } catch (Exception e) {
            Stop why = explain(ctx, "Couldn't unpack the system", e);
            try { delete(root); } catch (IOException ignored) {} // a full phone gets its space back
            throw why;
        }
    }

    private static boolean executable(String name) {
        return name.startsWith("bin/") || name.startsWith("libexec") || name.startsWith("lib/apt/apt-helper")
            || name.startsWith("lib/apt/methods") || name.startsWith("etc/termux/termux-bootstrap/");
    }

    /** Deletes a folder and what is in it, without following links out of it. */
    static void delete(File f) throws IOException {
        boolean folder;
        try { folder = OsConstants.S_ISDIR(Os.lstat(f.getPath()).st_mode); }
        catch (ErrnoException gone) { return; }
        if (folder) {
            File[] in = f.listFiles();
            if (in != null) for (File c : in) delete(c);
        }
        if (!f.delete() && f.exists()) throw new IOException("can't delete " + f);
    }

    private static void mkdir(File d) throws IOException {
        if (d != null && !d.isDirectory() && !d.mkdirs() && !d.isDirectory()) throw new IOException("can't make " + d);
    }

    // ------------------------------------------------------------------ the packages' own setup

    /** Its lock file, a link that is never removed, says it has been started. */
    private static boolean stage2Ran() {
        if (!new File(CodexOverlay.prefix(), STAGE2).isFile()) return true;
        try { Os.lstat(CodexOverlay.prefix() + "/" + STAGE2 + ".lock"); return true; }
        catch (ErrnoException e) { return false; }
    }

    /** The packages are unpacked without a package manager, so their own setup scripts still have to
     *  run, once. Termux's app left that to the first terminal, as a wall of text. */
    private static void finishPackages(Context ctx) {
        File log = new File(CodexOverlay.prefix() + "/var/log/tenrex-setup.log");
        try {
            mkdir(log.getParentFile());
            ProcessBuilder pb = new ProcessBuilder(CodexOverlay.prefix() + "/bin/bash", CodexOverlay.prefix() + "/" + STAGE2)
                .directory(new File(CodexOverlay.home())).redirectErrorStream(true).redirectOutput(log);
            pb.environment().clear();
            pb.environment().putAll(CodexOverlay.environment(ctx));
            pb.environment().put("DEBIAN_FRONTEND", "noninteractive");
            java.lang.Process p = pb.start();
            p.getOutputStream().close();
            int code = p.waitFor();
            if (code != 0) line("exit " + code + "; see " + log);
        } catch (Exception e) {
            line("Setting up its programs: " + e); // worse editors and no man pages, but Codex runs
        }
        //noinspection ResultOfMethodCallIgnored
        new File(CodexOverlay.prefix(), "etc/profile.d/01-termux-bootstrap-second-stage-fallback.sh").delete();
    }

    /** pkg nags about picking a download mirror until one is chosen; choose the default one. */
    private static void settleMirror() {
        File chosen = new File(CodexOverlay.prefix(), "etc/termux/chosen_mirrors");
        File def = new File(CodexOverlay.prefix(), "etc/termux/mirrors/default");
        try { Os.lstat(chosen.getPath()); return; } catch (ErrnoException nothingThere) { /* choose */ }
        try { if (def.isFile()) Os.symlink(def.getPath(), chosen.getPath()); }
        catch (ErrnoException e) { android.util.Log.w("Tenrex", "mirror", e); }
    }

    // ------------------------------------------------------------------ ~/storage

    /** Links the phone's shared folders under ~/storage. Null, or what went wrong. */
    static String linkStorage(Context ctx) {
        try {
            File dir = new File(CodexOverlay.home(), "storage");
            mkdir(dir);
            link(dir, "shared", Environment.getExternalStorageDirectory());
            String[][] kinds = {
                {"documents", Environment.DIRECTORY_DOCUMENTS}, {"downloads", Environment.DIRECTORY_DOWNLOADS},
                {"dcim", Environment.DIRECTORY_DCIM}, {"pictures", Environment.DIRECTORY_PICTURES},
                {"music", Environment.DIRECTORY_MUSIC}, {"movies", Environment.DIRECTORY_MOVIES},
                {"podcasts", Environment.DIRECTORY_PODCASTS}};
            for (String[] k : kinds) link(dir, k[0], Environment.getExternalStoragePublicDirectory(k[1]));
            if (Build.VERSION.SDK_INT >= 29)
                link(dir, "audiobooks", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS));
            File[] own = ctx.getExternalFilesDirs(null);
            for (int i = 0; own != null && i < own.length; i++) if (own[i] != null) link(dir, "external-" + i, own[i]);
            own = ctx.getExternalMediaDirs();
            for (int i = 0; own != null && i < own.length; i++) if (own[i] != null) link(dir, "media-" + i, own[i]);
            return null;
        } catch (Exception e) {
            return e.getMessage() == null ? e.toString() : e.getMessage();
        }
    }

    /** Replaces an old link; anything that isn't a link is the person's own and stays. */
    private static void link(File dir, String name, File to) throws Exception {
        File at = new File(dir, name);
        try {
            if (!OsConstants.S_ISLNK(Os.lstat(at.getPath()).st_mode)) return;
            //noinspection ResultOfMethodCallIgnored
            at.delete();
        } catch (ErrnoException missing) { /* nothing there yet */ }
        Os.symlink(to.getPath(), at.getPath());
    }
}
