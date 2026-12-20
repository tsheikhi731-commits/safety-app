// SafeCheck v2 server: two equal members per pair (Android app or web page).
// Either member can do check-ins, SOS and messages; the other one watches.
// Locations and messages are end-to-end encrypted: this server only stores ciphertext
// and decides WHEN the watcher may download a location (missed check-in or SOS).
import { createClient } from "npm:@supabase/supabase-js@2";
import webpush from "npm:web-push@3.6.7";

const db = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
  auth: { persistSession: false },
});

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type, x-cron-secret, authorization, apikey",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (b: unknown, s = 200) =>
  new Response(JSON.stringify(b), { status: s, headers: { ...CORS, "Content-Type": "application/json" } });

const tok = () => {
  const b = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};
const sha = async (s: string) =>
  Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s))))
    .map((x) => x.toString(16).padStart(2, "0")).join("");

let cfgCache: Record<string, string> | null = null;
async function cfg() {
  if (cfgCache) return cfgCache;
  const { data, error } = await db.from("config").select("key,value");
  if (error) throw error;
  cfgCache = Object.fromEntries(data!.map((r) => [r.key, r.value]));
  webpush.setVapidDetails("mailto:safecheck@example.invalid", cfgCache.vapid_public, cfgCache.vapid_private);
  return cfgCache;
}

const okSealed = (x: any) =>
  x && typeof x.e === "string" && typeof x.iv === "string" && typeof x.c === "string" &&
  x.e.length < 200 && x.iv.length < 40 && x.c.length < 6000;
const isUuid = (s: unknown) => typeof s === "string" && /^[0-9a-f-]{36}$/.test(s);
const iso = (d: number | Date) => new Date(d).toISOString();

async function me(b: any) {
  if (!isUuid(b.pair_id) || typeof b.token !== "string") return null;
  const { data } = await db.from("members").select("*").eq("pair_id", b.pair_id).eq("token_hash", await sha(b.token)).maybeSingle();
  if (data) db.from("members").update({ last_seen: iso(Date.now()) }).eq("id", data.id).then(() => {});
  return data;
}
async function otherOf(m: any) {
  const { data } = await db.from("members").select("*").eq("pair_id", m.pair_id).neq("slot", m.slot).maybeSingle();
  return data;
}

async function webPush(m: any, payload: Record<string, unknown>) {
  if (!m?.push_sub) return "no-subscription";
  await cfg();
  try {
    await webpush.sendNotification(m.push_sub, JSON.stringify(payload), { TTL: 3600, urgency: "high" });
    return "sent";
  } catch (e: any) {
    console.error("push failed", e?.statusCode, e?.body);
    if (e?.statusCode === 404 || e?.statusCode === 410) await db.from("members").update({ push_sub: null }).eq("id", m.id);
    return "failed:" + (e?.statusCode ?? "?");
  }
}

/** Record an event for the pair and wake the other member (web push; the Android app long-polls). */
async function emit(from: any, type: string, sealed: unknown, push?: Record<string, unknown>) {
  const { data, error } = await db.from("events").insert({ pair_id: from.pair_id, from_slot: from.slot, type, sealed: sealed ?? null })
    .select("id").single();
  if (error) throw error;
  const other = await otherOf(from);
  const pushed = other && push ? await webPush(other, { ...push, type, from: from.name, id: data.id }) : "n/a";
  return { id: data.id, push: pushed };
}

async function release(m: any, reason: "sos" | "missed") {
  const now = iso(Date.now());
  await db.from("members").update({
    released: true, release_reason: reason, alerted_at: m.alerted_at ?? now, last_push_at: now,
    push_count: (m.push_count ?? 0) + 1,
  }).eq("id", m.id);
  return await emit(m, reason, null, reason === "sos"
    ? { title: `🆘 SOS from ${m.name}`, body: `${m.name} needs help. Open SafeCheck to see where they are.`, alert: true }
    : { title: `⚠️ ${m.name} didn't check in`, body: `Open SafeCheck to see ${m.name}'s last location.`, alert: true });
}

