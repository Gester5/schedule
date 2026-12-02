package ru.kchkpz.schedule

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private fun safeText(): String = try {
        Repo.text(this)
    } catch (e: Exception) {
        "Ошибка чтения данных"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val info = TextView(this).apply {
            text = "Вставьте ссылку на schedule.json, например:\n" +
                "https://raw.githubusercontent.com/ПОЛЬЗОВАТЕЛЬ/РЕПО/main/schedule.json\n\n" +
                "Потом добавьте виджет «Расписание 182» на главный экран " +
                "(долгое нажатие на пустое место → Виджеты)."
            textSize = 15f
        }
        val input = EditText(this).apply {
            setText(Repo.url(this@MainActivity))
            hint = "https://raw.githubusercontent.com/..."
        }
        val btn = Button(this).apply { text = "Сохранить и обновить" }
        val preview = TextView(this).apply {
            textSize = 15f
            setPadding(0, pad, 0, 0)
            text = safeText()
        }
        btn.setOnClickListener {
            Repo.setUrl(this@MainActivity, input.text.toString())
            preview.text = "Загрузка…"
            Thread {
                val ok = try { Repo.fetch(this@MainActivity) } catch (e: Exception) { false }
                runOnUiThread {
                    val warn = if (ok) "" else "Не удалось скачать, показаны старые данные.\n\n"
                    preview.text = warn + safeText()
                    ScheduleWidget.draw(this@MainActivity)
                }
            }.start()
        }
        root.addView(info)
        root.addView(input)
        root.addView(btn)
        root.addView(preview)
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
