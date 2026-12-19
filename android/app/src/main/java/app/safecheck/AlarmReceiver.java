package app.safecheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.text.DateFormat;
import java.util.Date;

public class AlarmReceiver extends BroadcastReceiver {
    static final String PROMPT = "app.safecheck.PROMPT";
    static final String REMIND = "app.safecheck.REMIND";
    static final String OK = "app.safecheck.OK";
    static final String REPLY = "app.safecheck.REPLY";

    @Override
    public void onReceive(Context c, Intent i) {
        Store s = new Store(c);
        String a = i.getAction();
        if (OK.equals(a)) { checkIn(c); return; }
        if (REPLY.equals(a)) {
            c.getSystemService(android.app.NotificationManager.class).cancel(Notify.ID_MSG);
            SyncWorker.enqueueMessage(c, i.getStringExtra("text"));
            if ("Yes".equals(i.getStringExtra("text"))) checkIn(c);
            return;
        }
        if (!s.active()) return;
        long due = i.getLongExtra("due", 0);
        if (due != s.nextDue()) return; // stale alarm from an older schedule

        if (PROMPT.equals(a)) {
            Notify.prompt(c, "Are you OK?",
                    "Tap \"I'm OK\". If you don't answer within " + Scheduler.GRACE_MIN + " minutes, your friend will be alerted.");
            SyncWorker.enqueue(c, "prompt");
        } else if (REMIND.equals(a)) {
            Notify.prompt(c, "⚠️ Last chance to check in",
                    "Your friend will be alerted in about " + (Scheduler.GRACE_MIN - 5) + " minutes unless you tap \"I'm OK\".");
        }
    }

    /** Shared by the notification button and the big button in the app. */
    static long checkIn(Context c) {
        Store s = new Store(c);
        long next = System.currentTimeMillis() + s.intervalMin() * 60_000L;
        s.setLastOk(System.currentTimeMillis());
        if (s.active()) {
            s.setNextDue(next);
            Scheduler.schedule(c, next);
        }
        s.setInSync(false);
        Notify.clearPrompt(c);
        SyncWorker.enqueue(c, "ok");
        if (s.active()) {
            Notify.info(c, "Checked in ✓", "Next check-in at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(next)));
        }
        return next;
    }
}
