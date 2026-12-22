package com.termux.app.codex;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Keeps the last crash. Any uncaught exception, on any thread, is written to files/tenrex-crash.txt
 *  before the process dies; the next launch shows it instead of walking into the same wall. */
public final class Crash {

    private Crash() {}

    private static boolean sInstalled;

    static File file(Context c) { return new File(c.getFilesDir(), "tenrex-crash.txt"); }

    public static synchronized void install(Context ctx) {
        if (sInstalled) return;
        sInstalled = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { save(app, t, e); } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    static void save(Context c, Thread t, Throwable e) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        String version = "?";
        try { version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) {}
        pw.println("Tenrex " + version + " on Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + "), "
            + Build.MANUFACTURER + " " + Build.MODEL);
        pw.println("Thread: " + (t == null ? "?" : t.getName()));
        pw.println("Time: " + new java.util.Date());
        pw.println();
        e.printStackTrace(pw);
        pw.flush();
        CodexOverlay.writeText(file(c), sw.toString());
    }

    /** The saved report, or null when the last run ended cleanly. */
    static String last(Context c) {
        File f = file(c);
        return f.isFile() ? CodexOverlay.readText(f) : null;
    }

    static void clear(Context c) {
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }
}
