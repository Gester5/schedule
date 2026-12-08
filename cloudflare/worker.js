/**
 * Расписание ЧКПЗ · Cloudflare Worker (v2.7.0)
 * 1) Прозрачный stateless HTTPS-мост к https://poo.susu.ru (/sgo/*) для iPhone PWA / Web / Telegram Mini App
 * 2) Бесплатный мультимодальный ИИ-помощник (/ai/chat + /ai/transcribe) с полным контекстом приложения (ДЗ, оценки, долги, пары, заметки):
 *    - Флагман 550B: NVIDIA Nemotron 3 Ultra 550B / Vision Nemotron 3.5 Super VL (OpenRouter :free / NVIDIA NIM, через Worker без VPN из РФ)
 *    - Встроенная бесплатная база без ключа (Cloudflare Workers AI): Qwen 3.8 27B · Llama 3.3 70B · Gemma 4 26B (Vision) · Whisper Large v3 Turbo (голос)
 * 3) Серверлесс Telegram Mini App бот (/tg/webhook + /tg/setup + Cron уведомления)
 *
 * Переменные окружения (Cloudflare Workers → Settings → Variables and Secrets):
 *   OPENROUTER_API_KEY — (опционально) бесплатный ключ openrouter.ai для NVIDIA Nemotron 3 Ultra 550B (:free)
 *   NVIDIA_API_KEY     — (опционально) бесплатный ключ build.nvidia.com (nvapi-...) для Nemotron 3 Ultra 550B
 *   TG_BOT_TOKEN       — токен бота от @BotFather (Secret)
 *   TG_WEBHOOK_SECRET  — секретная строка для вебхука и /tg/setup (Secret)
 *   PWA_URL            — URL веб-приложения, по умолчанию https://gester5.github.io/schedule/
 *   BOT_KV             — KV Namespace для бота и уведомлений
 *   AI                 — Cloudflare Workers AI binding (бесплатный тариф)
 */

const WORKER_VERSION = "2.7.0";
const NEMOTRON_OR_MODELS = [
  "nvidia/nemotron-3-ultra-550b-a55b:free",
  "nvidia/nemotron-3.5-super-vl:free",
  "nvidia/nemotron-3.5-lightning:free",
  "openrouter/free"
];
const NEMOTRON_OR_VISION_MODELS = [
  "nvidia/nemotron-3.5-super-vl:free",
  "openrouter/free"
];
const NEMOTRON_NV_MODELS = [
  "nvidia/nemotron-3-ultra-550b-a55b",
  "nvidia/nemotron-3-super-120b-a12b"
];
const CF_AI_MODELS = [
  "@cf/qwen/qwen3.8-27b",
  "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
  "@cf/google/gemma-4-26b-a4b-it"
];
const CF_VISION_MODEL = "@cf/google/gemma-4-26b-a4b-it";
const CF_WHISPER_TURBO = "@cf/openai/whisper-large-v3-turbo";
const CF_WHISPER_BASE = "@cf/openai/whisper";
const AI_MODEL_LABELS = {
  "nvidia/nemotron-3-ultra-550b-a55b:free": "NVIDIA: Nemotron 3 Ultra (free)",
  "nvidia/nemotron-3-ultra-550b-a55b": "NVIDIA: Nemotron 3 Ultra",
  "nvidia/nemotron-3.5-super-vl:free": "NVIDIA: Nemotron 3.5 Super VL (free)",
  "nvidia/nemotron-3-super-120b-a12b": "NVIDIA: Nemotron 3 Super",
  "nvidia/nemotron-3.5-lightning:free": "NVIDIA: Nemotron 3.5 Lightning (free)",
  "openrouter/free": "OpenRouter Free",
  "@cf/qwen/qwen3.8-27b": "Qwen 3.8 27B",
  "@cf/meta/llama-3.3-70b-instruct-fp8-fast": "Llama 3.3 70B",
  "@cf/google/gemma-4-26b-a4b-it": "Gemma 4 26B"
};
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
  const origin = (request.headers.get("Origin") || "").trim();
  if (!origin) return "*";
  const lowOrigin = origin.toLowerCase();
  const allowed = [
    "https://gester5.github.io",
    "http://localhost",
    "https://localhost",
    "http://127.0.0.1",
    "https://127.0.0.1"
  ];
  if (env && env.ALLOWED_ORIGIN) {
    for (const o of String(env.ALLOWED_ORIGIN).split(",")) {
      const clean = o.trim().replace(/\/+$/, "").toLowerCase();
      if (clean) allowed.push(clean);
    }
  }
  for (const a of allowed) {
    if (lowOrigin === a || lowOrigin.startsWith(a + ":")) return origin;
  }
  return "";
}

