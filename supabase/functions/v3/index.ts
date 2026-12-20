// SafeCheck v3 server: circles of up to 5 people (Android app or web page).
// Everyone can do check-ins, SOS and messages; everyone else in the circle is alerted.
// Locations and messages are end-to-end encrypted separately for each member:
// this server only stores ciphertext and decides WHEN a location may be downloaded.
import { createClient } from "npm:@supabase/supabase-js@2";
import webpush from "npm:web-push@3.6.7";

const MAX = 5;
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
const iso = (d: number) => new Date(d).toISOString();
const isUuid = (s: unknown) => typeof s === "string" && /^[0-9a-f-]{36}$/.test(s);

let cfgCache: Record<string, string> | null = null;
async function cfg() {
  if (cfgCache) return cfgCache;
  const { data, error } = await db.from("config").select("key,value");
  if (error) throw error;
  cfgCache = Object.fromEntries(data!.map((r) => [r.key, r.value]));
  webpush.setVapidDetails("mailto:safecheck@example.invalid", cfgCache.vapid_public, cfgCache.vapid_private);
  return cfgCache;
}

const okBox = (x: any) =>
  x && typeof x.e === "string" && typeof x.iv === "string" && typeof x.c === "string" &&
  x.e.length < 200 && x.iv.length < 40 && x.c.length < 6000;
/** A map { memberId: sealed box }, at most MAX entries. */
const okMap = (m: any) =>
  m && typeof m === "object" && !Array.isArray(m) && Object.keys(m).length > 0 && Object.keys(m).length <= MAX &&
  Object.entries(m).every(([k, v]) => isUuid(k) && okBox(v));

async function auth(b: any) {
  if (typeof b.token !== "string") return null;
  const { data } = await db.from("cmembers").select("*").eq("token_hash", await sha(b.token)).maybeSingle();
  if (data) db.from("cmembers").update({ last_seen: iso(Date.now()) }).eq("id", data.id).then(() => {});
  return data;
}
async function members(circleId: string) {
  const { data } = await db.from("cmembers").select("*").eq("circle_id", circleId).order("created_at");
  return data ?? [];
}

async function webPush(m: any, payload: Record<string, unknown>) {
  if (!m?.push_sub) return "no-subscription";
  await cfg();
  try {
    await webpush.sendNotification(m.push_sub, JSON.stringify(payload), { TTL: 3600, urgency: "high" });
    return "sent";
  } catch (e: any) {
    console.error("push failed", e?.statusCode, e?.body);
    if (e?.statusCode === 404 || e?.statusCode === 410) await db.from("cmembers").update({ push_sub: null }).eq("id", m.id);
    return "failed:" + (e?.statusCode ?? "?");
  }
}

/** Store an event and wake every other member (web push; Android apps long-poll). */
async function emit(from: any, type: string, sealed: Record<string, unknown> | null, push?: Record<string, unknown>) {
  const { data, error } = await db.from("cevents")
    .insert({ circle_id: from.circle_id, from_member: from.id, from_name: from.name, type, sealed })
    .select("id").single();
  if (error) throw error;
  const results: Record<string, string> = {};
  if (push) {
    for (const o of await members(from.circle_id)) {
      if (o.id === from.id) continue;
      // No names in push payloads: they pass through Google/Apple push servers.
      results[o.name] = await webPush(o, { ...push, type, id: data.id, sealed: sealed ? sealed[o.id] ?? null : null });
    }
  }
  return { id: data.id, push: results };
}

async function release(m: any, reason: "sos" | "missed") {
  const now = iso(Date.now());
  await db.from("cmembers").update({
    released: true, release_reason: reason, alerted_at: m.alerted_at ?? now, last_push_at: now,
    push_count: (m.push_count ?? 0) + 1,
  }).eq("id", m.id);
  return await emit(m, reason, null, reason === "sos"
    ? { title: "🆘 SafeCheck: SOS alert", body: "Someone in your circle needs help. Open SafeCheck now.", alert: true }
    : { title: "⚠️ SafeCheck: missed check-in", body: "Someone in your circle didn't check in. Open SafeCheck now.", alert: true });
}

