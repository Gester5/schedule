/**
 * Расписание ЧКПЗ · Cloudflare Worker (v2.4.0)
 * 1) Прозрачный stateless HTTPS-мост к https://poo.susu.ru (/sgo/*) для iPhone PWA / Web / Telegram Mini App
 *    - Строгий allowlist: только https://poo.susu.ru (/webapi/* и /asp/SecurityWarning.asp)
 *    - Никакого хранения паролей, токенов или логов
 * 2) Серверлесс Telegram Mini App бот (/tg/webhook + 1-клик настройка /tg/setup)
 *    - Кнопка запуска Mini App (автоматически передаёт группу и адрес SGO-моста)
 *    - Команды в чате: /start, /today, /tomorrow, /bells, /group, /notify
 *    - Опциональный Cron-триггер (уведомления о заменах и за 10 мин до пары при подключении KV `BOT_KV`)
 *
 * Переменные окружения (Cloudflare Workers → Settings → Variables and Secrets):
 *   TG_BOT_TOKEN      — токен бота от @BotFather (Secret)
 *   TG_WEBHOOK_SECRET — произвольная секретная строка для защиты вебхука и /tg/setup (Secret, рекомендуется)
 *   PWA_URL           — (опционально) URL веб-приложения, по умолчанию https://gester5.github.io/schedule/
 *   ALLOWED_ORIGIN    — (опционально) дополнительный разрешённый Origin для CORS
 *   BOT_KV            — (опционально) KV Namespace для сохранения группы и уведомлений в Telegram
 */

const WORKER_VERSION = "2.5.0";
const AI_PRIMARY_MODEL = "@cf/meta/llama-3.3-70b-instruct-fp8-fast";
const AI_FALLBACK_MODEL = "@cf/google/gemma-4-26b-a4b-it";
const DEFAULT_PWA_URL = "https://gester5.github.io/schedule/";
const SGO_ORIGIN = "https://poo.susu.ru";
const SGO_PORTAL_URL = "https://poo.susu.ru/?AL=Y";
const SGO_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1";
const DEFAULT_GROUP = "182";
const TZ_OFFSET_MIN = 5 * 60; // Челябинск / Екатеринбург (UTC+5)

const DATA_MIRRORS = [
  "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json",
  "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/schedule.json",
  "https://gester5.github.io/schedule/schedule.json"
];

const WEEKDAYS = ["Воскресенье", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота"];
const MONTHS = ["января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря"];

// =============================================================================
// CORS & HTTP HELPERS
// =============================================================================

function resolveCorsOrigin(request, env) {
  const origin = request.headers.get("Origin") || "";
  if (!origin) return "*";
  const allowed = [
    "https://gester5.github.io",
    "http://localhost",
    "http://127.0.0.1"
  ];
  if (env && env.ALLOWED_ORIGIN) {
    for (const o of String(env.ALLOWED_ORIGIN).split(",")) {
      const clean = o.trim().replace(/\/+$/, "");
      if (clean) allowed.push(clean);
    }
  }
  for (const a of allowed) {
    if (origin === a || origin.startsWith(a + ":")) return origin;
  }
  return "";
}

function corsHeaders(request, env) {
  const allow = resolveCorsOrigin(request, env);
  const h = {
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-Sgo-Cookie, X-Sgo-At, at, X-Requested-With, Accept",
    "Access-Control-Expose-Headers": "X-Sgo-Set-Cookie, Content-Type",
    "Access-Control-Max-Age": "86400",
    "Vary": "Origin"
  };
  if (allow) h["Access-Control-Allow-Origin"] = allow;
  return h;
}

function jsonResp(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...extraHeaders
    }
  });
}

function safeEq(a, b) {
  const sa = String(a || ""), sb = String(b || "");
  if (sa.length !== sb.length) return false;
  let diff = 0;
  for (let i = 0; i < sa.length; i++) diff |= sa.charCodeAt(i) ^ sb.charCodeAt(i);
  return diff === 0;
}

function extractSetCookies(headers) {
  if (typeof headers.getSetCookie === "function") {
    const arr = headers.getSetCookie();
    if (Array.isArray(arr) && arr.length) return arr;
  }
  const single = headers.get("set-cookie");
  if (!single) return [];
  // Разбиваем склеенные Set-Cookie, не разрывая Expires=Mon, 01 Jan ...
  return single.split(/,(?=\s*[A-Za-z0-9_.-]+=)/).map(s => s.trim()).filter(Boolean);
}

// =============================================================================
// 1. STATELESS NETSCHOOL CORS PROXY (/sgo/* -> https://poo.susu.ru/*)
// =============================================================================

