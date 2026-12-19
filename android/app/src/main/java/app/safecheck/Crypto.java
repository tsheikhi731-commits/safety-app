package app.safecheck;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end encryption to the friend's phone.
 * ECDH P-256 (fresh key per message) + HKDF-SHA256 + AES-256-GCM.
 * The friend's browser holds the only private key that can decrypt.
 */
public final class Crypto {
    private static final byte[] INFO = "safecheck v1".getBytes(StandardCharsets.UTF_8);

    public static final class Sealed {
        public final String e, iv, c;
        Sealed(String e, String iv, String c) { this.e = e; this.iv = iv; this.c = c; }
    }

    static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static byte[] unb64(String s) { return Base64.getUrlDecoder().decode(s); }

    /** friendPub = base64url of the 65-byte uncompressed P-256 point. */
    public static Sealed seal(String friendPub, String plaintext) throws Exception {
        PublicKey peer = decodePoint(unb64(friendPub));
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair eph = kpg.generateKeyPair();

        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(eph.getPrivate());
        ka.doPhase(peer, true);
        byte[] shared = ka.generateSecret();

        byte[] ephRaw = encodePoint((ECPublicKey) eph.getPublic());
        byte[] key = hkdf(shared, ephRaw, INFO, 32);

        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return new Sealed(b64(ephRaw), b64(iv), b64(ct));
    }

    /** Owner's own key pair, for messages from the friend. Returns {publicB64, privatePkcs8B64}. */
    public static String[] newKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        return new String[]{ b64(encodePoint((ECPublicKey) kp.getPublic())), b64(kp.getPrivate().getEncoded()) };
    }

    public static String open(String privPkcs8, String e, String iv, String c) throws Exception {
        java.security.PrivateKey priv = KeyFactory.getInstance("EC")
                .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(unb64(privPkcs8)));
        byte[] ephRaw = unb64(e);
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(priv);
        ka.doPhase(decodePoint(ephRaw), true);
        byte[] key = hkdf(ka.generateSecret(), ephRaw, INFO, 32);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, unb64(iv)));
        return new String(ci.doFinal(unb64(c)), StandardCharsets.UTF_8);
    }

    /** Short code both people compare once, so the server can't swap keys. */
    public static String fingerprint(String friendPub) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(unb64(friendPub));
        long n = 0;
        for (int i = 0; i < 5; i++) n = (n << 8) | (h[i] & 0xff);
        String s = String.format("%012d", n % 1_000_000_000_000L);
        return s.substring(0, 4) + " " + s.substring(4, 8) + " " + s.substring(8);
    }

    static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int len) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        mac.update((byte) 1);
        byte[] t = mac.doFinal();
        byte[] out = new byte[len];
        System.arraycopy(t, 0, out, 0, len);
        return out;
    }

    static byte[] encodePoint(ECPublicKey k) {
        byte[] out = new byte[65];
        out[0] = 4;
        copy32(k.getW().getAffineX(), out, 1);
        copy32(k.getW().getAffineY(), out, 33);
        return out;
    }

    private static void copy32(BigInteger v, byte[] out, int off) {
        byte[] b = v.toByteArray();
        int start = Math.max(0, b.length - 32);
        int n = b.length - start;
        System.arraycopy(b, start, out, off + 32 - n, n);
    }

    static PublicKey decodePoint(byte[] raw) throws Exception {
        if (raw.length != 65 || raw[0] != 4) throw new IllegalArgumentException("bad key");
        byte[] x = new byte[32], y = new byte[32];
        System.arraycopy(raw, 1, x, 0, 32);
        System.arraycopy(raw, 33, y, 0, 32);
        AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
        p.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = p.getParameterSpec(ECParameterSpec.class);
        ECPoint pt = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(pt, spec));
    }
}