function view(m: any, viewerId: string) {
  const self = m.id === viewerId;
  return {
    id: m.id, name: m.name, pub: m.pub, platform: m.platform, push_ready: !!m.push_sub, me: self,
    active: m.active, interval_min: m.interval_min, grace_min: m.grace_min, next_due: m.next_due, last_ok: m.last_ok,
    released: m.released, release_reason: m.release_reason, alerted_at: m.alerted_at, last_seen: m.last_seen,
    // Each viewer only gets the box encrypted for them, and only after an alert.
    payload: !self && m.released && m.payload ? m.payload[viewerId] ?? null : null,
    payload_at: m.released ? m.payload_at : null,
    // Live location: only while the person is sharing, and only the box encrypted for this viewer.
    live_until: m.live_until && new Date(m.live_until).getTime() > Date.now() ? m.live_until : null,
    live: !self && m.live && m.live_until && new Date(m.live_until).getTime() > Date.now() ? m.live[viewerId] ?? null : null,
    live_at: m.live_until && new Date(m.live_until).getTime() > Date.now() ? m.live_at : null,
  };
}

async function watchdog() {
  const { data } = await db.from("cmembers").select("*").eq("active", true).not("next_due", "is", null);
  const now = Date.now();
  const out: unknown[] = [];
  for (const m of data ?? []) {
    const due = new Date(m.next_due).getTime();
    if (m.platform === "web" && now >= due && m.prompted_for !== m.next_due) {
      await db.from("cmembers").update({ prompted_for: m.next_due }).eq("id", m.id);
      out.push({ prompt: m.id, push: await webPush(m, { type: "prompt", title: "Are you OK?",
        body: `Tap to check in. If you don't, your circle is alerted in ${m.grace_min} min.` }) });
    }
    if (m.platform === "web" && now >= due + 5 * 60_000 && m.reminded_for !== m.next_due && now < due + m.grace_min * 60_000) {
      await db.from("cmembers").update({ reminded_for: m.next_due }).eq("id", m.id);
      await webPush(m, { type: "prompt", title: "⚠️ Last chance to check in", body: "Your circle will be alerted soon. Tap to check in." });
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
      if (!name || !goodPub) return json({ error: "Name and key required" }, 400);
      const invite = tok(), token = tok();
      const { data: c, error } = await db.from("circles").insert({ invite_hash: await sha(invite) }).select("id").single();
      if (error) throw error;
      const { data: m, error: e2 } = await db.from("cmembers").insert({
        circle_id: c.id, name, pub: b.pub, token_hash: await sha(token), platform, push_sub: b.push_sub ?? null,
      }).select("id").single();
      if (e2) throw e2;
      return json({ circle_id: c.id, member_id: m.id, token, invite_token: invite });
    }

    if (b.action === "join") {
      if (!isUuid(b.circle_id)) return json({ error: "Invalid invite" }, 400);
      const { data: c } = await db.from("circles").select("*").eq("id", b.circle_id).maybeSingle();
      if (!c || !c.invite_hash || c.invite_hash !== (await sha(b.invite_token ?? ""))) {
        return json({ error: "This invite is invalid or expired. Ask for a new one." }, 401);
      }
      if (!name || !goodPub) return json({ error: "Name and key required" }, 400);
      const list = await members(c.id);
      if (list.length >= MAX) return json({ error: `This circle is full (${MAX} people).` }, 409);
      const token = tok();
      const { data: m, error } = await db.from("cmembers").insert({
        circle_id: c.id, name, pub: b.pub, token_hash: await sha(token), platform, push_sub: b.push_sub ?? null,
      }).select("*").single();
      if (error) throw error;
      if (list.length + 1 >= MAX) await db.from("circles").update({ invite_hash: null }).eq("id", c.id);
      await emit(m, "joined", null, { title: "SafeCheck", body: "Someone joined your circle. Compare safety codes once." });
      return json({ member_id: m.id, token });
    }

    const m = await auth(b);
    if (!m) return json({ error: "unauthorized" }, 401);

    switch (b.action) {
      case "status": {
        const list = await members(m.circle_id);
        return json({ circle_id: m.circle_id, max: MAX, me: view(m, m.id), members: list.map((x) => view(x, m.id)) });
      }

      case "invite": {
        // Any member can make a fresh invite (the old one stops working).
        const list = await members(m.circle_id);
        if (list.length >= MAX) return json({ error: `The circle is full (${MAX} people).` }, 409);
        const invite = tok();
        await db.from("circles").update({ invite_hash: await sha(invite) }).eq("id", m.circle_id);
        return json({ circle_id: m.circle_id, invite_token: invite });
      }

      case "set_push":
        await db.from("cmembers").update({ push_sub: b.push_sub ?? null }).eq("id", m.id);
        return json({ ok: true, push: b.test ? await webPush({ ...m, push_sub: b.push_sub },
          { type: "test", title: "SafeCheck", body: "Alerts work on this device." }) : "saved" });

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
        if (okMap(b.payload)) { upd.payload = b.payload; upd.payload_at = iso(Date.now()); }
        await db.from("cmembers").update(upd).eq("id", m.id);
        if (m.released) await emit(m, "ok", null, { title: "✅ SafeCheck", body: "Everyone's OK again — they just checked in." });
        return json({ ok: true, next_due: upd.next_due });
      }

      case "location":
        if (!okMap(b.payload)) return json({ error: "bad payload" }, 400);
        await db.from("cmembers").update({ payload: b.payload, payload_at: iso(Date.now()) }).eq("id", m.id);
        return json({ ok: true });

      case "sos":
        if (okMap(b.payload)) await db.from("cmembers").update({ payload: b.payload, payload_at: iso(Date.now()) }).eq("id", m.id);
        return json({ ok: true, ...(await release({ ...m, alerted_at: null }, "sos")) });

      case "send":
        if (!okMap(b.sealed)) return json({ error: "bad message" }, 400);
        return json({ ok: true, ...(await emit(m, "text", b.sealed, { title: "SafeCheck", body: "New message" })) });

      case "live_start": {
        const minutes = Math.min(Math.max(parseInt(b.minutes ?? 60), 5), 480);
        const until = iso(Date.now() + minutes * 60_000);
        const upd: Record<string, unknown> = { live_until: until };
        if (okMap(b.payload)) { upd.live = b.payload; upd.live_at = iso(Date.now()); }
        await db.from("cmembers").update(upd).eq("id", m.id);
        await emit(m, "live_start", null, { title: "📍 SafeCheck", body: "Someone in your circle is sharing their live location." });
        return json({ ok: true, live_until: until });
      }

      case "live_update": {
        if (!m.live_until || new Date(m.live_until).getTime() < Date.now()) return json({ ok: false, stopped: true });
        if (!okMap(b.payload)) return json({ error: "bad payload" }, 400);
        await db.from("cmembers").update({ live: b.payload, live_at: iso(Date.now()) }).eq("id", m.id);
        return json({ ok: true, live_until: m.live_until });
      }

      case "live_stop":
        await db.from("cmembers").update({ live_until: null, live: null, live_at: null }).eq("id", m.id);
        await emit(m, "live_stop", null, null);
        return json({ ok: true });

      case "test":
        return json({ ok: true, ...(await emit(m, "test", null, { title: "SafeCheck test", body: "This is only a test. No action needed." })) });

      case "events": {
        // Long poll: waits up to `wait` s (max 110; keeps us far below the free plan's 500k calls/month) for something from someone else.
        const after = Number(b.after) || 0;
        const deadline = Date.now() + Math.min(Number(b.wait) || 0, 110) * 1000;
        while (true) {
          const { data } = await db.from("cevents").select("id,from_member,from_name,type,sealed,created_at")
            .eq("circle_id", m.circle_id).gt("id", after).order("id").limit(100);
          const rows = (data ?? []).map((e) => ({
            id: e.id, from_member: e.from_member, from_name: e.from_name, type: e.type, created_at: e.created_at,
            mine: e.from_member === m.id, sealed: e.sealed ? e.sealed[m.id] ?? null : null,
          }));
          if (rows.some((e) => !e.mine) || Date.now() >= deadline) return json({ events: rows });
          await new Promise((r) => setTimeout(r, 2000));
        }
      }

      case "leave":
        await db.from("cmembers").delete().eq("id", m.id);
        await emit(m, "left", null, { title: "SafeCheck", body: "Someone left your circle." });
        return json({ ok: true });

      default:
        return json({ error: "unknown action" }, 400);
    }
  } catch (e) {
    console.error(e);
    return json({ error: "server error" }, 500);
  }
});
