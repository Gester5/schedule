package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Лёгкий неоновый салют (конфетти) в цветах активной темы при окончании последней пары дня.
 * Без сторонних библиотек; автоматически скрывается после анимации и не тратит ресурсы в простое.
 */
class ConfettiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var angle: Float,
        var vAngle: Float,
        val color: Int,
        val circle: Boolean
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val particles = ArrayList<Particle>(80)
    private var startMs = 0L
    private var lastMs = 0L
    private val durationMs = 2600L

    init {
        isClickable = false
        isFocusable = false
        visibility = GONE
    }

    fun burst(primary: Int, secondary: Int) {
        val density = resources.displayMetrics.density
        val w = if (width > 0) width.toFloat() else resources.displayMetrics.widthPixels.toFloat()
        val h = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()

        val colors = intArrayOf(
            primary,
            secondary,
            Color.WHITE,
            Color.parseColor("#FDE047"),
            blendLight(primary)
        )
        val rng = Random(SystemClock.uptimeMillis())
        particles.clear()

        // Двойной неоновый фонтан с левого и правого края верхней трети экрана
        val count = 76
        for (i in 0 until count) {
            val fromLeft = (i % 2 == 0)
            val ox = if (fromLeft) w * 0.14f else w * 0.86f
            val oy = h * 0.24f + (rng.nextFloat() - 0.5f) * 32f * density
            val baseAngle = if (fromLeft) -0.95f else -(Math.PI.toFloat() - 0.95f)
            val ang = baseAngle + (rng.nextFloat() - 0.5f) * 0.95f
            val speed = (280f + rng.nextFloat() * 440f) * density
            particles.add(
                Particle(
                    x = ox,
                    y = oy,
                    vx = cos(ang) * speed,
                    vy = sin(ang) * speed - 120f * density,
                    size = (4.5f + rng.nextFloat() * 5.5f) * density,
                    angle = rng.nextFloat() * 360f,
                    vAngle = (rng.nextFloat() - 0.5f) * 460f,
                    color = colors[i % colors.size],
                    circle = (i % 4 == 0)
                )
            )
        }

        val now = SystemClock.uptimeMillis()
        startMs = now
        lastMs = now
        visibility = VISIBLE
        postInvalidateOnAnimation()
    }

    private fun blendLight(c: Int): Int {
        val r = (Color.red(c) + 255) / 2
        val g = (Color.green(c) + 255) / 2
        val b = (Color.blue(c) + 255) / 2
        return Color.rgb(r, g, b)
    }

    override fun onDraw(canvas: Canvas) {
        if (particles.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val elapsed = now - startMs
        if (elapsed >= durationMs) {
            particles.clear()
            visibility = GONE
            return
        }

        val dt = ((now - lastMs).coerceIn(1L, 48L)) / 1000f
        lastMs = now
        val gravity = 690f * resources.displayMetrics.density
        val drag = 0.985f
        val fadeStart = durationMs * 0.62f
        val alphaFactor = if (elapsed > fadeStart) {
            (1f - (elapsed - fadeStart) / (durationMs - fadeStart)).coerceIn(0f, 1f)
        } else 1f
        val alphaByte = (alphaFactor * 245f).toInt().coerceIn(0, 255)

        for (p in particles) {
            p.vx *= drag
            p.vy = p.vy * drag + gravity * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.angle += p.vAngle * dt

            paint.color = Color.argb(alphaByte, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(p.angle)
            if (p.circle) {
                canvas.drawCircle(0f, 0f, p.size * 0.45f, paint)
            } else {
                val hw = p.size * 0.65f
                val hh = p.size * 0.34f
                rect.set(-hw, -hh, hw, hh)
                canvas.drawRoundRect(rect, hh * 0.6f, hh * 0.6f, paint)
            }
            canvas.restore()
        }

        postInvalidateOnAnimation()
    }
}
