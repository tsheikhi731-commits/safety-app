package app.safecheck;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    static final String REFRESH = "app.safecheck.REFRESH";
    // Palette: white, pink, red and purple.
    private static final int TEAL = 0xFF7C3AED /* purple */, PINK = 0xFFDB2777, RED = 0xFFDC2626, DARK = 0xFFA855F7 /* light purple */;
    private int BG = 0xFFFFF7FB, GREY = 0xFF7A5A80, TXT = 0xFF3B0764;
    private boolean night;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Store s;
    private LinearLayout root;
    private String pendingInvite; // link received via deep link or paste
    private String draft = "";    // text box survives re-renders

    private final BroadcastReceiver refresher = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { softRender(); }
    };

    /** Re-draw unless the user is typing (re-drawing would close the keyboard). */
    private void softRender() {
        if (getCurrentFocus() instanceof EditText) return;
        render();
    }
    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (s.paired()) io.execute(() -> {
                try { Events.refreshStatus(MainActivity.this); ui.post(MainActivity.this::softRender); } catch (Exception ignored) { }
            });
            ui.postDelayed(this, 15000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        if (Build.VERSION.SDK_INT >= 29) setTheme(android.R.style.Theme_DeviceDefault_DayNight);
        super.onCreate(b);
        s = new Store(this);
        Scheduler.channels(this);
        night = Build.VERSION.SDK_INT >= 29 && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (night) { BG = 0xFF1A0B24; GREY = 0xFFD8B4FE; TXT = 0xFFFDF4FF; }
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        root.setPadding(p, dp(20), p, p);
        sv.addView(root);
        setContentView(sv);
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setStatusBarColor(BG);
        takeInvite(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); takeInvite(i); render(); }

    private void takeInvite(Intent i) {
        Uri d = i == null ? null : i.getData();
        if (d != null) pendingInvite = d.toString();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(refresher, new IntentFilter(REFRESH), RECEIVER_NOT_EXPORTED);
        else registerReceiver(refresher, new IntentFilter(REFRESH));
        InboxService.start(this);
        ui.post(poller);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(poller);
        try { unregisterReceiver(refresher); } catch (Exception ignored) { }
    }

    // ================= screens =================

    private void render() {
        root.removeAllViews();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView d1 = new android.widget.ImageView(this);
        d1.setImageResource(R.drawable.doll_pink);
        head.addView(d1, new LinearLayout.LayoutParams(dp(58), dp(72)));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView ttl = new TextView(this);
        ttl.setText("Project Sharing"); ttl.setTextSize(28); ttl.setTypeface(Typeface.DEFAULT_BOLD); ttl.setTextColor(night ? 0xFFF9A8D4 : PINK);
        TextView sub = new TextView(this);
        sub.setText("Shared with your group 💜"); sub.setTextSize(14); sub.setTextColor(GREY);
        mid.addView(ttl); mid.addView(sub);
        head.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.ImageView d2 = new android.widget.ImageView(this);
        d2.setImageResource(R.drawable.doll_purple);
        head.addView(d2, new LinearLayout.LayoutParams(dp(58), dp(72)));
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));
        gap(12);
        if (!s.paired()) renderSetup();
        else if (!s.hasOthers()) renderWaiting();
        else renderMain();
    }

    private void renderSetup() {
        text("Your name", 16, TXT, true);
        EditText name = new EditText(this);
        name.setHint("e.g. Atoo");
        name.setText(s.myName());
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        root.addView(name);
        gap(8);

        if (pendingInvite != null) {
            card("Invite received ✓", "Enter your name and tap Join.", 0xFFFCE7F3);
            button("Join", TEAL, v -> join(name.getText().toString().trim(), pendingInvite, v));
        } else {
            button("Start a new circle", TEAL, v -> create(name.getText().toString().trim(), v));
            gap(10);
            text("Got an invite link? Paste it here:", 15, GREY, false);
            EditText link = new EditText(this);
            link.setHint("https://…#p=…&i=…");
            link.setSingleLine(true);
            root.addView(link);
            button("Join with this invite", DARK, v -> join(name.getText().toString().trim(), link.getText().toString(), v));
        }
        gap(16);
        permissionsSection();
        aboutSection();
    }

    private void create(String name, View v) {
        if (name.isEmpty()) { toast("Enter your name first"); return; }
        v.setEnabled(false);
        io.execute(() -> {
            try {
                Api.ensureKeys(s);
                s.setMyName(name);
                JSONObject r = Api.call(new JSONObject().put("action", "create").put("name", name)
                        .put("pub", s.myPub()).put("platform", "android"));
                String link = BuildConfig.FRIEND_PAGE + "#c=" + r.getString("circle_id") + "&i=" + r.getString("invite_token");
                s.saveCircle(r.getString("circle_id"), r.getString("member_id"), r.getString("token"), link);
                Events.refreshStatus(this);
                ui.post(() -> { render(); shareInvite(); InboxService.start(this); });
            } catch (Exception e) {
                ui.post(() -> { v.setEnabled(true); toast("Couldn't reach the server: " + e.getMessage()); });
            }
        });
    }

    private void join(String name, String link, View v) {
        if (name.isEmpty()) { toast("Enter your name first"); return; }
        Matcher m = Pattern.compile("c=([0-9a-f-]{36}).*?i=([A-Za-z0-9_-]{20,})").matcher(link == null ? "" : link);
        if (!m.find()) { toast("That doesn't look like an invite link"); return; }
        String pid = m.group(1), inv = m.group(2);
        v.setEnabled(false);
        io.execute(() -> {
            try {
                Api.ensureKeys(s);
                s.setMyName(name);
                JSONObject r = Api.call(new JSONObject().put("action", "join").put("circle_id", pid).put("invite_token", inv)
                        .put("name", name).put("pub", s.myPub()).put("platform", "android"));
                s.saveCircle(pid, r.getString("member_id"), r.getString("token"), null);
                Events.refreshStatus(this);
                pendingInvite = null;
                ui.post(() -> { render(); InboxService.start(this); toast("Joined the circle with " + s.othersLabel()); });
            } catch (Exception e) {
                ui.post(() -> { v.setEnabled(true); toast(e.getMessage()); });
            }
        });
    }

    private void renderWaiting() {
        card("Your circle is ready — invite up to 4 people", "Send them the invite. On iPhone they use the web page; "
                + "on Android they can install this app too and paste the link. One link works for everyone.", 0xFFFFE4E6);
        inviteButtons();
        gap(14);
        button("🆘  SOS", RED, v -> new AlertDialog.Builder(this).setTitle("SOS isn't active yet")
                .setMessage("Nobody would receive it yet. As soon as someone joins, SOS pops up a full-screen alarm on their device with your location.")
                .setPositiveButton("OK", null).show());
        text("SOS works as soon as someone joins.", 13, GREY, false);
        gap(14);
        permissionsSection();
        gap(20);
        small("Delete this circle", v -> confirm("Delete circle?", "The invite link will stop working.", this::leave));
    }

    private void renderMain() {
        String on = s.othersLabel();
        DateFormat tf = DateFormat.getTimeInstance(DateFormat.SHORT);

        // ---- the others ----
        for (JSONObject o : s.others()) {
            String nm = o.optString("name");
            if (o.optBoolean("released")) {
                boolean sos = "sos".equals(o.optString("release_reason"));
                String mid = o.optString("id");
                personCard(nm, (sos ? "🆘 Sent SOS" : "⚠️ Missed a check-in") + " — tap to see location", RED, 0xFFFEE2E2)
                        .setOnClickListener(v -> startActivity(new Intent(this, AlertActivity.class)
                                .putExtra("type", sos ? "sos" : "missed").putExtra("member", mid).putExtra("name", nm)));
            } else {
                String st;
                JSONObject live = Events.liveLocation(s, o);
                if (o.optBoolean("active"))
                    st = "Check-ins ON · last OK " + time(o.optString("last_ok")) + " · next " + time(o.optString("next_due"));
                else st = "Check-ins off" + (!o.isNull("last_ok") ? " · last OK " + time(o.optString("last_ok")) : "");
                if ("web".equals(o.optString("platform")) && !o.optBoolean("push_ready"))
                    st += "\n⚠️ Alerts are OFF on their device — ask them to allow notifications.";
                int col = !o.optBoolean("active") ? 0xFFC4B5FD : 0xFFEC4899;
                if (live != null && live.has("lat")) {
                    st = "📍 Sharing live location — tap to open map\n(updated " + time(o.optString("live_at")) + ", until " + time(o.optString("live_until")) + ")\n" + st;
                    String lid = o.optString("id");
                    personCard(nm, st, 0xFF7C3AED, 0xFFF3E8FF).setOnClickListener(v -> startActivity(new Intent(this, MapActivity.class)
                            .putExtra("mode", "live").putExtra("member", lid).putExtra("name", nm)));
                } else personCard(nm, st, col, 0xFFF3E8FF);
            }
        }
        if (s.members().length() < 5) {
            Button inv = button("➕ Invite someone (" + s.members().length() + "/5)", DARK, v -> inviteButtonsDialog());
            inv.setMinHeight(dp(46));
        }
        gap(10);

        // ---- me ----
        if (s.active()) {
            card("My check-ins: ON every " + s.intervalMin() + " min",
                    "Next: " + tf.format(new Date(s.nextDue())) + ". If I miss it, " + on + " is alerted "
                            + Scheduler.GRACE_MIN + " min later." + (s.inSync() ? "" : "\n⏳ Syncing…"), 0xFFFCE7F3);
        } else {
            card("My check-ins: OFF", "Turn on when you go out.", 0xFFF5F3FF);
        }
        Button ok = button("✅  I'm OK", PINK, v -> { AlarmReceiver.checkIn(this); toast("Checked in"); render(); });
        ok.setTextSize(21);
        ok.setMinHeight(dp(72));
        if (!s.active()) {
            LinearLayout row = row();
            for (int m : new int[]{15, 30, 60}) {
                Button b = new Button(this);
                b.setText(m + " min");
                style(b, m == s.intervalMin() ? TEAL : 0xFFD8B4FE);
                b.setOnClickListener(v -> { s.setInterval(m); render(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
                lp.setMargins(dp(3), dp(6), dp(3), 0);
                row.addView(b, lp);
            }
            button("Turn my check-ins ON", TEAL, v -> {
                if (!hasCorePermissions()) { askPermissions(); toast("Allow the permissions first"); return; }
                s.setActive(true);
                AlarmReceiver.checkIn(this);
                render();
            });
        } else {
            button("Turn my check-ins OFF", GREY, v -> confirm("Turn off check-ins?",
                    on + " won't be alerted if something happens.", () -> { stopCheckins(); render(); }));
        }
        // ---- my live location ----
        gap(10);
        if (s.sharingLive()) {
            card("📍 Sharing my live location", "Until " + tf.format(new Date(s.liveUntil())) + ". Updated every 30 seconds, encrypted.", 0xFFF3E8FF);
            button("Stop sharing live location", DARK, v -> io.execute(() -> {
                try { Events.liveStop(this); } catch (Exception ignored) { }
                ui.post(this::render);
            }));
        } else {
            text("Share my live location:", 15, TXT, true);
            LinearLayout lrow = row();
            int[] mins = {15, 60, 240};
            String[] labels = {"15 min", "1 hour", "4 hours"};
            for (int i = 0; i < mins.length; i++) {
                int mm = mins[i];
                Button b = new Button(this);
                b.setText(labels[i]);
                style(b, TEAL);
                b.setTextSize(15);
                b.setOnClickListener(v -> {
                    if (!hasCorePermissions()) { askPermissions(); return; }
                    v.setEnabled(false);
                    io.execute(() -> {
                        try { Events.liveStart(this, mm); ui.post(() -> { toast("Sharing live location"); render(); }); }
                        catch (Exception e) { ui.post(() -> { v.setEnabled(true); toast("Couldn't start: " + e.getMessage()); }); }
                    });
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                lrow.addView(b, lp);
            }
        }
        gap(10);
        String sosLabel = "🆘  Hold for SOS";
        Button sos = button(sosLabel, RED, null);
        sos.setMinHeight(dp(84));
        sos.setTextSize(22);
        holdToSos(sos, sosLabel);
        text("Alerts " + on + " with a full-screen alarm and your location.", 13, GREY, false).setGravity(Gravity.CENTER);

        // ---- messages ----
        gap(16);
        text("Messages (encrypted)", 18, TXT, true);
        LinearLayout row = null;
        for (int i = 0; i < Events.PRESETS.length; i++) {
            if (i % 2 == 0) row = row();
            String m = Events.PRESETS[i];
            Button b = new Button(this);
            b.setText(m);
            style(b, ("Help".equals(m) || "Police".equals(m)) ? RED : ("Home safe".equals(m) || "Yes".equals(m)) ? PINK : DARK);
            b.setTextSize(15);
            b.setOnClickListener(v -> sendText(m, v));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(b, lp);
        }
        LinearLayout box = row();
        EditText input = new EditText(this);
        input.setHint("Write anything (e.g. an address)…");
        input.setText(draft);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(4);
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
            public void onTextChanged(CharSequence a, int b, int c, int d) { draft = a.toString(); }
            public void afterTextChanged(android.text.Editable e) { }
        });
        box.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = new Button(this);
        send.setText("Send");
        style(send, TEAL);
        send.setOnClickListener(v -> {
            String t = draft.trim();
            if (t.isEmpty()) return;
            if (t.length() > 500) { toast("Too long (max 500 characters)"); return; }
            draft = "";
            sendText(t, v);
        });
        box.addView(send, new LinearLayout.LayoutParams(-2, dp(52)));
        text("Help and Police also send your location.", 13, GREY, false);
        JSONArray h = s.history();
        for (int i = h.length() - 1; i >= Math.max(0, h.length() - 15); i--) {
            JSONObject m = h.optJSONObject(i);
            if (m == null) continue;
            boolean me = "me".equals(m.optString("from"));
            TextView tv = text((me ? "You" : m.optString("from")) + " · " + tf.format(new Date(m.optLong("t"))) + ":  " + m.optString("m")
                    + (m.has("loc") ? "  📍" : ""), 15, me ? GREY : TXT, !me);
            JSONObject loc = m.optJSONObject("loc");
            String who = me ? "You" : m.optString("from");
            if (loc != null && loc.has("lat")) tv.setOnClickListener(v -> startActivity(new Intent(this, MapActivity.class)
                    .putExtra("mode", "point").putExtra("name", who).putExtra("lat", loc.optDouble("lat")).putExtra("lon", loc.optDouble("lon"))
                    .putExtra("info", "Sent with \"" + m.optString("m") + "\"")));
        }

        // ---- settings ----
        gap(18);
        try {
            text("Safety codes — compare once with each person:", 15, TXT, true);
            text("You: " + Crypto.fingerprint(s.myPub()), 14, GREY, false);
            for (JSONObject o : s.others()) text(o.optString("name") + ": " + Crypto.fingerprint(o.optString("pub")), 14, GREY, false);
        } catch (Exception ignored) { }
        button("Send everyone a test alert", GREY, v -> io.execute(() -> {
            try {
                JSONObject r = Api.call(Api.me(s, "test"));
                ui.post(() -> toast("Test sent" + ("sent".equals(r.optString("push")) || "n/a".equals(r.optString("push")) ? "" : " (their alerts may be off)")));
            } catch (Exception e) { ui.post(() -> toast("Couldn't reach the server")); }
        }));
        gap(10);
        permissionsSection();
        gap(20);
        aboutSection();
        small("Leave this circle", v -> confirm("Leave the circle?", "You'll need a new invite to rejoin.", this::leave));
    }

    // ================= actions =================

    private void sendSos() {
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("Sending SOS…").setCancelable(false).show();
        io.execute(() -> {
            try {
                Events.sos(this);
                ui.post(() -> { wait.dismiss(); new AlertDialog.Builder(this).setTitle("SOS sent ✓")
                        .setMessage(s.othersLabel() + " have been alerted with your location.").setPositiveButton("OK", null).show(); });
            } catch (Exception e) {
                SyncWorker.enqueue(this, "sos");
                ui.post(() -> { wait.dismiss(); new AlertDialog.Builder(this).setTitle("No connection")
                        .setMessage("SOS will be sent automatically as soon as you're online. If you can, call 112.")
                        .setPositiveButton("OK", null).show(); });
            }
        });
    }

    private void sendText(String m, View v) {
        v.setEnabled(false);
        io.execute(() -> {
            try {
                Events.send(this, m);
                ui.post(() -> { toast("Sent"); render(); });
            } catch (Exception e) {
                SyncWorker.enqueueMessage(this, m);
                ui.post(() -> { v.setEnabled(true); toast("No connection — will send when online"); });
            }
        });
    }

    private void inviteButtons() {
        button("Share invite link", TEAL, v -> withFreshInvite(this::shareInvite));
        button("Copy invite link", GREY, v -> withFreshInvite(() -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("invite", s.inviteLink()));
            toast("Copied");
        }));
    }

    private void inviteButtonsDialog() {
        new AlertDialog.Builder(this).setTitle("Invite someone")
                .setMessage("Up to 5 people per circle. A new link is made each time; older links stop working.")
                .setPositiveButton("Share link", (d, w) -> withFreshInvite(this::shareInvite))
                .setNeutralButton("Copy link", (d, w) -> withFreshInvite(() -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("invite", s.inviteLink()));
                    toast("Copied");
                }))
                .setNegativeButton("Cancel", null).show();
    }

    /** Asks the server for a fresh invite link, then runs `then`. */
    private void withFreshInvite(Runnable then) {
        io.execute(() -> {
            try {
                JSONObject r = Api.call(Api.me(s, "invite"));
                s.setInviteLink(BuildConfig.FRIEND_PAGE + "#c=" + r.getString("circle_id") + "&i=" + r.getString("invite_token"));
                ui.post(then);
            } catch (Exception e) { ui.post(() -> toast(e.getMessage())); }
        });
    }

    private void shareInvite() {
        String msg = "Join my Project Sharing group (iPhone: open in Safari): " + s.inviteLink();
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, msg), "Send invite"));
    }

    private void stopCheckins() {
        boolean was = s.active();
        s.setActive(false);
        Scheduler.cancel(this);
        Notify.clearPrompt(this);
        if (was && s.paired()) SyncWorker.enqueue(this, "stop");
    }

    private void leave() {
        stopCheckins();
        String tk = s.token();
        io.execute(() -> { try { Api.call(new JSONObject().put("action", "leave").put("token", tk)); } catch (Exception ignored) { } });
        s.clearCircle();
        InboxService.stop(this);
        render();
    }

    private boolean hasCorePermissions() {
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        return notif && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean fullScreenOk() {
        return Build.VERSION.SDK_INT < 34 || getSystemService(android.app.NotificationManager.class).canUseFullScreenIntent();
    }

    private void aboutSection() {
        gap(14);
        text("About your data", 15, TXT, true);
        text("• Locations and messages are end-to-end encrypted on your device. The server can't read them.\n• Only each person's latest location is kept; it's replaced every time.\n• Messages and alerts are deleted automatically after 30 days.\n• Saved in plain form: names, check-in times and settings, and when alerts happened.\n• Never saved: private keys, phone numbers, contacts.", 13, GREY, false);
    }

    private void permissionsSection() {
        StringBuilder miss = new StringBuilder();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            miss.append("• Notifications\n");
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            miss.append("• Location\n");
        else if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)
            miss.append("• Location \"Allow all the time\"\n");
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
            miss.append("• Battery: unrestricted\n");
        if (!fullScreenOk()) miss.append("• Full-screen alerts (for SOS pop-ups)\n");
        if (miss.length() == 0) { text("✓ All permissions set", 14, TEAL, false); return; }
        text("Needed so alerts always get through:", 15, RED, true);
        text(miss.toString().trim(), 14, GREY, false);
        button("Fix permissions", RED, v -> askPermissions());
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1); return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 2); return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this).setTitle("Allow location all the time")
                    .setMessage("Choose \"Allow all the time\" on the next screen. Your location is encrypted on this phone and your contact "
                            + "can only see it if you miss a check-in, press SOS, or send Help/Police.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 3))
                    .setNegativeButton("Skip", (d, w) -> askBatteryAndFullScreen()).show();
            return;
        }
        askBatteryAndFullScreen();
    }

    private void askBatteryAndFullScreen() {
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) {
            try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            return;
        }
        if (!fullScreenOk()) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()))); }
            catch (Exception ignored) { }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        render();
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) ui.postDelayed(this::askPermissions, 400);
    }

    // ================= view helpers =================

    private String time(String isoTime) {
        if (isoTime == null || isoTime.isEmpty() || "null".equals(isoTime)) return "—";
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return DateFormat.getTimeInstance(DateFormat.SHORT).format(f.parse(isoTime.substring(0, 19)));
        } catch (Exception e) { return "—"; }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void gap(int h) { root.addView(new View(this), new LinearLayout.LayoutParams(1, dp(h))); }

    private TextView text(String t, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(3), 0, dp(3));
        root.addView(v);
        return v;
    }

    private LinearLayout card(String title, String body, int bg) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable d = new GradientDrawable();
        d.setColor(night ? darken(bg) : bg); d.setCornerRadius(dp(18));
        c.setBackground(d);
        TextView a = new TextView(this);
        a.setText(title); a.setTextSize(18); a.setTypeface(Typeface.DEFAULT_BOLD); a.setTextColor(TXT);
        TextView b = new TextView(this);
        b.setText(body); b.setTextSize(15); b.setTextColor(GREY);
        c.addView(a); c.addView(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        root.addView(c, lp);
        return c;
    }

    /** Dark-mode version of a light card colour. */
    private int darken(int c) {
        switch (c) {
            case 0xFFFEE2E2: return 0xFF4C1525;
            case 0xFFFCE7F3: return 0xFF4A1238;
            case 0xFFF3E8FF: return 0xFF2E1450;
            case 0xFFFFE4E6: return 0xFF4A1A2A;
            default: return 0xFF2A1438;
        }
    }

    /** A person row: coloured avatar with their initial, name and status. */
    private LinearLayout personCard(String name, String status, int statusColor, int bg) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable d = new GradientDrawable();
        d.setColor(night ? darken(bg) : bg); d.setCornerRadius(dp(18));
        c.setBackground(d);
        TextView av = new TextView(this);
        av.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
        av.setTextColor(Color.WHITE); av.setTextSize(20); av.setTypeface(Typeface.DEFAULT_BOLD); av.setGravity(Gravity.CENTER);
        GradientDrawable ad = new GradientDrawable();
        ad.setShape(GradientDrawable.OVAL); ad.setColor(statusColor);
        ad.setStroke(dp(3), night ? 0xFF1A0B24 : Color.WHITE);
        av.setBackground(ad);
        c.addView(av, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, 0, 0);
        TextView a = new TextView(this);
        a.setText(name); a.setTextSize(18); a.setTypeface(Typeface.DEFAULT_BOLD); a.setTextColor(TXT);
        TextView b = new TextView(this);
        b.setText(status); b.setTextSize(14); b.setTextColor(GREY);
        col.addView(a); col.addView(b);
        c.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        root.addView(c, lp);
        return c;
    }

    /** SOS that only fires after holding for 1.5 s, so it can't go off by accident. */
    private void holdToSos(Button b, String label) {
        Runnable fire = () -> {
            b.setText(label);
            android.os.Vibrator vb = getSystemService(android.os.Vibrator.class);
            if (vb != null) vb.vibrate(android.os.VibrationEffect.createOneShot(300, 255));
            sendSos();
        };
        b.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    b.setText("Keep holding…");
                    ui.postDelayed(fire, 1500);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (e.getEventTime() - e.getDownTime() < 1500) toast("Press and hold for 1.5 seconds to send SOS");
                    // fall through
                case android.view.MotionEvent.ACTION_CANCEL:
                    ui.removeCallbacks(fire);
                    b.setText(label);
                    v.performClick();
                    return true;
            }
            return false;
        });
        b.setOnClickListener(v -> { });
    }

    private void style(Button b, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(16));
        b.setBackground(d);
        b.setStateListAnimator(null);
        b.setTextColor(Color.WHITE);
        b.setTextSize(17);
        b.setAllCaps(false);
    }

    private Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        style(b, color);
        b.setMinHeight(dp(54));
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
        r.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void confirm(String title, String msg, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton("Yes", (d, w) -> yes.run()).setNegativeButton("Cancel", null).show();
    }

    private void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }
}
