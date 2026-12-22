package com.xiaotian.vpn.util

import java.util.Locale

/** 纯 Kotlin 的格式化工具，不依赖 Android，方便写单元测试。 */
object Format {

    /** 秒 → "HH:MM:SS" */
    fun duration(totalSeconds: Long): String {
        val s = if (totalSeconds < 0) 0 else totalSeconds
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, sec)
    }

    /** 字节/秒 → "512 B/s" / "1.5 KB/s" / "2.0 MB/s" */
    fun speed(bytesPerSecond: Long): String {
        val b = if (bytesPerSecond < 0) 0 else bytesPerSecond
        return when {
            b < 1024L -> "$b B/s"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", b / 1024.0)
            else -> String.format(Locale.US, "%.1f MB/s", b / (1024.0 * 1024.0))
        }
    }

    /** 转发总量 → "0 Bytes" / "512 Bytes" / "1.5 KB" / "2.0 MB" / "1.23 GB" */
    fun traffic(count: Long): String {
        val b = if (count < 0) 0 else count
        return when {
            b < 1024L -> "$b Bytes"
            else -> bytes(b)
        }
    }

    /** 字节数 → "512 B" / "1.5 KB" / "2.0 MB" / "1.23 GB" */
    fun bytes(count: Long): String {
        val b = if (count < 0) 0 else count
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