function isAllowedSgoPath(pathname) {
  if (!pathname || pathname.includes("..") || pathname.includes("\\")) return false;
  return pathname.startsWith("/webapi/") || pathname === "/asp/SecurityWarning.asp";
}

async function handleSgoProxy(request, env, url) {
  const ch = corsHeaders(request, env);
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: ch });
  }
  if (!ch["Access-Control-Allow-Origin"]) {
    return jsonResp({ error: "Origin not allowed" }, 403, ch);
  }
  if (request.method !== "GET" && request.method !== "POST") {
    return jsonResp({ error: "Method not allowed" }, 405, ch);
  }

  const upstreamPath = url.pathname.slice("/sgo".length) || "/";
  if (!isAllowedSgoPath(upstreamPath)) {
    return jsonResp({ error: "Path not allowed" }, 403, ch);
  }

  const upstreamUrl = SGO_ORIGIN + upstreamPath + url.search;
  const fwdHeaders = new Headers();
  fwdHeaders.set("User-Agent", SGO_UA);
  fwdHeaders.set("Referer", SGO_PORTAL_URL);
  fwdHeaders.set("Origin", SGO_ORIGIN);
  fwdHeaders.set("X-Requested-With", "XMLHttpRequest");
  fwdHeaders.set("Accept", request.headers.get("Accept") || "application/json, text/plain, */*");

  const sgoCookie = request.headers.get("X-Sgo-Cookie");
  if (sgoCookie) fwdHeaders.set("Cookie", sgoCookie);

  const sgoAt = request.headers.get("X-Sgo-At") || request.headers.get("at");
  if (sgoAt) fwdHeaders.set("at", sgoAt);

  const ct = request.headers.get("Content-Type");
  if (ct && request.method === "POST") fwdHeaders.set("Content-Type", ct);

  let bodyStream = undefined;
  if (request.method === "POST") {
    bodyStream = request.body;
  }

  try {
    const upstream = await fetch(upstreamUrl, {
      method: request.method,
      headers: fwdHeaders,
      body: bodyStream,
      redirect: "manual"
    });

    const respHeaders = new Headers(ch);
    respHeaders.set("Cache-Control", "no-store");
    const upCt = upstream.headers.get("Content-Type");
    if (upCt) respHeaders.set("Content-Type", upCt);

    const setCookies = extractSetCookies(upstream.headers);
    if (setCookies.length) {
      respHeaders.set("X-Sgo-Set-Cookie", JSON.stringify(setCookies));
    }

    return new Response(upstream.body, { status: upstream.status, headers: respHeaders });
  } catch (err) {
    return jsonResp({ error: "Upstream poo.susu.ru unavailable", detail: String(err && err.message || err) }, 502, ch);
  }
}

// =============================================================================
// 1B. FREE CLOUDFLARE WORKERS AI STUDY ASSISTANT (/ai/chat)
// =============================================================================

function buildAiSystemPrompt(ctx) {
  const parts = [
    "Ты дружелюбный, умный учебный ИИ-помощник в приложении «Расписание ЧКПЗ» (Политехническое отделение ПАО «ЧКПЗ» Многопрофильного колледжа ЮУрГУ).",
    "Отвечай чётко, понятно и по-русски. Помогай разбирать темы и домашние задания по математике, физике, информатике, русскому, английскому, истории и спецпредметам, объясняй по шагам, помогай готовиться к контрольным и подсказывай, как улучшить средний балл.",
    "Пиши компактно и структурированно (короткие абзацы и списки, без лишней воды)."
  ];
  if (ctx && typeof ctx === "object") {
    if (ctx.group) parts.push(`Группа студента: ${String(ctx.group).slice(0, 20)}.`);
    if (ctx.scheduleText) parts.push(`Актуальное расписание студента:\n${String(ctx.scheduleText).slice(0, 1400)}`);
    if (ctx.gradesText) parts.push(`Сводка оценок студента из Сетевого города:\n${String(ctx.gradesText).slice(0, 1600)}`);
  }
  return parts.join("\n\n");
}

function extractAiReply(res) {
  if (!res) return "";
  if (typeof res === "string") return res.trim();
  if (typeof res.response === "string") return res.response.trim();
  const choice = res.choices && res.choices[0];
  if (choice && choice.message && typeof choice.message.content === "string") {
    return choice.message.content.trim();
  }
  return "";
}

