package app.safecheck;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps a quiet connection open so messages from the friend ("Stay where you are",
 * "Police called"...) arrive within seconds, even when the app is closed.
 */
public class InboxService extends Service {
    private volatile boolean running;
    private Thread loop;

    static void start(Context c) {
        if (!new Store(c).paired()) return;
        try {
            c.startForegroundService(new Intent(c, InboxService.class));
        } catch (Exception ignored) { } // e.g. not allowed from background right now; app will retry on open
    }

    static void stop(Context c) { c.stopService(new Intent(c, InboxService.class)); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Scheduler.channels(this);
        // Always-on notification with an SOS button, shown on the lock screen.
        PendingIntent sos = PendingIntent.getActivity(this, 55,
                new Intent(this, SosActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action.Builder ab = new Notification.Action.Builder(null, "🆘 SOS", sos);
        if (Build.VERSION.SDK_INT >= 31) ab.setAuthenticationRequired(false);
        Notification n = new Notification.Builder(this, Scheduler.CH_SOSBTN)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("SafeCheck is on")
                .setContentText("Tap 🆘 SOS for help — works from the lock screen")
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(sos)
                .addAction(ab.build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notify.ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(Notify.ID_SERVICE, n);

        if (loop == null || !loop.isAlive()) {
            running = true;
            loop = new Thread(() -> {
                while (running) {
                    if (!new Store(this).paired()) { stopSelf(); return; }
                    try {
                        Events.poll(this, 110);
                    } catch (Exception e) {
                        try { Thread.sleep(15000); } catch (InterruptedException ie) { return; }
                    }
                }
            }, "inbox");
            loop.start();
            // Live location: send a fresh encrypted position every 30 s while sharing.
            new Thread(() -> {
                while (running) {
                    try { Events.liveTick(this); } catch (Exception ignored) { }
                    try { Thread.sleep(30_000); } catch (InterruptedException ie) { return; }
                }
            }, "live").start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (loop != null) loop.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
