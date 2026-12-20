package app.safecheck;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;

/** Schedules the "Are you OK?" prompt and its reminder. */
public final class Scheduler {
    static final String CH_PROMPT = "prompt";
    static final String CH_INFO = "info";
    static final String CH_MSG = "msg";
    static final String CH_ALERT = "alert";
    static final String CH_SOSBTN = "sos_button";
    static final int GRACE_MIN = 10; // server alerts friend this long after a missed prompt

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel p = new NotificationChannel(CH_PROMPT, "Safety check-ins", NotificationManager.IMPORTANCE_HIGH);
        p.setDescription("Asks if you're OK. If you don't answer, your friend is alerted.");
        p.enableVibration(true);
        p.setVibrationPattern(new long[]{0, 600, 300, 600, 300, 600});
        p.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        p.setBypassDnd(true);
        nm.createNotificationChannel(p);
        nm.createNotificationChannel(new NotificationChannel(CH_INFO, "Status", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel sb = new NotificationChannel(CH_SOSBTN, "SOS button (lock screen)", NotificationManager.IMPORTANCE_DEFAULT);
        sb.setDescription("Keeps an SOS button on your lock screen.");
        sb.setSound(null, null);
        sb.enableVibration(false);
        sb.setShowBadge(false);
        sb.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(sb);
        NotificationChannel a = new NotificationChannel(CH_ALERT, "SOS and missed check-ins", NotificationManager.IMPORTANCE_HIGH);
        a.setDescription("Pops up when your contact needs help.");
        a.enableVibration(true);
        a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        a.setBypassDnd(true);
        nm.createNotificationChannel(a);
        NotificationChannel m = new NotificationChannel(CH_MSG, "Messages from your friend", NotificationManager.IMPORTANCE_HIGH);
        m.enableVibration(true);
        nm.createNotificationChannel(m);
    }

    private static PendingIntent pi(Context c, String kind, long due) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(kind).putExtra("due", due);
        return PendingIntent.getBroadcast(c, kind.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void at(Context c, long when, PendingIntent p) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, p);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, p);
    }

    /** Prompt at `due`, reminder 5 minutes later (friend is alerted at due + GRACE_MIN). */
    static void schedule(Context c, long due) {
        cancel(c);
        at(c, due, pi(c, AlarmReceiver.PROMPT, due));
        at(c, due + 5 * 60_000L, pi(c, AlarmReceiver.REMIND, due));
    }

    static void cancel(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        am.cancel(pi(c, AlarmReceiver.PROMPT, 0));
        am.cancel(pi(c, AlarmReceiver.REMIND, 0));
    }
}