async function runWorkersAi(env, messages, ctx) {
  if (!env || !env.AI) {
    throw new Error("Binding AI не подключён в Cloudflare Worker");
  }
  const cleanMsgs = (Array.isArray(messages) ? messages : [])
    .filter(m => m && (m.role === "user" || m.role === "assistant") && typeof m.content === "string" && m.content.trim())
    .slice(-10)
    .map(m => ({ role: m.role, content: m.content.trim().slice(0, 3000) }));
  if (!cleanMsgs.length) {
    throw new Error("Пустой запрос к ИИ-помощнику");
  }
  const fullMessages = [{ role: "system", content: buildAiSystemPrompt(ctx) }, ...cleanMsgs];

  let lastErr = null;
  for (const model of [AI_PRIMARY_MODEL, AI_FALLBACK_MODEL]) {
    try {
      const res = await env.AI.run(model, { messages: fullMessages, max_tokens: 900 });
      const text = extractAiReply(res);
      if (text) return { reply: text, model };
    } catch (e) {
      lastErr = e;
    }
  }
  throw new Error(String(lastErr && lastErr.message || lastErr || "Нейросеть временно недоступна"));
}

async function handleAiChat(request, env) {
  const ch = corsHeaders(request, env);
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: ch });
  }
  if (!ch["Access-Control-Allow-Origin"]) {
    return jsonResp({ error: "Origin not allowed" }, 403, ch);
  }
  if (request.method !== "POST") {
    return jsonResp({ error: "Method not allowed" }, 405, ch);
  }
  let body;
  try {
    body = await request.json();
  } catch (_) {
    return jsonResp({ error: "Invalid JSON" }, 400, ch);
  }
  try {
    const msgs = Array.isArray(body.messages)
      ? body.messages
      : (typeof body.prompt === "string" ? [{ role: "user", content: body.prompt }] : []);
    const out = await runWorkersAi(env, msgs, body.context || null);
    return jsonResp({ ok: true, reply: out.reply, model: out.model }, 200, ch);
  } catch (e) {
    return jsonResp({ ok: false, error: String(e && e.message || e) }, 502, ch);
  }
}

// =============================================================================
// 2. SCHEDULE HELPERS (for Telegram Bot commands & Cron notifications)
// =============================================================================

function nowLocal() {
  // Возвращает «локальный» Date в UTC-компонентах со сдвигом UTC+5 (Челябинск)
  return new Date(Date.now() + TZ_OFFSET_MIN * 60000);
}

function isoFromLocal(d) {
  const y = d.getUTCFullYear();
  const m = String(d.getUTCMonth() + 1).padStart(2, "0");
  const day = String(d.getUTCDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

function parseIsoUtc(s) {
  const [y, m, d] = String(s).split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d));
}

function parseMin(t) {
  const p = String(t || "").trim().split(":");
  if (p.length !== 2) return null;
  const h = Number(p[0]), m = Number(p[1]);
  return Number.isFinite(h) && Number.isFinite(m) ? h * 60 + m : null;
}

function lessonHalves(l) {
  return (l.times || []).map(t => {
    const p = String(t).split(/[–-]/);
    if (p.length !== 2) return null;
    const a = parseMin(p[0]), b = parseMin(p[1]);
    return a !== null && b !== null ? [a, b] : null;
  }).filter(Boolean);
}

