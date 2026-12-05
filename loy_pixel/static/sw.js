/* LOY Pixel service worker: caches the app shell for offline start. Never caches API calls or the WebSocket. */
const CACHE = "loy-pixel-shell-v1";
const SHELL = [
  "/", "/static/css/app.css", "/static/js/main.js", "/static/js/core.js",
  "/static/js/views/home.js", "/static/js/views/displays.js", "/static/js/views/library.js", "/static/js/views/studio.js",
  "/static/js/views/clocks.js", "/static/js/views/schedule.js", "/static/js/views/settings.js", "/static/js/views/developer.js",
  "/static/js/views/onboarding.js", "/static/icon-192.png", "/static/icon-512.png", "/manifest.json",
];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});

self.addEventListener("fetch", (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== "GET" || url.origin !== location.origin || url.pathname.startsWith("/api/") || url.pathname === "/ws") return;
  e.respondWith(fetch(e.request).then((resp) => {
    if (resp.ok && SHELL.includes(url.pathname)) {
      const copy = resp.clone();
      caches.open(CACHE).then((c) => c.put(e.request, copy));
    }
    return resp;
  }).catch(() => caches.match(e.request)));
});
