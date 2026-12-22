package com.xiaotian.vpn.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.PopupMenu
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.ActivityPerAppBinding
import com.xiaotian.vpn.databinding.ItemAppBinding
import com.xiaotian.vpn.util.PerApp
import com.xiaotian.vpn.util.PerAppMode
import com.xiaotian.vpn.vpn.VpnManager
import java.text.Collator
import java.util.concurrent.Executors

/**
 * 分应用代理：切换模式、搜索、勾选应用。
 *
 * 做法参考 v2rayNG 的 PerAppProxyActivity 和 ClashMetaForAndroid 的访问控制页：
 * 只列出申请了联网权限的应用，进入时已选的排在最前面，离开页面时如果有改动就重连一次。
 */
class PerAppActivity : AppCompatActivity() {

    private class AppItem(val pkg: String, val name: String, val info: ApplicationInfo)

    private lateinit var b: ActivityPerAppBinding
    private lateinit var selected: MutableSet<String>
    private var mode = PerAppMode.ALL
    private var apps = emptyList<AppItem>()
    private var shown = emptyList<AppItem>()
    private var loading = true
    /** 系统授权弹窗还没有返回结果。 */
    private var requesting = false
    /** 缺少权限，列表读不全。 */
    private var blocked = false

    /** 进入页面（或上次重连）时实际生效的配置，用来判断要不要重连。 */
    private var applied = ""

    private val loader = Executors.newSingleThreadExecutor()
    private val iconLoader = Executors.newSingleThreadExecutor()
    private val icons = LruCache<String, Drawable>(200)
    private val adapter = AppAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        b = ActivityPerAppBinding.inflate(layoutInflater)
        setContentView(b.root)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, b.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        mode = PerApp.mode(this)
        selected = PerApp.selected(this)
        applied = snapshot()

