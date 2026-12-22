package com.xiaotian.vpn.util

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val AUTO_CONNECT = "auto_connect"
    const val NODE_ID = "node_id"

    /** 选中线路的 host:port。线路 id 万一变了（比如名字改了），还能靠它找回原来选的那条。 */
    const val NODE_ENDPOINT = "node_endpoint"

    /** 线路配置自动更新间隔（分钟）。 */
    const val UPDATE_INTERVAL_MIN = "update_interval_min"

    /** 本地线路配置上次成功更新的时间（毫秒）。 */
    const val NODES_UPDATED_AT = "nodes_updated_at"

    /** 用户已点“知道了”的最后一条公告 id（同一条公告只弹一次）。 */
    const val ANNOUNCEMENT_READ_ID = "announcement_read_id"

    const val DEFAULT_INTERVAL_MIN = 720   // 12 小时
    const val MIN_INTERVAL_MIN = 15        // 系统后台任务的最小周期就是 15 分钟
    const val MAX_INTERVAL_MIN = 10_080    // 7 天

    /** 首次进入 App 时是否已经申请过通知权限。 */
    const val NOTIF_ASKED = "notif_asked"

    /** 是否已经提示过“去系统设置开启通知”（只提示一次，避免打扰）。 */
    const val NOTIF_GUIDE_SHOWN = "notif_guide_shown"

    fun get(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun updateIntervalMin(context: Context): Int =
        get(context).getInt(UPDATE_INTERVAL_MIN, DEFAULT_INTERVAL_MIN)
            .coerceIn(MIN_INTERVAL_MIN, MAX_INTERVAL_MIN)
}
