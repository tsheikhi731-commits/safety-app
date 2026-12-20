package app.safecheck;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.Executors;

/** Full-screen red alert with alarm sound when the other member sends SOS or misses a check-in. */
public class AlertActivity extends Activity {
    private MediaPlayer player;
    private Vibrator vib;
    private LinearLayout root;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Pops the alert over everything (full-screen notification; opens directly if possible). */
    static void raise(Context c, String type, String memberId, String name) {
        // Discreet wording: this can be seen on the lock screen.
        String title = "sos".equals(type) ? "🔴 Urgent: " + name : "🟠 No update from " + name;
        Intent open = new Intent(c, AlertActivity.class).putExtra("type", type).putExtra("member", memberId).putExtra("name", name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 99, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Scheduler.channels(c);
        Notification n = new Notification.Builder(c, Scheduler.CH_ALERT)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText("Tap to open")
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setVisibility(Notification.VISIBILITY_PUBLIC) // readable on the lock screen in an emergency
                .setOngoing(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(Notify.ID_ALERT, n);
        try { c.startActivity(open); } catch (Exception ignored) { } // allowed when the app is in front
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFFB91C1C);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (22 * getResources().getDisplayMetrics().density);
        root.setPadding(p, p * 2, p, p);
        sv.addView(root);
        setContentView(sv);
        startAlarm();
        render();
        ui.post(refresher);
    }

    // Keep pulling status so the location appears as soon as it arrives.
    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            Executors.newSingleThreadExecutor().execute(() -> {
                try { Events.refreshStatus(AlertActivity.this); } catch (Exception ignored) { }
                ui.post(() -> { if (!isFinishing()) render(); });
            });
            ui.postDelayed(this, 8000);
        }
    };

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); startAlarm(); render(); }

    private void render() {
        Store s = new Store(this);
        String type = getIntent().getStringExtra("type");
        JSONObject o = s.member(getIntent().getStringExtra("member"));
        String who = o != null ? o.optString("name") : getIntent().getStringExtra("name");
        root.removeAllViews();
        text("sos".equals(type) ? "🆘 SOS" : "⚠️ Missed check-in", 34, true);
        text("sos".equals(type) ? who + " pressed SOS." : who + " didn't answer their safety check-in.", 20, false);
        if (o != null && o.optString("last_ok", null) != null && !o.isNull("last_ok"))
            text("Last OK: " + fmt(o.optString("last_ok")), 16, false);
        JSONObject loc = Events.location(s, o);
        if (loc != null && loc.has("lat")) {
            double lat = loc.optDouble("lat"), lon = loc.optDouble("lon");
            text("📍 Location (±" + loc.optInt("acc") + " m), " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(loc.optLong("t")))
                    + (loc.has("batt") ? " · battery " + loc.optInt("batt") + "%" : ""), 16, false);
            String mid = getIntent().getStringExtra("member");
            button("Show on map", Color.WHITE, 0xFFB91C1C, () ->
                    startActivity(new Intent(this, MapActivity.class).putExtra("mode", "alert").putExtra("member", mid).putExtra("name", who)));
        } else {
            text("Getting their location…", 16, false);
        }
        text("Call them now. If you think they're in danger, call 112.", 16, true);
        button("Stop alarm sound", 0xFF7F1D1D, Color.WHITE, this::stopAlarm);
        LinearLayout row = new LinearLayout(this);
        root.addView(row);
        for (String m : new String[]{"Okay?", "Come", "Stay where you are"}) {
            Button bt = new Button(this);
            bt.setText(m); bt.setAllCaps(false); bt.setTextSize(14);
            bt.setOnClickListener(v -> Executors.newSingleThreadExecutor().execute(() -> {
                try { Events.send(this, m); ui.post(() -> Toast.makeText(this, "Sent: " + m, Toast.LENGTH_SHORT).show()); }
                catch (Exception e) { ui.post(() -> Toast.makeText(this, "Couldn't send", Toast.LENGTH_SHORT).show()); }
            }));
            row.addView(bt, new LinearLayout.LayoutParams(0, -2, 1));
        }
        button("Close", 0xFF7F1D1D, Color.WHITE, () -> { stopAlarm(); Notify.cancelAlert(this); finish(); });
    }

    private String fmt(String isoTime) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return DateFormat.getTimeInstance(DateFormat.SHORT).format(f.parse(isoTime.substring(0, 19)));
        } catch (Exception e) { return isoTime; }
    }

    private void startAlarm() {
        if (player != null) return;
        try {
            Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            player.setDataSource(this, u);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception ignored) { }
        vib = getSystemService(Vibrator.class);
        if (vib != null) vib.vibrate(VibrationEffect.createWaveform(new long[]{0, 800, 400, 800, 400}, 0));
        ui.postDelayed(this::stopAlarm, 3 * 60_000); // don't ring forever
    }

    private void stopAlarm() {
        if (player != null) { try { player.stop(); player.release(); } catch (Exception ignored) { } player = null; }
        if (vib != null) vib.cancel();
    }

    @Override
    protected void onDestroy() { ui.removeCallbacks(refresher); stopAlarm(); super.onDestroy(); }

    private void text(String t, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(size); v.setTextColor(Color.WHITE);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, 8, 0, 8);
        root.addView(v);
    }

    private void button(String label, int bg, int fg, Runnable r) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(18); b.setTextColor(fg); b.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable(); d.setColor(bg); d.setCornerRadius(28); b.setBackground(d);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = 18;
        root.addView(b, lp);
    }
}
