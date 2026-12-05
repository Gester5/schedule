package ru.kchkpz.schedule

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

data class DesignPreset(
    val id: String,
    val name: String,
    val light: Boolean,
    val accentHex: String,
    val bgTop: Int,
    val bgMid: Int,
    val bgBot: Int,
    val glow1: Int,
    val glow2: Int
)

data class AppIconSpec(
    val id: String,
    val name: String,
    val aliasSuffix: String,
    val bgColor: Int,
    val fgRes: Int
)

data class LiveBgSpec(
    val id: String,
    val name: String,
    val chipColor: Int,
    val dotColor: Int,
    val darkOnly: Boolean = false
)

/**
 * Пользовательский фон (фото из галереи), живые анимированные фоны, дизайнерские пресеты и смена иконки.
 * Без внешних зависимостей: EXIF-поворот, 3-проходное гауссово размытие и скругление под glassmorphism.
 */
object CustomBg {
    private const val FILE_NAME = "custom_bg.jpg"

    val LIVE_BGS = listOf(
        LiveBgSpec("particles", "Неон", Color.parseColor("#0B1328"), Color.parseColor("#38BDF8")),
        LiveBgSpec("matrix", "Матрица", Color.parseColor("#03140B"), Color.parseColor("#10B981"), darkOnly = true),
        LiveBgSpec("aurora", "Сияние", Color.parseColor("#0B162C"), Color.parseColor("#A78BFA")),
        LiveBgSpec("rain", "Дождь", Color.parseColor("#0E1A2E"), Color.parseColor("#60A5FA")),
        LiveBgSpec("stars", "Космос", Color.parseColor("#060A1A"), Color.parseColor("#FDE047"), darkOnly = true)
    )

    val DESIGN_PRESETS = listOf(
        DesignPreset(
            id = "cyberpunk", name = "Киберпанк", light = false, accentHex = "#00E5FF",
            bgTop = Color.parseColor("#060B1E"), bgMid = Color.parseColor("#130E35"), bgBot = Color.parseColor("#210A38"),
            glow1 = Color.parseColor("#5200E5FF"), glow2 = Color.parseColor("#48D946EF")
        ),
        DesignPreset(
            id = "crimson", name = "Алый неон", light = false, accentHex = "#F43F5E",
            bgTop = Color.parseColor("#120509"), bgMid = Color.parseColor("#270A16"), bgBot = Color.parseColor("#13070B"),
            glow1 = Color.parseColor("#58F43F5E"), glow2 = Color.parseColor("#40FB923C")
        ),
        DesignPreset(
            id = "matrix", name = "Матрица", light = false, accentHex = "#10B981",
            bgTop = Color.parseColor("#030D09"), bgMid = Color.parseColor("#062319"), bgBot = Color.parseColor("#04110D"),
            glow1 = Color.parseColor("#5210B981"), glow2 = Color.parseColor("#3822D3EE")
        ),
        DesignPreset(
            id = "sakura", name = "Сакура", light = false, accentHex = "#F472B6",
            bgTop = Color.parseColor("#14091B"), bgMid = Color.parseColor("#291130"), bgBot = Color.parseColor("#180C22"),
            glow1 = Color.parseColor("#54F472B6"), glow2 = Color.parseColor("#44A855F7")
        ),
        DesignPreset(
            id = "snow", name = "Снежный", light = true, accentHex = "#0284C7",
            bgTop = Color.parseColor("#EFF6FF"), bgMid = Color.parseColor("#E0F2FE"), bgBot = Color.parseColor("#EEF2FF"),
            glow1 = Color.parseColor("#4438BDF8"), glow2 = Color.parseColor("#38818CF8")
        )
    )

    val APP_ICONS = listOf(
        AppIconSpec("neon", "Неон", ".IconNeon", Color.parseColor("#0F172A"), R.drawable.ic_launcher_fg),
        AppIconSpec("crimson", "Алый", ".IconCrimson", Color.parseColor("#1A0910"), R.drawable.ic_launcher_fg_crimson),
        AppIconSpec("emerald", "Изумруд", ".IconEmerald", Color.parseColor("#061A16"), R.drawable.ic_launcher_fg_emerald),
        AppIconSpec("violet", "Фиолет", ".IconViolet", Color.parseColor("#140D26"), R.drawable.ic_launcher_fg_violet),
        AppIconSpec("light", "Светлая", ".IconLight", Color.parseColor("#F8FAFC"), R.drawable.ic_launcher_fg_light)
    )