        b.btnClose.setOnClickListener { finish() }
        b.modeRow.setOnClickListener { showModeMenu() }
        b.list.adapter = adapter
        b.list.setOnItemClickListener { _, _, position, _ ->
            val pkg = shown[position].pkg
            if (!selected.remove(pkg)) selected.add(pkg)
            PerApp.setSelected(this, selected)
            adapter.notifyDataSetChanged()
            renderMode()
        }
        b.search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = filter()
        })

        renderMode()
        filter()

        b.btnPermission.setOnClickListener { openPermissionSettings() }
        if (permissionDenied()) {
            requesting = true
            requestPermissions(arrayOf(PERMISSION_APP_LIST), 1)
        } else {
            loadApps()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        requesting = false
        loadApps() // 拒绝了也照常读取，读不全时会显示提示
    }

    /** 从系统设置返回后重新读取。 */
    override fun onResume() {
        super.onResume()
        if (blocked && !requesting && !loading) {
            loading = true
            loadApps()
        }
    }

    /** 系统支持“读取应用列表”权限（能查到它的定义），但还没有授权。 */
    private fun permissionDenied(): Boolean {
        try {
            packageManager.getPermissionInfo(PERMISSION_APP_LIST, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return checkSelfPermission(PERMISSION_APP_LIST) != PackageManager.PERMISSION_GRANTED
    }

    /** MIUI 直接打开本应用的权限页；其它系统打开应用详情页。 */
    private fun openPermissionSettings() {
        val miui = Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", packageName)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        for (intent in listOf(miui, details)) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
                // 这台手机没有这个页面，试下一个
            }
        }
    }

    override fun onStop() {
        super.onStop()
        val now = snapshot()
        if (now != applied) {
            applied = now
            VpnManager.reconnect()
        }
    }

    override fun onDestroy() {
        loader.shutdownNow()
        iconLoader.shutdownNow()
        super.onDestroy()
    }

    /** 只包含会影响 VPN 的内容：“允许全部”时勾选变化不需要重连。 */
    private fun snapshot(): String =
        if (mode == PerAppMode.ALL) mode.name else mode.name + selected.sorted().joinToString()

    private fun modeTitle(m: PerAppMode) = getString(
        when (m) {
            PerAppMode.ALL -> R.string.per_app_all
            PerAppMode.ONLY_SELECTED -> R.string.per_app_only
            PerAppMode.EXCEPT_SELECTED -> R.string.per_app_except
        }
    )

    private fun renderMode() {
        b.modeValue.text = modeTitle(mode)
        b.hint.text = when {
            mode == PerAppMode.ALL -> getString(R.string.per_app_hint_all)
            mode == PerAppMode.ONLY_SELECTED && selected.isEmpty() -> getString(R.string.per_app_hint_empty)
            else -> getString(R.string.per_app_hint_count, selected.size)
        }
    }

    private fun showModeMenu() {
        val menu = PopupMenu(this, b.modeRow, Gravity.END)
        PerAppMode.values().forEach { menu.menu.add(1, it.ordinal, it.ordinal, modeTitle(it)) }
        menu.menu.setGroupCheckable(1, true, true)
        menu.menu.findItem(mode.ordinal).isChecked = true
        menu.setOnMenuItemClickListener {
            mode = PerAppMode.values()[it.itemId]
            PerApp.setMode(this, mode)
            renderMode()
            true
        }
        menu.show()
    }

    private fun loadApps() {
        val pm = applicationContext.packageManager
        val self = packageName
        val picked = HashSet(selected)
        loader.execute {
            val collator = Collator.getInstance()
            val result = pm.getInstalledApplications(0)
                .filter {
                    it.packageName != self &&
                        pm.checkPermission(Manifest.permission.INTERNET, it.packageName) ==
                        PackageManager.PERMISSION_GRANTED
                }
                .map { AppItem(it.packageName, it.loadLabel(pm).toString(), it) }
                // 已选的在前，然后是用户安装的应用，最后是系统应用；组内按名称排序
                .sortedWith(
                    compareBy<AppItem> { it.pkg !in picked }
                        .thenBy { it.info.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
                        .thenComparator { x, y -> collator.compare(x.name, y.name) }
                )
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                apps = result
                loading = false
                // 有的系统不提供上面的权限，只能看结果：一个用户应用都读不到就当作被拦了
                blocked = permissionDenied() ||
                    result.none { it.info.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
                b.permissionCard.visibility = if (blocked) View.VISIBLE else View.GONE
                filter()
            }
        }
    }

    private fun filter() {
        val q = b.search.text.toString().trim()
        shown = if (q.isEmpty()) apps else apps.filter {
            it.name.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true)
        }
        adapter.notifyDataSetChanged()
        b.empty.setText(if (loading) R.string.per_app_loading else R.string.per_app_not_found)
        b.empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = if (convertView == null) {
                ItemAppBinding.inflate(layoutInflater, parent, false).also { it.root.tag = it }
            } else {
                convertView.tag as ItemAppBinding
            }
            val app = shown[position]
            row.name.text = app.name
            val checked = app.pkg in selected
            row.check.isActivated = checked
            row.check.imageAlpha = if (checked) 255 else 0
            row.root.contentDescription =
                app.name + "，" + getString(if (checked) R.string.per_app_checked else R.string.per_app_unchecked)
            bindIcon(row, app)
            return row.root
        }

        /** 图标后台加载；行被复用后用 tag 防止串图。 */
        private fun bindIcon(row: ItemAppBinding, app: AppItem) {
            row.icon.tag = app.pkg
            val cached = icons.get(app.pkg)
            row.icon.setImageDrawable(cached)
            if (cached != null) return
            val pm = applicationContext.packageManager
            iconLoader.execute {
                if (row.icon.tag != app.pkg) return@execute
                val icon = app.info.loadIcon(pm)
                icons.put(app.pkg, icon)
                row.icon.post { if (row.icon.tag == app.pkg) row.icon.setImageDrawable(icon) }
            }
        }
    }

    companion object {
        private const val PERMISSION_APP_LIST = "com.android.permission.GET_INSTALLED_APPS"

        fun start(context: Context) {
            context.startActivity(Intent(context, PerAppActivity::class.java))
        }
    }
}
