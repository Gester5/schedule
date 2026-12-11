package ru.kchkpz.schedule

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

data class EduCourse(
    val id: Int,
    val fullName: String,
    val shortName: String,
    val progress: Double? = null,
    val completed: Boolean = false,
    val startDate: Long = 0L,
    val endDate: Long = 0L,
    val summary: String = "",
    val isFavourite: Boolean = false,
    val lastAccess: Long = 0L
)

data class EduModuleFile(
    val name: String,
    val url: String,
    val mimeType: String = "",
    val sizeBytes: Long = 0L
)

data class EduModule(
    val id: Int,
    val instanceId: Int = 0,
    val name: String,
    val modName: String,
    val modPlural: String = "",
    val description: String = "",
    val url: String = "",
    val completionState: Int = -1,
    val files: List<EduModuleFile> = emptyList()
)

data class EduSection(
    val id: Int,
    val name: String,
    val summary: String = "",
    val modules: List<EduModule> = emptyList()
)

data class EduAssignment(
    val id: Int,
    val cmId: Int,
    val courseId: Int,
    val courseName: String,
    val name: String,
    val intro: String = "",
    val dueDate: Long = 0L,
    val allowFrom: Long = 0L,
    val maxGrade: Double? = null,
    val files: List<EduModuleFile> = emptyList()
)

data class EduSubmissionStatus(
    val assignId: Int,
    val status: String,
    val gradingStatus: String,
    val gradeText: String = "",
    val feedback: String = "",
    val submittedAt: Long = 0L
)

data class EduQuiz(
    val id: Int,
    val cmId: Int,
    val courseId: Int,
    val courseName: String,
    val name: String,
    val intro: String = "",
    val timeOpen: Long = 0L,
    val timeClose: Long = 0L,
    val timeLimitSec: Int = 0,
    val attempts: Int = 0,
    val maxGrade: Double? = null
)

data class EduEvent(
    val id: Int,
    val name: String,
    val description: String = "",
    val courseId: Int = 0,
    val courseName: String = "",
    val moduleName: String = "",
    val timeStart: Long = 0L,
    val overdue: Boolean = false,
    val url: String = ""
)

data class EduCourseGrade(
    val courseId: Int,
    val courseName: String,
    val grade: String,
    val rawGrade: String = "",
    val rank: Int = 0
)

data class EduGradeItem(
    val id: Int,
    val itemName: String,
    val gradeFormatted: String,
    val percentageFormatted: String = "",
    val rangeText: String = "",
    val feedback: String = ""
)

data class EduNotification(
    val id: Int,
    val subject: String,
    val text: String,
    val timeCreated: Long = 0L,
    val read: Boolean = false,
    val contextUrl: String = ""
)

data class EduCourseDetail(
    val courseId: Int,
    val sections: List<EduSection> = emptyList(),
    val gradeItems: List<EduGradeItem> = emptyList(),
    val loadedAt: Long = 0L
)

data class EduSusuSnapshot(
    val isDemo: Boolean = false,
    val updatedAt: Long = 0L,
    val userId: Int = 0,
    val fullName: String = "",
    val username: String = "",
    val siteName: String = "Электронный ЮУрГУ",
    val courses: List<EduCourse> = emptyList(),
    val assignments: List<EduAssignment> = emptyList(),
    val quizzes: List<EduQuiz> = emptyList(),
    val events: List<EduEvent> = emptyList(),
    val courseGrades: List<EduCourseGrade> = emptyList(),
    val notifications: List<EduNotification> = emptyList(),
    val courseDetails: Map<Int, EduCourseDetail> = emptyMap()
) {
    fun gradeForCourse(courseId: Int): EduCourseGrade? =
        courseGrades.firstOrNull { it.courseId == courseId }

    fun assignmentsForCourse(courseId: Int): List<EduAssignment> =
        assignments.filter { it.courseId == courseId }

    fun quizzesForCourse(courseId: Int): List<EduQuiz> =
        quizzes.filter { it.courseId == courseId }
}

class EduAuthException(message: String) : Exception(message)

/** Локальное хранилище токена, учётных данных и снимка Электронного ЮУрГУ (Moodle REST). */
object EduSusuStore {
    private const val PREFS = "chkpz_edu_susu_v2"
    private const val KEY_SNAP = "snapshot_json"
    private const val KEY_TOKEN = "ws_token"
    private const val KEY_USER = "saved_user"
    private const val KEY_PASS = "saved_pass"
    private const val KEY_REM = "saved_rem"

    private fun p(c: Context) = c.getSharedPreferences(PREFS, 0)

    fun token(c: Context): String = p(c).getString(KEY_TOKEN, "")?.trim() ?: ""
    fun saveToken(c: Context, t: String) { p(c).edit().putString(KEY_TOKEN, t.trim()).apply() }

    fun savedUsername(c: Context): String = p(c).getString(KEY_USER, "") ?: ""
    fun savedPassword(c: Context): String = p(c).getString(KEY_PASS, "") ?: ""
    fun rememberMe(c: Context): Boolean = p(c).getBoolean(KEY_REM, true)

    fun saveCredentials(c: Context, username: String, password: String, remember: Boolean) {
        p(c).edit()
            .putString(KEY_USER, username.trim())
            .putString(KEY_PASS, if (remember) password else "")
            .putBoolean(KEY_REM, remember)
            .apply()
    }

    fun isLoggedIn(c: Context): Boolean =
        token(c).isNotBlank() || (savedUsername(c).isNotBlank() && savedPassword(c).isNotBlank())

    fun clearAll(c: Context) {
        p(c).edit()
            .remove(KEY_SNAP)
            .remove(KEY_TOKEN)
            .remove(KEY_PASS)
            .apply()
    }

    fun saveSnapshot(c: Context, snap: EduSusuSnapshot) {
        if (snap.isDemo) return
        try {
            p(c).edit().putString(KEY_SNAP, serialize(snap).toString()).apply()
        } catch (_: Exception) {}
    }

