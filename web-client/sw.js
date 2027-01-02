// CarBeam minimal PWA Service Worker (native pass-through — never intercepts/breaks navigation)
const CACHE_NAME = "carbeam-pwa-v2";
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});
self.addEventListener("fetch", () => {
  // Let the browser handle all requests natively to avoid Service Worker ERR_FAILED on car browsers.
});
