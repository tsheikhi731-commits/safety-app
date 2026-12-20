package app.safecheck;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Blocking calls to the SafeCheck server. Never call on the main thread. */
public final class Api {
    public static JSONObject call(JSONObject body) throws Exception { return call(body, 20000); }

    public static JSONObject call(JSONObject body, int readTimeoutMs) throws Exception {
        URL url = new URL(BuildConfig.SERVER_URL + "/functions/v1/v3");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(readTimeoutMs);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        if (in != null) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
        }
        String text = buf.toString("UTF-8");
        JSONObject r = text.isEmpty() ? new JSONObject() : new JSONObject(text);
        if (code >= 400) throw new Exception(r.optString("error", "Server error " + code));
        return r;
    }

    static JSONObject me(Store s, String action) throws Exception {
        return new JSONObject().put("action", action).put("token", s.token());
    }

    static JSONObject sealed(Crypto.Sealed x) throws Exception {
        return new JSONObject().put("e", x.e).put("iv", x.iv).put("c", x.c);
    }

    /** Encrypts separately for every other member: {memberId: box}. Null if nobody else yet. */
    static JSONObject sealForOthers(Store s, JSONObject plain) throws Exception {
        java.util.List<JSONObject> o = s.others();
        if (o.isEmpty()) return null;
        JSONObject map = new JSONObject();
        for (JSONObject m : o) map.put(m.getString("id"), sealed(Crypto.seal(m.getString("pub"), plain.toString())));
        return map;
    }

    /** Same, plus a copy for me (so my own message history can be read back). */
    static JSONObject sealForAll(Store s, JSONObject plain) throws Exception {
        JSONObject map = sealForOthers(s, plain);
        if (map == null) return null;
        map.put(s.memberId(), sealed(Crypto.seal(s.myPub(), plain.toString())));
        return map;
    }

    /** Makes sure this phone has its own key pair. */
    static void ensureKeys(Store s) throws Exception {
        if (s.myPub() == null) {
            String[] k = Crypto.newKeyPair();
            s.setMyKeys(k[0], k[1]);
        }
    }
}