    fun loadSnapshot(c: Context): EduSusuSnapshot? {
        val raw = p(c).getString(KEY_SNAP, null) ?: return null
        return try {
            deserialize(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    fun withCourseDetail(c: Context, snap: EduSusuSnapshot, detail: EduCourseDetail): EduSusuSnapshot {
        val nextMap = HashMap(snap.courseDetails)
        nextMap[detail.courseId] = detail
        val updated = snap.copy(courseDetails = nextMap)
        if (!updated.isDemo) saveSnapshot(c, updated)
        return updated
    }

    fun buildAiContextText(c: Context, overrideSnap: EduSusuSnapshot? = null): String {
        val s = overrideSnap ?: loadSnapshot(c) ?: return ""
        val sb = StringBuilder()
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        if (s.isDemo) sb.append("[Демо-данные Эл. ЮУрГУ]\n")
        if (s.fullName.isNotBlank()) sb.append("Студент: ${s.fullName}\n")
        if (s.updatedAt > 0L) sb.append("Обновлено: ${fmt.format(Date(s.updatedAt))}\n")

        if (s.courses.isNotEmpty()) {
            sb.append("Курсы (${s.courses.size}):\n")
            for (cr in s.courses.take(20)) {
                val prog = cr.progress?.let { " · прогресс ${it.toInt()}%" } ?: ""
                val gr = s.gradeForCourse(cr.id)?.grade?.takeIf { it.isNotBlank() && it != "-" }?.let { " · оценка $it" } ?: ""
                sb.append("- ${cr.fullName}$prog$gr\n")
            }
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val activeAssigns = s.assignments
            .filter { it.dueDate == 0L || it.dueDate >= nowSec - 14L * 86400L }
            .sortedBy { if (it.dueDate > 0L) it.dueDate else Long.MAX_VALUE }
            .take(18)
        if (activeAssigns.isNotEmpty()) {
            sb.append("\nЗадания из Электронного ЮУрГУ:\n")
            for (a in activeAssigns) {
                val dueStr = if (a.dueDate > 0L) {
                    val tag = if (a.dueDate < nowSec) "ПРОСРОЧЕНО " else "до "
                    "$tag${fmt.format(Date(a.dueDate * 1000L))}"
                } else "без срока"
                val intro = a.intro.replace("\n", " ").trim().take(180)
                sb.append("- [${a.courseName}] ${a.name} ($dueStr)")
                if (intro.isNotBlank()) sb.append(": $intro")
                sb.append("\n")
            }
        }

        val activeQuizzes = s.quizzes
            .filter { it.timeClose == 0L || it.timeClose >= nowSec - 7L * 86400L }
            .sortedBy { if (it.timeClose > 0L) it.timeClose else Long.MAX_VALUE }
            .take(10)
        if (activeQuizzes.isNotEmpty()) {
            sb.append("\nТесты:\n")
            for (q in activeQuizzes) {
                val closeStr = if (q.timeClose > 0L) "до ${fmt.format(Date(q.timeClose * 1000L))}" else "открыт"
                sb.append("- [${q.courseName}] ${q.name} ($closeStr)\n")
            }
        }

        val graded = s.courseGrades.filter { it.grade.isNotBlank() && it.grade != "-" }.take(15)
        if (graded.isNotEmpty()) {
            sb.append("\nОценки в Электронном ЮУрГУ:\n")
            for (g in graded) {
                sb.append("- ${g.courseName}: ${g.grade}\n")
            }
        }

        val latestDetail = s.courseDetails.values.maxByOrNull { it.loadedAt }
        if (latestDetail != null && latestDetail.sections.isNotEmpty()) {
            val crName = s.courses.firstOrNull { it.id == latestDetail.courseId }?.fullName ?: "Курс #${latestDetail.courseId}"
            sb.append("\nОткрытый курс «$crName» (темы и материалы):\n")
            for (sec in latestDetail.sections.take(8)) {
                val mods = sec.modules.take(6).joinToString(", ") { it.name }
                if (sec.name.isNotBlank() || mods.isNotBlank()) {
                    sb.append("• ${sec.name.ifBlank { "Раздел" }}: $mods\n")
                }
            }
        }

        return sb.toString().trim().take(3800)
    }

    private fun serializeFile(f: EduModuleFile) = JSONObject()
        .put("name", f.name).put("url", f.url).put("mimeType", f.mimeType).put("sizeBytes", f.sizeBytes)

    private fun deserializeFile(j: JSONObject) = EduModuleFile(
        name = j.optString("name", ""),
        url = j.optString("url", ""),
        mimeType = j.optString("mimeType", ""),
        sizeBytes = j.optLong("sizeBytes", 0L)
    )

    private fun serialize(s: EduSusuSnapshot): JSONObject {
        val root = JSONObject()
            .put("updatedAt", s.updatedAt)
            .put("userId", s.userId)
            .put("fullName", s.fullName)
            .put("username", s.username)
            .put("siteName", s.siteName)

        val cArr = JSONArray()
        for (c in s.courses) {
            cArr.put(JSONObject()
                .put("id", c.id).put("fullName", c.fullName).put("shortName", c.shortName)
                .put("progress", c.progress ?: JSONObject.NULL)
                .put("completed", c.completed).put("startDate", c.startDate).put("endDate", c.endDate)
                .put("summary", c.summary.take(500)).put("isFavourite", c.isFavourite).put("lastAccess", c.lastAccess))
        }
        root.put("courses", cArr)

        val aArr = JSONArray()
        for (a in s.assignments) {
            val fArr = JSONArray(); a.files.forEach { fArr.put(serializeFile(it)) }
            aArr.put(JSONObject()
                .put("id", a.id).put("cmId", a.cmId).put("courseId", a.courseId).put("courseName", a.courseName)
                .put("name", a.name).put("intro", a.intro.take(1500))
                .put("dueDate", a.dueDate).put("allowFrom", a.allowFrom)
                .put("maxGrade", a.maxGrade ?: JSONObject.NULL).put("files", fArr))
        }
        root.put("assignments", aArr)

        val qArr = JSONArray()
        for (q in s.quizzes) {
            qArr.put(JSONObject()
                .put("id", q.id).put("cmId", q.cmId).put("courseId", q.courseId).put("courseName", q.courseName)
                .put("name", q.name).put("intro", q.intro.take(600))
                .put("timeOpen", q.timeOpen).put("timeClose", q.timeClose)
                .put("timeLimitSec", q.timeLimitSec).put("attempts", q.attempts)
                .put("maxGrade", q.maxGrade ?: JSONObject.NULL))
        }
        root.put("quizzes", qArr)

        val eArr = JSONArray()
        for (e in s.events) {
            eArr.put(JSONObject()
                .put("id", e.id).put("name", e.name).put("description", e.description.take(600))
                .put("courseId", e.courseId).put("courseName", e.courseName)
                .put("moduleName", e.moduleName).put("timeStart", e.timeStart)
                .put("overdue", e.overdue).put("url", e.url))
        }
        root.put("events", eArr)

        val gArr = JSONArray()
        for (g in s.courseGrades) {
            gArr.put(JSONObject()
                .put("courseId", g.courseId).put("courseName", g.courseName)
                .put("grade", g.grade).put("rawGrade", g.rawGrade).put("rank", g.rank))
        }
        root.put("courseGrades", gArr)

        val nArr = JSONArray()
        for (n in s.notifications) {
            nArr.put(JSONObject()
                .put("id", n.id).put("subject", n.subject).put("text", n.text.take(600))
                .put("timeCreated", n.timeCreated).put("read", n.read).put("contextUrl", n.contextUrl))
        }
        root.put("notifications", nArr)

        val dObj = JSONObject()
        for ((cid, det) in s.courseDetails.entries.take(8)) {
            val secArr = JSONArray()
            for (sec in det.sections) {
                val mArr = JSONArray()
                for (m in sec.modules) {
                    val fmArr = JSONArray(); m.files.forEach { fmArr.put(serializeFile(it)) }
                    mArr.put(JSONObject()
                        .put("id", m.id).put("instanceId", m.instanceId).put("name", m.name)
                        .put("modName", m.modName).put("modPlural", m.modPlural)
                        .put("description", m.description.take(500)).put("url", m.url)
                        .put("completionState", m.completionState).put("files", fmArr))
                }
                secArr.put(JSONObject()
                    .put("id", sec.id).put("name", sec.name).put("summary", sec.summary.take(400)).put("modules", mArr))
            }
            val giArr = JSONArray()
            for (gi in det.gradeItems) {
                giArr.put(JSONObject()
                    .put("id", gi.id).put("itemName", gi.itemName).put("gradeFormatted", gi.gradeFormatted)
                    .put("percentageFormatted", gi.percentageFormatted).put("rangeText", gi.rangeText)
                    .put("feedback", gi.feedback.take(400)))
            }
            dObj.put(cid.toString(), JSONObject()
                .put("courseId", det.courseId).put("loadedAt", det.loadedAt)
                .put("sections", secArr).put("gradeItems", giArr))
        }
        root.put("courseDetails", dObj)
        return root
    }

    private fun deserialize(j: JSONObject): EduSusuSnapshot {
        val courses = ArrayList<EduCourse>()
        j.optJSONArray("courses")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                courses.add(EduCourse(
                    id = o.optInt("id"),
                    fullName = EduSusuApi.decodeEntities(o.optString("fullName", "")),
                    shortName = EduSusuApi.decodeEntities(o.optString("shortName", "")),
                    progress = if (o.isNull("progress")) null else o.optDouble("progress"),
                    completed = o.optBoolean("completed", false),
                    startDate = o.optLong("startDate", 0L),
                    endDate = o.optLong("endDate", 0L),
                    summary = EduSusuApi.decodeEntities(o.optString("summary", "")),
                    isFavourite = o.optBoolean("isFavourite", false),
                    lastAccess = o.optLong("lastAccess", 0L)
                ))
            }
        }
        val assignments = ArrayList<EduAssignment>()
        j.optJSONArray("assignments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fls = ArrayList<EduModuleFile>()
                o.optJSONArray("files")?.let { fa -> for (k in 0 until fa.length()) fa.optJSONObject(k)?.let { fls.add(deserializeFile(it)) } }
                assignments.add(EduAssignment(
                    id = o.optInt("id"), cmId = o.optInt("cmId"), courseId = o.optInt("courseId"),
                    courseName = EduSusuApi.decodeEntities(o.optString("courseName", "")), name = EduSusuApi.decodeEntities(o.optString("name", "")),
                    intro = EduSusuApi.decodeEntities(o.optString("intro", "")), dueDate = o.optLong("dueDate", 0L),
                    allowFrom = o.optLong("allowFrom", 0L),
                    maxGrade = if (o.isNull("maxGrade")) null else o.optDouble("maxGrade"),
                    files = fls
                ))
            }
        }
        val quizzes = ArrayList<EduQuiz>()
        j.optJSONArray("quizzes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                quizzes.add(EduQuiz(
                    id = o.optInt("id"), cmId = o.optInt("cmId"), courseId = o.optInt("courseId"),
                    courseName = EduSusuApi.decodeEntities(o.optString("courseName", "")), name = EduSusuApi.decodeEntities(o.optString("name", "")),
                    intro = EduSusuApi.decodeEntities(o.optString("intro", "")), timeOpen = o.optLong("timeOpen", 0L),
                    timeClose = o.optLong("timeClose", 0L), timeLimitSec = o.optInt("timeLimitSec", 0),
                    attempts = o.optInt("attempts", 0),
                    maxGrade = if (o.isNull("maxGrade")) null else o.optDouble("maxGrade")
                ))
            }
        }
        val events = ArrayList<EduEvent>()
        j.optJSONArray("events")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                events.add(EduEvent(
                    id = o.optInt("id"), name = EduSusuApi.decodeEntities(o.optString("name", "")),
                    description = EduSusuApi.decodeEntities(o.optString("description", "")), courseId = o.optInt("courseId"),
                    courseName = EduSusuApi.decodeEntities(o.optString("courseName", "")), moduleName = o.optString("moduleName", ""),
                    timeStart = o.optLong("timeStart", 0L), overdue = o.optBoolean("overdue", false),
                    url = o.optString("url", "")
                ))
            }
        }
        val grades = ArrayList<EduCourseGrade>()
        j.optJSONArray("courseGrades")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                grades.add(EduCourseGrade(
                    courseId = o.optInt("courseId"), courseName = EduSusuApi.decodeEntities(o.optString("courseName", "")),
                    grade = EduSusuApi.decodeEntities(o.optString("grade", "")), rawGrade = o.optString("rawGrade", ""),
                    rank = o.optInt("rank", 0)
                ))
            }
        }
        val notifs = ArrayList<EduNotification>()
        j.optJSONArray("notifications")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                notifs.add(EduNotification(
                    id = o.optInt("id"), subject = EduSusuApi.decodeEntities(o.optString("subject", "")),
                    text = EduSusuApi.decodeEntities(o.optString("text", "")), timeCreated = o.optLong("timeCreated", 0L),
                    read = o.optBoolean("read", false), contextUrl = o.optString("contextUrl", "")
                ))
            }
        }
        val details = HashMap<Int, EduCourseDetail>()
        j.optJSONObject("courseDetails")?.let { dObj ->
            val keys = dObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val det = dObj.optJSONObject(k) ?: continue
                val secs = ArrayList<EduSection>()
                det.optJSONArray("sections")?.let { sa ->
                    for (si in 0 until sa.length()) {
                        val so = sa.optJSONObject(si) ?: continue
                        val mods = ArrayList<EduModule>()
                        so.optJSONArray("modules")?.let { ma ->
                            for (mi in 0 until ma.length()) {
                                val mo = ma.optJSONObject(mi) ?: continue
                                val fls = ArrayList<EduModuleFile>()
                                mo.optJSONArray("files")?.let { fa -> for (fi in 0 until fa.length()) fa.optJSONObject(fi)?.let { fls.add(deserializeFile(it)) } }
                                mods.add(EduModule(
                                    id = mo.optInt("id"), instanceId = mo.optInt("instanceId"),
                                    name = EduSusuApi.decodeEntities(mo.optString("name", "")), modName = mo.optString("modName", ""),
                                    modPlural = mo.optString("modPlural", ""), description = EduSusuApi.decodeEntities(mo.optString("description", "")),
                                    url = mo.optString("url", ""), completionState = mo.optInt("completionState", -1),
                                    files = fls
                                ))
                            }
                        }
                        secs.add(EduSection(so.optInt("id"), EduSusuApi.decodeEntities(so.optString("name", "")), EduSusuApi.decodeEntities(so.optString("summary", "")), mods))
                    }
                }
                val gItems = ArrayList<EduGradeItem>()
                det.optJSONArray("gradeItems")?.let { ga ->
                    for (gi in 0 until ga.length()) {
                        val go = ga.optJSONObject(gi) ?: continue
                        gItems.add(EduGradeItem(
                            id = go.optInt("id"), itemName = EduSusuApi.decodeEntities(go.optString("itemName", "")),
                            gradeFormatted = EduSusuApi.decodeEntities(go.optString("gradeFormatted", "")),
                            percentageFormatted = go.optString("percentageFormatted", ""),
                            rangeText = go.optString("rangeText", ""),
                            feedback = EduSusuApi.decodeEntities(go.optString("feedback", ""))
                        ))
                    }
                }
                val cid = det.optInt("courseId", k.toIntOrNull() ?: 0)
                if (cid > 0) details[cid] = EduCourseDetail(cid, secs, gItems, det.optLong("loadedAt", 0L))
            }
        }
        return EduSusuSnapshot(
            isDemo = false,
            updatedAt = j.optLong("updatedAt", 0L),
            userId = j.optInt("userId", 0),
            fullName = j.optString("fullName", ""),
            username = j.optString("username", ""),
            siteName = j.optString("siteName", "Электронный ЮУрГУ"),
            courses = courses,
            assignments = assignments,
            quizzes = quizzes,
            events = events,
            courseGrades = grades,
            notifications = notifs,
            courseDetails = details
        )
    }
}

