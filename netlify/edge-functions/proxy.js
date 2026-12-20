const UPSTREAM = "https://chkpz-schedule-worker.chkpz-schedule.workers.dev";
const ALLOWED_ORIGINS = [
  "https://gester5.github.io",
  "https://chkpz-schedule.netlify.app",
  "http://localhost",
  "https://localhost",
  "http://127.0.0.1",
  "https://127.0.0.1"
];

function resolveOrigin(req) {
  const origin = (req.headers.get("origin") || "").trim();
  if (!origin) return "*";
  const low = origin.toLowerCase();
  for (const a of ALLOWED_ORIGINS) {
    if (low === a || low.startsWith(a + ":")) return origin;
  }
  if (/^https:\/\/[a-z0-9-]+--chkpz-schedule\.netlify\.app$/i.test(low)) return origin;
  return "";
}

function buildCors(origin) {
  const h = {
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-Sgo-Cookie, X-Sgo-At, at, X-Requested-With, Accept",
    "Access-Control-Expose-Headers": "X-Sgo-Set-Cookie, X-Sgo-Location, Content-Type",
    "Access-Control-Max-Age": "86400",
    "Cache-Control": "no-store",
    "Vary": "Origin"
  };
  if (origin) h["Access-Control-Allow-Origin"] = origin;
  return h;
}

export default async (request, context) => {
  const allowOrigin = resolveOrigin(request);
  const cors = buildCors(allowOrigin);

  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: cors });
  }
  if (!allowOrigin) {
    return new Response(JSON.stringify({ ok: false, error: "Origin not allowed" }), {
      status: 403,
      headers: { "Content-Type": "application/json; charset=utf-8", ...cors }
    });
  }
  if (request.method !== "GET" && request.method !== "POST") {
    return new Response(JSON.stringify({ ok: false, error: "Method not allowed" }), {
      status: 405,
      headers: { "Content-Type": "application/json; charset=utf-8", ...cors }
    });
  }

  const url = new URL(request.url);
  // Не проксируем Telegram webhook наружу через клиентский прокси (бот ходит напрямую на Cloudflare)
  if (url.pathname === "/tg/webhook" || url.pathname === "/tg-webhook" || url.pathname === "/tg/setup") {
    return new Response(JSON.stringify({ ok: false, error: "Not found" }), {
      status: 404,
      headers: { "Content-Type": "application/json; charset=utf-8", ...cors }
    });
  }

  const fwd = new Headers();
  const copyHeaders = ["content-type", "accept", "x-sgo-cookie", "x-sgo-at", "at", "x-requested-with"];
  for (const name of copyHeaders) {
    const val = request.headers.get(name);
    if (val) fwd.set(name, val);
  }
  // Cloudflare Worker проверяет Origin — передаём разрешённый Origin сайта
  fwd.set("Origin", "https://gester5.github.io");

  const init = {
    method: request.method,
    headers: fwd,
    redirect: "manual"
  };
  if (request.method === "POST") {
    init.body = await request.arrayBuffer();
  }

  const ctrl = new AbortController();
  const timeoutMs = url.pathname.startsWith("/ai/") ? 38500 : 34000;
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  init.signal = ctrl.signal;

  try {
    const upstream = await fetch(`${UPSTREAM}${url.pathname}${url.search}`, init);
    if (url.pathname === "/schedule.json" && !upstream.ok && context && typeof context.next === "function") {
      const staticRes = await context.next();
      const fbHeaders = new Headers(staticRes.headers);
      for (const [k, v] of Object.entries(cors)) fbHeaders.set(k, v);
      fbHeaders.set("Cache-Control", "no-store, max-age=0");
      return new Response(staticRes.body, { status: staticRes.status, headers: fbHeaders });
    }
    const outHeaders = new Headers(cors);
    for (const name of ["content-type", "cache-control", "x-sgo-set-cookie", "x-sgo-location"]) {
      const val = upstream.headers.get(name);
      if (val) outHeaders.set(name, val);
    }
    return new Response(upstream.body, {
      status: upstream.status,
      headers: outHeaders
    });
  } catch (err) {
    if (url.pathname === "/schedule.json" && context && typeof context.next === "function") {
      try {
        const staticRes = await context.next();
        const fbHeaders = new Headers(staticRes.headers);
        for (const [k, v] of Object.entries(cors)) fbHeaders.set(k, v);
        fbHeaders.set("Cache-Control", "no-store, max-age=0");
        return new Response(staticRes.body, { status: staticRes.status, headers: fbHeaders });
      } catch (_) {}
    }
    const isAbort = err && err.name === "AbortError";
    return new Response(JSON.stringify({
      ok: false,
      error: isAbort ? "Upstream bridge timeout" : "Upstream bridge temporarily unavailable",
      detail: String(err && err.message || err)
    }), {
      status: isAbort ? 504 : 502,
      headers: { "Content-Type": "application/json; charset=utf-8", ...cors }
    });
  } finally {
    clearTimeout(timer);
  }
};

export const config = {
  path: ["/health", "/schedule.json", "/ai/*", "/sgo/*", "/tg/*", "/support/*"]
};
