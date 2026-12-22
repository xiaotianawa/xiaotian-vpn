package com.xiaotian.vpn.net

import org.json.JSONObject

/**
 * 服务端下发的公告（接口 GET /v1/announcement）。
 * 开关和有效期都由服务端判断：不该显示时服务端返回 {"enabled": false}，这里就得到 null。
 */
data class Announcement(
    /** 公告编号。每条公告不同；App 靠它记住“这条已经看过”。 */
    val id: String,
    val title: String,
    /** 正文，支持一小部分 Markdown，见 ui/AnnouncementContent.kt。 */
    val content: String,
    /** false = 不显示关闭按钮，也不能点外面 / 返回键关闭。 */
    val closable: Boolean,
    /** true = 用户关掉后同一条（按 id）不再弹；false（默认）= 每次打开 App 都弹。对不可关闭的公告无意义。 */
    val showOnce: Boolean,
    /** 关闭按钮上的字，空 = “知道了”。 */
    val button: String,
) {
    companion object {
        /**
         * 拉取当前公告。没有公告 / 已关闭 / 网络失败 / 格式不对，一律返回 null（静默，不影响 App 使用）。
         * 阻塞调用，请在子线程使用。
         */
        fun fetch(): Announcement? = try {
            parse(Api.getText(Api.ANNOUNCEMENT_URL, noCache = true, accept = "application/json"))
        } catch (_: Exception) {
            null
        }

        fun parse(json: String): Announcement? {
            val o = JSONObject(json)
            if (!o.optBoolean("enabled", false)) return null
            val id = o.optString("id").trim()
            val content = o.optString("content").trim()
            if (id.isEmpty() || content.isEmpty()) return null
            return Announcement(
                id = id,
                title = o.optString("title").trim(),
                content = content,
                closable = o.optBoolean("closable", true),
                showOnce = o.optBoolean("showOnce", false),
                button = o.optString("button").trim(),
            )
        }
    }
}