/** Прямой HTTPS-клиент к Moodle Mobile REST API «Электронного ЮУрГУ» (https://edu.susu.ru). */
object EduSusuApi {
    const val BASE_URL = "https://edu.susu.ru"
    private const val TOKEN_URL = "$BASE_URL/login/token.php"
    private const val REST_URL = "$BASE_URL/webservice/rest/server.php?moodlewsrestformat=json"
    private const val UA = "chkpz-schedule-android/2.9.0"

    private val HEX_ENTITY = Regex("(?i)&#x([0-9a-f]{1,6});")
    private val DEC_ENTITY = Regex("&#(\\d{1,7});")
    private val NAMED_ENTITY = Regex("&([a-zA-Z]+);")
    private val ENTITY_MAP = mapOf(
        "nbsp" to " ", "quot" to "\"", "apos" to "'", "amp" to "&", "lt" to "<", "gt" to ">",
        "laquo" to "«", "raquo" to "»", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "bull" to "•", "middot" to "·",
        "times" to "×", "divide" to "÷", "plusmn" to "±", "copy" to "©", "reg" to "®", "deg" to "°", "numero" to "№"
    )

    fun decodeEntities(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        if (!input.contains('&')) return input
        var s: String = input
        for (pass in 0 until 2) {
            val next = s
                .replace(HEX_ENTITY) { m ->
                    val cp = m.groupValues[1].toIntOrNull(16) ?: -1
                    when {
                        cp == 160 -> " "
                        cp in 32..0x10FFFF -> String(Character.toChars(cp))
                        else -> " "
                    }
                }
                .replace(DEC_ENTITY) { m ->
                    val cp = m.groupValues[1].toIntOrNull(10) ?: -1
                    when {
                        cp == 160 -> " "
                        cp in 32..0x10FFFF -> String(Character.toChars(cp))
                        else -> " "
                    }
                }
                .replace(NAMED_ENTITY) { m ->
                    ENTITY_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: m.value
                }
            if (next == s) break
            s = next
        }
        return s
    }

