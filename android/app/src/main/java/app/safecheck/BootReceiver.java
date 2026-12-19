package app.safecheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Alarms are wiped on reboot or app update, so put them back. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Store s = new Store(c);
        InboxService.start(c);
        if (!s.active()) return;
        long due = s.nextDue();
        long now = System.currentTimeMillis();
        if (due <= now) {
            // We were off during a check-in: ask right away.
            due = now + 5_000;
            s.setNextDue(due);
        }
        Scheduler.schedule(c, due);
    }
}
