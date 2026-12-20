package app.safecheck;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/** Messages, alerts and status sync with the circle. All methods block. */
public final class Events {
    public static final String[] PRESETS = {
            "Okay?", "Yes", "No", "Help", "Police", "Where?", "Come",
            "Battery low", "Stay where you are", "Home safe"
    };

    static void broadcastRefresh(Context c) {
        c.sendBroadcast(new Intent(MainActivity.REFRESH).setPackage(c.getPackageName()));
    }

    /** Pulls everyone's status and caches it. */
    static JSONObject refreshStatus(Context c) throws Exception {
        Store s = new Store(c);
        JSONObject r = Api.call(Api.me(s, "status"));
        JSONArray a = r.optJSONArray("members");
        if (a != null) s.setMembers(a);
        return r;
    }

    /** Decrypts a member's released location (encrypted for me), or null. */
    static JSONObject location(Store s, JSONObject member) {
        if (member == null) return null;
        JSONObject p = member.optJSONObject("payload");
        if (p == null) return null;
        try { return new JSONObject(Crypto.open(s.myPriv(), p.getString("e"), p.getString("iv"), p.getString("c"))); }
        catch (Exception e) { return null; }
    }

    /** Sends a text (preset or typed) to the whole circle. Help and Police also carry my location. */
    static void send(Context c, String text) throws Exception {
        Store s = new Store(c);
        if (!s.hasOthers()) throw new Exception("Nobody else in your circle yet");
        JSONObject plain = new JSONObject().put("m", text).put("t", System.currentTimeMillis()).put("n", s.myName());
        if ("Help".equals(text) || "Police".equals(text)) plain.put("loc", Loc.snapshot(c, "msg"));
        JSONObject r = Api.call(Api.me(s, "send").put("sealed", Api.sealForAll(s, plain)));
        JSONObject h = new JSONObject().put("id", r.optLong("id")).put("from", "me").put("m", text).put("t", plain.getLong("t"));
        if (plain.has("loc")) h.put("loc", plain.get("loc"));
        s.addHistory(h);
    }

    /** SOS: alert everyone right away, then attach my location. */
    static void sos(Context c) throws Exception {
        Store s = new Store(c);
        Api.call(Api.me(s, "sos"));
        try {
            JSONObject map = Api.sealForOthers(s, Loc.snapshot(c, "sos"));
            if (map != null) Api.call(Api.me(s, "location").put("payload", map));
        } catch (Exception ignored) { }
    }

    /** Live location (encrypted for me) of a member who is sharing, or null. */
    static JSONObject liveLocation(Store s, JSONObject member) {
        if (member == null || member.isNull("live_until")) return null;
        JSONObject p = member.optJSONObject("live");
        if (p == null) return null;
        try { return new JSONObject(Crypto.open(s.myPriv(), p.getString("e"), p.getString("iv"), p.getString("c"))); }
        catch (Exception e) { return null; }
    }

    static void liveStart(Context c, int minutes) throws Exception {
        Store s = new Store(c);
        JSONObject b = Api.me(s, "live_start").put("minutes", minutes);
        JSONObject map = Api.sealForOthers(s, Loc.snapshot(c, "live"));
        if (map != null) b.put("payload", map);
        Api.call(b);
        s.setLiveUntil(System.currentTimeMillis() + minutes * 60_000L);
        InboxService.start(c);
    }

    static void liveStop(Context c) throws Exception {
        Store s = new Store(c);
        s.setLiveUntil(0);
        Api.call(Api.me(s, "live_stop"));
    }

    /** Sends one live position update (called every ~30 s while sharing). */
    static void liveTick(Context c) throws Exception {
        Store s = new Store(c);
        if (!s.sharingLive()) return;
        JSONObject map = Api.sealForOthers(s, Loc.snapshot(c, "live"));
        if (map == null) return;
        JSONObject r = Api.call(Api.me(s, "live_update").put("payload", map));
        if (r.optBoolean("stopped")) s.setLiveUntil(0);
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
            String type = e.optString("type"), who = e.optString("from_name", "Someone"), fromId = e.optString("from_member");
            if ("text".equals(type)) {
                JSONObject box = e.optJSONObject("sealed");
                if (box == null) continue; // sent before I joined
                try {
                    JSONObject plain = new JSONObject(Crypto.open(s.myPriv(), box.getString("e"), box.getString("iv"), box.getString("c")));
                    String m = plain.optString("m");
                    JSONObject h = new JSONObject().put("id", id).put("from", mine ? "me" : who).put("m", m).put("t", plain.optLong("t"));
                    if (plain.has("loc")) h.put("loc", plain.get("loc"));
                    s.addHistory(h);
                    if (!mine) Notify.message(c, who + ": " + m + (plain.has("loc") ? " 📍" : ""), m.endsWith("?"));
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
                    AlertActivity.raise(c, type, fromId, who);
                    break;
                case "ok":
                    Notify.cancelAlert(c);
                    Notify.info(c, "✅ " + who + " is OK", "They just checked in.");
                    break;
                case "joined":
                    Notify.info(c, who + " joined your circle", "Compare safety codes once.");
                    break;
                case "left":
                    Notify.info(c, who + " left your circle", "");
                    break;
                case "test":
                    Notify.info(c, "Test from " + who, "Alerts work. No action needed.");
                    break;
                case "live_start":
                    Notify.info(c, "📍 " + who + " is sharing their location", "Open Project Sharing to see the map.");
                    break;
            }
        }
        if (needStatus) { try { refreshStatus(c); } catch (Exception ignored) { } }
        if (n > 0) broadcastRefresh(c);
        return n;
    }
}
