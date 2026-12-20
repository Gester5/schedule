// Виджет «Расписание ЧКПЗ» для iPhone и iPad (Scriptable)
// Стиль: «Тёмная» OLED (#000000) / Графит / Светлая · живой таймер iOS · все группы колледжа ЮУрГУ · ЧКПЗ
//
// Установка на iPhone:
// 1. Скачайте бесплатное приложение Scriptable из App Store.
// 2. Создайте новый скрипт (+), вставьте этот код и назовите «Расписание ЧКПЗ».
// 3. Запустите один раз — откроется расписание, где можно выбрать группу, тему и посмотреть превью.
// 4. Добавьте виджет Scriptable на экран «Домой» (2×2, 4×2, 4×4, iPad 8×4) или экран блокировки
//    → удерживайте виджет → «Изменить виджет» → Script: «Расписание ЧКПЗ».
//    (В поле Parameter можно указать группу и опции, например: «182», «182 звонок», «285 завтра», «182 светлая».)

const DATA_MIRRORS = [
  "https://chkpz-schedule.netlify.app/schedule.json",
  "https://gester5.github.io/schedule/schedule.json",
  "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json",
  "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/schedule.json"
];
const VERSION_URLS = [
  "https://github.com/Gester5/schedule/releases/latest/download/version.json"
];
const SCRIPT_URLS = [
  "https://gester5.github.io/schedule/schedule-chkpz.js",
  "https://github.com/Gester5/schedule/releases/latest/download/schedule-chkpz.js",
  "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/ios/schedule-chkpz.js"
];
const PWA_URL = "https://gester5.github.io/schedule/";
const DEFAULT_GROUP = "182";
const SCRIPT_VERSION = "3.3.0";
const SCRIPT_CODE = 63;
const UPDATE_INTERVAL_MS = 12 * 60 * 60 * 1000;

function safeText(val, fallback = "—") {
  if (val === null || val === undefined) return fallback;
  const s = String(val).trim();
  if (!s || s.toLowerCase() === "null" || s.toLowerCase() === "undefined") return fallback;
  return s;
}

const ACCENTS = [
  { name: "Кобальт",  p: "#3B82F6", lt: "#93C5FD", ltxt: "#2563EB", onAcc: "#FFFFFF" },
  { name: "Изумруд",  p: "#10B981", lt: "#6EE7B7", ltxt: "#059669", onAcc: "#04120C" },
  { name: "Янтарь",   p: "#F59E0B", lt: "#FCD34D", ltxt: "#D97706", onAcc: "#140D02" },
  { name: "Коралл",   p: "#F43F5E", lt: "#FDA4AF", ltxt: "#E11D48", onAcc: "#FFFFFF" },
  { name: "Монохром", p: "#FFFFFF", lt: "#E4E4E7", ltxt: "#18181B", onAcc: "#000000" }
];

const BELL_PRESETS = [
  {
    name: "Обычные (Пн, Ср, Чт, Пт)",
    sub: "Пары по 45+45 мин, перерыв 5 мин",
    slots: [
      { n: 1, t: "8:30–9:15  |  9:20–10:05", brk: "Перемена 20 мин" },
      { n: 2, t: "10:25–11:10  |  11:15–12:00", brk: "Большая перемена 30 мин" },
      { n: 3, t: "12:30–13:15  |  13:20–14:05", brk: "Перемена 10 мин" },
      { n: 4, t: "14:15–15:00  |  15:05–15:50", brk: "Перемена 10 мин" },
      { n: 5, t: "16:00–16:45  |  16:50–17:35", brk: "Перемена 5 мин" },
      { n: 6, t: "17:40–18:25  |  18:30–19:15", brk: "" }
    ]
  },
  {
    name: "Вторник (сокращённые)",
    sub: "Пары по 60 мин, 0-я пара 8:30–10:05",
    slots: [
      { n: 0, t: "8:30–9:15  |  9:20–10:05", brk: "Перемена 10 мин" },
      { n: 1, t: "10:15–11:15", brk: "Перемена 10 мин" },
      { n: 2, t: "11:25–12:25", brk: "Большая перемена 40 мин" },
      { n: 3, t: "13:05–14:05", brk: "Перемена 10 мин" },
      { n: 4, t: "14:15–15:15", brk: "Перемена 10 мин" },
      { n: 5, t: "15:25–16:25", brk: "Перемена 10 мин" },
      { n: 6, t: "16:35–17:35", brk: "" }
    ]
  },
  {
    name: "Суббота",
    sub: "Сокращённые по 30+30 мин",
    slots: [
      { n: 1, t: "8:30–9:00  |  9:05–9:35", brk: "Перемена 5 мин" },
      { n: 2, t: "9:40–10:10  |  10:15–10:45", brk: "Большая перемена 40 мин" },
      { n: 3, t: "11:25–11:55  |  12:00–12:30", brk: "Перемена 5 мин" },
      { n: 4, t: "12:35–13:05  |  13:10–13:40", brk: "Перемена 5 мин" },
      { n: 5, t: "13:45–14:15  |  14:20–14:50", brk: "Перемена 5 мин" },
      { n: 6, t: "14:55–15:25  |  15:30–16:00", brk: "" }
    ]
  }
];

const MONTHS = [
  "января", "февраля", "марта", "апреля", "мая", "июня",
  "июля", "августа", "сентября", "октября", "ноября", "декабря"
];
const MONTHS_SHORT = ["янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"];
const WEEKDAYS = ["Воскресенье", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота"];
const WEEKDAYS_SHORT = ["Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"];

const fm = FileManager.local();
const CACHE_PATH = fm.joinPath(fm.documentsDirectory(), "schedule_chkpz_cache.json");
const CFG_PATH = fm.joinPath(fm.documentsDirectory(), "schedule_chkpz_cfg.json");

// ---------- конфигурация ----------
function loadCfg() {
  try {
    if (fm.fileExists(CFG_PATH)) {
      const cfg = JSON.parse(fm.readString(CFG_PATH));
      if (cfg && typeof cfg === "object") return cfg;
    }
  } catch (_) {}
  return {};
}

function saveCfg(patch) {
  try {
    const next = Object.assign(loadCfg(), patch);
    fm.writeString(CFG_PATH, JSON.stringify(next));
    return next;
  } catch (_) {
    return loadCfg();
  }
}

function loadSavedGroup() {
  const cfg = loadCfg();
  return cfg.group ? String(cfg.group) : DEFAULT_GROUP;
}

function getActiveDayOffset(cfg, todayIso) {
  if (!cfg || !cfg.dayOffset || cfg.dayOffsetDate !== todayIso) return 0;
  const n = Number(cfg.dayOffset);
  return Number.isFinite(n) ? Math.max(-7, Math.min(14, Math.trunc(n))) : 0;
}

function setActiveDayOffset(offset, todayIso) {
  const clamped = Math.max(-7, Math.min(14, Math.trunc(offset || 0)));
  return saveCfg({ dayOffset: clamped, dayOffsetDate: clamped === 0 ? "" : todayIso });
}

function parseWidgetParameter(raw) {
  const res = { group: "", dayOffset: null, themeOverride: null, compactOverride: null, bellMode: null };
  const txt = String(raw || "").trim();
  if (!txt) return res;
  const grpMatch = txt.match(/\b(\d{3}[а-яa-z]?)\b/i);
  if (grpMatch) res.group = grpMatch[1];
  const low = txt.toLowerCase();
  if (low.includes("послезавтра") || low.includes("+2")) res.dayOffset = 2;
  else if (low.includes("завтра") || low.includes("tomorrow") || low.includes("+1")) res.dayOffset = 1;
  else if (low.includes("вчера") || low.includes("-1")) res.dayOffset = -1;
  else if (low.includes("сегодня") || low.includes("today")) res.dayOffset = 0;

  if (low.includes("светл") || low.includes("light")) res.themeOverride = "light";
  else if (low.includes("графит") || low.includes("graphite")) res.themeOverride = "graphite";
  else if (low.includes("систем") || low.includes("auto") || low.includes("system")) res.themeOverride = "system";
  else if (low.includes("темн") || low.includes("тёмн") || low.includes("dark") || low.includes("oled")) res.themeOverride = "dark";

  if (low.includes("компакт") || low.includes("compact")) res.compactOverride = true;
  if (low.includes("звонок") || low.includes("bell") || low.includes("таймер") || low.includes("countdown")) res.bellMode = true;
  return res;
}

// ---------- палитра и шрифты ----------
function resolveThemeStyle(cfg, overrideMode) {
  const mode = overrideMode || cfg.themeMode || (cfg.light ? "light" : "dark");
  if (mode === "light") return { light: true, oled: false, mode };
  if (mode === "graphite") return { light: false, oled: false, mode };
  if (mode === "system") {
    let isDark = true;
    try { isDark = Device.isUsingDarkAppearance(); } catch (_) {}
    return { light: !isDark, oled: isDark, mode };
  }
  if (mode === "time") {
    const h = new Date().getHours();
    const isLight = h >= 7 && h < 20;
    return { light: isLight, oled: !isLight, mode };
  }
  return { light: false, oled: true, mode: "dark" };
}

function makePalette(cfg, overrideMode) {
  const { light, oled, mode } = resolveThemeStyle(cfg, overrideMode);
  const defaultAccIdx = oled ? 4 : 0;
  const rawIdx = cfg.accent !== undefined && cfg.accent !== null ? Number(cfg.accent) : defaultAccIdx;
  const idx = rawIdx === -1 ? -1 : Math.max(0, Math.min(ACCENTS.length - 1, Number.isFinite(rawIdx) ? rawIdx : defaultAccIdx));

  let a;
  if (idx === -1 && cfg.customHex && /^#[0-9A-Fa-f]{6}$/.test(cfg.customHex)) {
    a = { name: cfg.customHex, p: cfg.customHex, lt: cfg.customHex, ltxt: cfg.customHex, onAcc: "#FFFFFF" };
  } else {
    a = ACCENTS[idx < 0 ? defaultAccIdx : idx];
  }
  const accHex = light ? a.ltxt : a.p;
  const onAccHex = light ? "#FFFFFF" : (a.onAcc || "#000000");

  return {
    light, oled, mode, idx, spec: a,
    bgTop: new Color(light ? "#F5F5F4" : (oled ? "#000000" : "#0B0B0D")),
    bgBot: new Color(light ? "#ECECE9" : (oled ? "#050507" : "#121216")),
    card: new Color(light ? "#FFFFFF" : (oled ? "#0E0E11" : "#16161B"), light ? 0.96 : 0.94),
    cardNow: new Color(light ? "#FFFFFF" : (oled ? "#141418" : "#1D1D24"), 1),
    cardPast: new Color(light ? "#FFFFFF" : (oled ? "#09090B" : "#131317"), light ? 0.55 : 0.52),
    pill: new Color(light ? "#E7E7E4" : (oled ? "#16161B" : "#1E1E25"), 1),
    accent: new Color(accHex),
    accentRaw: new Color(a.p),
    accentLt: new Color(light ? a.ltxt : a.lt),
    accentBg: new Color(accHex, light ? 0.13 : (a.p === "#FFFFFF" ? 0.14 : 0.18)),
    onAccent: new Color(onAccHex),
    border: new Color(light ? "#18181B" : "#FFFFFF", light ? 0.09 : (oled ? 0.12 : 0.09)),
    borderNow: new Color(accHex, light ? 0.55 : 0.62),
    borderNext: new Color(light ? "#18181B" : "#FFFFFF", light ? 0.16 : 0.20),
    text: new Color(light ? "#111113" : "#F5F5F7"),
    text2: new Color(light ? "#3F3F46" : "#D4D4D8"),
    muted: new Color(light ? "#71717A" : "#8E8E98"),
    dim: new Color(light ? "#A1A1AA" : "#5F5F69"),
    faded: new Color(light ? "#D4D4D8" : "#383840"),
    track: new Color(light ? "#18181B" : "#FFFFFF", light ? 0.10 : 0.15),
    green: new Color(light ? "#059669" : "#34D399"),
    amber: new Color(light ? "#D97706" : "#FBBF24"),
    blue: new Color(light ? "#2563EB" : "#60A5FA")
  };
}

function monoFont(size, bold) {
  try {
    return bold ? Font.boldMonospacedSystemFont(size) : Font.regularMonospacedSystemFont(size);
  } catch (_) {
    return bold ? Font.boldSystemFont(size) : Font.mediumSystemFont(size);
  }
}

function makeScriptUrl(params) {
  try {
    // URLScheme.forRunningScript() на iOS возвращает "scriptable:///run?scriptName=...",
    // поэтому нужно добавлять "&", а не второй "?" — иначе кнопки в виджете не открывались!
    let base = "";
    try { base = URLScheme.forRunningScript() || ""; } catch (_) {}
    if (!base) {
      base = `scriptable:///run?scriptName=${encodeURIComponent(Script.name())}`;
    }
    if (!params) return base;
    const qs = Object.entries(params)
      .filter(([, v]) => v !== undefined && v !== null && v !== "")
      .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
      .join("&");
    if (!qs) return base;
    const sep = base.includes("?") ? "&" : "?";
    return `${base}${sep}${qs}`;
  } catch (_) {
    return PWA_URL;
  }
}

function openPwaUrl(group, sec) {
  let u = `${PWA_URL}?group=${encodeURIComponent(group)}`;
  if (sec !== undefined && sec !== null && sec !== "") u += `&sec=${encodeURIComponent(String(sec))}`;
  return u;
}

// ---------- сеть, кэш и автообновление ----------
function compareSemver(a, b) {
  const pa = String(a || "").replace(/^v/, "").split(".").map(n => parseInt(n, 10) || 0);
  const pb = String(b || "").replace(/^v/, "").split(".").map(n => parseInt(n, 10) || 0);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    const va = pa[i] || 0, vb = pb[i] || 0;
    if (va !== vb) return va - vb;
  }
  return 0;
}

