package app.safecheck;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final String REFRESH = "app.safecheck.REFRESH";
    private final android.content.BroadcastReceiver refresher = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { render(); }
    };
    private static final int TEAL = 0xFF0F766E, RED = 0xFFB91C1C, GREY = 0xFF475569, BG = 0xFFF8FAFC;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Store s;
    private LinearLayout root;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        s = new Store(this);
        Scheduler.channels(this);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        root.setPadding(p, dp(36), p, p);
        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        if (s.pairId() != null) refreshFriend(false);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(refresher, new android.content.IntentFilter(REFRESH), RECEIVER_NOT_EXPORTED);
        else registerReceiver(refresher, new android.content.IntentFilter(REFRESH));
        InboxService.start(this);
        io.execute(() -> { try { Messages.ensureKeys(this); } catch (Exception ignored) { } });
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(refresher); } catch (Exception ignored) { }
    }

    // ---------- UI ----------

    private void render() {
        root.removeAllViews();
        text("SafeCheck", 28, Color.BLACK, true);
        text("Encrypted safety check-ins with your friend", 15, GREY, false);
        gap(16);

        if (s.pairId() == null) { renderSetup(); return; }
        if (s.friendPub() == null) { renderWaiting(); return; }
        renderMain();
    }

    private void renderSetup() {
        text("1. Your name (what your friend will see)", 16, Color.BLACK, true);
        EditText name = new EditText(this);
        name.setHint("e.g. Taha");
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        root.addView(name);
        gap(12);
        button("Create invite for my friend", TEAL, v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { toast("Enter your name first"); return; }
            v.setEnabled(false);
            io.execute(() -> {
                try {
                    JSONObject r = Api.call(new JSONObject().put("action", "create").put("owner_name", n));
                    String link = BuildConfig.FRIEND_PAGE + "#p=" + r.getString("pair_id") + "&i=" + r.getString("invite_token");
                    s.savePair(r.getString("pair_id"), r.getString("owner_token"), link, n);
                    ui.post(() -> { render(); shareInvite(); });
                } catch (Exception e) {
                    ui.post(() -> { v.setEnabled(true); toast("Couldn't reach the server: " + e.getMessage()); });
                }
            });
        });
        gap(16);
        permissionsSection();
    }

    private void renderWaiting() {
        text("2. Send the invite to your friend", 16, Color.BLACK, true);
        text("She opens the link on her phone or computer and allows notifications (iPhone: she adds it to her Home Screen first). "
                + "The link works once.", 15, GREY, false);
        gap(10);
        button("Share invite link", TEAL, v -> shareInvite());
        button("Copy invite link", GREY, v -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("invite", s.inviteLink()));
            toast("Copied");
        });
        button("I've sent it — check if she joined", GREY, v -> refreshFriend(true));
        text("Status: waiting — your friend hasn't joined yet.", 15, 0xFFB45309, true);
        gap(16);
        button("🆘  SOS — alert my friend now", RED, v -> new AlertDialog.Builder(this)
                .setTitle("SOS isn't active yet")
                .setMessage("Nobody would receive it: your friend hasn't joined. Once she opens the invite and turns on alerts, "
                        + "this button sends her an alert with your location. You can then also send a harmless test alert.")
                .setPositiveButton("OK", null).show());
        text("SOS starts working as soon as your friend joins.", 13, GREY, false);
        gap(16);
        permissionsSection();
        gap(24);
        small("Start over with a new invite", v -> confirm("Start over?", "The old invite will stop working.", () -> { stopAll(); s.clear(); render(); }));
    }

    private void renderMain() {
        String fn = s.friendName() == null ? "your friend" : s.friendName();
        card("Joined: " + fn + " ✓",
                s.friendAlertsOn() ? "Alerts are ON on her phone." : "⚠️ Alerts are OFF on her phone. Ask her to open SafeCheck and allow notifications.",
                s.friendAlertsOn() ? 0xFFCCFBF1 : 0xFFFEF3C7);
        gap(12);
        // Safety code
        try {
            text("Safety code: " + Crypto.fingerprint(s.friendPub()), 16, Color.BLACK, true);
            text("Check once that her screen shows the same number. If not, tap \"Start over\".", 13, GREY, false);
        } catch (Exception ignored) { }
        gap(16);

        DateFormat tf = DateFormat.getTimeInstance(DateFormat.SHORT);
        if (s.active()) {
            card("Check-ins are ON every " + s.intervalMin() + " min",
                    "Next: " + tf.format(new Date(s.nextDue())) + ". If you miss one, she's alerted "
                            + Scheduler.GRACE_MIN + " min later." + (s.serverInSync() ? "" : "\n⏳ Syncing with server…"),
                    0xFFCCFBF1);
        } else {
            card("Check-ins are OFF", "Turn them on when you go out.", 0xFFE2E8F0);
        }
        gap(12);

        Button ok = button("✅  I'm OK", TEAL, v -> {
            AlarmReceiver.checkIn(this);
            toast(s.active() ? "Checked in" : "Sent");
            render();
        });
        ok.setTextSize(22);
        ok.setMinHeight(dp(80));

        if (!s.active()) {
            LinearLayout row = row();
            for (int m : new int[]{15, 30, 60}) {
                Button b = new Button(this);
                b.setText(m + " min");
                b.setAllCaps(false);
                style(b, m == s.intervalMin() ? TEAL : 0xFF94A3B8);
                b.setOnClickListener(v -> { s.setInterval(m); render(); });
                row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
            }
            gap(8);
            button("Turn check-ins ON", TEAL, v -> {
                if (!hasCorePermissions()) { askPermissions(); toast("Allow the permissions first"); return; }
                s.setActive(true);
                AlarmReceiver.checkIn(this);
                render();
            });
        } else {
            button("Turn check-ins OFF", GREY, v -> confirm("Turn off check-ins?",
                    "Your friend won't be alerted if something happens.", () -> { stopAll(); render(); }));
        }
        gap(12);
        button("🆘  SOS — alert her now", RED, v -> confirm("Send SOS?",
                "Your friend gets an alert right now with your location.", () -> {
                    SyncWorker.enqueue(this, "sos");
                    toast("Sending SOS…");
                }));
        button("Send " + fn + " a test alert", GREY, v -> io.execute(() -> {
            try {
                JSONObject r = Api.call(Api.owner(s, "owner_test"));
                String res = r.optString("push");
                ui.post(() -> toast("sent".equals(res) ? "Test alert sent to " + fn : "Couldn't deliver: " + res));
            } catch (Exception e) { ui.post(() -> toast("Couldn't reach the server")); }
        }));
        gap(20);
        messagesSection(fn);
        gap(16);
        permissionsSection();
        gap(24);
        small("Pair with a different friend", v -> confirm("Start over?",
                "This removes the current pairing. You'll need to send a new invite.", () -> { stopAll(); s.clear(); render(); }));
    }

    private void messagesSection(String fn) {
        text("Quick messages (encrypted)", 18, Color.BLACK, true);
        LinearLayout row = null;
        for (int i = 0; i < Messages.PRESETS.length; i++) {
            if (i % 2 == 0) row = row();
            String m = Messages.PRESETS[i];
            Button b = new Button(this);
            b.setText(m);
            int col = ("Help".equals(m) || "Police".equals(m)) ? RED : ("Home safe".equals(m) || "Yes".equals(m)) ? TEAL : 0xFF334155;
            style(b, col);
            b.setTextSize(15);
            b.setOnClickListener(v -> {
                v.setEnabled(false);
                io.execute(() -> {
                    try {
                        Messages.send(this, m);
                        ui.post(() -> { toast("Sent: " + m); render(); });
                    } catch (Exception e) {
                        SyncWorker.enqueueMessage(this, m); // retry in the background
                        ui.post(() -> { v.setEnabled(true); toast("No connection — will send when online"); });
                    }
                });
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(b, lp);
        }
        text("Help and Police also send your location.", 13, GREY, false);
        org.json.JSONArray h = s.history();
        if (h.length() > 0) {
            gap(8);
            DateFormat tf = DateFormat.getTimeInstance(DateFormat.SHORT);
            for (int i = h.length() - 1; i >= Math.max(0, h.length() - 10); i--) {
                JSONObject m = h.optJSONObject(i);
                if (m == null) continue;
                boolean me = "me".equals(m.optString("from"));
                text((me ? "You" : fn) + " · " + tf.format(new Date(m.optLong("t"))) + ":  " + m.optString("m"),
                        15, me ? GREY : Color.BLACK, !me);
            }
        }
    }

    private void permissionsSection() {
        StringBuilder missing = new StringBuilder();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.append("• Notifications (needed for the prompts)\n");
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            missing.append("• Location\n");
        else if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)
            missing.append("• Location \"Allow all the time\" (so your position is sent even if you can't answer)\n");
        PowerManager pm = getSystemService(PowerManager.class);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName()))
            missing.append("• Battery: unrestricted (so Android doesn't delay check-ins)\n");
        if (missing.length() == 0) { text("✓ All permissions set", 14, TEAL, false); return; }
        text("Needed for this to work reliably:", 15, RED, true);
        text(missing.toString().trim(), 14, GREY, false);
        button("Fix permissions", RED, v -> askPermissions());
    }

    // ---------- actions ----------

    private void shareInvite() {
        String msg = "I set up SafeCheck so you get an alert if I don't check in. Open this on your phone (iPhone: use Safari): "
                + s.inviteLink();
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, msg), "Send invite"));
    }

    private void refreshFriend(boolean loud) {
        io.execute(() -> {
            try {
                JSONObject r = Api.call(Api.owner(s, "owner_status"));
                if (r.optBoolean("joined")) {
                    boolean isNew = s.friendPub() == null;
                    s.setFriendPub(r.getString("friend_pub"));
                    String fn = r.isNull("friend_name") ? null : r.optString("friend_name", null);
                    s.setFriend(fn, r.optBoolean("push_ready"));
                    ui.post(() -> {
                        if (isNew) new AlertDialog.Builder(this).setTitle("Your friend joined ✓")
                                .setMessage((fn == null ? "Your friend" : fn) + " is connected. Compare the safety code with her screen once.")
                                .setPositiveButton("OK", null).show();
                        render();
                        InboxService.start(this);
                    });
                } else if (loud) ui.post(() -> toast("Not joined yet"));
            } catch (Exception e) {
                if (loud) ui.post(() -> toast("Couldn't reach the server"));
            }
        });
    }

    private void stopAll() {
        boolean was = s.active();
        s.setActive(false);
        Scheduler.cancel(this);
        Notify.clearPrompt(this);
        if (was && s.pairId() != null) SyncWorker.enqueue(this, "stop");
    }

    private boolean hasCorePermissions() {
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        return notif && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this).setTitle("Allow location all the time")
                    .setMessage("On the next screen choose \"Allow all the time\". Your location is encrypted on this phone "
                            + "and only your friend can read it, and only if you miss a check-in or press SOS.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 3))
                    .setNegativeButton("Skip", null).show();
            return;
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        render();
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) ui.postDelayed(this::askPermissions, 400);
    }

    // ---------- tiny view helpers ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void gap(int h) { View v = new View(this); root.addView(v, new LinearLayout.LayoutParams(1, dp(h))); }

    private TextView text(String t, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(3), 0, dp(3));
        root.addView(v);
        return v;
    }

    private void card(String title, String body, int bg) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(14));
        c.setBackground(d);
        TextView a = new TextView(this);
        a.setText(title); a.setTextSize(18); a.setTypeface(Typeface.DEFAULT_BOLD); a.setTextColor(Color.BLACK);
        TextView b = new TextView(this);
        b.setText(body); b.setTextSize(15); b.setTextColor(GREY);
        c.addView(a); c.addView(b);
        root.addView(c);
    }

    private void style(Button b, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        b.setBackground(d);
        b.setTextColor(Color.WHITE);
        b.setTextSize(17);
        b.setAllCaps(false);
    }

    private Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        style(b, color);
        b.setMinHeight(dp(56));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        root.addView(b, lp);
        return b;
    }

    private void small(String label, View.OnClickListener l) {
        TextView v = text(label, 14, GREY, false);
        v.setGravity(Gravity.CENTER);
        v.setOnClickListener(l);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void confirm(String title, String msg, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton("Yes", (d, w) -> yes.run()).setNegativeButton("Cancel", null).show();
    }

    private void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }
}
