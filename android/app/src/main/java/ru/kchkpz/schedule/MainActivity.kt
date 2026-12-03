package ru.kchkpz.schedule

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var preview: TextView

    private fun previewText(): String {
        val v = try {
            Repo.view(this)
        } catch (e: Exception) {
            DayView("", "", emptyList(), "Ошибка чтения данных")
        }
        val sb = StringBuilder("${v.weekday}, ${v.date}")
        if (v.message != null) sb.append("\n\n${v.message}")
        for (l in v.lessons) {
            val extra = listOf(l.room, l.teacher).filter { it.isNotBlank() }.joinToString(" · ")
            sb.append("\n\n${l.n}. ${l.subject}")
            if (extra.isNotEmpty()) sb.append("\n    $extra")
            sb.append("\n    ${l.times.joinToString("   ")}")
        }
        return sb.toString()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        }
        val hint = TextView(this).apply {
            text = "Ссылка уже встроена, настраивать ничего не нужно. " +
                "Добавьте виджет на главный экран: долгое нажатие на пустое место → Виджеты → Расписание 182."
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
        val btn = Button(this).apply {
            text = "Обновить"
            gravity = Gravity.CENTER
        }
        btn.setOnClickListener {
            preview.text = "Загрузка…"
            Thread {
                val ok = try { Repo.fetch(this@MainActivity) } catch (e: Exception) { false }
                runOnUiThread {
                    val warn = if (ok) "" else "Не удалось скачать, показаны старые данные.\n\n"
                    preview.text = warn + previewText()
                    ScheduleWidget.draw(this@MainActivity)
                }
            }.start()
        }
        // при открытии сразу подтягиваем свежие данные
        Thread {
            val ok = try { Repo.fetch(this@MainActivity) } catch (e: Exception) { false }
            if (ok) runOnUiThread {
                preview.text = previewText()
                ScheduleWidget.draw(this@MainActivity)
            }
        }.start()

        root.addView(title)
        root.addView(hint)
        root.addView(preview)
        root.addView(btn)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F1118"))
            addView(root)
        })
    }
}
