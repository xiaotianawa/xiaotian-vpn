package com.xiaotian.vpn.util

import android.content.Context

/** 分应用代理的模式（与 ClashMetaForAndroid 的 AccessControlMode 同样的三档）。 */
enum class PerAppMode { ALL, ONLY_SELECTED, EXCEPT_SELECTED }

/** 分应用代理的设置读写。两种“按选择”的模式共用同一份勾选列表。 */
object PerApp {
    private const val KEY_MODE = "per_app_mode"
    private const val KEY_APPS = "per_app_packages"

    fun mode(context: Context): PerAppMode {
        val name = Prefs.get(context).getString(KEY_MODE, null)
        return PerAppMode.values().firstOrNull { it.name == name } ?: PerAppMode.ALL
    }

    fun setMode(context: Context, mode: PerAppMode) {
        Prefs.get(context).edit().putString(KEY_MODE, mode.name).apply()
    }

    /** 返回副本：SharedPreferences 给出的 Set 不允许直接修改。 */
    fun selected(context: Context): MutableSet<String> =
        HashSet(Prefs.get(context).getStringSet(KEY_APPS, emptySet()).orEmpty())

    fun setSelected(context: Context, packages: Set<String>) {
        Prefs.get(context).edit().putStringSet(KEY_APPS, HashSet(packages)).apply()
    }
}
