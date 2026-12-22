package com.xiaotian.vpn.util

import android.content.Context

/**
 * 连接模式。
 *  - 智能分流：服务器下发的 yaml 原样使用；
 *  - 全局：节点、DNS 等仍用服务器的 yaml，只把 rules 换成“全部走当前线路”（局域网除外）。
 * 不用 mihomo 自带的 mode: global，因为它走 GLOBAL 组，默认出口是 DIRECT，还要另外选节点。
 */
object RoutingMode {
    private const val KEY_GLOBAL = "routing_global"

    fun isGlobal(context: Context): Boolean = Prefs.get(context).getBoolean(KEY_GLOBAL, false)

    fun setGlobal(context: Context, global: Boolean) {
        Prefs.get(context).edit().putBoolean(KEY_GLOBAL, global).apply()
    }

    /** 把顶层的 rules 整段换掉；yaml 的其它内容一字不动。 */
    fun toGlobal(yaml: String, node: String): String {
        val kept = ArrayList<String>()
        var inRules = false
        for (line in yaml.lines()) {
            if (line.startsWith("rules:")) {
                inRules = true
                continue
            }
            // 顶格且不是列表项、注释的行 = 下一个顶层字段，rules 段到此结束
            if (inRules && line.isNotBlank() && !line[0].isWhitespace() && line[0] != '-' && line[0] != '#') {
                inRules = false
            }
            if (!inRules) kept.add(line)
        }
        val rules = listOf(
            "DOMAIN-SUFFIX,local,DIRECT",
            "IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
            "IP-CIDR,10.0.0.0/8,DIRECT,no-resolve",
            "IP-CIDR,172.16.0.0/12,DIRECT,no-resolve",
            "IP-CIDR,192.168.0.0/16,DIRECT,no-resolve",
            "IP-CIDR,169.254.0.0/16,DIRECT,no-resolve",
            "MATCH,$node"
        )
        return kept.joinToString("\n") + "\nrules:\n" +
            rules.joinToString("") { "  - '" + it.replace("'", "''") + "'\n" }
    }
}
