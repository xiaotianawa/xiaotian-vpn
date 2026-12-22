package com.xiaotian.vpn.net

import org.json.JSONObject

/** 服务端的版本信息（GET /v1/update）。比较只用 versionCode，versionName 只用来展示。 */
data class AppUpdate(
    val versionCode: Long,
    val versionName: String,
    val minVersionCode: Long,
    val title: String,
    val content: String,
    val url: String,
) {
    fun hasUpdate(current: Long) = versionCode > current || isForced(current)

    /** 低于最低版本：必须更新 */
    fun isForced(current: Long) = current < minVersionCode

    companion object {
        /** 格式不对会抛异常，由调用方当作“检查失败”。 */
        fun parse(json: String): AppUpdate {
            val o = JSONObject(json)
            return AppUpdate(
                versionCode = o.optLong("versionCode", 1),
                versionName = o.optString("versionName").trim(),
                minVersionCode = o.optLong("minVersionCode", 1),
                title = o.optString("title").trim(),
                content = o.optString("content").trim(),
                url = o.optString("url").trim(),
            )
        }
    }
}