    fun switchAppIcon(c: Context, iconId: String): Boolean {
        val target = APP_ICONS.firstOrNull { it.id == iconId } ?: return false
        return try {
            val pm = c.packageManager
            val pkg = c.packageName
            // Сначала включаем новую иконку, и только потом выключаем остальные — ярлык никогда не пропадёт
            pm.setComponentEnabledSetting(
                ComponentName(pkg, pkg + target.aliasSuffix),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (ic in APP_ICONS) {
                if (ic.id == target.id) continue
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, pkg + ic.aliasSuffix),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            Repo.setAppIconId(c, target.id)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun presetById(id: String): DesignPreset? = DESIGN_PRESETS.firstOrNull { it.id == id }

    /** Есть ли активный фон для приложения (живой фон, дизайнерский пресет или своё фото). */
    fun hasActiveAppBackdrop(c: Context): Boolean =
        Repo.liveBg(c).isNotBlank() || presetById(Repo.bgPreset(c)) != null || (hasPhoto(c) && Repo.bgApplyApp(c))

    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedSrc: Bitmap? = null

    fun file(c: Context): File = File(c.filesDir, FILE_NAME)

    fun hasPhoto(c: Context): Boolean {
        val f = file(c)
        return f.exists() && f.length() > 100
    }

    fun invalidate() {
        cachedKey = null
        cachedSrc = null
    }

    /** Импортирует выбранную картинку во внутреннее хранилище (до 1280px, с учётом EXIF). */
    fun saveFromUri(c: Context, uri: Uri): Boolean {
        return try {
            val cr = c.contentResolver
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return false

            var sample = 1
            val maxDim = maxOf(opts.outWidth, opts.outHeight)
            while (maxDim / sample > 1280) sample *= 2

            val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decOpts) }
                ?: return false

            val rotDeg = try {
                cr.openInputStream(uri)?.use { stream ->
                    when (ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            } catch (_: Exception) { 0f }

            val oriented = if (rotDeg != 0f) {
                val m = Matrix().apply { postRotate(rotDeg) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                    if (it != raw) raw.recycle()
                }
            } else raw

            val scale = 1280f / maxOf(oriented.width, oriented.height).coerceAtLeast(1)
            val finalBmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    oriented,
                    (oriented.width * scale).toInt().coerceAtLeast(1),
                    (oriented.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it != oriented) oriented.recycle() }
            } else oriented

            val target = file(c)
            FileOutputStream(target).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            finalBmp.recycle()
            invalidate()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clear(c: Context) {
        try { file(c).delete() } catch (_: Exception) {}
        invalidate()
    }

    private fun loadSource(c: Context): Bitmap? {
        val f = file(c)
        if (!f.exists() || f.length() < 100) return null
        val key = "${f.lastModified()}_${f.length()}"
        if (cachedKey == key && cachedSrc != null && !cachedSrc!!.isRecycled) return cachedSrc
        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        cachedKey = key
        cachedSrc = bmp
        return bmp
    }

    /** Готовый размытый/затемнённый фон или дизайнерский градиент для окна приложения. */
    fun renderAppBackground(c: Context, wPx: Int, hPx: Int, light: Boolean): Bitmap? {
        val tw = wPx.coerceIn(240, 720)
        val th = hPx.coerceIn(320, 1280)
        val preset = presetById(Repo.bgPreset(c))
        if (preset != null) {
            return renderPresetBitmap(preset, tw, th, cornerRadiusPx = 0f)
        }
        if (!Repo.bgApplyApp(c)) return null
        val src = loadSource(c) ?: return null
        return renderProcessed(src, tw, th, cornerRadiusPx = 0f, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
    }

    /** Компактный скруглённый фон для RemoteViews (гарантированно укладывается в лимит Binder). */
    fun renderWidgetBackground(c: Context, mini: Boolean, light: Boolean): Bitmap? {
        val w = if (mini) 400 else 380
        val h = if (mini) 112 else 320
        val radius = 28f
        val live = Repo.liveBg(c)
        if (live.isNotBlank()) {
            val pal = Theme.current(c)
            return renderLiveWidgetBitmap(live, w, h, radius, pal.accentRaw, pal.accent2, light)
        }
        val preset = presetById(Repo.bgPreset(c))
        if (preset != null) {
            return renderPresetBitmap(preset, w, h, cornerRadiusPx = radius)
        }
        if (!Repo.bgApplyWidget(c)) return null
        val src = loadSource(c) ?: return null
        return renderProcessed(src, w, h, cornerRadiusPx = radius, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
    }

    /** Процедурный градиентный фон с мягкими неоновыми сферами для дизайнерского пресета. */
    fun renderPresetBitmap(p: DesignPreset, targetW: Int, targetH: Int, cornerRadiusPx: Float): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val wf = targetW.toFloat()
        val hf = targetH.toFloat()
        val rect = RectF(0f, 0f, wf, hf)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, wf * 0.65f, hf,
                intArrayOf(p.bgTop, p.bgMid, p.bgBot),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        if (cornerRadiusPx > 0f) canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, basePaint)
        else canvas.drawRect(rect, basePaint)

        val g1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                wf * 0.90f, hf * 0.12f, maxOf(wf, hf) * 0.72f,
                intArrayOf(p.glow1, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val g2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                wf * 0.10f, hf * 0.88f, maxOf(wf, hf) * 0.68f,
                intArrayOf(p.glow2, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        if (cornerRadiusPx > 0f) {
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, g1)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, g2)
        } else {
            canvas.drawRect(rect, g1)
            canvas.drawRect(rect, g2)
        }
        return out
    }

    /** Детализированный статический арт для виджета в стиле активного живого фона. */
    private fun renderLiveWidgetBitmap(
        mode: String,
        targetW: Int,
        targetH: Int,
        cornerRadiusPx: Float,
        acc1: Int,
        acc2: Int,
        light: Boolean
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val wf = targetW.toFloat()
        val hf = targetH.toFloat()
        val rect = RectF(0f, 0f, wf, hf)
        val clip = Path().apply { addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)

        fun alphaC(col: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))
        fun radial(cx: Float, cy: Float, r: Float, col: Int, a: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx, cy, r.coerceAtLeast(1f), intArrayOf(alphaC(col, a), alphaC(col, a / 3), Color.TRANSPARENT), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)
            }
            canvas.drawCircle(cx, cy, r, p)
        }

        val bgCols = when (mode) {
            "matrix" -> intArrayOf(Color.parseColor("#010704"), Color.parseColor("#03140B"), Color.parseColor("#010503"))
            "stars" -> intArrayOf(Color.parseColor("#02040D"), Color.parseColor("#060C20"), Color.parseColor("#030510"))
            "rain" -> if (light) intArrayOf(Color.parseColor("#C8D7E8"), Color.parseColor("#D8E4F2"), Color.parseColor("#C2D2E6"))
                else intArrayOf(Color.parseColor("#050B16"), Color.parseColor("#0D192E"), Color.parseColor("#071020"))
            "aurora" -> if (light) intArrayOf(Color.parseColor("#D5E8FF"), Color.parseColor("#E0F2FE"), Color.parseColor("#E6E0FF"))
                else intArrayOf(Color.parseColor("#020614"), Color.parseColor("#06162B"), Color.parseColor("#0B2036"))
            else -> if (light) intArrayOf(Color.parseColor("#DCEBFF"), Color.parseColor("#D0E2FF"), Color.parseColor("#E1E6FF"))
                else intArrayOf(Color.parseColor("#040816"), Color.parseColor("#0A132B"), Color.parseColor("#050918"))
        }
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, wf * 0.4f, hf, bgCols, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(rect, basePaint)

        val rng = Random(mode.hashCode() * 31 + targetH)
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

        when (mode) {
            "matrix" -> {
                radial(wf * 0.5f, hf * 0.45f, wf * 0.65f, Color.parseColor("#10B981"), 52)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER; textSize = 12f }
                val glyphs = "01アイウエオカキ79ЧКПЗ#"
                val cols = 22
                val cw = wf / cols
                for (i in 0 until cols) {
                    val cx = (i + 0.5f) * cw
                    val headY = hf * (0.25f + rng.nextFloat() * 0.85f)
                    val len = 6 + rng.nextInt(8)
                    for (k in 0 until len) {
                        val cy = headY - k * 14f
                        if (cy < -12f || cy > hf + 12f) continue
                        val ch = glyphs[(i * 7 + k * 5) % glyphs.length].toString()
                        tp.color = if (k == 0) Color.argb(215, 236, 253, 245) else Color.argb(((1f - k.toFloat() / len) * 140).toInt(), 16, 185, 129)
                        canvas.drawText(ch, cx, cy, tp)
                    }
                }
            }
            "aurora" -> {
                val slices = 34
                val sw = wf / slices
                val em = Color.parseColor("#10B981")
                val vi = Color.parseColor("#A855F7")
                for (i in 0 until slices) {
                    val u = i.toFloat() / slices
                    val x = i * sw
                    val w1 = sin(u * 4.5f + 0.6f) * 0.09f + sin(u * 8.2f) * 0.04f
                    val by = hf * (0.56f + w1)
                    val h = hf * 0.44f
                    val fade = sin(u * PI.toFloat()).toFloat()
                    fillP.color = alphaC(vi, (fade * (if (light) 48 else 64)).toInt())
                    canvas.drawRect(x, by - h, x + sw + 1.5f, by - h * 0.3f, fillP)
                    fillP.color = alphaC(em, (fade * (if (light) 64 else 95)).toInt())
                    canvas.drawRect(x, by - h * 0.55f, x + sw + 1.5f, by, fillP)
                }
                for (i in 0 until 26) {
                    fillP.color = alphaC(Color.WHITE, if (light) 120 else 165)
                    canvas.drawCircle(rng.nextFloat() * wf, rng.nextFloat() * hf * 0.65f, 1.1f + rng.nextFloat() * 1.2f, fillP)
                }
            }
            "rain" -> {
                val bokehCols = intArrayOf(Color.parseColor("#FBBF24"), Color.parseColor("#22D3EE"), acc1, acc2, Color.parseColor("#FB7185"))
                for (i in 0 until 9) {
                    radial(rng.nextFloat() * wf, rng.nextFloat() * hf, 26f + rng.nextFloat() * 44f, bokehCols[i % bokehCols.size], if (light) 52 else 78)
                }
                strokeP.strokeWidth = 1.4f
                for (i in 0 until 36) {
                    val x = rng.nextFloat() * wf
                    val y = rng.nextFloat() * hf
                    val l = 14f + rng.nextFloat() * 18f
                    strokeP.color = alphaC(if (i % 4 == 0) acc2 else acc1, if (light) 95 else 120)
                    canvas.drawLine(x, y, x + l * 0.22f, y - l, strokeP)
                }
            }
            "stars" -> {
                radial(wf * 0.24f, hf * 0.76f, wf * 0.52f, Color.parseColor("#7C3AED"), 82)
                radial(wf * 0.58f, hf * 0.44f, wf * 0.48f, Color.parseColor("#06B6D4"), 64)
                radial(wf * 0.80f, hf * 0.24f, wf * 0.40f, acc2, 68)
                // Планета с кольцом в углу
                val plX = wf * 0.84f; val plY = hf * 0.24f; val plR = min(wf, hf) * 0.16f
                radial(plX, plY, plR * 2.1f, acc1, 88)
                fillP.color = Color.parseColor("#111A30")
                canvas.drawCircle(plX, plY, plR, fillP)
                strokeP.strokeWidth = 2.0f
                strokeP.color = alphaC(acc1, 130)
                canvas.save(); canvas.rotate(-20f, plX, plY)
                canvas.drawOval(RectF(plX - plR * 2f, plY - plR * 0.42f, plX + plR * 2f, plY + plR * 0.42f), strokeP)
                canvas.restore()
                for (i in 0 until 54) {
                    val sx = rng.nextFloat() * wf; val sy = rng.nextFloat() * hf
                    val sr = 0.7f + rng.nextFloat() * 1.6f
                    fillP.color = alphaC(if (i % 7 == 0) acc1 else Color.WHITE, 145 + rng.nextInt(95))
                    canvas.drawCircle(sx, sy, sr, fillP)
                }
            }
            else -> {
                radial(wf * 0.16f, hf * 0.22f, wf * 0.55f, acc1, if (light) 64 else 88)
                radial(wf * 0.84f, hf * 0.80f, wf * 0.58f, acc2, if (light) 64 else 88)
                val n = 18
                val xs = FloatArray(n) { rng.nextFloat() * wf }
                val ys = FloatArray(n) { rng.nextFloat() * hf }
                strokeP.strokeWidth = 1.2f
                for (i in 0 until n) {
                    for (j in i + 1 until n) {
                        val d = hypot(xs[i] - xs[j], ys[i] - ys[j])
                        if (d < 105f) {
                            strokeP.color = alphaC(if (i % 3 == 0) acc2 else acc1, ((1f - d / 105f) * 115).toInt())
                            canvas.drawLine(xs[i], ys[i], xs[j], ys[j], strokeP)
                        }
                    }
                }
                for (i in 0 until n) {
                    val col = if (i % 3 == 0) acc2 else acc1
                    radial(xs[i], ys[i], 14f, col, if (light) 85 else 115)
                    fillP.color = alphaC(col, 225)
                    canvas.drawCircle(xs[i], ys[i], 2.6f, fillP)
                }
            }
        }

