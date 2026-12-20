package app.safecheck;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** App settings and cached state (private to this app). */
public final class Store {
    private final SharedPreferences p;
    public Store(Context c) { p = c.getSharedPreferences("safecheck2", Context.MODE_PRIVATE); }

    // identity / pairing
    public String pairId() { return p.getString("pair_id", null); }
    public String token() { return p.getString("token", null); }
    public String inviteLink() { return p.getString("invite_link", null); }
    public String myName() { return p.getString("my_name", ""); }
    public String myPub() { return p.getString("my_pub", null); }
    public String myPriv() { return p.getString("my_priv", null); }
    public void setMyName(String n) { p.edit().putString("my_name", n).apply(); }
    public void setMyKeys(String pub, String priv) { p.edit().putString("my_pub", pub).putString("my_priv", priv).apply(); }
    public void savePair(String id, String token, String link) {
        p.edit().putString("pair_id", id).putString("token", token).putString("invite_link", link)
                .remove("other").remove("history").remove("last_event").apply();
    }
    public boolean paired() { return pairId() != null && token() != null; }

    // the other member, as last seen from the server ("status" -> other)
    public JSONObject other() {
        try { String s = p.getString("other", null); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }
    public void setOther(JSONObject o) { p.edit().putString("other", o == null ? null : o.toString()).apply(); }
    public String otherPub() { JSONObject o = other(); return o == null ? null : o.optString("pub", null); }
    public String otherName() { JSONObject o = other(); return o == null ? "your contact" : o.optString("name", "your contact"); }
    public boolean joined() { return otherPub() != null; }

    // my check-ins
    public boolean active() { return p.getBoolean("active", false); }
    public void setActive(boolean a) { p.edit().putBoolean("active", a).apply(); }
    public int intervalMin() { return p.getInt("interval", 30); }
    public void setInterval(int m) { p.edit().putInt("interval", m).apply(); }
    public long nextDue() { return p.getLong("next_due", 0); }
    public void setNextDue(long t) { p.edit().putLong("next_due", t).apply(); }
    public boolean inSync() { return p.getBoolean("in_sync", true); }
    public void setInSync(boolean s) { p.edit().putBoolean("in_sync", s).apply(); }

    // events / messages
    public long lastEventId() { return p.getLong("last_event", 0); }
    public void setLastEventId(long id) { p.edit().putLong("last_event", id).apply(); }
    public synchronized JSONArray history() {
        try { return new JSONArray(p.getString("history", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    /** Adds {id, from:"me"|"other", m, t, loc?}; keeps the newest 60; ignores duplicate ids. */
    public synchronized void addHistory(JSONObject m) {
        JSONArray a = history(), out = new JSONArray();
        long id = m.optLong("id", -1);
        for (int i = 0; i < a.length(); i++) if (id > 0 && a.optJSONObject(i) != null && a.optJSONObject(i).optLong("id") == id) return;
        a.put(m);
        for (int i = Math.max(0, a.length() - 60); i < a.length(); i++) out.put(a.opt(i));
        p.edit().putString("history", out.toString()).apply();
    }

    public void clearPairing() {
        p.edit().remove("pair_id").remove("token").remove("invite_link").remove("other").remove("history")
                .remove("last_event").putBoolean("active", false).apply();
    }
}