    fun stripHtml(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        val stripped = raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|tr|h[1-6])>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
        return decodeEntities(stripped)
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n[ \\t]+"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun buildForm(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

    private fun postForm(urlStr: String, params: List<Pair<String, String>>, timeoutMs: Int = 15_000): String {
        val bodyBytes = buildForm(params).toByteArray(Charsets.UTF_8)
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 9_000
            readTimeout = timeoutMs
            doOutput = true
            setFixedLengthStreamingMode(bodyBytes.size)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", UA)
        }
        try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
            if (code !in 200..299) {
                throw RuntimeException("Сервер edu.susu.ru вернул HTTP $code")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun authenticate(username: String, password: String): String {
        val raw = postForm(TOKEN_URL, listOf(
            "service" to "moodle_mobile_app",
            "username" to username.trim(),
            "password" to password
        ), timeoutMs = 15_000)
        val j = try { JSONObject(raw) } catch (_: Exception) {
            throw RuntimeException("Некорректный ответ сервера edu.susu.ru")
        }
        val tok = j.optString("token", "").trim()
        if (tok.isBlank()) {
            val err = stripHtml(j.optString("error", "")).ifBlank { "Неверный логин или пароль" }
            throw EduAuthException(err)
        }
        return tok
    }

    private fun wsCall(token: String, fn: String, extra: List<Pair<String, String>> = emptyList(), timeoutMs: Int = 16_000): String {
        val all = ArrayList<Pair<String, String>>(extra.size + 2)
        all.add("wstoken" to token)
        all.add("wsfunction" to fn)
        all.addAll(extra)
        val raw = postForm(REST_URL, all, timeoutMs)
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            val obj = try { JSONObject(trimmed) } catch (_: Exception) { null }
            if (obj != null && obj.has("exception")) {
                val code = obj.optString("errorcode", "")
                val msg = stripHtml(obj.optString("message", "")).ifBlank { "Ошибка Moodle API ($code)" }
                if (code == "invalidtoken" || code == "accessexception" && msg.contains("токен", true)) {
                    throw EduAuthException("Сессия Электронного ЮУрГУ истекла — войдите снова")
                }
                throw RuntimeException(msg)
            }
        }
        return trimmed
    }

