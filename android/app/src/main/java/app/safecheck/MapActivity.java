package app.safecheck;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.Executors;

/**
 * Map shown inside the app (so nobody has to leave it and miss a message).
 * mode "live": follows a member's live location; "alert": their alert location; "point": a fixed lat/lon.
 */
public class MapActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private TextView info;
    private boolean ready;
    private double lat = Double.NaN, lon = Double.NaN;

    private static final String HTML = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<link rel='stylesheet' href='https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css'>"
            + "<script src='https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js'></script>"
            + "<style>html,body,#m{margin:0;height:100%}</style></head><body><div id='m'></div><script>"
            + "var map=L.map('m',{zoomControl:true}).setView([41.9,12.5],5);"
            + "L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);"
            + "var mk=null,cc=null,first=true;"
            + "function setPos(a,o,acc,label){if(!mk){mk=L.marker([a,o]).addTo(map);cc=L.circle([a,o],{radius:acc||20,color:'#DB2777'}).addTo(map);}"
            + "else{mk.setLatLng([a,o]);cc.setLatLng([a,o]);cc.setRadius(acc||20);}mk.bindTooltip(label,{permanent:true,direction:'top'});"
            + "if(first){map.setView([a,o],16);first=false;}}"
            + "</script></body></html>";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFFFF7FB);
        int p = dp(14);

        TextView title = new TextView(this);
        title.setText("📍 " + getIntent().getStringExtra("name"));
        title.setTextSize(22); title.setTypeface(Typeface.DEFAULT_BOLD); title.setTextColor(0xFF3B0764);
        title.setPadding(p, p, p, 0);
        root.addView(title);
        info = new TextView(this);
        info.setTextSize(14); info.setTextColor(0xFF7A5A80);
        info.setPadding(p, dp(4), p, dp(8));
        info.setText("Loading…");
        root.addView(info);

        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { ready = true; push(); }
        });
        web.loadDataWithBaseURL("https://map.local/", HTML, "text/html", "UTF-8", null);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout row = new LinearLayout(this);
        row.setPadding(p, dp(8), p, p);
        row.addView(btn("Other maps app", 0xFFA855F7, v -> {
            if (!Double.isNaN(lat)) startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon)));
        }), new LinearLayout.LayoutParams(0, dp(52), 1));
        row.addView(btn("Close", 0xFF7C3AED, v -> finish()), new LinearLayout.LayoutParams(0, dp(52), 1));
        root.addView(row);
        setContentView(root);

        if ("point".equals(getIntent().getStringExtra("mode"))) {
            lat = getIntent().getDoubleExtra("lat", Double.NaN);
            lon = getIntent().getDoubleExtra("lon", Double.NaN);
            info.setText(getIntent().getStringExtra("info") == null ? "" : getIntent().getStringExtra("info"));
        } else ui.post(refresher);
    }

    /** Pulls the latest encrypted position every 15 s and decrypts it here. */
    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            Executors.newSingleThreadExecutor().execute(() -> {
                try { Events.refreshStatus(MapActivity.this); } catch (Exception ignored) { }
                Store s = new Store(MapActivity.this);
                JSONObject m = s.member(getIntent().getStringExtra("member"));
                boolean live = "live".equals(getIntent().getStringExtra("mode"));
                JSONObject loc = live ? Events.liveLocation(s, m) : Events.location(s, m);
                ui.post(() -> {
                    if (isFinishing()) return;
                    DateFormat tf = DateFormat.getTimeInstance(DateFormat.SHORT);
                    if (loc != null && loc.has("lat")) {
                        lat = loc.optDouble("lat"); lon = loc.optDouble("lon");
                        String t = (live ? "Live · " : "Last known · ") + "updated " + tf.format(new Date(loc.optLong("t")))
                                + " · ±" + loc.optInt("acc") + " m" + (loc.has("batt") ? " · battery " + loc.optInt("batt") + "%" : "");
                        if (live && m != null && !m.isNull("live_until")) t += "\nSharing until " + MapActivity.time(m.optString("live_until"));
                        info.setText(t);
                        push();
                    } else info.setText(live ? "They stopped sharing, or no position yet." : "Waiting for their location…");
                });
            });
            ui.postDelayed(this, 15000);
        }
    };

    private void push() {
        if (!ready || Double.isNaN(lat)) return;
        String label = getIntent().getStringExtra("name");
        web.evaluateJavascript("setPos(" + lat + "," + lon + ",20," + JSONObject.quote(label == null ? "" : label) + ")", null);
    }

    static String time(String iso) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return DateFormat.getTimeInstance(DateFormat.SHORT).format(f.parse(iso.substring(0, 19)));
        } catch (Exception e) { return "—"; }
    }

    private Button btn(String label, int color, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextColor(Color.WHITE); b.setTextSize(15);
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(16));
        b.setBackground(d);
        b.setOnClickListener(l);
        return b;
    }

    @Override protected void onDestroy() { ui.removeCallbacks(refresher); web.destroy(); super.onDestroy(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
