package app.safecheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Alarms and the message service stop on reboot or app update, so restart them. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Store s = new Store(c);
        InboxService.start(c);
        if (!s.active()) return;
        long due = s.nextDue(), now = System.currentTimeMillis();
        if (due <= now) { due = now + 5_000; s.setNextDue(due); }
        Scheduler.schedule(c, due);
    }
}
