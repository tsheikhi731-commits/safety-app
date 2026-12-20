// Friend-side crypto. The private key is created here, is non-extractable,
// and never leaves this phone. Mirrors Crypto.java on the Android side.
const SC_INFO = new TextEncoder().encode("safecheck v1");

function scB64(buf) {
  let s = "";
  for (const b of new Uint8Array(buf)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
function scUnb64(s) {
  s = s.replace(/-/g, "+").replace(/_/g, "/");
  while (s.length % 4) s += "=";
  return Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
}

async function scGenerateKeys() {
  const kp = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);
  const pub = scB64(await crypto.subtle.exportKey("raw", kp.publicKey));
  return { privateKey: kp.privateKey, pub };
}

async function scOpen(privateKey, sealed) {
  const ephRaw = scUnb64(sealed.e);
  const eph = await crypto.subtle.importKey("raw", ephRaw, { name: "ECDH", namedCurve: "P-256" }, false, []);
  const shared = await crypto.subtle.deriveBits({ name: "ECDH", public: eph }, privateKey, 256);
  const hk = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveKey"]);
  const aes = await crypto.subtle.deriveKey(
    { name: "HKDF", hash: "SHA-256", salt: ephRaw, info: SC_INFO },
    hk, { name: "AES-GCM", length: 256 }, false, ["decrypt"]);
  const pt = await crypto.subtle.decrypt({ name: "AES-GCM", iv: scUnb64(sealed.iv) }, aes, scUnb64(sealed.c));
  return new TextDecoder().decode(pt);
}

async function scSeal(pubB64, plaintext) {
  const peer = await crypto.subtle.importKey("raw", scUnb64(pubB64), { name: "ECDH", namedCurve: "P-256" }, false, []);
  const eph = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  const ephRaw = new Uint8Array(await crypto.subtle.exportKey("raw", eph.publicKey));
  const shared = await crypto.subtle.deriveBits({ name: "ECDH", public: peer }, eph.privateKey, 256);
  const hk = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveKey"]);
  const aes = await crypto.subtle.deriveKey(
    { name: "HKDF", hash: "SHA-256", salt: ephRaw, info: SC_INFO },
    hk, { name: "AES-GCM", length: 256 }, false, ["encrypt"]);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const c = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, aes, new TextEncoder().encode(plaintext));
  return { e: scB64(ephRaw), iv: scB64(iv), c: scB64(c) };
}

async function scFingerprint(pub) {
  const h = new Uint8Array(await crypto.subtle.digest("SHA-256", scUnb64(pub)));
  let n = 0n;
  for (let i = 0; i < 5; i++) n = (n << 8n) | BigInt(h[i]);
  const s = (n % 1000000000000n).toString().padStart(12, "0");
  return s.slice(0, 4) + " " + s.slice(4, 8) + " " + s.slice(8);
}

if (typeof module !== "undefined") module.exports = { scSeal, scGenerateKeys, scOpen, scFingerprint, scB64, scUnb64 };
