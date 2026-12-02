package ru.kchkpz.schedule

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

object Repo {
    private const val PREFS = "schedule"
    private val MONTHS = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )

    fun url(c: Context): String = c.getSharedPreferences(PREFS, 0).getString("url", "") ?: ""

    fun setUrl(c: Context, u: String) {
        c.getSharedPreferences(PREFS, 0).edit().putString("url", u.trim()).apply()
    }

    private fun cached(c: Context): String? = c.getSharedPreferences(PREFS, 0).getString("json", null)

    /** Скачивает schedule.json и кладёт в кэш. true = успех. */
    fun fetch(c: Context): Boolean {
        val u = url(c)
        if (u.isEmpty()) return false
        val conn = URL(u).openConnection() as HttpURLConnection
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

    /** Текст для виджета на сегодняшнюю дату. */
    fun text(c: Context, today: LocalDate = LocalDate.now()): String {
        if (url(c).isEmpty()) return "Откройте приложение и вставьте ссылку на schedule.json"
        val json = cached(c) ?: return "Нет данных. Проверьте интернет и ссылку."
        val days = JSONObject(json).getJSONArray("days")
        val dateText = "${today.dayOfMonth} ${MONTHS[today.monthValue - 1]} ${today.year} года"
        for (i in 0 until days.length()) {
            val d = days.getJSONObject(i)
            if (d.getString("date") != today.toString()) continue
            val sb = StringBuilder("${d.getString("weekday")} $dateText\nРасписание:")
            val ls = d.getJSONArray("lessons")
            if (ls.length() == 0) sb.append("\nПар нет")
            for (j in 0 until ls.length()) {
                val l = ls.getJSONObject(j)
                val t = l.getJSONArray("times")
                val times = (0 until t.length()).joinToString(", ") { t.getString(it) }
                sb.append("\n${l.getInt("n")}.${l.getString("subject")}")
                if (times.isNotEmpty()) sb.append(" ($times)")
            }
            return sb.toString()
        }
        return "$dateText\nРасписания на этот день пока нет"
    }
}
