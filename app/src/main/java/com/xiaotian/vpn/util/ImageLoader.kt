package com.xiaotian.vpn.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 极简网络图片加载：HttpURLConnection 下载 + 按目标宽度缩小解码 + 内存缓存。
 * 项目不引入第三方库，公告里的图片只需要这些就够了。
 * 回调一定在主线程；下载失败回调 null。
 */
object ImageLoader {

    private const val MAX_BYTES = 5 * 1024 * 1024   // 单张图片最大 5MB
    private const val MAX_SIDE = 4096               // 解码后任意一边最多约 4096 像素

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(32 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String, targetWidth: Int, onDone: (Bitmap?) -> Unit) {
        val hit = cache.get(url)
        if (hit != null) {
            onDone(hit)
            return
        }
        pool.execute {
            val bmp = try {
                download(url, targetWidth)
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) cache.put(url, bmp)
            main.post { onDone(bmp) }
        }
    }

    private fun download(url: String, targetWidth: Int): Bitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "XiaotianVPN/1.0")
            if (conn.responseCode != 200) return null
            val bytes = conn.inputStream.use { readLimited(it) }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            // 2 的幂次缩小，解码后宽度仍不小于目标宽度（够清晰），同时避免超大图撑爆内存
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
            while (bounds.outHeight / sample > MAX_SIDE) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) throw java.io.IOException("image too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