function fmtMin(m) {
  return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}`;
}

function escHtml(s) {
  return String(s || "").replace(/[&<>]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;" })[c]);
}

async function fetchScheduleJson() {
  for (const base of DATA_MIRRORS) {
    try {
      const r = await fetch(`${base}?t=${Math.floor(Date.now() / 30000)}`, {
        headers: { "User-Agent": "chkpz-worker/2.4.0" }
      });
      if (!r.ok) continue;
      const j = await r.json();
      if (j && (j.groups || j.days)) return j;
    } catch (_) {}
  }
  return null;
}

function getGroupDays(data, group) {
  if (!data) return [];
  const raw = (data.groups && data.groups[group]) || (group === DEFAULT_GROUP ? data.days : null) || [];
  return raw.filter(d => d && d.date && Array.isArray(d.lessons) && d.lessons.length > 0)
    .sort((a, b) => a.date.localeCompare(b.date));
}

function resolveActiveDays(data, group) {
  const loc = nowLocal();
  const todayIso = isoFromLocal(loc);
  const nowMin = loc.getUTCHours() * 60 + loc.getUTCMinutes();
  const nav = getGroupDays(data, group).filter(d => d.date >= todayIso);
  if (!nav.length) return { today: null, tomorrow: null, nav };

  let activeIdx = nav.findIndex(d => {
    if (d.date !== todayIso) return true;
    const ends = d.lessons.map(l => {
      const hs = lessonHalves(l);
      return hs.length ? hs[hs.length - 1][1] : null;
    }).filter(x => x !== null);
    return !ends.length || nowMin < Math.max(...ends);
  });
  if (activeIdx < 0) activeIdx = 0;
  return {
    today: nav[activeIdx] || null,
    tomorrow: nav[activeIdx + 1] || null,
    nav,
    todayIso
  };
}

function findJointPeers(data, dateIso, lesson, group) {
  const all = data && data.groups;
  if (!all || !lesson || !lesson.teacher) return [];
  const tc = lesson.teacher.trim().replace(/\s+/g, " ").toLowerCase();
  const rm = (lesson.room || "").trim().replace(/\s+/g, "").toLowerCase();
  const peers = [];
  for (const [g2, days] of Object.entries(all)) {
    if (g2 === group) continue;
    const d2 = (days || []).find(x => x.date === dateIso);
    if (!d2 || !d2.lessons) continue;
    const hit = d2.lessons.find(l2 => {
      if (l2.n !== lesson.n) return false;
      if ((l2.teacher || "").trim().replace(/\s+/g, " ").toLowerCase() !== tc) return false;
      const rm2 = (l2.room || "").trim().replace(/\s+/g, "").toLowerCase();
      return !rm || !rm2 || rm2 === rm;
    });
    if (hit) peers.push(g2);
  }
  return [...new Set(peers)].sort();
}

function formatDayMessage(data, group, dayObj, todayIso) {
  if (!dayObj) {
    return `📅 <b>Группа ${escHtml(group)}</b>\n\nБлижайшего расписания пока нет.`;
  }
  const dt = parseIsoUtc(dayObj.date);
  const wd = WEEKDAYS[dt.getUTCDay()];
  const dTxt = `${dt.getUTCDate()} ${MONTHS[dt.getUTCMonth()]}`;
  const diff = Math.round((dt - parseIsoUtc(todayIso)) / 86400000);
  const rel = diff === 0 ? " · сегодня" : diff === 1 ? " · завтра" : diff === 2 ? " · послезавтра" : "";

  const lessons = [...dayObj.lessons].sort((a, b) => a.n - b.n);
  const lines = [`📅 <b>${wd}, ${dTxt}${rel}</b> · гр. <code>${escHtml(group)}</code>`, ""];
  for (const l of lessons) {
    const hs = lessonHalves(l);
    const rng = hs.length ? `${fmtMin(hs[0][0])}–${fmtMin(hs[hs.length - 1][1])}` : (l.times || []).join(", ");
    const room = l.room ? ` · 🚪 <b>${escHtml(l.room)}</b>` : "";
    lines.push(`<b>${l.n}. ${escHtml(l.subject)}</b>`);
    lines.push(`   🕒 ${escHtml(rng)}${room}`);
    if (l.teacher) lines.push(`   👤 ${escHtml(l.teacher)}`);
    const peers = findJointPeers(data, dayObj.date, l, group);
    if (peers.length) lines.push(`   👥 Совмещённая с гр. ${escHtml(peers.join(", "))}`);
    lines.push("");
  }
  return lines.join("\n").trim();
}

function formatBellsMessage() {
  return [
    "🔔 <b>Расписание звонков ЧКПЗ</b>",
    "",
    "<b>Обычные (Пн, Ср, Чт, Пт · по 45 мин)</b>",
    "1 пара: <code>8:30–9:15 · 9:20–10:05</code> <i>(перемена 20 мин)</i>",
    "2 пара: <code>10:25–11:10 · 11:15–12:00</code> <i>(большая 30 мин)</i>",
    "3 пара: <code>12:30–13:15 · 13:20–14:05</code> <i>(перемена 10 мин)</i>",
    "4 пара: <code>14:15–15:00 · 15:05–15:50</code> <i>(перемена 10 мин)</i>",
    "5 пара: <code>16:00–16:45 · 16:50–17:35</code> <i>(перемена 5 мин)</i>",
    "6 пара: <code>17:40–18:25 · 18:30–19:15</code>",
    "",
    "<b>Вторник (сокращённые · 60 мин)</b>",
    "0 пара: <code>8:30–9:15 · 9:20–10:05</code>",
    "1 пара: <code>10:15–11:15</code> · 2 пара: <code>11:25–12:25</code> <i>(перемена 40 мин)</i>",
    "3 пара: <code>13:05–14:05</code> · 4 пара: <code>14:15–15:15</code>",
    "5 пара: <code>15:25–16:25</code> · 6 пара: <code>16:35–17:35</code>",
    "",
    "<b>Суббота (сокращённые · по 30 мин)</b>",
    "1 пара: <code>8:30–9:00 · 9:05–9:35</code>",
    "2 пара: <code>9:40–10:10 · 10:15–10:45</code> <i>(перемена 40 мин)</i>",
    "3 пара: <code>11:25–11:55 · 12:00–12:30</code>",
    "4 пара: <code>12:35–13:05 · 13:10–13:40</code>"
  ].join("\n");
}

// =============================================================================
// 3. SERVERLESS TELEGRAM MINI APP BOT (/tg/webhook, /tg/setup)
// =============================================================================

async function tgApi(env, method, payload) {
  const r = await fetch(`https://api.telegram.org/bot${env.TG_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload)
  });
  return r.json();
}

