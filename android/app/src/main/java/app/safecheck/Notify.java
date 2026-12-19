package app.safecheck;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

final class Notify {
    static final int ID_PROMPT = 1, ID_INFO = 2;

    private static PendingIntent openApp(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void prompt(Context c, String title, String text) {
        Scheduler.channels(c);
        PendingIntent ok = PendingIntent.getBroadcast(c, 7,
                new Intent(c, AlarmReceiver.class).setAction(AlarmReceiver.OK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, Scheduler.CH_PROMPT)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(openApp(c))
                .addAction(new Notification.Action.Builder(null, "✅ I'm OK", ok).build())
                .setAutoCancel(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(ID_PROMPT, n);
    }

    static void info(Context c, String title, String text) {
        Scheduler.channels(c);
        Notification n = new Notification.Builder(c, Scheduler.CH_INFO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(ID_INFO, n);
    }

    static void clearPrompt(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID_PROMPT);
    }
}
