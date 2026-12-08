package ru.kchkpz.schedule

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// =============================================================================
// МОДЕЛИ ДАННЫХ СЕТЕВОГО ГОРОДА (poo.susu.ru · NetSchool 5.23)
// =============================================================================

data class SgoSchool(val id: Int, val name: String)

data class SgoAssignType(val id: Int, val name: String, val abbr: String)

data class SgoMarkItem(
    val id: Long,
    val subject: String,
    val dateIso: String,
    val markText: String,       // "5", "4", "3", "2", "•", "Н", "ЗЧ" и т.д.
    val numericMark: Int?,      // 2..5 если числовая оценка
    val weight: Int,            // Шкала СГО: 10, 20, 30, 40, 50 (или 0 — без веса)
    val typeName: String,
    val typeAbbr: String,
    val title: String,
    val comment: String,
    val isDuty: Boolean
) {
    /**
     * Значение, учитываемое в средневзвешенном балле. Как и в отчётах Сетевого города («Получено оценок … Ср. балл»),
     * в средний идут ТОЛЬКО числовые отметки 5/4/3/2. «Точки» (•, долги) в средний НЕ входят —
     * раньше они считались как «2» и занижали балл (3.86 вместо официальных 4.01).
     */
    val effectiveValue: Int?
        get() = numericMark

    @Suppress("UNUSED_PARAMETER")
    fun effectiveValueOn(todayIso: String): Int? = numericMark
}

data class SgoOfficialSubject(
    val subject: String,
    val avg: Double?,
    val termMark: String
)

data class SgoSubjectSummary(
    val subject: String,
    val marks: List<SgoMarkItem>,
    val weightedAvg: Double?,
    val simpleAvg: Double?,
    val numericCount: Int,
    val dutyCount: Int,
    val officialAvg: Double? = null,
    val calcAvg: Double? = null,
    val termMark: String = ""
)

data class SgoAssignment(
    val id: Long,
    val typeId: Int,
    val typeName: String,
    val typeAbbr: String,
    val title: String,
    val dueDateIso: String,
    val markText: String?,
    val numericMark: Int?,
    val isDuty: Boolean,
    val weight: Int,            // 10, 20, 30, 40, 50 (или -1 до загрузки из /assigns/{id})
    val comment: String
)

data class SgoLesson(
    val number: Int,
    val subject: String,
    val startTime: String,
    val endTime: String,
    val room: String,
    val attendance: String,
    val assignments: List<SgoAssignment>
)

data class SgoDay(
    val dateIso: String,
    val lessons: List<SgoLesson>
)

data class SgoOverdue(
    val id: Long,
    val subject: String,
    val title: String,
    val typeName: String,
    val typeAbbr: String,
    val dueDateIso: String,
    val weight: Int = 10
)

data class SgoAnnouncement(
    val title: String,
    val author: String,
    val dateIso: String,
    val content: String
)

data class SgoMailMsg(
    val id: Long,
    val subject: String,
    val author: String,
    val dateIso: String,
    val unread: Boolean
)

data class SgoAssignDetail(
    val id: Long,
    val subject: String,
    val title: String,
    val description: String,
    val teacher: String,
    val typeName: String,
    val dueDateIso: String,
    val weight: Int,
    val attachments: List<Pair<Long, String>>
)

