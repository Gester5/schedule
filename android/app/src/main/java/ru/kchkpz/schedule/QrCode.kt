package ru.kchkpz.schedule

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Полностью автономный генератор QR-кодов (ISO/IEC 18004, режим Byte, коррекция ошибок M, версии 1..10).
 * Не требует интернета и сторонних библиотек; вмещает до 213 байт UTF-8.
 */
object QrCode {

    // Спецификация для уровня коррекции M (версии 1..10):
    // [dataCodewordsTotal, ecPerBlock, blocksG1, dataG1, blocksG2, dataG2]
    private val SPEC_M = arrayOf(
        intArrayOf(0, 0, 0, 0, 0, 0),
        intArrayOf(16, 10, 1, 16, 0, 0),   // V1  (21×21)
        intArrayOf(28, 16, 1, 28, 0, 0),   // V2  (25×25)
        intArrayOf(44, 26, 1, 44, 0, 0),   // V3  (29×29)
        intArrayOf(64, 18, 2, 32, 0, 0),   // V4  (33×33)
        intArrayOf(86, 24, 2, 43, 0, 0),   // V5  (37×37)
        intArrayOf(108, 16, 4, 27, 0, 0),  // V6  (41×41)
        intArrayOf(124, 18, 4, 31, 0, 0),  // V7  (45×45)
        intArrayOf(154, 22, 2, 38, 2, 39), // V8  (49×49)
        intArrayOf(182, 22, 3, 36, 2, 37), // V9  (53×53)
        intArrayOf(216, 26, 4, 43, 1, 44)  // V10 (57×57)
    )

