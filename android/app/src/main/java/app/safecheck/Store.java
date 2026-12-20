package app.safecheck;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** App settings and cached state (private to this app). */
public final class Store {
    private final SharedPreferences p;
    public Store(Context c) { p = c.getSharedPreferences("safecheck3", Context.MODE_PRIVATE); }

    // identity / circle
    public String circleId() { return p.getString("circle_id", null); }
    public String memberId() { return p.getString("member_id", null); }
    public String token() { return p.getString("token", null); }
    public String inviteLink() { return p.getString("invite_link", null); }
    public void setInviteLink(String l) { p.edit().putString("invite_link", l).apply(); }
    public String myName() { return p.getString("my_name", ""); }
    public String myPub() { return p.getString("my_pub", null); }
    private String privCache;
    /** Private key, kept encrypted by the Android Keystore (old plain copies are migrated on first use). */
    public synchronized String myPriv() {
        if (privCache != null) return privCache;
        try {
            String plain = p.getString("my_priv", null);
            if (plain != null) { // migrate from older versions
                p.edit().putString("my_priv_enc", KeyVault.seal(plain)).remove("my_priv").apply();
                return privCache = plain;
            }
            String enc = p.getString("my_priv_enc", null);
            return enc == null ? null : (privCache = KeyVault.open(enc));
        } catch (Exception e) { return null; }
    }
    public void setMyName(String n) { p.edit().putString("my_name", n).apply(); }
    public synchronized void setMyKeys(String pub, String priv) {
        try {
            p.edit().putString("my_pub", pub).putString("my_priv_enc", KeyVault.seal(priv)).remove("my_priv").apply();
            privCache = priv;
        } catch (Exception e) { throw new RuntimeException("Couldn't protect the key", e); }
    }
    public void saveCircle(String circle, String member, String token, String link) {
        p.edit().putString("circle_id", circle).putString("member_id", member).putString("token", token)
                .putString("invite_link", link).remove("members").remove("history").remove("last_event").apply();
    }
    public boolean paired() { return circleId() != null && token() != null; }

    // circle members, as last seen from the server
    public JSONArray members() {
        try { return new JSONArray(p.getString("members", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    public void setMembers(JSONArray a) { p.edit().putString("members", a.toString()).apply(); }
    /** Everyone except me. */
    public java.util.List<JSONObject> others() {
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        JSONArray a = members();
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m != null && !m.optBoolean("me") && !m.optString("id").equals(memberId())) out.add(m);
        }
        return out;
    }
    public JSONObject member(String id) {
        JSONArray a = members();
        for (int i = 0; i < a.length(); i++) { JSONObject m = a.optJSONObject(i); if (m != null && id != null && id.equals(m.optString("id"))) return m; }
        return null;
    }
    public boolean hasOthers() { return !others().isEmpty(); }
    /** "Sara", "Sara and Leo", "Sara, Leo and Mia" — or "your circle". */
    public String othersLabel() {
        java.util.List<JSONObject> o = others();
        if (o.isEmpty()) return "your circle";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < o.size(); i++) {
            if (i > 0) b.append(i == o.size() - 1 ? " and " : ", ");
            b.append(o.get(i).optString("name"));
        }
        return b.toString();
    }

    // my check-ins
    public boolean active() { return p.getBoolean("active", false); }
    public void setActive(boolean a) { p.edit().putBoolean("active", a).apply(); }
    public int intervalMin() { return p.getInt("interval", 30); }
    public void setInterval(int m) { p.edit().putInt("interval", m).apply(); }
    public long nextDue() { return p.getLong("next_due", 0); }
    public void setNextDue(long t) { p.edit().putLong("next_due", t).apply(); }
    public boolean inSync() { return p.getBoolean("in_sync", true); }
    public void setInSync(boolean s) { p.edit().putBoolean("in_sync", s).apply(); }

    // live location sharing (until this time, in ms)
    public long liveUntil() { return p.getLong("live_until", 0); }
    public void setLiveUntil(long t) { p.edit().putLong("live_until", t).apply(); }
    public boolean sharingLive() { return liveUntil() > System.currentTimeMillis(); }

    // events / messages
    public long lastEventId() { return p.getLong("last_event", 0); }
    public void setLastEventId(long id) { p.edit().putLong("last_event", id).apply(); }
    public synchronized JSONArray history() {
        try { return new JSONArray(p.getString("history", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    /** Adds {id, from (name or "me"), m, t, loc?}; keeps newest 80; ignores duplicate ids. */
    public synchronized void addHistory(JSONObject m) {
        JSONArray a = history(), out = new JSONArray();
        long id = m.optLong("id", -1);
        for (int i = 0; i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (id > 0 && x != null && x.optLong("id") == id) return; }
        a.put(m);
        long cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        for (int i = Math.max(0, a.length() - 80); i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("t") > 0 && x.optLong("t") < cutoff) continue; // older than 30 days
            out.put(x);
        }
        p.edit().putString("history", out.toString()).apply();
    }

    public void clearCircle() {
        p.edit().remove("circle_id").remove("member_id").remove("token").remove("invite_link").remove("members")
                .remove("history").remove("last_event").remove("live_until").putBoolean("active", false).apply();
    }
}
