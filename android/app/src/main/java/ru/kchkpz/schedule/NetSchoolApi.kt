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
    /** Эффективное значение в средневзвешенном балле СГО (просроченная «точка» считается как 2). */
    val effectiveValue: Int?
        get() = numericMark ?: if (isDuty) 2 else null
}

data class SgoSubjectSummary(
    val subject: String,
    val marks: List<SgoMarkItem>,
    val weightedAvg: Double?,
    val simpleAvg: Double?,
    val numericCount: Int,
    val dutyCount: Int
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
    val weightsSynced: Boolean = true
) {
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
        return bySubj.entries.map { (subj, list) ->
            val sorted = list.sortedBy { it.dateIso }
            // Точная формула Сетевого города: числовые оценки + просроченные «точки» (считаются как 2)
            // с их реальными весами (10 / 20 / 30 / 40 / 50)
            var wSum = 0.0
            var wTot = 0.0
            var sSum = 0
            var sCnt = 0
            var numCnt = 0
            var dutyCnt = 0
            for (m in sorted) {
                if (m.numericMark != null) numCnt++
                if (m.isDuty && m.numericMark == null) dutyCnt++
                val eff = m.effectiveValue
                if (eff != null) {
                    sSum += eff
                    sCnt++
                    if (m.weight > 0) {
                        wSum += eff.toDouble() * m.weight.toDouble()
                        wTot += m.weight.toDouble()
                    }
                }
            }
            val wAvg = if (wTot > 0.0) wSum / wTot else if (sCnt > 0) sSum.toDouble() / sCnt else null
            val sAvg = if (sCnt > 0) sSum.toDouble() / sCnt else null
            SgoSubjectSummary(subj, sorted, wAvg, sAvg, numCnt, dutyCnt)
        }.sortedWith(
            compareByDescending<SgoSubjectSummary> { it.weightedAvg != null }
                .thenByDescending { it.weightedAvg ?: -1.0 }
                .thenBy { it.subject.lowercase() }
        )
    }

    fun overallGpa(): Double? {
        val subs = subjectSummaries().mapNotNull { it.weightedAvg }
        return if (subs.isEmpty()) null else subs.sum() / subs.size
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
    @Volatile private var studentId: Int = -1
    @Volatile private var yearId: Int = -1
    @Volatile private var studentName: String = ""
    @Volatile private var schoolName: String = "Политех.отделение МпК"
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
        useAuth: Boolean = true
    ): HttpResp {
        val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 14_000
            readTimeout = 20_000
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
        val (_, _, days) = fetchDiaryRange(weekStart, weekEnd)
        val (hydratedDays, _, _) = hydrateAssignmentWeights(context, days, emptyList())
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
        val w = parseWeightInt(j) ?: 10
        if (id > 0L && j.has("weight") && !j.isNull("weight")) {
            val cache = NetSchoolStore.loadWeightCache(context)
            cache[id] = w
            NetSchoolStore.saveWeightCache(context, cache)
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

        // 6. Текущий учебный год -> yearId
        val yr = request("/webapi/years/current", "GET")
        if (yr.code == 200 && yr.body.isNotBlank()) {
            yearId = JSONObject(yr.body).optInt("id", -1)
        }
        if (yearId <= 0) {
            val ctxR = request("/webapi/context", "GET")
            if (ctxR.code == 200 && ctxR.body.isNotBlank()) {
                val cj = JSONObject(ctxR.body)
                yearId = cj.optInt("schoolYearId", cj.optInt("yearId", -1))
                if (studentId <= 0) studentId = cj.optInt("userId", -1)
            }
        }
        if (yearId <= 0) {
            val yl = request("/webapi/mysettings/yearlist", "GET")
            if (yl.code == 200 && yl.body.trim().startsWith("[")) {
                yearId = JSONArray(yl.body).optJSONObject(0)?.optInt("id", -1) ?: -1
            }
        }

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

    private fun loadFullSnapshot(context: Context, schoolId: Int): SgoSnapshot {
        val today = LocalDate.now()
        val termStart = when {
            today.monthValue >= 9 -> LocalDate.of(today.year, 9, 1)
            today.monthValue == 1 && today.dayOfMonth <= 10 -> LocalDate.of(today.year - 1, 9, 1)
            else -> LocalDate.of(today.year, 1, 1)
        }
        val termEnd = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusDays(7)

        val mergedDays = LinkedHashMap<String, SgoDay>()
        var termName = ""
        var className = ""

        // 1. Пробуем загрузить весь семестр одним быстрым запросом
        val (t1, c1, bulkDays) = fetchDiaryRange(termStart, termEnd)
        if (t1.isNotBlank()) termName = t1
        if (c1.isNotBlank()) className = c1
        for (d in bulkDays) mergedDays[d.dateIso] = d

        // 2. Если сервер ограничил диапазон 1 неделей, догружаем весь семестр (до 22 недель)
        val spanDays = if (bulkDays.size >= 2) {
            try {
                val minD = LocalDate.parse(bulkDays.minOf { it.dateIso })
                val maxD = LocalDate.parse(bulkDays.maxOf { it.dateIso })
                java.time.temporal.ChronoUnit.DAYS.between(minD, maxD)
            } catch (_: Exception) { 0L }
        } else 0L

        if (spanDays <= 10L) {
            val thisMon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            for (wOffset in 1 downTo -22) {
                val ws = thisMon.plusWeeks(wOffset.toLong())
                if (ws.isBefore(termStart.minusDays(6))) break
                try {
                    val (tn, cnStr, wDays) = fetchDiaryRange(ws, ws.plusDays(6))
                    if (termName.isBlank() && tn.isNotBlank()) termName = tn
                    if (className.isBlank() && cnStr.isNotBlank()) className = cnStr
                    for (d in wDays) mergedDays[d.dateIso] = d
                } catch (_: Exception) {}
            }
        }

        // 3. Долги (pastMandatory)
        val rawOverdues = fetchOverdues(termStart, termEnd)

        // 4. Подгружаем реальные веса (10 / 20 / 30 / 40 / 50) из /assigns/{id} (параллельно + локальный кэш)
        val (hydratedDays, hydratedOverdues, weightsOk) = hydrateAssignmentWeights(
            context,
            mergedDays.values.sortedBy { it.dateIso },
            rawOverdues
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
            weightsSynced = weightsOk
        )
    }

    /**
     * В NetSchool 5.23 эндпоинт /webapi/student/diary не отдаёт вес задания —
     * реальный вес (10 / 20 / 30 / 40 / 50) лежит в /webapi/student/diary/assigns/{id}.
     * Догружаем неизвестные веса параллельно в 6 потоков и кэшируем их локально навсегда.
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
            val pool = Executors.newFixedThreadPool(8)
            try {
                val tasks = toFetch.map { aid ->
                    pool.submit {
                        val w = fetchSingleAssignWeight(aid)
                        if (w != null) fetched[aid] = w
                    }
                }
                val deadline = System.currentTimeMillis() + 25_000L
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
                else -> 10
            }
            if (resolved == o.weight) o else o.copy(weight = resolved)
        }
        return Triple(outDays, outOverdues, allResolved)
    }

    private fun fetchSingleAssignWeight(assignId: Long): Int? {
        return try {
            val r = request("/webapi/student/diary/assigns/$assignId?studentId=$studentId", "GET")
            if (r.code != 200 || r.body.isBlank()) return null
            val j = JSONObject(r.body)
            parseWeightInt(j) ?: 10
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchDiaryRange(start: LocalDate, end: LocalDate): Triple<String, String, List<SgoDay>> {
        val qs = "studentId=$studentId&yearId=$yearId&weekStart=${start.format(DateTimeFormatter.ISO_LOCAL_DATE)}&weekEnd=${end.format(DateTimeFormatter.ISO_LOCAL_DATE)}&withLaAssigns=true"
        val r = request("/webapi/student/diary?$qs", "GET")
        if (r.code == 401) throw NetSchoolAuthException("Сессия истекла")
        if (r.code != 200 || r.body.isBlank()) return Triple("", "", emptyList())
        val j = JSONObject(r.body)
        val termName = j.optString("termName", "").trim()
        val className = j.optString("className", "").trim()
        val wd = j.optJSONArray("weekDays") ?: return Triple(termName, className, emptyList())

        val days = ArrayList<SgoDay>()
        for (i in 0 until wd.length()) {
            val dj = wd.optJSONObject(i) ?: continue
            val dateIso = cleanIsoDate(dj.optString("date", ""))
            if (dateIso.isBlank()) continue
            val lArr = dj.optJSONArray("lessons")
            val lessons = ArrayList<SgoLesson>()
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
                            val aid = aj.optLong("id", 0L)
                            val typeId = aj.optInt("typeId", 0)
                            val spec = assignTypes[typeId]
                            val typeName = spec?.name ?: "Работа"
                            val typeAbbr = spec?.abbr ?: "Р"
                            val title = aj.optString("assignmentName", "").trim()
                            val due = cleanIsoDate(aj.optString("dueDate", dateIso)).ifBlank { dateIso }
                            val rawW = parseWeightInt(aj)
                            // В diary поле weight часто отсутствует или 0 — помечаем -1 для догрузки из /assigns/{id}
                            val weight = if (rawW != null && rawW > 0) rawW else -1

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

                            assigns.add(
                                SgoAssignment(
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
                            )
                        }
                    }
                    lessons.add(SgoLesson(num, subj, st, en, room, att, assigns))
                }
            }
            days.add(SgoDay(dateIso, lessons.sortedBy { it.number }))
        }
        return Triple(termName, className, days)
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
                val id = o.optLong("id", i.toLong())
                val subj = o.optString("subjectName", "").trim()
                val title = o.optString("assignmentName", "").trim()
                val tid = o.optInt("typeId", 0)
                val spec = assignTypes[tid]
                val due = cleanIsoDate(o.optString("dueDate", ""))
                val rawW = parseWeightInt(o)
                val w = if (rawW != null && rawW > 0) rawW else -1
                if (subj.isNotBlank() || title.isNotBlank()) {
                    out.add(SgoOverdue(id, subj.ifBlank { "Предмет" }, title.ifBlank { spec?.name ?: "Обязательная работа" }, spec?.name ?: "Работа", spec?.abbr ?: "!", due, w))
                }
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

    private fun parseWeightInt(obj: JSONObject): Int? {
        if (!obj.has("weight") || obj.isNull("weight")) return null
        val raw = obj.optDouble("weight", Double.NaN)
        if (raw.isNaN() || raw < 0.0) return null
        if (raw == 0.0) return 0
        // В СГО веса всегда 10, 20, 30, 40, 50 (если вдруг пришло 1.0..5.0 — переводим в 10..50)
        return if (raw <= 5.5) (raw * 10.0).roundToInt().coerceIn(5, 50)
        else raw.roundToInt().coerceIn(1, 100)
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
        val raw = prefs(c).getString("assign_weights_json", null) ?: return out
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
            prefs(c).edit().putString("assign_weights_json", j.toString()).apply()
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
                                        rawW <= 5.5 -> (rawW * 10.0).roundToInt().coerceIn(5, 50)
                                        else -> rawW.roundToInt().coerceIn(1, 100)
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
                weightsSynced = j.optBoolean("weightsSynced", false)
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