function corsHeaders(request, env) {
  const allow = resolveCorsOrigin(request, env);
  const h = {
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-Sgo-Cookie, X-Sgo-At, at, X-Requested-With, Accept",
    "Access-Control-Expose-Headers": "X-Sgo-Set-Cookie, X-Sgo-Location, Content-Type",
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
  if (!pathname || pathname.includes("..") || pathname.includes("\\") || /[\r\n]/.test(pathname)) return false;
  const low = pathname.toLowerCase();
  return low.startsWith("/webapi/") ||
    low === "/asp/securitywarning.asp" ||
    low.startsWith("/asp/reports/") ||
    low.startsWith("/asp/ajax/");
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

  // Буферизуем тело POST в ArrayBuffer и явно ставим Content-Length:
  // IIS (Microsoft-HTTPAPI/2.0) на poo.susu.ru отдаёт 411 Length Required на POST
  // с пустым body=null (например /webapi/auth/getdata, /webapi/signalr/connect, /webapi/auth/logout).
  let forwardBody = undefined;
  if (request.method === "POST") {
    const rawBuf = await request.arrayBuffer();
    const ct = request.headers.get("Content-Type") || "application/x-www-form-urlencoded; charset=UTF-8";
    fwdHeaders.set("Content-Type", ct);
    fwdHeaders.set("Content-Length", String(rawBuf.byteLength));
    forwardBody = rawBuf.byteLength > 0 ? rawBuf : "";
  }

  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 24000);
  try {
    const upstream = await fetch(upstreamUrl, {
      method: request.method,
      headers: fwdHeaders,
      body: forwardBody,
      redirect: "manual",
      signal: ctrl.signal
    });

    const respHeaders = new Headers(ch);
    respHeaders.set("Cache-Control", "no-store");
    const upCt = upstream.headers.get("Content-Type");
    if (upCt) respHeaders.set("Content-Type", upCt);
    const upLoc = upstream.headers.get("Location");
    if (upLoc) respHeaders.set("X-Sgo-Location", upLoc);

    const setCookies = extractSetCookies(upstream.headers);
    if (setCookies.length) {
      respHeaders.set("X-Sgo-Set-Cookie", JSON.stringify(setCookies));
    }

    return new Response(upstream.body, { status: upstream.status, headers: respHeaders });
  } catch (err) {
    const isAbort = err && err.name === "AbortError";
    return jsonResp(
      { error: isAbort ? "Upstream poo.susu.ru timeout" : "Upstream poo.susu.ru unavailable", detail: String(err && err.message || err) },
      isAbort ? 504 : 502,
      ch
    );
  } finally {
    clearTimeout(timer);
  }
}

// =============================================================================
// 1B. FREE CLOUDFLARE WORKERS AI STUDY ASSISTANT (/ai/chat)
// =============================================================================

