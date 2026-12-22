package com.termux.app.codex;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What Tenrex is doing right now, in words: the one notification says this. {@link Background}
 *  puts it there; this half knows nothing of Android, so the tests can read it. */
final class Status {

    private Status() {}

    private static boolean sAppOpen, sQuitting;
    private static Runnable sListener;

    static void onChange(Runnable r) { sListener = r; }

    /** Something below may read differently now. Any thread. */
    static void changed() {
        Runnable r = sListener;
        if (r != null) r.run();
    }

    /** The activity exists. While it does, the service stays whatever else is going on. */
    static void appOpen(boolean open) {
        sAppOpen = open;
        if (open) sQuitting = false;
        changed();
    }

    static boolean quitting() { return sQuitting; }
    static void quit() { sQuitting = true; changed(); }

    /** True while something besides a terminal needs the service. Without this, closing the last
     *  terminal would leave Codex, and whatever it started, unprotected in the background. */
    static boolean wanted() {
        if (sQuitting) return false;
        CodexClient.State s = CodexClient.get().getState();
        return sAppOpen || Setup.running() || s == CodexClient.State.READY || s == CodexClient.State.STARTING
            || SettingsSheet.sshdPid() != 0;
    }

    static String title() {
        if (sQuitting) return "Closing Tenrex";
        if (Setup.running()) return Setup.updating() ? "Updating Tenrex" : "Setting up Tenrex";
        CodexClient c = CodexClient.get();
        if (c.asking() > 0) return "Codex is waiting for your answer";
        int n = c.working();
        if (n == 1) return "Codex is working";
        if (n > 1) return "Codex is working in " + n + " chats";
        switch (c.getState()) {
            case READY: return "Codex is ready";
            case STARTING: return "Starting Codex";
            default: return "Tenrex is running";
        }
    }

    static String text(int terminals, int programs, boolean ssh, boolean awake) {
        if (sQuitting) return "Stopping Codex and any open terminals";
        List<String> parts = new ArrayList<>();
        if (terminals > 0) parts.add(terminals == 1 ? "1 terminal open" : terminals + " terminals open");
        if (programs > 0) parts.add(programs == 1 ? "1 background program" : programs + " background programs");
        if (ssh) parts.add("SSH is on");
        if (awake) parts.add("keeping the phone awake");
        if (parts.isEmpty()) return "Tap to open";
        StringBuilder sb = new StringBuilder();
        for (String p : parts) sb.append(sb.length() == 0 ? "" : " · ").append(p);
        return sb.substring(0, 1).toUpperCase(Locale.US) + sb.substring(1);
    }
}
