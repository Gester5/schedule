package ru.kchkpz.schedule

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class Lesson(
    val n: Int,
    val subject: String,
    val room: String,
    val teacher: String,
    val times: List<String>
)

data class DayView(
    val weekday: String,
    val date: String,
    val relative: String?,
    val lessons: List<Lesson>,
    val message: String?,
    val redrawAt: LocalDateTime?,
    val current: Int = -1 // индекс идущей сейчас пары, -1 = нет
)

private data class DayData(val date: LocalDate, val lessons: List<Lesson>)

object Repo {
    const val DEFAULT_URL = "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json"
    private const val PREFS = "schedule"

    private val MONTHS = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )
    private val WEEKDAYS = arrayOf(
        "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"
    )

    fun url(c: Context): String {
        val u = c.getSharedPreferences(PREFS, 0).getString("url", "") ?: ""
        return if (u.isBlank()) DEFAULT_URL else u
    }

    /** Скачивает schedule.json (там все дни разом) и кладёт в кэш. true = успех. */
    fun fetch(c: Context): Boolean {
        val conn = URL(url(c)).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.useCaches = false
        try {
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(body) // проверка, что это JSON
            c.getSharedPreferences(PREFS, 0).edit()
                .putString("json", body)
                .putLong("ts", System.currentTimeMillis())
                .apply()
            return true
        } finally {
            conn.disconnect()
        }
    }

    fun updatedAt(c: Context): Long = c.getSharedPreferences(PREFS, 0).getLong("ts", 0L)

    fun daysCount(c: Context): Int = try {
        val json = c.getSharedPreferences(PREFS, 0).getString("json", null)
        if (json == null) 0 else JSONObject(json).getJSONArray("days").length()
    } catch (e: Exception) {
        0
    }

    private fun dateText(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"

    private fun weekdayName(d: LocalDate) = WEEKDAYS[d.dayOfWeek.value - 1]

    private fun parseTime(s: String): LocalTime? {
        val p = s.trim().split(':')
        if (p.size != 2) return null
        return try {
            LocalTime.of(p[0].trim().toInt(), p[1].trim().toInt())
        } catch (e: Exception) {
            null
        }
    }

    /** Начало первой и конец последней части пары (по расписанию звонков). */
    private fun span(l: Lesson): Pair<LocalTime, LocalTime>? {
        if (l.times.isEmpty()) return null
        val start = parseTime(l.times.first().substringBefore('–').substringBefore('-')) ?: return null
        val end = parseTime(l.times.last().substringAfterLast('–').substringAfterLast('-')) ?: return null
        return Pair(start, end)
    }

    /**
     * Что показывать сейчас: сегодняшний день, пока не закончилась последняя пара,
     * потом ближайший следующий день, где есть пары.
     */
    fun view(c: Context, now: LocalDateTime = LocalDateTime.now()): DayView {
        val today = now.toLocalDate()
        fun empty(msg: String) =
            DayView(weekdayName(today), dateText(today), null, emptyList(), msg, null)

        val json = c.getSharedPreferences(PREFS, 0).getString("json", null)
            ?: return empty("Нет данных. Откройте приложение и нажмите «Обновить сейчас»")

        val arr = JSONObject(json).getJSONArray("days")
        val days = ArrayList<DayData>()
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            val ls = d.getJSONArray("lessons")
            val out = ArrayList<Lesson>()
            for (j in 0 until ls.length()) {
                val l = ls.getJSONObject(j)
                val t = l.getJSONArray("times")
                val times = (0 until t.length()).map { t.getString(it).replace('-', '–') }
                out.add(
                    Lesson(
                        l.getInt("n"),
                        l.getString("subject"),
                        l.optString("room", ""),
                        l.optString("teacher", ""),
                        times
                    )
                )
            }
            days.add(DayData(LocalDate.parse(d.getString("date")), out))
        }
        days.sortBy { it.date }

        for (d in days) {
            if (d.date.isBefore(today) || d.lessons.isEmpty()) continue
            if (d.date == today) {
                val nowT = now.toLocalTime()
                val spans = d.lessons.map { span(it) }
                var dayEnd: LocalTime? = null
                for (sp in spans) {
                    if (sp == null) continue
                    val e = sp.second
                    if (dayEnd == null || e.isAfter(dayEnd)) dayEnd = e
                }
                if (dayEnd != null && !nowT.isBefore(dayEnd)) continue // пары кончились
                var cur = -1
                var next: LocalTime? = null
                for ((i, sp) in spans.withIndex()) {
                    if (sp == null) continue
                    if (!nowT.isBefore(sp.first) && nowT.isBefore(sp.second)) cur = i
                    for (b in listOf(sp.first, sp.second)) {
                        if (b.isAfter(nowT) && (next == null || b.isBefore(next))) next = b
                    }
                }
                val redraw = next?.atDate(today)?.plusSeconds(15)
                return DayView(weekdayName(d.date), dateText(d.date), null, d.lessons, null, redraw, cur)
            }
            val rel = if (d.date == today.plusDays(1)) "завтра" else null
            return DayView(weekdayName(d.date), dateText(d.date), rel, d.lessons, null, null)
        }
        return empty("Ближайшего расписания пока нет")
    }
}
