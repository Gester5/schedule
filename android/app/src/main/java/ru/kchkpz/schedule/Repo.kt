package ru.kchkpz.schedule

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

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
    val lessons: List<Lesson>,
    val message: String?
)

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

    /** Скачивает schedule.json и кладёт в кэш. true = успех. */
    fun fetch(c: Context): Boolean {
        val conn = URL(url(c)).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        try {
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(body) // проверка, что это JSON
            c.getSharedPreferences(PREFS, 0).edit().putString("json", body).apply()
            return true
        } finally {
            conn.disconnect()
        }
    }

    fun view(c: Context, today: LocalDate = LocalDate.now()): DayView {
        val weekday = WEEKDAYS[today.dayOfWeek.value - 1]
        val date = "${today.dayOfMonth} ${MONTHS[today.monthValue - 1]} ${today.year}"
        val json = c.getSharedPreferences(PREFS, 0).getString("json", null)
            ?: return DayView(weekday, date, emptyList(), "Нет данных. Откройте приложение и нажмите «Обновить»")
        val days = JSONObject(json).getJSONArray("days")
        for (i in 0 until days.length()) {
            val d = days.getJSONObject(i)
            if (d.getString("date") != today.toString()) continue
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
            return DayView(weekday, date, out, if (out.isEmpty()) "Пар нет" else null)
        }
        return DayView(weekday, date, emptyList(), "Расписания на этот день пока нет")
    }
}
