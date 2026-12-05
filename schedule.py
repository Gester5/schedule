#!/usr/bin/env python3
"""Скачивает PDF-расписания с kchkpz.susu.ru, извлекает расписание для ВСЕХ групп
(с учётом вертикально и горизонтально объединённых ячеек) и пишет schedule.json."""
import io, json, re, sys, datetime as dt
from urllib.parse import urljoin

DEFAULT_GROUP = "182"
PAGE = "https://kchkpz.susu.ru/raspisanie-zanyatiy/"

MONTHS = {"января": 1, "февраля": 2, "марта": 3, "апреля": 4, "мая": 5, "июня": 6,
          "июля": 7, "августа": 8, "сентября": 9, "октября": 10, "ноября": 11, "декабря": 12}
WEEKDAYS = ["Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"]

# --- расписание звонков (номер пары -> список "начало-конец") ---
REGULAR = {  # пн, ср, чт, пт
    1: ["8:30-9:15", "9:20-10:05"], 2: ["10:25-11:10", "11:15-12:00"],
    3: ["12:30-13:15", "13:20-14:05"], 4: ["14:15-15:00", "15:05-15:50"],
    5: ["16:00-16:45", "16:50-17:35"], 6: ["17:40-18:25", "18:30-19:15"]}
SHORT = {  # суббота
    1: ["8:30-9:00", "9:05-9:35"], 2: ["9:40-10:10", "10:15-10:45"],
    3: ["11:25-11:55", "12:00-12:30"], 4: ["12:35-13:05", "13:10-13:40"],
    5: ["13:45-14:15", "14:20-14:50"], 6: ["14:55-15:25", "15:30-16:00"]}
TUESDAY = {  # вторник: одна «большая» пара
    0: ["8:30-9:15", "9:20-10:05"],
    1: ["10:15-11:15"], 2: ["11:25-12:25"], 3: ["13:05-14:05"],
    4: ["14:15-15:15"], 5: ["15:25-16:25"], 6: ["16:35-17:35"]}

def bells_for(d):
    return {1: TUESDAY, 5: SHORT}.get(d.weekday(), REGULAR)

TEACHER = re.compile(r"([А-ЯЁ][а-яё\-]+)\s+[А-ЯЁ]\.\s?[А-ЯЁ]\.?$")
GROUP_RE = re.compile(r"^\d{2,4}[А-ЯЁа-яё\-/]*$")

def clean(s):
    return re.sub(r"\s+", " ", (s or "").replace("\n", " ")).strip()

def clean_room(s):
    return re.sub(r"\s*\.\s*", ".", clean(s))

def split_subject(text):
    text = clean(text)
    m = TEACHER.search(text)
    if not m:
        return text, ""
    return text[:m.start()].strip(), text[m.start():].strip()

def cell_text(page, bbox, cache):
    if bbox not in cache:
        cache[bbox] = clean(page.within_bbox(bbox).extract_text() or "")
    return cache[bbox]

def parse_pdf_all(data):
    """Возвращает dict: group_name -> list[lesson_dict] с поддержкой объединённых ячеек."""
    import pdfplumber
    by_group = {}
    with pdfplumber.open(io.BytesIO(data) if isinstance(data, bytes) else data) as pdf:
        for page in pdf.pages:
            tcache = {}
            for table in page.find_tables():
                if not table.rows:
                    continue
                hdr_cells = [c for c in table.rows[0].cells if c is not None]
                # Заголовочные ячейки групп (невысокие ячейки первой строки; вертикальная дата/день недели выше 40pt)
                short_hdr = [c for c in hdr_cells if c[3] - c[1] < 40]
                if not short_hdr:
                    continue
                hdr_bottom = max(c[3] for c in short_hdr)
                group_boxes = []
                for c in short_hdr:
                    val = cell_text(page, c, tcache)
                    if val and GROUP_RE.fullmatch(val):
                        group_boxes.append((val, c))
                if not group_boxes:
                    continue

                # Строки с номерами пар (0..9) по их точным вертикальным границам
                num_rows = []
                for r in table.rows[1:]:
                    for c in r.cells[:3]:
                        if c is None:
                            continue
                        val = re.sub(r"\s+", "", cell_text(page, c, tcache))
                        if re.fullmatch(r"\d", val):
                            num_rows.append((int(val), c))
                            break

                body_cells = [c for c in table.cells if c[1] >= hdr_bottom - 2]

                for g, (gx0, _, gx1, _) in group_boxes:
                    lessons = by_group.setdefault(g, {})
                    for n, (_, ry0, _, ry1) in num_rows:
                        ymid = (ry0 + ry1) / 2.0
                        # Все ячейки таблицы, перекрывающие строку ymid и колонку группы [gx0, gx1]
                        hits = [
                            c for c in body_cells
                            if c[1] - 1.0 <= ymid <= c[3] + 1.0
                            and min(c[2], gx1) - max(c[0], gx0) > 2.0
                        ]
                        if not hits:
                            continue
                        hits.sort(key=lambda c: (round(c[0], 1), round(c[1], 1)))
                        text = cell_text(page, hits[0], tcache)
                        if not text:
                            continue
                        room = clean_room(cell_text(page, hits[1], tcache)) if len(hits) >= 2 else ""
                        subj, teacher = split_subject(text)
                        lessons[n] = {"n": n, "subject": subj, "teacher": teacher, "room": room}

    return {g: [ls[k] for k in sorted(ls)] for g, ls in by_group.items()}

