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
        Notification n = new Notification.Builder(this, Scheduler.CH_INFO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("SafeCheck is on")
                .setContentText("Watching for SOS, check-ins and messages")
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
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