    private fun withTokenUrl(url: String, token: String): String {
        if (url.isBlank() || token.isBlank() || !url.contains("edu.susu.ru", ignoreCase = true)) return url
        if (url.contains("token=", ignoreCase = true)) return url
        val sep = if (url.contains("?")) "&" else "?"
        return "$url${sep}token=${URLEncoder.encode(token, "UTF-8")}"
    }

    private fun parseFiles(arr: JSONArray?, token: String): List<EduModuleFile> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<EduModuleFile>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("filename", "").trim()
            val url = o.optString("fileurl", "").trim()
            if (name.isBlank() && url.isBlank()) continue
            out.add(EduModuleFile(
                name = name.ifBlank { "Файл" },
                url = withTokenUrl(url, token),
                mimeType = o.optString("mimetype", ""),
                sizeBytes = o.optLong("filesize", 0L)
            ))
        }
        return out
    }

    fun loginAndLoadAll(c: Context, username: String, password: String, remember: Boolean): EduSusuSnapshot {
        val un = username.trim()
        if (un.isBlank() || password.isBlank()) throw EduAuthException("Введите логин и пароль от Универиса / edu.susu.ru")
        val tok = authenticate(un, password)
        EduSusuStore.saveToken(c, tok)
        EduSusuStore.saveCredentials(c, un, password, remember)
        val snap = loadAllWithToken(tok, un)
        EduSusuStore.saveSnapshot(c, snap)
        return snap
    }

    fun refreshWithSaved(c: Context): EduSusuSnapshot {
        var tok = EduSusuStore.token(c)
        val savedUser = EduSusuStore.savedUsername(c)
        val savedPass = EduSusuStore.savedPassword(c)
        if (tok.isBlank()) {
            if (savedUser.isBlank() || savedPass.isBlank()) {
                throw EduAuthException("Сессия истекла — войдите заново")
            }
            tok = authenticate(savedUser, savedPass)
            EduSusuStore.saveToken(c, tok)
        }
        return try {
            val snap = loadAllWithToken(tok, savedUser)
            EduSusuStore.saveSnapshot(c, snap)
            snap
        } catch (e: EduAuthException) {
            if (savedUser.isNotBlank() && savedPass.isNotBlank()) {
                val freshTok = authenticate(savedUser, savedPass)
                EduSusuStore.saveToken(c, freshTok)
                val snap = loadAllWithToken(freshTok, savedUser)
                EduSusuStore.saveSnapshot(c, snap)
                snap
            } else {
                throw e
            }
        }
    }

    private fun loadAllWithToken(token: String, fallbackUser: String): EduSusuSnapshot {
        val infoRaw = wsCall(token, "core_webservice_get_site_info")
        val info = JSONObject(infoRaw)
        val userId = info.optInt("userid", 0)
        val fullName = info.optString("fullname", "").trim().ifBlank { fallbackUser }
        val username = info.optString("username", "").trim().ifBlank { fallbackUser }
        val siteName = info.optString("sitename", "Электронный ЮУрГУ").trim().ifBlank { "Электронный ЮУрГУ" }

        // 1. Загружаем список курсов студента
        val coursesRaw = wsCall(token, "core_enrol_get_users_courses", listOf("userid" to userId.toString()))
        val courses = ArrayList<EduCourse>()
        if (coursesRaw.startsWith("[")) {
            val arr = JSONArray(coursesRaw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("hidden", false)) continue
                courses.add(EduCourse(
                    id = o.optInt("id"),
                    fullName = stripHtml(o.optString("fullname", "")).ifBlank { o.optString("shortname", "Курс") },
                    shortName = o.optString("shortname", "").trim(),
                    progress = if (o.isNull("progress")) null else o.optDouble("progress").takeIf { !it.isNaN() },
                    completed = o.optBoolean("completed", false),
                    startDate = o.optLong("startdate", 0L),
                    endDate = o.optLong("enddate", 0L),
                    summary = stripHtml(o.optString("summary", "")),
                    isFavourite = o.optBoolean("isfavourite", false),
                    lastAccess = o.optLong("lastaccess", 0L)
                ))
            }
        }
        courses.sortWith(compareByDescending<EduCourse> { it.isFavourite }.thenByDescending { it.lastAccess }.thenBy { it.fullName })
        val courseNameById = courses.associate { it.id to it.fullName }
        val courseIdParams = courses.take(35).mapIndexed { idx, cr -> "courseids[$idx]" to cr.id.toString() }

        // 2. Параллельно загружаем задания, тесты, календарь дедлайнов, оценки и уведомления
        val pool = Executors.newFixedThreadPool(5)
        try {
            val fAssign = pool.submit(Callable<List<EduAssignment>> {
                try {
                    val r = wsCall(token, "mod_assign_get_assignments", courseIdParams)
                    val out = ArrayList<EduAssignment>()
                    val root = JSONObject(r)
                    val cArr = root.optJSONArray("courses") ?: return@Callable out
                    for (ci in 0 until cArr.length()) {
                        val co = cArr.optJSONObject(ci) ?: continue
                        val cid = co.optInt("id")
                        val cName = stripHtml(co.optString("fullname", "")).ifBlank { courseNameById[cid] ?: "Курс" }
                        val aArr = co.optJSONArray("assignments") ?: continue
                        for (ai in 0 until aArr.length()) {
                            val ao = aArr.optJSONObject(ai) ?: continue
                            val gRaw = ao.optDouble("grade", Double.NaN)
                            out.add(EduAssignment(
                                id = ao.optInt("id"),
                                cmId = ao.optInt("cmid"),
                                courseId = cid,
                                courseName = cName,
                                name = stripHtml(ao.optString("name", "")).ifBlank { "Задание" },
                                intro = stripHtml(ao.optString("intro", "")),
                                dueDate = ao.optLong("duedate", 0L),
                                allowFrom = ao.optLong("allowsubmissionsfromdate", 0L),
                                maxGrade = if (!gRaw.isNaN() && gRaw > 0.0) gRaw else null,
                                files = parseFiles(ao.optJSONArray("introattachments"), token)
                            ))
                        }
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            val fQuiz = pool.submit(Callable<List<EduQuiz>> {
                try {
                    val r = wsCall(token, "mod_quiz_get_quizzes_by_courses", courseIdParams)
                    val out = ArrayList<EduQuiz>()
                    val arr = JSONObject(r).optJSONArray("quizzes") ?: return@Callable out
                    for (i in 0 until arr.length()) {
                        val qo = arr.optJSONObject(i) ?: continue
                        val cid = qo.optInt("course")
                        val gRaw = qo.optDouble("grade", Double.NaN)
                        out.add(EduQuiz(
                            id = qo.optInt("id"),
                            cmId = qo.optInt("coursemodule"),
                            courseId = cid,
                            courseName = courseNameById[cid] ?: "Курс",
                            name = stripHtml(qo.optString("name", "")).ifBlank { "Тест" },
                            intro = stripHtml(qo.optString("intro", "")),
                            timeOpen = qo.optLong("timeopen", 0L),
                            timeClose = qo.optLong("timeclose", 0L),
                            timeLimitSec = qo.optInt("timelimit", 0),
                            attempts = qo.optInt("attempts", 0),
                            maxGrade = if (!gRaw.isNaN() && gRaw > 0.0) gRaw else null
                        ))
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            val fEvents = pool.submit(Callable<List<EduEvent>> {
                try {
                    val nowSec = System.currentTimeMillis() / 1000L
                    val fromSec = nowSec - 14L * 86400L
                    val r = wsCall(token, "core_calendar_get_action_events_by_timesort", listOf(
                        "timesortfrom" to fromSec.toString(),
                        "limitnum" to "40"
                    ))
                    val out = ArrayList<EduEvent>()
                    val arr = JSONObject(r).optJSONArray("events") ?: return@Callable out
                    for (i in 0 until arr.length()) {
                        val eo = arr.optJSONObject(i) ?: continue
                        val cObj = eo.optJSONObject("course")
                        val cid = cObj?.optInt("id", 0) ?: 0
                        val cName = stripHtml(cObj?.optString("fullname", "")).ifBlank { courseNameById[cid] ?: "" }
                        out.add(EduEvent(
                            id = eo.optInt("id"),
                            name = stripHtml(eo.optString("name", "")).ifBlank { "Событие" },
                            description = stripHtml(eo.optString("description", "")),
                            courseId = cid,
                            courseName = cName,
                            moduleName = eo.optString("modulename", ""),
                            timeStart = eo.optLong("timesort", eo.optLong("timestart", 0L)),
                            overdue = eo.optBoolean("overdue", false),
                            url = eo.optString("url", "")
                        ))
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            val fGrades = pool.submit(Callable<List<EduCourseGrade>> {
                try {
                    val r = wsCall(token, "gradereport_overview_get_course_grades", listOf("userid" to userId.toString()))
                    val out = ArrayList<EduCourseGrade>()
                    val arr = JSONObject(r).optJSONArray("grades") ?: return@Callable out
                    for (i in 0 until arr.length()) {
                        val go = arr.optJSONObject(i) ?: continue
                        val cid = go.optInt("courseid")
                        val gr = stripHtml(go.optString("grade", "")).trim()
                        out.add(EduCourseGrade(
                            courseId = cid,
                            courseName = courseNameById[cid] ?: "Курс #$cid",
                            grade = gr.ifBlank { "—" },
                            rawGrade = go.optString("rawgrade", "").takeIf { it != "null" } ?: "",
                            rank = go.optInt("rank", 0)
                        ))
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            val fNotifs = pool.submit(Callable<List<EduNotification>> {
                try {
                    val r = wsCall(token, "message_popup_get_popup_notifications", listOf(
                        "useridto" to userId.toString(),
                        "limit" to "20",
                        "offset" to "0"
                    ))
                    val out = ArrayList<EduNotification>()
                    val arr = JSONObject(r).optJSONArray("notifications") ?: return@Callable out
                    for (i in 0 until arr.length()) {
                        val no = arr.optJSONObject(i) ?: continue
                        out.add(EduNotification(
                            id = no.optInt("id"),
                            subject = stripHtml(no.optString("subject", "")).ifBlank { "Уведомление" },
                            text = stripHtml(no.optString("smallmessage", "").ifBlank { no.optString("fullmessage", "") }),
                            timeCreated = no.optLong("timecreated", 0L),
                            read = no.optBoolean("read", false),
                            contextUrl = no.optString("contexturl", "")
                        ))
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            return EduSusuSnapshot(
                isDemo = false,
                updatedAt = System.currentTimeMillis(),
                userId = userId,
                fullName = fullName,
                username = username,
                siteName = siteName,
                courses = courses,
                assignments = fAssign.get(),
                quizzes = fQuiz.get(),
                events = fEvents.get(),
                courseGrades = fGrades.get(),
                notifications = fNotifs.get(),
                courseDetails = emptyMap()
            )
        } finally {
            pool.shutdownNow()
        }
    }

    fun fetchCourseDetail(c: Context, courseId: Int, userId: Int): EduCourseDetail {
        val token = EduSusuStore.token(c)
        if (token.isBlank()) throw EduAuthException("Сессия истекла — войдите заново")

        val pool = Executors.newFixedThreadPool(2)
        try {
            val fSections = pool.submit(Callable<List<EduSection>> {
                val raw = wsCall(token, "core_course_get_contents", listOf("courseid" to courseId.toString()))
                val out = ArrayList<EduSection>()
                if (!raw.startsWith("[")) return@Callable out
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val so = arr.optJSONObject(i) ?: continue
                    val mods = ArrayList<EduModule>()
                    val mArr = so.optJSONArray("modules")
                    if (mArr != null) {
                        for (mi in 0 until mArr.length()) {
                            val mo = mArr.optJSONObject(mi) ?: continue
                            val modName = mo.optString("modname", "")
                            val files = parseFiles(mo.optJSONArray("contents"), token)
                            val comp = mo.optJSONObject("completiondata")?.optInt("state", -1) ?: -1
                            mods.add(EduModule(
                                id = mo.optInt("id"),
                                instanceId = mo.optInt("instance"),
                                name = stripHtml(mo.optString("name", "")).ifBlank { mo.optString("modplural", "Материал") },
                                modName = modName,
                                modPlural = mo.optString("modplural", ""),
                                description = stripHtml(mo.optString("description", "")),
                                url = mo.optString("url", ""),
                                completionState = comp,
                                files = files
                            ))
                        }
                    }
                    val secName = stripHtml(so.optString("name", ""))
                    val secSum = stripHtml(so.optString("summary", ""))
                    if (secName.isNotBlank() || secSum.isNotBlank() || mods.isNotEmpty()) {
                        out.add(EduSection(so.optInt("id"), secName.ifBlank { "Раздел" }, secSum, mods))
                    }
                }
                out
            })

            val fGradeItems = pool.submit(Callable<List<EduGradeItem>> {
                try {
                    val raw = wsCall(token, "gradereport_user_get_grade_items", listOf(
                        "courseid" to courseId.toString(),
                        "userid" to userId.toString()
                    ))
                    val out = ArrayList<EduGradeItem>()
                    val tables = JSONObject(raw).optJSONArray("usergrades") ?: return@Callable out
                    val items = tables.optJSONObject(0)?.optJSONArray("gradeitems") ?: return@Callable out
                    for (i in 0 until items.length()) {
                        val io = items.optJSONObject(i) ?: continue
                        val name = stripHtml(io.optString("itemname", "")).ifBlank {
                            if (io.optString("itemtype") == "course") "Итого по курсу" else ""
                        }
                        if (name.isBlank()) continue
                        val gr = stripHtml(io.optString("gradeformatted", "")).trim()
                        val pct = stripHtml(io.optString("percentageformatted", "")).trim()
                        val minG = io.optDouble("grademin", 0.0)
                        val maxG = io.optDouble("grademax", 0.0)
                        val rng = if (maxG > 0) "${minG.toInt()}–${maxG.toInt()}" else ""
                        out.add(EduGradeItem(
                            id = io.optInt("id"),
                            itemName = name,
                            gradeFormatted = gr.ifBlank { "—" },
                            percentageFormatted = if (pct == "-") "" else pct,
                            rangeText = rng,
                            feedback = stripHtml(io.optString("feedback", ""))
                        ))
                    }
                    out
                } catch (_: Exception) {
                    emptyList()
                }
            })

            return EduCourseDetail(
                courseId = courseId,
                sections = fSections.get(),
                gradeItems = fGradeItems.get(),
                loadedAt = System.currentTimeMillis()
            )
        } finally {
            pool.shutdownNow()
        }
    }

    fun fetchSubmissionStatus(c: Context, assignId: Int): EduSubmissionStatus? {
        val token = EduSusuStore.token(c)
        if (token.isBlank()) return null
        return try {
            val raw = wsCall(token, "mod_assign_get_submission_status", listOf("assignid" to assignId.toString()), timeoutMs = 10_000)
            val root = JSONObject(raw)
            val attempt = root.optJSONObject("lastattempt")
            val sub = attempt?.optJSONObject("submission")
            val subStatusRaw = sub?.optString("status", "") ?: ""
            val statusRu = when (subStatusRaw) {
                "submitted" -> "Сдано на проверку"
                "draft" -> "Черновик"
                "new", "" -> "Не сдано"
                else -> subStatusRaw
            }
            val gradRaw = attempt?.optString("gradingstatus", "") ?: ""
            val gradRu = when (gradRaw) {
                "graded" -> "Оценено"
                "notgraded" -> "Не оценено"
                else -> gradRaw
            }
            val fbObj = root.optJSONObject("feedback")
            val gradeTxt = stripHtml(fbObj?.optString("gradefordisplay", "") ?: "")
            var fbText = ""
            fbObj?.optJSONArray("plugins")?.let { pl ->
                for (i in 0 until pl.length()) {
                    val po = pl.optJSONObject(i) ?: continue
                    po.optJSONArray("editorfields")?.let { ef ->
                        for (k in 0 until ef.length()) {
                            val txt = stripHtml(ef.optJSONObject(k)?.optString("text", ""))
                            if (txt.isNotBlank()) fbText = txt
                        }
                    }
                }
            }
            EduSubmissionStatus(
                assignId = assignId,
                status = statusRu,
                gradingStatus = gradRu,
                gradeText = gradeTxt,
                feedback = fbText,
                submittedAt = sub?.optLong("timemodified", 0L) ?: 0L
            )
        } catch (_: Exception) {
            null
        }
    }

    fun logout(c: Context) {
        EduSusuStore.clearAll(c)
    }

    fun demoSnapshot(): EduSusuSnapshot {
        val nowSec = System.currentTimeMillis() / 1000L
        val courses = listOf(
            EduCourse(101, "Информатика и программирование", "ИНФ-182", 78.0, false, nowSec - 80 * 86400, 0, "Основы алгоритмизации, структуры данных и лабораторный практикум.", true, nowSec - 3600),
            EduCourse(102, "Математика (СПО)", "МАТ-182", 64.0, false, nowSec - 80 * 86400, 0, "Математический анализ, производные, интегралы и матрицы.", false, nowSec - 86400),
            EduCourse(103, "Физика", "ФИЗ-182", 52.0, false, nowSec - 80 * 86400, 0, "Механика, термодинамика, электродинамика и лабораторные работы.", false, nowSec - 2 * 86400),
            EduCourse(104, "Инженерная графика и черчение", "ЧЕР-182", 90.0, false, nowSec - 80 * 86400, 0, "ЕСКД, разрезы, сечения и моделирование деталей.", false, nowSec - 3 * 86400)
        )
        val assignments = listOf(
            EduAssignment(1, 1001, 101, "Информатика и программирование", "Лабораторная работа №4 · Массивы и сортировка", "Реализовать пузырьковую сортировку и бинарный поиск. Оформить отчёт в PDF с блок-схемой и кодом.", nowSec + 18 * 3600, nowSec - 7 * 86400, 100.0),
            EduAssignment(2, 1002, 102, "Математика (СПО)", "Индивидуальное задание · Производная сложной функции", "Решить 10 примеров варианта из методички и прикрепить фото решения.", nowSec + 3 * 86400, nowSec - 10 * 86400, 100.0),
            EduAssignment(3, 1003, 103, "Физика", "Лабораторная работа №3 · Закон Ома для полной цепи", "Рассчитать ЭДС и внутреннее сопротивление источника, построить график зависимости I(R).", nowSec - 2 * 86400, nowSec - 14 * 86400, 100.0)
        )
        val quizzes = listOf(
            EduQuiz(201, 2001, 101, "Информатика и программирование", "Рубежный тест · Циклы и функции", "15 вопросов, 2 попытки, ограничение 25 минут.", nowSec - 86400, nowSec + 4 * 86400, 1500, 2, 100.0),
            EduQuiz(202, 2002, 103, "Физика", "Контрольный тест · Электростатика", "Теоретические вопросы и расчётные задачи.", nowSec - 86400, nowSec + 6 * 86400, 1800, 1, 100.0)
        )
        val events = listOf(
            EduEvent(301, "Сдать: Лабораторная работа №4 · Массивы и сортировка", "Срок сдачи задания в курсе", 101, "Информатика и программирование", "assign", nowSec + 18 * 3600, false),
            EduEvent(302, "Закрывается: Рубежный тест · Циклы и функции", "Тестирование по разделу 2", 101, "Информатика и программирование", "quiz", nowSec + 4 * 86400, false)
        )
        val grades = listOf(
            EduCourseGrade(101, "Информатика и программирование", "86,50", "86.5", 4),
            EduCourseGrade(102, "Математика (СПО)", "74,00", "74.0", 9),
            EduCourseGrade(103, "Физика", "68,00", "68.0", 12),
            EduCourseGrade(104, "Инженерная графика и черчение", "92,00", "92.0", 2)
        )
        val notifs = listOf(
            EduNotification(401, "Оценена работа: Лабораторная работа №3", "Преподаватель выставил 90/100 баллов. Комментарий: отличное оформление кода!", nowSec - 5 * 3600, false),
            EduNotification(402, "Добавлен новый материал по Физике", "Открыт методический файл к лабораторной работе №4.", nowSec - 26 * 3600, true)
        )
        val demoDetail101 = EduCourseDetail(
            courseId = 101,
            sections = listOf(
                EduSection(1, "Общие материалы курса", "Рабочая программа и критерии оценивания.", listOf(
                    EduModule(11, 1, "Методические указания по лабораторным (PDF)", "resource", "Файл", "Требования к оформлению отчётов."),
                    EduModule(12, 2, "Объявления преподавателя", "forum", "Форум")
                )),
                EduSection(2, "Раздел 2 · Массивы, циклы и сортировка", "", listOf(
                    EduModule(21, 3, "Лекция 4 · Алгоритмы сортировки", "page", "Страница", "Сравнение пузырьковой сортировки, сортировки вставками и быстрой сортировки."),
                    EduModule(22, 1, "Лабораторная работа №4 · Массивы и сортировка", "assign", "Задание", "Реализовать пузырьковую сортировку и бинарный поиск."),
                    EduModule(23, 201, "Рубежный тест · Циклы и функции", "quiz", "Тест", "15 вопросов, 25 минут.")
                ))
            ),
            gradeItems = listOf(
                EduGradeItem(1, "Лабораторная работа №1", "95,00", "95,00 %", "0–100", "Отлично"),
                EduGradeItem(2, "Лабораторная работа №2", "82,00", "82,00 %", "0–100", "Хорошая работа"),
                EduGradeItem(3, "Лабораторная работа №3", "90,00", "90,00 %", "0–100", "Отличное оформление кода"),
                EduGradeItem(4, "Итого по курсу", "86,50", "86,50 %", "0–100", "")
            ),
            loadedAt = System.currentTimeMillis()
        )
        return EduSusuSnapshot(
            isDemo = true,
            updatedAt = System.currentTimeMillis(),
            userId = 1,
            fullName = "Демо-режим · Студент ЮУрГУ",
            username = "demo",
            siteName = "Электронный ЮУрГУ",
            courses = courses,
            assignments = assignments,
            quizzes = quizzes,
            events = events,
            courseGrades = grades,
            notifications = notifs,
            courseDetails = mapOf(101 to demoDetail101)
        )
    }
}