function buildMiniAppUrl(env, workerOrigin, group) {
  const base = (env && env.PWA_URL) || DEFAULT_PWA_URL;
  const u = new URL(base);
  u.searchParams.set("tg", "1");
  if (group) u.searchParams.set("group", group);
  if (workerOrigin) u.searchParams.set("sgoProxy", workerOrigin);
  return u.toString();
}

async function getUserPrefs(env, chatId) {
  if (!env || !env.BOT_KV) return { group: DEFAULT_GROUP, notify: false };
  try {
    const raw = await env.BOT_KV.get(`user:${chatId}`);
    if (raw) {
      const parsed = JSON.parse(raw);
      return { group: parsed.group || DEFAULT_GROUP, notify: !!parsed.notify };
    }
  } catch (_) {}
  return { group: DEFAULT_GROUP, notify: false };
}

async function saveUserPrefs(env, chatId, prefs) {
  if (!env || !env.BOT_KV) return false;
  try {
    await env.BOT_KV.put(`user:${chatId}`, JSON.stringify(prefs));
    return true;
  } catch (_) {
    return false;
  }
}

function mainInlineKeyboard(env, workerOrigin, prefs) {
  const miniUrl = buildMiniAppUrl(env, workerOrigin, prefs.group);
  const rows = [
    [{ text: "📅 Открыть Расписание и СГО", web_app: { url: miniUrl } }],
    [
      { text: "📆 Ближайший день", callback_data: `today:${prefs.group}` },
      { text: "➡️ Следующий день", callback_data: `tomorrow:${prefs.group}` }
    ],
    [
      { text: "🔔 Звонки", callback_data: "bells" },
      { text: `👥 Группа ${prefs.group}`, callback_data: "groups" }
    ]
  ];
  if (env && env.BOT_KV) {
    rows.push([{
      text: prefs.notify ? "🔔 Уведомления: Вкл" : "🔕 Уведомления: Выкл",
      callback_data: "toggle_notify"
    }]);
  }
  return { inline_keyboard: rows };
}

async function buildGroupsKeyboard(data) {
  const groups = data && data.groups ? Object.keys(data.groups).sort() : [DEFAULT_GROUP];
  const rows = [];
  for (let i = 0; i < groups.length; i += 4) {
    rows.push(groups.slice(i, i + 4).map(g => ({ text: g, callback_data: `setgrp:${g}` })));
  }
  return { inline_keyboard: rows };
}

async function handleTgSetup(request, env, url) {
  if (!env || !env.TG_BOT_TOKEN) {
    return jsonResp({
      ok: false,
      error: "TG_BOT_TOKEN не задан в Variables and Secrets этого Cloudflare Worker"
    }, 400);
  }
  if (env.TG_WEBHOOK_SECRET) {
    const qSec = url.searchParams.get("secret") || "";
    if (!safeEq(qSec, env.TG_WEBHOOK_SECRET)) {
      return jsonResp({ ok: false, error: "Неверный параметр ?secret=..." }, 403);
    }
  }
  const workerOrigin = (env.WORKER_URL || url.origin).replace(/\/+$/, "");
  const webhookUrl = `${workerOrigin}/tg/webhook`;
  const miniAppUrl = buildMiniAppUrl(env, workerOrigin, "");

  const whPayload = {
    url: webhookUrl,
    allowed_updates: ["message", "callback_query"]
  };
  if (env.TG_WEBHOOK_SECRET) whPayload.secret_token = env.TG_WEBHOOK_SECRET;

  const [whRes, menuRes, cmdRes] = await Promise.all([
    tgApi(env, "setWebhook", whPayload),
    tgApi(env, "setChatMenuButton", {
      menu_button: {
        type: "web_app",
        text: "Расписание",
        web_app: { url: miniAppUrl }
      }
    }),
    tgApi(env, "setMyCommands", {
      commands: [
        { command: "start", description: "Открыть Mini App и меню" },
        { command: "today", description: "Расписание на сегодня / ближайший день" },
        { command: "tomorrow", description: "Расписание на следующий день" },
        { command: "bells", description: "Расписание звонков" },
        { command: "group", description: "Выбрать свою группу" },
        { command: "ai", description: "Задать вопрос ИИ-помощнику по учёбе" },
        { command: "notify", description: "Вкл/выкл уведомления о заменах и парах" }
      ]
    })
  ]);

  return jsonResp({
    ok: !!(whRes.ok && menuRes.ok && cmdRes.ok),
    workerOrigin,
    webhookUrl,
    miniAppUrl,
    kvBound: Boolean(env.BOT_KV),
    telegram: { setWebhook: whRes, setChatMenuButton: menuRes, setMyCommands: cmdRes }
  });
}

