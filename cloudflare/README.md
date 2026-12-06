# ☁️ Cloudflare Worker + 🤖 Telegram Mini App бот (бесплатно, 24/7, без ПК)

Один бесплатный **Cloudflare Worker** (тариф Free: **100 000 запросов в день**, карта не нужна) решает сразу две задачи:
1. **Мост для настоящего Сетевого города (`poo.susu.ru`) на iPhone / Web / Telegram Mini App** (`/sgo/*`) — строгий allowlist только на `poo.susu.ru`, без хранения паролей и без логов.
2. **Серверлесс Telegram-бот с кнопкой Mini App** (`/tg/webhook`) — одногруппники открывают расписание и СГО прямо внутри Telegram в 1 клик, без App Store и без ПК, а также могут писать `/today`, `/tomorrow`, `/bells`, `/group`.

---

## Быстрая установка за 3 минуты (даже с телефона, без ПК)

### Шаг 1. Создай Telegram-бота в `@BotFather`
1. Открой [@BotFather](https://t.me/BotFather) в Telegram и отправь `/newbot`.
2. Придумай имя (например, `Расписание ЧКПЗ`) и username (например, `chkpz_schedule_bot`).
3. Скопируй выданный **токен** (`123456:ABC-DEF...`).

### Шаг 2. Задеплой бесплатный Cloudflare Worker
1. Зайди на https://dash.cloudflare.com (бесплатная регистрация, карта не нужна).
2. В левом меню выбери **Workers & Pages** → **Create** → **Create Worker** → назови `chkpz-schedule-worker` → **Deploy**.
3. Нажми **Edit code**, удали стартовый шаблон и вставь весь код из [`worker.js`](worker.js) → **Deploy**.
4. Открой вкладку **Settings → Variables and Secrets** у этого воркера и добавь 2 секрета (тип **Secret**):
   - `TG_BOT_TOKEN` = токен от `@BotFather`
   - `TG_WEBHOOK_SECRET` = любое случайное слово/пароль (например, `chkpz2026secret`)
5. *(Опционально — для сохранения выбранной группы и пуш-уведомлений в Telegram)*:
   - В **Storage & Databases → KV** создай namespace `BOT_KV` → привяжи его к воркеру в **Settings → Bindings** с именем `BOT_KV`.
   - В **Settings → Trigger Events → Cron Triggers** добавь `*/10 * * * *` (проверка замен и напоминания за 10 мин до пары).

### Шаг 3. Активируй бота в 1 клик
Открой в браузере ссылку (подставь адрес своего воркера и свой секрет):
```text
https://chkpz-schedule-worker.<твой-субдомен>.workers.dev/tg/setup?secret=chkpz2026secret
```
Если в ответе `"ok": true` — **всё готово!**
- В Telegram-боте автоматически появится синяя кнопка **«Расписание»** в левом нижнем углу и все команды (`/start`, `/today`, `/tomorrow`, `/bells`, `/group`, `/notify`).
- При открытии Mini App из бота адрес твоего Cloudflare Worker автоматически передаётся в `?sgoProxy=...`, поэтому **настоящий Сетевой город на iPhone сразу заработает у каждого, кто откроет бота**!

### Шаг 4. (По желанию) Вшить адрес воркера в сайт для тех, кто заходит не через Telegram
В `docs/index.html` в константе `DEFAULT_SGO_PROXY` можно указать `https://chkpz-schedule-worker.<твой-субдомен>.workers.dev` — тогда прямой вход в СГО заработает и при открытии `gester5.github.io/schedule/` напрямую в Safari/PWA (а можно также ввести его прямо на экране входа в «Сетевой город» → «Настроить сервер-мост»).

---

## Альтернатива: деплой через терминал (Wrangler CLI)
```bash
cd cloudflare
npx wrangler login
npx wrangler secret put TG_BOT_TOKEN
npx wrangler secret put TG_WEBHOOK_SECRET
npx wrangler deploy
```