function scriptFileManager() {
  try {
    const ic = FileManager.iCloud();
    if (ic.fileExists(module.filename)) return ic;
  } catch (_) {}
  return FileManager.local();
}

/** Автопроверка и обновление кода виджета (вызывается только в приложении, не тормозит WidgetKit). */
async function checkSelfUpdate(force) {
  try {
    const cfg = loadCfg();
    const now = Date.now();
    if (!force && cfg.updTs && now - cfg.updTs < UPDATE_INTERVAL_MS) {
      return { status: "skip" };
    }
    saveCfg({ updTs: now });

    let info = null;
    for (const url of VERSION_URLS) {
      try {
        const req = new Request(`${url}?t=${Math.floor(now / 60000)}`);
        req.timeoutInterval = 6;
        info = JSON.parse(await req.loadString());
        if (info && (info.versionCode || info.versionName)) break;
      } catch (_) {}
    }
    if (!info) return { status: "error" };

    const latest = String(info.versionName || "").replace(/^v/, "");
    const latestCode = Number(info.versionCode || 0);
    const hasNew = latestCode > 0 ? (latestCode > SCRIPT_CODE) : (latest && compareSemver(latest, SCRIPT_VERSION) > 0);
    if (!hasNew) return { status: "latest", version: SCRIPT_VERSION };

    let code = null;
    for (const url of SCRIPT_URLS) {
      try {
        const r = new Request(`${url}?t=${Math.floor(now / 60000)}`);
        r.timeoutInterval = 10;
        const txt = await r.loadString();
        if (txt && txt.includes("SCRIPT_VERSION") && txt.includes("Script.complete()")) {
          code = txt;
          break;
        }
      } catch (_) {}
    }
    if (!code) return { status: "error" };

    const sfm = scriptFileManager();
    sfm.writeString(module.filename, code);
    return { status: "updated", version: latest || String(latestCode) };
  } catch (_) {
    return { status: "error" };
  }
}

function readCachedSchedule() {
  try {
    if (fm.fileExists(CACHE_PATH)) {
      const json = JSON.parse(fm.readString(CACHE_PATH));
      let mtime = 0;
      try { mtime = fm.modificationDate(CACHE_PATH).getTime(); } catch (_) {}
      return { data: json, cachedAt: mtime };
    }
  } catch (_) {}
  return { data: null, cachedAt: 0 };
}

/** Быстрая загрузка schedule.json с жёстким бюджетом времени для виджета (никогда не вешает WidgetKit). */
async function fetchData(inWidget, forceNet) {
  const cached = readCachedSchedule();
  const startedAt = Date.now();
  const maxBudgetMs = inWidget ? 5500 : 12000;
  const perReqTimeout = inWidget ? 3.5 : 7;

  // В виджете, если свежий кэш (< 3 мин) и нет принудительного запроса, отдаём мгновенно без риска таймаута
  if (inWidget && !forceNet && cached.data && cached.cachedAt && (startedAt - cached.cachedAt) < 180000) {
    return { data: cached.data, offline: false, syncMs: cached.cachedAt };
  }

  const curUpd = String((cached.data && cached.data.updated) || "");
  let bestFallback = null;
  let bestFallbackRaw = "";
  let bestFallbackUpd = "";

  for (const url of DATA_MIRRORS) {
    if (Date.now() - startedAt > maxBudgetMs) break;
    try {
      const req = new Request(`${url}?t=${Math.floor(Date.now() / 15000)}`);
      req.timeoutInterval = perReqTimeout;
      const raw = await req.loadString();
      const json = JSON.parse(raw);
      if (json && (json.groups || json.days)) {
        const upd = String(json.updated || "");
        if (!bestFallback || upd > bestFallbackUpd) {
          bestFallback = json;
          bestFallbackRaw = raw;
          bestFallbackUpd = upd;
        }
        // Не даём устаревшему CDN-зеркалу откатить более свежее сохранённое расписание
        if (!curUpd || !upd || upd >= curUpd) {
          try { fm.writeString(CACHE_PATH, raw); } catch (_) {}
          return { data: json, offline: false, syncMs: Date.now() };
        }
      }
    } catch (_) {}
  }

  if (cached.data) {
    return { data: cached.data, offline: true, syncMs: cached.cachedAt };
  }
  if (bestFallback) {
    try { fm.writeString(CACHE_PATH, bestFallbackRaw); } catch (_) {}
    return { data: bestFallback, offline: false, syncMs: Date.now() };
  }
  return { data: null, offline: true, syncMs: 0 };
}

// ---------- математика времени и расписания ----------
function isoDate(d) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

function parseIso(s) {
  const [y, m, d] = String(s).split("-").map(Number);
  return new Date(y, (m || 1) - 1, d || 1);
}

function parseMin(s) {
  const p = String(s || "").trim().split(":");
  if (p.length !== 2) return null;
  const h = Number(p[0]), m = Number(p[1]);
  return Number.isFinite(h) && Number.isFinite(m) ? h * 60 + m : null;
}