async function handleTgWebhook(request, env, url) {
  if (request.method !== "POST") return jsonResp({ error: "Method not allowed" }, 405);
  if (!env || !env.TG_BOT_TOKEN) return jsonResp({ error: "TG_BOT_TOKEN not configured" }, 500);

  if (env.TG_WEBHOOK_SECRET) {
    const hdr = request.headers.get("X-Telegram-Bot-Api-Secret-Token") || "";
    if (!safeEq(hdr, env.TG_WEBHOOK_SECRET)) {
      return jsonResp({ error: "Forbidden" }, 403);
    }
  }

  let update;
  try {
    update = await request.json();
  } catch (_) {
    return jsonResp({ ok: false }, 400);
  }

  const workerOrigin = (env.WORKER_URL || url.origin).replace(/\/+$/, "");

  // --- Callback кнопки ---
  if (update.callback_query) {
    const cb = update.callback_query;
    const chatId = cb.message && cb.message.chat && cb.message.chat.id;
    const dataStr = cb.data || "";
    await tgApi(env, "answerCallbackQuery", { callback_query_id: cb.id });
    if (!chatId) return jsonResp({ ok: true });

    const prefs = await getUserPrefs(env, chatId);

    if (dataStr === "bells") {
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: formatBellsMessage(),
        parse_mode: "HTML",
        reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
      });
    } else if (dataStr === "groups") {
      const sched = await fetchScheduleJson();
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: "👥 <b>Выберите вашу группу:</b>",
        parse_mode: "HTML",
        reply_markup: await buildGroupsKeyboard(sched)
      });
    } else if (dataStr.startsWith("setgrp:")) {
      const g = dataStr.slice(7).trim();
      if (g) {
        prefs.group = g;
        await saveUserPrefs(env, chatId, prefs);
        await tgApi(env, "sendMessage", {
          chat_id: chatId,
          text: `✅ Выбрана группа <b>${escHtml(g)}</b>.\nНажмите кнопку ниже, чтобы открыть расписание и Сетевой город:`,
          parse_mode: "HTML",
          reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
        });
      }
    } else if (dataStr.startsWith("today") || dataStr.startsWith("tomorrow")) {
      const parts = dataStr.split(":");
      const grp = parts[1] || prefs.group;
      const sched = await fetchScheduleJson();
      const res = resolveActiveDays(sched, grp);
      const target = dataStr.startsWith("tomorrow") ? res.tomorrow : res.today;
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: formatDayMessage(sched, grp, target, res.todayIso),
        parse_mode: "HTML",
        reply_markup: mainInlineKeyboard(env, workerOrigin, { ...prefs, group: grp })
      });
    } else if (dataStr === "toggle_notify") {
      if (!env.BOT_KV) {
        await tgApi(env, "sendMessage", {
          chat_id: chatId,
          text: "ℹ️ Для уведомлений в Telegram нужно подключить бесплатное хранилище <code>BOT_KV</code> и Cron в настройках Cloudflare Worker.",
          parse_mode: "HTML"
        });
      } else {
        prefs.notify = !prefs.notify;
        await saveUserPrefs(env, chatId, prefs);
        await tgApi(env, "sendMessage", {
          chat_id: chatId,
          text: prefs.notify
            ? `🔔 <b>Уведомления включены</b> для группы <b>${escHtml(prefs.group)}</b> — сообщу о заменах и напомню за 10 минут до пары.`
            : "🔕 <b>Уведомления выключены.</b>",
          parse_mode: "HTML",
          reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
        });
      }
    }
    return jsonResp({ ok: true });
  }

  // --- Текстовые команды ---
  const msg = update.message;
  if (!msg || !msg.chat || !msg.text) return jsonResp({ ok: true });
  const chatId = msg.chat.id;
  const text = msg.text.trim();
  const [rawCmd, ...args] = text.split(/\s+/);
  const cmd = rawCmd.split("@")[0].toLowerCase();
  const arg = (args[0] || "").trim();
  const prefs = await getUserPrefs(env, chatId);

  if (cmd === "/start" || cmd === "/help") {
    if (arg && /^\d{2,4}$/.test(arg)) {
      prefs.group = arg;
      await saveUserPrefs(env, chatId, prefs);
    }
    const first = msg.from && msg.from.first_name ? `, ${escHtml(msg.from.first_name)}` : "";
    await tgApi(env, "sendMessage", {
      chat_id: chatId,
      text: [
        `Привет${first}! 👋`,
        "",
        "<b>Расписание ЧКПЗ + Сетевой город</b> теперь открывается прямо внутри Telegram (подходит для <b>iPhone</b> и <b>Android</b> без App Store и без ПК).",
        "",
        `Текущая группа: <b>${escHtml(prefs.group)}</b>`,
        "Нажми <b>«Открыть Расписание и СГО»</b> ниже или синюю кнопку <b>«Расписание»</b> в левом нижнем углу."
      ].join("\n"),
      parse_mode: "HTML",
      reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
    });
  } else if (cmd === "/today" || cmd === "/tomorrow") {
    const grp = /^\d{2,4}$/.test(arg) ? arg : prefs.group;
    const sched = await fetchScheduleJson();
    const res = resolveActiveDays(sched, grp);
    const target = cmd === "/tomorrow" ? res.tomorrow : res.today;
    await tgApi(env, "sendMessage", {
      chat_id: chatId,
      text: formatDayMessage(sched, grp, target, res.todayIso),
      parse_mode: "HTML",
      reply_markup: mainInlineKeyboard(env, workerOrigin, { ...prefs, group: grp })
    });
  } else if (cmd === "/bells") {
    await tgApi(env, "sendMessage", {
      chat_id: chatId,
      text: formatBellsMessage(),
      parse_mode: "HTML",
      reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
    });
  } else if (cmd === "/group") {
    if (/^\d{2,4}$/.test(arg)) {
      prefs.group = arg;
      await saveUserPrefs(env, chatId, prefs);
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: `✅ Группа переключена на <b>${escHtml(arg)}</b>.`,
        parse_mode: "HTML",
        reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
      });
    } else {
      const sched = await fetchScheduleJson();
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: "👥 <b>Выберите вашу группу</b> (или напишите <code>/group 182</code>):",
        parse_mode: "HTML",
        reply_markup: await buildGroupsKeyboard(sched)
      });
    }
  } else if (cmd === "/ai") {
    const question = text.replace(/^\/ai(?:@\S+)?\s*/i, "").trim();
    if (!question) {
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: "✨ Напишите вопрос после команды, например:\n<code>/ai объясни закон Ома простыми словами</code>",
        parse_mode: "HTML"
      });
    } else {
      try {
        const out = await runWorkersAi(env, [{ role: "user", content: question }], { group: prefs.group });
        await tgApi(env, "sendMessage", {
          chat_id: chatId,
          text: `✨ <b>ИИ-помощник:</b>\n\n${escHtml(out.reply).slice(0, 3800)}`,
          parse_mode: "HTML",
          reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
        });
      } catch (_) {
        await tgApi(env, "sendMessage", { chat_id: chatId, text: "⚠️ ИИ-помощник временно недоступен, попробуйте чуть позже." });
      }
    }
  } else if (cmd === "/notify") {
    if (!env.BOT_KV) {
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: "ℹ️ Чтобы включить уведомления, подключите бесплатное хранилище <code>BOT_KV</code> и Cron <code>*/10 * * * *</code> в настройках Cloudflare Worker.",
        parse_mode: "HTML"
      });
    } else {
      prefs.notify = !prefs.notify;
      await saveUserPrefs(env, chatId, prefs);
      await tgApi(env, "sendMessage", {
        chat_id: chatId,
        text: prefs.notify
          ? `🔔 <b>Уведомления включены</b> для группы <b>${escHtml(prefs.group)}</b>.`
          : "🔕 <b>Уведомления выключены.</b>",
        parse_mode: "HTML",
        reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
      });
    }
  } else {
    await tgApi(env, "sendMessage", {
      chat_id: chatId,
      text: "Откройте приложение кнопкой ниже или выберите команду: /today, /tomorrow, /bells, /group",
      reply_markup: mainInlineKeyboard(env, workerOrigin, prefs)
    });
  }

  return jsonResp({ ok: true });
}