function publicView(m: any, forOther: boolean) {
  if (!m) return null;
  return {
    name: m.name, pub: m.pub, platform: m.platform, push_ready: !!m.push_sub,
    active: m.active, interval_min: m.interval_min, grace_min: m.grace_min, next_due: m.next_due, last_ok: m.last_ok,
    released: m.released, release_reason: m.release_reason, alerted_at: m.alerted_at, last_seen: m.last_seen,
    payload: forOther ? (m.released ? m.payload : null) : null,
    payload_at: forOther ? (m.released ? m.payload_at : null) : m.payload_at,
  };
}

async function watchdog() {
  const { data } = await db.from("members").select("*").eq("active", true).not("next_due", "is", null);
  const now = Date.now();
  const out: unknown[] = [];
  for (const m of data ?? []) {
    const due = new Date(m.next_due).getTime();
    // Web members have no local alarm: the server sends the "Are you OK?" prompt and a reminder.
    if (m.platform === "web" && now >= due && m.prompted_for !== m.next_due) {
      await db.from("members").update({ prompted_for: m.next_due }).eq("id", m.id);
      out.push({ prompt: m.id, push: await webPush(m, { type: "prompt", title: "Are you OK?", body: `Tap to check in. If you don't, your contact is alerted in ${m.grace_min} min.` }) });
    }
    if (m.platform === "web" && now >= due + 5 * 60_000 && m.reminded_for !== m.next_due && now < due + m.grace_min * 60_000) {
      await db.from("members").update({ reminded_for: m.next_due }).eq("id", m.id);
      await webPush(m, { type: "prompt", title: "⚠️ Last chance to check in", body: "Your contact will be alerted soon. Tap to check in." });
    }
    if (now < due + m.grace_min * 60_000) continue;
    const last = m.last_push_at ? new Date(m.last_push_at).getTime() : 0;
    if (m.alerted_at && (now - last < 15 * 60_000 || m.push_count >= 6)) continue;
    out.push({ missed: m.id, ...(await release(m, "missed")) });
  }
  return out;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ error: "POST only" }, 405);
  let b: any;
  try { b = await req.json(); } catch { return json({ error: "bad json" }, 400); }

  try {
    if (b.action === "watchdog") {
      if (req.headers.get("x-cron-secret") !== (await cfg()).cron_secret) return json({ error: "forbidden" }, 403);
      return json({ ok: true, results: await watchdog() });
    }
    if (b.action === "vapid_public") return json({ key: (await cfg()).vapid_public });

    const name = String(b.name ?? "").trim().slice(0, 40);
    const platform = b.platform === "android" ? "android" : "web";
    const goodPub = typeof b.pub === "string" && b.pub.length > 40 && b.pub.length < 200;

    if (b.action === "create") {
      if (!name || !goodPub) return json({ error: "name and key required" }, 400);
      const invite = tok(), token = tok();
      const { data: p, error } = await db.from("pairs2").insert({ invite_hash: await sha(invite) }).select("id").single();
      if (error) throw error;
      await db.from("members").insert({ pair_id: p.id, slot: "a", name, pub: b.pub, token_hash: await sha(token), platform, push_sub: b.push_sub ?? null });
      return json({ pair_id: p.id, token, invite_token: invite });
    }

    if (b.action === "join") {
      if (!isUuid(b.pair_id)) return json({ error: "Invalid invite" }, 400);
      const { data: p } = await db.from("pairs2").select("*").eq("id", b.pair_id).maybeSingle();
      if (!p || !p.invite_hash || p.invite_hash !== (await sha(b.invite_token ?? ""))) {
        return json({ error: "This invite is invalid or was already used. Ask for a new one." }, 401);
      }
      if (!name || !goodPub) return json({ error: "name and key required" }, 400);
      const token = tok();
      await db.from("pairs2").update({ invite_hash: null }).eq("id", p.id);
      const { data: m, error } = await db.from("members").insert({
        pair_id: p.id, slot: "b", name, pub: b.pub, token_hash: await sha(token), platform, push_sub: b.push_sub ?? null,
      }).select("*").single();
      if (error) throw error;
      await emit(m, "joined", null, { title: `${name} joined SafeCheck`, body: "You're now connected." });
      return json({ token });
    }

    const m = await me(b);
    if (!m) return json({ error: "unauthorized" }, 401);

    switch (b.action) {
      case "status": {
        const o = await otherOf(m);
        return json({ me: { ...publicView(m, false), slot: m.slot }, other: publicView(o, true) });
      }

      case "set_push":
        await db.from("members").update({ push_sub: b.push_sub ?? null }).eq("id", m.id);
        return json({ ok: true, push: b.test ? await webPush({ ...m, push_sub: b.push_sub }, { type: "test", title: "SafeCheck", body: "Alerts work on this device." }) : "saved" });

      case "checkin": {
        const active = !!b.active;
        const interval = Math.min(Math.max(parseInt(b.interval_min ?? m.interval_min), 5), 240);
        const next = active ? (b.next_due ? new Date(b.next_due).getTime() : Date.now() + interval * 60_000) : null;
        const upd: Record<string, unknown> = {
          active, interval_min: interval,
          grace_min: Math.min(Math.max(parseInt(b.grace_min ?? m.grace_min), 2), 60),
          next_due: next ? iso(next) : null, last_ok: iso(Date.now()),
          alerted_at: null, last_push_at: null, push_count: 0, released: false, release_reason: null,
        };
        if (okSealed(b.payload)) { upd.payload = b.payload; upd.payload_at = iso(Date.now()); }
        await db.from("members").update(upd).eq("id", m.id);
        if (m.released) await emit(m, "ok", null, { title: `✅ ${m.name} is OK`, body: "They just checked in." });
        return json({ ok: true, next_due: upd.next_due });
      }

      case "location":
        if (!okSealed(b.payload)) return json({ error: "bad payload" }, 400);
        await db.from("members").update({ payload: b.payload, payload_at: iso(Date.now()) }).eq("id", m.id);
        return json({ ok: true });

      case "sos": {
        if (okSealed(b.payload)) {
          await db.from("members").update({ payload: b.payload, payload_at: iso(Date.now()) }).eq("id", m.id);
        }
        return json({ ok: true, ...(await release({ ...m, alerted_at: null }, "sos")) });
      }

      case "send": {
        if (!b.sealed || !okSealed(b.sealed.to) || !okSealed(b.sealed.self)) return json({ error: "bad message" }, 400);
        return json({ ok: true, ...(await emit(m, "text", b.sealed, { title: m.name, body: "New message", sealed: b.sealed.to })) });
      }

      case "test":
        return json({ ok: true, ...(await emit(m, "test", null, { title: `Test from ${m.name}`, body: "This is only a test. No action needed." })) });

      case "events": {
        // Long poll: waits up to `wait` seconds (max 25) for something from the other member.
        const after = Number(b.after) || 0;
        const deadline = Date.now() + Math.min(Number(b.wait) || 0, 25) * 1000;
        while (true) {
          const { data } = await db.from("events").select("id,from_slot,type,sealed,created_at")
            .eq("pair_id", m.pair_id).gt("id", after).order("id").limit(100);
          const rows = (data ?? []).map((e) => ({ ...e, mine: e.from_slot === m.slot }));
          if (rows.some((e) => !e.mine) || Date.now() >= deadline) return json({ events: rows });
          await new Promise((r) => setTimeout(r, 1500));
        }
      }

      case "leave":
        await db.from("members").delete().eq("id", m.id);
        await emit(m, "left", null, { title: `${m.name} disconnected SafeCheck`, body: "You'll need a new invite to reconnect." });
        return json({ ok: true });

      default:
        return json({ error: "unknown action" }, 400);
    }
  } catch (e) {
    console.error(e);
    return json({ error: "server error" }, 500);
  }
});
