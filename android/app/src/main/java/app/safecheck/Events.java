package app.safecheck;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/** Messages, alerts and status sync with the other member. All methods block. */
public final class Events {
    public static final String[] PRESETS = {
            "Okay?", "Yes", "No", "Help", "Police", "Where?", "Come",
            "Battery low", "Stay where you are", "Home safe"
    };

    static void broadcastRefresh(Context c) {
        c.sendBroadcast(new Intent(MainActivity.REFRESH).setPackage(c.getPackageName()));
    }

    /** Pulls both members' status and caches the other one. */
    static JSONObject refreshStatus(Context c) throws Exception {
        Store s = new Store(c);
        JSONObject r = Api.call(Api.me(s, "status"));
        JSONObject o = r.optJSONObject("other");
        s.setOther(o);
        return r;
    }

    /** Decrypts the other member's released location, or null. */
    static JSONObject otherLocation(Store s) {
        JSONObject o = s.other();
        if (o == null) return null;
        JSONObject p = o.optJSONObject("payload");
        if (p == null) return null;
        try {
            return new JSONObject(Crypto.open(s.myPriv(), p.getString("e"), p.getString("iv"), p.getString("c")));
        } catch (Exception e) { return null; }
    }

    /** Sends a text (preset or typed). Help and Police also carry my location. */
    static void send(Context c, String text) throws Exception {
        Store s = new Store(c);
        if (s.otherPub() == null) throw new Exception("Not connected yet");
        JSONObject plain = new JSONObject().put("m", text).put("t", System.currentTimeMillis());
        if ("Help".equals(text) || "Police".equals(text)) plain.put("loc", Loc.snapshot(c, "msg"));
        JSONObject sealed = new JSONObject()
                .put("to", Api.sealed(Crypto.seal(s.otherPub(), plain.toString())))
                .put("self", Api.sealed(Crypto.seal(s.myPub(), plain.toString())));
        JSONObject r = Api.call(Api.me(s, "send").put("sealed", sealed));
        JSONObject h = new JSONObject().put("id", r.optLong("id")).put("from", "me").put("m", text).put("t", plain.getLong("t"));
        if (plain.has("loc")) h.put("loc", plain.get("loc"));
        s.addHistory(h);
    }

    /** SOS: alert right away, then attach my location. */
    static void sos(Context c) throws Exception {
        Store s = new Store(c);
        Api.call(Api.me(s, "sos"));
        try {
            JSONObject sealed = Api.sealForOther(s, Loc.snapshot(c, "sos"));
            if (sealed != null) Api.call(Api.me(s, "location").put("payload", sealed));
        } catch (Exception ignored) { }
    }

    /** Long-polls for new events and reacts to them. Returns the number of new events. */
    static int poll(Context c, int waitSec) throws Exception {
        Store s = new Store(c);
        if (!s.paired()) return 0;
        JSONObject r = Api.call(Api.me(s, "events").put("after", s.lastEventId()).put("wait", waitSec), (waitSec + 20) * 1000);
        JSONArray a = r.optJSONArray("events");
        if (a == null) return 0;
        int n = 0;
        boolean needStatus = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.getJSONObject(i);
            long id = e.getLong("id");
            if (id <= s.lastEventId()) continue;
            s.setLastEventId(id);
            n++;
            boolean mine = e.optBoolean("mine");
            String type = e.optString("type");
            if ("text".equals(type)) {
                try {
                    JSONObject sealed = e.getJSONObject("sealed").getJSONObject(mine ? "self" : "to");
                    JSONObject plain = new JSONObject(Crypto.open(s.myPriv(), sealed.getString("e"), sealed.getString("iv"), sealed.getString("c")));
                    String m = plain.optString("m");
                    JSONObject h = new JSONObject().put("id", id).put("from", mine ? "me" : "other").put("m", m).put("t", plain.optLong("t"));
                    if (plain.has("loc")) h.put("loc", plain.get("loc"));
                    s.addHistory(h);
                    if (!mine) Notify.message(c, s.otherName() + ": " + m + (plain.has("loc") ? " 📍" : ""), m.endsWith("?"));
                } catch (Exception ignored) { }
                continue;
            }
            if (mine) continue;
            needStatus = true;
            switch (type) {
                case "sos":
                case "missed":
                    try { refreshStatus(c); } catch (Exception ignored) { }
                    needStatus = false;
                    AlertActivity.raise(c, type);
                    break;
                case "ok":
                    Notify.cancelAlert(c);
                    Notify.info(c, "✅ " + s.otherName() + " is OK", "They just checked in.");
                    break;
                case "joined":
                    Notify.info(c, "Connected ✓", "You're now connected with your contact.");
                    break;
                case "left":
                    Notify.info(c, s.otherName() + " disconnected", "Create a new invite to reconnect.");
                    break;
                case "test":
                    Notify.info(c, "Test from " + s.otherName(), "Alerts work. No action needed.");
                    break;
            }
        }
        if (needStatus) { try { refreshStatus(c); } catch (Exception ignored) { } }
        if (n > 0) broadcastRefresh(c);
        return n;
    }
}
