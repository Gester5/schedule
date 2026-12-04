package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View

/**
 * 2D HSV-палитра (насыщенность × яркость) + радужная полоса оттенка (Hue).
 */
class ColorPickerView(context: Context, initialColor: Int) : View(context) {

    private val hsv = FloatArray(3)
    var onColorChanged: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val hueHeight = 26f * density
    private val gap = 14f * density
    private val radius = 14f * density

    private val svRect = RectF()
    private val hueRect = RectF()
    private val svPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.WHITE
    }
    private val thumbShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        color = 0x55000000
    }

    private var dragTarget = 0 // 1 = SV-квадрат, 2 = полоса Hue

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        Color.colorToHSV(initialColor, hsv)
    }

    fun setColor(color: Int) {
        Color.colorToHSV(color, hsv)
        rebuildSvShader()
        invalidate()
    }

    fun currentColor(): Int = Color.HSVToColor(hsv)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (210f * density).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val pad = 8f * density
        val svBottom = h - pad - hueHeight - gap
        svRect.set(pad, pad, w - pad, svBottom.coerceAtLeast(pad + 40f * density))
        hueRect.set(pad, svRect.bottom + gap, w - pad, h - pad)

        val rainbow = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
        )
        huePaint.shader = LinearGradient(
            hueRect.left, 0f, hueRect.right, 0f, rainbow, null, Shader.TileMode.CLAMP
        )
        rebuildSvShader()
    }

    private fun rebuildSvShader() {
        if (svRect.width() <= 0f || svRect.height() <= 0f) return
        val pureHue = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        val sat = LinearGradient(svRect.left, 0f, svRect.right, 0f, Color.WHITE, pureHue, Shader.TileMode.CLAMP)
        val valGrad = LinearGradient(0f, svRect.top, 0f, svRect.bottom, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
        svPaint.shader = ComposeShader(sat, valGrad, PorterDuff.Mode.MULTIPLY)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(svRect, radius, radius, svPaint)
        canvas.drawRoundRect(hueRect, hueHeight / 2f, hueHeight / 2f, huePaint)

        // Маркер на 2D-палитре
        val sx = svRect.left + hsv[1] * svRect.width()
        val sy = svRect.top + (1f - hsv[2]) * svRect.height()
        val tr = 10f * density
        thumbFill.color = currentColor()
        canvas.drawCircle(sx, sy, tr, thumbShadow)
        canvas.drawCircle(sx, sy, tr, thumbFill)
        canvas.drawCircle(sx, sy, tr, thumbStroke)

        // Маркер на полосе оттенка
        val hx = hueRect.left + (hsv[0] / 360f) * hueRect.width()
        val hy = hueRect.centerY()
        val hr = hueHeight * 0.52f
        thumbFill.color = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        canvas.drawCircle(hx, hy, hr, thumbShadow)
        canvas.drawCircle(hx, hy, hr, thumbFill)
        canvas.drawCircle(hx, hy, hr, thumbStroke)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragTarget = if (event.y >= hueRect.top - gap * 0.5f) 2 else 1
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragTarget = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun updateFromTouch(x: Float, y: Float) {
        if (dragTarget == 1 && svRect.width() > 0f && svRect.height() > 0f) {
            hsv[1] = ((x - svRect.left) / svRect.width()).coerceIn(0f, 1f)
            hsv[2] = (1f - (y - svRect.top) / svRect.height()).coerceIn(0.08f, 1f)
        } else if (dragTarget == 2 && hueRect.width() > 0f) {
            hsv[0] = (((x - hueRect.left) / hueRect.width()).coerceIn(0f, 1f) * 360f) % 360f
            rebuildSvShader()
        }
        invalidate()
        onColorChanged?.invoke(currentColor())
    }
}