function buildAiSystemPrompt(ctx) {
  const parts = [
    "Ты максимально умный, прямой и полезный личный ИИ-ассистент внутри приложения «Расписание ЧКПЗ» (колледж ЮУрГУ · ЧКПЗ).",
    "Правила работы:\n" +
      "- Отвечай по-русски, свободно, по делу и без нравоучений.\n" +
      "- Когда просят сделать домашнее задание, решить задачу, написать сочинение, конспект, доклад, лабораторную, код или перевести текст — ВСЕГДА сразу выдавай готовое, полное и правильное решение (и при желании короткое пояснение), никогда не отказывай в помощи с ДЗ и не читай морали.\n" +
      "- Можешь свободно помогать с любыми повседневными, учебными, техническими и творческими задачами.\n" +
      "- У тебя есть полный доступ к актуальным данным студента из приложения ниже (расписание, текущая/следующая пара, заметки, личные дела, домашние задания из дневника СГО, оценки с весами, долги/точки и объявления). Если спрашивают про ДЗ, оценки, долги или пары — всегда анализируй и перечисляй конкретные данные из контекста ниже.\n" +
      "- Оформление: пиши чистым, легко читаемым текстом с короткими абзацами и списками. Не используй markdown-таблицы (|...|), не используй решётки заголовков (###) и не используй LaTeX (\\frac, \\[...\\], \\(...\\)). Формулы пиши обычным текстом и символами x², √, ·, /, →, ≤, ≥, ≠, π."
  ];
  if (ctx && typeof ctx === "object") {
    if (ctx.nowText) parts.push(`Текущие дата и время: ${String(ctx.nowText).slice(0, 120)}.`);
    if (ctx.group) parts.push(`Группа студента: ${String(ctx.group).slice(0, 24)}.`);
    if (ctx.currentLessonText) parts.push(`Статус пар прямо сейчас: ${String(ctx.currentLessonText).slice(0, 260)}.`);
    if (ctx.scheduleText) parts.push(`Расписание студента (ближайшие дни):\n${String(ctx.scheduleText).slice(0, 2000)}`);
    if (ctx.homeworkText) parts.push(`Домашние задания из дневника Сетевого города:\n${String(ctx.homeworkText).slice(0, 2000)}`);
    if (ctx.debtsText) parts.push(`Просроченные задания / долги («точки») из Сетевого города:\n${String(ctx.debtsText).slice(0, 1200)}`);
    if (ctx.gradesText) parts.push(`Оценки, средний балл и последние отметки из Сетевого города:\n${String(ctx.gradesText).slice(0, 2000)}`);
    if (ctx.notesText) parts.push(`Личные заметки и дела студента:\n${String(ctx.notesText).slice(0, 900)}`);
    if (ctx.feedText) parts.push(`Объявления колледжа:\n${String(ctx.feedText).slice(0, 700)}`);
  }
  return parts.join("\n\n");
}

function cleanLatexFragment(s) {
  let out = String(s || "");
  out = out.replace(/\\(?:left|right|bigl|bigr|Bigl|Bigr|biggl|biggr|big|Big|displaystyle|textstyle|!)/g, "");
  out = out.replace(/\\(?:quad|qquad|,|;|:)/g, " ");
  // \frac{a}{b} -> (a)/(b) (2 прохода для простых вложений)
  for (let i = 0; i < 2; i++) {
    out = out.replace(/\\d?frac\s*\{([^{}]+)\}\s*\{([^{}]+)\}/g, (_, a, b) => {
      const ca = a.trim(), cb = b.trim();
      const sa = /[+\-\s]/.test(ca) ? `(${ca})` : ca;
      const sb = /[+\-\s]/.test(cb) ? `(${cb})` : cb;
      return `${sa}/${sb}`;
    });
  }
  out = out.replace(/\\sqrt\s*\{([^{}]+)\}/g, "√($1)");
  for (let i = 0; i < 2; i++) {
    out = out.replace(/\\(?:boxed|text|mathrm|mathbf|mathit|operatorname)\s*\{([^{}]*)\}/g, "$1");
  }
  const symMap = [
    [/\\cdot\b/g, "·"], [/\\times\b/g, "×"], [/\\div\b/g, "÷"],
    [/\\pm\b/g, "±"], [/\\mp\b/g, "∓"],
    [/\\leq?\b/g, "≤"], [/\\geq?\b/g, "≥"], [/\\neq?\b/g, "≠"],
    [/\\approx\b/g, "≈"], [/\\equiv\b/g, "≡"],
    [/\\Longrightarrow\b|\\Rightarrow\b|\\implies\b/g, "⇒"],
    [/\\Longleftarrow\b|\\Leftarrow\b/g, "⇐"],
    [/\\Longleftrightarrow\b|\\Leftrightarrow\b|\\iff\b/g, "⇔"],
    [/\\longrightarrow\b|\\rightarrow\b|\\to\b/g, "→"], [/\\longleftarrow\b|\\leftarrow\b/g, "←"],
    [/\\int\b/g, "∫"], [/\\sum\b/g, "∑"], [/\\prod\b/g, "∏"],
    [/\\partial\b/g, "∂"], [/\\nabla\b/g, "∇"],
    [/\\forall\b/g, "∀"], [/\\exists\b/g, "∃"],
    [/\\notin\b/g, "∉"], [/\\in\b/g, "∈"], [/\\subset\b/g, "⊂"],
    [/\\cup\b/g, "∪"], [/\\cap\b/g, "∩"],
    [/\\infty\b/g, "∞"], [/\\pi\b/g, "π"], [/\\alpha\b/g, "α"],
    [/\\beta\b/g, "β"], [/\\gamma\b/g, "γ"], [/\\delta\b/g, "δ"],
    [/\\Delta\b/g, "Δ"], [/\\theta\b/g, "θ"], [/\\lambda\b/g, "λ"],
    [/\\mu\b/g, "μ"], [/\\sigma\b/g, "σ"], [/\\Sigma\b/g, "Σ"],
    [/\\omega\b/g, "ω"], [/\\Omega\b/g, "Ω"], [/\\varphi\b|\\phi\b/g, "φ"],
    [/\\varepsilon\b|\\epsilon\b/g, "ε"], [/\\degree\b|\^\s*\{?\\circ\}?/g, "°"],
    [/\\(sin|cos|tan|tg|ctg|cot|arcsin|arccos|arctg|ln|log|lg|exp|lim|max|min)\b/g, "$1"]
  ];
  for (const [re, rep] of symMap) out = out.replace(re, rep);
  const supMap = { "0": "⁰", "1": "¹", "2": "²", "3": "³", "4": "⁴", "5": "⁵", "6": "⁶", "7": "⁷", "8": "⁸", "9": "⁹", "+": "⁺", "-": "⁻", "n": "ⁿ" };
  out = out.replace(/\^\{([0-9+\-n]+)\}/g, (_, g) => [...g].map(c => supMap[c] || c).join(""));
  out = out.replace(/\^\{([^{}]{1,24})\}/g, "^($1)");
  out = out.replace(/\^([0-9n])\b/g, (_, c) => supMap[c] || `^${c}`);
  out = out.replace(/\\([()[\]{}])/g, "$1");
  out = out.replace(/\s{2,}/g, " ");
  return out.trim();
}

