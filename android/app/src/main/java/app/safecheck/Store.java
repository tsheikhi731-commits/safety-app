package app.safecheck;

import android.content.Context;
import android.content.SharedPreferences;

/** Small wrapper around the app's private settings. */
public final class Store {
    private final SharedPreferences p;

    public Store(Context c) { p = c.getSharedPreferences("safecheck", Context.MODE_PRIVATE); }

    public String pairId() { return p.getString("pair_id", null); }
    public String ownerToken() { return p.getString("owner_token", null); }
    public String inviteLink() { return p.getString("invite_link", null); }
    public String friendPub() { return p.getString("friend_pub", null); }
    public String friendName() { return p.getString("friend_name", null); }
    public boolean friendAlertsOn() { return p.getBoolean("friend_push", false); }
    public void setFriend(String name, boolean pushOn) { p.edit().putString("friend_name", name).putBoolean("friend_push", pushOn).apply(); }
    public String ownerPub() { return p.getString("owner_pub", null); }
    public String ownerPriv() { return p.getString("owner_priv", null); }
    public void setOwnerKeys(String pub, String priv) { p.edit().putString("owner_pub", pub).putString("owner_priv", priv).apply(); }
    public boolean ownerKeyUploaded() { return p.getBoolean("owner_key_up", false); }
    public void setOwnerKeyUploaded(boolean b) { p.edit().putBoolean("owner_key_up", b).apply(); }
    public long lastMsgId() { return p.getLong("last_msg", 0); }
    public void setLastMsgId(long id) { p.edit().putLong("last_msg", id).apply(); }
    /** Decrypted message history, newest last, max 40. Each: {id, from:"me"|"friend", m, t}. */
    public synchronized org.json.JSONArray history() {
        try { return new org.json.JSONArray(p.getString("history", "[]")); } catch (Exception e) { return new org.json.JSONArray(); }
    }
    public synchronized void addHistory(org.json.JSONObject m) {
        org.json.JSONArray a = history(), out = new org.json.JSONArray();
        a.put(m);
        for (int i = Math.max(0, a.length() - 40); i < a.length(); i++) out.put(a.opt(i));
        p.edit().putString("history", out.toString()).apply();
    }
    public String name() { return p.getString("name", ""); }
    public boolean active() { return p.getBoolean("active", false); }
    public int intervalMin() { return p.getInt("interval", 30); }
    public long nextDue() { return p.getLong("next_due", 0); }
    public long lastOk() { return p.getLong("last_ok", 0); }
    public boolean serverInSync() { return p.getBoolean("in_sync", true); }

    public void savePair(String id, String owner, String link, String name) {
        p.edit().putString("pair_id", id).putString("owner_token", owner)
                .putString("invite_link", link).putString("name", name)
                .remove("friend_pub").remove("friend_name").remove("friend_push").remove("history").remove("last_msg").putBoolean("active", false).apply();
    }
    public void setFriendPub(String k) { p.edit().putString("friend_pub", k).apply(); }
    public void setActive(boolean a) { p.edit().putBoolean("active", a).apply(); }
    public void setInterval(int m) { p.edit().putInt("interval", m).apply(); }
    public void setNextDue(long t) { p.edit().putLong("next_due", t).apply(); }
    public void setLastOk(long t) { p.edit().putLong("last_ok", t).apply(); }
    public void setInSync(boolean s) { p.edit().putBoolean("in_sync", s).apply(); }
    public void clear() { p.edit().clear().apply(); }
}
