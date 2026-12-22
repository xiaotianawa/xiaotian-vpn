package com.xiaotian.vpn.util

import android.content.Context
import androidx.core.content.ContextCompat
import com.xiaotian.vpn.R

/**
 * 延迟的统一表示、文字和颜色。
 *   > 0  = 毫秒（经节点访问 generate_204 的真实往返耗时）
 *     0  = 还没测
 *    -1  = 超时
 *    -2  = 失败（连不上 / 内核缺失或不支持测速）
 */
object Latency {
    const val UNKNOWN = 0
    const val TIMEOUT = -1
    const val FAILED = -2

    /** 绿色上限（含）。 */
    private const val GOOD_MAX = 100

    /** 黄色上限（含），超过显示红色。想让 101 以上全是黄色，把它改成 Int.MAX_VALUE。 */
    private const val MID_MAX = 300

    fun text(ctx: Context, ms: Int): String = when {
        ms > 0 -> "$ms ms"
        ms == TIMEOUT -> ctx.getString(R.string.latency_timeout)
        ms == FAILED -> ctx.getString(R.string.latency_failed)
        else -> ""
    }

    /** 没测出来（UNKNOWN）时返回 null，调用方保持默认颜色。 */
    fun color(ctx: Context, ms: Int): Int? {
        val res = when {
            ms == UNKNOWN -> return null
            ms in 1..GOOD_MAX -> R.color.xt_latency_good
            ms in (GOOD_MAX + 1)..MID_MAX -> R.color.xt_latency_mid
            else -> R.color.xt_latency_bad   // > MID_MAX、超时、失败
        }
        return ContextCompat.getColor(ctx, res)
    }
}
