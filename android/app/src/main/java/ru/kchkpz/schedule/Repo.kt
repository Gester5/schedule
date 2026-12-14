package ru.kchkpz.schedule

import android.content.Context
import android.content.res.Configuration
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class Lesson(
    val n: Int,
    val subject: String,
    val room: String,
    val teacher: String,
    val times: List<String>,
    val jointGroups: List<String> = emptyList()
) {
    /** Половинки пары как пары времени (начало, конец). */
    val halves: List<Pair<LocalTime, LocalTime>> by lazy {
        times.mapNotNull { t ->
            val p = t.split('–', '-')
            if (p.size != 2) return@mapNotNull null
            val a = Repo.parseTime(p[0]) ?: return@mapNotNull null
            val b = Repo.parseTime(p[1]) ?: return@mapNotNull null
            a to b
        }
    }
    val start: LocalTime? get() = halves.firstOrNull()?.first
    val end: LocalTime? get() = halves.lastOrNull()?.second
    val isJoint: Boolean get() = jointGroups.isNotEmpty()
    fun jointLabel(): String =
        if (jointGroups.isEmpty()) "" else "Совмещённая пара · с гр. ${jointGroups.joinToString(", ")}"
    fun jointShort(): String =
        if (jointGroups.isEmpty()) "" else "Совмещённая · с гр. ${jointGroups.joinToString(", ")}"
}

data class Day(val date: LocalDate, val lessons: List<Lesson>, val pdfUrl: String = "")

data class SearchHit(
    val date: LocalDate,
    val group: String,
    val lesson: Lesson,
    val isNow: Boolean,
    val isPast: Boolean
)

data class CustomReminder(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val dateIso: String, // YYYY-MM-DD (пусто, если daily = true)
    val daily: Boolean,
    val label: String
)

data class PersonalEvent(
    val id: Int,
    val dateIso: String, // YYYY-MM-DD
    val hour: Int,
    val minute: Int,
    val title: String,
    val place: String = ""
) {
    val minutesOfDay: Int get() = hour * 60 + minute
    val timeText: String get() = "%02d:%02d".format(hour, minute)
}

data class SubjectStat(val subject: String, val count: Int, val minutes: Int)

data class DayLoadStat(
    val date: LocalDate,
    val lessonsCount: Int,
    val studyMinutes: Int,
    val isToday: Boolean,
    val isPast: Boolean
)

data class StudyStats(
    val group: String,
    val daysCount: Int,
    val totalLessons: Int,
    val completedLessons: Int,
    val studyMinutes: Int,
    val collegeSpanMinutes: Int,
    val busiestDay: DayLoadStat?,
    val lightestDay: DayLoadStat?,
    val dayLoads: List<DayLoadStat>,
    val topSubjects: List<SubjectStat>,
    val topRooms: List<Pair<String, Int>>,
    val topTeachers: List<Pair<String, Int>>,
    val hasThisWeek: Boolean,
    val hasNextWeek: Boolean,
    val allDaysCount: Int
)

data class BellSlot(
    val n: Int,
    val times: List<String>,
    val breakAfter: String? = null,
    val isBigBreak: Boolean = false
)

enum class LessonState { PAST, NOW, NEXT, LATER }

enum class StatusKind { NOW, BREAK, BEFORE, DAY, DONE }

/** Строка состояния: текст слева, акцент справа, прогресс 0..1000 (-1 = скрыть) и «Прошло / Осталось». */
data class Status(
    val kind: StatusKind,
    val text: String,
    val right: String,
    val progress: Int = -1,
    val elapsed: String = "",
    val remaining: String = ""
)

data class DayView(
    val date: LocalDate?,
    val weekday: String,
    val dateText: String,
    val relative: String?,
    val lessons: List<Lesson>,
    val states: List<LessonState>,
    val status: Status?,
    val message: String?,
    val redrawAt: LocalDateTime?,
    val isAuto: Boolean = true,
    val isSample: Boolean = false,
    val group: String = Repo.DEFAULT_GROUP,
    val pdfUrl: String = "",
    val prevDate: LocalDate? = null,
    val nextDate: LocalDate? = null,
    val navDates: List<LocalDate> = emptyList()
)

object Repo {
    const val DEFAULT_URL = "https://chkpz-schedule.netlify.app/schedule.json"
    private val MIRROR_URLS = listOf(
        DEFAULT_URL,
        "https://gester5.github.io/schedule/schedule.json",
        "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json",
        "https://github.com/Gester5/schedule/raw/main/schedule.json",
        "https://cdn.jsdelivr.net/gh/Gester5/schedule@main/schedule.json"
    )
    const val DEFAULT_GROUP = "182"
    private const val PREFS = "schedule"

    /** Сколько живёт ручной выбор дня в виджете, потом виджет сам возвращается к «сейчас». */
    const val SELECTION_TTL_MS = 5L * 60 * 1000

