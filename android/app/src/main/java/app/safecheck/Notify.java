package app.safecheck;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

final class Notify {
    static final int ID_PROMPT = 1, ID_INFO = 2, ID_SERVICE = 3, ID_MSG = 4, ID_ALERT = 5;

    static PendingIntent openApp(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static NotificationManager nm(Context c) { return c.getSystemService(NotificationManager.class); }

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
        nm(c).notify(ID_PROMPT, n);
    }

    static void message(Context c, String text, boolean question) {
        Scheduler.channels(c);
        Notification.Builder b = new Notification.Builder(c, Scheduler.CH_MSG)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("SafeCheck message")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(openApp(c))
                .setAutoCancel(true);
        if (question) {
            int rc = 20;
            for (String r : new String[]{"Yes", "No", "Help"}) {
                PendingIntent pi = PendingIntent.getBroadcast(c, rc++,
                        new Intent(c, AlarmReceiver.class).setAction(AlarmReceiver.REPLY).putExtra("text", r),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                b.addAction(new Notification.Action.Builder(null, r, pi).build());
            }
        }
        nm(c).notify(ID_MSG, b.build());
    }

    static void info(Context c, String title, String text) {
        Scheduler.channels(c);
        Notification n = new Notification.Builder(c, Scheduler.CH_MSG)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .build();
        nm(c).notify(ID_INFO, n);
    }

    static void clearPrompt(Context c) { nm(c).cancel(ID_PROMPT); }
    static void cancelAlert(Context c) { nm(c).cancel(ID_ALERT); }
}
