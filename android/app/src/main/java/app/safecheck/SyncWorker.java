package app.safecheck;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

/**
 * Talks to the server in the background, retrying until the network is back.
 * kind = "ok"     -> I'm OK: send fresh encrypted location + next due time
 *        "prompt" -> prompt shown: upload encrypted location in case I don't answer
 *        "sos"    -> alert my friend right now
 *        "stop"   -> turn check-ins off
 */
public class SyncWorker extends Worker {
    public SyncWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    static void enqueue(Context c, String kind) {
        Store s = new Store(c);
        OneTimeWorkRequest r = new OneTimeWorkRequest.Builder(SyncWorker.class)
                // Credentials travel with the job so "stop" still works after the pairing is cleared.
                .setInputData(new Data.Builder().putString("kind", kind)
                        .putString("pair_id", s.pairId()).putString("owner_token", s.ownerToken()).build())
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 20, TimeUnit.SECONDS)
                .build();
        // "ok" and "stop" share one queue so the latest state always wins.
        String q = ("ok".equals(kind) || "stop".equals(kind)) ? "sync-state" : "sync-" + kind;
        WorkManager.getInstance(c).enqueueUniqueWork(q, ExistingWorkPolicy.REPLACE, r);
    }

    static void enqueueMessage(Context c, String text) {
        OneTimeWorkRequest r = new OneTimeWorkRequest.Builder(SyncWorker.class)
                .setInputData(new Data.Builder().putString("kind", "msg").putString("text", text).build())
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build();
        WorkManager.getInstance(c).enqueueUniqueWork("msg-" + System.nanoTime(), ExistingWorkPolicy.KEEP, r);
    }

    @NonNull @Override
    public Result doWork() {
        Context c = getApplicationContext();
        Store s = new Store(c);
        String kind = getInputData().getString("kind");
        if (kind == null) return Result.success();
        if (s.pairId() == null && !"stop".equals(kind)) return Result.success();
        if ("stop".equals(kind) && getInputData().getString("pair_id") == null) return Result.success();
        try {
            switch (kind) {
                case "ok": {
                    JSONObject b = Api.owner(s, "checkin")
                            .put("active", s.active())
                            .put("interval_min", s.intervalMin())
                            .put("grace_min", Scheduler.GRACE_MIN)
                            .put("next_due", iso(s.nextDue()));
                    JSONObject sealed = Api.seal(s, Loc.snapshot(c, "ok"));
                    if (sealed != null) b.put("payload", sealed);
                    Api.call(b);
                    s.setInSync(true);
                    break;
                }
                case "stop":
                    Api.call(new JSONObject().put("action", "checkin").put("active", false)
                            .put("pair_id", getInputData().getString("pair_id"))
                            .put("owner_token", getInputData().getString("owner_token")));
                    break;
                case "prompt": {
                    JSONObject sealed = Api.seal(s, Loc.snapshot(c, "prompt"));
                    if (sealed != null) Api.call(Api.owner(s, "location").put("payload", sealed));
                    break;
                }
                case "msg":
                    Messages.send(c, getInputData().getString("text"));
                    c.sendBroadcast(new android.content.Intent(MainActivity.REFRESH).setPackage(c.getPackageName()));
                    break;
                case "sos": {
                    JSONObject b = Api.owner(s, "sos");
                    JSONObject sealed = Api.seal(s, Loc.snapshot(c, "sos"));
                    if (sealed != null) b.put("payload", sealed);
                    Api.call(b);
                    Notify.info(c, "SOS sent", "Your friend has been alerted with your location.");
                    break;
                }
            }
            return Result.success();
        } catch (Exception e) {
            if (getRunAttemptCount() > 2 && ("ok".equals(kind) || "sos".equals(kind) || "msg".equals(kind))) {
                Notify.info(c, "Couldn't reach the server", "Still trying. Check your internet connection.");
            }
            return getRunAttemptCount() < 40 ? Result.retry() : Result.failure();
        }
    }

    static String iso(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(ms));
    }
}
