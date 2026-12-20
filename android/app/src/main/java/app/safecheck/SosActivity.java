package app.safecheck;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.Executors;

/** Big SOS button that opens straight over the lock screen. Hold 1.5 s to send. */
public class SosActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView btn, status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        Store s = new Store(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF0B1220);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(s.hasOthers() ? "Alert " + s.othersLabel() : "Nobody in your circle yet");
        title.setTextColor(Color.WHITE); title.setTextSize(20); title.setGravity(Gravity.CENTER);
        root.addView(title);

        btn = new TextView(this);
        btn.setText("SOS\nhold");
        btn.setTextColor(Color.WHITE); btn.setTextSize(34); btn.setTypeface(Typeface.DEFAULT_BOLD); btn.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL); d.setColor(0xFFDC2626); d.setStroke(dp(8), 0xFF7F1D1D);
        btn.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(230), dp(230));
        lp.topMargin = dp(30); lp.bottomMargin = dp(24);
        root.addView(btn, lp);

        status = new TextView(this);
        status.setText("Press and hold for 1.5 seconds");
        status.setTextColor(0xFFCBD5E1); status.setTextSize(16); status.setGravity(Gravity.CENTER);
        root.addView(status);

        TextView close = new TextView(this);
        close.setText("Close");
        close.setTextColor(0xFF94A3B8); close.setTextSize(16); close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(40), 0, 0);
        close.setOnClickListener(v -> finish());
        root.addView(close);
        setContentView(root);

        Runnable fire = () -> {
            Vibrator vb = getSystemService(Vibrator.class);
            if (vb != null) vb.vibrate(VibrationEffect.createOneShot(400, 255));
            send();
        };
        btn.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                btn.setText("Keep\nholding…"); ui.postDelayed(fire, 1500); return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                ui.removeCallbacks(fire); if (btn.isEnabled()) btn.setText("SOS\nhold"); v.performClick(); return true;
            }
            return false;
        });
        btn.setOnClickListener(v -> { });
        if (!s.hasOthers()) btn.setEnabled(false);
    }

    private void send() {
        btn.setEnabled(false);
        btn.setText("Sending…");
        status.setText("Getting your location…");
        Executors.newSingleThreadExecutor().execute(() -> {
            boolean ok;
            try { Events.sos(this); ok = true; }
            catch (Exception e) { SyncWorker.enqueue(this, "sos"); ok = false; }
            boolean sent = ok;
            ui.post(() -> {
                btn.setText(sent ? "SENT ✓" : "Queued");
                status.setText(sent ? "Your circle has been alerted with your location."
                        : "No connection. SOS will be sent as soon as you're online. If you can, call 112.");
            });
        });
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