        canvas.restore()
        return out
    }

    /** Превью миниатюры для карточки «Оформление». */
    fun renderThumbnail(c: Context, light: Boolean): Bitmap? {
        val src = loadSource(c) ?: return null
        return renderProcessed(src, 160, 110, cornerRadiusPx = 18f, blur = (Repo.bgBlur(c) / 2), dimPct = Repo.bgDim(c), light = light)
    }

    private fun renderProcessed(
        src: Bitmap,
        targetW: Int,
        targetH: Int,
        cornerRadiusPx: Float,
        blur: Int,
        dimPct: Int,
        light: Boolean
    ): Bitmap {
        // 1. Center-crop в промежуточный буфер (для быстрого размытия ограничиваем ~260px по большей стороне)
        val workScale = if (blur > 0) (260f / maxOf(targetW, targetH)).coerceAtMost(1f) else 1f
        val ww = (targetW * workScale).toInt().coerceAtLeast(16)
        val wh = (targetH * workScale).toInt().coerceAtLeast(16)

        val work = Bitmap.createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        run {
            val cv = Canvas(work)
            val s = maxOf(ww.toFloat() / src.width, wh.toFloat() / src.height)
            val dx = (ww - src.width * s) / 2f
            val dy = (wh - src.height * s) / 2f
            val m = Matrix().apply {
                postScale(s, s)
                postTranslate(dx, dy)
            }
            cv.drawBitmap(src, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }

        // 2. Быстрое 3-проходное гауссово размытие (O(W*H), не зависит от радиуса)
        if (blur > 0) {
            val r = (blur * workScale * 1.15f).toInt().coerceIn(1, 24)
            fastBoxBlur3Pass(work, r)
        }

        // 3. Финальный буфер нужного размера + скругление + затемнение/осветление под тему
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val scaled = if (ww != targetW || wh != targetH) {
            Bitmap.createScaledBitmap(work, targetW, targetH, true).also { work.recycle() }
        } else work

        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (cornerRadiusPx > 0f) {
            imgPaint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, imgPaint)
        } else {
            canvas.drawBitmap(scaled, 0f, 0f, imgPaint)
        }
        scaled.recycle()

        // Слой затемнения (в светлой теме — мягкая светлая вуаль для читаемости тёмного текста)
        val scrimAlpha = (dimPct.coerceIn(0, 90) * 255 / 100)
        val scrimColor = if (light) {
            Color.argb(scrimAlpha, 0xF1, 0xF5, 0xF9)
        } else {
            Color.argb(scrimAlpha, 0x0B, 0x11, 0x20)
        }
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scrimColor }
        if (cornerRadiusPx > 0f) {
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, scrimPaint)
        } else {
            canvas.drawRect(rect, scrimPaint)
        }
        return out
    }

    private fun fastBoxBlur3Pass(bmp: Bitmap, radius: Int) {
        val w = bmp.width
        val h = bmp.height
        if (radius < 1 || w < 2 || h < 2) return
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        bmp.getPixels(pix, 0, w, 0, 0, w, h)
        val div = radius * 2 + 1
        val wm = w - 1
        val hm = h - 1

        repeat(3) {
            // Горизонтальный проход pix -> tmp
            for (y in 0 until h) {
                val row = y * w
                var sr = 0
                var sg = 0
                var sb = 0
                for (i in -radius..radius) {
                    val p = pix[row + i.coerceIn(0, wm)]
                    sr += (p shr 16) and 0xFF
                    sg += (p shr 8) and 0xFF
                    sb += p and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val pAdd = pix[row + (x + radius + 1).coerceAtMost(wm)]
                    val pSub = pix[row + (x - radius).coerceAtLeast(0)]
                    sr += ((pAdd shr 16) and 0xFF) - ((pSub shr 16) and 0xFF)
                    sg += ((pAdd shr 8) and 0xFF) - ((pSub shr 8) and 0xFF)
                    sb += (pAdd and 0xFF) - (pSub and 0xFF)
                }
            }
            // Вертикальный проход tmp -> pix
            for (x in 0 until w) {
                var sr = 0
                var sg = 0
                var sb = 0
                for (i in -radius..radius) {
                    val p = tmp[i.coerceIn(0, hm) * w + x]
                    sr += (p shr 16) and 0xFF
                    sg += (p shr 8) and 0xFF
                    sb += p and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val pAdd = tmp[(y + radius + 1).coerceAtMost(hm) * w + x]
                    val pSub = tmp[(y - radius).coerceAtLeast(0) * w + x]
                    sr += ((pAdd shr 16) and 0xFF) - ((pSub shr 16) and 0xFF)
                    sg += ((pAdd shr 8) and 0xFF) - ((pSub shr 8) and 0xFF)
                    sb += (pAdd and 0xFF) - (pSub and 0xFF)
                }
            }
        }
        bmp.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
