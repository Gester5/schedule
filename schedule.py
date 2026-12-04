#!/usr/bin/env python3
"""Скачивает PDF-расписания с kchkpz.susu.ru, достаёт колонку одной группы
и пишет schedule.json (для виджета)."""
import io, json, re, sys, datetime as dt
from urllib.parse import urljoin

GROUP = "182"
PAGE = "https://kchkpz.susu.ru/raspisanie-zanyatiy/"

MONTHS = {"января":1,"февраля":2,"марта":3,"апреля":4,"мая":5,"июня":6,"июля":7,
          "августа":8,"сентября":9,"октября":10,"ноября":11,"декабря":12}
WEEKDAYS = ["Понедельник","Вторник","Среда","Четверг","Пятница","Суббота","Воскресенье"]

# --- расписание звонков (номер пары -> список "начало-конец") ---
REGULAR = {  # пн, ср, чт, пт
 1:["8:30-9:15","9:20-10:05"], 2:["10:25-11:10","11:15-12:00"],
 3:["12:30-13:15","13:20-14:05"], 4:["14:15-15:00","15:05-15:50"],
 5:["16:00-16:45","16:50-17:35"], 6:["17:40-18:25","18:30-19:15"]}
SHORT = {  # суббота
 1:["8:30-9:00","9:05-9:35"], 2:["9:40-10:10","10:15-10:45"],
 3:["11:25-11:55","12:00-12:30"], 4:["12:35-13:05","13:10-13:40"],
 5:["13:45-14:15","14:20-14:50"], 6:["14:55-15:25","15:30-16:00"]}
TUESDAY = {  # вторник: одна «большая» пара
 0:["8:30-9:15","9:20-10:05"],
 1:["10:15-11:15"], 2:["11:25-12:25"], 3:["13:05-14:05"],
 4:["14:15-15:15"], 5:["15:25-16:25"], 6:["16:35-17:35"]}

def bells_for(d):
    wd = d.weekday()
    return {1: TUESDAY, 5: SHORT}.get(wd, REGULAR)

TEACHER = re.compile(r"([А-ЯЁ][а-яё\-]+)\s+[А-ЯЁ]\.\s?[А-ЯЁ]\.?$")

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

def parse_pdf(data, group=GROUP):
    import pdfplumber
    lessons = {}
    with pdfplumber.open(io.BytesIO(data) if isinstance(data, bytes) else data) as pdf:
        for page in pdf.pages:
            for table in page.extract_tables():
                col = None
                for row in table:
                    # строка заголовка: ищем номер группы
                    for i, c in enumerate(row):
                        if clean(c) == group:
                            col = i
                    if col is not None and any(clean(c) == group for c in row):
                        continue
                    if col is None:
                        continue
                    n = next((int(clean(c)) for c in row[:3] if re.fullmatch(r"\d", clean(c))), None)
                    if n is None or col >= len(row):
                        continue
                    text = clean(row[col])
                    if not text:
                        continue
                    room = clean_room(row[col + 1] if col + 1 < len(row) else "")
                    subj, teacher = split_subject(text)
                    lessons[n] = {"n": n, "subject": subj, "teacher": teacher, "room": room}
    return [lessons[k] for k in sorted(lessons)]

def build_day(date, data, group=GROUP):
    bells = bells_for(date)
    out = parse_pdf(data, group)
    for l in out:
        l["times"] = bells.get(l["n"], [])
    return {"date": date.isoformat(), "weekday": WEEKDAYS[date.weekday()], "lessons": out}

def main():
    import requests
    from bs4 import BeautifulSoup
    r = requests.get(PAGE, timeout=30, headers={"User-Agent": "Mozilla/5.0"})
    r.raise_for_status()
    soup = BeautifulSoup(r.text, "html.parser")
    days_by_date = {}
    for a in soup.find_all("a", href=True):
        m = re.search(r"на\s+(\d{1,2})\s+([а-яёА-ЯЁ]+)\s+(\d{4})", a.get_text(" ", strip=True), re.I)
        if not m:
            continue
        month_name = m.group(2).lower()
        if month_name not in MONTHS:
            continue
        d = dt.date(int(m.group(3)), MONTHS[month_name], int(m.group(1)))
        try:
            pdf = requests.get(urljoin(PAGE, a["href"]), timeout=60,
                               headers={"User-Agent": "Mozilla/5.0"})
            pdf.raise_for_status()
            days_by_date[d] = build_day(d, pdf.content)
        except Exception as e:
            print("пропуск", d, e, file=sys.stderr)
    days = [days_by_date[k] for k in sorted(days_by_date)]
    updated = dt.datetime.now(dt.timezone.utc).isoformat().replace("+00:00", "Z")
    with open("schedule.json", "w", encoding="utf-8") as f:
        json.dump({"group": GROUP, "updated": updated, "days": days},
                  f, ensure_ascii=False, indent=1)
    print("дней:", len(days))

if __name__ == "__main__":
    main()