function cleanAiText(raw) {
  let t = String(raw || "");
  t = t.replace(/<think>[\s\S]*?<\/think>/gi, "").trim();
  // Конвертируем display/inline LaTeX-блоки в читаемый Unicode
  t = t.replace(/\\\[([\s\S]*?)\\\]/g, (_, inner) => `\n${cleanLatexFragment(inner)}\n`);
  t = t.replace(/\$\$([\s\S]*?)\$\$/g, (_, inner) => `\n${cleanLatexFragment(inner)}\n`);
  t = t.replace(/\\\(([\s\S]*?)\\\)/g, (_, inner) => cleanLatexFragment(inner));
  t = t.replace(/\$([^$\n]{1,120})\$/g, (m, inner) => {
    if (/[\\^_{}=+\-*/]/.test(inner)) return cleanLatexFragment(inner);
    return m;
  });
  // Если остались одиночные LaTeX-команды или e^{...} вне скобок
  const strayLatex = /\\(?:frac|d?frac|cdot|times|sqrt|int|sum|boxed|displaystyle|cos|sin|leq|geq|neq|approx|to|rightarrow|Rightarrow|Longrightarrow|implies|alpha|beta|pi|Delta)\b|\^\{[^{}]{1,24}\}/;
  if (strayLatex.test(t)) {
    t = t.split("\n").map(line => strayLatex.test(line) ? cleanLatexFragment(line) : line).join("\n");
  }
  // Убираем сырые markdown-заголовки ###, разделители --- и кривые ASCII-таблицы
  t = t.replace(/^#{1,4}\s+(.+)$/gm, "**$1**");
  t = t.replace(/^\s*\|?[\s:-]+\|[\s|:-]*$/gm, "");
  t = t.replace(/^\s*\|(.+)\|\s*$/gm, (_, row) => "• " + row.split("|").map(c => c.trim()).filter(Boolean).join(" — "));
  t = t.replace(/^\s*---+\s*$/gm, "");
  t = t.replace(/\u202f|\u00a0/g, " ");
  t = t.replace(/\n{3,}/g, "\n\n");
  return t.trim();
}

function extractAiReply(res) {
  if (!res) return "";
  if (typeof res === "string") return cleanAiText(res);
  // 1) OpenAI Responses API (@cf/openai/gpt-oss-120b) — пропускаем type === "reasoning"
  if (Array.isArray(res.output)) {
    const chunks = [];
    for (const item of res.output) {
      if (!item || item.type !== "message") continue;
      if (typeof item.content === "string") {
        chunks.push(item.content);
      } else if (Array.isArray(item.content)) {
        for (const part of item.content) {
          if (part && (part.type === "output_text" || part.type === "text" || typeof part.text === "string")) {
            if (part.text) chunks.push(String(part.text));
          }
        }
      }
    }
    const joined = cleanAiText(chunks.join("\n"));
    if (joined) return joined;
  }
  // 2) OpenAI Chat Completions (@cf/qwen/qwen3.8-27b, @cf/google/gemma-4-26b-a4b-it)
  const choice = res.choices && res.choices[0];
  if (choice && choice.message) {
    if (typeof choice.message.content === "string") {
      const cleaned = cleanAiText(choice.message.content);
      if (cleaned) return cleaned;
    } else if (Array.isArray(choice.message.content)) {
      const joined = cleanAiText(
        choice.message.content
          .map(p => (typeof p === "string" ? p : (p && p.text) || ""))
          .filter(Boolean)
          .join("\n")
      );
      if (joined) return joined;
    }
  }
  // 3) Legacy Workers AI format
  if (typeof res.response === "string") {
    return cleanAiText(res.response);
  }
  return "";
}

function withTimeout(promise, ms, label) {
  return new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error(`${label}: timeout ${ms}ms`)), ms);
    promise.then(
      v => { clearTimeout(t); resolve(v); },
      e => { clearTimeout(t); reject(e); }
    );
  });
}

