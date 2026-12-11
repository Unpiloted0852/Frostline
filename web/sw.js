// Frostline offline support: the page itself works offline once opened; FAA data is kept as it is
// read, per cycle. Bump VERSION when the page's files change.
const VERSION = "frostline-web-3";
const SHELL = ["./", "index.html", "style.css", "manifest.webmanifest", "js/app.js", "js/engine.js", "js/cifp.js", "js/rules.js", "js/plan.js", "js/config.js",
  "js/chart/text.js", "js/chart/raster.js", "js/chart/reader.js", "js/chart/planner.js", "js/chart/annotator.js", "js/chart/work.js",
  "icons/icon-192.png", "icons/apple-touch-icon.png"];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys()
    .then((keys) => Promise.all(keys.filter((k) => k !== VERSION && k !== "frostline-data").map((k) => caches.delete(k))))
    .then(() => self.clients.claim()));
});

self.addEventListener("fetch", (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== "GET" || url.origin !== location.origin) return; // weather and FAA charts go straight to the network
  const path = url.pathname;
  if (/\/data\/\d{4}\//.test(path)) {
    // One cycle's files never change: keep what has been read.
    e.respondWith(caches.open("frostline-data").then(async (c) => {
      const hit = await c.match(e.request);
      if (hit) return hit;
      const r = await fetch(e.request);
      if (r.ok) c.put(e.request, r.clone());
      return r;
    }));
    return;
  }
  // The page and the cycle list: the network first, so updates show up; the cache when offline.
  e.respondWith(fetch(e.request).then((r) => {
    if (r.ok) caches.open(path.endsWith("cycles.json") ? "frostline-data" : VERSION).then((c) => c.put(e.request, r.clone()));
    return r;
  }).catch(() => caches.match(e.request, { ignoreSearch: true }).then((r) => r || caches.match("index.html"))));
});