function fmtMin(m) {
  if (m == null || !Number.isFinite(m)) return "";
  return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}`;
}

function fmtClock(ms) {
  if (!ms) return "";
  const d = new Date(ms);
  return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

function dateAtMin(baseDayDate, totalMin) {
  return new Date(
    baseDayDate.getFullYear(),
    baseDayDate.getMonth(),
    baseDayDate.getDate(),
    Math.floor(totalMin / 60),
    totalMin % 60,
    0,
    0
  );
}

function lessonHalves(l) {
  return (l.times || []).map(t => {
    const p = String(t).split(/[–—-]/);
    if (p.length !== 2) return null;
    const a = parseMin(p[0]), b = parseMin(p[1]);
    return (a != null && b != null) ? [a, b] : null;
  }).filter(Boolean);
}

function lessonRangeText(l, shortStartOnly) {
  const hs = lessonHalves(l);
  if (!hs.length) return "";
  const s = fmtMin(hs[0][0]);
  if (shortStartOnly) return s;
  const e = fmtMin(hs[hs.length - 1][1]);
  return `${s}–${e}`;
}

function pairsWord(n) {
  const m10 = n % 10, m100 = n % 100;
  if (m10 === 1 && m100 !== 11) return "пара";
  if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return "пары";
  return "пар";
}

function normKey(s) { return String(s || "").trim().replace(/\s+/g, " ").toLowerCase(); }
function normRoom(s) { return String(s || "").trim().replace(/\s+/g, "").toLowerCase(); }

function findJointGroups(data, dateIso, lesson, group) {
  const all = data && data.groups;
  if (!all || !lesson) return [];
  const tc = normKey(lesson.teacher);
  if (!tc) return [];
  const rm = normRoom(lesson.room);
  const peers = [];
  for (const [g2, days] of Object.entries(all)) {
    if (g2 === group) continue;
    const d2 = (days || []).find(x => x.date === dateIso);
    if (!d2 || !d2.lessons) continue;
    const hit = d2.lessons.find(l2 => {
      if (l2.n !== lesson.n) return false;
      if (normKey(l2.teacher) !== tc) return false;
      const rm2 = normRoom(l2.room);
      return !rm || !rm2 || rm2 === rm;
    });
    if (hit) peers.push(g2);
  }
  return [...new Set(peers)].sort();
}

function getGroupDays(data, group) {
  if (!data) return { days: [], missingGroup: false };
  if (data.groups && Object.prototype.hasOwnProperty.call(data.groups, group)) {
    return { days: (data.groups[group] || []).filter(d => d && d.date), missingGroup: false };
  }
  if (group === DEFAULT_GROUP && Array.isArray(data.days)) {
    return { days: data.days.filter(d => d && d.date), missingGroup: false };
  }
  return { days: [], missingGroup: Boolean(data.groups && Object.keys(data.groups).length) };
}

/** Выбирает отображаемый день (с учётом dayOffset), вычисляет живой статус, targetDate и refreshAfterDate. */
function resolveView(data, group, dayOffset, offline, syncMs) {
  const now = new Date();
  const todayIso = isoDate(now);
  const todayMidnight = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const nowMin = now.getHours() * 60 + now.getMinutes() + now.getSeconds() / 60;
  const { days: rawDays, missingGroup } = getGroupDays(data, group);

  const nonEmptyDays = [...rawDays]
    .filter(d => Array.isArray(d.lessons) && d.lessons.length > 0)
    .sort((a, b) => a.date.localeCompare(b.date));

  // Индекс «умного дня по умолчанию»: сегодня, если пары ещё не закончились; иначе ближайший будущий учебный день
  let defaultIdx = -1;
  for (let i = 0; i < nonEmptyDays.length; i++) {
    const d = nonEmptyDays[i];
    if (d.date < todayIso) continue;
    if (d.date === todayIso) {
      const ends = d.lessons.map(l => {
        const hs = lessonHalves(l);
        return hs.length ? hs[hs.length - 1][1] : null;
      }).filter(x => x != null);
      const dayEnd = ends.length ? Math.max(...ends) : null;
      if (dayEnd != null && nowMin >= dayEnd) continue;
    }
    defaultIdx = i;
    break;
  }
  if (defaultIdx < 0 && nonEmptyDays.length > 0) {
    // Если сегодня пары закончились, а завтра ещё не выложили — берём последний доступный день
    const todayIdx = nonEmptyDays.findIndex(d => d.date === todayIso);
    defaultIdx = todayIdx >= 0 ? todayIdx : nonEmptyDays.length - 1;
  }

  let shownIdx = defaultIdx;
  if (nonEmptyDays.length > 0 && dayOffset) {
    shownIdx = Math.max(0, Math.min(nonEmptyDays.length - 1, defaultIdx + dayOffset));
  }
  const shown = shownIdx >= 0 ? nonEmptyDays[shownIdx] : null;
  const canPrev = shownIdx > 0;
  const canNext = shownIdx >= 0 && shownIdx < nonEmptyDays.length - 1;
  const appliedOffset = shownIdx >= 0 && defaultIdx >= 0 ? (shownIdx - defaultIdx) : 0;

  if (!shown) {
    return {
      group,
      dateIso: todayIso,
      weekday: WEEKDAYS[now.getDay()],
      weekdayShort: WEEKDAYS_SHORT[now.getDay()],
      dateText: `${now.getDate()} ${MONTHS[now.getMonth()]}`,
      dateShort: `${now.getDate()} ${MONTHS_SHORT[now.getMonth()]}`,
      relative: "сегодня",
      isToday: true,
      lessons: [],
      states: [],
      status: null,
      focusIdx: -1,
      nextIdx: -1,
      pdf: "",
      offline,
      syncMs,
      canPrev: false,
      canNext: false,
      appliedOffset: 0,
      allDays: nonEmptyDays,
      shownIdx: -1,
      nextRefreshDate: new Date(Date.now() + 15 * 60 * 1000),
      message: missingGroup
        ? `Группа ${group} не найдена — нажмите для выбора`
        : (data ? "Ближайшего расписания пока нет" : "Нет сети — нажмите для обновления")
    };
  }

  const dt = parseIso(shown.date);
  const diffDays = Math.round((dt - todayMidnight) / 86400000);
  const isToday = diffDays === 0;
  const relative = diffDays === 0 ? "сегодня" : diffDays === 1 ? "завтра" : diffDays === 2 ? "послезавтра" : diffDays === -1 ? "вчера" : "";

  const lessons = [...shown.lessons]
    .sort((a, b) => a.n - b.n)
    .map(l => Object.assign({}, l, {
      jointGroups: findJointGroups(data, shown.date, l, group),
      halves: lessonHalves(l),
      rangeText: lessonRangeText(l, false),
      startText: lessonRangeText(l, true)
    }));

  let states = lessons.map(() => "LATER");
  if (isToday) {
    states = lessons.map(l => {
      if (!l.halves.length) return "LATER";
      const s = l.halves[0][0], e = l.halves[l.halves.length - 1][1];
      if (nowMin >= e) return "PAST";
      if (nowMin >= s) return "NOW";
      return "LATER";
    });
    if (!states.includes("NOW")) {
      const ni = states.indexOf("LATER");
      if (ni >= 0) states[ni] = "NEXT";
    }
  } else if (diffDays < 0) {
    states = lessons.map(() => "PAST");
  }

  let status = null;
  let nextTransitionMin = null;
  const count = lessons.length;

  if (isToday) {
    const ci = states.indexOf("NOW");
    if (ci >= 0) {
      const l = lessons[ci];
      const hs = l.halves;
      const hi = hs.findIndex(([a, b]) => nowMin >= a && nowMin < b);
      if (hi >= 0) {
        const [a, b] = hs[hi];
        const part = hs.length > 1 ? ` (${hi + 1}-я пол.)` : "";
        const total = Math.max(1, b - a);
        const ratio = Math.max(0, Math.min(1, (nowMin - a) / total));
        nextTransitionMin = b;
        status = {
          kind: "NOW",
          icon: "bolt.fill",
          label: `Идёт ${l.n}-я пара${part}`,
          shortLabel: `${l.n}-я`,
          endLabel: `до ${fmtMin(b)}`,
          progress: ratio,
          targetDate: dateAtMin(dt, b),
          useTimer: true,
          doneMin: Math.max(0, Math.floor(nowMin - a)),
          totalMin: total
        };
      } else {
        const prevEnd = [...hs].reverse().find(([, b]) => b <= nowMin)?.[1] ?? hs[0][0];
        const nextStart = hs.find(([a]) => a > nowMin)?.[0] ?? hs[hs.length - 1][1];
        const total = Math.max(1, nextStart - prevEnd);
        const ratio = Math.max(0, Math.min(1, (nowMin - prevEnd) / total));
        nextTransitionMin = nextStart;
        status = {
          kind: "BREAK",
          icon: "cup.and.saucer.fill",
          label: `Перерыв (${l.n}-я пара)`,
          shortLabel: "Пер.",
          endLabel: `с ${fmtMin(nextStart)}`,
          progress: ratio,
          targetDate: dateAtMin(dt, nextStart),
          useTimer: true,
          doneMin: Math.max(0, Math.floor(nowMin - prevEnd)),
          totalMin: total
        };
      }
    } else {
      const ni = states.indexOf("NEXT");
      if (ni >= 0) {
        const l = lessons[ni];
        const s = l.halves.length ? l.halves[0][0] : null;
        if (!states.includes("PAST")) {
          const minsUntil = s != null ? Math.max(0, s - nowMin) : 999;
          nextTransitionMin = s;
          status = {
            kind: "BEFORE",
            icon: "clock.fill",
            label: s != null ? `Начало в ${fmtMin(s)}` : `${count} ${pairsWord(count)}`,
            shortLabel: s != null ? `в ${fmtMin(s)}` : `${count} ${pairsWord(count)}`,
            endLabel: `${count} ${pairsWord(count)}`,
            progress: -1,
            targetDate: s != null ? dateAtMin(dt, s) : null,
            useTimer: minsUntil <= 60,
            useRelative: minsUntil > 60 && minsUntil <= 720
          };
        } else {
          const prevEnds = lessons.slice(0, ni).map(x => x.halves.length ? x.halves[x.halves.length - 1][1] : null).filter(x => x != null);
          const pe = prevEnds.length ? Math.max(...prevEnds) : null;
          const total = (pe != null && s != null && s > pe) ? (s - pe) : 0;
          const ratio = total > 0 ? Math.max(0, Math.min(1, (nowMin - pe) / total)) : -1;
          nextTransitionMin = s;
          status = {
            kind: "RECESS",
            icon: "cup.and.saucer.fill",
            label: `Перемена, ${l.n}-я в ${fmtMin(s)}`,
            shortLabel: "Пер.",
            endLabel: s != null ? `в ${fmtMin(s)}` : "",
            progress: ratio,
            targetDate: s != null ? dateAtMin(dt, s) : null,
            useTimer: true,
            doneMin: pe != null ? Math.max(0, Math.floor(nowMin - pe)) : 0,
            totalMin: total
          };
        }
      } else {
        status = {
          kind: "DONE",
          icon: "checkmark.circle.fill",
          label: "Пары на сегодня закончились",
          shortLabel: "Готово",
          endLabel: "",
          progress: -1,
          targetDate: null,
          useTimer: false
        };
      }
    }
  }

  // Точное время следующего обновления виджета (по звонку или максимум через 15 минут)
  let nextRefreshMs = Date.now() + 15 * 60 * 1000;
  if (nextTransitionMin != null) {
    const transMs = dateAtMin(dt, nextTransitionMin).getTime() + 5000;
    if (transMs > Date.now() + 30000) {
      nextRefreshMs = Math.min(nextRefreshMs, transMs);
    }
  } else if (status && (status.kind === "NOW" || status.kind === "BREAK" || status.kind === "RECESS")) {
    nextRefreshMs = Date.now() + 5 * 60 * 1000;
  }

  let focusIdx = states.findIndex(s => s === "NOW" || s === "NEXT");
  if (focusIdx < 0) focusIdx = 0;
  const nextIdx = (focusIdx + 1 < lessons.length) ? focusIdx + 1 : -1;

  return {
    group,
    dateIso: shown.date,
    weekday: WEEKDAYS[dt.getDay()],
    weekdayShort: WEEKDAYS_SHORT[dt.getDay()],
    dateText: `${dt.getDate()} ${MONTHS[dt.getMonth()]}`,
    dateShort: `${dt.getDate()} ${MONTHS_SHORT[dt.getMonth()]}`,
    relative,
    isToday,
    lessons,
    states,
    status,
    focusIdx,
    nextIdx,
    pdf: shown.pdf || "",
    offline,
    syncMs,
    canPrev,
    canNext,
    appliedOffset,
    allDays: nonEmptyDays,
    shownIdx,
    nextRefreshDate: new Date(nextRefreshMs),
    message: null
  };
}

// ---------- графика и элементы виджета ----------
function addSymbol(stack, name, size, color) {
  try {
    const sym = SFSymbol.named(name);
    if (!sym) return null;
    sym.applyFont(Font.semiboldSystemFont(size));
    const img = stack.addImage(sym.image);
    img.imageSize = new Size(size, size);
    img.tintColor = color;
    return img;
  } catch (_) {
    return null;
  }
}

function drawProgressBar(ratio, width, height, pal) {
  const w = Math.max(48, Math.round(width));
  const h = Math.max(3, Math.round(height));
  const dc = new DrawContext();
  dc.size = new Size(w, h);
  dc.opaque = false;
  dc.respectScreenScale = true;
  const r = h / 2;

  const bg = new Path();
  bg.addRoundedRect(new Rect(0, 0, w, h), r, r);
  dc.addPath(bg);
  dc.setFillColor(pal.track);
  dc.fillPath();

  const clamped = Math.max(0, Math.min(1, ratio));
  if (clamped > 0.005) {
    const fw = Math.max(h, Math.round(w * clamped));
    const fg = new Path();
    fg.addRoundedRect(new Rect(0, 0, fw, h), r, r);
    dc.addPath(fg);
    dc.setFillColor(pal.accent);
    dc.fillPath();
  }
  return dc.getImage();
}

function drawCircularGauge(ratio, mainText, subText) {
  const size = 60;
  const dc = new DrawContext();
  dc.size = new Size(size, size);
  dc.opaque = false;
  dc.respectScreenScale = true;

  const cx = size / 2, cy = size / 2, rad = 25, sw = 4.2;
  const track = new Path();
  track.addEllipse(new Rect(cx - rad, cy - rad, rad * 2, rad * 2));
  dc.addPath(track);
  dc.setStrokeColor(new Color("#FFFFFF", 0.24));
  dc.setLineWidth(sw);
  dc.strokePath();

  if (ratio > 0) {
    const steps = Math.max(8, Math.round(48 * Math.min(1, ratio)));
    const arc = new Path();
    const startA = -Math.PI / 2;
    const endA = startA + Math.PI * 2 * Math.min(1, ratio);
    for (let i = 0; i <= steps; i++) {
      const a = startA + (endA - startA) * (i / steps);
      const px = cx + Math.cos(a) * rad;
      const py = cy + Math.sin(a) * rad;
      if (i === 0) arc.move(new Point(px, py));
      else arc.addLine(new Point(px, py));
    }
    dc.addPath(arc);
    dc.setStrokeColor(Color.white());
    dc.setLineWidth(sw);
    dc.strokePath();
  }

  dc.setTextColor(Color.white());
  dc.setTextAlignedCenter();
  dc.setFont(Font.boldSystemFont(subText ? 18 : 20));
  dc.drawTextInRect(String(mainText || "—"), new Rect(4, subText ? 11 : 18, size - 8, 24));
  if (subText) {
    dc.setFont(Font.semiboldSystemFont(9.5));
    dc.setTextColor(new Color("#FFFFFF", 0.78));
    dc.drawTextInRect(String(subText), new Rect(4, 34, size - 8, 14));
  }
  return dc.getImage();
}

function safeBarWidth(family) {
  // Калибровано по официальным размерам Apple HIG WidgetKit минус внутренние отступы виджета
  let sw = 390;
  try { sw = Math.min(Device.screenSize().width, Device.screenSize().height) || 390; } catch (_) {}
  if (family === "small") return sw <= 375 ? 116 : sw >= 428 ? 140 : 128;
  if (family === "extraLarge") return 300;
  return sw <= 375 ? 276 : sw >= 428 ? 328 : 302;
}

function addLiveCountdown(stack, status, size, color, bold, fixedWidth) {
  if (!status || !status.targetDate) return null;
  const host = fixedWidth ? stack.addStack() : stack;
  if (fixedWidth) {
    host.layoutHorizontally();
    host.centerAlignContent();
    host.size = new Size(fixedWidth, size + 5);
  }
  const dt = host.addDate(status.targetDate);
  if (status.useTimer) dt.applyTimerStyle();
  else if (status.useRelative) dt.applyRelativeStyle();
  else dt.applyTimeStyle();
  dt.font = monoFont(size, bold);
  dt.textColor = color;
  dt.lineLimit = 1;
  dt.minimumScaleFactor = 0.72;
  dt.rightAlignText();
  return dt;
}

function addActionPill(row, label, symbolName, url, pal, highlighted) {
  const p = row.addStack();
  p.layoutHorizontally();
  p.centerAlignContent();
  p.backgroundColor = highlighted ? pal.accentBg : pal.pill;
  p.borderColor = highlighted ? pal.borderNow : pal.border;
  p.borderWidth = 1;
  p.cornerRadius = 7;
  p.setPadding(4, 8, 4, 8);
  if (url) p.url = url;
  if (symbolName) {
    addSymbol(p, symbolName, 9.5, highlighted ? pal.accent : pal.text2);
    if (label) p.addSpacer(3.5);
  }
  if (label) {
    const t = p.addText(label);
    t.font = Font.semiboldSystemFont(10);
    t.textColor = highlighted ? pal.accent : pal.text2;
    t.lineLimit = 1;
  }
  return p;
}

function addNavArrow(row, symbolName, enabled, action, group, pal) {
  const p = row.addStack();
  p.layoutHorizontally();
  p.centerAlignContent();
  p.size = new Size(28, 24);
  p.backgroundColor = pal.pill;
  p.borderColor = enabled ? pal.borderNext : pal.border;
  p.borderWidth = 1;
  p.cornerRadius = 7;
  p.addSpacer();
  addSymbol(p, symbolName, 10, enabled ? pal.text : pal.faded);
  p.addSpacer();
  if (enabled) p.url = makeScriptUrl({ action, group });
  return p;
}

function addLessonRow(container, l, st, pal, opts) {
  const isNow = st === "NOW";
  const isNext = st === "NEXT";
  const isPast = st === "PAST";
  const dense = Boolean(opts.dense);
  const showTeacher = Boolean(opts.showTeacher);

  const row = container.addStack();
  row.layoutHorizontally();
  row.centerAlignContent();
  row.backgroundColor = isNow ? pal.cardNow : (isPast ? pal.cardPast : pal.card);
  row.borderColor = isNow ? pal.borderNow : (isNext ? pal.borderNext : pal.border);
  row.borderWidth = isNow ? 1.2 : 0.8;
  row.cornerRadius = dense ? 9 : 11;
  row.setPadding(dense ? (opts.ultraTight ? 3 : 4) : 6, dense ? 7 : 8, dense ? (opts.ultraTight ? 3 : 4) : 6, dense ? 7 : 8);
  row.size = new Size(0, dense ? (opts.ultraTight ? 23 : 26) : (opts.compactLarge ? 36 : 42));

  // Цветная вертикальная полоска статуса слева
  const stripe = row.addStack();
  stripe.size = new Size(3, dense ? 14 : (opts.compactLarge ? 22 : 26));
  stripe.cornerRadius = 1.5;
  stripe.backgroundColor = isNow ? pal.accent : (isNext ? pal.accentLt : (isPast ? pal.faded : pal.borderNext));

  row.addSpacer(6);

  // Компактная 1-строчная карточка с ФИКСИРОВАННОЙ колонкой времени (все названия выровнены в одну вертикаль)
  if (dense) {
    const timeCol = row.addStack();
    timeCol.layoutHorizontally();
    timeCol.centerAlignContent();
    timeCol.size = new Size(34, 15);
    const numT = timeCol.addText(l.startText || `${l.n}`);
    numT.font = monoFont(9.5, isNow);
    numT.textColor = isNow ? pal.accent : (isPast ? pal.dim : pal.muted);
    numT.lineLimit = 1;
    numT.minimumScaleFactor = 0.85;
    timeCol.addSpacer();

    row.addSpacer(5);

    const subjT = row.addText(`${l.n}. ${l.subject}`);
    subjT.font = Font.semiboldSystemFont(11.5);
    subjT.textColor = isPast ? pal.dim : pal.text;
    subjT.lineLimit = 1;
    subjT.minimumScaleFactor = 0.82;

    row.addSpacer();

    if (l.room) {
      row.addSpacer(5);
      const rmBox = row.addStack();
      rmBox.layoutHorizontally();
      rmBox.centerAlignContent();
      rmBox.backgroundColor = isNow ? pal.accentBg : pal.pill;
      rmBox.cornerRadius = 5;
      rmBox.setPadding(2, 5.5, 2, 5.5);
      const rmT = rmBox.addText(l.room);
      rmT.font = monoFont(9.5, true);
      rmT.textColor = isNow ? pal.accent : (isPast ? pal.dim : pal.text2);
      rmT.lineLimit = 1;
    }
    return row;
  }

  // Двухстрочная карточка (4×2 с 1–2 парами или 4×4)
  const bSize = opts.compactLarge ? 21 : 24;
  const numBox = row.addStack();
  numBox.layoutHorizontally();
  numBox.centerAlignContent();
  numBox.size = new Size(bSize, bSize);
  numBox.backgroundColor = isNow ? pal.accent : pal.pill;
  numBox.cornerRadius = 6.5;
  numBox.addSpacer();
  const nT = numBox.addText(String(l.n));
  nT.font = Font.boldSystemFont(opts.compactLarge ? 10.5 : 11.5);
  nT.textColor = isNow ? pal.onAccent : (isPast ? pal.dim : pal.text);
  nT.lineLimit = 1;
  numBox.addSpacer();

  row.addSpacer(7);

  const mid = row.addStack();
  mid.layoutVertically();

  const topLine = mid.addStack();
  topLine.layoutHorizontally();
  topLine.centerAlignContent();
  const subjT = topLine.addText(l.subject);
  subjT.font = Font.semiboldSystemFont(opts.compactLarge ? 11.5 : 12);
  subjT.textColor = isPast ? pal.dim : pal.text;
  subjT.lineLimit = 1;
  subjT.minimumScaleFactor = 0.8;
  topLine.addSpacer();

  if (l.room) {
    topLine.addSpacer(6);
    const rmBox = topLine.addStack();
    rmBox.layoutHorizontally();
    rmBox.centerAlignContent();
    rmBox.backgroundColor = isNow ? pal.accentBg : pal.pill;
    rmBox.cornerRadius = 5;
    rmBox.setPadding(2, 5.5, 2, 5.5);
    const rmT = rmBox.addText(l.room);
    rmT.font = monoFont(9.5, true);
    rmT.textColor = isNow ? pal.accent : (isPast ? pal.dim : pal.text2);
    rmT.lineLimit = 1;
  }

  mid.addSpacer(opts.compactLarge ? 1.5 : 2.5);

  const botLine = mid.addStack();
  botLine.layoutHorizontally();
  botLine.centerAlignContent();
  if (l.rangeText) {
    const tT = botLine.addText(l.rangeText);
    tT.font = monoFont(9.5, isNow);
    tT.textColor = isNow ? pal.accentLt : (isPast ? pal.faded : pal.muted);
    tT.lineLimit = 1;
  }
  const hasJoint = l.jointGroups && l.jointGroups.length > 0;
  const rightMeta = hasJoint ? `совм. ${l.jointGroups.join(", ")}` : (showTeacher && l.teacher ? l.teacher : "");
  botLine.addSpacer();
  if (rightMeta) {
    botLine.addSpacer(6);
    const mT = botLine.addText(rightMeta);
    mT.font = hasJoint ? Font.semiboldSystemFont(9.5) : Font.systemFont(9.5);
    mT.textColor = isPast ? pal.faded : (hasJoint ? pal.accent : pal.dim);
    mT.lineLimit = 1;
    mT.minimumScaleFactor = 0.8;
  }
  return row;
}

// ---------- экраны блокировки (Lock Screen) ----------
function buildLockRectangular(v) {
  const w = new ListWidget();
  w.url = openPwaUrl(v.group);
  w.refreshAfterDate = v.nextRefreshDate;

  const hRow = w.addStack();
  hRow.layoutHorizontally();
  hRow.centerAlignContent();
  const hTxt = hRow.addText(`${v.weekdayShort} ${v.dateShort}  ${v.group}`);
  hTxt.font = Font.boldSystemFont(11);
  hTxt.textOpacity = 0.85;
  hTxt.lineLimit = 1;
  if (v.status && v.status.targetDate && (v.status.useTimer || v.status.useRelative)) {
    hRow.addSpacer();
    addLiveCountdown(hRow, v.status, 11, Color.white(), true, v.status.useTimer ? 42 : 56);
  }

  if (!v.lessons.length) {
    w.addSpacer(2);
    const t = w.addText(v.message || "Пар нет");
    t.font = Font.mediumSystemFont(12);
    return w;
  }

  const l = v.lessons[v.focusIdx] || v.lessons[0];
  w.addSpacer(1);
  const s1 = w.addText(`${l.n}. ${l.subject}`);
  s1.font = Font.boldSystemFont(13);
  s1.lineLimit = 1;
  s1.minimumScaleFactor = 0.82;

  w.addSpacer(1);
  const parts = [];
  if (l.rangeText) parts.push(l.rangeText);
  if (l.room) parts.push(`каб. ${l.room}`);
  if (l.jointGroups && l.jointGroups.length) parts.push(`совм. ${l.jointGroups.join(",")}`);
  else if (v.nextIdx >= 0 && v.lessons[v.nextIdx]) parts.push(`далее ${v.lessons[v.nextIdx].n}. ${v.lessons[v.nextIdx].subject}`);
  const s2 = w.addText(parts.join("  "));
  s2.font = Font.systemFont(10.5);
  s2.textOpacity = 0.8;
  s2.lineLimit = 1;
  s2.minimumScaleFactor = 0.82;
  return w;
}

function buildLockInline(v) {
  const w = new ListWidget();
  w.url = openPwaUrl(v.group);
  w.refreshAfterDate = v.nextRefreshDate;
  if (!v.lessons.length) {
    w.addText(`${v.group}: пар нет`);
    return w;
  }
  const l = v.lessons[v.focusIdx] || v.lessons[0];
  const rm = l.room ? ` (${l.room})` : "";
  const end = l.halves.length ? fmtMin(l.halves[l.halves.length - 1][1]) : "";
  const prefix = v.isToday ? `${l.n}. ` : `${v.weekdayShort}: ${l.n}. `;
  w.addText(`${prefix}${l.subject}${rm}${v.isToday && end ? " до " + end : ""}`);
  return w;
}

function buildLockCircular(v) {
  const w = new ListWidget();
  w.url = openPwaUrl(v.group);
  w.refreshAfterDate = v.nextRefreshDate;
  const l = v.lessons.length ? (v.lessons[v.focusIdx] || v.lessons[0]) : null;
  const ratio = (v.status && v.status.progress >= 0) ? v.status.progress : (l ? 0.01 : 0);
  const img = w.addImage(drawCircularGauge(ratio, l ? String(l.n) : "—", l ? (l.room || v.group) : v.group));
  img.centerAlignImage();
  return w;
}

// ---------- сборка виджетов главного экрана ----------
function applyBackground(w, pal) {
  if (pal.oled) {
    w.backgroundColor = pal.bgTop;
  } else {
    const grad = new LinearGradient();
    grad.colors = [pal.bgTop, pal.bgBot];
    grad.locations = [0, 1];
    grad.startPoint = new Point(0, 0);
    grad.endPoint = new Point(0.4, 1);
    w.backgroundGradient = grad;
  }
}

function buildSmallWidget(v, pal, tapUrl) {
  const w = new ListWidget();
  w.url = tapUrl;
  w.refreshAfterDate = v.nextRefreshDate;
  applyBackground(w, pal);
  w.setPadding(12, 12, 12, 12);

  // Шапка: дата слева, группа справа
  const head = w.addStack();
  head.layoutHorizontally();
  head.centerAlignContent();
  const dT = head.addText(`${v.weekdayShort}, ${v.dateShort}`);
  dT.font = Font.boldSystemFont(12);
  dT.textColor = pal.text;
  dT.lineLimit = 1;
  dT.minimumScaleFactor = 0.8;
  head.addSpacer();

  const gBox = head.addStack();
  gBox.backgroundColor = pal.accentBg;
  gBox.cornerRadius = 5;
  gBox.setPadding(1.5, 5, 1.5, 5);
  const gT = gBox.addText(v.group);
  gT.font = monoFont(9.5, true);
  gT.textColor = pal.accent;
  gT.lineLimit = 1;

  w.addSpacer(6);

  if (!v.lessons.length) {
    w.addSpacer();
    const mt = w.addText(safeText(v.message, "Пар нет"));
    mt.font = Font.mediumSystemFont(12);
    mt.textColor = pal.muted;
    mt.lineLimit = 3;
    w.addSpacer();
    return w;
  }

  const l = v.lessons[v.focusIdx] || v.lessons[0];
  const st = v.states[v.focusIdx] || "LATER";
  const isNow = st === "NOW";
  const hasTimer = Boolean(v.status && v.status.targetDate && (v.status.useTimer || v.status.useRelative));

  // Статус + живой таймер (если сегодня активна пара/перемена/скоро начало)
  if (v.isToday && v.status && v.status.kind !== "DONE") {
    const stRow = w.addStack();
    stRow.layoutHorizontally();
    stRow.centerAlignContent();
    addSymbol(stRow, v.status.icon, 9.5, pal.accent);
    stRow.addSpacer(4);
    const sLbl = stRow.addText(v.status.shortLabel);
    sLbl.font = Font.semiboldSystemFont(10);
    sLbl.textColor = pal.accent;
    sLbl.lineLimit = 1;
    if (hasTimer) {
      stRow.addSpacer();
      addLiveCountdown(stRow, v.status, 10.5, pal.text, true, v.status.useTimer ? 40 : 54);
    }
    w.addSpacer(5);
  } else if (v.relative) {
    const rT = w.addText(`${v.relative}  ${v.lessons.length} ${pairsWord(v.lessons.length)}`);
    rT.font = Font.mediumSystemFont(10);
    rT.textColor = pal.muted;
    rT.lineLimit = 1;
    w.addSpacer(5);
  }

  // Главная карточка текущей/следующей пары
  const card = w.addStack();
  card.layoutHorizontally();
  card.centerAlignContent();
  card.backgroundColor = isNow ? pal.cardNow : pal.card;
  card.borderColor = isNow ? pal.borderNow : pal.border;
  card.borderWidth = isNow ? 1.2 : 0.8;
  card.cornerRadius = 10;
  card.setPadding(7, 8, 7, 8);

  const stripe = card.addStack();
  stripe.size = new Size(3, 38);
  stripe.cornerRadius = 1.5;
  stripe.backgroundColor = isNow ? pal.accent : pal.borderNext;
  card.addSpacer(7);

  const col = card.addStack();
  col.layoutVertically();
  const subj = col.addText(`${l.n}. ${l.subject}`);
  subj.font = Font.semiboldSystemFont(12);
  subj.textColor = pal.text;
  subj.lineLimit = 2;
  subj.minimumScaleFactor = 0.82;

  col.addSpacer(3);
  const metaRow = col.addStack();
  metaRow.layoutHorizontally();
  metaRow.centerAlignContent();
  const tmT = metaRow.addText(l.rangeText || "—");
  tmT.font = monoFont(9.5, isNow);
  tmT.textColor = isNow ? pal.accentLt : pal.muted;
  tmT.lineLimit = 1;
  metaRow.addSpacer();
  if (l.room) {
    const rmT = metaRow.addText(l.room);
    rmT.font = monoFont(9.5, true);
    rmT.textColor = pal.text2;
    rmT.lineLimit = 1;
  }

  // Живой прогресс-бар или следующая пара снизу
  if (v.status && v.status.progress >= 0) {
    w.addSpacer(6);
    const bw = safeBarWidth("small");
    const barImg = w.addImage(drawProgressBar(v.status.progress, bw, 3.5, pal));
    barImg.imageSize = new Size(bw, 3.5);
  }
  w.addSpacer();

  if (v.nextIdx >= 0 && v.lessons[v.nextIdx]) {
    const nl = v.lessons[v.nextIdx];
    const foot = w.addText(`Далее: ${nl.n}. ${nl.subject}${nl.room ? " (" + nl.room + ")" : ""}`);
    foot.font = Font.mediumSystemFont(9.5);
    foot.textColor = pal.muted;
    foot.lineLimit = 1;
    foot.minimumScaleFactor = 0.82;
  } else {
    const foot = w.addText(`${v.lessons.length} ${pairsWord(v.lessons.length)} за день`);
    foot.font = Font.mediumSystemFont(9.5);
    foot.textColor = pal.dim;
    foot.lineLimit = 1;
  }
  return w;
}

function buildMediumWidget(v, pal, cfg, tapUrl, forceCompact) {
  const w = new ListWidget();
  w.url = tapUrl;
  w.refreshAfterDate = v.nextRefreshDate;
  applyBackground(w, pal);
  w.setPadding(10, 12, 10, 12);

  const activeProg = Boolean(v.status && v.status.progress >= 0);
  const hasTimer = Boolean(v.status && v.status.targetDate && (v.status.useTimer || v.status.useRelative));

  // 1. Компактная интерактивная шапка
  const head = w.addStack();
  head.layoutHorizontally();
  head.centerAlignContent();

  const titleTxt = head.addText(`${v.weekdayShort}, ${v.dateShort}`);
  titleTxt.font = Font.boldSystemFont(13.5);
  titleTxt.textColor = pal.text;
  titleTxt.lineLimit = 1;
  titleTxt.minimumScaleFactor = 0.75;

  head.addSpacer(6);
  addActionPill(head, v.group, null, makeScriptUrl({ action: "group", group: v.group }), pal, true);

  if (v.relative && !hasTimer) {
    head.addSpacer(5);
    const relT = head.addText(v.relative);
    relT.font = Font.mediumSystemFont(10.5);
    relT.textColor = pal.muted;
    relT.lineLimit = 1;
    relT.minimumScaleFactor = 0.8;
  }

  head.addSpacer();

  // Справа: живой таймер (фиксированный компактный блок, чтобы WidgetDate не распирал кнопки ‹ ›)
  if (hasTimer) {
    const livePill = head.addStack();
    livePill.layoutHorizontally();
    livePill.centerAlignContent();
    livePill.backgroundColor = pal.accentBg;
    livePill.borderColor = pal.borderNow;
    livePill.borderWidth = 0.8;
    livePill.cornerRadius = 6;
    livePill.setPadding(2.5, 5.5, 2.5, 5.5);
    addSymbol(livePill, v.status.icon, 8.5, pal.accent);
    livePill.addSpacer(3);
    addLiveCountdown(livePill, v.status, 10, pal.text, true, v.status.useTimer ? 36 : 50);
    head.addSpacer(5);
  }

  addNavArrow(head, "chevron.left", v.canPrev, "prev", v.group, pal);
  head.addSpacer(4);
  addNavArrow(head, "chevron.right", v.canNext, "next", v.group, pal);

  // Тонкий живой прогресс-бар без громоздкой коробки
  if (activeProg) {
    w.addSpacer(5);
    const bw = safeBarWidth("medium");
    const barImg = w.addImage(drawProgressBar(v.status.progress, bw, 3, pal));
    barImg.imageSize = new Size(bw, 3);
    barImg.centerAlignImage();
  }

  w.addSpacer(6);

  if (!v.lessons.length) {
    w.addSpacer();
    const em = w.addStack();
    em.layoutHorizontally();
    em.centerAlignContent();
    em.addSpacer();
    addSymbol(em, "calendar.badge.clock", 14, pal.accent);
    em.addSpacer(6);
    const mt = em.addText(v.message || "Пар нет");
    mt.font = Font.mediumSystemFont(12);
    mt.textColor = pal.muted;
    em.addSpacer();
    w.addSpacer();
    return w;
  }

  // Строгий бюджет высоты 4×2 (155pt): 2 просторные карточки при 1–2 парах, 3 ровные компактные строки при 3+ парах (без обрезки!)
  const useDense = Boolean(forceCompact || cfg.compact || v.lessons.length >= 3);
  const maxItems = useDense ? 3 : 2;
  let startIdx = 0;
  if (v.lessons.length > maxItems) {
    const firstActive = v.states.findIndex(s => s !== "PAST");
    if (firstActive > 0) startIdx = Math.min(firstActive, v.lessons.length - maxItems);
  }
  const slice = v.lessons.slice(startIdx, startIdx + maxItems);

  const hasFooter = (v.lessons.length - (startIdx + slice.length)) > 0 || v.appliedOffset !== 0;
  const ultraTight = useDense && hasFooter && slice.length >= 3;
  slice.forEach((l, i) => {
    const idx = startIdx + i;
    addLessonRow(w, l, v.states[idx] || "LATER", pal, {
      dense: useDense,
      ultraTight,
      showTeacher: !useDense
    });
    if (i < slice.length - 1) w.addSpacer(ultraTight ? 3 : (useDense ? 4 : 5));
  });

  w.addSpacer();

  const hiddenCount = v.lessons.length - (startIdx + slice.length);
  if (hiddenCount > 0 || v.appliedOffset !== 0) {
    const foot = w.addStack();
    foot.layoutHorizontally();
    foot.centerAlignContent();
    if (hiddenCount > 0) {
      const moreT = foot.addText(`Ещё ${hiddenCount} ${pairsWord(hiddenCount)}`);
      moreT.font = Font.mediumSystemFont(9.5);
      moreT.textColor = pal.dim;
      moreT.lineLimit = 1;
    }
    foot.addSpacer();
    if (v.appliedOffset !== 0) {
      addActionPill(foot, "Сегодня", "arrow.uturn.backward", makeScriptUrl({ action: "today", group: v.group }), pal, true);
    }
  }
  return w;
}

function buildLargeWidget(v, pal, cfg, tapUrl) {
  const w = new ListWidget();
  w.url = tapUrl;
  w.refreshAfterDate = v.nextRefreshDate;
  applyBackground(w, pal);
  w.setPadding(12, 13, 11, 13);

  const activeProg = Boolean(v.status && v.status.progress >= 0);
  const showNowCard = Boolean(v.isToday && v.status && (activeProg || v.status.kind === "BEFORE"));

  // 1. Шапка
  const head = w.addStack();
  head.layoutHorizontally();
  head.centerAlignContent();

  const titleCol = head.addStack();
  titleCol.layoutVertically();
  const topLine = titleCol.addStack();
  topLine.layoutHorizontally();
  topLine.centerAlignContent();
  const wdT = topLine.addText(v.weekday);
  wdT.font = Font.boldSystemFont(16);
  wdT.textColor = pal.text;
  wdT.lineLimit = 1;
  wdT.minimumScaleFactor = 0.8;
  topLine.addSpacer(6);
  addActionPill(topLine, v.group, null, makeScriptUrl({ action: "group", group: v.group }), pal, true);

  const subT = titleCol.addText(v.relative ? `${v.dateText}, ${v.relative}` : v.dateText);
  subT.font = Font.mediumSystemFont(10.5);
  subT.textColor = pal.muted;
  subT.lineLimit = 1;

  head.addSpacer();
  if (v.appliedOffset !== 0) {
    addActionPill(head, "Сегодня", null, makeScriptUrl({ action: "today", group: v.group }), pal, true);
    head.addSpacer(4);
  }
  addNavArrow(head, "chevron.left", v.canPrev, "prev", v.group, pal);
  head.addSpacer(4);
  addNavArrow(head, "chevron.right", v.canNext, "next", v.group, pal);

  // 2. Отдельная живая карточка «Сейчас» (только сегодня, когда идёт пара/перемена/скоро начало)
  if (showNowCard) {
    w.addSpacer(8);
    const nowBox = w.addStack();
    nowBox.layoutVertically();
    nowBox.backgroundColor = pal.cardNow;
    nowBox.borderColor = activeProg ? pal.borderNow : pal.border;
    nowBox.borderWidth = 1;
    nowBox.cornerRadius = 11;
    nowBox.setPadding(7, 10, 7, 10);

    const nRow = nowBox.addStack();
    nRow.layoutHorizontally();
    nRow.centerAlignContent();
    addSymbol(nRow, v.status.icon, 10.5, pal.accent);
    nRow.addSpacer(5);
    const leftTitle = v.status.endLabel && v.status.targetDate
      ? `${v.status.label} (${v.status.endLabel})`
      : v.status.label;
    const lblT = nRow.addText(leftTitle);
    lblT.font = Font.semiboldSystemFont(11);
    lblT.textColor = pal.text;
    lblT.lineLimit = 1;
    lblT.minimumScaleFactor = 0.78;
    nRow.addSpacer();

    if (v.status.targetDate && (v.status.useTimer || v.status.useRelative)) {
      addLiveCountdown(nRow, v.status, 11.5, pal.accent, true, v.status.useTimer ? 46 : 64);
    } else if (v.status.endLabel) {
      const endT = nRow.addText(v.status.endLabel);
      endT.font = Font.semiboldSystemFont(10.5);
      endT.textColor = pal.accent;
      endT.lineLimit = 1;
    }

    if (activeProg) {
      nowBox.addSpacer(5);
      const bw = safeBarWidth("large") - 22;
      const barImg = nowBox.addImage(drawProgressBar(v.status.progress, bw, 4, pal));
      barImg.imageSize = new Size(bw, 4);
      barImg.centerAlignImage();
    }
  }

  w.addSpacer(8);

  if (!v.lessons.length) {
    w.addSpacer();
    const em = w.addStack();
    em.layoutHorizontally();
    em.centerAlignContent();
    em.addSpacer();
    addSymbol(em, "calendar.badge.clock", 16, pal.accent);
    em.addSpacer(7);
    const mt = em.addText(v.message || "Пар нет");
    mt.font = Font.mediumSystemFont(13);
    mt.textColor = pal.muted;
    em.addSpacer();
    w.addSpacer();
  } else {
    // Помещаются ВСЕ 6 пар учебного дня!
    const compactLarge = v.lessons.length >= 5 || (showNowCard && v.lessons.length >= 4);
    const useDense = v.lessons.length >= 6 && showNowCard;
    const slice = v.lessons.slice(0, 6);

    slice.forEach((l, i) => {
      addLessonRow(w, l, v.states[i] || "LATER", pal, {
        dense: useDense,
        compactLarge,
        showTeacher: !useDense,
        rowUrl: tapUrl
      });
      if (i < slice.length - 1) w.addSpacer(useDense ? 3.5 : (compactLarge ? 4 : 5.5));
    });
  }

  w.addSpacer();

  // 3. Нижняя интерактивная панель быстрых действий
  const foot = w.addStack();
  foot.layoutHorizontally();
  foot.centerAlignContent();

  const syncTxt = v.offline ? "офлайн" : (v.syncMs ? `обн. ${fmtClock(v.syncMs)}` : "");
  const countTxt = v.lessons.length ? `${v.lessons.length} ${pairsWord(v.lessons.length)}` : "";
  const leftMeta = [countTxt, syncTxt].filter(Boolean).join("  ");
  if (leftMeta) {
    const fT = foot.addText(leftMeta);
    fT.font = Font.mediumSystemFont(9.5);
    fT.textColor = pal.dim;
    fT.lineLimit = 1;
  }

  foot.addSpacer();
  addActionPill(foot, "СГО", "graduationcap.fill", openPwaUrl(v.group, "sgo"), pal, false);
  foot.addSpacer(4);
  addActionPill(foot, "ЮУрГУ", "book.fill", openPwaUrl(v.group, "edu"), pal, false);
  if (v.pdf) {
    foot.addSpacer(4);
    addActionPill(foot, "PDF", "doc.text.fill", v.pdf, pal, false);
  }
  foot.addSpacer(4);
  addActionPill(foot, "", "slider.horizontal.3", makeScriptUrl({ action: "menu", group: v.group }), pal, false);

  return w;
}

function buildExtraLargeWidget(v, data, pal, cfg, tapUrl) {
  const w = new ListWidget();
  w.url = tapUrl;
  w.refreshAfterDate = v.nextRefreshDate;
  applyBackground(w, pal);
  w.setPadding(14, 16, 12, 16);

  const cols = w.addStack();
  cols.layoutHorizontally();
  cols.topAlignContent();

  // Левая колонка: выбранный день
  const left = cols.addStack();
  left.layoutVertically();
  const h1 = left.addStack();
  h1.layoutHorizontally();
  h1.centerAlignContent();
  const t1 = h1.addText(`${v.weekday}  ${v.dateShort}`);
  t1.font = Font.boldSystemFont(15.5);
  t1.textColor = pal.text;
  h1.addSpacer(6);
  addActionPill(h1, v.group, null, makeScriptUrl({ action: "group", group: v.group }), pal, true);
  h1.addSpacer();
  if (v.status && v.status.targetDate && (v.status.useTimer || v.status.useRelative)) {
    addLiveCountdown(h1, v.status, 11.5, pal.accent, true, v.status.useTimer ? 46 : 62);
  }

  left.addSpacer(7);
  if (!v.lessons.length) {
    const mt = left.addText(v.message || "Пар нет");
    mt.font = Font.mediumSystemFont(12);
    mt.textColor = pal.muted;
  } else {
    v.lessons.slice(0, 6).forEach((l, i) => {
      addLessonRow(left, l, v.states[i] || "LATER", pal, {
        dense: v.lessons.length >= 6,
        compactLarge: true,
        showTeacher: true,
        rowUrl: tapUrl
      });
      if (i < Math.min(v.lessons.length, 6) - 1) left.addSpacer(4.5);
    });
  }

  cols.addSpacer(14);

  // Правая колонка: следующий учебный день
  const right = cols.addStack();
  right.layoutVertically();
  const nextV = v.canNext ? resolveView(data, v.group, v.appliedOffset + 1, v.offline, v.syncMs) : null;
  if (nextV && nextV.lessons.length) {
    const h2 = right.addStack();
    h2.layoutHorizontally();
    h2.centerAlignContent();
    const t2 = h2.addText(`${nextV.weekday}  ${nextV.dateShort}`);
    t2.font = Font.boldSystemFont(15.5);
    t2.textColor = pal.text2;
    h2.addSpacer();
    if (nextV.relative) {
      const rT = h2.addText(nextV.relative);
      rT.font = Font.mediumSystemFont(10.5);
      rT.textColor = pal.muted;
    }
    right.addSpacer(7);
    nextV.lessons.slice(0, 6).forEach((l, i) => {
      addLessonRow(right, l, "LATER", pal, {
        dense: nextV.lessons.length >= 6,
        compactLarge: true,
        showTeacher: true,
        rowUrl: tapUrl
      });
      if (i < Math.min(nextV.lessons.length, 6) - 1) right.addSpacer(4.5);
    });
  } else {
    const mt = right.addText("Следующий день пока не опубликован");
    mt.font = Font.mediumSystemFont(12);
    mt.textColor = pal.dim;
  }

  w.addSpacer();
  const foot = w.addStack();
  foot.layoutHorizontally();
  foot.centerAlignContent();
  addActionPill(foot, "Сетевой город", "graduationcap.fill", openPwaUrl(v.group, "sgo"), pal, false);
  foot.addSpacer(6);
  addActionPill(foot, "Эл. ЮУрГУ", "book.fill", openPwaUrl(v.group, "edu"), pal, false);
  if (v.pdf) {
    foot.addSpacer(6);
    addActionPill(foot, "PDF дня", "doc.text.fill", v.pdf, pal, false);
  }
  foot.addSpacer();
  addActionPill(foot, "Настройки", "slider.horizontal.3", makeScriptUrl({ action: "menu", group: v.group }), pal, false);
  return w;
}

/** Компактный режим «До звонка» (2×2): крупный живой таймер до конца пары, шкала прогресса и кабинет. */
function buildBellCountdownWidget(v, pal, tapUrl) {
  const w = new ListWidget();
  w.url = tapUrl;
  w.refreshAfterDate = v.nextRefreshDate;
  applyBackground(w, pal);
  w.setPadding(12, 13, 11, 13);

  const l = v.lessons.length ? (v.lessons[v.focusIdx] || v.lessons[0]) : null;
  const st = v.status;

  // Верхняя строка: статус + кабинет/группа
  const top = w.addStack();
  top.layoutHorizontally();
  top.centerAlignContent();
  const badgeTxt = !l
    ? (v.relative ? v.relative.charAt(0).toUpperCase() + v.relative.slice(1) : v.weekdayShort)
    : (st && st.kind === "NOW") ? `Идёт ${l.n}-я пара`
    : (st && (st.kind === "BREAK" || st.kind === "RECESS")) ? "Перемена"
    : (st && st.kind === "BEFORE") ? `До ${l.n}-й пары`
    : (st && st.kind === "DONE") ? "На сегодня всё"
    : `${v.relative ? v.relative.charAt(0).toUpperCase() + v.relative.slice(1) : v.weekdayShort} · ${l.n}-я`;
  const bT = top.addText(badgeTxt);
  bT.font = Font.semiboldSystemFont(10.5);
  bT.textColor = pal.accent;
  bT.lineLimit = 1;
  bT.minimumScaleFactor = 0.8;
  top.addSpacer();

  const rmTxt = (l && safeText(l.room, "") && (!st || st.kind !== "DONE")) ? `каб. ${safeText(l.room, "")}` : safeText(v.group, DEFAULT_GROUP);
  const rmPill = top.addStack();
  rmPill.backgroundColor = pal.pill;
  rmPill.borderColor = pal.border;
  rmPill.borderWidth = 0.8;
  rmPill.cornerRadius = 5;
  rmPill.setPadding(1.5, 5, 1.5, 5);
  const rmT = rmPill.addText(rmTxt);
  rmT.font = monoFont(9.5, true);
  rmT.textColor = pal.text2;
  rmT.lineLimit = 1;

  w.addSpacer(6);

  // Главный крупный таймер до звонка
  const hasLiveTimer = Boolean(l && st && st.targetDate && (st.useTimer || st.useRelative) && st.kind !== "DONE");
  if (hasLiveTimer) {
    const dt = w.addDate(st.targetDate);
    if (st.useTimer) dt.applyTimerStyle();
    else dt.applyRelativeStyle();
    dt.font = monoFont(24, true);
    dt.textColor = (st.kind === "NOW" || st.kind === "BREAK" || st.kind === "RECESS") ? pal.accent : pal.text;
    dt.lineLimit = 1;
    dt.minimumScaleFactor = 0.65;
  } else {
    const bigTxt = !l ? "Пар нет" : (st && st.kind === "DONE") ? "Пары всё" : (l.startText || "—");
    const bigT = w.addText(bigTxt);
    bigT.font = monoFont(22, true);
    bigT.textColor = pal.text;
    bigT.lineLimit = 1;
    bigT.minimumScaleFactor = 0.72;
  }

  if (l && st && st.endLabel && st.kind !== "DONE") {
    const eT = w.addText(st.endLabel);
    eT.font = monoFont(10, false);
    eT.textColor = pal.muted;
    eT.lineLimit = 1;
  }

  w.addSpacer(4);

  // Предмет
  const subjTxt = !l ? safeText(v.message, "Выходной") : (st && st.kind === "DONE") ? "Можно отдыхать" : safeText(l.subject, "Занятие");
  const subjT = w.addText(subjTxt);
  subjT.font = Font.semiboldSystemFont(12);
  subjT.textColor = pal.text;
  subjT.lineLimit = 2;
  subjT.minimumScaleFactor = 0.82;

  // Шкала прогресса
  if (st && st.progress >= 0) {
    w.addSpacer(6);
    const bw = safeBarWidth("small");
    const barImg = w.addImage(drawProgressBar(st.progress, bw, 4, pal));
    barImg.imageSize = new Size(bw, 4);
  }

  w.addSpacer();

  // Следующая пара снизу
  if (v.nextIdx >= 0 && v.lessons[v.nextIdx] && (!st || st.kind !== "DONE")) {
    const nl = v.lessons[v.nextIdx];
    const nlRoom = safeText(nl.room, "");
    const fT = w.addText(`Далее: ${nl.n}. ${safeText(nl.subject, "Занятие")}${nlRoom ? " · " + nlRoom : ""}`);
    fT.font = Font.mediumSystemFont(9.5);
    fT.textColor = pal.muted;
    fT.lineLimit = 1;
  } else if (l && st && st.kind !== "DONE") {
    const fT = w.addText(`${v.weekdayShort}, ${v.dateShort} · гр. ${v.group}`);
    fT.font = Font.mediumSystemFont(9.5);
    fT.textColor = pal.dim;
    fT.lineLimit = 1;
  }
  return w;
}

function buildWidget(v, family, pal, cfg, data, forceCompact, bellMode) {
  if (family === "accessoryRectangular") return buildLockRectangular(v);
  if (family === "accessoryInline") return buildLockInline(v);
  if (family === "accessoryCircular") return buildLockCircular(v);

  const tapAction = (cfg && cfg.tapAction) || "pwa";
  const tapUrl = tapAction === "script"
    ? makeScriptUrl({ action: "menu", group: v.group })
    : openPwaUrl(v.group);

  if (family === "small") {
    if (bellMode === true || (bellMode !== false && cfg && cfg.smallBellMode)) return buildBellCountdownWidget(v, pal, tapUrl);
    return buildSmallWidget(v, pal, tapUrl);
  }
  if (family === "large") return buildLargeWidget(v, pal, cfg, tapUrl);
  if (family === "extraLarge") return buildExtraLargeWidget(v, data, pal, cfg, tapUrl);
  return buildMediumWidget(v, pal, cfg, tapUrl, forceCompact);
}

// ---------- интерактивный интерфейс в Scriptable ----------
async function pickGroupInteractive(data, current, pal) {
  const groups = data && data.groups ? Object.keys(data.groups).sort() : [current];
  const byCourse = {};
  for (const g of groups) {
    const c = /^\d/.test(g) ? `${g[0]} курс` : "Другие";
    if (!byCourse[c]) byCourse[c] = [];
    byCourse[c].push(g);
  }

  const table = new UITable();
  table.showSeparators = true;
  let chosen = null;

  for (const [course, list] of Object.entries(byCourse)) {
    const hdr = new UITableRow();
    hdr.isHeader = true;
    hdr.height = 34;
    hdr.addText(course);
    table.addRow(hdr);

    for (const g of list) {
      const row = new UITableRow();
      row.height = 46;
      const cell = row.addText(g === current ? `✓  Группа ${g}` : `Группа ${g}`);
      cell.titleColor = g === current ? pal.accent : Color.dynamic(Color.black(), Color.white());
      row.dismissOnSelect = true;
      row.onSelect = () => { chosen = g; };
      table.addRow(row);
    }
  }
  await table.present(false);
  return chosen;
}

async function showBellsTable() {
  const table = new UITable();
  table.showSeparators = true;
  for (const preset of BELL_PRESETS) {
    const hdr = new UITableRow();
    hdr.isHeader = true;
    hdr.height = 46;
    hdr.addText(preset.name, preset.sub);
    table.addRow(hdr);

    for (const s of preset.slots) {
      const r = new UITableRow();
      r.height = 46;
      r.addText(`${s.n} пара   ${s.t}`, s.brk || "");
      table.addRow(r);
    }
  }
  await table.present(false);
}

async function showLessonDetail(l, v) {
  const a = new Alert();
  a.title = `${l.n}. ${l.subject}`;
  const lines = [];
  if (l.times && l.times.length) lines.push(`Время: ${l.times.map(x => x.replace(/-/g, "–")).join("  |  ")}`);
  if (l.room) lines.push(`Кабинет: ${l.room}`);
  if (l.teacher) lines.push(`Преподаватель: ${l.teacher}`);
  if (l.jointGroups && l.jointGroups.length) lines.push(`Совместная пара: гр. ${l.jointGroups.join(", ")}`);
  a.message = lines.join("\n") || "Подробности отсутствуют";
  a.addAction("Скопировать");
  if (v.pdf) a.addAction(`Открыть PDF (${v.dateShort})`);
  a.addCancelAction("Закрыть");
  const idx = await a.presentSheet();
  if (idx === 0) {
    Pasteboard.copy(`${l.n}. ${l.subject}\n${lines.join("\n")}`);
  } else if (idx === 1 && v.pdf) {
    Safari.open(v.pdf);
  }
}

async function pickStyleInteractive() {
  const cfg = loadCfg();
  const mode = cfg.themeMode || (cfg.light ? "light" : "dark");
  const modeLbl = {
    dark: "Тёмная (OLED)",
    graphite: "Графит",
    light: "Светлая",
    system: "Как в системе",
    time: "По времени (7:00–20:00)"
  }[mode] || "Тёмная (OLED)";
  const accIdx = cfg.accent !== undefined && cfg.accent !== null ? cfg.accent : 4;
  const accLbl = accIdx === -1 && cfg.customHex ? cfg.customHex : (ACCENTS[accIdx] || ACCENTS[4]).name;
  const tapLbl = cfg.tapAction === "script" ? "Открывать Scriptable" : "Открывать веб-приложение";
  const densLbl = cfg.compact ? "Всегда компактный" : "Авто (до 4 пар в 4×2)";

  const a = new Alert();
  a.title = "Оформление и поведение";
  a.message = `${modeLbl} | ${accLbl}\nТап: ${tapLbl}\nПлотность: ${densLbl}`;
  a.addAction("Тема: Тёмная (OLED #000000)");
  a.addAction("Тема: Графит");
  a.addAction("Тема: Светлая");
  a.addAction("Тема: Как в системе (авто)");
  a.addAction("Тема: По времени (7:00–20:00)");
  ACCENTS.forEach(x => a.addAction(`Акцент: ${x.name}`));
  a.addAction("Акцент: свой HEX-цвет");
  a.addAction(cfg.compact ? "Плотность 4×2: переключить на Авто" : "Плотность 4×2: всегда Компакт");
  a.addAction(cfg.tapAction === "script" ? "По тапу: открывать веб-приложение" : "По тапу: открывать это меню Scriptable");
  a.addCancelAction("Готово");

  const idx = await a.presentSheet();
  const accStart = 5;
  const hexIdx = accStart + ACCENTS.length;
  const densIdx = hexIdx + 1;
  const tapIdx = hexIdx + 2;

  if (idx === 0) saveCfg({ themeMode: "dark", light: false });
  else if (idx === 1) saveCfg({ themeMode: "graphite", light: false });
  else if (idx === 2) saveCfg({ themeMode: "light", light: true });
  else if (idx === 3) saveCfg({ themeMode: "system" });
  else if (idx === 4) saveCfg({ themeMode: "time" });
  else if (idx >= accStart && idx < hexIdx) saveCfg({ accent: idx - accStart });
  else if (idx === hexIdx) {
    const inp = new Alert();
    inp.title = "Свой акцентный цвет (HEX)";
    inp.addTextField("#3B82F6", cfg.customHex || "#3B82F6");
    inp.addAction("Применить");
    inp.addCancelAction("Отмена");
    if (await inp.presentAlert() === 0) {
      let hex = (inp.textFieldValue(0) || "").trim();
      if (!hex.startsWith("#")) hex = "#" + hex;
      if (/^#[0-9A-Fa-f]{6}$/.test(hex)) saveCfg({ accent: -1, customHex: hex.toUpperCase() });
    }
  } else if (idx === densIdx) {
    saveCfg({ compact: !cfg.compact });
  } else if (idx === tapIdx) {
    saveCfg({ tapAction: cfg.tapAction === "script" ? "pwa" : "script" });
  }
}

async function previewWidgetPicker(v, pal, cfg, data) {
  const a = new Alert();
  a.title = "Превью виджета";
  a.addAction("До звонка (2×2 таймер)");
  a.addAction("Маленький (2×2)");
  a.addAction("Средний (4×2)");
  a.addAction("Большой (4×4)");
  a.addAction("Экран блокировки (прямоугольный)");
  a.addAction("Экран блокировки (строка над часами)");
  a.addAction("Экран блокировки (круг)");
  a.addCancelAction("Отмена");
  const idx = await a.presentSheet();
  if (idx === 0) await buildWidget(v, "small", pal, cfg, data, false, true).presentSmall();
  else if (idx === 1) await buildWidget(v, "small", pal, cfg, data, false, false).presentSmall();
  else if (idx === 2) await buildWidget(v, "medium", pal, cfg, data).presentMedium();
  else if (idx === 3) await buildWidget(v, "large", pal, cfg, data).presentLarge();
  else if (idx === 4) await buildWidget(v, "accessoryRectangular", pal, cfg, data).presentAccessoryRectangular();
  else if (idx === 5) await buildWidget(v, "accessoryInline", pal, cfg, data).presentAccessoryInline();
  else if (idx === 6) await buildWidget(v, "accessoryCircular", pal, cfg, data).presentAccessoryCircular();
}

async function runInteractiveDashboard(initialData, initialOffline, initialSyncMs, initialGroup, autoUpd) {
  let data = initialData;
  let offline = initialOffline;
  let syncMs = initialSyncMs;
  let group = initialGroup;
  const todayIso = isoDate(new Date());
  const table = new UITable();
  table.showSeparators = true;

  function populate() {
    table.removeAllRows();
    const cfg = loadCfg();
    const pal = makePalette(cfg);
    const dayOffset = getActiveDayOffset(cfg, todayIso);
    const v = resolveView(data, group, dayOffset, offline, syncMs);

    // Заголовок расписания
    const hdr = new UITableRow();
    hdr.isHeader = true;
    hdr.height = 58;
    const statusSub = v.status
      ? `${v.status.label}${v.status.endLabel ? " — " + v.status.endLabel : ""}`
      : (v.lessons.length ? `${v.lessons.length} ${pairsWord(v.lessons.length)}` : (v.message || "Пар нет"));
    hdr.addText(
      `Гр. ${v.group} — ${v.weekday}, ${v.dateText}${v.relative ? " (" + v.relative + ")" : ""}`,
      autoUpd && autoUpd.status === "updated" ? `Обновлено до v${autoUpd.version}! Перезапустите скрипт` : statusSub
    );
    table.addRow(hdr);

    // Навигация по дням
    const nav = new UITableRow();
    nav.height = 44;
    const bPrev = nav.addButton(v.canPrev ? "◀ Пред. день" : "◀ Нет");
    bPrev.leftAligned();
    bPrev.onTap = () => {
      if (!v.canPrev) return;
      setActiveDayOffset(v.appliedOffset - 1, todayIso);
      populate();
      table.reload();
    };

    const bToday = nav.addButton(v.appliedOffset === 0 ? "Ближайший" : "К сегодня");
    bToday.centerAligned();
    bToday.onTap = () => {
      setActiveDayOffset(0, todayIso);
      populate();
      table.reload();
    };

    const bNext = nav.addButton(v.canNext ? "След. день ▶" : "Нет ▶");
    bNext.rightAligned();
    bNext.onTap = () => {
      if (!v.canNext) return;
      setActiveDayOffset(v.appliedOffset + 1, todayIso);
      populate();
      table.reload();
    };
    table.addRow(nav);

    // Список пар
    if (!v.lessons.length) {
      const emptyRow = new UITableRow();
      emptyRow.height = 52;
      emptyRow.addText(v.message || "На этот день пар нет");
      table.addRow(emptyRow);
    } else {
      v.lessons.forEach((l, i) => {
        const st = v.states[i] || "LATER";
        const r = new UITableRow();
        r.height = 56;
        const badge = st === "NOW" ? "▶ " : (st === "NEXT" ? "▸ " : "");
        const title = `${badge}${l.n}. ${l.subject}${l.room ? "  [каб. " + l.room + "]" : ""}`;
        const meta = [
          l.rangeText,
          l.teacher,
          l.jointGroups && l.jointGroups.length ? `совм. ${l.jointGroups.join(", ")}` : ""
        ].filter(Boolean).join("  |  ");
        const cell = r.addText(title, meta);
        if (st === "NOW") cell.titleColor = pal.accent;
        r.dismissOnSelect = false;
        r.onSelect = async () => { await showLessonDetail(l, v); };
        table.addRow(r);
      });
    }

    // Раздел управления
    const actHdr = new UITableRow();
    actHdr.isHeader = true;
    actHdr.height = 36;
    actHdr.addText(`Управление  (v${SCRIPT_VERSION})`);
    table.addRow(actHdr);

    const addMenuRow = (title, sub, fn) => {
      const r = new UITableRow();
      r.height = 48;
      r.addText(title, sub || "");
      r.dismissOnSelect = false;
      r.onSelect = fn;
      table.addRow(r);
    };

    addMenuRow("Сменить группу", `Сейчас: ${group}`, async () => {
      const picked = await pickGroupInteractive(data, group, pal);
      if (picked) {
        group = picked;
        saveCfg({ group: picked });
        setActiveDayOffset(0, todayIso);
        populate();
        table.reload();
      }
    });

    addMenuRow("Оформление и поведение виджета", "Тема OLED/Светлая, акцент, плотность, действие по тапу", async () => {
      await pickStyleInteractive();
      populate();
      table.reload();
    });

    addMenuRow("Превью виджетов", "2×2, 4×2, 4×4 и экран блокировки", async () => {
      const curCfg = loadCfg();
      const curPal = makePalette(curCfg);
      const curV = resolveView(data, group, getActiveDayOffset(curCfg, todayIso), offline, syncMs);
      await previewWidgetPicker(curV, curPal, curCfg, data);
    });

    addMenuRow("Режим виджета 2×2", cfg.smallBellMode ? "До звонка (крупный таймер)" : "Обычная карточка пары", async () => {
      saveCfg({ smallBellMode: !cfg.smallBellMode });
      populate();
      table.reload();
    });

    addMenuRow("Расписание звонков", "Будни, среда (кл. час), суббота", async () => {
      await showBellsTable();
    });

    addMenuRow("Открыть сайт / СГО / Эл. ЮУрГУ", "Оценки, отчёты, курсы и ИИ-помощник", async () => {
      const a = new Alert();
      a.title = "Открыть в браузере";
      a.addAction("Расписание (веб-приложение)");
      a.addAction("Сетевой город (оценки и отчёты)");
      a.addAction("Электронный ЮУрГУ (курсы и задания)");
      if (v.pdf) a.addAction(`Официальный PDF (${v.dateShort})`);
      a.addCancelAction("Отмена");
      const pick = await a.presentSheet();
      if (pick === 0) Safari.open(openPwaUrl(group));
      else if (pick === 1) Safari.open(openPwaUrl(group, "sgo"));
      else if (pick === 2) Safari.open(openPwaUrl(group, "edu"));
      else if (pick === 3 && v.pdf) Safari.open(v.pdf);
    });

    addMenuRow("Подсказка по кнопкам виджета iOS", "Удерживайте виджет → Изменить → When Interacting: Open URL", async () => {
      const a = new Alert();
      a.title = "Чтобы нажимались кнопки ‹ › и СГО";
      a.message = "1. Удерживайте виджет Scriptable на экране «Домой».\n2. Нажмите «Изменить виджет».\n3. В пункте «When Interacting» (При нажатии) выберите «Open URL» (Открыть URL) — тогда в виджетах 4×2 и 4×4 заработают все кнопки!";
      a.addAction("Понятно");
      await a.presentAlert();
    });

    addMenuRow("Обновить расписание", syncMs ? `Последнее обновление: ${fmtClock(syncMs)}` : "Загрузить свежие данные", async () => {
      const fresh = await fetchData(false, true);
      data = fresh.data;
      offline = fresh.offline;
      syncMs = fresh.syncMs;
      populate();
      table.reload();
    });

    addMenuRow("Проверить обновление виджета", `Установлена v${SCRIPT_VERSION}`, async () => {
      const res = await checkSelfUpdate(true);
      const info = new Alert();
      info.title = "Обновление виджета";
      info.message = res.status === "updated"
        ? `Обновлено до v${res.version}! Закройте и откройте скрипт снова.`
        : res.status === "latest"
          ? `Установлена последняя версия (v${SCRIPT_VERSION}).`
          : "Не удалось проверить обновления (проверьте интернет).";
      info.addAction("ОК");
      await info.presentAlert();
    });
  }

  populate();
  await table.present(false);
}

// ---------- точка входа ----------
const qp = args.queryParameters || {};
const parsedParam = parseWidgetParameter(args.widgetParameter);
const cfgInit = loadCfg();
const todayIsoNow = isoDate(new Date());
let activeGroup = (qp.group && String(qp.group).trim()) || parsedParam.group || loadSavedGroup();

if (config.runsInWidget) {
  const { data, offline, syncMs } = await fetchData(true, false);
  const pal = makePalette(cfgInit, parsedParam.themeOverride);
  const dayOffset = parsedParam.dayOffset !== null ? parsedParam.dayOffset : getActiveDayOffset(cfgInit, todayIsoNow);
  const view = resolveView(data, activeGroup, dayOffset, offline, syncMs);
  const widget = buildWidget(view, config.widgetFamily || "medium", pal, cfgInit, data, parsedParam.compactOverride, parsedParam.bellMode);
  Script.setWidget(widget);
  Script.complete();
} else {
  const action = String(qp.action || "").trim().toLowerCase();
  const { data, offline, syncMs } = await fetchData(false, action === "refresh");
  const curOffset = getActiveDayOffset(cfgInit, todayIsoNow);

  // Обработка быстрых кнопок виджета (‹, ›, Сегодня, Смена группы)
  if (action === "prev" || action === "next" || action === "today") {
    const curView = resolveView(data, activeGroup, curOffset, offline, syncMs);
    const nextOff = action === "today" ? 0 : (curView.appliedOffset + (action === "next" ? 1 : -1));
    setActiveDayOffset(nextOff, todayIsoNow);
    const updatedCfg = loadCfg();
    const view = resolveView(data, activeGroup, getActiveDayOffset(updatedCfg, todayIsoNow), offline, syncMs);
    Script.setWidget(buildWidget(view, "medium", makePalette(updatedCfg), updatedCfg, data, false));
    await runInteractiveDashboard(data, offline, syncMs, activeGroup, null);
    Script.complete();
  } else if (action === "group") {
    const picked = await pickGroupInteractive(data, activeGroup, makePalette(cfgInit));
    if (picked) {
      activeGroup = picked;
      saveCfg({ group: picked });
      setActiveDayOffset(0, todayIsoNow);
      const updatedCfg = loadCfg();
      const view = resolveView(data, activeGroup, 0, offline, syncMs);
      Script.setWidget(buildWidget(view, "medium", makePalette(updatedCfg), updatedCfg, data, false));
    }
    await runInteractiveDashboard(data, offline, syncMs, activeGroup, null);
    Script.complete();
  } else {
    const autoUpd = await checkSelfUpdate(false);
    // При самом первом запуске скрипта сразу предлагаем выбрать свою группу (если список групп загружен)
    const availGroups = data && data.groups ? Object.keys(data.groups) : [];
    if (!cfgInit.group && !parsedParam.group && availGroups.length > 1) {
      const pickedFirst = await pickGroupInteractive(data, activeGroup, makePalette(cfgInit));
      if (pickedFirst) {
        activeGroup = pickedFirst;
        saveCfg({ group: pickedFirst });
      }
    }
    await runInteractiveDashboard(data, offline, syncMs, activeGroup, autoUpd);
    const finalCfg = loadCfg();
    const finalGroup = loadSavedGroup();
    const finalView = resolveView(data, finalGroup, getActiveDayOffset(finalCfg, todayIsoNow), offline, syncMs);
    Script.setWidget(buildWidget(finalView, "medium", makePalette(finalCfg), finalCfg, data, false));
    Script.complete();
  }
}