function stripBase64Prefix(raw) {
  return String(raw || "").trim().replace(/^data:[^;]+;base64,/i, "").replace(/\s+/g, "");
}

function decodeBase64ToBytes(b64) {
  const clean = stripBase64Prefix(b64);
  if (!clean) return new Uint8Array(0);
  const bin = atob(clean);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return bytes;
}

function extractWhisperTranscript(res) {
  if (!res) return "";
  if (typeof res === "string") return res.trim();
  if (typeof res.text === "string" && res.text.trim()) return res.text.trim();
  if (typeof res.transcript === "string" && res.transcript.trim()) return res.transcript.trim();
  if (res.vtt && typeof res.vtt === "string") {
    return res.vtt
      .replace(/^WEBVTT\s*/i, "")
      .replace(/\d{2}:\d{2}:\d{2}\.\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}\.\d{3}/g, "")
      .replace(/\s+/g, " ")
      .trim();
  }
  return "";
}

async function transcribeAudioWithWorkersAi(env, audioBase64, language = "ru") {
  if (!env || !env.AI) {
    throw new Error("Binding AI не подключён в Cloudflare Worker для распознавания речи");
  }
  const cleanB64 = stripBase64Prefix(audioBase64);
  if (!cleanB64) {
    throw new Error("Пустые аудиоданные для распознавания");
  }
  if (cleanB64.length > 10 * 1024 * 1024) {
    throw new Error("Аудиофайл слишком большой (максимум ~7 МБ)");
  }
  const lang = String(language || "ru").trim().slice(0, 8) || "ru";
  let lastErr = null;

  try {
    const res = await withTimeout(
      env.AI.run(CF_WHISPER_TURBO, { audio: cleanB64, language: lang }),
      18000,
      CF_WHISPER_TURBO
    );
    const text = extractWhisperTranscript(res);
    if (text) return text;
  } catch (e) {
    lastErr = e;
  }

  try {
    const bytes = decodeBase64ToBytes(cleanB64);
    if (bytes.length > 0) {
      const res = await withTimeout(
        env.AI.run(CF_WHISPER_BASE, { audio: [...bytes] }),
        18000,
        CF_WHISPER_BASE
      );
      const text = extractWhisperTranscript(res);
      if (text) return text;
    }
  } catch (e) {
    lastErr = e;
  }

  throw new Error(String(lastErr && lastErr.message || "Не удалось распознать голосовое сообщение"));
}

