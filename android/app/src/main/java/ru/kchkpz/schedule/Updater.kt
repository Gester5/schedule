package ru.kchkpz.schedule

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONObject

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String
)

/** Проверка наличия обновлений через GitHub Releases и безопасное открытие загрузки в браузере. */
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
    private const val AUTO_CHECK_INTERVAL_MS = 60L * 1000 // 1 минута (тихая проверка при входе)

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

    /** Проверяет наличие новой версии (3 независимых способа, работает с VPN и без). */
    fun checkLatest(c: Context): ReleaseInfo? {
        prefs(c).edit().putLong("upd_check_ts", System.currentTimeMillis()).apply()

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

    /** Открывает прямую загрузку новой версии APK в системном браузере (без разрешения REQUEST_INSTALL_PACKAGES). */
    fun openDownload(c: Context, url: String) {
        val target = url.ifBlank { DEFAULT_APK_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(intent)
    }
}