data class SgoSnapshot(
    val studentName: String,
    val className: String,
    val termName: String,
    val schoolName: String,
    val updatedAt: Long,
    val isDemo: Boolean,
    val days: List<SgoDay>,
    val overdues: List<SgoOverdue>,
    val announcements: List<SgoAnnouncement>,
    val mails: List<SgoMailMsg>,
    val weightsSynced: Boolean = true,
    val officialSubjects: List<SgoOfficialSubject> = emptyList(),
    val syncVersion: Int = CURRENT_SYNC_VERSION,
    /** Официальный «Итого → Ср. балл» из отчёта poo.susu.ru (если удалось распарсить). */
    val officialOverallGpa: Double? = null
) {
    companion object {
        // 3: точки больше не считаются как 2 + официальный «Итого» — просим тихую пересинхронизацию
        const val CURRENT_SYNC_VERSION = 3
    }
    fun allMarks(): List<SgoMarkItem> {
        val out = ArrayList<SgoMarkItem>()
        val seenAssignIds = HashSet<Long>()
        for (d in days) {
            for (l in d.lessons) {
                if (l.attendance.isNotBlank()) {
                    out.add(
                        SgoMarkItem(
                            id = (d.dateIso + l.subject + l.number).hashCode().toLong(),
                            subject = l.subject,
                            dateIso = d.dateIso,
                            markText = l.attendance,
                            numericMark = null,
                            weight = 0,
                            typeName = "Посещаемость",
                            typeAbbr = l.attendance,
                            title = "Отметка посещаемости",
                            comment = "",
                            isDuty = false
                        )
                    )
                }
                for (a in l.assignments) {
                    val mt = a.markText?.takeIf { it.isNotBlank() } ?: if (a.isDuty) "•" else null
                    if (mt != null) {
                        if (a.id > 0L && !seenAssignIds.add(a.id)) continue
                        val safeW = if (a.weight >= 0) a.weight else 10
                        out.add(
                            SgoMarkItem(
                                id = a.id,
                                subject = l.subject,
                                dateIso = a.dueDateIso.ifBlank { d.dateIso },
                                markText = mt,
                                numericMark = a.numericMark,
                                weight = safeW,
                                typeName = a.typeName,
                                typeAbbr = a.typeAbbr,
                                title = a.title,
                                comment = a.comment,
                                isDuty = a.isDuty
                            )
                        )
                    }
                }
            }
        }
        return out.sortedWith(compareByDescending<SgoMarkItem> { it.dateIso }.thenByDescending { it.id })
    }

    fun subjectSummaries(): List<SgoSubjectSummary> {
        val bySubj = LinkedHashMap<String, MutableList<SgoMarkItem>>()
        val seenIdsBySubj = HashMap<String, HashSet<Long>>()
        // Сохраняем предметы даже без оценок (из дневника)
        for (d in days) {
            for (l in d.lessons) {
                if (l.subject.isNotBlank()) {
                    bySubj.getOrPut(l.subject) { ArrayList() }
                }
            }
        }
        for (m in allMarks()) {
            if (m.numericMark != null || m.isDuty || m.markText in setOf("ЗЧ", "НЗ", "ЗАЧ", "Н/А")) {
                bySubj.getOrPut(m.subject) { ArrayList() }.add(m)
                if (m.id > 0L) seenIdsBySubj.getOrPut(m.subject.lowercase()) { HashSet() }.add(m.id)
            }
        }
        // Долги из pastMandatory, если вдруг не попали в дневник (дедупликация по assignId)
        val seenKeysBySubj = HashMap<String, HashSet<String>>()
        for ((subj, items) in bySubj) {
            val kset = seenKeysBySubj.getOrPut(subj.lowercase()) { HashSet() }
            for (m in items) kset.add("${m.dateIso}|${m.title}")
        }
        for (o in overdues) {
            val key = o.subject.lowercase()
            val seen = seenIdsBySubj.getOrPut(key) { HashSet() }
            val kseen = seenKeysBySubj.getOrPut(key) { HashSet() }
            if (o.id > 0L) {
                if (!seen.add(o.id)) continue
            } else {
                if (!kseen.add("${o.dueDateIso}|${o.title}")) continue
            }
            val existingSubj = bySubj.keys.firstOrNull { it.equals(o.subject, ignoreCase = true) } ?: o.subject
            bySubj.getOrPut(existingSubj) { ArrayList() }.add(
                SgoMarkItem(
                    id = o.id,
                    subject = existingSubj,
                    dateIso = o.dueDateIso,
                    markText = "•",
                    numericMark = null,
                    weight = if (o.weight >= 0) o.weight else 10,
                    typeName = o.typeName.ifBlank { "Обязательная работа" },
                    typeAbbr = o.typeAbbr.ifBlank { "•" },
                    title = o.title,
                    comment = "",
                    isDuty = true
                )
            )
        }
        val todayIso = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        fun normSubj(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase()
        val officialMap = HashMap<String, SgoOfficialSubject>()
        for (os in officialSubjects) {
            val k = normSubj(os.subject)
            // Старые снимки могли содержать строку «Итого» как будто это предмет — пропускаем её
            if (k.startsWith("итого") || k.startsWith("всего") || k.startsWith("средний балл")) continue
            if (k.isNotEmpty()) {
                officialMap[k] = os
                if (bySubj.keys.none { normSubj(it) == k }) {
                    bySubj[os.subject.trim()] = ArrayList()
                }
            }
        }
        return bySubj.entries.map { (subj, list) ->
            val sorted = list.sortedBy { it.dateIso }
            // Формула Сетевого города: ТОЛЬКО числовые оценки 5/4/3/2 («точки» не учитываются)
            // с реальными весами (10 / 20 / 30 / 40 / 50; вес 0 исключается из расчёта)
            var wSum = 0.0
            var wTot = 0.0
            var sSum = 0
            var sCnt = 0
            var numCnt = 0
            var dutyCnt = 0
            for (m in sorted) {
                if (m.numericMark != null) numCnt++
                if (m.isDuty && m.numericMark == null) dutyCnt++
                val eff = m.effectiveValueOn(todayIso)
                if (eff != null) {
                    sSum += eff
                    sCnt++
                    if (m.weight > 0) {
                        wSum += eff.toDouble() * m.weight.toDouble()
                        wTot += m.weight.toDouble()
                    }
                }
            }
            val calcAvg = if (wTot > 0.0) wSum / wTot else if (sCnt > 0) sSum.toDouble() / sCnt else null
            val sAvg = if (sCnt > 0) sSum.toDouble() / sCnt else null
            val off = officialMap[normSubj(subj)]
            val finalAvg = off?.avg ?: calcAvg
            SgoSubjectSummary(
                subject = subj,
                marks = sorted,
                weightedAvg = finalAvg,
                simpleAvg = sAvg,
                numericCount = numCnt,
                dutyCount = dutyCnt,
                officialAvg = off?.avg,
                calcAvg = calcAvg,
                termMark = off?.termMark ?: ""
            )
        }.sortedWith(
            compareByDescending<SgoSubjectSummary> { it.weightedAvg != null }
                .thenByDescending { it.weightedAvg ?: -1.0 }
                .thenBy { it.subject.lowercase() }
        )
    }

    /**
     * Общий средний балл как в строке «Итого» отчёта Сетевого города.
     * 1) Если официальный «Итого» распарсен — берём его как есть.
     * 2) Иначе — средневзвешенное по ВСЕМ числовым оценкам семестра: sum(mark·weight) / sum(weight).
     *    Раньше здесь усреднялись средние по предметам (предмет с одними «точками» давал 2.00 и тянул
     *    всё вниз), поэтому выходило 3.86 вместо 4.01.
     */
    fun overallGpa(): Double? {
        officialOverallGpa?.let { if (it in 1.0..5.0) return it }
        var wSum = 0.0
        var wTot = 0.0
        var sSum = 0.0
        var sCnt = 0
        val seen = HashSet<Long>()
        for (m in allMarks()) {
            val v = m.numericMark ?: continue
            if (v !in 1..5) continue
            if (m.id > 0L && !seen.add(m.id)) continue
            sSum += v
            sCnt++
            if (m.weight > 0) {
                wSum += v.toDouble() * m.weight.toDouble()
                wTot += m.weight.toDouble()
            }
        }
        return when {
            wTot > 0.0 -> wSum / wTot
            sCnt > 0 -> sSum / sCnt
            else -> {
                // Нет оценок в дневнике — среднее по официальным средним предметов (если есть)
                val offs = officialSubjects.mapNotNull { it.avg }.filter { it in 1.0..5.0 }
                if (offs.isEmpty()) null else offs.sum() / offs.size
            }
        }
    }

    fun markCounts(): IntArray {
        // [5, 4, 3, 2]
        val c = IntArray(4)
        for (m in allMarks()) {
            when (m.numericMark) {
                5 -> c[0]++
                4 -> c[1]++
                3 -> c[2]++
                2 -> c[3]++
            }
        }
        return c
    }

    fun absences(): List<SgoMarkItem> =
        allMarks().filter { it.markText.uppercase() in setOf("Н", "У", "Б", "О", "ОТ", "ОП", "УП", "НП", "ОСВ") }

    fun allDebts(): List<SgoOverdue> {
        val seenIds = HashSet<Long>()
        val seenKeys = HashSet<String>()
        val out = ArrayList<SgoOverdue>()
        for (o in overdues) {
            val ok = if (o.id > 0L) seenIds.add(o.id) else seenKeys.add("${o.subject}|${o.dueDateIso}|${o.title}")
            if (ok) out.add(o)
        }
        for (m in allMarks()) {
            if (m.isDuty && m.numericMark == null) {
                val ok = if (m.id > 0L) seenIds.add(m.id) else seenKeys.add("${m.subject}|${m.dateIso}|${m.title}")
                if (ok) {
                    out.add(SgoOverdue(m.id, m.subject, m.title.ifBlank { m.typeName }, m.typeName, m.typeAbbr, m.dateIso, m.weight))
                }
            }
        }
        return out.sortedByDescending { it.dueDateIso }
    }
}

class NetSchoolAuthException(message: String) : Exception(message)

// =============================================================================
// ПРЯМОЙ HTTPS-КЛИЕНТ СЕТЕВОГО ГОРОДА (https://poo.susu.ru)
// =============================================================================

object NetSchoolApi {
    const val BASE_URL = "https://poo.susu.ru"
    const val PORTAL_URL = "https://poo.susu.ru/?AL=Y"
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"

    private val DEFAULT_SCHOOLS = listOf(
        SgoSchool(3, "Политех.отделение МпК"),
        SgoSchool(2, "МпК ЮУрГУ")
    )

    private val DEFAULT_TYPES = mapOf(
        1 to SgoAssignType(1, "Практическая работа", "ПР"),
        2 to SgoAssignType(2, "Тематическая работа", "ТМ"),
        3 to SgoAssignType(3, "Домашнее задание", "ДЗ"),
        4 to SgoAssignType(4, "Контрольная работа", "К"),
        5 to SgoAssignType(5, "Самостоятельная работа", "С"),
        6 to SgoAssignType(6, "Лабораторная работа", "Л"),
        7 to SgoAssignType(7, "Проект", "П"),
        8 to SgoAssignType(8, "Диктант", "Д"),
        9 to SgoAssignType(9, "Реферат", "Р"),
        10 to SgoAssignType(10, "Ответ на уроке", "О"),
        11 to SgoAssignType(11, "Сочинение", "Ч"),
        12 to SgoAssignType(12, "Изложение", "И"),
        13 to SgoAssignType(13, "Зачёт", "З"),
        14 to SgoAssignType(14, "Тестирование", "Т"),
        16 to SgoAssignType(16, "Диагностическая контрольная работа", "ДКР")
    )

    // Живая сессия в памяти (обновляется автоматически при истечении)
    private val cookies = LinkedHashMap<String, String>()
    @Volatile private var accessToken: String = ""
    @Volatile private var sessionVer: String = ""
    @Volatile private var studentId: Int = -1
    @Volatile private var yearId: Int = -1
    @Volatile private var studentName: String = ""
    @Volatile private var schoolName: String = "Политех.отделение МпК"
    @Volatile private var schoolFullName: String = ""
    @Volatile private var serverDateFormat: String = "d.M.yy"
    @Volatile private var serverVersion: String = "5.23"
    @Volatile private var assignTypes: Map<Int, SgoAssignType> = DEFAULT_TYPES

    private var cid = 2
    private var sid = 74
    private var pid = 1
    private var cn = 3
    private var sft = 2

    private data class HttpResp(val code: Int, val body: String)

    /** Точная копия charCodeAt_ + hexMD5_ из https://poo.susu.ru/js/md5r.min.js */
    private fun sgoCp1251Bytes(s: String): ByteArray {
        val out = ByteArray(s.length)
        for (i in s.indices) {
            val c = s[i].code
            val b = when {
                c in 0..255 -> c
                c in 1040..1103 -> c - 848
                c == 1025 -> 168 // Ё
                c == 1105 -> 184 // ё
                c == 8470 -> 185 // №
                else -> 0
            }
            out[i] = (b and 0xFF).toByte()
        }
        return out
    }

    private fun hexMd5Sgo(s: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(sgoCp1251Bytes(s))
        val sb = StringBuilder(32)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun urlEnc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun buildForm(params: Map<String, String>): String =
        params.entries.joinToString("&") { (k, v) -> "${urlEnc(k)}=${urlEnc(v)}" }

    @Synchronized
    private fun cookieHeader(): String =
        cookies.entries.joinToString("; ") { (k, v) -> "$k=$v" }

    @Synchronized
    private fun captureCookies(conn: HttpURLConnection) {
        val map = conn.headerFields ?: return
        for ((k, vals) in map) {
            if (k != null && k.equals("Set-Cookie", ignoreCase = true) && vals != null) {
                for (raw in vals) {
                    val first = raw.substringBefore(';').trim()
                    val eq = first.indexOf('=')
                    if (eq > 0) {
                        val name = first.substring(0, eq).trim()
                        val value = first.substring(eq + 1).trim()
                        if (name.isNotEmpty()) cookies[name] = value
                    }
                }
            }
        }
    }

    private fun request(
        path: String,
        method: String = "GET",
        body: String? = null,
        contentType: String = "application/x-www-form-urlencoded; charset=UTF-8",
        useAuth: Boolean = true,
        readTimeoutMs: Int = 20_000,
        allowSecRetry: Boolean = true
    ): HttpResp {
        val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", PORTAL_URL)
            setRequestProperty("Origin", BASE_URL)
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Accept", "application/json, text/plain, */*")
            val ck = cookieHeader()
            if (ck.isNotEmpty()) setRequestProperty("Cookie", ck)
            if (useAuth && accessToken.isNotBlank()) setRequestProperty("at", accessToken)
            if (method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", contentType)
            }
        }
        try {
            if (method == "POST") {
                val bytes = (body ?: "").toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            captureCookies(conn)
            val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else ""
            val loc = conn.getHeaderField("Location") ?: ""
            val isSecWarn = (code == 200 && text.length < 1500 && text.contains("SecurityWarning.asp", ignoreCase = true)) ||
                (code in 300..399 && loc.contains("SecurityWarning.asp", ignoreCase = true))
            if (allowSecRetry && useAuth && isSecWarn && accessToken.isNotBlank()) {
                try {
                    request(
                        "/asp/SecurityWarning.asp",
                        "POST",
                        body = buildForm(mapOf("at" to accessToken, "WarnType" to "2")),
                        useAuth = true,
                        allowSecRetry = false
                    )
                } catch (_: Exception) {}
                return request(path, method, body, contentType, useAuth, readTimeoutMs, allowSecRetry = false)
            }
            return HttpResp(code, text)
        } finally {
            conn.disconnect()
        }
    }

    fun fetchSchools(): List<SgoSchool> {
        return try {
            val r = request("/webapi/prepareloginform", "GET", useAuth = false)
            if (r.code != 200) return DEFAULT_SCHOOLS
            val j = JSONObject(r.body)
            cid = j.optInt("cid", cid)
            sid = j.optInt("sid", sid)
            pid = j.optInt("pid", pid)
            cn = j.optInt("cn", cn)
            sft = j.optInt("sft", sft)
            val arr = j.optJSONArray("schools") ?: return DEFAULT_SCHOOLS
            val out = ArrayList<SgoSchool>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optInt("id", -1)
                val name = o.optString("name", "").trim()
                if (id > 0 && name.isNotEmpty()) out.add(SgoSchool(id, name))
            }
            // Политехническое отделение ЧКПЗ ставим первым
            out.sortedByDescending { it.id == 3 }.ifEmpty { DEFAULT_SCHOOLS }
        } catch (_: Exception) {
            DEFAULT_SCHOOLS
        }
    }

    fun loginAndLoadAll(
        context: Context,
        username: String,
        password: String,
        schoolId: Int,
        remember: Boolean
    ): SgoSnapshot {
        performLogin(username.trim(), password, schoolId)
        NetSchoolStore.saveCredentials(context, username.trim(), if (remember) password else "", schoolId, remember)
        val snap = loadFullSnapshot(context, schoolId)
        NetSchoolStore.saveSnapshot(context, snap)
        return snap
    }

    fun refreshWithSaved(context: Context): SgoSnapshot {
        val creds = NetSchoolStore.loadCredentials(context)
            ?: throw NetSchoolAuthException("Требуется повторный вход в Сетевой город")
        if (accessToken.isBlank() || studentId <= 0) {
            if (creds.password.isBlank()) {
                throw NetSchoolAuthException("Сессия истекла — введите пароль повторно")
            }
            performLogin(creds.username, creds.password, creds.schoolId)
        }
        return try {
            val snap = loadFullSnapshot(context, creds.schoolId)
            NetSchoolStore.saveSnapshot(context, snap)
            snap
        } catch (e: NetSchoolAuthException) {
            if (creds.password.isNotBlank()) {
                performLogin(creds.username, creds.password, creds.schoolId)
                val snap = loadFullSnapshot(context, creds.schoolId)
                NetSchoolStore.saveSnapshot(context, snap)
                snap
            } else throw e
        }
    }

    fun fetchWeek(context: Context, weekStart: LocalDate): List<SgoDay> {
        ensureSession(context)
        val weekEnd = weekStart.plusDays(6)
        val res = fetchDiaryRange(weekStart, weekEnd)
        val (hydratedDays, _, _) = hydrateAssignmentWeights(context, res.days, emptyList())
        return hydratedDays
    }

    fun fetchAssignmentDetail(context: Context, assignId: Long): SgoAssignDetail? {
        ensureSession(context)
        val r = request("/webapi/student/diary/assigns/$assignId?studentId=$studentId", "GET")
        if (r.code != 200 || r.body.isBlank()) return null
        val j = JSONObject(r.body)
        val id = j.optLong("id", assignId)
        val subj = j.optJSONObject("subjectGroup")?.optString("name", "")
            ?.ifBlank { j.optString("subjectName", "") } ?: j.optString("subjectName", "")
        val title = j.optString("assignmentName", "").trim()
        val desc = stripHtml(j.optString("description", ""))
        val teacher = j.optJSONArray("teachers")?.optJSONObject(0)?.optString("name", "")
            ?: j.optString("teacherName", "")
        val typeId = j.optInt("typeId", 0)
        val typeName = j.optString("typeName", "").ifBlank { assignTypes[typeId]?.name ?: "Задание" }
        val due = cleanIsoDate(j.optString("date", j.optString("dueDate", "")))
        val w = parseServerWeight(j) ?: 10
        if (id > 0L) {
            val rawW = parseServerWeight(j)
            if (rawW != null) {
                val cache = NetSchoolStore.loadWeightCache(context)
                cache[id] = rawW
                NetSchoolStore.saveWeightCache(context, cache)
            }
        }

        val files = ArrayList<Pair<Long, String>>()
        val inlineAtt = j.optJSONArray("attachments")
        if (inlineAtt != null) {
            for (i in 0 until inlineAtt.length()) {
                val o = inlineAtt.optJSONObject(i) ?: continue
                val aid = o.optLong("id", -1L)
                val fn = o.optString("originalFileName", o.optString("name", "")).trim()
                if (aid > 0 && fn.isNotEmpty()) files.add(aid to fn)
            }
        }
        if (files.isEmpty()) {
            try {
                val ar = request(
                    "/webapi/student/diary/get-attachments?studentId=$studentId",
                    "POST",
                    body = """{"assignId":[$assignId]}""",
                    contentType = "application/json; charset=UTF-8"
                )
                if (ar.code == 200 && ar.body.trim().startsWith("[")) {
                    val arr = JSONArray(ar.body)
                    val atts = arr.optJSONObject(0)?.optJSONArray("attachments")
                    if (atts != null) {
                        for (i in 0 until atts.length()) {
                            val o = atts.optJSONObject(i) ?: continue
                            val aid = o.optLong("id", -1L)
                            val fn = o.optString("originalFileName", o.optString("name", "")).trim()
                            if (aid > 0 && fn.isNotEmpty()) files.add(aid to fn)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return SgoAssignDetail(id, subj, title, desc, teacher, typeName, due, w, files)
    }

    fun logout(context: Context) {
        try {
            if (accessToken.isNotBlank()) {
                request("/webapi/auth/logout", "POST", body = "")
            }
        } catch (_: Exception) {}
        synchronized(this) { cookies.clear() }
        accessToken = ""
        studentId = -1
        yearId = -1
        studentName = ""
        NetSchoolStore.clearAll(context)
    }

    private fun ensureSession(context: Context) {
        if (accessToken.isNotBlank() && studentId > 0 && yearId > 0) return
        val creds = NetSchoolStore.loadCredentials(context)
            ?: throw NetSchoolAuthException("Требуется вход в Сетевой город")
        if (creds.password.isBlank()) throw NetSchoolAuthException("Сессия истекла — войдите снова")
        performLogin(creds.username, creds.password, creds.schoolId)
    }

    private fun performLogin(username: String, password: String, schoolId: Int) {
        if (username.isBlank() || password.isBlank()) {
            throw NetSchoolAuthException("Введите логин и пароль")
        }
        synchronized(this) { cookies.clear() }
        accessToken = ""
        studentId = -1
        yearId = -1

        // 1. Инициализация формы и параметров школы
        val schools = fetchSchools()
        schoolName = schools.firstOrNull { it.id == schoolId }?.name
            ?: if (schoolId == 2) "МпК ЮУрГУ" else "Политех.отделение МпК"

        // 2. Получаем сессионные куки
        request("/webapi/logindata", "GET", useAuth = false)

        // 3. Получаем соль, lt, ver
        val gd = request("/webapi/auth/getdata", "POST", body = "", useAuth = false)
        if (gd.code != 200 || gd.body.isBlank()) {
            throw Exception("Сервер poo.susu.ru недоступен (HTTP ${gd.code})")
        }
        val authJson = JSONObject(gd.body)
        val lt = authJson.optString("lt", "")
        val ver = authJson.optString("ver", "")
        val salt = authJson.optString("salt", "")
        if (salt.isBlank()) throw Exception("Не удалось получить параметры входа")
        sessionVer = ver

        // 4. Вычисляем двойной MD5 точно как /js/md5r.min.js
        val pw2 = hexMd5Sgo(salt + hexMd5Sgo(password))
        val pw = pw2.substring(0, password.length.coerceAtMost(pw2.length))

        val form = buildForm(
            linkedMapOf(
                "LoginType" to "1",
                "cid" to cid.toString(),
                "sid" to sid.toString(),
                "pid" to pid.toString(),
                "cn" to cn.toString(),
                "sft" to sft.toString(),
                "scid" to schoolId.toString(),
                "UN" to username,
                "PW" to pw,
                "lt" to lt,
                "pw2" to pw2,
                "ver" to ver
            )
        )
        val lr = request("/webapi/login", "POST", body = form, useAuth = false)
        if (lr.code == 409 || lr.code == 400 || lr.code == 401) {
            val msg = try {
                JSONObject(lr.body).optString("message", "").ifBlank { "Неверный логин или пароль" }
            } catch (_: Exception) {
                "Неверный логин или пароль"
            }
            throw NetSchoolAuthException(msg)
        }
        if (lr.code !in 200..299 || lr.body.isBlank()) {
            throw Exception("Ошибка входа (HTTP ${lr.code})")
        }
        val lj = JSONObject(lr.body)
        val at = lj.optString("at", "")
        if (at.isBlank()) {
            val msg = lj.optString("errorMessage", lj.optString("message", "Неверный логин или пароль"))
            throw NetSchoolAuthException(msg)
        }
        accessToken = at
        val userObj = lj.optJSONObject("accountInfo")?.optJSONObject("user")
        studentName = userObj?.optString("name", "")?.trim() ?: ""
        if (lj.optString("entryPoint", "").contains("SecurityWarning", ignoreCase = true)) {
            try {
                request(
                    "/asp/SecurityWarning.asp",
                    "POST",
                    body = buildForm(mapOf("at" to accessToken, "WarnType" to "2")),
                    useAuth = true,
                    allowSecRetry = false
                )
            } catch (_: Exception) {}
        }

        // 5. Инициализация дневника -> studentId
        val initR = request("/webapi/student/diary/init", "GET")
        if (initR.code == 401) throw NetSchoolAuthException("Сессия отклонена сервером")
        if (initR.code == 200 && initR.body.isNotBlank()) {
            val ij = JSONObject(initR.body)
            val curKey = ij.optInt("currentStudentId", 0)
            val students = ij.optJSONArray("students")
            if (students != null && students.length() > 0) {
                var picked: JSONObject? = null
                for (i in 0 until students.length()) {
                    val s = students.optJSONObject(i) ?: continue
                    if (s.optInt("studentId", -1) == curKey) {
                        picked = s
                        break
                    }
                }
                if (picked == null) {
                    picked = students.optJSONObject(curKey.coerceIn(0, students.length() - 1)) ?: students.optJSONObject(0)
                }
                if (picked != null) {
                    studentId = picked.optInt("studentId", -1)
                    val nick = picked.optString("nickName", picked.optString("name", "")).trim()
                    if (nick.isNotEmpty()) studentName = nick
                }
            }
        }

        // 6. Текущий учебный год -> yearId + метаданные сервера для отчёта успеваемости
        val yr = request("/webapi/years/current", "GET")
        if (yr.code == 200 && yr.body.isNotBlank()) {
            yearId = JSONObject(yr.body).optInt("id", -1)
        }
        try {
            val ctxR = request("/webapi/context", "GET")
            if (ctxR.code == 200 && ctxR.body.isNotBlank()) {
                val cj = JSONObject(ctxR.body)
                if (yearId <= 0) yearId = cj.optInt("schoolYearId", cj.optInt("yearId", -1))
                if (studentId <= 0) studentId = cj.optInt("userId", -1)
                val df = cj.optString("dateFormat", "").trim()
                if (df.isNotEmpty()) serverDateFormat = df
                val sv = cj.optString("version", "").trim()
                if (sv.isNotEmpty()) serverVersion = sv
            }
        } catch (_: Exception) {}
        if (yearId <= 0) {
            val yl = request("/webapi/mysettings/yearlist", "GET")
            if (yl.code == 200 && yl.body.trim().startsWith("[")) {
                yearId = JSONArray(yl.body).optJSONObject(0)?.optInt("id", -1) ?: -1
            }
        }
        try {
            val scR = request("/webapi/schools/$schoolId/card", "GET")
            if (scR.code == 200 && scR.body.isNotBlank()) {
                val ci = JSONObject(scR.body).optJSONObject("commonInfo")
                val fn = ci?.optString("fullSchoolName", "")?.trim() ?: ""
                if (fn.isNotEmpty()) schoolFullName = fn
            }
        } catch (_: Exception) {}

        // 7. Справочник типов работ (К, ПР, ДЗ, Л, О...)
        try {
            val tr = request("/webapi/grade/assignment/types?all=false", "GET")
            if (tr.code == 200 && tr.body.trim().startsWith("[")) {
                val arr = JSONArray(tr.body)
                val map = LinkedHashMap<Int, SgoAssignType>(DEFAULT_TYPES)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", -1)
                    val nm = o.optString("name", "").trim()
                    val ab = o.optString("abbr", "").trim()
                    if (id > 0 && nm.isNotEmpty()) map[id] = SgoAssignType(id, nm, ab.ifEmpty { nm.take(2) })
                }
                assignTypes = map
            }
        } catch (_: Exception) {}
    }

    private data class OfficialReportResult(
        val termStart: LocalDate?,
        val termEnd: LocalDate?,
        val termName: String,
        val subjects: List<SgoOfficialSubject>,
        val overallGpa: Double? = null
    )

    private fun loadFullSnapshot(context: Context, schoolId: Int): SgoSnapshot {
        val today = LocalDate.now()
        // 0. Получаем официальный «Отчет об успеваемости и посещаемости ученика» (studenttotal) —
        // отсюда берём точные границы текущего полугодия/четверти и 100% точные средние и итоговые оценки с poo.susu.ru
        val officialReport = fetchOfficialTermReport(schoolId)

        val fallbackStart = when {
            today.monthValue >= 9 -> LocalDate.of(today.year, 9, 1)
            today.monthValue == 1 && today.dayOfMonth <= 10 -> LocalDate.of(today.year - 1, 9, 1)
            else -> LocalDate.of(today.year, 1, 1)
        }
        val termStart = officialReport?.termStart ?: fallbackStart
        val termEnd = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusDays(7)

        val mergedDays = LinkedHashMap<String, SgoDay>()
        val inlineOverdues = ArrayList<SgoOverdue>()
        var termName = officialReport?.termName ?: ""
        var className = ""

        // 1. Пробуем загрузить весь семестр одним быстрым запросом
        val bulk = fetchDiaryRange(termStart, termEnd)
        if (termName.isBlank() && bulk.termName.isNotBlank()) termName = bulk.termName
        if (bulk.className.isNotBlank()) className = bulk.className
        for (d in bulk.days) mergedDays[d.dateIso] = d
        inlineOverdues.addAll(bulk.inlineOverdues)

        // 2. Если сервер ограничил диапазон 1 неделей, догружаем весь семестр (до 22 недель)
        val spanDays = if (bulk.days.size >= 2) {
            try {
                val minD = LocalDate.parse(bulk.days.minOf { it.dateIso })
                val maxD = LocalDate.parse(bulk.days.maxOf { it.dateIso })
                java.time.temporal.ChronoUnit.DAYS.between(minD, maxD)
            } catch (_: Exception) { 0L }
        } else 0L

        if (spanDays <= 10L) {
            val thisMon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            for (wOffset in 1 downTo -22) {
                val ws = thisMon.plusWeeks(wOffset.toLong())
                if (ws.isBefore(termStart.minusDays(6))) break
                try {
                    val wr = fetchDiaryRange(ws, ws.plusDays(6))
                    if (termName.isBlank() && wr.termName.isNotBlank()) termName = wr.termName
                    if (className.isBlank() && wr.className.isNotBlank()) className = wr.className
                    for (d in wr.days) mergedDays[d.dateIso] = d
                    inlineOverdues.addAll(wr.inlineOverdues)
                } catch (_: Exception) {}
            }
        }

        // 3. Долги (pastMandatory) — объединяем inline и отдельный эндпоинт без дублей
        val rawOverdues = LinkedHashMap<String, SgoOverdue>()
        for (o in inlineOverdues + fetchOverdues(termStart, termEnd)) {
            val k = if (o.id > 0L) "id:${o.id}" else "${o.subject.lowercase()}|${o.dueDateIso}|${o.title}"
            if (!rawOverdues.containsKey(k)) rawOverdues[k] = o
        }

        // 4. Подгружаем реальные веса (10 / 20 / 30 / 40 / 50; вес 0 сохраняем как 0) из /assigns/{id}
        val (hydratedDays, hydratedOverdues, weightsOk) = hydrateAssignmentWeights(
            context,
            mergedDays.values.sortedBy { it.dateIso },
            rawOverdues.values.toList()
        )

        // 5. Объявления колледжа
        val announcements = fetchAnnouncements()

        // 6. Сообщения (почта СГО, если доступна)
        val mails = fetchMails()

        return SgoSnapshot(
            studentName = studentName.ifBlank { "Студент" },
            className = className,
            termName = termName,
            schoolName = schoolName.ifBlank { if (schoolId == 2) "МпК ЮУрГУ" else "Политех.отделение МпК" },
            updatedAt = System.currentTimeMillis(),
            isDemo = false,
            days = hydratedDays,
            overdues = hydratedOverdues,
            announcements = announcements,
            mails = mails,
            weightsSynced = weightsOk,
            officialSubjects = officialReport?.subjects ?: emptyList(),
            syncVersion = SgoSnapshot.CURRENT_SYNC_VERSION,
            officialOverallGpa = officialReport?.overallGpa
        )
    }

    /**
     * Запрашивает официальный «Отчет об успеваемости и посещаемости ученика» (studenttotal)
     * через SignalR 1.5 Long Polling — тот же отчёт, что открывается и экспортируется в PDF на poo.susu.ru.
     */
    private fun fetchOfficialTermReport(schoolId: Int): OfficialReportResult? {
        if (accessToken.isBlank() || studentId <= 0 || yearId <= 0) return null
        return try {
            var metaJson: JSONObject? = null
            for (ep in listOf("/webapi/reports/studenttotal", "/webapi/v2/reports/studenttotal", "/webapi/reports/studentGrades")) {
                val r = request(ep, "GET", readTimeoutMs = 10_000)
                if (r.code == 200 && r.body.trim().startsWith("{")) {
                    val j = JSONObject(r.body)
                    if (j.optJSONArray("filterSources") != null) {
                        metaJson = j
                        break
                    }
                }
            }
            val filterSources = metaJson?.optJSONArray("filterSources") ?: return null

            fun findFilter(vararg ids: String): JSONObject? {
                for (i in 0 until filterSources.length()) {
                    val f = filterSources.optJSONObject(i) ?: continue
                    val fid = f.optString("filterId", "")
                    if (ids.any { it.equals(fid, ignoreCase = true) }) return f
                }
                return null
            }

            fun pickValue(f: JSONObject?): String {
                if (f == null) return ""
                val dv = f.optString("defaultValue", "").trim()
                if (dv.isNotEmpty() && dv != "null") return dv
                val items = f.optJSONArray("items") ?: return ""
                return items.optJSONObject(0)?.optString("value", "")?.trim() ?: ""
            }

            val sidFilter = findFilter("SID")
            val pclidFilter = findFilter("PCLID", "PCLID_IUP")
            val termFilter = findFilter("TERMID")
            var periodFilter = findFilter("period")

            var sidVal = pickValue(sidFilter)
            if (sidVal.isBlank()) sidVal = studentId.toString()
            val rawPclid = pickValue(pclidFilter)
            val pclidVal = rawPclid.substringBefore('_').trim()
            val termVal = pickValue(termFilter)

            var termTitle = ""
            val tItems = termFilter?.optJSONArray("items")
            if (tItems != null && termVal.isNotBlank()) {
                for (i in 0 until tItems.length()) {
                    val it = tItems.optJSONObject(i) ?: continue
                    if (it.optString("value", "").trim() == termVal) {
                        termTitle = it.optString("title", "").trim()
                        break
                    }
                }
            }

            fun extractPeriod(pf: JSONObject?): Pair<LocalDate, LocalDate>? {
                if (pf == null) return null
                val rObj = pf.optJSONObject("defaultRange") ?: pf.optJSONObject("range") ?: return null
                val sIso = cleanIsoDate(rObj.optString("start", ""))
                val eIso = cleanIsoDate(rObj.optString("end", ""))
                if (sIso.isBlank() || eIso.isBlank()) return null
                return try {
                    LocalDate.parse(sIso) to LocalDate.parse(eIso)
                } catch (_: Exception) { null }
            }

            var periodPair = extractPeriod(periodFilter)
            if (periodPair == null && termVal.isNotBlank()) {
                val initBody = JSONObject().apply {
                    put("params", JSONObject.NULL)
                    put("selectedData", JSONArray().apply {
                        put(JSONObject().put("filterId", "TERMID").put("filterValue", termVal))
                    })
                }.toString()
                for (ep in listOf(
                    "/webapi/reports/studenttotal/initfilters",
                    "/webapi/v2/reports/studenttotal/initfilters",
                    "/webapi/v2/reports/studentgrades/initfilters"
                )) {
                    val ir = request(ep, "POST", body = initBody, contentType = "application/json; charset=UTF-8", readTimeoutMs = 8_000)
                    if (ir.code == 200 && ir.body.trim().startsWith("[")) {
                        val arr = JSONArray(ir.body)
                        for (i in 0 until arr.length()) {
                            val f = arr.optJSONObject(i) ?: continue
                            if (f.optString("filterId", "").equals("period", ignoreCase = true)) {
                                periodPair = extractPeriod(f)
                                if (periodPair != null) break
                            }
                        }
                        if (periodPair != null) break
                    }
                }
            }

            val pStart = periodPair?.first
            val pEnd = periodPair?.second
            if (pclidVal.isBlank() || pStart == null || pEnd == null) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }

            val periodStr = "${pStart.format(DateTimeFormatter.ISO_LOCAL_DATE)}T00:00 - ${pEnd.format(DateTimeFormatter.ISO_LOCAL_DATE)}T00:00"
            val reqBody = JSONObject().apply {
                put("params", JSONArray().apply {
                    put(JSONObject().put("name", "DATEFORMAT").put("value", serverDateFormat.ifBlank { "d.M.yy" }))
                    put(JSONObject().put("name", "SCHOOLYEARID").put("value", yearId.toString()))
                    put(JSONObject().put("name", "SERVERTIMEZONE").put("value", 5))
                    put(JSONObject().put("name", "FULLSCHOOLNAME").put("value", schoolFullName.ifBlank { schoolName }))
                })
                put("selectedData", JSONArray().apply {
                    put(JSONObject().put("filterId", "SID").put("filterValue", sidVal))
                    put(JSONObject().put("filterId", "PCLID").put("filterValue", pclidVal))
                    if (termVal.isNotBlank()) put(JSONObject().put("filterId", "TERMID").put("filterValue", termVal))
                    put(JSONObject().put("filterId", "period").put("filterValue", periodStr))
                })
            }.toString()

            // SignalR 1.5 negotiate (legacy NetSchool 5.23..5.28)
            val connData = """[{"name":"queuehub"}]"""
            val negQs = "clientProtocol=1.5&connectionData=${urlEnc(connData)}&at=${urlEnc(accessToken)}" +
                if (sessionVer.isNotBlank()) "&_=${urlEnc(sessionVer)}" else ""
            val negR = request("/webapi/signalr/negotiate?$negQs", "GET", readTimeoutMs = 8_000)
            if (negR.code != 200 || !negR.body.trim().startsWith("{")) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }
            val negJ = JSONObject(negR.body)
            val connToken = negJ.optString("ConnectionToken", "").trim()
            val connId = negJ.optString("ConnectionId", "").trim()
            if (connToken.isBlank()) return OfficialReportResult(pStart, pEnd, termTitle, emptyList())

            // Queue report generation
            val isV24Plus = isServerVersionAtLeast(5, 24)
            val queueEndpoints = if (isV24Plus) {
                listOf("/webapi/v2/reports/studenttotal/queue", "/webapi/reports/studenttotal/queue")
            } else {
                listOf("/webapi/reports/studenttotal/queue", "/webapi/v2/reports/studenttotal/queue")
            }
            var taskId = -1L
            for (qEp in queueEndpoints) {
                val qr = request(qEp, "POST", body = reqBody, contentType = "application/json; charset=UTF-8", readTimeoutMs = 10_000)
                if (qr.code == 200 && qr.body.trim().startsWith("{")) {
                    taskId = JSONObject(qr.body).optLong("taskId", -1L)
                    if (taskId > 0L) break
                }
            }
            if (taskId <= 0L) return OfficialReportResult(pStart, pEnd, termTitle, emptyList())

            val tid = connId.take(1).ifBlank { "1" }
            val srQs = "transport=longPolling&clientProtocol=1.5&connectionData=${urlEnc(connData)}" +
                "&connectionToken=${urlEnc(connToken)}&tid=${urlEnc(tid)}&at=${urlEnc(accessToken)}" +
                if (sessionVer.isNotBlank()) "&_=${urlEnc(sessionVer)}" else ""

            val connR = request("/webapi/signalr/connect?$srQs", "POST", body = "", readTimeoutMs = 10_000)
            if (connR.code != 200 || !connR.body.trim().startsWith("{")) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }
            var messageId = JSONObject(connR.body).optString("C", "")

            val startR = request("/webapi/signalr/start?$srQs", "GET", readTimeoutMs = 8_000)
            if (startR.code != 200) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }

            val startArgs = JSONArray().apply {
                put(taskId)
                if (isV24Plus) put("report-v2")
            }
            val sendPayload = JSONObject().apply {
                put("I", 0)
                put("H", "queuehub")
                put("M", "StartTask")
                put("A", startArgs)
            }.toString()
            request("/webapi/signalr/send?$srQs", "POST", body = "data=${urlEnc(sendPayload)}", readTimeoutMs = 10_000)

            var fileCode = ""
            val deadline = System.currentTimeMillis() + 11_000L
            try {
                for (attempt in 0 until 12) {
                    if (System.currentTimeMillis() > deadline) break
                    val pollR = request(
                        "/webapi/signalr/poll?$srQs",
                        "POST",
                        body = buildForm(mapOf("messageId" to messageId)),
                        readTimeoutMs = 10_000
                    )
                    if (pollR.code != 200 || !pollR.body.trim().startsWith("{")) break
                    val pj = JSONObject(pollR.body)
                    val nextC = pj.optString("C", "")
                    if (nextC.isNotBlank()) messageId = nextC
                    val mArr = pj.optJSONArray("M")
                    if (mArr != null) {
                        var failed = false
                        for (mi in 0 until mArr.length()) {
                            val mo = mArr.optJSONObject(mi) ?: continue
                            val mName = mo.optString("M", "").lowercase()
                            val a0 = mo.optJSONArray("A")?.optJSONObject(0)
                            if (mName == "complete") {
                                fileCode = a0?.optString("Data", a0.optString("data", ""))?.trim() ?: ""
                                break
                            } else if (mName == "error") {
                                failed = true
                                break
                            }
                        }
                        if (fileCode.isNotBlank() || failed) break
                    }
                }
            } finally {
                try { request("/webapi/signalr/abort?$srQs", "POST", body = "", readTimeoutMs = 4_000) } catch (_: Exception) {}
            }

            if (fileCode.isBlank()) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }
            val fileR = request("/webapi/files/$fileCode", "GET", readTimeoutMs = 12_000)
            if (fileR.code != 200 || fileR.body.isBlank()) {
                return OfficialReportResult(pStart, pEnd, termTitle, emptyList())
            }
            val parsed = parseOfficialReportHtml(fileR.body)
            OfficialReportResult(pStart, pEnd, termTitle, parsed, parseOfficialOverallGpa(fileR.body))
        } catch (_: Exception) {
            null
        }
    }

    private fun isServerVersionAtLeast(reqMajor: Int, reqMinor: Int): Boolean {
        val parts = serverVersion.split(".")
        val maj = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return maj > reqMajor || (maj == reqMajor && min >= reqMinor)
    }

    /**
     * Парсит HTML официального отчёта «Отчет об успеваемости и посещаемости ученика» (<table class="table-print">):
     * извлекает название каждого предмета, его точную официальную «Среднюю оценку» и «Оценку за учебный период».
     */
    internal fun parseOfficialReportHtml(html: String): List<SgoOfficialSubject> {
        if (html.isBlank()) return emptyList()
        val tableMatch = Regex("(?is)<table[^>]*table-print[^>]*>(.*?)</table>").find(html) ?: return emptyList()
        val tableBody = tableMatch.groupValues[1]
        val rows = Regex("(?is)<tr[^>]*>(.*?)</tr>").findAll(tableBody).map { it.groupValues[1] }.toList()
        if (rows.size < 3) return emptyList()

        // Заголовки итоговых/средних столбцов в первой строке таблицы (th с rowspan, кроме первого «Предмет»)
        val summaryHeaders = ArrayList<String>()
        val thRegex = Regex("(?is)<th([^>]*)>(.*?)</th>")
        for (m in thRegex.findAll(rows[0])) {
            val attrs = m.groupValues[1]
            if (attrs.contains("rowspan", ignoreCase = true)) {
                val txt = cleanHtmlCell(m.groupValues[2])
                summaryHeaders.add(txt)
            }
        }
        if (summaryHeaders.isNotEmpty()) summaryHeaders.removeAt(0) // убираем «Предмет»

        val tdRegex = Regex("(?is)<td([^>]*)>(.*?)</td>")
        val out = ArrayList<SgoOfficialSubject>()
        for (rIdx in 2 until rows.size) {
            val cells = tdRegex.findAll(rows[rIdx]).map { it.groupValues[1] to cleanHtmlCell(it.groupValues[2]) }.toList()
            if (cells.isEmpty()) continue
            val subjName = cells[0].second
            if (subjName.isBlank() || subjName.equals("Предмет", ignoreCase = true)) continue
            // Строка «Итого» / «Средний балл» — это НЕ предмет (раньше она попадала в список предметов)
            if (isTotalRowLabel(subjName)) continue

            // Ищем итоговые ячейки: в NetSchool они помечены классом cell-num-2 (или это последние summaryHeaders.size ячеек)
            var numCells = cells.drop(1).filter { it.first.contains("cell-num-2", ignoreCase = true) }.map { it.second }
            if (numCells.isEmpty() && summaryHeaders.isNotEmpty() && cells.size > summaryHeaders.size) {
                numCells = cells.takeLast(summaryHeaders.size).map { it.second }
            }
            if (numCells.isEmpty()) continue

            var officialAvg: Double? = null
            var termMark = ""
            if (summaryHeaders.size == numCells.size && summaryHeaders.isNotEmpty()) {
                for (i in summaryHeaders.indices) {
                    val h = summaryHeaders[i].lowercase()
                    val v = numCells[i].trim()
                    if (v.isBlank() || v == "-" || v == "—") continue
                    when {
                        h.contains("средн") -> {
                            val d = v.replace(",", ".").toDoubleOrNull()
                            if (d != null && d in 1.0..5.0) officialAvg = d
                        }
                        h.contains("итог") || h.contains("период") || h.contains("полугод") || h.contains("четверт") || h.contains("оценка за") -> {
                            termMark = v
                        }
                    }
                }
            } else {
                // Фоллбэк: предпоследняя/первая итоговая — средняя, последняя — итоговая за период
                val avgStr = numCells.firstOrNull()?.replace(",", ".")
                val d = avgStr?.toDoubleOrNull()
                if (d != null && d in 1.0..5.0) officialAvg = d
                if (numCells.size >= 2) {
                    val tm = numCells.last().trim()
                    if (tm.isNotBlank() && tm != "-" && tm != "—") termMark = tm
                }
            }
            out.add(SgoOfficialSubject(subjName, officialAvg, termMark))
        }
        return out
    }

    private fun isTotalRowLabel(s: String): Boolean {
        val t = s.trim().lowercase()
        return t.startsWith("итого") || t.startsWith("всего") || t.startsWith("средний балл") || t.startsWith("ср. балл")
    }

    /**
     * Ищет в HTML отчёта poo.susu.ru строку «Итого» и достаёт из неё официальный общий «Ср. балл»
     * (например «Итого | 64 | 41 | 12 | 17 | 4,01» → 4.01). Количества оценок — целые числа,
     * поэтому берём последнее число с дробной частью в диапазоне 1..5.
     */
    internal fun parseOfficialOverallGpa(html: String): Double? {
        if (html.isBlank()) return null
        val rowRegex = Regex("(?is)<tr[^>]*>(.*?)</tr>")
        val cellRegex = Regex("(?is)<t[dh]([^>]*)>(.*?)</t[dh]>")
        var avgColIdx = -1
        var found: Double? = null
        for (rm in rowRegex.findAll(html)) {
            val rawCells = cellRegex.findAll(rm.groupValues[1])
                .map { it.groupValues[1] to cleanHtmlCell(it.groupValues[2]) }
                .toList()
            if (rawCells.size < 2) continue
            // Определяем индекс столбца «Ср. балл» / «Средняя оценка», учитывая сдвиг при rowspan на «Предмет»
            if (avgColIdx < 0) {
                val isSubHeader = rawCells[0].second.lowercase().let { !it.contains("предмет") && (it.contains("5") || it == "«5»" || it == "\"5\"") }
                val colShift = if (isSubHeader) 1 else 0
                rawCells.forEachIndexed { idx, (_, txt) ->
                    val low = txt.lowercase()
                    if (low.contains("ср. балл") || low.contains("средн")) avgColIdx = idx + colShift
                }
            }
            if (!isTotalRowLabel(rawCells[0].second)) continue
            // 1) Приоритет: дробное число вида 4,01 или 4.01 в диапазоне 1..5
            var best: Double? = null
            for ((_, txt) in rawCells.drop(1)) {
                val v = txt.trim()
                if (!Regex("^\\d[.,]\\d{1,2}$").matches(v)) continue
                val d = v.replace(",", ".").toDoubleOrNull() ?: continue
                if (d in 1.0..5.0) best = d
            }
            // 2) Если средний балл ровно целый (например «4» или «5»), берём из ячейки cell-num-2 или столбца «Ср. балл»
            if (best == null) {
                val byClass = rawCells.drop(1)
                    .firstOrNull { it.first.contains("cell-num-2", ignoreCase = true) }
                    ?.second?.replace(",", ".")?.toDoubleOrNull()
                    ?.takeIf { it in 1.0..5.0 }
                val byHeader = if (avgColIdx in 1 until rawCells.size) {
                    rawCells[avgColIdx].second.replace(",", ".").toDoubleOrNull()?.takeIf { it in 1.0..5.0 }
                } else null
                best = byClass ?: byHeader
            }
            if (best != null) found = best
        }
        return found
    }

    private fun cleanHtmlCell(raw: String): String {
        return raw
            .replace(Regex("(?is)<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#160;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Догружаем недостающие веса (10 / 20 / 30 / 40 / 50; 0 = не учитывается) из /webapi/student/diary/assigns/{id}
     * в 3 потока (щадяще для ASP.NET-сессии) с повтором при сбое и без отравления кэша дефолтной десяткой.
     */
    private fun hydrateAssignmentWeights(
        context: Context,
        days: List<SgoDay>,
        overdues: List<SgoOverdue>
    ): Triple<List<SgoDay>, List<SgoOverdue>, Boolean> {
        val cache = NetSchoolStore.loadWeightCache(context)
        val toFetch = LinkedHashSet<Long>()
        var cacheDirty = false

        for (d in days) {
            for (l in d.lessons) {
                for (a in l.assignments) {
                    if (a.id <= 0L) continue
                    val needsWeight = a.numericMark != null || a.isDuty || !a.markText.isNullOrBlank()
                    if (a.weight > 0) {
                        if (cache[a.id] != a.weight) {
                            cache[a.id] = a.weight
                            cacheDirty = true
                        }
                    } else if (needsWeight && !cache.containsKey(a.id)) {
                        toFetch.add(a.id)
                    }
                }
            }
        }
        for (o in overdues) {
            if (o.id <= 0L) continue
            if (o.weight > 0) {
                if (cache[o.id] != o.weight) {
                    cache[o.id] = o.weight
                    cacheDirty = true
                }
            } else if (!cache.containsKey(o.id)) {
                toFetch.add(o.id)
            }
        }

        var allResolved = true
        if (toFetch.isNotEmpty() && studentId > 0 && accessToken.isNotBlank()) {
            val fetched = ConcurrentHashMap<Long, Int>()
            val pool = Executors.newFixedThreadPool(3)
            try {
                val tasks = toFetch.map { aid ->
                    pool.submit {
                        val w = fetchSingleAssignWeight(aid) ?: fetchSingleAssignWeight(aid)
                        if (w != null) fetched[aid] = w
                    }
                }
                val deadline = System.currentTimeMillis() + 26_000L
                for (f in tasks) {
                    val left = (deadline - System.currentTimeMillis()).coerceAtLeast(100L)
                    try {
                        f.get(left, TimeUnit.MILLISECONDS)
                    } catch (_: Exception) {
                        allResolved = false
                    }
                }
            } finally {
                pool.shutdownNow()
            }
            if (fetched.isNotEmpty()) {
                cache.putAll(fetched)
                cacheDirty = true
            }
            if (fetched.size < toFetch.size) allResolved = false
        }

        if (cacheDirty) {
            NetSchoolStore.saveWeightCache(context, cache)
        }

        val outDays = days.map { d ->
            d.copy(
                lessons = d.lessons.map { l ->
                    l.copy(
                        assignments = l.assignments.map { a ->
                            val resolved = when {
                                a.weight > 0 -> a.weight
                                a.id > 0L && cache.containsKey(a.id) -> cache[a.id] ?: 10
                                a.weight == -2 -> 0
                                else -> 10
                            }
                            if (resolved == a.weight) a else a.copy(weight = resolved)
                        }
                    )
                }
            )
        }
        val outOverdues = overdues.map { o ->
            val resolved = when {
                o.weight > 0 -> o.weight
                o.id > 0L && cache.containsKey(o.id) -> cache[o.id] ?: 10
                o.weight == -2 -> 0
                else -> 10
            }
            if (resolved == o.weight) o else o.copy(weight = resolved)
        }
        return Triple(outDays, outOverdues, allResolved)
    }

    private fun fetchSingleAssignWeight(assignId: Long): Int? {
        return try {
            val r = request("/webapi/student/diary/assigns/$assignId?studentId=$studentId", "GET", readTimeoutMs = 12_000)
            if (r.code != 200 || !r.body.trim().startsWith("{")) return null
            val j = JSONObject(r.body)
            parseServerWeight(j)
        } catch (_: Exception) {
            null
        }
    }

    private data class DiaryRangeResult(
        val termName: String,
        val className: String,
        val days: List<SgoDay>,
        val inlineOverdues: List<SgoOverdue>
    )

    private fun fetchDiaryRange(start: LocalDate, end: LocalDate): DiaryRangeResult {
        val qs = "studentId=$studentId&yearId=$yearId&weekStart=${start.format(DateTimeFormatter.ISO_LOCAL_DATE)}&weekEnd=${end.format(DateTimeFormatter.ISO_LOCAL_DATE)}&withLaAssigns=true&withPastMandatory=true"
        val r = request("/webapi/student/diary?$qs", "GET")
        if (r.code == 401) throw NetSchoolAuthException("Сессия истекла")
        if (r.code != 200 || r.body.isBlank()) return DiaryRangeResult("", "", emptyList(), emptyList())
        val j = JSONObject(r.body)
        val termName = j.optString("termName", "").trim()
        val className = j.optString("className", "").trim()

        val inlineOverdues = ArrayList<SgoOverdue>()
        val pmArr = j.optJSONArray("pastMandatory")
        if (pmArr != null) {
            for (i in 0 until pmArr.length()) {
                val o = pmArr.optJSONObject(i) ?: continue
                parseOverdueObj(o, i)?.let { inlineOverdues.add(it) }
            }
        }

        val wd = j.optJSONArray("weekDays") ?: return DiaryRangeResult(termName, className, emptyList(), inlineOverdues)
        val daysByIso = LinkedHashMap<String, MutableList<SgoLesson>>()
        for (i in 0 until wd.length()) {
            val dj = wd.optJSONObject(i) ?: continue
            val dateIso = cleanIsoDate(dj.optString("date", ""))
            if (dateIso.isBlank()) continue
            val lArr = dj.optJSONArray("lessons")
            val lessons = daysByIso.getOrPut(dateIso) { ArrayList() }
            if (lArr != null) {
                for (li in 0 until lArr.length()) {
                    val lj = lArr.optJSONObject(li) ?: continue
                    val num = lj.optInt("number", li + 1)
                    val subj = lj.optString("subjectName", lj.optString("subject", "")).trim()
                    if (subj.isBlank()) continue
                    val st = lj.optString("startTime", "").take(5)
                    val en = lj.optString("endTime", "").take(5)
                    val room = lj.optString("room", "").let { if (it == "null") "" else it.trim() }
                    val att = parseAttendance(lj)

                    val aArr = lj.optJSONArray("assignments")
                    val assigns = ArrayList<SgoAssignment>()
                    if (aArr != null) {
                        for (ai in 0 until aArr.length()) {
                            val aj = aArr.optJSONObject(ai) ?: continue
                            assigns.add(parseAssignmentObj(aj, dateIso))
                        }
                    }
                    lessons.add(SgoLesson(num, subj, st, en, room, att, assigns))
                }
            }
        }

        // Разбираем долгосрочные задания (laAssigns), если сервер вернул их отдельным массивом
        val laArr = j.optJSONArray("laAssigns")
        if (laArr != null) {
            for (i in 0 until laArr.length()) {
                val aj = laArr.optJSONObject(i) ?: continue
                val subj = aj.optString("subjectName", aj.optString("subject", "")).trim()
                if (subj.isBlank()) continue
                val due = cleanIsoDate(aj.optString("dueDate", aj.optString("date", "")))
                if (due.isBlank()) continue
                val parsedA = parseAssignmentObj(aj, due)
                if (parsedA.markText != null || parsedA.isDuty) {
                    val list = daysByIso.getOrPut(due) { ArrayList() }
                    val existing = list.indexOfFirst { it.subject.equals(subj, ignoreCase = true) }
                    if (existing >= 0) {
                        val l = list[existing]
                        if (l.assignments.none { it.id > 0L && it.id == parsedA.id }) {
                            list[existing] = l.copy(assignments = l.assignments + parsedA)
                        }
                    } else {
                        list.add(SgoLesson(0, subj, "", "", "", "", listOf(parsedA)))
                    }
                }
            }
        }

        val days = daysByIso.entries.map { (iso, ls) -> SgoDay(iso, ls.sortedBy { it.number }) }
        return DiaryRangeResult(termName, className, days, inlineOverdues)
    }

    private fun parseAssignmentObj(aj: JSONObject, fallbackDateIso: String): SgoAssignment {
        val aid = aj.optLong("id", 0L)
        val typeId = aj.optInt("typeId", 0)
        val spec = assignTypes[typeId]
        val typeName = spec?.name ?: "Работа"
        val typeAbbr = spec?.abbr ?: "Р"
        val title = aj.optString("assignmentName", "").trim()
        val due = cleanIsoDate(aj.optString("dueDate", fallbackDateIso)).ifBlank { fallbackDateIso }
        val rawW = parseServerWeight(aj)
        // >0: уже известен точный вес; 0 -> -2 (подтвердить через /assigns/{id}, но сохранить 0 если нет); null -> -1
        val weight = when {
            rawW == null -> -1
            rawW == 0 -> -2
            else -> rawW
        }

        val markObj = aj.optJSONObject("mark")
        val rawMarkStr = when {
            markObj != null -> {
                val mv = markObj.opt("mark")
                val rs = markObj.opt("resultScore")
                val rsStr = if (rs != null && rs != JSONObject.NULL) rs.toString().trim() else ""
                when {
                    mv != null && mv != JSONObject.NULL && mv.toString().isNotBlank() -> mv.toString().trim()
                    rsStr.isNotBlank() && rsStr != "0" && rsStr != "0.0" -> rsStr
                    else -> null
                }
            }
            else -> {
                val mv = aj.opt("mark")
                if (mv != null && mv != JSONObject.NULL && mv.toString().isNotBlank()) mv.toString().trim() else null
            }
        }
        val isDuty = (markObj?.optBoolean("dutyMark", false) == true) || aj.optBoolean("dutyMark", false)
        val commentObj = aj.optJSONObject("markComment") ?: markObj?.optJSONObject("markComment")
        val comment = commentObj?.optString("name", "")?.trim()
            ?: aj.optString("comment", "").let { if (it == "null") "" else it.trim() }
        val numMark = rawMarkStr?.toIntOrNull()?.takeIf { it in 1..5 }

        return SgoAssignment(
            id = aid,
            typeId = typeId,
            typeName = typeName,
            typeAbbr = typeAbbr,
            title = title,
            dueDateIso = due,
            markText = rawMarkStr,
            numericMark = numMark,
            isDuty = isDuty,
            weight = weight,
            comment = comment
        )
    }

    private fun parseOverdueObj(o: JSONObject, fallbackIdx: Int): SgoOverdue? {
        val id = o.optLong("id", fallbackIdx.toLong())
        val subj = o.optString("subjectName", "").trim()
        val title = o.optString("assignmentName", "").trim()
        val tid = o.optInt("typeId", 0)
        val spec = assignTypes[tid]
        val due = cleanIsoDate(o.optString("dueDate", ""))
        val rawW = parseServerWeight(o)
        val w = when {
            rawW == null -> -1
            rawW == 0 -> -2
            else -> rawW
        }
        return if (subj.isNotBlank() || title.isNotBlank()) {
            SgoOverdue(id, subj.ifBlank { "Предмет" }, title.ifBlank { spec?.name ?: "Обязательная работа" }, spec?.name ?: "Работа", spec?.abbr ?: "!", due, w)
        } else null
    }

    private fun parseAttendance(lj: JSONObject): String {
        val raw = lj.opt("attendance")
        if (raw == null || raw == JSONObject.NULL) return ""
        return when (raw) {
            is JSONObject -> raw.optString("abbr", raw.optString("code", raw.optString("name", ""))).trim()
            else -> raw.toString().trim().takeIf { it != "null" && it != "0" } ?: ""
        }
    }

    private fun fetchOverdues(start: LocalDate, end: LocalDate): List<SgoOverdue> {
        return try {
            val qs = "studentId=$studentId&yearId=$yearId&weekStart=${start.format(DateTimeFormatter.ISO_LOCAL_DATE)}&weekEnd=${end.format(DateTimeFormatter.ISO_LOCAL_DATE)}"
            val r = request("/webapi/student/diary/pastMandatory?$qs", "GET")
            if (r.code != 200 || !r.body.trim().startsWith("[")) return emptyList()
            val arr = JSONArray(r.body)
            val out = ArrayList<SgoOverdue>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseOverdueObj(o, i)?.let { out.add(it) }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchAnnouncements(): List<SgoAnnouncement> {
        return try {
            val r = request("/webapi/announcements?take=20", "GET")
            if (r.code != 200 || !r.body.trim().startsWith("[")) return emptyList()
            val arr = JSONArray(r.body)
            val out = ArrayList<SgoAnnouncement>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("name", "").trim()
                val desc = stripHtml(o.optString("description", ""))
                val postDate = cleanIsoDate(o.optString("postDate", ""))
                val authorObj = o.optJSONObject("author")
                val author = authorObj?.optString("fio", authorObj.optString("nickName", ""))?.trim() ?: ""
                if (title.isNotEmpty() || desc.isNotEmpty()) {
                    out.add(SgoAnnouncement(title.ifEmpty { "Объявление" }, author, postDate, desc))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchMails(): List<SgoMailMsg> {
        return try {
            val r = request("/webapi/mail/messages?folder=1&page=1&pageSize=12", "GET")
            if (r.code != 200 || r.body.isBlank()) return emptyList()
            val arr = if (r.body.trim().startsWith("[")) JSONArray(r.body)
            else JSONObject(r.body).optJSONArray("messages") ?: JSONObject(r.body).optJSONArray("items") ?: return emptyList()
            val out = ArrayList<SgoMailMsg>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", i.toLong())
                val subj = o.optString("subject", o.optString("title", "(Без темы)")).trim()
                val auth = o.optString("authorName", o.optString("fromName", "")).trim()
                val dt = cleanIsoDate(o.optString("sentDate", o.optString("date", "")))
                val unread = !o.optBoolean("read", true)
                out.add(SgoMailMsg(id, subj, auth, dt, unread))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseServerWeight(obj: JSONObject): Int? {
        if (!obj.has("weight") || obj.isNull("weight")) return null
        val raw = obj.optDouble("weight", Double.NaN)
        if (raw.isNaN() || raw < 0.0) return null
        return raw.roundToInt().coerceIn(0, 1000)
    }

    private fun cleanIsoDate(raw: String): String {
        val s = raw.trim()
        return if (s.length >= 10 && s[4] == '-' && s[7] == '-') s.substring(0, 10) else ""
    }

    private fun stripHtml(raw: String): String {
        if (raw.isBlank() || raw == "null") return ""
        return raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    /** Демо-режим для ознакомления с интерфейсом до ввода реального пароля. */
    fun demoSnapshot(): SgoSnapshot {
        val mon = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        fun d(offset: Long) = mon.plusDays(offset).format(DateTimeFormatter.ISO_LOCAL_DATE)

        val days = listOf(
            SgoDay(d(-7), listOf(
                SgoLesson(1, "Математика", "08:30", "10:05", "205", "", listOf(
                    SgoAssignment(101, 4, "Контрольная работа", "К", "Пределы и производные", d(-7), "5", 5, false, 30, "Отличное решение")
                )),
                SgoLesson(2, "Информатика", "10:25", "12:00", "301", "", listOf(
                    SgoAssignment(102, 1, "Практическая работа", "ПР", "Алгоритмы сортировки", d(-7), "5", 5, false, 20, "")
                )),
                SgoLesson(3, "Физика", "12:30", "14:05", "210", "", listOf(
                    SgoAssignment(103, 6, "Лабораторная работа", "Л", "Закон Ома для полной цепи", d(-7), "4", 4, false, 20, "")
                ))
            )),
            SgoDay(d(-5), listOf(
                SgoLesson(1, "История", "08:30", "10:05", "108", "", listOf(
                    SgoAssignment(104, 10, "Ответ на уроке", "О", "Реформы XIX века", d(-5), "4", 4, false, 10, "")
                )),
                SgoLesson(2, "Иностранный язык", "10:25", "12:00", "204", "", listOf(
                    SgoAssignment(105, 5, "Самостоятельная работа", "С", "Past Perfect & Passive Voice", d(-5), "3", 3, false, 20, "Повторить неправильные глаголы")
                )),
                SgoLesson(3, "Математика", "12:30", "14:05", "205", "", listOf(
                    SgoAssignment(106, 3, "Домашнее задание", "ДЗ", "Задачи № 412–418", d(-5), "4", 4, false, 10, "")
                ))
            )),
            SgoDay(d(0), listOf(
                SgoLesson(1, "Математика", "08:30", "10:05", "205", "", listOf(
                    SgoAssignment(201, 10, "Ответ на уроке", "О", "Исследование функций", d(0), "5", 5, false, 10, ""),
                    SgoAssignment(202, 3, "Домашнее задание", "ДЗ", "Стр. 84, упр. 12–16 (подготовиться к проверочной)", d(0), null, null, false, 10, "")
                )),
                SgoLesson(2, "Информатика", "10:25", "12:00", "301", "", listOf(
                    SgoAssignment(203, 1, "Практическая работа", "ПР", "Таблицы и диаграммы", d(0), "5", 5, false, 30, "Сдано досрочно")
                )),
                SgoLesson(3, "Введение в специальность", "12:30", "14:05", "203", "", listOf(
                    SgoAssignment(204, 7, "Проект", "П", "Презентация по производству ЧКПЗ", d(0), "5", 5, false, 30, "")
                ))
            )),
            SgoDay(d(1), listOf(
                SgoLesson(1, "Физика", "08:30", "10:05", "210", "", listOf(
                    SgoAssignment(205, 4, "Контрольная работа", "К", "Электродинамика", d(1), "4", 4, false, 40, "")
                )),
                SgoLesson(2, "Иностранный язык", "10:25", "12:00", "204", "", listOf(
                    SgoAssignment(206, 10, "Ответ на уроке", "О", "Чтение и перевод технического текста", d(1), "5", 5, false, 10, "")
                )),
                SgoLesson(3, "Русский язык", "12:30", "14:05", "114", "", listOf(
                    SgoAssignment(207, 8, "Диктант", "Д", "Орфография и пунктуация", d(1), "4", 4, false, 20, "")
                ))
            )),
            SgoDay(d(2), listOf(
                SgoLesson(1, "История", "08:30", "10:05", "108", "", listOf(
                    SgoAssignment(208, 3, "Домашнее задание", "ДЗ", "Конспект § 18, таблица дат", d(2), null, null, false, 10, "")
                )),
                SgoLesson(2, "Физика", "10:25", "12:00", "210", "", listOf(
                    SgoAssignment(209, 6, "Лабораторная работа", "Л", "Оформление отчёта по лаб. работе № 4", d(2), "•", null, true, 20, "Сдать на следующей паре")
                ))
            ))
        )

        val overdues = listOf(
            SgoOverdue(209, "Физика", "Оформление отчёта по лаб. работе № 4", "Лабораторная работа", "Л", d(-2), 20)
        )
        val anns = listOf(
            SgoAnnouncement("График промежуточной аттестации", "Учебная часть ЧКПЗ", d(-1), "Опубликовано расписание зачётов и дифференцированных зачётов на декабрь. Проверьте наличие сданных практических и лабораторных работ."),
            SgoAnnouncement("Стипендиальная комиссия", "Администрация колледжа", d(-4), "Студентам, закрывшим сессию без троек и долгов, повышенная академическая стипендия назначается автоматически.")
        )
        return SgoSnapshot(
            studentName = "Демо-режим (пример)",
            className = "Группа 182",
            termName = "1 семестр",
            schoolName = "Политех.отделение МпК",
            updatedAt = System.currentTimeMillis(),
            isDemo = true,
            days = days,
            overdues = overdues,
            announcements = anns,
            mails = emptyList()
        )
    }
}

// =============================================================================
// ЛОКАЛЬНОЕ ХРАНИЛИЩЕ СЕТЕВОГО ГОРОДА (ТОЛЬКО НА УСТРОЙСТВЕ ПОЛЬЗОВАТЕЛЯ)
// =============================================================================

data class SgoCredentials(
    val username: String,
    val password: String,
    val schoolId: Int,
    val remember: Boolean
)

object NetSchoolStore {
    private const val PREF = "sgo_prefs"

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun saveCredentials(c: Context, username: String, password: String, schoolId: Int, remember: Boolean) {
        prefs(c).edit()
            .putString("un", username)
            .putString("pw", if (remember) password else "")
            .putInt("scid", schoolId)
            .putBoolean("rem", remember)
            .putBoolean("logged_in", true)
            .apply()
    }

    fun loadCredentials(c: Context): SgoCredentials? {
        val p = prefs(c)
        if (!p.getBoolean("logged_in", false)) return null
        val un = p.getString("un", "") ?: ""
        if (un.isBlank()) return null
        return SgoCredentials(
            username = un,
            password = p.getString("pw", "") ?: "",
            schoolId = p.getInt("scid", 3),
            remember = p.getBoolean("rem", true)
        )
    }

    fun lastUsername(c: Context): String = prefs(c).getString("un", "") ?: ""
    fun lastSchoolId(c: Context): Int = prefs(c).getInt("scid", 3)
    fun isLoggedIn(c: Context): Boolean = prefs(c).getBoolean("logged_in", false)

    fun loadWeightCache(c: Context): MutableMap<Long, Int> {
        val out = LinkedHashMap<Long, Int>()
        val raw = prefs(c).getString("assign_weights_v2_json", null) ?: return out
        try {
            val j = JSONObject(raw)
            val it = j.keys()
            while (it.hasNext()) {
                val k = it.next()
                val id = k.toLongOrNull() ?: continue
                val w = j.optInt(k, -1)
                if (w >= 0) out[id] = w
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveWeightCache(c: Context, map: Map<Long, Int>) {
        try {
            val j = JSONObject()
            for ((k, v) in map) {
                if (k > 0L && v >= 0) j.put(k.toString(), v)
            }
            prefs(c).edit().putString("assign_weights_v2_json", j.toString()).apply()
        } catch (_: Exception) {}
    }

    fun saveSnapshot(c: Context, snap: SgoSnapshot) {
        if (snap.isDemo) return
        try {
            val root = JSONObject().apply {
                put("studentName", snap.studentName)
                put("className", snap.className)
                put("termName", snap.termName)
                put("schoolName", snap.schoolName)
                put("updatedAt", snap.updatedAt)
                put("weightsSynced", snap.weightsSynced)
                put("syncVer", snap.syncVersion)
                snap.officialOverallGpa?.let { put("ogpa", it) }
                put("official", JSONArray().apply {
                    for (os in snap.officialSubjects) {
                        put(JSONObject().apply {
                            put("s", os.subject)
                            if (os.avg != null) put("a", os.avg)
                            if (os.termMark.isNotBlank()) put("tm", os.termMark)
                        })
                    }
                })
                put("days", JSONArray().apply {
                    for (d in snap.days) {
                        put(JSONObject().apply {
                            put("d", d.dateIso)
                            put("l", JSONArray().apply {
                                for (l in d.lessons) {
                                    put(JSONObject().apply {
                                        put("n", l.number)
                                        put("s", l.subject)
                                        put("st", l.startTime)
                                        put("en", l.endTime)
                                        put("r", l.room)
                                        put("att", l.attendance)
                                        put("a", JSONArray().apply {
                                            for (a in l.assignments) {
                                                put(JSONObject().apply {
                                                    put("id", a.id)
                                                    put("tid", a.typeId)
                                                    put("tn", a.typeName)
                                                    put("ta", a.typeAbbr)
                                                    put("t", a.title)
                                                    put("due", a.dueDateIso)
                                                    if (a.markText != null) put("m", a.markText)
                                                    if (a.numericMark != null) put("nm", a.numericMark)
                                                    put("du", a.isDuty)
                                                    put("w", a.weight)
                                                    put("cm", a.comment)
                                                })
                                            }
                                        })
                                    })
                                }
                            })
                        })
                    }
                })
                put("overdues", JSONArray().apply {
                    for (o in snap.overdues) {
                        put(JSONObject().apply {
                            put("id", o.id); put("s", o.subject); put("t", o.title)
                            put("tn", o.typeName); put("ta", o.typeAbbr); put("due", o.dueDateIso); put("w", o.weight)
                        })
                    }
                })
                put("anns", JSONArray().apply {
                    for (a in snap.announcements) {
                        put(JSONObject().apply {
                            put("t", a.title); put("au", a.author); put("d", a.dateIso); put("c", a.content)
                        })
                    }
                })
                put("mails", JSONArray().apply {
                    for (m in snap.mails) {
                        put(JSONObject().apply {
                            put("id", m.id); put("s", m.subject); put("au", m.author); put("d", m.dateIso); put("u", m.unread)
                        })
                    }
                })
            }
            prefs(c).edit().putString("snapshot_json", root.toString()).apply()
        } catch (_: Exception) {}
    }

    fun loadSnapshot(c: Context): SgoSnapshot? {
        val raw = prefs(c).getString("snapshot_json", null) ?: return null
        return try {
            val j = JSONObject(raw)
            val syncVer = j.optInt("syncVer", 0)
            val days = ArrayList<SgoDay>()
            val da = j.optJSONArray("days")
            if (da != null) {
                for (i in 0 until da.length()) {
                    val dj = da.optJSONObject(i) ?: continue
                    val lessons = ArrayList<SgoLesson>()
                    val la = dj.optJSONArray("l")
                    if (la != null) {
                        for (li in 0 until la.length()) {
                            val lj = la.optJSONObject(li) ?: continue
                            val assigns = ArrayList<SgoAssignment>()
                            val aa = lj.optJSONArray("a")
                            if (aa != null) {
                                for (ai in 0 until aa.length()) {
                                    val aj = aa.optJSONObject(ai) ?: continue
                                    val m = if (aj.has("m")) aj.optString("m", "").ifBlank { null } else null
                                    val nm = if (aj.has("nm")) aj.optInt("nm", -1).takeIf { it in 1..5 } else null
                                    val rawW = aj.optDouble("w", 10.0)
                                    val wInt = when {
                                        rawW.isNaN() || rawW < 0.0 -> 10
                                        rawW == 0.0 -> 0
                                        syncVer == 0 && rawW <= 5.5 -> (rawW * 10.0).roundToInt().coerceIn(5, 50)
                                        else -> rawW.roundToInt().coerceIn(0, 1000)
                                    }
                                    assigns.add(
                                        SgoAssignment(
                                            aj.optLong("id", 0L),
                                            aj.optInt("tid", 0),
                                            aj.optString("tn", "Работа"),
                                            aj.optString("ta", "Р"),
                                            aj.optString("t", ""),
                                            aj.optString("due", ""),
                                            m, nm,
                                            aj.optBoolean("du", false),
                                            wInt,
                                            aj.optString("cm", "")
                                        )
                                    )
                                }
                            }
                            lessons.add(
                                SgoLesson(
                                    lj.optInt("n", li + 1),
                                    lj.optString("s", ""),
                                    lj.optString("st", ""),
                                    lj.optString("en", ""),
                                    lj.optString("r", ""),
                                    lj.optString("att", ""),
                                    assigns
                                )
                            )
                        }
                    }
                    days.add(SgoDay(dj.optString("d", ""), lessons))
                }
            }
            val overdues = ArrayList<SgoOverdue>()
            val oa = j.optJSONArray("overdues")
            if (oa != null) {
                for (i in 0 until oa.length()) {
                    val o = oa.optJSONObject(i) ?: continue
                    val ow = o.optInt("w", 10)
                    overdues.add(SgoOverdue(o.optLong("id", i.toLong()), o.optString("s", ""), o.optString("t", ""), o.optString("tn", ""), o.optString("ta", "!"), o.optString("due", ""), ow))
                }
            }
            val anns = ArrayList<SgoAnnouncement>()
            val ana = j.optJSONArray("anns")
            if (ana != null) {
                for (i in 0 until ana.length()) {
                    val o = ana.optJSONObject(i) ?: continue
                    anns.add(SgoAnnouncement(o.optString("t", ""), o.optString("au", ""), o.optString("d", ""), o.optString("c", "")))
                }
            }
            val mails = ArrayList<SgoMailMsg>()
            val ma = j.optJSONArray("mails")
            if (ma != null) {
                for (i in 0 until ma.length()) {
                    val o = ma.optJSONObject(i) ?: continue
                    mails.add(SgoMailMsg(o.optLong("id", i.toLong()), o.optString("s", ""), o.optString("au", ""), o.optString("d", ""), o.optBoolean("u", false)))
                }
            }
            val official = ArrayList<SgoOfficialSubject>()
            val offA = j.optJSONArray("official")
            if (offA != null) {
                for (i in 0 until offA.length()) {
                    val o = offA.optJSONObject(i) ?: continue
                    val subj = o.optString("s", "").trim()
                    val avg = if (o.has("a") && !o.isNull("a")) o.optDouble("a", Double.NaN).takeIf { !it.isNaN() } else null
                    val tm = o.optString("tm", "").trim()
                    if (subj.isNotBlank()) official.add(SgoOfficialSubject(subj, avg, tm))
                }
            }
            SgoSnapshot(
                studentName = j.optString("studentName", "Студент"),
                className = j.optString("className", ""),
                termName = j.optString("termName", ""),
                schoolName = j.optString("schoolName", "Политех.отделение МпК"),
                updatedAt = j.optLong("updatedAt", 0L),
                isDemo = false,
                days = days,
                overdues = overdues,
                announcements = anns,
                mails = mails,
                weightsSynced = j.optBoolean("weightsSynced", false) && syncVer >= SgoSnapshot.CURRENT_SYNC_VERSION,
                officialSubjects = official,
                syncVersion = syncVer,
                officialOverallGpa = if (j.has("ogpa") && !j.isNull("ogpa")) j.optDouble("ogpa", Double.NaN).takeIf { !it.isNaN() && it in 1.0..5.0 } else null
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clearAll(c: Context) {
        val lastUn = lastUsername(c)
        val lastSc = lastSchoolId(c)
        prefs(c).edit().clear()
            .putString("un", lastUn)
            .putInt("scid", lastSc)
            .apply()
    }
}
