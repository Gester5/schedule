package ru.kchkpz.schedule

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String
)

/** Проверка, скачивание и установка обновлений приложения из GitHub Releases (устойчиво к VPN). */
object Updater {
    private const val PREFS = "schedule"
    private const val VERSION_URL =
        "https://github.com/Gester5/schedule/releases/latest/download/version.json"
    private const val LATEST_PAGE =
        "https://github.com/Gester5/schedule/releases/latest"
    private const val API_LATEST =
        "https://api.github.com/repos/Gester5/schedule/releases/latest"
    private const val DEFAULT_APK_URL =
        "https://github.com/Gester5/schedule/releases/latest/download/schedule-chkpz.apk"
    private const val AUTO_CHECK_INTERVAL_MS = 2L * 60 * 60 * 1000 // 2 часа

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, 0)

    fun autoCheckEnabled(c: Context): Boolean = prefs(c).getBoolean("auto_update", true)
    fun setAutoCheckEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("auto_update", on).apply()
    }

    fun shouldAutoCheck(c: Context): Boolean {
        if (!autoCheckEnabled(c)) return false
        val last = prefs(c).getLong("upd_check_ts", 0L)
        return System.currentTimeMillis() - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun currentVersionName(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) {
        "1.0"
    }

    @Suppress("DEPRECATION")
    fun currentVersionCode(c: Context): Int = try {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    } catch (_: Exception) {
        0
    }

    fun isNewer(c: Context, r: ReleaseInfo): Boolean {
        val curCode = currentVersionCode(c)
        if (r.versionCode > 0 && curCode > 0) return r.versionCode > curCode
        return compareSemver(r.versionName, currentVersionName(c)) > 0
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /**
     * Проверяет наличие новой версии (3 независимых способа, работает с VPN и без):
     * 1) version.json из Latest Release,
     * 2) редирект /releases/latest -> /tag/vX.Y,
     * 3) GitHub API /releases/latest.
     */
    fun checkLatest(c: Context): ReleaseInfo? {
        prefs(c).edit().putLong("upd_check_ts", System.currentTimeMillis()).apply()

        // 1. version.json из Releases
        try {
            val conn = Net.openFollow(c, VERSION_URL, 10000, 12000)
            try {
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val j = JSONObject(body)
                    val verName = j.optString("versionName", "").trim().removePrefix("v")
                    val verCode = j.optInt("versionCode", 0)
                    val apkUrl = j.optString("apkUrl", DEFAULT_APK_URL).ifBlank { DEFAULT_APK_URL }
                    val notes = j.optString("notes", "")
                    if (verName.isNotEmpty() || verCode > 0) {
                        return ReleaseInfo(verCode, verName, apkUrl, notes)
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
        }

        // 2. Редирект /releases/latest
        try {
            val conn = Net.openFollow(c, LATEST_PAGE, 10000, 10000, followRedirects = false)
            try {
                val code = conn.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location")
                    val tag = loc?.substringAfterLast("/tag/", "")?.trim().orEmpty()
                    if (tag.isNotEmpty()) {
                        return ReleaseInfo(0, tag.removePrefix("v"), DEFAULT_APK_URL, "")
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
        }

        // 3. GitHub API fallback
        val conn = Net.openFollow(c, API_LATEST, 10000, 12000)
        try {
            if (conn.responseCode == 200) {
                val j = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val tag = j.optString("tag_name", "").trim().removePrefix("v")
                if (tag.isNotEmpty()) {
                    return ReleaseInfo(0, tag, DEFAULT_APK_URL, "")
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    fun apkFile(c: Context): File = File(File(c.cacheDir, "update"), "schedule-chkpz.apk")

    fun cleanupOldApk(c: Context) {
        try {
            val f = apkFile(c)
            if (f.exists()) f.delete()
        } catch (_: Exception) {
        }
    }

    /** Скачивает APK в кэш с передачей прогресса 0..100% и автоматическим повтором при обрыве VPN. */
    fun downloadApk(c: Context, url: String, onProgress: (Int) -> Unit): File {
        val dir = File(c.cacheDir, "update")
        if (!dir.exists()) dir.mkdirs()
        val target = apkFile(c)
        val tmp = File(dir, "schedule-chkpz.apk.part")

        var lastErr: Exception? = null
        for (attempt in 0..1) {
            if (tmp.exists()) tmp.delete()
            try {
                val conn = Net.openFollow(c, url, connectTimeoutMs = 15000, readTimeoutMs = 35000)
                try {
                    if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    var readTotal = 0L
                    var lastPct = -1
                    conn.inputStream.use { inp ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                readTotal += n
                                if (total > 0) {
                                    val pct = ((readTotal * 100) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(pct)
                                    }
                                }
                            }
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    onProgress(100)
                    return target
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: Exception("Не удалось скачать APK")
    }

    fun canInstall(c: Context): Boolean = c.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(c: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${c.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(intent)
    }

    fun launchInstall(c: Context) {
        val uri = Uri.parse("content://${c.packageName}.apkprovider/update.apk")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        c.startActivity(intent)
    }
}
