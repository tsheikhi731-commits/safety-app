// SafeCheck server. It never sees locations in the clear: the phone encrypts
// them with the friend's public key, and this function only stores the blob
// and decides WHEN the friend may download it (after a missed check-in or SOS).
import { createClient } from "npm:@supabase/supabase-js@2";
import webpush from "npm:web-push@3.6.7";

const db = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } },
);

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type, x-cron-secret, authorization, apikey",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });

function randomToken(): string {
  const b = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function sha256(s: string): Promise<string> {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return Array.from(new Uint8Array(d)).map((x) => x.toString(16).padStart(2, "0")).join("");
}

let cfgCache: Record<string, string> | null = null;
async function cfg(): Promise<Record<string, string>> {
  if (cfgCache) return cfgCache;
  const { data, error } = await db.from("config").select("key,value");
  if (error) throw error;
  cfgCache = Object.fromEntries(data!.map((r) => [r.key, r.value]));
  webpush.setVapidDetails("mailto:safecheck@example.invalid", cfgCache.vapid_public, cfgCache.vapid_private);
  return cfgCache;
}

async function getPair(id: string) {
  if (typeof id !== "string" || !/^[0-9a-f-]{36}$/.test(id)) return null;
  const { data } = await db.from("pairs").select("*").eq("id", id).maybeSingle();
  return data;
}

async function ownerAuth(b: any) {
  const p = await getPair(b.pair_id);
  if (!p || !b.owner_token || p.owner_token_hash !== (await sha256(b.owner_token))) return null;
  return p;
}

async function friendAuth(b: any) {
  const p = await getPair(b.pair_id);
  if (!p || !b.friend_token || !p.friend_token_hash || p.friend_token_hash !== (await sha256(b.friend_token))) return null;
  return p;
}

function validPayload(x: any) {
  return x && typeof x.e === "string" && typeof x.iv === "string" && typeof x.c === "string" &&
    x.e.length < 200 && x.iv.length < 40 && x.c.length < 4000;
}

async function push(p: any, title: string, body: string, extra: Record<string, unknown> = {}) {
  if (!p.push_sub) return "no-subscription";
  await cfg();
  try {
    await webpush.sendNotification(
      p.push_sub,
      JSON.stringify({ title, body, tag: "safecheck-" + p.id, ...extra }),
      { TTL: 3600, urgency: "high" },
    );
    return "sent";
  } catch (e: any) {
    console.error("push failed", e?.statusCode, e?.body);
    return "failed:" + (e?.statusCode ?? "?");
  }
}

async function release(p: any, reason: string) {
  const now = new Date().toISOString();
  await db.from("pairs").update({
    released: true,
    release_reason: reason,
    alerted_at: p.alerted_at ?? now,
    last_push_at: now,
    push_count: (p.push_count ?? 0) + 1,
  }).eq("id", p.id);
  const name = p.owner_name || "Your friend";
  const msg = reason === "sos"
    ? `${name} pressed SOS. Open SafeCheck now to see where they are.`
    : `${name} missed a safety check-in. Open SafeCheck to see their last location.`;
  return await push(p, reason === "sos" ? "🆘 SOS from " + name : "⚠️ " + name + " didn't check in", msg);
}

async function watchdog() {
  const { data } = await db.from("pairs").select("*").eq("active", true).not("next_due", "is", null);
  const now = Date.now();
  const results: unknown[] = [];
  for (const p of data ?? []) {
    const overdueAt = new Date(p.next_due).getTime() + p.grace_min * 60_000;
    if (now < overdueAt) continue;
    // First alert, then a reminder every 15 minutes, up to 6 in total.
    const last = p.last_push_at ? new Date(p.last_push_at).getTime() : 0;
    if (p.alerted_at && (now - last < 15 * 60_000 || p.push_count >= 6)) continue;
    results.push({ id: p.id, push: await release(p, "missed") });
  }
  return results;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ error: "POST only" }, 405);
  let b: any;
  try { b = await req.json(); } catch { return json({ error: "bad json" }, 400); }

  try {
    switch (b.action) {
      case "watchdog": {
        const c = await cfg();
        if (req.headers.get("x-cron-secret") !== c.cron_secret) return json({ error: "forbidden" }, 403);
        return json({ ok: true, results: await watchdog() });
      }

      case "vapid_public":
        return json({ key: (await cfg()).vapid_public });

      // ---- owner (the person being checked on) ----
      case "create": {
        const owner_token = randomToken(), invite_token = randomToken();
        const owner_name = String(b.owner_name ?? "Your friend").slice(0, 40);
        const { data, error } = await db.from("pairs").insert({
          owner_name,
          owner_pub: typeof b.owner_pub === "string" && b.owner_pub.length < 200 ? b.owner_pub : null,
          owner_token_hash: await sha256(owner_token),
          invite_token_hash: await sha256(invite_token),
        }).select("id").single();
        if (error) throw error;
        return json({ pair_id: data.id, owner_token, invite_token });
      }

      case "owner_status": {
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        return json({
          joined: !!p.friend_pub, friend_pub: p.friend_pub, friend_name: p.friend_name, push_ready: !!p.push_sub,
          active: p.active, next_due: p.next_due, released: p.released,
        });
      }

      case "checkin": {
        // Called when the person taps "I'm OK" or turns check-ins on/off.
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        const upd: Record<string, unknown> = {
          active: !!b.active,
          interval_min: Math.min(Math.max(parseInt(b.interval_min ?? 30), 5), 240),
          grace_min: Math.min(Math.max(parseInt(b.grace_min ?? 10), 2), 60),
          next_due: b.active ? new Date(b.next_due).toISOString() : null,
          last_ok: new Date().toISOString(),
          alerted_at: null, last_push_at: null, push_count: 0,
          released: false, release_reason: null,
        };
        if (validPayload(b.payload)) { upd.payload = b.payload; upd.payload_at = new Date().toISOString(); }
        await db.from("pairs").update(upd).eq("id", p.id);
        const wasAlerted = p.released;
        if (wasAlerted) await push(p, "✅ " + (p.owner_name || "Your friend") + " is OK", "They just checked in.");
        return json({ ok: true });
      }

      case "location": {
        // Encrypted location uploaded in the background at each prompt.
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        if (!validPayload(b.payload)) return json({ error: "bad payload" }, 400);
        await db.from("pairs").update({ payload: b.payload, payload_at: new Date().toISOString() }).eq("id", p.id);
        return json({ ok: true });
      }

      case "sos": {
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        if (validPayload(b.payload)) {
          await db.from("pairs").update({ payload: b.payload, payload_at: new Date().toISOString() }).eq("id", p.id);
        }
        return json({ ok: true, push: await release({ ...p, alerted_at: null }, "sos") });
      }

      case "owner_test": {
        // Harmless test notification from the owner's app; does not release the location.
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        if (!p.friend_pub) return json({ error: "No friend connected yet" }, 400);
        return json({ ok: true, push: await push(p, "SafeCheck test from " + (p.owner_name || "your friend"),
          "This is only a test. No action needed.") });
      }

      // ---- friend (the person who gets alerts) ----
      case "join": {
        const p = await getPair(b.pair_id);
        if (!p || !p.invite_token_hash || p.invite_token_hash !== (await sha256(b.invite_token ?? ""))) {
          return json({ error: "This invite is invalid or was already used. Ask for a new one." }, 401);
        }
        if (typeof b.friend_pub !== "string" || b.friend_pub.length > 200) return json({ error: "bad key" }, 400);
        const friend_token = randomToken();
        await db.from("pairs").update({
          friend_pub: b.friend_pub,
          friend_token_hash: await sha256(friend_token),
          friend_name: String(b.friend_name ?? "").trim().slice(0, 40) || null,
          invite_token_hash: null, // single use
          push_sub: b.push_sub ?? null,
        }).eq("id", p.id);
        return json({ friend_token, owner_name: p.owner_name });
      }

      case "friend_push": {
        const p = await friendAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        await db.from("pairs").update({ push_sub: b.push_sub ?? null }).eq("id", p.id);
        const r = b.test ? await push({ ...p, push_sub: b.push_sub }, "SafeCheck test", "Alerts are working on this phone.") : "saved";
        return json({ ok: true, push: r });
      }

      case "friend_view": {
        const p = await friendAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        return json({
          owner_name: p.owner_name, owner_pub: p.owner_pub, active: p.active, last_ok: p.last_ok, next_due: p.next_due,
          grace_min: p.grace_min, released: p.released, release_reason: p.release_reason,
          alerted_at: p.alerted_at,
          // The encrypted location is only handed out after a missed check-in or SOS.
          payload: p.released ? p.payload : null,
          payload_at: p.released ? p.payload_at : null,
        });
      }

      // ---- quick messages (end-to-end encrypted; server stores only ciphertext) ----
      case "owner_key": {
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        if (typeof b.owner_pub !== "string" || b.owner_pub.length > 200) return json({ error: "bad key" }, 400);
        await db.from("pairs").update({ owner_pub: b.owner_pub }).eq("id", p.id);
        return json({ ok: true });
      }

      case "send_owner":
      case "send_friend": {
        const fromOwner = b.action === "send_owner";
        const p = fromOwner ? await ownerAuth(b) : await friendAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        if (!b.sealed || !validPayload(b.sealed.to) || !validPayload(b.sealed.self)) return json({ error: "bad message" }, 400);
        const { data, error } = await db.from("messages")
          .insert({ pair_id: p.id, sender: fromOwner ? "owner" : "friend", sealed: b.sealed })
          .select("id").single();
        if (error) throw error;
        let pushed = "n/a";
        if (fromOwner) {
          // The phone's service worker decrypts `sealed` locally to show the text.
          pushed = await push(p, p.owner_name || "SafeCheck", "New message", { kind: "msg", sealed: b.sealed.to });
        }
        return json({ ok: true, id: data.id, push: pushed });
      }

      case "owner_inbox": {
        // Long poll: waits up to ~25 s for a new message from the friend.
        const p = await ownerAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        const after = Number(b.after) || 0;
        const deadline = Date.now() + Math.min(Number(b.wait) || 0, 25) * 1000;
        while (true) {
          const { data } = await db.from("messages").select("id,sender,sealed,created_at")
            .eq("pair_id", p.id).gt("id", after).order("id").limit(100);
          if ((data && data.some((m) => m.sender === "friend")) || Date.now() >= deadline) {
            return json({ messages: data ?? [] });
          }
          await new Promise((r) => setTimeout(r, 2000));
        }
      }

      case "friend_messages": {
        const p = await friendAuth(b);
        if (!p) return json({ error: "unauthorized" }, 401);
        const { data } = await db.from("messages").select("id,sender,sealed,created_at")
          .eq("pair_id", p.id).gt("id", Number(b.after) || 0).order("id").limit(100);
        return json({ messages: data ?? [] });
      }

      default:
        return json({ error: "unknown action" }, 400);
    }
  } catch (e) {
    console.error(e);
    return json({ error: "server error" }, 500);
  }
});
