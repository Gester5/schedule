const CACHE_NAME = "chkpz-schedule-v3.2.2";
const SHELL_ASSETS = [
  "./",
  "./index.html",
  "./manifest.json",
  "./icon-180.png",
  "./icon-512.png"
];

self.addEventListener("install", event => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then(cache => cache.addAll(SHELL_ASSETS))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", event => {
  event.waitUntil(
    caches.keys()
      .then(keys => Promise.all(
        keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k))
      ))
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", event => {
  const req = event.request;
  if (req.method !== "GET") return;

  const url = new URL(req.url);

  // Никогда не перехватываем скачивание .mobileconfig, schedule-chkpz.js, schedule.json и внешних PDF/APK:
  // schedule.json загружается напрямую по цепочке зеркал в index.html с проверкой свежести и резервом в localStorage,
  // поэтому кэширование в SW не должно подменять живую проверку зеркал устаревшим ответом HTTP 200.
  if (
    url.pathname.endsWith(".mobileconfig") ||
    url.pathname.endsWith(".apk") ||
    url.pathname.endsWith(".pdf") ||
    url.pathname.endsWith("schedule-chkpz.js") ||
    url.pathname.endsWith("/schedule.json") ||
    url.pathname === "/schedule.json"
  ) {
    return;
  }

  // Только свой origin (оболочка приложения, иконки, манифест) — Network-First с офлайн-резервом
  if (url.origin !== self.location.origin) return;

  event.respondWith(
    fetch(req)
      .then(res => {
        if (res && res.ok && res.type === "basic") {
          const copy = res.clone();
          caches.open(CACHE_NAME).then(c => c.put(req, copy)).catch(() => {});
        }
        return res;
      })
      .catch(async () => {
        const hit = await caches.match(req, { ignoreSearch: true });
        if (hit) return hit;
        if (req.mode === "navigate") {
          return caches.match("./index.html");
        }
        return Response.error();
      })
  );
});
