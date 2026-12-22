package com.termux.app.codex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.TermuxService;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;

/**
 * Everything Tenrex runs with the screen off sits behind one foreground service (TermuxService) and
 * one notification. This draws the notification from {@link Status} and does what Quit does.
 * TermuxService calls in through the hooks patch-termux.py adds.
 */
public final class Background {

    private Background() {}

    /** The id is termux-app's: the channel keeps whatever the person set for it, only its name changes. */
    private static final String CHANNEL = TermuxConstants.TERMUX_APP_NOTIFICATION_CHANNEL_ID;
    /** The launcher icon's amber. */
    private static final int AMBER = 0xFFFFB547;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static TermuxService sService;

    public static void attach(TermuxService s) {
        sService = s;
        Status.onChange(Background::refresh);
    }

    public static void detach(TermuxService s) { if (sService == s) sService = null; }

    public static boolean wanted() { return Status.wanted(); }

    /** Redraws the notification, or lets the service go when nothing needs it. Any thread. */
    private static void refresh() {
        MAIN.post(() -> { if (sService != null) sService.updateNotification(); });
    }

    public static void channel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel c = new NotificationChannel(CHANNEL, "Running in the background", NotificationManager.IMPORTANCE_LOW);
        c.setDescription("Shown while Codex, a terminal or a program is running.");
        c.setShowBadge(false);
        nm.createNotificationChannel(c);
        // Left behind by 0.7 and earlier.
        nm.deleteNotificationChannel(TermuxConstants.TERMUX_CRASH_REPORTS_NOTIFICATION_CHANNEL_ID);
        nm.deleteNotificationChannel(TermuxConstants.TERMUX_PLUGIN_COMMAND_ERRORS_NOTIFICATION_CHANNEL_ID);
    }

    public static Notification notification(Service s, int terminals, int programs, boolean awake) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(s, CHANNEL) : new Notification.Builder(s);
        b.setContentTitle(Status.title())
            .setContentText(Status.text(terminals, programs, SettingsSheet.sshdPid() != 0, awake))
            .setSmallIcon(R.drawable.ic_tenrex_notification)
            .setColor(AMBER)
            .setContentIntent(PendingIntent.getActivity(s, 0, TermuxActivity.newInstance(s), PendingIntent.FLAG_IMMUTABLE))
            .setShowWhen(false)
            .setOngoing(true);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        if (Status.quitting()) return b.build();
        action(b, s, awake ? "Let it sleep" : "Keep awake",
            awake ? TERMUX_SERVICE.ACTION_WAKE_UNLOCK : TERMUX_SERVICE.ACTION_WAKE_LOCK);
        action(b, s, "Quit", TERMUX_SERVICE.ACTION_STOP_SERVICE);
        return b.build();
    }

    private static void action(Notification.Builder b, Service s, String label, String action) {
        Intent i = new Intent(s, TermuxService.class).setAction(action);
        b.addAction(new Notification.Action.Builder(R.drawable.ic_tenrex_notification, label,
            PendingIntent.getService(s, 0, i, PendingIntent.FLAG_IMMUTABLE)).build());
    }

    /** Quit from the notification: Codex and SSH go too, not only the terminals. The service calls
     *  this after it has ended the terminals; done lets it stop itself. */
    public static void quit(final TermuxService s, final Runnable done) {
        if (Status.quitting()) return;
        Status.quit();
        MAIN.post(() -> {
            final Process codex = CodexClient.get().stop();
            new Thread(() -> {
                int ssh = SettingsSheet.sshdPid();
                if (ssh != 0) try { android.system.Os.kill(ssh, android.system.OsConstants.SIGTERM); } catch (Exception ignored) {}
                for (int i = 0; codex != null && i < 30 && alive(codex); i++) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { break; }
                }
                MAIN.post(done);
            }, "tenrex-quit").start();
        });
    }

    private static boolean alive(Process p) {
        try { p.exitValue(); return false; } catch (IllegalThreadStateException running) { return true; }
    }
}