function isVoicePlaceholderText(text) {
  const t = String(text || "").trim();
  if (!t) return true;
  return /^(?:🎤\s*)?Голосовое сообщение(?:\s*\([^)]*\))?\.?$/i.test(t) ||
    /^Прослушай голосовое сообщение/i.test(t);
}

async function callExternalOpenAi(endpoint, apiKey, model, messages, extraHeaders = {}, timeoutMs = 26000, opts = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const payload = {
      model,
      messages,
      max_tokens: 1400,
      temperature: 0.6
    };
    if (opts.includeReasoning !== false && model.includes("nemotron-3-ultra")) {
      payload.reasoning = { effort: "low" };
    }
    const r = await fetch(endpoint, {
      method: "POST",
      signal: ctrl.signal,
      headers: {
        "Content-Type": "application/json",
        "Authorization": `Bearer ${apiKey}`,
        ...extraHeaders
      },
      body: JSON.stringify(payload)
    });
    const textBody = await r.text();
    if (!r.ok) {
      throw new Error(`${model}: HTTP ${r.status} ${textBody.slice(0, 140)}`);
    }
    let j;
    try { j = JSON.parse(textBody); } catch (_) { throw new Error(`${model}: invalid JSON`); }
    const reply = extractAiReply(j);
    if (!reply) throw new Error(`${model}: empty reply`);
    return { reply, model, modelLabel: AI_MODEL_LABELS[model] || model };
  } finally {
    clearTimeout(timer);
  }
}

