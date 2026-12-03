package ru.kchkpz.schedule

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var preview: TextView
    private lateinit var status: TextView

    private fun previewText(): String {
        val v = try {
            Repo.view(this)
        } catch (e: Exception) {
            DayView("", "", null, emptyList(), "Ошибка чтения данных", null)
        }
        val rel = if (v.relative != null) v.relative + " · " else ""
        val sb = StringBuilder("$rel${v.weekday}, ${v.date}")
        if (v.message != null) sb.append("\n\n${v.message}")
        for ((i, l) in v.lessons.withIndex()) {
            val mark = if (i == v.current) "▶ " else ""
            sb.append("\n\n$mark${l.n}. ${l.subject}")
            val extra = listOf(l.room, l.teacher).filter { it.isNotBlank() }.joinToString(" · ")
            if (extra.isNotEmpty()) sb.append("\n    $extra")
            if (l.times.isNotEmpty()) sb.append("\n    ${l.times.joinToString("   ")}")
        }
        return sb.toString()
    }

    private fun statusText(): String {
        val ts = Repo.updatedAt(this)
        val whenText = if (ts == 0L) {
            "ещё не обновлялось"
        } else {
            "обновлено " + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ts))
        }
        return "Загружено дней: ${Repo.daysCount(this)} · $whenText\nАвтопроверка каждые 5 часов"
    }

    private fun render(warn: String) {
        preview.text = warn + previewText()
        status.text = statusText()
        ScheduleWidget.draw(this)
    }

    private fun refreshNow() {
        preview.text = "Загрузка…"
        Thread {
            val ok = try { Repo.fetch(this) } catch (e: Exception) { false }
            runOnUiThread {
                render(if (ok) "" else "Не удалось скачать, показаны старые данные.\n\n")
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FetchJobService.schedule(this)

        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.parseColor("#0F1118"))
        }
        val title = TextView(this).apply {
            text = "Расписание 182"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val hint = TextView(this).apply {
            text = "Ссылка уже встроена. Добавьте виджет на главный экран: " +
                "долгое нажатие на пустое место → Виджеты → Расписание 182."
            textSize = 14f
            setTextColor(Color.parseColor("#8E97B8"))
            setPadding(0, (8 * d).toInt(), 0, pad)
        }
        preview = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setLineSpacing(0f, 1.1f)
            setPadding(pad, pad, pad, pad)
            setBackgroundResource(R.drawable.widget_bg)
            text = previewText()
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#7FD6C2"))
            setPadding(0, (12 * d).toInt(), 0, (8 * d).toInt())
            text = statusText()
        }
        val btn = Button(this).apply {
            text = "Обновить сейчас"
            gravity = Gravity.CENTER
        }
        btn.setOnClickListener { refreshNow() }

        root.addView(title)
        root.addView(hint)
        root.addView(preview)
        root.addView(status)
        root.addView(btn)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F1118"))
            addView(root)
        })

        // при открытии сразу подтягиваем свежие данные
        refreshNow()
    }
}
