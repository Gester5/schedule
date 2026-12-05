package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Пользовательский фон (фото из галереи) для приложения и обоих виджетов.
 * Без внешних зависимостей: EXIF-поворот, 3-проходное гауссово размытие и скругление под glassmorphism.
 */
object CustomBg {
    private const val FILE_NAME = "custom_bg.jpg"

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

    /** Готовый размытый и затемнённый фон для окна приложения. */
    fun renderAppBackground(c: Context, wPx: Int, hPx: Int, light: Boolean): Bitmap? {
        if (!Repo.bgApplyApp(c)) return null
        val src = loadSource(c) ?: return null
        val tw = wPx.coerceIn(240, 720)
        val th = hPx.coerceIn(320, 1280)
        return renderProcessed(src, tw, th, cornerRadiusPx = 0f, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
    }

    /** Компактный скруглённый фон для RemoteViews (гарантированно укладывается в лимит Binder). */
    fun renderWidgetBackground(c: Context, mini: Boolean, light: Boolean): Bitmap? {
        if (!Repo.bgApplyWidget(c)) return null
        val src = loadSource(c) ?: return null
        val w = if (mini) 400 else 380
        val h = if (mini) 112 else 320
        val radius = if (mini) 28f else 28f
        return renderProcessed(src, w, h, cornerRadiusPx = radius, blur = Repo.bgBlur(c), dimPct = Repo.bgDim(c), light = light)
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