    private val MONTHS = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )
    private val WEEKDAYS = arrayOf(
        "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"
    )
    private val WEEKDAYS_SHORT = arrayOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

    val BELLS_REGULAR = listOf(
        BellSlot(1, listOf("8:30–9:15", "9:20–10:05"), "Перемена · 20 мин"),
        BellSlot(2, listOf("10:25–11:10", "11:15–12:00"), "Большая перемена · 30 мин", isBigBreak = true),
        BellSlot(3, listOf("12:30–13:15", "13:20–14:05"), "Перемена · 10 мин"),
        BellSlot(4, listOf("14:15–15:00", "15:05–15:50"), "Перемена · 10 мин"),
        BellSlot(5, listOf("16:00–16:45", "16:50–17:35"), "Перемена · 5 мин"),
        BellSlot(6, listOf("17:40–18:25", "18:30–19:15"))
    )

    val BELLS_TUESDAY = listOf(
        BellSlot(0, listOf("8:30–9:15", "9:20–10:05"), "Перемена · 10 мин"),
        BellSlot(1, listOf("10:15–11:15"), "Перемена · 10 мин"),
        BellSlot(2, listOf("11:25–12:25"), "Большая перемена · 40 мин", isBigBreak = true),
        BellSlot(3, listOf("13:05–14:05"), "Перемена · 10 мин"),
        BellSlot(4, listOf("14:15–15:15"), "Перемена · 10 мин"),
        BellSlot(5, listOf("15:25–16:25"), "Перемена · 10 мин"),
        BellSlot(6, listOf("16:35–17:35"))
    )

    val BELLS_SHORT = listOf(
        BellSlot(1, listOf("8:30–9:00", "9:05–9:35"), "Перемена · 5 мин"),
        BellSlot(2, listOf("9:40–10:10", "10:15–10:45"), "Большая перемена · 40 мин", isBigBreak = true),
        BellSlot(3, listOf("11:25–11:55", "12:00–12:30"), "Перемена · 5 мин"),
        BellSlot(4, listOf("12:35–13:05", "13:10–13:40"), "Перемена · 5 мин"),
        BellSlot(5, listOf("13:45–14:15", "14:20–14:50"), "Перемена · 5 мин"),
        BellSlot(6, listOf("14:55–15:25", "15:30–16:00"))
    )

    // Кэш разобранного JSON в памяти (чтобы не парсить повторно)
    @Volatile private var cachedRaw: String? = null
    @Volatile private var cachedGroups: Map<String, List<Day>>? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, 0)

    fun url(c: Context): String {
        val u = prefs(c).getString("url", "") ?: ""
        return if (u.isBlank()) DEFAULT_URL else u
    }

    // ---------- выбор группы ----------

    fun group(c: Context): String {
        val g = prefs(c).getString("group", DEFAULT_GROUP) ?: DEFAULT_GROUP
        return if (g.isBlank()) DEFAULT_GROUP else g
    }

    fun hasChosenGroup(c: Context): Boolean {
        val p = prefs(c)
        return p.getBoolean("group_picked", false) || p.contains("group")
    }

    fun markGroupPicked(c: Context) {
        prefs(c).edit().putBoolean("group_picked", true).apply()
    }

    fun setGroup(c: Context, g: String) {
        prefs(c).edit()
            .putString("group", g.trim().ifBlank { DEFAULT_GROUP })
            .putBoolean("group_picked", true)
            .remove("sel_date")
            .remove("sel_ts")
            .apply()
    }

    fun availableGroups(c: Context): List<String> {
        val map = loadAllGroups(c)
        if (!map.isNullOrEmpty()) return map.keys.sorted()
        return listOf(group(c))
    }

    // ---------- настройки оформления виджета ----------

    /** Прозрачность фона виджета в процентах: 35 (стекло) .. 100 (глубокий неон). */
    fun bgAlpha(c: Context): Int = prefs(c).getInt("bg_alpha", 92).coerceIn(35, 100)
    fun setBgAlpha(c: Context, pct: Int) {
        prefs(c).edit().putInt("bg_alpha", pct.coerceIn(35, 100)).apply()
    }

    /** Размер шрифта в виджете: 0 = компактный, 1 = обычный, 2 = крупный. */
    fun textScale(c: Context): Int = prefs(c).getInt("text_scale", 1).coerceIn(0, 2)
    fun setTextScale(c: Context, scale: Int) {
        prefs(c).edit().putInt("text_scale", scale.coerceIn(0, 2)).apply()
    }

    /** Показывать ли фамилию преподавателя в карточках виджета. */
    fun showTeacher(c: Context): Boolean = prefs(c).getBoolean("show_teacher", true)
    fun setShowTeacher(c: Context, show: Boolean) {
        prefs(c).edit().putBoolean("show_teacher", show).apply()
    }

    const val THEME_DARK = 0
    const val THEME_LIGHT = 1
    const val THEME_SYSTEM = 2
    const val THEME_TIME = 3

    /** Режим темы: 0 = Тёмная, 1 = Светлая, 2 = Как в системе, 3 = По времени (7:00–20:00 светлая). */
    fun themeMode(c: Context): Int {
        val p = prefs(c)
        if (p.contains("theme_mode")) {
            try {
                return p.getInt("theme_mode", THEME_DARK).coerceIn(0, 3)
            } catch (_: Exception) {
                val raw = try { p.getString("theme_mode", null) } catch (_: Exception) { null }
                val migrated = when (raw?.trim()?.lowercase()) {
                    "light", "1" -> THEME_LIGHT
                    "system", "2" -> THEME_SYSTEM
                    "time", "3" -> THEME_TIME
                    else -> THEME_DARK
                }
                p.edit()
                    .putInt("theme_mode", migrated)
                    .putBoolean("light_theme", migrated == THEME_LIGHT)
                    .apply()
                return migrated
            }
        }
        val isLight = try { p.getBoolean("light_theme", false) } catch (_: Exception) { false }
        return if (isLight) THEME_LIGHT else THEME_DARK
    }

    fun setThemeMode(c: Context, mode: Int) {
        val m = mode.coerceIn(0, 3)
        prefs(c).edit()
            .putInt("theme_mode", m)
            .putBoolean("light_theme", m == THEME_LIGHT)
            .apply()
    }

    /** Итоговая эффективная светлая/тёмная тема с учётом системы или времени суток. */
    fun lightTheme(c: Context): Boolean = when (themeMode(c)) {
        THEME_DARK -> false
        THEME_LIGHT -> true
        THEME_SYSTEM -> {
            val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            night != Configuration.UI_MODE_NIGHT_YES
        }
        THEME_TIME -> LocalTime.now().hour in 7..19
        else -> false
    }

    fun setLightTheme(c: Context, light: Boolean) {
        setThemeMode(c, if (light) THEME_LIGHT else THEME_DARK)
    }

    /** Активный живой анимированный фон ("" = выкл, "particles", "ocean", "aurora", "sunset", "stars"). */
    fun liveBg(c: Context): String {
        val id = prefs(c).getString("live_bg", "") ?: ""
        return if (CustomBg.LIVE_BGS.any { it.id == id }) id else ""
    }
    fun setLiveBg(c: Context, id: String) {
        prefs(c).edit().putString("live_bg", id).apply()
    }

    /** Индекс акцентной палитры: 0..4 пресеты (4=Красный), -1 = свой цвет. */
    fun accentIdx(c: Context): Int = prefs(c).getInt("accent_idx", 0).coerceIn(-1, 4)
    fun setAccentIdx(c: Context, idx: Int) {
        prefs(c).edit().putInt("accent_idx", idx.coerceIn(-1, 4)).apply()
    }

    /** Пользовательский цвет акцента (ARGB Int). */
    fun customAccent(c: Context): Int = prefs(c).getInt("custom_accent", 0xFFF43F5E.toInt())
    fun setCustomAccent(c: Context, color: Int) {
        prefs(c).edit().putInt("custom_accent", color).putInt("accent_idx", -1).apply()
    }

    // ---------- пользовательский фон (фото с размытием и затемнением) ----------

    fun bgApplyApp(c: Context): Boolean = prefs(c).getBoolean("bg_apply_app", true)
    fun setBgApplyApp(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("bg_apply_app", on).apply()
    }

    fun bgApplyWidget(c: Context): Boolean = prefs(c).getBoolean("bg_apply_widget", true)
    fun setBgApplyWidget(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("bg_apply_widget", on).apply()
    }

    /** Радиус размытия фона: 0..25. */
    fun bgBlur(c: Context): Int = prefs(c).getInt("bg_blur", 6).coerceIn(0, 25)
    fun setBgBlur(c: Context, v: Int) {
        prefs(c).edit().putInt("bg_blur", v.coerceIn(0, 25)).apply()
    }

    /** Затемнение фона в процентах: 15..85. */
    fun bgDim(c: Context): Int = prefs(c).getInt("bg_dim", 55).coerceIn(15, 85)
    fun setBgDim(c: Context, pct: Int) {
        prefs(c).edit().putInt("bg_dim", pct.coerceIn(15, 85)).apply()
    }

    /** Дизайнерский пресет оформления (пусто = встроенная «Тёмная» #000000 или «Светлая» снежная тема). */
    fun bgPreset(c: Context): String {
        val raw = prefs(c).getString("bg_preset", "") ?: ""
        return if (raw == "myschool" || raw == "snow" || raw == "glass") "" else raw
    }
    fun setBgPreset(c: Context, id: String) {
        prefs(c).edit().putString("bg_preset", id).apply()
    }

    /** Одноразовая миграция: переносим встроенные стили «myschool» и «snow» в «Тему оформления», удаляем устаревший «glass». */
    fun applyV26DefaultStyleOnce(c: Context) {
        val p = prefs(c)
        val alreadyMigrated = try { p.getBoolean("migrated_dnevnik_v26", false) } catch (_: Exception) { false }
        if (!alreadyMigrated) {
            p.edit()
                .putBoolean("migrated_dnevnik_v26", true)
                .putString("bg_preset", "")
                .putString("live_bg", "")
                .putInt("theme_mode", THEME_DARK)
                .putBoolean("light_theme", false)
                .putInt("accent_idx", 4)
                .apply()
        }
        val rawPreset = p.getString("bg_preset", "") ?: ""
        if (rawPreset == "myschool") {
            p.edit()
                .putString("bg_preset", "")
                .putInt("theme_mode", THEME_DARK)
                .putBoolean("light_theme", false)
                .putInt("accent_idx", 4)
                .apply()
        } else if (rawPreset == "snow") {
            p.edit()
                .putString("bg_preset", "")
                .putInt("theme_mode", THEME_LIGHT)
                .putBoolean("light_theme", true)
                .putInt("accent_idx", -1)
                .putInt("custom_accent", 0xFF0284C7.toInt())
                .apply()
        } else if (rawPreset == "glass") {
            p.edit().putString("bg_preset", "").apply()
        }
        // Автолечение, если v2.6.0 ранее записала строковый "theme_mode"
        themeMode(c)
    }

    /** Выбранный вариант иконки приложения на рабочем столе. */
    fun appIconId(c: Context): String = prefs(c).getString("app_icon_id", "neon") ?: "neon"
    fun setAppIconId(c: Context, id: String) {
        prefs(c).edit().putString("app_icon_id", id).apply()
    }

    /** Тактильный отклик (лёгкая вибрация) при жестах и нажатиях. */
    fun hapticsEnabled(c: Context): Boolean = prefs(c).getBoolean("haptics_on", true)
    fun setHapticsEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("haptics_on", on).apply()
    }

    /** Неоновый салют (конфетти) при окончании последней пары дня. */
    fun confettiEnabled(c: Context): Boolean = prefs(c).getBoolean("confetti_on", true)
    fun setConfettiEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("confetti_on", on).apply()
    }

    fun lastConfettiDate(c: Context): String = prefs(c).getString("confetti_last_day", "") ?: ""
    fun setLastConfettiDate(c: Context, dateIso: String) {
        prefs(c).edit().putString("confetti_last_day", dateIso).apply()
    }

    // ---------- личные дела в расписании дня ----------

    fun allPersonalEvents(c: Context): List<PersonalEvent> {
        val raw = prefs(c).getString("personal_events", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<PersonalEvent>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    PersonalEvent(
                        id = o.getInt("id"),
                        dateIso = o.getString("d"),
                        hour = o.getInt("h"),
                        minute = o.getInt("m"),
                        title = o.getString("t"),
                        place = o.optString("p", "")
                    )
                )
            }
            out.sortWith(compareBy<PersonalEvent>({ it.dateIso }, { it.hour }, { it.minute }, { it.id }))
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun eventsForDate(c: Context, dateIso: String?): List<PersonalEvent> {
        if (dateIso.isNullOrBlank()) return emptyList()
        return allPersonalEvents(c).filter { it.dateIso == dateIso }
    }

    private fun savePersonalEvents(c: Context, list: List<PersonalEvent>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("d", e.dateIso)
                put("h", e.hour)
                put("m", e.minute)
                put("t", e.title)
                put("p", e.place)
            })
        }
        prefs(c).edit().putString("personal_events", arr.toString()).apply()
    }

    fun savePersonalEvent(
        c: Context,
        existingId: Int?,
        dateIso: String,
        hour: Int,
        minute: Int,
        title: String,
        place: String
    ): PersonalEvent {
        val list = allPersonalEvents(c).filter { it.id != existingId }.toMutableList()
        val id = existingId ?: ((System.currentTimeMillis() % 1000000L).toInt()).coerceAtLeast(1)
        val ev = PersonalEvent(id, dateIso, hour.coerceIn(0, 23), minute.coerceIn(0, 59), title.trim(), place.trim())
        list.add(ev)
        savePersonalEvents(c, list)
        return ev
    }

    fun deletePersonalEvent(c: Context, id: Int) {
        savePersonalEvents(c, allPersonalEvents(c).filter { it.id != id })
    }

    fun pruneOldEvents(c: Context) {
        try {
            val cutoff = LocalDate.now().minusDays(14)
            val all = allPersonalEvents(c)
            val kept = all.filter {
                val d = try { LocalDate.parse(it.dateIso) } catch (_: Exception) { null }
                d == null || !d.isBefore(cutoff)
            }
            if (kept.size != all.size) savePersonalEvents(c, kept)
        } catch (_: Exception) {}
    }

    // ---------- уведомления и свои напоминания ----------

    fun customReminders(c: Context): List<CustomReminder> {
        val raw = prefs(c).getString("custom_reminders", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<CustomReminder>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    CustomReminder(
                        id = o.getInt("id"),
                        hour = o.getInt("h"),
                        minute = o.getInt("m"),
                        dateIso = o.optString("d", ""),
                        daily = o.optBoolean("daily", false),
                        label = o.optString("label", "")
                    )
                )
            }
            out.sortWith(compareBy<CustomReminder>({ !it.daily }, { it.dateIso }, { it.hour }, { it.minute }))
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCustomReminders(c: Context, list: List<CustomReminder>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("h", r.hour)
                put("m", r.minute)
                put("d", r.dateIso)
                put("daily", r.daily)
                put("label", r.label)
            })
        }
        prefs(c).edit().putString("custom_reminders", arr.toString()).apply()
    }

    fun addCustomReminder(c: Context, hour: Int, minute: Int, dateIso: String, daily: Boolean, label: String): CustomReminder {
        val list = customReminders(c).toMutableList()
        val id = ((System.currentTimeMillis() % 100000L).toInt()).coerceAtLeast(1)
        val item = CustomReminder(id, hour.coerceIn(0, 23), minute.coerceIn(0, 59), dateIso, daily, label.trim())
        list.add(item)
        saveCustomReminders(c, list)
        return item
    }

    fun deleteCustomReminder(c: Context, id: Int) {
        val list = customReminders(c).filter { it.id != id }
        saveCustomReminders(c, list)
    }

    fun notifyChanges(c: Context): Boolean = prefs(c).getBoolean("notify_changes", true)
    fun setNotifyChanges(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("notify_changes", on).apply()
    }

    fun remindEnabled(c: Context): Boolean = prefs(c).getBoolean("remind_on", false)
    fun setRemindEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("remind_on", on).apply()
    }

    fun remindMinutes(c: Context): Int = prefs(c).getInt("remind_min", 5).coerceIn(5, 15)
    fun setRemindMinutes(c: Context, mins: Int) {
        prefs(c).edit().putInt("remind_min", mins.coerceIn(5, 15)).apply()
    }

    // ---------- заметки / домашка к парам ----------

    private fun noteKey(dateIso: String, lessonN: Int, grp: String) = "note_${grp}_${dateIso}_$lessonN"

    fun note(c: Context, dateIso: String?, lessonN: Int, grp: String = group(c)): String {
        if (dateIso.isNullOrBlank()) return ""
        return prefs(c).getString(noteKey(dateIso, lessonN, grp), "") ?: ""
    }

    fun setNote(c: Context, dateIso: String, lessonN: Int, text: String, grp: String = group(c)) {
        val clean = text.trim()
        val ed = prefs(c).edit()
        val key = noteKey(dateIso, lessonN, grp)
        if (clean.isEmpty()) ed.remove(key) else ed.putString(key, clean)
        ed.apply()
    }

    /** Удаляет устаревшие заметки старше 14 дней. */
    fun pruneOldNotes(c: Context) {
        try {
            val cutoff = LocalDate.now().minusDays(14)
            val all = prefs(c).all
            val ed = prefs(c).edit()
            var removed = false
            for (k in all.keys) {
                if (!k.startsWith("note_")) continue
                val parts = k.split('_')
                if (parts.size >= 4) {
                    val d = try { LocalDate.parse(parts[2]) } catch (_: Exception) { null }
                    if (d != null && d.isBefore(cutoff)) {
                        ed.remove(k)
                        removed = true
                    }
                }
            }
            if (removed) ed.apply()
        } catch (_: Exception) {
        }
    }

    // ---------- поиск по преподавателям и кабинетам (по всем группам колледжа) ----------

    fun groupTeachers(c: Context): List<String> {
        val days = loadDays(c) ?: return emptyList()
        return days.flatMap { it.lessons }
            .map { it.teacher.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    /** Все преподаватели колледжа (по всем группам, по алфавиту). */
    fun allTeachers(c: Context): List<String> {
        val all = loadAllGroups(c) ?: return groupTeachers(c)
        return all.values
            .flatMap { days -> days.flatMap { it.lessons } }
            .map { it.teacher.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    fun searchAcrossCollege(
        c: Context,
        query: String,
        now: LocalDateTime = LocalDateTime.now()
    ): List<SearchHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val all = loadAllGroups(c) ?: return emptyList()
        val today = now.toLocalDate()
        val nowT = now.toLocalTime()
        val out = ArrayList<SearchHit>()

        for ((grp, days) in all) {
            for (d in days) {
                if (d.date.isBefore(today)) continue
                for (l in d.lessons) {
                    val match = l.teacher.lowercase().contains(q) ||
                        l.room.lowercase().contains(q) ||
                        l.subject.lowercase().contains(q)
                    if (!match) continue
                    val isToday = d.date == today
                    val s = l.start
                    val e = l.end
                    val isNow = isToday && s != null && e != null && !nowT.isBefore(s) && nowT.isBefore(e)
                    val isPast = isToday && e != null && !nowT.isBefore(e)
                    out.add(SearchHit(d.date, grp, l, isNow, isPast))
                }
            }
        }
        out.sortWith(compareBy<SearchHit>({ it.date }, { it.lesson.n }, { it.group }))
        return out
    }

    /** Форматирует расписание дня для отправки в Telegram / VK. */
    fun formatShareText(c: Context, v: DayView): String {
        val sb = StringBuilder()
        sb.append("📅 ${v.weekday}, ${v.dateText} · Группа ${v.group}\n")
        if (v.lessons.isEmpty()) {
            sb.append("\nПар нет")
            return sb.toString()
        }
        val dateIso = v.date?.toString()
        for (l in v.lessons) {
            sb.append("\n${l.n}. ${l.subject}")
            if (l.room.isNotBlank()) sb.append(" — каб. ${l.room}")
            val meta = ArrayList<String>()
            if (l.times.isNotEmpty()) meta.add(l.times.joinToString(" · "))
            if (l.teacher.isNotBlank()) meta.add(l.teacher)
            if (meta.isNotEmpty()) sb.append("\n   ${meta.joinToString(" (")}${if (l.times.isNotEmpty() && l.teacher.isNotBlank()) ")" else ""}")
            if (l.isJoint) sb.append("\n   👥 ${l.jointLabel()}")
            val n = note(c, dateIso, l.n, v.group)
            if (n.isNotBlank()) sb.append("\n   📝 $n")
        }
        return sb.toString()
    }

    // ---------- сеть и кэш ----------

    /** Скачивает schedule.json (с перебором зеркал и поддержкой VPN), сравнивает свежесть и кладёт в кэш. */
    @Synchronized
    fun fetch(c: Context, notifyIfChanged: Boolean = false): Boolean {
        val oldDays = if (notifyIfChanged) try { loadDays(c) } catch (_: Exception) { null } else null
        val curUpdated = try {
            val raw = prefs(c).getString("json", null)
            if (raw.isNullOrBlank()) "" else JSONObject(raw).optString("updated", "")
        } catch (_: Exception) { "" }

        val custom = prefs(c).getString("url", "") ?: ""
        val isLegacyGithub = custom == "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json"
        val urls = if (custom.isNotBlank() && custom != DEFAULT_URL && !isLegacyGithub) {
            listOf(custom) + MIRROR_URLS
        } else {
            MIRROR_URLS
        }

        // Ищем самую свежую версию: не позволяем устаревшему CDN-зеркалу (например jsDelivr)
        // откатить уже загруженное более свежее расписание.
        var fallbackBody: String? = null
        var fallbackUpdated = ""
        val body = Net.fetchTextWithMirrors(c, urls) { raw ->
            try {
                val root = JSONObject(raw)
                if (!root.has("groups") && !root.has("days")) return@fetchTextWithMirrors false
                val upd = root.optString("updated", "")
                if (fallbackBody == null || upd > fallbackUpdated) {
                    fallbackBody = raw
                    fallbackUpdated = upd
                }
                curUpdated.isBlank() || upd.isBlank() || upd >= curUpdated
            } catch (_: Exception) {
                false
            }
        } ?: (if (curUpdated.isBlank()) fallbackBody else null) ?: return false

        prefs(c).edit()
            .putString("json", body)
            .putLong("ts", System.currentTimeMillis())
            .apply()
        mergeHistoryFromJson(c, body)
        cachedRaw = null
        cachedGroups = null

        if (notifyIfChanged && oldDays != null) {
            val newDays = try { loadDays(c) } catch (_: Exception) { null }
            if (newDays != null) detectAndNotifyChanges(c, oldDays, newDays)
        }
        return true
    }

    private fun detectAndNotifyChanges(c: Context, oldDays: List<Day>, newDays: List<Day>) {
        val today = LocalDate.now()
        val oldMap = oldDays.filter { !it.date.isBefore(today) }.associateBy { it.date }
        val diffs = ArrayList<String>()
        var firstDate: String? = null

        for (nd in newDays) {
            if (nd.date.isBefore(today)) continue
            val od = oldMap[nd.date] ?: continue // новый добавленный день в конце 2-недельного окна не считаем заменой
            val oldByN = od.lessons.associateBy { it.n }
            val newByN = nd.lessons.associateBy { it.n }
            val allNs = (oldByN.keys + newByN.keys).sorted()
            val label = "${weekdayShort(nd.date)} ${nd.date.dayOfMonth}.${"%02d".format(nd.date.monthValue)}"
            for (n in allNs) {
                val o = oldByN[n]
                val cur = newByN[n]
                when {
                    o == null && cur != null -> {
                        if (firstDate == null) firstDate = nd.date.toString()
                        val rm = if (cur.room.isNotBlank()) " (${cur.room})" else ""
                        diffs.add("$label: +$n-я пара ${cur.subject}$rm")
                    }
                    o != null && cur == null -> {
                        if (firstDate == null) firstDate = nd.date.toString()
                        diffs.add("$label: снята $n-я пара (${o.subject})")
                    }
                    o != null && cur != null -> {
                        if (o.subject != cur.subject) {
                            if (firstDate == null) firstDate = nd.date.toString()
                            val rm = if (cur.room.isNotBlank()) " (${cur.room})" else ""
                            diffs.add("$label: $n-я ${o.subject} → ${cur.subject}$rm")
                        } else if (o.room != cur.room) {
                            if (firstDate == null) firstDate = nd.date.toString()
                            diffs.add("$label: $n-я (${cur.subject}) каб. ${o.room.ifBlank { "—" }} → ${cur.room.ifBlank { "—" }}")
                        }
                    }
                }
            }
        }
        if (diffs.isNotEmpty()) {
            Notifier.showScheduleChange(c, "Изменилось расписание · гр. ${group(c)}", diffs.take(6), firstDate)
        }
    }

    fun updatedAt(c: Context): Long = prefs(c).getLong("ts", 0L)

    fun daysCount(c: Context): Int = try {
        loadDays(c)?.size ?: 0
    } catch (e: Exception) {
        0
    }

    // ---------- выбор дня в виджете (стрелки ‹ ›) ----------

    fun selected(c: Context): LocalDate? {
        val p = prefs(c)
        val s = p.getString("sel_date", null) ?: return null
        val ts = p.getLong("sel_ts", 0L)
        if (System.currentTimeMillis() - ts > SELECTION_TTL_MS) return null
        return try { LocalDate.parse(s) } catch (e: Exception) { null }
    }

    fun selectionExpiresAt(c: Context): Long? {
        if (selected(c) == null) return null
        return prefs(c).getLong("sel_ts", 0L) + SELECTION_TTL_MS
    }

    fun select(c: Context, date: LocalDate?) {
        val e = prefs(c).edit()
        if (date == null) e.remove("sel_date").remove("sel_ts")
        else e.putString("sel_date", date.toString()).putLong("sel_ts", System.currentTimeMillis())
        e.apply()
    }

    /** Листает дни в виджете: delta = -1 назад, +1 вперёд. */
    fun navigate(c: Context, delta: Int) {
        val v = view(c)
        val target = if (delta < 0) v.prevDate else v.nextDate
        if (target == null) {
            select(c, v.date.takeIf { !v.isAuto })
            return
        }
        val auto = view(c, selection = null).date
        select(c, if (target == auto) null else target)
    }

    // ---------- разбор данных и тестовый набор ----------

    fun parseTime(s: String): LocalTime? {
        val p = s.trim().split(':')
        if (p.size != 2) return null
        return try {
            LocalTime.of(p[0].trim().toInt(), p[1].trim().toInt())
        } catch (e: Exception) {
            null
        }
    }

    fun fmt(t: LocalTime?): String = if (t == null) "" else "${t.hour}:%02d".format(t.minute)

    fun weekdayName(d: LocalDate) = WEEKDAYS[d.dayOfWeek.value - 1]

    fun weekdayShort(d: LocalDate) = WEEKDAYS_SHORT[d.dayOfWeek.value - 1]

    fun dateText(d: LocalDate, today: LocalDate = LocalDate.now()): String {
        val base = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}"
        return if (d.year != today.year) "$base ${d.year}" else base
    }

    fun relative(d: LocalDate, today: LocalDate): String? = when (d) {
        today -> "сегодня"
        today.plusDays(1) -> "завтра"
        today.plusDays(2) -> "послезавтра"
        else -> null
    }

    fun pairsWord(n: Int): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> "пара"
            m10 in 2..4 && m100 !in 12..14 -> "пары"
            else -> "пар"
        }
    }

    private fun bellsForDate(d: LocalDate): Map<Int, List<String>> = when (d.dayOfWeek) {
        DayOfWeek.TUESDAY -> BELLS_TUESDAY.associate { it.n to it.times }
        DayOfWeek.SATURDAY -> BELLS_SHORT.associate { it.n to it.times }
        else -> BELLS_REGULAR.associate { it.n to it.times }
    }

    /** Реалистичный стартовый набор пар (показывается, пока нет кэша с сервера). */
    fun sampleDays(today: LocalDate = LocalDate.now()): List<Day> {
        val templates = listOf(
            listOf(
                Triple(1, "Физика", "206" to "Иванова Е.В."),
                Triple(2, "Математика", "205" to "Павлюкова Н.А."),
                Triple(3, "Литература", "303" to "Макина О.В.")
            ),
            listOf(
                Triple(1, "Обществознание", "206" to "Кравченко Л.А."),
                Triple(2, "Физическая культура", "спорт.зал" to "Чернова В.Н."),
                Triple(3, "Иностранный язык", "305" to "Кондрашова И.В.")
            ),
            listOf(
                Triple(1, "История", "302" to "Петухов М.Ю."),
                Triple(2, "Русский язык", "303" to "Макина О.В."),
                Triple(3, "Введение в спец.", "203" to "Хабирова Н.Ф."),
                Triple(4, "Химия", "208" to "Регель Р.А.")
            )
        )
        val out = ArrayList<Day>()
        var d = today
        var idx = 0
        while (out.size < 3) {
            if (d.dayOfWeek != DayOfWeek.SUNDAY) {
                val bells = bellsForDate(d)
                val tpl = templates[idx % templates.size]
                val lessons = tpl.map { (n, subj, extra) ->
                    Lesson(n, subj, extra.first, extra.second, bells[n] ?: emptyList())
                }
                out.add(Day(d, lessons))
                idx++
            }
            d = d.plusDays(1)
        }
        return out
    }

    private fun parseDaysArray(arr: JSONArray): List<Day> {
        val days = ArrayList<Day>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            val ls = d.getJSONArray("lessons")
            val out = ArrayList<Lesson>(ls.length())
            for (j in 0 until ls.length()) {
                val l = ls.getJSONObject(j)
                val t = l.optJSONArray("times")
                val times = if (t == null) emptyList()
                else (0 until t.length()).map { t.getString(it).replace('-', '–') }
                out.add(
                    Lesson(
                        l.getInt("n"),
                        l.optString("subject", ""),
                        l.optString("room", ""),
                        l.optString("teacher", ""),
                        times
                    )
                )
            }
            out.sortBy { it.n }
            days.add(Day(LocalDate.parse(d.getString("date")), out, d.optString("pdf", "")))
        }
        days.sortBy { it.date }
        return days
    }

    private fun normKey(s: String): String = s.trim().replace(Regex("\\s+"), " ").lowercase()
    private fun normRoom(s: String): String = s.trim().replace(Regex("\\s+"), "").lowercase()

    /** Находит совмещённые пары (2+ групп у одного преподавателя в ту же пару и кабинет). */
    private fun attachJointGroups(raw: LinkedHashMap<String, List<Day>>): Map<String, List<Day>> {
        if (raw.size < 2) return raw
        val slotIndex = HashMap<Triple<LocalDate, Int, String>, MutableList<Pair<String, String>>>()
        for ((grp, days) in raw) {
            for (d in days) {
                for (l in d.lessons) {
                    val tc = normKey(l.teacher)
                    if (tc.isEmpty()) continue
                    slotIndex.getOrPut(Triple(d.date, l.n, tc)) { ArrayList() }
                        .add(grp to normRoom(l.room))
                }
            }
        }
        val enriched = LinkedHashMap<String, List<Day>>(raw.size)
        for ((grp, days) in raw) {
            val newDays = days.map { d ->
                var changed = false
                val newLessons = d.lessons.map { l ->
                    val tc = normKey(l.teacher)
                    if (tc.isEmpty()) {
                        l
                    } else {
                        val rm = normRoom(l.room)
                        val peers = slotIndex[Triple(d.date, l.n, tc)]
                            ?.mapNotNull { (g2, rm2) ->
                                if (g2 != grp && (rm.isEmpty() || rm2.isEmpty() || rm2 == rm)) g2 else null
                            }
                            ?.distinct()
                            ?.sorted()
                            ?: emptyList()
                        if (peers.isNotEmpty()) {
                            changed = true
                            l.copy(jointGroups = peers)
                        } else l
                    }
                }
                if (changed) d.copy(lessons = newLessons) else d
            }
            enriched[grp] = newDays
        }
        return enriched
    }

    /** Все группы из кэша (с кэшированием в памяти). */
    fun loadAllGroups(c: Context): Map<String, List<Day>>? {
        val json = prefs(c).getString("json", null) ?: return null
        if (json == cachedRaw && cachedGroups != null) return cachedGroups
        val root = JSONObject(json)
        val map = LinkedHashMap<String, List<Day>>()
        val grpObj = root.optJSONObject("groups")
        if (grpObj != null) {
            val keys = grpObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = grpObj.optJSONArray(k) ?: continue
                map[k] = parseDaysArray(arr)
            }
        }
        if (map.isEmpty()) {
            val arr = root.optJSONArray("days") ?: return null
            val g = root.optString("group", DEFAULT_GROUP).ifBlank { DEFAULT_GROUP }
            map[g] = parseDaysArray(arr)
        }
        val withJoint = attachJointGroups(map)
        cachedRaw = json
        cachedGroups = withJoint
        return withJoint
    }

    /** Все дни для выбранной группы (по возрастанию даты) или null, если кэша нет. */
    fun loadDays(c: Context, grp: String = group(c)): List<Day>? {
        val all = loadAllGroups(c) ?: return null
        return all[grp] ?: all[DEFAULT_GROUP] ?: all.values.firstOrNull()
    }

    private fun dayEnd(d: Day): LocalTime? = d.lessons.mapNotNull { it.end }.maxOrNull()

    private fun ended(d: Day, t: LocalTime): Boolean {
        val e = dayEnd(d) ?: return false
        return !t.isBefore(e)
    }

    private fun states(d: Day, now: LocalDateTime): List<LessonState> {
        val today = now.toLocalDate()
        if (d.date.isAfter(today)) return d.lessons.map { LessonState.LATER }
        if (d.date.isBefore(today)) return d.lessons.map { LessonState.PAST }
        val t = now.toLocalTime()
        val raw = d.lessons.map { l ->
            val s = l.start
            val e = l.end
            when {
                s == null || e == null -> LessonState.LATER
                !t.isBefore(e) -> LessonState.PAST
                !t.isBefore(s) -> LessonState.NOW
                else -> LessonState.LATER
            }
        }
        if (raw.contains(LessonState.NOW)) return raw
        val i = raw.indexOfFirst { it == LessonState.LATER }
        return if (i < 0) raw else raw.mapIndexed { k, s -> if (k == i) LessonState.NEXT else s }
    }

    private fun makeProgress(s: LocalTime, e: LocalTime, t: LocalTime): Triple<Int, String, String> {
        val totalSec = Duration.between(s, e).seconds.coerceAtLeast(1)
        val doneSec = Duration.between(s, t).seconds.coerceIn(0, totalSec)
        val pct = (doneSec * 1000 / totalSec).toInt().coerceIn(0, 1000)
        val totalMin = ((totalSec + 30) / 60).toInt().coerceAtLeast(1)
        val doneMin = (doneSec / 60).toInt().coerceIn(0, totalMin)
        val leftMin = (totalMin - doneMin).coerceAtLeast(0)
        val el = "Прошло $doneMin мин"
        val rem = if (leftMin == 0 && doneSec < totalSec) "Осталось <1 мин" else "Осталось $leftMin мин"
        return Triple(pct, el, rem)
    }

    private fun status(d: Day, st: List<LessonState>, now: LocalDateTime, sample: Boolean): Status {
        if (sample) {
            val count = d.lessons.size
            return Status(StatusKind.DAY, "Пример · $count ${pairsWord(count)}", "обновите")
        }
        val count = d.lessons.size
        if (d.date != now.toLocalDate()) {
            return Status(StatusKind.DAY, "$count ${pairsWord(count)}", "")
        }
        val t = now.toLocalTime()
        val cur = st.indexOf(LessonState.NOW)
        if (cur >= 0) {
            val l = d.lessons[cur]
            val hs = l.halves
            val halfIdx = hs.indexOfFirst { !t.isBefore(it.first) && t.isBefore(it.second) }
            if (halfIdx >= 0) {
                val (s, e) = hs[halfIdx]
                val (p, el, rem) = makeProgress(s, e, t)
                val part = if (hs.size > 1) " · ${halfIdx + 1}-я пол." else ""
                return Status(StatusKind.NOW, "Идёт ${l.n}-я пара$part", "до ${fmt(e)}", p, el, rem)
            }
            // Короткий перерыв между половинками одной пары
            val prevEnd = hs.lastOrNull { !it.second.isAfter(t) }?.second ?: l.start!!
            val nextStart = hs.firstOrNull { it.first.isAfter(t) }?.first ?: l.end!!
            val (p, el, rem) = makeProgress(prevEnd, nextStart, t)
            return Status(StatusKind.BREAK, "Перерыв · ${l.n}-я пара", "с ${fmt(nextStart)}", p, el, rem)
        }
        val nx = st.indexOf(LessonState.NEXT)
        if (nx >= 0) {
            val l = d.lessons[nx]
            if (st.none { it == LessonState.PAST }) {
                return Status(StatusKind.BEFORE, "Начало в ${fmt(l.start)}", "$count ${pairsWord(count)}")
            }
            val prevEnd = d.lessons.take(nx).mapNotNull { it.end }.maxOrNull()
            val nextStart = l.start
            if (prevEnd != null && nextStart != null && nextStart.isAfter(prevEnd)) {
                val (p, el, rem) = makeProgress(prevEnd, nextStart, t)
                return Status(StatusKind.BREAK, "Перемена", "${l.n}-я в ${fmt(nextStart)}", p, el, rem)
            }
            return Status(StatusKind.BREAK, "Перемена", "${l.n}-я в ${fmt(l.start)}")
        }
        return Status(StatusKind.DONE, "Пары на сегодня закончились", "")
    }

    /** Когда перерисовать виджет: граница пары, тик прогресса, смена темы по времени, полночь или конец ручного выбора. */
    private fun redrawAt(days: List<Day>, now: LocalDateTime, selExpires: Long?, mode: Int = THEME_DARK): LocalDateTime {
        val today = now.toLocalDate()
        val t = now.toLocalTime()
        val list = ArrayList<LocalDateTime>()
        list.add(today.plusDays(1).atStartOfDay().plusSeconds(30))
        if (mode == THEME_TIME) {
            val morning = today.atTime(7, 0, 3)
            val evening = today.atTime(20, 0, 3)
            if (morning.isAfter(now)) list.add(morning)
            if (evening.isAfter(now)) list.add(evening)
            else list.add(today.plusDays(1).atTime(7, 0, 3))
        }
        val d = days.firstOrNull { it.date == today && it.lessons.isNotEmpty() }
        if (d != null) {
            val bounds = d.lessons.flatMap { l -> l.halves.flatMap { listOf(it.first, it.second) } }
            bounds.filter { it.isAfter(t) }.minOrNull()?.let { list.add(it.atDate(today).plusSeconds(2)) }
            val first = d.lessons.mapNotNull { it.start }.minOrNull()
            val last = dayEnd(d)
            if (first != null && last != null && !t.isBefore(first) && t.isBefore(last)) {
                // Точный тик в начале каждой следующей минуты (:01), чтобы шкала и минуты обновлялись сами
                list.add(now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusMinutes(1).plusSeconds(1))
            }
        }
        if (selExpires != null) {
            list.add(
                LocalDateTime.ofInstant(
                    java.time.Instant.ofEpochMilli(selExpires + 1000),
                    java.time.ZoneId.systemDefault()
                )
            )
        }
        return list.min()
    }

    /**
     * Что показывать. Без выбора: сегодняшний день, пока не закончилась последняя пара,
     * потом ближайший следующий день с парами. С выбором — выбранный день.
     */
    fun view(
        c: Context,
        now: LocalDateTime = LocalDateTime.now(),
        selection: LocalDate? = selected(c)
    ): DayView {
        val today = now.toLocalDate()
        val grp = group(c)
        fun empty(msg: String, redraw: LocalDateTime?) = DayView(
            null, weekdayName(today), dateText(today, today), "сегодня",
            emptyList(), emptyList(), null, msg, redraw, group = grp
        )

        val cached = loadDays(c, grp)
        val sample = cached == null
        val days = cached ?: sampleDays(today)
        val redraw = redrawAt(days, now, if (selection != null) selectionExpiresAt(c) else null, themeMode(c))

        val nav = days.filter { !it.date.isBefore(today) && it.lessons.isNotEmpty() }
        val auto = nav.firstOrNull { it.date != today || !ended(it, now.toLocalTime()) }
            ?: nav.firstOrNull()
        val shown = selection?.let { s -> nav.firstOrNull { it.date == s } } ?: auto
            ?: return empty("Ближайшего расписания пока нет", redraw)

        val idx = nav.indexOf(shown)
        val st = states(shown, now)
        return DayView(
            date = shown.date,
            weekday = weekdayName(shown.date),
            dateText = dateText(shown.date, today),
            relative = relative(shown.date, today),
            lessons = shown.lessons,
            states = st,
            status = status(shown, st, now, sample),
            message = null,
            redrawAt = redraw,
            isAuto = shown.date == auto?.date,
            isSample = sample,
            group = grp,
            pdfUrl = shown.pdfUrl,
            prevDate = nav.getOrNull(idx - 1)?.date,
            nextDate = nav.getOrNull(idx + 1)?.date,
            navDates = nav.map { it.date }
        )
    }

    /** Сохраняет и объединяет прошедшие дни текущей и прошлой недели для полной статистики «Эта неделя». */
    private fun mergeHistoryFromJson(c: Context, rawJson: String) {
        try {
            val cutoff = LocalDate.now().with(DayOfWeek.MONDAY).minusDays(7)
            val histRoot = try {
                JSONObject(prefs(c).getString("week_history", "{}") ?: "{}")
            } catch (_: Exception) {
                JSONObject()
            }
            val srcRoot = JSONObject(rawJson)
            val srcGroups = srcRoot.optJSONObject("groups")

            fun mergeGroupArray(grp: String, arr: JSONArray) {
                val gObj = histRoot.optJSONObject(grp) ?: JSONObject()
                for (i in 0 until arr.length()) {
                    val dObj = arr.optJSONObject(i) ?: continue
                    val iso = dObj.optString("date", "")
                    val ld = try { LocalDate.parse(iso) } catch (_: Exception) { null } ?: continue
                    if (!ld.isBefore(cutoff)) {
                        gObj.put(iso, dObj)
                    }
                }
                // Чистим дни старше прошлой недели, чтобы архив оставался компактным
                val toDrop = ArrayList<String>()
                val keys = gObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val ld = try { LocalDate.parse(k) } catch (_: Exception) { null }
                    if (ld == null || ld.isBefore(cutoff)) toDrop.add(k)
                }
                for (k in toDrop) gObj.remove(k)
                histRoot.put(grp, gObj)
            }

            if (srcGroups != null) {
                val keys = srcGroups.keys()
                while (keys.hasNext()) {
                    val grp = keys.next()
                    val arr = srcGroups.optJSONArray(grp) ?: continue
                    mergeGroupArray(grp, arr)
                }
            } else {
                val arr = srcRoot.optJSONArray("days")
                val grp = srcRoot.optString("group", DEFAULT_GROUP).ifBlank { DEFAULT_GROUP }
                if (arr != null) mergeGroupArray(grp, arr)
            }
            prefs(c).edit().putString("week_history", histRoot.toString()).apply()
        } catch (_: Exception) {
        }
    }

    /** Все дни группы с учётом сохранённого архива текущей недели (для статистики). */
    fun loadDaysWithHistory(c: Context, grp: String = group(c)): List<Day>? {
        val live = loadDays(c, grp)
        val rawHist = prefs(c).getString("week_history", null)
        if (rawHist.isNullOrBlank()) {
            val cached = prefs(c).getString("json", null)
            if (!cached.isNullOrBlank()) mergeHistoryFromJson(c, cached)
        }
        val byDate = LinkedHashMap<LocalDate, Day>()
        try {
            val histRoot = JSONObject(prefs(c).getString("week_history", "{}") ?: "{}")
            val gObj = histRoot.optJSONObject(grp)
            if (gObj != null) {
                val arr = JSONArray()
                val keys = gObj.keys()
                while (keys.hasNext()) {
                    val dObj = gObj.optJSONObject(keys.next())
                    if (dObj != null) arr.put(dObj)
                }
                for (d in parseDaysArray(arr)) byDate[d.date] = d
            }
        } catch (_: Exception) {
        }
        if (live != null) {
            for (d in live) byDate[d.date] = d
        }
        if (byDate.isEmpty()) return live
        return byDate.values.sortedBy { it.date }
    }

    /**
     * Статистика учёбы для текущей группы:
     * period = 0 (Эта неделя), 1 (Следующая неделя), 2 (Все загруженные дни).
     */
    fun computeStats(c: Context, period: Int, now: LocalDateTime = LocalDateTime.now()): StudyStats {
        val today = now.toLocalDate()
        val nowT = now.toLocalTime()
        val grp = group(c)
        val allDays = (loadDaysWithHistory(c, grp) ?: sampleDays(today))
            .filter { it.lessons.isNotEmpty() }
            .sortedBy { it.date }

        val weekStart = today.with(DayOfWeek.MONDAY)
        val weekEnd = weekStart.plusDays(6)
        val nextStart = weekStart.plusDays(7)
        val nextEnd = nextStart.plusDays(6)

        val thisWeekDays = allDays.filter { !it.date.isBefore(weekStart) && !it.date.isAfter(weekEnd) }
        val nextWeekDays = allDays.filter { !it.date.isBefore(nextStart) && !it.date.isAfter(nextEnd) }

        val chosen = when (period) {
            0 -> thisWeekDays
            1 -> nextWeekDays
            else -> allDays
        }

        var totalLessons = 0
        var completedLessons = 0
        var totalStudyMin = 0
        var totalSpanMin = 0
        val subjCount = LinkedHashMap<String, Int>()
        val subjMin = LinkedHashMap<String, Int>()
        val roomCount = LinkedHashMap<String, Int>()
        val teacherCount = LinkedHashMap<String, Int>()
        val loads = ArrayList<DayLoadStat>(chosen.size)

        for (d in chosen) {
            var dayMin = 0
            for (l in d.lessons) {
                totalLessons++
                val isDone = d.date.isBefore(today) ||
                    (d.date == today && l.end != null && !nowT.isBefore(l.end))
                if (isDone) completedLessons++

                val lMin = if (l.halves.isNotEmpty()) {
                    l.halves.sumOf { Duration.between(it.first, it.second).toMinutes().toInt().coerceAtLeast(0) }
                } else 90
                dayMin += lMin
                totalStudyMin += lMin

                val subjKey = l.subject.trim().ifBlank { "Занятие" }
                subjCount[subjKey] = (subjCount[subjKey] ?: 0) + 1
                subjMin[subjKey] = (subjMin[subjKey] ?: 0) + lMin

                val rm = l.room.trim()
                if (rm.isNotEmpty()) roomCount[rm] = (roomCount[rm] ?: 0) + 1
                val tc = l.teacher.trim()
                if (tc.isNotEmpty()) teacherCount[tc] = (teacherCount[tc] ?: 0) + 1
            }

            val firstStart = d.lessons.mapNotNull { it.start }.minOrNull()
            val lastEnd = d.lessons.mapNotNull { it.end }.maxOrNull()
            totalSpanMin += if (firstStart != null && lastEnd != null && lastEnd.isAfter(firstStart)) {
                Duration.between(firstStart, lastEnd).toMinutes().toInt()
            } else dayMin

            loads.add(
                DayLoadStat(
                    date = d.date,
                    lessonsCount = d.lessons.size,
                    studyMinutes = dayMin,
                    isToday = d.date == today,
                    isPast = d.date.isBefore(today)
                )
            )
        }

        val topSubjects = subjCount.entries
            .map { SubjectStat(it.key, it.value, subjMin[it.key] ?: 0) }
            .sortedWith(compareByDescending<SubjectStat> { it.count }.thenByDescending { it.minutes }.thenBy { it.subject })

        val topRooms = roomCount.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(5)
            .map { it.key to it.value }

        val topTeachers = teacherCount.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(4)
            .map { it.key to it.value }

        val busiest = loads.maxWithOrNull(compareBy<DayLoadStat> { it.lessonsCount }.thenBy { it.studyMinutes })
        val lightest = loads.minWithOrNull(compareBy<DayLoadStat> { it.lessonsCount }.thenBy { it.studyMinutes })

        return StudyStats(
            group = grp,
            daysCount = chosen.size,
            totalLessons = totalLessons,
            completedLessons = completedLessons,
            studyMinutes = totalStudyMin,
            collegeSpanMinutes = totalSpanMin,
            busiestDay = busiest,
            lightestDay = lightest,
            dayLoads = loads,
            topSubjects = topSubjects,
            topRooms = topRooms,
            topTeachers = topTeachers,
            hasThisWeek = thisWeekDays.isNotEmpty(),
            hasNextWeek = nextWeekDays.isNotEmpty(),
            allDaysCount = allDays.size
        )
    }
}