// =============================================================================
// 4. CRON TRIGGER (optional Telegram notifications via BOT_KV)
// =============================================================================

async function runScheduledNotifications(env) {
  if (!env || !env.TG_BOT_TOKEN || !env.BOT_KV) return;
  const sched = await fetchScheduleJson();
  if (!sched) return;

  const list = await env.BOT_KV.list({ prefix: "user:" });
  if (!list.keys || !list.keys.length) return;

  const loc = nowLocal();
  const todayIso = isoFromLocal(loc);
  const nowMin = loc.getUTCHours() * 60 + loc.getUTCMinutes();
  const workerOrigin = (env.WORKER_URL || "").replace(/\/+$/, "");

  const subscribersByGroup = new Map();
  for (const k of list.keys) {
    try {
      const raw = await env.BOT_KV.get(k.name);
      if (!raw) continue;
      const u = JSON.parse(raw);
      if (!u.notify) continue;
      const chatId = k.name.slice(5);
      const grp = u.group || DEFAULT_GROUP;
      if (!subscribersByGroup.has(grp)) subscribersByGroup.set(grp, []);
      subscribersByGroup.get(grp).push(chatId);
    } catch (_) {}
  }

  for (const [grp, chatIds] of subscribersByGroup.entries()) {
    const days = getGroupDays(sched, grp).filter(d => d.date >= todayIso);
    if (!days.length) continue;

    // A) Уведомление об изменениях (заменах) в расписании группы
    const sig = JSON.stringify(days.slice(0, 7).map(d => [d.date, d.lessons.map(l => [l.n, l.subject, l.room, l.teacher])]));
    const prevSig = await env.BOT_KV.get(`sig:${grp}`);
    if (prevSig && prevSig !== sig) {
      for (const chatId of chatIds) {
        await tgApi(env, "sendMessage", {
          chat_id: chatId,
          text: `🔄 <b>Обновилось расписание группы ${escHtml(grp)}!</b>\nПроверьте возможные замены.`,
          parse_mode: "HTML",
          reply_markup: { inline_keyboard: [[{ text: "📅 Открыть расписание", web_app: { url: buildMiniAppUrl(env, workerOrigin, grp) } }]] }
        }).catch(() => {});
      }
    }
    if (prevSig !== sig) {
      await env.BOT_KV.put(`sig:${grp}`, sig, { expirationTtl: 86400 * 7 });
    }

    // B) Напоминание за ~10 минут до начала пары
    const todayDay = days.find(d => d.date === todayIso);
    if (!todayDay) continue;
    for (const l of todayDay.lessons) {
      const hs = lessonHalves(l);
      if (!hs.length) continue;
      const delta = hs[0][0] - nowMin;
      if (delta >= 5 && delta <= 14) {
        const remKey = `rem:${grp}:${todayIso}:${l.n}`;
        if (await env.BOT_KV.get(remKey)) continue;
        await env.BOT_KV.put(remKey, "1", { expirationTtl: 7200 });
        const room = l.room ? ` · 🚪 <b>${escHtml(l.room)}</b>` : "";
        const txt = `⏰ Через ${delta} мин начнётся <b>${l.n}-я пара</b> (${fmtMin(hs[0][0])}):\n<b>${escHtml(l.subject)}</b>${room}${l.teacher ? `\n👤 ${escHtml(l.teacher)}` : ""}`;
        for (const chatId of chatIds) {
          await tgApi(env, "sendMessage", {
            chat_id: chatId,
            text: txt,
            parse_mode: "HTML"
          }).catch(() => {});
        }
      }
    }
  }
}

// =============================================================================
// ENTRY POINT
// =============================================================================

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const ch = corsHeaders(request, env);

    if (url.pathname === "/" || url.pathname === "/health") {
      if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: ch });
      return jsonResp({
        ok: true,
        service: "chkpz-schedule-worker",
        version: WORKER_VERSION,
        sgoProxy: true,
        aiEnabled: Boolean(env && env.AI),
        telegramBot: Boolean(env && env.TG_BOT_TOKEN),
        kvBound: Boolean(env && env.BOT_KV)
      }, 200, ch);
    }

    if (url.pathname.startsWith("/sgo/")) {
      return handleSgoProxy(request, env, url);
    }

    if (url.pathname === "/ai/chat") {
      return handleAiChat(request, env);
    }

    if (url.pathname === "/tg/setup") {
      return handleTgSetup(request, env, url);
    }

    if (url.pathname === "/tg/webhook" || url.pathname === "/tg-webhook") {
      return handleTgWebhook(request, env, url);
    }

    return jsonResp({ error: "Not found" }, 404, ch);
  },

  async scheduled(event, env, ctx) {
    ctx.waitUntil(runScheduledNotifications(env));
  }
};
