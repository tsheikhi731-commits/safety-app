package app.safecheck;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** Preset quick messages, end-to-end encrypted in both directions. */
public final class Messages {
    public static final String[] PRESETS = {
            "Okay?", "Yes", "No", "Help", "Police", "Where?", "Come",
            "Battery low", "Stay where you are", "Home safe"
    };

    /** Make sure this phone has its own key pair (so the friend can write to us). Blocking. */
    static void ensureKeys(Context c) throws Exception {
        Store s = new Store(c);
        if (s.ownerPub() == null) {
            String[] k = Crypto.newKeyPair();
            s.setOwnerKeys(k[0], k[1]);
            s.setOwnerKeyUploaded(false);
        }
        if (s.pairId() != null && !s.ownerKeyUploaded()) {
            Api.call(Api.owner(s, "owner_key").put("owner_pub", s.ownerPub()));
            s.setOwnerKeyUploaded(true);
        }
    }

    /** Send a preset. Help and Police also carry the current location. Blocking. */
    static void send(Context c, String text) throws Exception {
        Store s = new Store(c);
        if (s.friendPub() == null) throw new Exception("No friend connected yet");
        ensureKeys(c);
        JSONObject plain = new JSONObject().put("m", text).put("t", System.currentTimeMillis());
        if ("Help".equals(text) || "Police".equals(text)) plain.put("loc", Loc.snapshot(c, "msg"));
        Crypto.Sealed to = Crypto.seal(s.friendPub(), plain.toString());
        Crypto.Sealed self = Crypto.seal(s.ownerPub(), plain.toString());
        JSONObject sealed = new JSONObject().put("to", js(to)).put("self", js(self));
        JSONObject r = Api.call(Api.owner(s, "send_owner").put("sealed", sealed));
        s.addHistory(new JSONObject().put("id", r.optLong("id")).put("from", "me").put("m", text).put("t", System.currentTimeMillis()));
    }

    /** Long-poll for messages from the friend. Returns how many new ones arrived. Blocking. */
    static int poll(Context c, int waitSec) throws Exception {
        Store s = new Store(c);
        if (s.pairId() == null || s.friendPub() == null) return 0;
        ensureKeys(c);
        JSONObject r = Api.call(Api.owner(s, "owner_inbox").put("after", s.lastMsgId()).put("wait", waitSec));
        JSONArray a = r.optJSONArray("messages");
        int n = 0;
        if (a == null) return 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.getJSONObject(i);
            long id = m.getLong("id");
            if (id <= s.lastMsgId()) continue;
            s.setLastMsgId(id);
            if (!"friend".equals(m.optString("sender"))) continue; // our own sends are already in history
            try {
                JSONObject to = m.getJSONObject("sealed").getJSONObject("to");
                JSONObject plain = new JSONObject(Crypto.open(s.ownerPriv(), to.getString("e"), to.getString("iv"), to.getString("c")));
                String text = plain.optString("m");
                s.addHistory(new JSONObject().put("id", id).put("from", "friend").put("m", text).put("t", plain.optLong("t")));
                Notify.message(c, (s.friendName() == null ? "Your friend" : s.friendName()) + ": " + text, "Okay?".equals(text) || "Where?".equals(text));
                n++;
            } catch (Exception ignored) { }
        }
        return n;
    }

    private static JSONObject js(Crypto.Sealed x) throws Exception {
        return new JSONObject().put("e", x.e).put("iv", x.iv).put("c", x.c);
    }
}
