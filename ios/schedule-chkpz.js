// Виджет «Расписание ЧКПЗ» для iPhone (Scriptable)
// Стиль: матовый графит и тёплая бумага (#0B0B0D, #141417, #3B82F6) · все группы колледжа ЮУрГУ · ЧКПЗ
//
// Установка на iPhone:
// 1. Скачайте бесплатное приложение Scriptable из App Store.
// 2. Создайте новый скрипт (+), вставьте этот код и назовите «Расписание ЧКПЗ».
// 3. Запустите один раз — выберите свою группу (по умолчанию 182).
// 4. Добавьте виджет Scriptable на экран «Домой» (средний или большой)
//    → удерживайте виджет → «Изменить виджет» → Script: «Расписание ЧКПЗ».
//    (В поле Parameter можно указать конкретную группу, например 285.)

const DATA_MIRRORS = [
  "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json",
  "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/schedule.json",
  "https://gester5.github.io/schedule/schedule.json"
];
const VERSION_URL = "https://github.com/Gester5/schedule/releases/latest/download/version.json";
const SCRIPT_URL = "https://github.com/Gester5/schedule/releases/latest/download/schedule-chkpz.js";
const SCRIPT_FALLBACK_URL = "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/ios/schedule-chkpz.js";
const PWA_URL = "https://gester5.github.io/schedule/";
const DEFAULT_GROUP = "182";
const SCRIPT_VERSION = "2.4.0";
const SCRIPT_CODE = 35;
const UPDATE_INTERVAL_MS = 12 * 60 * 60 * 1000; // автопроверка кода виджета раз в 12 часов

const ACCENTS = [
  { name: "Кобальт",  p: "#3B82F6", s: "#3B82F6", lt: "#93C5FD", ltxt: "#2563EB" },
  { name: "Изумруд",  p: "#10B981", s: "#10B981", lt: "#6EE7B7", ltxt: "#059669" },
  { name: "Янтарь",   p: "#F59E0B", s: "#F59E0B", lt: "#FCD34D", ltxt: "#D97706" },
  { name: "Коралл",   p: "#F43F5E", s: "#F43F5E", lt: "#FDA4AF", ltxt: "#E11D48" },
  { name: "Монохром", p: "#F4F4F5", s: "#F4F4F5", lt: "#E4E4E7", ltxt: "#18181B" }
];

function resolveWidgetLight(cfg) {
  const mode = cfg.themeMode || (cfg.light ? "light" : "dark");
  if (mode === "light") return true;
  if (mode === "dark") return false;
  if (mode === "system") {
    try { return !Device.isUsingDarkAppearance(); } catch (_) { return false; }
  }
  if (mode === "time") {
    const h = new Date().getHours();
    return h >= 7 && h < 20;
  }
  return false;
}

function makePalette(cfg) {
  const light = resolveWidgetLight(cfg);
  const idx = cfg.accent === -1 ? -1 : Math.max(0, Math.min(ACCENTS.length - 1, Number(cfg.accent) || 0));
  let a;
  if (idx === -1 && cfg.customHex && /^#[0-9A-Fa-f]{6}$/.test(cfg.customHex)) {
    a = { name: cfg.customHex, p: cfg.customHex, s: cfg.customHex, lt: cfg.customHex, ltxt: cfg.customHex };
  } else {
    a = ACCENTS[idx < 0 ? 0 : idx];
  }
  const accHex = light ? a.ltxt : a.p;
  return {
    light, idx, spec: a,
    bgTop: new Color(light ? "#F5F5F4" : "#0B0B0D"),
    bgBot: new Color(light ? "#ECECE9" : "#111114"),
    card: new Color(light ? "#FFFFFF" : "#141417", light ? 0.96 : 0.92),
    cardNow: new Color(light ? "#FFFFFF" : "#1B1B20", 0.98),
    cardPast: new Color(light ? "#FFFFFF" : "#141417", light ? 0.56 : 0.48),
    statusBg: new Color(light ? "#FFFFFF" : "#141417", light ? 0.92 : 0.84),
    badge: new Color(light ? "#ECECE9" : "#1D1D22", 0.96),
    accent: new Color(accHex),
    accentRaw: new Color(a.p),
    accentLt: new Color(light ? a.ltxt : a.lt),
    accentBg: new Color(accHex, 0.16),
    border: new Color(light ? "#18181B" : "#FFFFFF", light ? 0.08 : 0.09),
    borderNow: new Color(accHex, 0.56),
    borderNext: new Color(light ? "#18181B" : "#FFFFFF", light ? 0.16 : 0.16),
    text: new Color(light ? "#18181B" : "#F4F4F5"),
    text2: new Color(light ? "#3F3F46" : "#D4D4D8"),
    muted: new Color(light ? "#71717A" : "#8E8E98"),
    dim: new Color(light ? "#A1A1AA" : "#64646E"),
    faded: new Color(light ? "#D4D4D8" : "#3F3F46"),
    dark: new Color("#0B0B0D"),
    track: new Color(light ? "#18181B" : "#FFFFFF", 0.12)
  };
}

