importScripts("crypto.js");
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));

function getKey() {
  return new Promise((res, rej) => {
    const r = indexedDB.open("safecheck3", 1);
    r.onupgradeneeded = () => r.result.createObjectStore("kv");
    r.onsuccess = () => { const q = r.result.transaction("kv").objectStore("kv").get("key"); q.onsuccess = () => res(q.result); q.onerror = rej; };
    r.onerror = rej;
  });
}

self.addEventListener("push", (e) => {
  let d = {};
  try { d = e.data.json(); } catch { d = { title: "Project Sharing", body: e.data ? e.data.text() : "" }; }
  e.waitUntil((async () => {
    let body = d.body || "";
    if (d.type === "text" && d.sealed) {
      try {
        const plain = JSON.parse(await scOpen(await getKey(), d.sealed));
        body = (plain.n ? plain.n + ": " : "") + plain.m + (plain.loc && plain.loc.lat != null ? " 📍" : "");
      } catch { body = "New message"; }
    }
    const urgent = d.alert || d.type === "prompt";
    await self.registration.showNotification(d.title || "Project Sharing", {
      body,
      tag: d.alert ? "safecheck-alert" : d.type === "prompt" ? "safecheck-prompt" : "safecheck-" + (d.type || "msg"),
      renotify: true,
      requireInteraction: !!urgent,
      vibrate: d.alert ? [800, 300, 800, 300, 800, 300, 800] : [200],
      icon: "icon-180.png",
    });
    // Tell any open SafeCheck page to update right away.
    const all = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const c of all) c.postMessage({ type: "push", kind: d.type });
  })());
});

self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil((async () => {
    const all = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const c of all) { if ("focus" in c) return c.focus(); }
    return self.clients.openWindow("./");
  })());
});
