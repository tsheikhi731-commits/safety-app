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
    public static JSONObject call(JSONObject body) throws Exception {
        URL url = new URL(BuildConfig.SERVER_URL + "/functions/v1/api");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = c.getOutputStream()) {
            o.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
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

    static JSONObject owner(Store s, String action) throws Exception {
        return new JSONObject().put("action", action).put("pair_id", s.pairId()).put("owner_token", s.ownerToken());
    }

    /** Encrypts a location for the friend. Returns null if there is no friend key yet. */
    static JSONObject seal(Store s, JSONObject plain) throws Exception {
        if (s.friendPub() == null) return null;
        Crypto.Sealed x = Crypto.seal(s.friendPub(), plain.toString());
        return new JSONObject().put("e", x.e).put("iv", x.iv).put("c", x.c);
    }
}
