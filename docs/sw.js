importScripts("crypto.js");
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));
self.addEventListener("push", (e) => {
  let d = {};
  try { d = e.data.json(); } catch { d = { title: "SafeCheck", body: e.data ? e.data.text() : "" }; }
  e.waitUntil((async () => {
  let body = d.body || "";
  if (d.kind === "msg" && d.sealed) {
    try {
      const key = await new Promise((res, rej) => {
        const r = indexedDB.open("safecheck", 1);
        r.onupgradeneeded = () => r.result.createObjectStore("kv");
        r.onsuccess = () => { const q = r.result.transaction("kv").objectStore("kv").get("key"); q.onsuccess = () => res(q.result); q.onerror = rej; };
        r.onerror = rej;
      });
      const plain = JSON.parse(await scOpen(key, d.sealed));
      body = plain.m + (plain.loc && plain.loc.lat != null ? " 📍" : "");
    } catch { body = "New message"; }
  }
  await self.registration.showNotification(d.title || "SafeCheck", {
    body, tag: d.kind === "msg" ? "safecheck-msg" : (d.tag || "safecheck"), renotify: true, requireInteraction: true, icon: "icon-180.png",
  });
  })());
});
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil((async () => {
    const all = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const c of all) { if ("focus" in c) { c.navigate(c.url); return c.focus(); } }
    return self.clients.openWindow("./");
  })());
});
