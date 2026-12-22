package com.xiaotian.vpn.vpn

import org.json.JSONArray

/**
 * 把服务器下发的 xiaotian.yaml 变成界面要显示的线路列表。
 *
 * yaml 的解析交给 Mihomo 内核（MihomoCore.parseProxies），App 里不再自己解析、也不内置任何规则。
 * 列表里每个节点保存它在 yaml 里的原始 proxy 对象（Node.proxy），测延迟时直接用。
 *
 * 约定：节点的 id = yaml 里的 name（Clash 要求节点名不重复），连接时也是用它在 PROXY 组里选线。
 */
object ConfigProfile {

    fun parse(yaml: String): List<Node> {
        val arr = JSONArray(MihomoCore.parseProxies(yaml))
        val list = ArrayList<Node>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            val host = o.optString("server")
            val port = o.optInt("port", 0)
            if (name.isEmpty() || host.isEmpty() || port !in 1..65535) continue
            if (!seen.add(name)) continue

            val display = Region.cleanName(name).ifEmpty { "$host:$port" }
            val country = Region.detect(name)
            list.add(
                Node(
                    id = name,
                    code = country?.first ?: display.take(2).uppercase().ifEmpty { "VPN" },
                    name = display,
                    region = country?.second ?: o.optString("type").uppercase(),
                    host = host,
                    port = port,
                    proxy = o.toString()
                )
            )
        }
        return list
    }
}

/** 从节点名里认出国家：国旗 emoji → 中文 / 英文关键字 → 名字里的两位大写字母（如 HK-01）。 */
object Region {

    /** 国家代码 → (英文名, 名字里可能出现的关键字，小写)。顺序即匹配优先级。 */
    private val COUNTRIES: LinkedHashMap<String, Pair<String, List<String>>> = linkedMapOf(
        "HK" to ("Hong Kong" to listOf("香港", "hong kong", "hongkong")),
        "TW" to ("Taiwan" to listOf("台湾", "台灣", "taiwan")),
        "JP" to ("Japan" to listOf("日本", "东京", "大阪", "japan", "tokyo", "osaka")),
        "SG" to ("Singapore" to listOf("新加坡", "狮城", "singapore")),
        "US" to ("United States" to listOf("美国", "美國", "洛杉矶", "圣何塞", "西雅图", "纽约", "united states", "los angeles")),
        "KR" to ("South Korea" to listOf("韩国", "韓國", "首尔", "korea", "seoul")),
        "GB" to ("United Kingdom" to listOf("英国", "伦敦", "united kingdom", "london")),
        "DE" to ("Germany" to listOf("德国", "法兰克福", "germany", "frankfurt")),
        "FR" to ("France" to listOf("法国", "巴黎", "france", "paris")),
        "CA" to ("Canada" to listOf("加拿大", "canada")),
        "AU" to ("Australia" to listOf("澳大利亚", "澳洲", "australia")),
        "RU" to ("Russia" to listOf("俄罗斯", "俄羅斯", "russia")),
        "IN" to ("India" to listOf("印度", "india")),
        "TR" to ("Turkey" to listOf("土耳其", "turkey")),
        "VN" to ("Vietnam" to listOf("越南", "vietnam")),
        "TH" to ("Thailand" to listOf("泰国", "泰國", "thailand")),
        "PH" to ("Philippines" to listOf("菲律宾", "philippines")),
        "MY" to ("Malaysia" to listOf("马来西亚", "malaysia")),
        "ID" to ("Indonesia" to listOf("印尼", "印度尼西亚", "indonesia")),
        "NL" to ("Netherlands" to listOf("荷兰", "netherlands")),
        "AE" to ("United Arab Emirates" to listOf("阿联酋", "迪拜", "dubai")),
        "BR" to ("Brazil" to listOf("巴西", "brazil")),
        "IE" to ("Ireland" to listOf("爱尔兰", "ireland")),
        "KH" to ("Cambodia" to listOf("柬埔寨", "cambodia")),
        "CN" to ("China" to listOf("中国", "回国")),
    )

    private val FLAGS = Regex("(\\uD83C[\\uDDE6-\\uDDFF]){2}")
    private val TWO_CAPS = Regex("(^|[^A-Za-z])([A-Z]{2})([^A-Za-z]|$)")
    private val SPACES = Regex("\\s+")

    /** 去掉国旗 emoji 和多余空白，显示更干净。 */
    fun cleanName(name: String): String = name.replace(FLAGS, "").replace(SPACES, " ").trim()

    /** 返回 (国家代码, 英文名)；认不出来返回 null。 */
    fun detect(name: String): Pair<String, String>? {
        flagCode(name)?.let { code -> COUNTRIES[code]?.let { return code to it.first } }

        val lower = name.lowercase()
        for ((code, info) in COUNTRIES) {
            if (info.second.any { lower.contains(it) }) return code to info.first
        }

        val m = TWO_CAPS.find(name)
        if (m != null) {
            val code = m.groupValues[2]
            COUNTRIES[code]?.let { return code to it.first }
        }
        return null
    }

    /** 名字里的国旗 emoji（两个连续的区域指示符）→ 两位国家代码。 */
    private fun flagCode(s: String): String? {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            if (cp in 0x1F1E6..0x1F1FF && i + n < s.length) {
                val cp2 = s.codePointAt(i + n)
                if (cp2 in 0x1F1E6..0x1F1FF) {
                    return "" + ('A' + (cp - 0x1F1E6)) + ('A' + (cp2 - 0x1F1E6))
                }
            }
            i += n
        }
        return null
    }
}