    private val ALIGN_POS = arrayOf(
        intArrayOf(),
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50)
    )

    // Поле Галуа GF(256), примитивный полином 0x11D
    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            EXP[i] = v
            LOG[v] = i
            v = v shl 1
            if ((v and 0x100) != 0) v = v xor 0x11D
        }
        for (i in 255 until 512) EXP[i] = EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    private fun rsGenerator(deg: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until deg) {
            val next = IntArray(poly.size + 1)
            val factor = EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: ByteArray, ecLen: Int): ByteArray {
        val gen = rsGenerator(ecLen)
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    /** Кодирует UTF-8 строку в квадратную матрицу модулей (true = тёмный). */
    fun encode(text: String): Array<BooleanArray> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        var ver = 1
        while (ver <= 10) {
            val ccBits = if (ver < 10) 8 else 16
            val capBits = SPEC_M[ver][0] * 8
            if (4 + ccBits + bytes.size * 8 <= capBits) break
            ver++
        }
        require(ver <= 10) { "QR payload too long (${bytes.size} bytes)" }

        val spec = SPEC_M[ver]
        val totalDataCw = spec[0]
        val ecLen = spec[1]
        val b1 = spec[2]; val d1 = spec[3]
        val b2 = spec[4]; val d2 = spec[5]

        // 1. Битовый поток (режим Byte = 0100)
        val bits = ArrayList<Boolean>(totalDataCw * 8)
        fun pushBits(value: Int, len: Int) {
            for (i in len - 1 downTo 0) bits.add(((value ushr i) and 1) != 0)
        }
        pushBits(0b0100, 4)
        pushBits(bytes.size, if (ver < 10) 8 else 16)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)

        val capBits = totalDataCw * 8
        pushBits(0, minOf(4, capBits - bits.size))
        while (bits.size % 8 != 0) bits.add(false)
        var padToggle = true
        while (bits.size < capBits) {
            pushBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val rawData = ByteArray(totalDataCw) { idx ->
            var v = 0
            for (k in 0 until 8) {
                v = (v shl 1) or (if (bits[idx * 8 + k]) 1 else 0)
            }
            v.toByte()
        }

        // 2. Разбиение на блоки, вычисление Рида–Соломона и перемежение
        val dataBlocks = ArrayList<ByteArray>(b1 + b2)
        val ecBlocks = ArrayList<ByteArray>(b1 + b2)
        var offset = 0
        repeat(b1) {
            val blk = rawData.copyOfRange(offset, offset + d1)
            offset += d1
            dataBlocks.add(blk)
            ecBlocks.add(rsCompute(blk, ecLen))
        }
        repeat(b2) {
            val blk = rawData.copyOfRange(offset, offset + d2)
            offset += d2
            dataBlocks.add(blk)
            ecBlocks.add(rsCompute(blk, ecLen))
        }

        val maxDataLen = maxOf(d1, d2)
        val codewords = ArrayList<Byte>(totalDataCw + (b1 + b2) * ecLen)
        for (i in 0 until maxDataLen) {
            for (blk in dataBlocks) if (i < blk.size) codewords.add(blk[i])
        }
        for (i in 0 until ecLen) {
            for (blk in ecBlocks) codewords.add(blk[i])
        }

        // 3. Построение матрицы и функциональных шаблонов
        val size = ver * 4 + 17
        val mod = Array(size) { BooleanArray(size) }
        val isFunc = Array(size) { BooleanArray(size) }

        fun setFunc(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                mod[r][c] = dark
                isFunc[r][c] = true
            }
        }

        fun drawFinder(cr: Int, cc: Int) {
            for (dr in -4..4) {
                for (dc in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                    setFunc(cr + dr, cc + dc, dist != 2 && dist != 4)
                }
            }
        }

        // Поисковые шаблоны + сепараторы
        drawFinder(3, 3)
        drawFinder(3, size - 4)
        drawFinder(size - 4, 3)

        // Синхронизирующие линии
        for (i in 0 until size) {
            if (!isFunc[6][i]) setFunc(6, i, i % 2 == 0)
            if (!isFunc[i][6]) setFunc(i, 6, i % 2 == 0)
        }

        // Выравнивающие шаблоны
        val ap = ALIGN_POS[ver]
        for (r in ap) {
            for (c in ap) {
                if ((r == 6 && c == 6) || (r == 6 && c == size - 7) || (r == size - 7 && c == 6)) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                        setFunc(r + dr, c + dc, dist != 1)
                    }
                }
            }
        }

        // Резервирование зон форматной информации + фиксированный тёмный модуль
        drawFormatBits(mod, isFunc, size, 0, reserveOnly = true)
        setFunc(size - 8, 8, true)

        // Информация о версии (для V >= 7)
        if (ver >= 7) {
            var rem = ver shl 12
            for (i in 5 downTo 0) {
                if ((rem and (1 shl (i + 12))) != 0) rem = rem xor (0x1F25 shl i)
            }
            val vBits = (ver shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }

        // 4. Укладка битов данных зигзагом
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            val upward = ((right + 1) and 2) == 0
            for (vert in 0 until size) {
                val r = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val c = right - j
                    if (!isFunc[r][c]) {
                        var dark = false
                        if (bitIdx < totalBits) {
                            val b = codewords[bitIdx ushr 3].toInt() and 0xFF
                            dark = ((b ushr (7 - (bitIdx and 7))) and 1) != 0
                        }
                        mod[r][c] = dark
                        bitIdx++
                    }
                }
            }
            right -= 2
        }

        // 5. Подбор лучшей из 8 масок по штрафу ISO/IEC 18004
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            applyMask(mod, isFunc, size, mask)
            drawFormatBits(mod, isFunc, size, mask, reserveOnly = false)
            val pen = penalty(mod, size)
            if (pen < bestPenalty) {
                bestPenalty = pen
                bestMask = mask
            }
            applyMask(mod, isFunc, size, mask) // откат (XOR инволютивен)
        }
        applyMask(mod, isFunc, size, bestMask)
        drawFormatBits(mod, isFunc, size, bestMask, reserveOnly = false)
        return mod
    }

    private fun drawFormatBits(
        mod: Array<BooleanArray>,
        isFunc: Array<BooleanArray>,
        size: Int,
        mask: Int,
        reserveOnly: Boolean
    ) {
        // EC Level M = 0b00
        val data = mask and 7
        var rem = data shl 10
        for (i in 4 downTo 0) {
            if ((rem and (1 shl (i + 10))) != 0) rem = rem xor (0x537 shl i)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun put(r: Int, c: Int, bitIndex: Int) {
            isFunc[r][c] = true
            if (!reserveOnly) mod[r][c] = ((bits ushr bitIndex) and 1) != 0
        }

        for (i in 0..5) put(i, 8, i)
        put(7, 8, 6)
        put(8, 8, 7)
        put(8, 7, 8)
        for (i in 9..14) put(8, 14 - i, i)

        for (i in 0..7) put(8, size - 1 - i, i)
        for (i in 8..14) put(size - 15 + i, 8, i)
    }

    private fun applyMask(mod: Array<BooleanArray>, isFunc: Array<BooleanArray>, size: Int, mask: Int) {
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (isFunc[r][c]) continue
                val inv = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> (r / 2 + c / 3) % 2 == 0
                    5 -> (r * c) % 2 + (r * c) % 3 == 0
                    6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
                    else -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
                }
                if (inv) mod[r][c] = !mod[r][c]
            }
        }
    }

    private fun penalty(mod: Array<BooleanArray>, size: Int): Int {
        var score = 0
        // N1: серии >= 5 подряд по строкам и столбцам
        for (r in 0 until size) {
            var run = 1
            for (c in 1 until size) {
                if (mod[r][c] == mod[r][c - 1]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score++
                } else run = 1
            }
        }
        for (c in 0 until size) {
            var run = 1
            for (r in 1 until size) {
                if (mod[r][c] == mod[r - 1][c]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score++
                } else run = 1
            }
        }
        // N2: блоки 2×2 одного цвета
        for (r in 0 until size - 1) {
            for (c in 0 until size - 1) {
                val b = mod[r][c]
                if (b == mod[r][c + 1] && b == mod[r + 1][c] && b == mod[r + 1][c + 1]) score += 3
            }
        }
        // N3: паттерн 1011101 + 4 светлых
        fun checkPattern(arr: BooleanArray): Int {
            var s = 0
            for (i in 0..arr.size - 11) {
                val p1 = arr[i] && !arr[i + 1] && arr[i + 2] && arr[i + 3] && arr[i + 4] && !arr[i + 5] && arr[i + 6] &&
                    !arr[i + 7] && !arr[i + 8] && !arr[i + 9] && !arr[i + 10]
                val p2 = !arr[i] && !arr[i + 1] && !arr[i + 2] && !arr[i + 3] &&
                    arr[i + 4] && !arr[i + 5] && arr[i + 6] && arr[i + 7] && arr[i + 8] && !arr[i + 9] && arr[i + 10]
                if (p1 || p2) s += 40
            }
            return s
        }
        for (r in 0 until size) score += checkPattern(mod[r])
        val col = BooleanArray(size)
        for (c in 0 until size) {
            for (r in 0 until size) col[r] = mod[r][c]
            score += checkPattern(col)
        }
        // N4: баланс тёмных модулей около 50%
        var dark = 0
        for (r in 0 until size) for (c in 0 until size) if (mod[r][c]) dark++
        val pct = dark * 100 / (size * size)
        score += (kotlin.math.abs(pct - 50) / 5) * 10
        return score
    }

    /** Рисует чёткий QR-код на белой карточке с безопасной тихой зоной (4 модуля) для мгновенного сканирования. */
    fun renderBitmap(
        text: String,
        sizePx: Int = 640,
        fgColor: Int = Color.parseColor("#0F172A"),
        bgColor: Int = Color.WHITE
    ): Bitmap {
        val mat = encode(text)
        val n = mat.size
        val quiet = 4
        val total = n + quiet * 2
        val cell = sizePx.toFloat() / total
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), sizePx * 0.055f, sizePx * 0.055f, bgPaint)

        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
        val pad = cell * 0.03f
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!mat[r][c]) continue
                val x = (c + quiet) * cell
                val y = (r + quiet) * cell
                // Небольшой запас, чтобы не было волосяных щелей между соседними модулями
                canvas.drawRect(x - pad, y - pad, x + cell + pad, y + cell + pad, fgPaint)
            }
        }
        return bmp
    }
}