const MONTHS = [
  "января", "февраля", "марта", "апреля", "мая", "июня",
  "июля", "августа", "сентября", "октября", "ноября", "декабря"
];
const WEEKDAYS = [
  "Воскресенье", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота"
];

const fm = FileManager.local();
const CACHE_PATH = fm.joinPath(fm.documentsDirectory(), "schedule_chkpz_cache.json");
const CFG_PATH = fm.joinPath(fm.documentsDirectory(), "schedule_chkpz_cfg.json");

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
  } catch (_) {}
}

function loadSavedGroup() {
  const cfg = loadCfg();
  return cfg.group ? String(cfg.group) : DEFAULT_GROUP;
}

function saveGroup(g) {
  saveCfg({ group: String(g) });
}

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

/** Автопроверка и обновление кода самого виджета в Scriptable. */
async function checkSelfUpdate(force) {
  try {
    const cfg = loadCfg();
    const now = Date.now();
    if (!force && cfg.updTs && now - cfg.updTs < UPDATE_INTERVAL_MS) {
      return { status: "skip" };
    }
    saveCfg({ updTs: now });

    const req = new Request(VERSION_URL);
    req.timeoutInterval = 8;
    const info = JSON.parse(await req.loadString());
    const latest = String(info.versionName || "").replace(/^v/, "");
    const latestCode = Number(info.versionCode || 0);
    const hasNew = latestCode > 0 ? (latestCode > SCRIPT_CODE) : (latest && compareSemver(latest, SCRIPT_VERSION) > 0);
    if (!hasNew) {
      return { status: "latest", version: SCRIPT_VERSION };
    }

    let code = null;
    for (const url of [SCRIPT_URL, SCRIPT_FALLBACK_URL]) {
      try {
        const r = new Request(url);
        r.timeoutInterval = 12;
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
    return { status: "updated", version: latest };
  } catch (_) {
    return { status: "error" };
  }
}

async function fetchData() {
  for (const url of DATA_MIRRORS) {
    try {
      const req = new Request(`${url}?t=${Math.floor(Date.now() / 10000)}`);
      req.timeoutInterval = 10;
      const raw = await req.loadString();
      const json = JSON.parse(raw);
      if (json && (json.groups || json.days)) {
        fm.writeString(CACHE_PATH, raw);
        return { data: json, offline: false };
      }
    } catch (_) {}
  }
  try {
    if (fm.fileExists(CACHE_PATH)) {
      return { data: JSON.parse(fm.readString(CACHE_PATH)), offline: true };
    }
  } catch (_) {}
  return { data: null, offline: true };
}

function isoDate(d) {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

function parseIso(s) {
  const [y, m, d] = s.split("-").map(Number);
  return new Date(y, m - 1, d);
}

function parseMin(s) {
  const p = String(s).trim().split(":");
  if (p.length !== 2) return null;
  const h = Number(p[0]), m = Number(p[1]);
  return Number.isFinite(h) && Number.isFinite(m) ? h * 60 + m : null;
}

function fmtMin(m) {
  if (m == null) return "";
  return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}`;
}

function lessonHalves(l) {
  return (l.times || []).map(t => {
    const p = String(t).split(/[–-]/);
    if (p.length !== 2) return null;
    const a = parseMin(p[0]), b = parseMin(p[1]);
    return (a != null && b != null) ? [a, b] : null;
  }).filter(Boolean);
}

function pairsWord(n) {
  const m10 = n % 10, m100 = n % 100;
  if (m10 === 1 && m100 !== 11) return "пара";
  if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return "пары";
  return "пар";
}

function makeProgress(s, e, nowMin) {
  const total = Math.max(1, e - s);
  const done = Math.max(0, Math.min(total, Math.floor(nowMin - s)));
  const left = Math.max(0, total - done);
  const ratio = Math.max(0, Math.min(1, (nowMin - s) / total));
  return {
    progress: ratio,
    elapsed: `Прошло ${done} мин`,
    remaining: left === 0 && nowMin < e ? "Осталось <1 мин" : `Осталось ${left} мин`
  };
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

function resolveView(data, group) {
  const now = new Date();
  const todayIso = isoDate(now);
  const nowMin = now.getHours() * 60 + now.getMinutes() + now.getSeconds() / 60;

  const days = data
    ? ((data.groups && data.groups[group]) || (group === DEFAULT_GROUP ? data.days : null) || data.days || [])
    : [];

  const sorted = days
    .filter(d => d.date >= todayIso && d.lessons && d.lessons.length > 0)
    .sort((a, b) => a.date.localeCompare(b.date));

  let shown = null;
  for (const d of sorted) {
    if (d.date === todayIso) {
      const ends = d.lessons.map(l => {
        const hs = lessonHalves(l);
        return hs.length ? hs[hs.length - 1][1] : null;
      }).filter(x => x != null);
      const dayEnd = ends.length ? Math.max(...ends) : null;
      if (dayEnd != null && nowMin >= dayEnd) continue;
    }
    shown = d;
    break;
  }
  if (!shown && sorted.length) shown = sorted[0];

  if (!shown) {
    return {
      group,
      weekday: WEEKDAYS[now.getDay()],
      dateText: `${now.getDate()} ${MONTHS[now.getMonth()]}`,
      relative: "сегодня",
      lessons: [],
      states: [],
      status: null,
      pdf: "",
      message: data ? "Ближайшего расписания пока нет" : "Нет сети · откройте Scriptable"
    };
  }

  const dt = parseIso(shown.date);
  const diffDays = Math.round((dt - new Date(now.getFullYear(), now.getMonth(), now.getDate())) / 86400000);
  const relative = diffDays === 0 ? "сегодня" : diffDays === 1 ? "завтра" : diffDays === 2 ? "послезавтра" : null;
  const lessons = [...shown.lessons]
    .sort((a, b) => a.n - b.n)
    .map(l => Object.assign({}, l, { jointGroups: findJointGroups(data, shown.date, l, group) }));

  let states = lessons.map(() => "LATER");
  if (diffDays === 0) {
    states = lessons.map(l => {
      const hs = lessonHalves(l);
      if (!hs.length) return "LATER";
      const s = hs[0][0], e = hs[hs.length - 1][1];
      if (nowMin >= e) return "PAST";
      if (nowMin >= s) return "NOW";
      return "LATER";
    });
    if (!states.includes("NOW")) {
      const ni = states.indexOf("LATER");
      if (ni >= 0) states[ni] = "NEXT";
    }
  }

  let status = null;
  const count = lessons.length;
  const starts = lessons.map(l => { const h = lessonHalves(l); return h.length ? h[0][0] : null; }).filter(x => x != null);
  const ends = lessons.map(l => { const h = lessonHalves(l); return h.length ? h[h.length - 1][1] : null; }).filter(x => x != null);

  if (diffDays !== 0) {
    const range = starts.length && ends.length ? ` · ${fmtMin(Math.min(...starts))}–${fmtMin(Math.max(...ends))}` : "";
    status = { icon: "calendar", text: `${count} ${pairsWord(count)}${range}`, right: "", progress: -1, elapsed: "", remaining: "" };
  } else {
    const ci = states.indexOf("NOW");
    if (ci >= 0) {
      const l = lessons[ci];
      const hs = lessonHalves(l);
      const hi = hs.findIndex(([a, b]) => nowMin >= a && nowMin < b);
      if (hi >= 0) {
        const [a, b] = hs[hi];
        const part = hs.length > 1 ? ` · ${hi + 1}-я пол.` : "";
        status = { icon: "clock", text: `Идёт ${l.n}-я пара${part}`, right: `до ${fmtMin(b)}`, ...makeProgress(a, b, nowMin) };
      } else {
        const prevEnd = [...hs].reverse().find(([, b]) => b <= nowMin)?.[1] ?? hs[0][0];
        const nextStart = hs.find(([a]) => a > nowMin)?.[0] ?? hs[hs.length - 1][1];
        status = { icon: "cup.and.saucer", text: `Перерыв · ${l.n}-я пара`, right: `с ${fmtMin(nextStart)}`, ...makeProgress(prevEnd, nextStart, nowMin) };
      }
    } else {
      const ni = states.indexOf("NEXT");
      if (ni >= 0) {
        const l = lessons[ni];
        const hs = lessonHalves(l);
        const s = hs.length ? hs[0][0] : null;
        if (!states.includes("PAST")) {
          status = { icon: "clock", text: `Начало в ${fmtMin(s)}`, right: `${count} ${pairsWord(count)}`, progress: -1, elapsed: "", remaining: "" };
        } else {
          const prevEnds = lessons.slice(0, ni).map(x => { const h = lessonHalves(x); return h.length ? h[h.length - 1][1] : null; }).filter(x => x != null);
          const pe = prevEnds.length ? Math.max(...prevEnds) : null;
          const pr = (pe != null && s != null && s > pe) ? makeProgress(pe, s, nowMin) : { progress: -1, elapsed: "", remaining: "" };
          status = { icon: "cup.and.saucer", text: "Перемена", right: `${l.n}-я в ${fmtMin(s)}`, ...pr };
        }
      } else {
        status = { icon: "checkmark.circle", text: "Пары на сегодня закончились", right: "", progress: -1, elapsed: "", remaining: "" };
      }
    }
  }

  return {
    group,
    weekday: WEEKDAYS[dt.getDay()],
    dateText: `${dt.getDate()} ${MONTHS[dt.getMonth()]}`,
    relative,
    lessons,
    states,
    status,
    pdf: shown.pdf || "",
    message: null
  };
}

function addSymbol(stack, name, size, color) {
  const sym = SFSymbol.named(name);
  if (!sym) return;
  sym.applyFont(Font.mediumSystemFont(size));
  const img = stack.addImage(sym.image);
  img.imageSize = new Size(size, size);
  img.tintColor = color;
}

function drawProgressBar(ratio, width, height, pal) {
  const w = Math.max(40, Math.round(width));
  const h = Math.max(4, Math.round(height));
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
  if (clamped > 0) {
    const fw = Math.max(h, Math.round(w * clamped));
    const fg = new Path();
    fg.addRoundedRect(new Rect(0, 0, fw, h), r, r);
    dc.addPath(fg);
    dc.setFillColor(pal.accentRaw);
    dc.fillPath();
  }
  return dc.getImage();
}

/** Возвращает безопасную внутреннюю ширину виджета под конкретную модель iPhone. */
function widgetInnerWidth(family) {
  let sw = 390;
  try { sw = Math.min(Device.screenSize().width, Device.screenSize().height) || 390; } catch (_) {}
  if (family === "small") {
    if (sw <= 375) return 124;
    if (sw >= 428) return 144;
    return 132;
  }
  if (sw <= 375) return 268;
  if (sw >= 428) return 324;
  return 296;
}

function buildLockScreenWidget(v) {
  const w = new ListWidget();
  w.url = `${PWA_URL}?group=${encodeURIComponent(v.group)}`;
  const h = w.addText(`${v.weekday} · ${v.group}${v.relative ? " · " + v.relative : ""}`);
  h.font = Font.boldSystemFont(12);
  h.lineLimit = 1;
  if (!v.lessons.length) {
    const t = w.addText(v.message || "Пар нет");
    t.font = Font.systemFont(11);
    return w;
  }
  const idx = Math.max(0, v.states.findIndex(s => s === "NOW" || s === "NEXT"));
  const l = v.lessons[idx] || v.lessons[0];
  const s1 = w.addText(`${l.n}. ${l.subject}${l.room ? " (" + l.room + ")" : ""}`);
  s1.font = Font.mediumSystemFont(12);
  s1.lineLimit = 1;
  const tm = (l.times || []).map(x => x.replace(/-/g, "–")).join(" · ");
  const jSuffix = l.jointGroups && l.jointGroups.length ? ` · совм. ${l.jointGroups.join(",")}` : "";
  const s2 = w.addText((tm || `${v.lessons.length} ${pairsWord(v.lessons.length)}`) + jSuffix);
  s2.font = Font.systemFont(11);
  s2.lineLimit = 1;
  return w;
}

function buildWidget(v, family, pal) {
  if (family === "accessoryRectangular") return buildLockScreenWidget(v);

  const w = new ListWidget();
  w.url = `${PWA_URL}?group=${encodeURIComponent(v.group)}`;
  const activeProg = !!(v.status && v.status.progress >= 0);
  w.refreshAfterDate = new Date(Date.now() + (activeProg ? 2 : 15) * 60 * 1000);

  const grad = new LinearGradient();
  grad.colors = [pal.bgTop, pal.bgBot];
  grad.locations = [0, 1];
  grad.startPoint = new Point(0, 0);
  grad.endPoint = new Point(0.4, 1);
  w.backgroundGradient = grad;

  const isSmall = family === "small";
  const isLarge = family === "large";
  const innerW = widgetInnerWidth(family);
  w.setPadding(isSmall ? 11 : 11, isSmall ? 11 : 13, isSmall ? 11 : 11, isSmall ? 11 : 13);

  // ---------- 1. ШАПКА (всегда на всю ширину) ----------
  const head = w.addStack();
  head.layoutHorizontally();
  head.centerAlignContent();
  head.size = new Size(innerW, 0);

  const wdText = isSmall ? v.weekday.slice(0, 9) : v.weekday;
  const dayT = head.addText(wdText);
  dayT.font = Font.boldSystemFont(isSmall ? 14 : 15.5);
  dayT.textColor = pal.text;
  dayT.lineLimit = 1;
  dayT.minimumScaleFactor = 0.78;

  head.addSpacer(5);
  const gPill = head.addStack();
  gPill.layoutHorizontally();
  gPill.centerAlignContent();
  gPill.backgroundColor = pal.accentBg;
  gPill.cornerRadius = 6;
  gPill.setPadding(2, 5, 2, 5);
  const gT = gPill.addText(v.group);
  gT.font = Font.boldSystemFont(9.5);
  gT.textColor = pal.accent;
  gT.lineLimit = 1;

  head.addSpacer();

  if (!isSmall) {
    const dT = head.addText(v.dateText);
    dT.font = Font.mediumSystemFont(10.5);
    dT.textColor = pal.muted;
    dT.lineLimit = 1;
    if (v.relative) {
      head.addSpacer(5);
      const rPill = head.addStack();
      rPill.layoutHorizontally();
      rPill.centerAlignContent();
      rPill.backgroundColor = pal.badge;
      rPill.borderColor = pal.border;
      rPill.borderWidth = 1;
      rPill.cornerRadius = 6;
      rPill.setPadding(2, 6, 2, 6);
      const rT = rPill.addText(v.relative);
      rT.font = Font.semiboldSystemFont(9.5);
      rT.textColor = pal.accent;
      rT.lineLimit = 1;
    }
  }

  // ---------- 2. МАЛЕНЬКИЙ ВИДЖЕТ 2×2 (отдельная чёткая сетка) ----------
  if (isSmall) {
    w.addSpacer(2);
    const dLine = w.addText(`${v.dateText}${v.relative ? " · " + v.relative : ""}`);
    dLine.font = Font.mediumSystemFont(10);
    dLine.textColor = pal.muted;
    dLine.lineLimit = 1;

    w.addSpacer(6);

    if (!v.lessons.length) {
      w.addSpacer();
      const mt = w.addText(v.message || "Пар нет");
      mt.font = Font.mediumSystemFont(11.5);
      mt.textColor = pal.muted;
      w.addSpacer();
      return w;
    }

    const idx = Math.max(0, v.states.findIndex(s => s === "NOW" || s === "NEXT"));
    const l = v.lessons[idx] || v.lessons[0];
    const st = v.states[idx] || "LATER";
    const isNow = st === "NOW";

    const card = w.addStack();
    card.layoutVertically();
    card.size = new Size(innerW, 0);
    card.backgroundColor = isNow ? pal.cardNow : pal.card;
    card.borderColor = isNow ? pal.borderNow : pal.border;
    card.borderWidth = 1;
    card.cornerRadius = 11;
    card.setPadding(7, 8, 7, 8);

    const r1 = card.addStack();
    r1.layoutHorizontally();
    r1.centerAlignContent();
    const num = r1.addText(`${l.n}.`);
    num.font = Font.boldSystemFont(11.5);
    num.textColor = pal.accent;
    r1.addSpacer(4);
    const subj = r1.addText(l.subject);
    subj.font = Font.semiboldSystemFont(11.5);
    subj.textColor = pal.text;
    subj.lineLimit = 1;
    subj.minimumScaleFactor = 0.8;
    r1.addSpacer();

    card.addSpacer(3);
    const tm = (l.times || []).map(x => x.replace(/-/g, "–")).join(" · ");
    const tLine = card.addText(tm || "—");
    tLine.font = Font.systemFont(9.5);
    tLine.textColor = isNow ? pal.accentLt : pal.muted;
    tLine.lineLimit = 1;
    tLine.minimumScaleFactor = 0.85;

    if (l.room || (l.jointGroups && l.jointGroups.length)) {
      card.addSpacer(2);
      const rmRow = card.addStack();
      rmRow.layoutHorizontally();
      rmRow.centerAlignContent();
      if (l.room) {
        addSymbol(rmRow, "door.left.hand.open", 9, pal.accent);
        rmRow.addSpacer(3);
        const rm = rmRow.addText(`каб. ${l.room}`);
        rm.font = Font.mediumSystemFont(9.5);
        rm.textColor = pal.text2;
        rm.lineLimit = 1;
      }
      if (l.jointGroups && l.jointGroups.length) {
        if (l.room) rmRow.addSpacer(4);
        const jt = rmRow.addText(`совм. ${l.jointGroups.join(",")}`);
        jt.font = Font.semiboldSystemFont(9);
        jt.textColor = pal.accent;
        jt.lineLimit = 1;
        jt.minimumScaleFactor = 0.8;
      }
      rmRow.addSpacer();
    }

    if (activeProg) {
      w.addSpacer(6);
      const barImg = w.addImage(drawProgressBar(v.status.progress, innerW, 4, pal));
      barImg.imageSize = new Size(innerW, 4);
      w.addSpacer(3);
      const tr = w.addStack();
      tr.layoutHorizontally();
      tr.size = new Size(innerW, 0);
      const elT = tr.addText(v.status.elapsed.replace("Прошло ", ""));
      elT.font = Font.mediumSystemFont(9);
      elT.textColor = pal.muted;
      elT.lineLimit = 1;
      tr.addSpacer();
      const rmT = tr.addText(v.status.remaining.replace("Осталось ", "ост. "));
      rmT.font = Font.semiboldSystemFont(9);
      rmT.textColor = pal.accent;
      rmT.lineLimit = 1;
    } else {
      w.addSpacer();
    }
    return w;
  }

  // ---------- 3. СТРОКА СТАТУСА (фиксированная ширина innerW, компактная для 4×2) ----------
  if (v.status) {
    w.addSpacer(6);
    const stBox = w.addStack();
    stBox.layoutVertically();
    stBox.size = new Size(innerW, 0);
    stBox.backgroundColor = pal.statusBg;
    stBox.borderColor = pal.border;
    stBox.borderWidth = 1;
    stBox.cornerRadius = 9;
    stBox.setPadding(5, 8, 5, 8);

    const stRow = stBox.addStack();
    stRow.layoutHorizontally();
    stRow.centerAlignContent();
    addSymbol(stRow, v.status.icon, 10.5, pal.accent);
    stRow.addSpacer(5);
    const stTxt = stRow.addText(v.status.text);
    stTxt.font = Font.mediumSystemFont(10.5);
    stTxt.textColor = pal.text2;
    stTxt.lineLimit = 1;
    stTxt.minimumScaleFactor = 0.85;
    stRow.addSpacer();
    if (v.status.right) {
      const rt = stRow.addText(v.status.right);
      rt.font = Font.semiboldSystemFont(10.5);
      rt.textColor = pal.accent;
      rt.lineLimit = 1;
    }

    if (activeProg) {
      stBox.addSpacer(4);
      const barW = innerW - 16;
      const barImg = stBox.addImage(drawProgressBar(v.status.progress, barW, 4, pal));
      barImg.imageSize = new Size(barW, 4);
      if (isLarge && (v.status.elapsed || v.status.remaining)) {
        stBox.addSpacer(3);
        const tr = stBox.addStack();
        tr.layoutHorizontally();
        const elT = tr.addText(v.status.elapsed);
        elT.font = Font.mediumSystemFont(9.5);
        elT.textColor = pal.muted;
        elT.lineLimit = 1;
        tr.addSpacer();
        const rmT = tr.addText(v.status.remaining);
        rmT.font = Font.semiboldSystemFont(9.5);
        rmT.textColor = pal.accent;
        rmT.lineLimit = 1;
      }
    }
  }

  w.addSpacer(6);

  if (!v.lessons.length) {
    w.addSpacer();
    const em = w.addStack();
    em.layoutHorizontally();
    em.centerAlignContent();
    em.size = new Size(innerW, 0);
    em.addSpacer();
    addSymbol(em, "sparkles", 14, pal.accent);
    em.addSpacer(6);
    const mt = em.addText(v.message || "Пар нет");
    mt.font = Font.mediumSystemFont(12);
    mt.textColor = pal.muted;
    em.addSpacer();
    w.addSpacer();
    return w;
  }

  // ---------- 4. СПИСОК ПАР (ровные карточки 100% ширины, без обрезания по высоте) ----------
  // В 4×2 (высота 155 pt) ровно помещаются 2 карточки, в 4×4 (высота 329–354 pt) — до 5–6 карточек
  const maxItems = isLarge ? (activeProg ? 5 : 6) : 2;
  let startIdx = 0;
  if (v.lessons.length > maxItems) {
    const firstActive = v.states.findIndex(s => s !== "PAST");
    if (firstActive > 0) startIdx = Math.min(firstActive, v.lessons.length - maxItems);
  }
  const slice = v.lessons.slice(startIdx, startIdx + maxItems);
  const compact = isLarge && slice.length >= 6;

  slice.forEach((l, offset) => {
    const idx = startIdx + offset;
    const st = v.states[idx] || "LATER";
    const isNow = st === "NOW";
    const isNext = st === "NEXT";
    const isPast = st === "PAST";

    const card = w.addStack();
    card.layoutHorizontally();
    card.centerAlignContent();
    card.size = new Size(innerW, 0);
    card.backgroundColor = isNow ? pal.cardNow : isPast ? pal.cardPast : pal.card;
    card.borderColor = isNow ? pal.borderNow : isNext ? pal.borderNext : pal.border;
    card.borderWidth = 1;
    card.cornerRadius = 10;
    card.setPadding(compact ? 4 : 5, 7, compact ? 4 : 5, 8);

    // Квадратный бейдж с цифрой строго по центру по обеим осям
    const bSize = compact ? 22 : 24;
    const badge = card.addStack();
    badge.layoutHorizontally();
    badge.centerAlignContent();
    badge.size = new Size(bSize, bSize);
    badge.backgroundColor = isNow ? pal.accentRaw : pal.badge;
    badge.cornerRadius = 7;
    badge.addSpacer();
    const nT = badge.addText(String(l.n));
    nT.font = Font.boldSystemFont(compact ? 11 : 12);
    nT.textColor = isNow ? pal.dark : isPast ? pal.dim : pal.accent;
    nT.lineLimit = 1;
    badge.addSpacer();

    card.addSpacer(8);

    const colW = innerW - 15 - bSize - 8;
    const col = card.addStack();
    col.layoutVertically();
    col.size = new Size(colW, 0);

    const r1 = col.addStack();
    r1.layoutHorizontally();
    r1.centerAlignContent();
    r1.size = new Size(colW, 0);
    const sT = r1.addText(l.subject);
    sT.font = Font.semiboldSystemFont(compact ? 11 : 12);
    sT.textColor = isPast ? pal.dim : pal.text;
    sT.lineLimit = 1;
    sT.minimumScaleFactor = 0.80;

    if (l.room) {
      r1.addSpacer(6);
      r1.addSpacer();
      addSymbol(r1, "door.left.hand.open", 9, isPast ? pal.faded : pal.accent);
      r1.addSpacer(2);
      const rmT = r1.addText(l.room);
      rmT.font = Font.semiboldSystemFont(10);
      rmT.textColor = isPast ? pal.dim : pal.text2;
      rmT.lineLimit = 1;
    } else {
      r1.addSpacer();
    }

    col.addSpacer(2);

    const r2 = col.addStack();
    r2.layoutHorizontally();
    r2.centerAlignContent();
    r2.size = new Size(colW, 0);
    const tm = (l.times || []).map(x => x.replace(/-/g, "–")).join(" · ");
    if (tm) {
      addSymbol(r2, "clock", 8.5, isNow || isNext ? pal.accent : isPast ? pal.faded : pal.muted);
      r2.addSpacer(3);
      const tT = r2.addText(tm);
      tT.font = Font.systemFont(9.5);
      tT.textColor = isNow ? pal.accentLt : isPast ? pal.faded : pal.muted;
      tT.lineLimit = 1;
      tT.minimumScaleFactor = 0.85;
    }
    const hasJoint = l.jointGroups && l.jointGroups.length > 0;
    const rightMeta = hasJoint
      ? `совм. ${l.jointGroups.join(",")}`
      : (l.teacher && (isLarge || tm.length < 20) ? l.teacher : "");
    if (rightMeta) {
      r2.addSpacer(6);
      r2.addSpacer();
      const tcT = r2.addText(rightMeta);
      tcT.font = hasJoint ? Font.semiboldSystemFont(9.5) : Font.systemFont(9.5);
      tcT.textColor = isPast ? pal.faded : (hasJoint ? pal.accent : pal.dim);
      tcT.lineLimit = 1;
      tcT.minimumScaleFactor = 0.80;
    } else {
      r2.addSpacer();
    }

    if (offset < slice.length - 1) w.addSpacer(compact ? 4 : 5);
  });

  if (v.lessons.length > startIdx + slice.length) {
    w.addSpacer(3);
    const footRow = w.addStack();
    footRow.layoutHorizontally();
    footRow.size = new Size(innerW, 0);
    const more = footRow.addText(`Ещё ${v.lessons.length - startIdx - slice.length} ${pairsWord(v.lessons.length - startIdx - slice.length)} в расписании`);
    more.font = Font.mediumSystemFont(9.5);
    more.textColor = pal.dim;
    more.lineLimit = 1;
    footRow.addSpacer();
  }

  w.addSpacer();
  return w;
}

async function pickGroupInteractive(data, current, pal) {
  const groups = data && data.groups ? Object.keys(data.groups).sort() : [current];
  const table = new UITable();
  table.showSeparators = true;

  const hdr = new UITableRow();
  hdr.isHeader = true;
  hdr.addText(`Выберите группу (сейчас: ${current})`);
  table.addRow(hdr);

  let chosen = null;
  for (const g of groups) {
    const row = new UITableRow();
    const cell = row.addText(g === current ? `✓  Группа ${g}` : `Группа ${g}`);
    cell.titleColor = g === current ? pal.accent : Color.dynamic(Color.black(), Color.white());
    row.dismissOnSelect = true;
    row.onSelect = () => { chosen = g; };
    table.addRow(row);
  }
  await table.present(false);
  return chosen;
}

async function pickStyleInteractive() {
  const cfg = loadCfg();
  const mode = cfg.themeMode || (cfg.light ? "light" : "dark");
  const modeLbl = { dark: "Тёмная", light: "Светлая", system: "Как в системе", time: "По времени (7:00–20:00)" }[mode] || "Тёмная";
  const a = new Alert();
  a.title = "Оформление виджета";
  const curName = cfg.accent === -1 && cfg.customHex ? cfg.customHex : (ACCENTS[cfg.accent || 0] || ACCENTS[0]).name;
  a.message = `Сейчас: ${modeLbl} · ${curName}`;
  a.addAction("Тема: Тёмная");
  a.addAction("Тема: Светлая");
  a.addAction("Тема: Как в системе (авто)");
  a.addAction("Тема: По времени (7:00–20:00)");
  ACCENTS.forEach(x => a.addAction(`Акцент: ${x.name}`));
  a.addAction("Свой цвет (HEX, например #EF4444)");
  a.addCancelAction("Отмена");
  const idx = await a.presentSheet();
  if (idx === 0) saveCfg({ themeMode: "dark", light: false });
  else if (idx === 1) saveCfg({ themeMode: "light", light: true });
  else if (idx === 2) saveCfg({ themeMode: "system" });
  else if (idx === 3) saveCfg({ themeMode: "time" });
  else if (idx >= 4 && idx < 4 + ACCENTS.length) saveCfg({ accent: idx - 4 });
  else if (idx === 4 + ACCENTS.length) {
    const inp = new Alert();
    inp.title = "Свой цвет (HEX)";
    inp.addTextField("#EF4444", cfg.customHex || "#EF4444");
    inp.addAction("Применить");
    inp.addCancelAction("Отмена");
    if (await inp.presentAlert() === 0) {
      let hex = (inp.textFieldValue(0) || "").trim();
      if (!hex.startsWith("#")) hex = "#" + hex;
      if (/^#[0-9A-Fa-f]{6}$/.test(hex)) saveCfg({ accent: -1, customHex: hex.toUpperCase() });
    }
  }
}

// ---------- точка входа ----------
const paramGroup = (args.widgetParameter || "").trim();
let group = paramGroup || loadSavedGroup();
const { data } = await fetchData();
let pal = makePalette(loadCfg());

if (config.runsInWidget) {
  const view = resolveView(data, group);
  Script.setWidget(buildWidget(view, config.widgetFamily || "medium", pal));
  await checkSelfUpdate(false);
  Script.complete();
} else {
  const view = resolveView(data, group);
  const autoUpd = await checkSelfUpdate(false);
  const alert = new Alert();
  alert.title = `Расписание ЧКПЗ · ${group} (v${SCRIPT_VERSION})`;
  alert.message = autoUpd.status === "updated"
    ? `Виджет автоматически обновлён до v${autoUpd.version}!`
    : "Выберите действие:";
  alert.addAction("Сменить группу");
  alert.addAction("Тема и акцентный цвет");
  alert.addAction("Превью среднего виджета (4×2)");
  alert.addAction("Превью большого виджета (4×4)");
  alert.addAction("Открыть веб-приложение");
  if (view.pdf) alert.addAction(`Официальный PDF (${view.dateText})`);
  alert.addAction("Проверить обновление виджета");
  alert.addCancelAction("Закрыть");
  const idx = await alert.presentSheet();
  const pdfIdx = view.pdf ? 5 : -1;
  const updIdx = view.pdf ? 6 : 5;

  if (idx === 0) {
    const picked = await pickGroupInteractive(data, group, pal);
    if (picked) {
      group = picked;
      saveGroup(group);
      await buildWidget(resolveView(data, group), "medium", pal).presentMedium();
    }
  } else if (idx === 1) {
    await pickStyleInteractive();
    pal = makePalette(loadCfg());
    await buildWidget(resolveView(data, group), "medium", pal).presentMedium();
  } else if (idx === 2) {
    await buildWidget(view, "medium", pal).presentMedium();
  } else if (idx === 3) {
    await buildWidget(view, "large", pal).presentLarge();
  } else if (idx === 4) {
    Safari.open(`${PWA_URL}?group=${encodeURIComponent(group)}`);
  } else if (idx === pdfIdx) {
    Safari.open(view.pdf);
  } else if (idx === updIdx) {
    const res = await checkSelfUpdate(true);
    const info = new Alert();
    info.title = "Обновление виджета";
    info.message = res.status === "updated"
      ? `Обновлено до v${res.version}! Запустите скрипт ещё раз или обновите виджет.`
      : res.status === "latest"
        ? `Установлена последняя версия (v${SCRIPT_VERSION}).`
        : "Не удалось проверить обновления (проверьте интернет).";
    info.addAction("ОК");
    await info.presentAlert();
  }
  Script.complete();
}