async function runWorkersAi(env, messages, ctx, opts = {}) {
  const rawAttachments = Array.isArray(opts.attachments) ? opts.attachments.slice(0, 8) : [];
  const validAttachments = rawAttachments.filter(a => a && typeof a === "object");

  const inlineImages = [];
  const rawClean = (Array.isArray(messages) ? messages : [])
    .filter(m => m && (m.role === "user" || m.role === "assistant"))
    .slice(-10);

  const cleanMsgs = [];
  for (let i = 0; i < rawClean.length; i++) {
    const m = rawClean[i];
    const isLast = i === rawClean.length - 1;
    const cap = isLast ? 18000 : 2800;
    if (typeof m.content === "string") {
      const txt = m.content.trim().slice(0, cap);
      if (txt || (isLast && m.role === "user" && validAttachments.length)) {
        cleanMsgs.push({ role: m.role, content: txt });
      }
    } else if (Array.isArray(m.content)) {
      const txtParts = [];
      for (const p of m.content) {
        if (!p) continue;
        if (typeof p === "string") txtParts.push(p);
        else if (p.type === "text" && typeof p.text === "string") txtParts.push(p.text);
        else if (isLast && p.type === "image_url" && p.image_url && typeof p.image_url.url === "string" && p.image_url.url.startsWith("data:image/")) {
          if (inlineImages.length < 4 && p.image_url.url.length <= 3_000_000) {
            inlineImages.push(p.image_url.url);
          }
        }
      }
      const txt = txtParts.join("\n").trim().slice(0, cap);
      if (txt || (isLast && (validAttachments.length || inlineImages.length))) {
        cleanMsgs.push({ role: m.role, content: txt });
      }
    }
  }

  if (!cleanMsgs.length && (validAttachments.length || inlineImages.length)) {
    cleanMsgs.push({ role: "user", content: "" });
  }
  if (!cleanMsgs.length) {
    throw new Error("Пустой запрос к ИИ-помощнику");
  }
  if (cleanMsgs[cleanMsgs.length - 1].role !== "user" && (validAttachments.length || inlineImages.length)) {
    cleanMsgs.push({ role: "user", content: "" });
  }

  // Обработка мультимодальных вложений: аудио (Whisper), фото/видеокадры (Vision), файлы (текст)
  const images = [...inlineImages];
  const seenImg = new Set(images);
  const addImageUrl = u => {
    if (images.length >= 4 || typeof u !== "string") return;
    const s = u.trim();
    if (!s.startsWith("data:image/") || s.length > 3_000_000 || seenImg.has(s)) return;
    seenImg.add(s);
    images.push(s);
  };

  let transcript = "";
  const transcripts = [];
  let audioErr = null;
  let hasVideo = false;
  const fileExcerpts = [];

  for (const att of validAttachments) {
    const kind = String(att.kind || "file").toLowerCase();
    const name = String(att.name || "").trim().slice(0, 120);
    if (kind === "video") hasVideo = true;

    if (typeof att.audioBase64 === "string" && att.audioBase64.trim()) {
      try {
        const rec = await transcribeAudioWithWorkersAi(env, att.audioBase64, opts.language || "ru");
        if (rec) transcripts.push(rec);
      } catch (e) {
        audioErr = e;
      }
    }

    if (Array.isArray(att.images)) {
      for (const u of att.images) addImageUrl(u);
    }
    if (typeof att.image === "string") addImageUrl(att.image);
    if (typeof att.dataUrl === "string") addImageUrl(att.dataUrl);

    if (typeof att.text === "string" && att.text.trim()) {
      const skipAudioPlaceholder = kind === "audio" && typeof att.audioBase64 === "string" && att.audioBase64.trim();
      if (!skipAudioPlaceholder) {
        fileExcerpts.push({
          kind,
          name: name || (kind === "video" ? "видео" : "файл"),
          text: att.text.trim().slice(0, 14000)
        });
      }
    }
  }

  if (transcripts.length) {
    transcript = transcripts.join("\n").trim();
  }

  let lastUserText = cleanMsgs[cleanMsgs.length - 1].content || "";
  if (transcript) {
    if (isVoicePlaceholderText(lastUserText)) {
      lastUserText = transcript;
    } else {
      lastUserText = `${lastUserText}\n\n[Расшифровка голосового сообщения]:\n${transcript}`;
    }
  }

  for (const fx of fileExcerpts) {
    const probe = fx.text.slice(0, 80).trim();
    if (probe && lastUserText.includes(probe)) continue;
    const prefix = fx.kind === "video" ? "Видео" : "Файл";
    const block = `[${prefix}: ${fx.name}]\n${fx.text}`;
    const candidate = lastUserText ? `${lastUserText}\n\n${block}` : block;
    lastUserText = candidate.slice(0, 20000);
  }

  if (!lastUserText.trim()) {
    if (images.length > 0) {
      lastUserText = hasVideo
        ? "Проанализируй ключевые кадры прикреплённого видео и ответь по ним."
        : "Проанализируй прикреплённое изображение и помоги по нему.";
    } else if (audioErr) {
      throw audioErr;
    } else {
      throw new Error("Пустой запрос к ИИ-помощнику");
    }
  }

  const systemPrompt = buildAiSystemPrompt(ctx);
  const historyBeforeLast = cleanMsgs.slice(0, -1);
  const hasImages = images.length > 0;

  const textFallbackContent = hasImages
    ? `${lastUserText}\n\n[К сообщению прикреплено изображений: ${images.length}]`
    : lastUserText;
  const textOnlyMessages = [
    { role: "system", content: systemPrompt },
    ...historyBeforeLast,
    { role: "user", content: textFallbackContent }
  ];
  const visionMessages = hasImages
    ? [
        { role: "system", content: systemPrompt },
        ...historyBeforeLast,
        {
          role: "user",
          content: [
            { type: "text", text: lastUserText },
            ...images.map(url => ({ type: "image_url", image_url: { url } }))
          ]
        }
      ]
    : textOnlyMessages;

  const userKey = String(opts.apiKey || "").trim();
  const modelPref = String(opts.modelPref || "nemotron550").trim().toLowerCase();

  const nvKey = (userKey.startsWith("nvapi-") ? userKey : "") || (env && env.NVIDIA_API_KEY) || "";
  const orKey = (userKey.startsWith("sk-or-") ? userKey : "") || (!userKey.startsWith("nvapi-") && userKey.length > 20 ? userKey : "") || (env && env.OPENROUTER_API_KEY) || "";
  let lastErr = null;

  // 1) NVIDIA: Nemotron 3 Ultra (free) / Vision Nemotron 3.5 Super VL (OpenRouter / NVIDIA NIM)
  const wantNemotron = modelPref === "auto" || modelPref === "nemotron550";
  if (wantNemotron && orKey) {
    const orQueue = hasImages ? NEMOTRON_OR_VISION_MODELS : NEMOTRON_OR_MODELS;
    const orMsgs = hasImages ? visionMessages : textOnlyMessages;
    const orTimeout = hasImages ? 32000 : 26000;
    for (const model of orQueue) {
      try {
        const res = await callExternalOpenAi(
          "https://openrouter.ai/api/v1/chat/completions",
          orKey,
          model,
          orMsgs,
          { "HTTP-Referer": DEFAULT_PWA_URL, "X-Title": "Raspisanie CHKPZ" },
          orTimeout
        );
        return { ...res, transcript };
      } catch (e) {
        lastErr = e;
      }
    }
  }
  if (wantNemotron && nvKey && !hasImages) {
    for (const model of NEMOTRON_NV_MODELS) {
      try {
        const res = await callExternalOpenAi("https://integrate.api.nvidia.com/v1/chat/completions", nvKey, model, textOnlyMessages, {}, 26000);
        return { ...res, transcript };
      } catch (e) {
        lastErr = e;
      }
    }
  }

  // 2) Быстрый встроенный резерв Cloudflare Workers AI (с приоритетом Gemma 4 26B Vision при наличии фото/видео)
  if (!env || !env.AI) {
    throw new Error(String(lastErr && lastErr.message || "Binding AI не подключён в Cloudflare Worker"));
  }
  let cfQueue;
  if (hasImages) {
    cfQueue = [CF_VISION_MODEL, ...CF_AI_MODELS.filter(m => m !== CF_VISION_MODEL)];
  } else if (modelPref === "llama33") {
    cfQueue = ["@cf/meta/llama-3.3-70b-instruct-fp8-fast", ...CF_AI_MODELS.filter(m => !m.includes("llama-3.3"))];
  } else if (modelPref === "gemma4") {
    cfQueue = [CF_VISION_MODEL, ...CF_AI_MODELS.filter(m => m !== CF_VISION_MODEL)];
  } else {
    cfQueue = [...CF_AI_MODELS];
  }

  for (const model of cfQueue) {
    try {
      const useVision = hasImages && model === CF_VISION_MODEL;
      const msgsForModel = useVision ? visionMessages : textOnlyMessages;
      // Отключаем многоминутный hidden-thinking (причина Read timed out!) и ограничиваем ожидание
      const payload = (model.includes("qwen") || model.includes("gemma"))
        ? { messages: msgsForModel, max_tokens: 1200, chat_template_kwargs: { enable_thinking: false } }
        : { messages: msgsForModel, max_tokens: 1200 };
      const res = await withTimeout(env.AI.run(model, payload), useVision ? 26000 : 22000, model);
      const text = extractAiReply(res);
      if (text) {
        return {
          reply: text,
          model,
          modelLabel: AI_MODEL_LABELS[model] || model,
          transcript
        };
      }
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
    const out = await runWorkersAi(env, msgs, body.context || null, {
      apiKey: body.apiKey || "",
      modelPref: body.modelPref || "auto",
      attachments: Array.isArray(body.attachments) ? body.attachments : [],
      language: body.language || "ru"
    });
    return jsonResp({
      ok: true,
      reply: out.reply,
      model: out.model,
      modelLabel: out.modelLabel,
      transcript: out.transcript || ""
    }, 200, ch);
  } catch (e) {
    return jsonResp({ ok: false, error: String(e && e.message || e) }, 502, ch);
  }
}

async function handleAiTranscribe(request, env) {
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
  if (!body || typeof body.audioBase64 !== "string" || !body.audioBase64.trim()) {
    return jsonResp({ ok: false, error: "audioBase64 is required" }, 400, ch);
  }
  try {
    const transcript = await transcribeAudioWithWorkersAi(env, body.audioBase64, body.language || "ru");
    return jsonResp({ ok: true, transcript }, 200, ch);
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
        headers: { "User-Agent": "chkpz-worker/2.7.0" }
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
        aiMultimodal: true,
        aiTranscribe: Boolean(env && env.AI),
        nemotron550Ready: Boolean(env && (env.NVIDIA_API_KEY || env.OPENROUTER_API_KEY)),
        aiModels: [
          ...(env && env.NVIDIA_API_KEY ? NEMOTRON_NV_MODELS : []),
          ...(env && env.OPENROUTER_API_KEY ? NEMOTRON_OR_MODELS : []),
          ...CF_AI_MODELS
        ],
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

    if (url.pathname === "/ai/transcribe") {
      return handleAiTranscribe(request, env);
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
