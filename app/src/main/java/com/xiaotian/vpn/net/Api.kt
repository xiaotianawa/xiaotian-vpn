package com.xiaotian.vpn.net

import java.net.HttpURLConnection
import java.net.URL

/** 后端接口。只用系统自带的 HttpURLConnection，不引入任何第三方依赖。 */
object Api {

    const val BASE_URL = "https://example.com"
    const val CONFIG_URL = "$BASE_URL/v1/config"

    /** 公告接口 */
    const val ANNOUNCEMENT_URL = "$BASE_URL/v1/announcement"

    /** 版本更新接口 */
    const val UPDATE_URL = "$BASE_URL/v1/update"

    private const val MAX_BYTES = 2 * 1024 * 1024

    class ApiException(message: String) : Exception(message)

    /** GET 一个文本文件（yaml）。阻塞调用，请在子线程使用。 */
    fun getText(
        url: String,
        noCache: Boolean = false,
        accept: String = "text/yaml, text/plain, */*",
    ): String {
        // noCache：强制刷新。加时间戳参数 + 禁用缓存，确保不会拿到 CDN / 系统缓存的旧数据
        val full = if (noCache) url + (if (url.contains('?')) "&" else "?") + "t=" + System.currentTimeMillis() else url
        val conn = URL(full).openConnection() as HttpURLConnection
        try {
            if (noCache) {
                conn.useCaches = false
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Pragma", "no-cache")
            }
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", accept)
            conn.setRequestProperty("User-Agent", "XiaotianVPN/1.0 mihomo")
            val status = conn.responseCode
            if (status != 200) throw ApiException("HTTP $status")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (text.isBlank()) throw ApiException("empty")
            if (text.length > MAX_BYTES) throw ApiException("too large")
            return text
        } finally {
            conn.disconnect()
        }
    }
}
