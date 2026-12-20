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

/** Background server calls that retry until the network is back. */
public class SyncWorker extends Worker {
    public SyncWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    private static OneTimeWorkRequest req(Data d) {
        return new OneTimeWorkRequest.Builder(SyncWorker.class)
                .setInputData(d)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build();
    }

    /** kind: ok | stop | prompt | sos */
    static void enqueue(Context c, String kind) {
        Store s = new Store(c);
        Data d = new Data.Builder().putString("kind", kind)
                .putString("pair_id", s.pairId()).putString("token", s.token()).build();
        String q = ("ok".equals(kind) || "stop".equals(kind)) ? "sync-state" : "sync-" + kind;
        WorkManager.getInstance(c).enqueueUniqueWork(q, ExistingWorkPolicy.REPLACE, req(d));
    }

    static void enqueueMessage(Context c, String text) {
        Data d = new Data.Builder().putString("kind", "msg").putString("text", text).build();
        WorkManager.getInstance(c).enqueueUniqueWork("msg-" + System.nanoTime(), ExistingWorkPolicy.KEEP, req(d));
    }

    @NonNull @Override
    public Result doWork() {
        Context c = getApplicationContext();
        Store s = new Store(c);
        String kind = getInputData().getString("kind");
        if (kind == null) return Result.success();
        try {
            switch (kind) {
                case "ok": {
                    if (!s.paired()) return Result.success();
                    JSONObject b = Api.me(s, "checkin").put("active", s.active()).put("interval_min", s.intervalMin())
                            .put("grace_min", Scheduler.GRACE_MIN);
                    if (s.active()) b.put("next_due", iso(s.nextDue()));
                    JSONObject sealed = Api.sealForOther(s, Loc.snapshot(c, "ok"));
                    if (sealed != null) b.put("payload", sealed);
                    Api.call(b);
                    s.setInSync(true);
                    break;
                }
                case "stop": {
                    String pid = getInputData().getString("pair_id"), tk = getInputData().getString("token");
                    if (pid == null || tk == null) return Result.success();
                    Api.call(new JSONObject().put("action", "checkin").put("active", false).put("pair_id", pid).put("token", tk));
                    break;
                }
                case "prompt": {
                    if (!s.paired()) return Result.success();
                    JSONObject sealed = Api.sealForOther(s, Loc.snapshot(c, "prompt"));
                    if (sealed != null) Api.call(Api.me(s, "location").put("payload", sealed));
                    break;
                }
                case "sos":
                    if (!s.paired()) return Result.success();
                    Events.sos(c);
                    Notify.info(c, "SOS sent ✓", s.otherName() + " has been alerted.");
                    break;
                case "msg":
                    if (!s.paired()) return Result.success();
                    Events.send(c, getInputData().getString("text"));
                    Events.broadcastRefresh(c);
                    break;
            }
            return Result.success();
        } catch (Exception e) {
            if (getRunAttemptCount() == 2 && !"prompt".equals(kind)) {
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
