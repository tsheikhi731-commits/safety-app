package app.safecheck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.BatteryManager;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.android.gms.tasks.Tasks;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

/** Gets the current position (blocking). Never call on the main thread. */
public final class Loc {
    @SuppressLint("MissingPermission")
    public static JSONObject snapshot(Context ctx, String kind) {
        JSONObject j = new JSONObject();
        try {
            j.put("kind", kind).put("sent", System.currentTimeMillis());
            Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (lvl >= 0) j.put("batt", Math.round(lvl * 100f / sc));
            }
            if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                return j.put("err", "no location permission");
            }
            FusedLocationProviderClient f = LocationServices.getFusedLocationProviderClient(ctx);
            Location l = null;
            try {
                CancellationTokenSource cts = new CancellationTokenSource();
                l = Tasks.await(f.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.getToken()), 25, TimeUnit.SECONDS);
            } catch (Exception ignored) { }
            if (l == null) {
                try { l = Tasks.await(f.getLastLocation(), 5, TimeUnit.SECONDS); } catch (Exception ignored) { }
            }
            if (l == null) return j.put("err", "location unavailable");
            j.put("lat", l.getLatitude()).put("lon", l.getLongitude())
             .put("acc", Math.round(l.getAccuracy())).put("t", l.getTime());
        } catch (Exception e) {
            try { j.put("err", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
        }
        return j;
    }
}
