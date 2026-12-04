package ru.kchkpz.schedule

import android.content.Context
import android.net.ConnectivityManager
import java.net.HttpURLConnection
import java.net.URL

/**
 * Устойчивый HTTP-клиент для Android (корректно работает с включённым VPN и при его переключении):
 * - привязывается к активной сети (VPN / Wi-Fi / мобильная), не залипая на старом интерфейсе;
 * - отключает keep-alive пул (Connection: close), чтобы не падать на оборванных VPN-сокетах;
 * - использует стандартный User-Agent и сам проходит кросс-доменные редиректы;
 * - поддерживает перебор резервных зеркал при блокировке одного из CDN.
 */
object Net {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private fun openRaw(c: Context, url: URL): HttpURLConnection {
        try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            if (net != null) {
                return net.openConnection(url) as HttpURLConnection
            }
        } catch (_: Exception) {
        }
        return url.openConnection() as HttpURLConnection
    }

    /** Открывает соединение (с редиректами или без — для проверки /releases/latest). */
    fun openFollow(
        c: Context,
        urlStr: String,
        connectTimeoutMs: Int = 10000,
        readTimeoutMs: Int = 12000,
        followRedirects: Boolean = true
    ): HttpURLConnection {
        var cur = urlStr
        for (hop in 0 until 8) {
            val conn = openRaw(c, URL(cur))
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Connection", "close")
            conn.setRequestProperty("Cache-Control", "no-cache")
            val code = conn.responseCode
            if (followRedirects && (code in 301..303 || code == 307 || code == 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw Exception("Пустой редирект")
                cur = URL(URL(cur), loc).toString()
                continue
            }
            return conn
        }
        throw Exception("Слишком много перенаправлений")
    }

    /** Скачивает текст, пробуя зеркала по очереди (если VPN режет один из хостов). */
    fun fetchTextWithMirrors(
        c: Context,
        urls: List<String>,
        validate: (String) -> Boolean
    ): String? {
        for (u in urls) {
            // До 2 попыток на случай разового обрыва VPN-туннеля
            for (attempt in 0..1) {
                try {
                    val sep = if (u.contains('?')) '&' else '?'
                    val conn = openFollow(c, "$u${sep}t=${System.currentTimeMillis() / 10000}")
                    try {
                        if (conn.responseCode == 200) {
                            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            if (validate(body)) return body
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) {
                }
            }
        }
        return null
    }
}
