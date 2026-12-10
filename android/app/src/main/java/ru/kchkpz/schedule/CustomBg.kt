package ru.kchkpz.schedule

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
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
import kotlin.math.abs
import kotlin.math.cos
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
        LiveBgSpec("particles", "Неон", Color.parseColor("#0B1328"), Color.parseColor("#3B82F6")),
        LiveBgSpec("ocean", "Океан", Color.parseColor("#051428"), Color.parseColor("#38BDF8"), darkOnly = true),
        LiveBgSpec("aurora", "Сияние", Color.parseColor("#061923"), Color.parseColor("#22D3EE"), darkOnly = true),
        LiveBgSpec("sunset", "Закат", Color.parseColor("#1D0F24"), Color.parseColor("#FB923C"), darkOnly = true),
        LiveBgSpec("stars", "Космос", Color.parseColor("#050714"), Color.parseColor("#93C5FD"), darkOnly = true)
    )

    /** Встроенный градиент для «Светлой» темы оформления (бывший стиль «Снежный»). */
    val SNOW_LIGHT_PRESET = DesignPreset(
        id = "snow", name = "Снежный", light = true, accentHex = "#0284C7",
        bgTop = Color.parseColor("#EFF6FF"), bgMid = Color.parseColor("#E0F2FE"), bgBot = Color.parseColor("#EEF2FF"),
        glow1 = Color.parseColor("#4438BDF8"), glow2 = Color.parseColor("#38818CF8")
    )

    val DESIGN_PRESETS = listOf(
        DesignPreset(
            id = "liquid_glass", name = "Liquid Glass", light = false, accentHex = "#38BDF8",
            bgTop = Color.parseColor("#03050A"), bgMid = Color.parseColor("#080E1C"), bgBot = Color.parseColor("#040710"),
            glow1 = Color.parseColor("#2E38BDF8"), glow2 = Color.parseColor("#266366F1")
        ),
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

    /** Легаси-id «Стекло» ("glass") удалён и возвращает null (миграция "glass" -> "" делается в Repo). */
    fun presetById(id: String): DesignPreset? =
        if (id.isBlank() || id == "glass") null else DESIGN_PRESETS.firstOrNull { it.id == id }

    /** Есть ли активный фон для приложения (живой фон, дизайнерский пресет, своё фото или встроенная снежная светлая тема). */
    fun hasActiveAppBackdrop(c: Context): Boolean =
        Repo.liveBg(c).isNotBlank() || presetById(Repo.bgPreset(c)) != null || (hasPhoto(c) && Repo.bgApplyApp(c)) || Repo.lightTheme(c)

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
            return renderPresetBitmap(preset, tw, th, cornerRadiusPx = 0f, light = light)
        }
        if (Repo.bgApplyApp(c)) {
            val src = loadSource(c)
            if (src != null) {
                return renderProcessed(src, tw, th, cornerRadiusPx = 0f, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
            }
        }
        if (light) {
            return renderPresetBitmap(SNOW_LIGHT_PRESET, tw, th, cornerRadiusPx = 0f)
        }
        return null
    }

    /** Компактный скруглённый фон для RemoteViews под реальные пропорции виджета (без растяжения углов). */
    fun renderWidgetBackground(
        c: Context,
        mini: Boolean,
        light: Boolean,
        widthDp: Int = if (mini) 320 else 320,
        heightDp: Int = if (mini) 84 else 220
    ): Bitmap? {
        val safeW = widthDp.coerceIn(140, 460).toFloat()
        val safeH = heightDp.coerceIn(56, 460).toFloat()
        val scale = (420f / maxOf(safeW, safeH)).coerceIn(0.8f, 1.8f)
        val w = (safeW * scale).toInt().coerceIn(160, 420)
        val h = (safeH * scale).toInt().coerceIn(84, 420)
        val widgetRadiusDp = try {
            c.resources.getDimension(R.dimen.widget_radius) / c.resources.displayMetrics.density.coerceAtLeast(1f)
        } catch (_: Exception) { 18f }.coerceIn(14f, 32f)
        val radius = (widgetRadiusDp * scale).coerceIn(14f, minOf(w, h) * 0.45f)
        val live = Repo.liveBg(c)
        if (live.isNotBlank()) {
            val pal = Theme.current(c)
            return renderLiveWidgetBitmap(live, w, h, radius, pal.accentRaw, pal.accent2, light)
        }
        val preset = presetById(Repo.bgPreset(c))
        if (preset != null) {
            return renderPresetBitmap(preset, w, h, cornerRadiusPx = radius, light = light)
        }
        if (Repo.bgApplyWidget(c)) {
            val src = loadSource(c)
            if (src != null) {
                return renderProcessed(src, w, h, cornerRadiusPx = radius, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
            }
        }
        if (light) {
            return renderPresetBitmap(SNOW_LIGHT_PRESET, w, h, cornerRadiusPx = radius)
        }
        return null
    }

    /** Процедурный градиентный фон с мягкими неоновыми сферами для дизайнерского пресета (тёмный и светлый режимы). */
    fun renderPresetBitmap(p: DesignPreset, targetW: Int, targetH: Int, cornerRadiusPx: Float, light: Boolean = false): Bitmap {
        if (p.id == "liquid_glass") return renderLiquidGlassBitmap(targetW, targetH, cornerRadiusPx, light)
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val wf = targetW.toFloat()
        val hf = targetH.toFloat()
        val rect = RectF(0f, 0f, wf, hf)

        val cols = if (light && !p.light) {
            when (p.id) {
                "cyberpunk" -> intArrayOf(Color.parseColor("#ECFEFF"), Color.parseColor("#F5F3FF"), Color.parseColor("#FDF4FF"))
                "crimson" -> intArrayOf(Color.parseColor("#FFF1F2"), Color.parseColor("#FFE4E6"), Color.parseColor("#FFF7ED"))
                "matrix" -> intArrayOf(Color.parseColor("#ECFDF5"), Color.parseColor("#D1FAE5"), Color.parseColor("#ECFEFF"))
                "sakura" -> intArrayOf(Color.parseColor("#FDF2F8"), Color.parseColor("#FCE7F3"), Color.parseColor("#F5F3FF"))
                else -> intArrayOf(Color.parseColor("#F4F8FF"), Color.parseColor("#EEF2FF"), Color.parseColor("#F8FAFC"))
            }
        } else {
            intArrayOf(p.bgTop, p.bgMid, p.bgBot)
        }
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, wf * 0.65f, hf,
                cols,
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        if (cornerRadiusPx > 0f) canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, basePaint)
        else canvas.drawRect(rect, basePaint)

        fun soften(col: Int): Int = if (light && !p.light) {
            Color.argb((Color.alpha(col) * 0.55f).toInt().coerceIn(28, 86), Color.red(col), Color.green(col), Color.blue(col))
        } else col

        val g1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                wf * 0.90f, hf * 0.12f, maxOf(wf, hf) * 0.72f,
                intArrayOf(soften(p.glow1), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val g2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                wf * 0.10f, hf * 0.88f, maxOf(wf, hf) * 0.68f,
                intArrayOf(soften(p.glow2), Color.TRANSPARENT),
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

    /**
     * Обои «Liquid Glass»: глубокий полуночный сапфир, жидкие световые каустики (ледяной циан,
     * преломлённый фиолетово-индиговый), перламутровые дуги сияния и мягкие спекулярные блики —
     * чтобы полупрозрачное стекло карточек над ними действительно «преломляло» свет.
     * Рисуется в программный Bitmap-канвас, поэтому BlurMaskFilter работает на всех API.
     */
    private fun renderLiquidGlassBitmap(targetW: Int, targetH: Int, cornerRadiusPx: Float, light: Boolean = false): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val wf = targetW.toFloat()
        val hf = targetH.toFloat()
        val mn = minOf(wf, hf)
        val mx = maxOf(wf, hf)
        val rect = RectF(0f, 0f, wf, hf)
        canvas.save()
        if (cornerRadiusPx > 0f) {
            canvas.clipPath(Path().apply { addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) })
        }

        fun c(hex: String) = Color.parseColor(hex)
        fun blob(cx: Float, cy: Float, r: Float, inner: Int, mid: Int, midStop: Float = 0.46f) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isDither = true
                shader = RadialGradient(cx, cy, r.coerceAtLeast(1f), intArrayOf(inner, mid, Color.TRANSPARENT), floatArrayOf(0f, midStop, 1f), Shader.TileMode.CLAMP)
            }
            canvas.drawRect(rect, p)
        }

        if (light) {
            // Светлый Apple iOS 26 Liquid Glass: перламутровый небесно-ледяной аврора-фон
            canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isDither = true
                shader = LinearGradient(0f, 0f, wf * 0.7f, hf, intArrayOf(c("#EEF6FF"), c("#DBEAFE"), c("#EEF2FF")), floatArrayOf(0f, 0.50f, 1f), Shader.TileMode.CLAMP)
            })
            blob(wf * 0.88f, hf * 0.08f, mx * 0.62f, c("#6638BDF8"), c("#220EA5E9"))
            blob(wf * 0.08f, hf * 0.90f, mx * 0.64f, c("#52818CF8"), c("#1CA855F7"))
            blob(wf * 0.16f, hf * 0.32f, mx * 0.46f, c("#4060A5FA"), c("#143B82F6"))
            blob(wf * 0.90f, hf * 0.64f, mx * 0.42f, c("#32E879F9"), c("#10C084FC"))
            blob(wf * 0.55f, hf * 0.98f, mx * 0.50f, c("#362DD4BF"), c("#1214B8A6"))
            canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isDither = true
                shader = LinearGradient(0f, 0f, wf, hf * 0.6f, intArrayOf(c("#55FFFFFF"), Color.TRANSPARENT, c("#33FFFFFF")), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)
            })
            canvas.restore()
            return out
        }

        // 1. База: глубокий тёмный обсидиан -> ночной сапфир -> антрацит (настоящая тёмная тема без засветки).
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isDither = true
            shader = LinearGradient(0f, 0f, wf * 0.7f, hf, intArrayOf(c("#03050A"), c("#070D19"), c("#040710")), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)
        })

        // 2. Сдержанные глубинные световые объёмы (тёмное дымчатое стекло, без ярких белых пятен).
        blob(wf * 0.88f, hf * 0.08f, mx * 0.56f, c("#2E0284C7"), c("#120369A1"))          // глубокий ледяной циан
        blob(wf * 0.08f, hf * 0.90f, mx * 0.60f, c("#2C3730A3"), c("#10312E81"))          // глубокий индиго
        blob(wf * 0.14f, hf * 0.34f, mx * 0.44f, c("#221D4ED8"), c("#0C1E3A8A"))          // тёмный сапфир
        blob(wf * 0.90f, hf * 0.68f, mx * 0.40f, c("#1E6D28D9"), c("#0A4C1D95"))          // приглушённый фиолет
        blob(wf * 0.56f, hf * 1.00f, mx * 0.46f, c("#1C0E7490"), c("#08155E75"))          // морская глубина
        blob(wf * 0.50f, hf * 0.46f, mx * 0.48f, c("#4003050A"), c("#1C050812"))          // тёмный спокойный центр под текстом

        // 3. Тонкие преломлённые ленты света (сдержанный спекуляр).
        fun ribbon(path: Path, width: Float, blur: Float, cols: IntArray) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = width.coerceAtLeast(1f)
                isDither = true
                if (blur >= 0.5f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                shader = LinearGradient(0f, 0f, wf, 0f, cols, null, Shader.TileMode.CLAMP)
            }
            canvas.drawPath(path, p)
        }
        val arcTop = Path().apply {
            moveTo(-wf * 0.12f, hf * 0.30f)
            cubicTo(wf * 0.30f, hf * 0.14f, wf * 0.62f, hf * 0.42f, wf * 1.12f, hf * 0.22f)
        }
        val arcBot = Path().apply {
            moveTo(-wf * 0.12f, hf * 0.70f)
            cubicTo(wf * 0.28f, hf * 0.58f, wf * 0.72f, hf * 0.84f, wf * 1.12f, hf * 0.62f)
        }
        ribbon(arcTop, mn * 0.18f, mn * 0.09f, intArrayOf(Color.TRANSPARENT, c("#1838BDF8"), c("#1C0EA5E9"), c("#166366F1"), Color.TRANSPARENT))
        ribbon(arcBot, mn * 0.20f, mn * 0.10f, intArrayOf(Color.TRANSPARENT, c("#166366F1"), c("#148B5CF6"), c("#1238BDF8"), Color.TRANSPARENT))
        ribbon(arcTop, mn * 0.010f, mn * 0.006f, intArrayOf(Color.TRANSPARENT, c("#1E7DD3FC"), c("#28BAE6FD"), c("#1838BDF8"), Color.TRANSPARENT))
        ribbon(arcBot, mn * 0.009f, mn * 0.006f, intArrayOf(Color.TRANSPARENT, c("#18818CF8"), c("#22A5B4FC"), c("#1438BDF8"), Color.TRANSPARENT))

        // 4. Сетка тонких тёмных каустик.
        val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = (mn * 0.003f).coerceAtLeast(1f)
            maskFilter = BlurMaskFilter((mn * 0.004f).coerceAtLeast(0.8f), BlurMaskFilter.Blur.NORMAL)
        }
        val rng = Random(26_0814)
        for (i in 0 until 6) {
            val baseY = hf * (0.12f + i * 0.14f) + (rng.nextFloat() - 0.5f) * hf * 0.04f
            val amp = hf * (0.012f + rng.nextFloat() * 0.018f)
            val freq = (1.4f + rng.nextFloat() * 1.6f) * (2f * PI.toFloat()) / wf
            val phase = rng.nextFloat() * 6.28f
            val path = Path()
            var x = -wf * 0.05f
            path.moveTo(x, baseY + sin(x * freq + phase) * amp)
            val step = wf / 36f
            while (x <= wf * 1.05f) {
                x += step
                path.lineTo(x, baseY + sin(x * freq + phase) * amp + cos(x * freq * 0.5f + phase) * amp * 0.4f)
            }
            val col = if (i % 2 == 0) Color.argb(14, 125, 211, 252) else Color.argb(12, 129, 140, 248)
            causticPaint.shader = LinearGradient(0f, 0f, wf, 0f, intArrayOf(Color.TRANSPARENT, col, col, Color.TRANSPARENT), floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(path, causticPaint)
        }

        // 5. Едва заметные тёмно-сапфировые блики.
        blob(wf * 0.80f, hf * 0.15f, mn * 0.14f, c("#1E38BDF8"), c("#0A0284C7"), 0.35f)
        blob(wf * 0.22f, hf * 0.64f, mn * 0.12f, c("#186366F1"), c("#084338CA"), 0.35f)

        // 6. Глубокая обсидиановая виньетка по краям.
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isDither = true
            shader = RadialGradient(wf * 0.5f, hf * 0.48f, mx * 0.76f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, c("#B802040A")), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        })

        canvas.restore()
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
            "ocean" -> intArrayOf(Color.parseColor("#020612"), Color.parseColor("#091C36"), Color.parseColor("#030D1E"))
            "sunset" -> intArrayOf(Color.parseColor("#100A22"), Color.parseColor("#542042"), Color.parseColor("#1E0F24"))
            "stars" -> intArrayOf(Color.parseColor("#02040D"), Color.parseColor("#060C20"), Color.parseColor("#030510"))
            "aurora" -> intArrayOf(Color.parseColor("#020614"), Color.parseColor("#06162B"), Color.parseColor("#0B2036"))
            else -> if (light) intArrayOf(Color.parseColor("#ECECE9"), Color.parseColor("#E6EAF2"), Color.parseColor("#F5F5F4"))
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
            "ocean" -> {
                val mx = wf * 0.62f; val my = hf * 0.28f; val mr = (if (wf < hf) wf else hf) * 0.13f
                radial(mx, my, mr * 4.5f, Color.parseColor("#60A5FA"), 72)
                radial(mx, my, mr * 2.2f, Color.parseColor("#DBEAFE"), 96)
                fillP.color = Color.parseColor("#E2E8F0")
                canvas.drawCircle(mx, my, mr, fillP)
                for (i in 0 until 22) {
                    fillP.color = alphaC(Color.WHITE, 140)
                    canvas.drawCircle(rng.nextFloat() * wf, rng.nextFloat() * hf * 0.50f, 0.9f + rng.nextFloat() * 1.1f, fillP)
                }
                // Лунная дорожка на воде
                strokeP.strokeWidth = 2.0f
                for (i in 0 until 26) {
                    val f = i / 25f
                    val wy = hf * (0.56f + f * 0.42f)
                    val span = wf * (0.06f + f * 0.30f)
                    strokeP.color = alphaC(Color.parseColor("#BAE6FD"), (165 - f * 80).toInt())
                    canvas.drawLine(mx - span * 0.5f, wy, mx + span * 0.5f, wy, strokeP)
                }
            }
            "sunset" -> {
                val sx = wf * 0.56f; val sy = hf * 0.40f; val sr = (if (wf < hf) wf else hf) * 0.15f
                radial(sx, sy, sr * 4.8f, Color.parseColor("#F97316"), 110)
                radial(sx, sy, sr * 2.2f, Color.parseColor("#FDE68A"), 145)
                fillP.color = Color.parseColor("#FEF3C7")
                canvas.drawCircle(sx, sy, sr, fillP)
                // Две гряды альпийских гор на закате
                val mFar = Path().apply {
                    moveTo(0f, hf * 0.68f)
                    for (i in 0..24) {
                        val u = i / 24f
                        val mh = hf * (0.64f - abs(sin(u * 4.6f + 0.5f)) * 0.13f - abs(sin(u * 10.2f)) * 0.04f)
                        lineTo(u * wf, mh)
                    }
                    lineTo(wf, hf * 0.68f); close()
                }
                fillP.color = Color.parseColor("#2A1332")
                canvas.drawPath(mFar, fillP)
                val mNear = Path().apply {
                    moveTo(0f, hf * 0.72f)
                    for (i in 0..24) {
                        val u = i / 24f
                        val mh = hf * (0.71f - abs(sin(u * 6.0f + 2.1f)) * 0.08f)
                        lineTo(u * wf, mh)
                    }
                    lineTo(wf, hf * 0.72f); close()
                }
                fillP.color = Color.parseColor("#12091E")
                canvas.drawPath(mNear, fillP)
                // Золотая солнечная дорожка в озере
                strokeP.strokeWidth = 2.0f
                for (i in 0 until 20) {
                    val f = i / 19f
                    val wy = hf * (0.73f + f * 0.25f)
                    val span = wf * (0.08f + f * 0.28f)
                    strokeP.color = alphaC(Color.parseColor("#FDBA74"), (170 - f * 90).toInt())
                    canvas.drawLine(sx - span * 0.5f, wy, sx + span * 0.5f, wy, strokeP)
                }
            }
            "aurora" -> {
                val slices = 38
                val sw = wf / slices
                val em = Color.parseColor("#10B981")
                val cy = Color.parseColor("#22D3EE")
                val vi = Color.parseColor("#A855F7")
                for (i in 0 until slices) {
                    val u = i.toFloat() / slices
                    val x = i * sw
                    val w1 = sin(u * 4.5f + 0.6f) * 0.08f + sin(u * 8.2f) * 0.04f
                    val by = hf * (0.64f + w1)
                    val h = hf * 0.50f
                    val fade = sin(u * PI.toFloat()).toFloat()
                    fillP.color = alphaC(vi, (fade * 52).toInt())
                    canvas.drawRect(x, by - h, x + sw + 1.5f, by - h * 0.45f, fillP)
                    fillP.color = alphaC(cy, (fade * 66).toInt())
                    canvas.drawRect(x, by - h * 0.65f, x + sw + 1.5f, by - h * 0.18f, fillP)
                    fillP.color = alphaC(em, (fade * 92).toInt())
                    canvas.drawRect(x, by - h * 0.36f, x + sw + 1.5f, by, fillP)
                }
                for (i in 0 until 26) {
                    fillP.color = alphaC(Color.WHITE, 165)
                    canvas.drawCircle(rng.nextFloat() * wf, rng.nextFloat() * hf * 0.62f, 1.0f + rng.nextFloat() * 1.1f, fillP)
                }
                // Силуэт арктических гор и отражение сияния в озере
                val mPath = Path().apply {
                    moveTo(0f, hf * 0.78f)
                    for (i in 0..24) {
                        val u = i / 24f
                        val mh = hf * (0.76f - abs(sin(u * 5.2f + 0.8f)) * 0.10f - abs(sin(u * 11.4f)) * 0.04f)
                        lineTo(u * wf, mh)
                    }
                    lineTo(wf, hf * 0.78f)
                    close()
                }
                fillP.color = Color.parseColor("#040812")
                canvas.drawPath(mPath, fillP)
                radial(wf * 0.55f, hf * 0.90f, wf * 0.46f, em, 54)
            }
            "stars" -> {
                radial(wf * 0.24f, hf * 0.72f, wf * 0.58f, Color.parseColor("#6D28D9"), 92)
                radial(wf * 0.68f, hf * 0.28f, wf * 0.56f, Color.parseColor("#2563EB"), 88)
                radial(wf * 0.50f, hf * 0.52f, wf * 0.44f, Color.parseColor("#38BDF8"), 52)
                for (i in 0 until 78) {
                    val sx = rng.nextFloat() * wf; val sy = rng.nextFloat() * hf
                    val sr = 0.6f + rng.nextFloat() * 1.5f
                    val col = when {
                        i % 9 == 0 -> Color.parseColor("#93C5FD")
                        i % 13 == 0 -> Color.parseColor("#FDE68A")
                        else -> Color.WHITE
                    }
                    fillP.color = alphaC(col, 135 + rng.nextInt(115))
                    canvas.drawCircle(sx, sy, sr, fillP)
                }
            }
            else -> {
                radial(wf * 0.20f, hf * 0.26f, wf * 0.62f, acc1, if (light) 56 else 108)
                radial(wf * 0.80f, hf * 0.76f, wf * 0.64f, Color.parseColor("#22D3EE"), if (light) 46 else 86)
                strokeP.strokeWidth = 3.2f
                val silk = Path().apply {
                    moveTo(-10f, hf * 0.35f)
                    cubicTo(wf * 0.32f, hf * 0.12f, wf * 0.68f, hf * 0.78f, wf + 10f, hf * 0.46f)
                }
                strokeP.color = alphaC(acc1, if (light) 85 else 155)
                canvas.drawPath(silk, strokeP)
                strokeP.strokeWidth = 1.6f
                strokeP.color = alphaC(Color.WHITE, if (light) 110 else 130)
                canvas.drawPath(silk, strokeP)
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