def build_day_all(date, data, pdf_url=""):
    bells = bells_for(date)
    wd = WEEKDAYS[date.weekday()]
    iso = date.isoformat()
    parsed = parse_pdf_all(data)
    out = {}
    for g, lessons in parsed.items():
        for l in lessons:
            l["times"] = bells.get(l["n"], [])
        out[g] = {"date": iso, "weekday": wd, "pdf": pdf_url, "lessons": lessons}
    return out

def main():
    import requests
    from bs4 import BeautifulSoup
    r = requests.get(PAGE, timeout=30, headers={"User-Agent": "Mozilla/5.0"})
    r.raise_for_status()
    soup = BeautifulSoup(r.text, "html.parser")
    per_date = {}
    for a in soup.find_all("a", href=True):
        m = re.search(r"на\s+(\d{1,2})\s+([а-яёА-ЯЁ]+)\s+(\d{4})", a.get_text(" ", strip=True), re.I)
        if not m:
            continue
        month_name = m.group(2).lower()
        if month_name not in MONTHS:
            continue
        d = dt.date(int(m.group(3)), MONTHS[month_name], int(m.group(1)))
        try:
            pdf_url = urljoin(PAGE, a["href"])
            pdf = requests.get(pdf_url, timeout=60,
                               headers={"User-Agent": "Mozilla/5.0"})
            pdf.raise_for_status()
            per_date[d] = build_day_all(d, pdf.content, pdf_url)
        except Exception as e:
            print("пропуск", d, e, file=sys.stderr)

    # Подмешиваем прошлые дни текущей и прошлой недели из существующего schedule.json,
    # чтобы статистика «Эта неделя» всегда хранила все 6 учебных дней (даже когда сайт удаляет старые PDF).
    import os
    today = dt.date.today()
    monday_this_week = today - dt.timedelta(days=today.weekday())
    keep_from = (monday_this_week - dt.timedelta(days=7)).isoformat()

    merged = {}
    if os.path.isfile("schedule.json"):
        try:
            with open("schedule.json", encoding="utf-8") as f:
                old_payload = json.load(f)
            old_groups = old_payload.get("groups") or {}
            if not old_groups and old_payload.get("days"):
                old_groups = {old_payload.get("group", DEFAULT_GROUP): old_payload["days"]}
            for g, old_days in old_groups.items():
                g_map = merged.setdefault(g, {})
                for d_obj in old_days or []:
                    iso_d = d_obj.get("date", "")
                    if iso_d >= keep_from:
                        g_map[iso_d] = d_obj
        except Exception as e:
            print("архив не прочитан:", e, file=sys.stderr)

    for d, day_map in per_date.items():
        iso_d = d.isoformat()
        for g, d_obj in day_map.items():
            merged.setdefault(g, {})[iso_d] = d_obj

    all_groups = sorted(merged)
    groups_data = {
        g: [merged[g][iso_d] for iso_d in sorted(merged[g]) if iso_d >= keep_from]
        for g in all_groups
    }
    all_dates = sorted({d_obj["date"] for ds in groups_data.values() for d_obj in ds})

    updated = dt.datetime.now(dt.timezone.utc).isoformat().replace("+00:00", "Z")
    payload = {
        "group": DEFAULT_GROUP,
        "updated": updated,
        "days": groups_data.get(DEFAULT_GROUP, []),
        "groups": groups_data,
    }
    with open("schedule.json", "w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False, separators=(",", ":"))
    if os.path.isdir("docs"):
        with open(os.path.join("docs", "schedule.json"), "w", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, separators=(",", ":"))
    print(f"дней: {len(all_dates)}, групп: {len(all_groups)}")

if __name__ == "__main__":
    main()
