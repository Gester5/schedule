# ☁️ Cloudflare Worker + 🤖 Telegram-бот для чатов и Mini App (бесплатно, 24/7, без VPS)

Один бесплатный **Cloudflare Worker** (тариф Free: **100 000 запросов в день**, без оплаты и без сервера/VPS) решает сразу три задачи:
1. **Telegram-бот для групповых чатов и лички** (`/tg/webhook`) — добавьте бота в чат группы и пишите `@<username_бота> <вопрос>` (или команды `/today`, `/tomorrow`, `/week`, `/bells`, `/ai`, `/grades`, `/hw`, `/edu`, `/me`, `/app`, `/group`, `/notify`, `/unlink`). Можно прикреплять фото к вопросу!
2. **Личный анализ СГО и Электронного ЮУрГУ через Telegram Mini App** (`/tg/sync-profile`, `/tg/profile-status`, `/tg/unlink`) — когда участник чата открывает Mini App и входит в Сетевой город (`poo.susu.ru`) и/или Электронный ЮУрГУ (`edu.susu.ru`), снимок его оценок, ДЗ, долгов и курсов автоматически синхронизируется с ботом с криптографической проверкой Telegram `initData` (HMAC-SHA256). **Логины и пароли на сервер НЕ отправляются и НЕ сохраняются.** Если участник ещё не вошёл — бот сразу объяснит точную ошибку и причину, и даст кнопку для входа.
3. **Мост для Сетевого города (`poo.susu.ru`) и Электронного ЮУрГУ (`edu.susu.ru`)** (`/sgo/*`, `/edu/*`) + **резервный ИИ** (`/ai/chat`) для iPhone / Web / Telegram Mini App.

---

## Быстрая активация за 3 минуты (отдельный хостинг НЕ нужен!)

> Воркер уже развёрнут бесплатно на Cloudflare (`https://chkpz-schedule-worker.chkpz-schedule.workers.dev`) с привязанными `BOT_KV`, `AI` и Cron `*/10 * * * *`. Достаточно создать бота в `@BotFather` и добавить токен в секреты воркера!

### Шаг 1. Создай Telegram-бота в `@BotFather`
1. Открой [@BotFather](https://t.me/BotFather) в Telegram и отправь `/newbot`.
2. Придумай имя (например, `Расписание ЧКПЗ`) и username (например, `chkpz_schedule_bot`).
3. Скопируй выданный **токен** (`123456:ABC-DEF...`).
4. **Обязательно для групповых чатов (`@username_бота <вопрос>`) и кнопок Mini App:**
   - В `@BotFather` → `/mybots` → твой бот → **Bot Settings → Group Privacy → Turn off** (иначе Telegram не доставляет обычные сообщения с `@упоминанием` в группе не-админам! Сам бот в коде строго игнорирует посторонний флуд и отвечает только на `@username`, Reply на себя и `/команды`).
   - В `@BotFather` → `/mybots` → твой бот → **Bot Settings → Configure Mini App → Enable Mini App** и укажи URL `https://gester5.github.io/schedule/?tg=1` (чтобы кнопки `t.me/<бот>?startapp=...` в групповых чатах сразу открывали Mini App).
   - Убедись, что **Allow Groups** включено (по умолчанию включено).

### Шаг 2. Добавь токен в секреты Cloudflare Worker
Через панель Cloudflare Dashboard (**Workers & Pages → `chkpz-schedule-worker` → Settings → Variables and Secrets → Add** тип **Secret**) или через терминал:
```bash
cd cloudflare
npx wrangler secret put TG_BOT_TOKEN
npx wrangler secret put TG_WEBHOOK_SECRET
npx wrangler deploy
```
*(Если разворачиваешь с нуля на новом аккаунте: создай KV namespace `BOT_KV`, привяжи `BOT_KV` и `AI`, и добавь Cron `*/10 * * * *` — всё это уже описано в `wrangler.toml`.)*

### Шаг 3. Активируй webhook, меню и команды в 1 клик
Открой в браузере ссылку (подставь свой `TG_WEBHOOK_SECRET`):
```text
https://chkpz-schedule-worker.chkpz-schedule.workers.dev/tg/setup?secret=<твой_TG_WEBHOOK_SECRET>
```
Если в ответе `"ok": true` — **бот и Mini App готовы!**
- В личке с ботом появится синяя кнопка **«Расписание»** (открывает Telegram Mini App `https://gester5.github.io/schedule/?tg=1`).
- В любой группе: добавь бота в чат → напиши `@<username_бота> какие у меня оценки и долги?` или `@<username_бота> что завтра по парам?` или `/today`, `/week`, `/grades`, `/hw`, `/edu`.

---

## Команды бота
- `@<bot> <вопрос>` (или Reply на сообщение бота, можно с фото) — умный ИИ-ответ по расписанию, Сетевому городу и Эл. ЮУрГУ спрашивающего
- `/today` · `/tomorrow` · `/week` — расписание на сегодня, завтра или всю неделю
- `/bells` — звонки (будни, вторник 60 мин, суббота)
- `/grades` · `/hw` · `/edu` — личные оценки/долги СГО, домашка и курсы Эл. ЮУрГУ (с проверкой входа и диагностикой ошибок)
- `/ai <вопрос>` — прямой вопрос к ИИ-ассистенту
- `/group 182` — выбрать группу для чата или лички
- `/me` — статус привязки СГО и Эл. ЮУрГУ
- `/app` — открыть Telegram Mini App
- `/notify on|off` — уведомления о заменах и парах (в личке)
- `/unlink` — удалить свой снимок данных из бота
