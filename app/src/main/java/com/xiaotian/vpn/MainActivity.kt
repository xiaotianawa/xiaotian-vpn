package com.xiaotian.vpn

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xiaotian.vpn.databinding.ActivityMainBinding
import com.xiaotian.vpn.ui.AnnouncementDialog
import com.xiaotian.vpn.ui.ConfigFragment
import com.xiaotian.vpn.ui.HomeFragment
import com.xiaotian.vpn.ui.ProfileFragment
import com.xiaotian.vpn.ui.UpdateDialog
import com.xiaotian.vpn.util.Prefs
import com.xiaotian.vpn.util.dp
import com.xiaotian.vpn.util.setPressScale
import com.xiaotian.vpn.vpn.ConfigUpdateScheduler
import com.xiaotian.vpn.vpn.NodeRepository
import com.xiaotian.vpn.vpn.VpnManager
import com.xiaotian.vpn.vpn.VpnState

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentTab = TAB_HOME

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 全面屏沉浸：内容延伸到状态栏/导航栏下面，再用 insets 手动留出空间
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        VpnManager.attach(this)
        // 优先用本地配置（立刻可用），过期了才在后台更新；第一次使用才联网下载
        NodeRepository.load()
        ConfigUpdateScheduler.ensure(this) // 后台定时更新（周期 = 设置里的更新间隔）

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, binding.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val tabBasePadding = dp(6)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.navHost.setPadding(bars.left, bars.top, bars.right, 0)
            binding.tabBar.setPadding(bars.left, tabBasePadding, bars.right, tabBasePadding + bars.bottom)
            insets
        }

        if (savedInstanceState == null) {
            val home = HomeFragment()
            val config = ConfigFragment()
            val me = ProfileFragment()
            supportFragmentManager.beginTransaction()
                .add(R.id.nav_host, home, TAG_HOME)
                .add(R.id.nav_host, config, TAG_CONFIG)
                .add(R.id.nav_host, me, TAG_ME)
                .hide(config)
                .hide(me)
                .commitNow()

            // 设置里打开了“启动后自动连接”时，冷启动直接连接
            // （VpnService.prepare 返回 null 表示已授权过；没授权就不自动弹系统对话框）
            if (Prefs.get(this).getBoolean(Prefs.AUTO_CONNECT, false) &&
                VpnManager.state == VpnState.DISCONNECTED &&
                VpnService.prepare(this) == null
            ) {
                VpnManager.connect()
            }
        } else {
            currentTab = savedInstanceState.getInt(KEY_TAB, TAB_HOME)
        }

        binding.tabHome.setPressScale(0.9f)
        binding.tabConfig.setPressScale(0.9f)
        binding.tabMe.setPressScale(0.9f)
        binding.tabHome.setOnClickListener { select(TAB_HOME, animate = true) }
        binding.tabConfig.setOnClickListener { select(TAB_CONFIG, animate = true) }
        binding.tabMe.setOnClickListener { select(TAB_ME, animate = true) }

        select(currentTab, animate = false)

        // 打开 App 后检查公告（失败 / 没有公告都静默，不影响使用）
        // 先查更新，避免两个弹窗叠在一起
        UpdateDialog.check(this, manual = false) { AnnouncementDialog.check(this) }

        askNotificationOnFirstLaunch()
    }

    /** 第一次进入 App 时申请通知权限（Android 13+ 才需要）。 */
    private fun askNotificationOnFirstLaunch() {
        if (Build.VERSION.SDK_INT < 33) return
        val prefs = Prefs.get(this)
        if (prefs.getBoolean(Prefs.NOTIF_ASKED, false)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        prefs.edit().putBoolean(Prefs.NOTIF_ASKED, true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun select(tab: Int, animate: Boolean) {
        val changed = tab != currentTab
        currentTab = tab
        binding.tabHome.isSelected = tab == TAB_HOME
        binding.tabConfig.isSelected = tab == TAB_CONFIG
        binding.tabMe.isSelected = tab == TAB_ME

        val fm = supportFragmentManager
        val home = fm.findFragmentByTag(TAG_HOME) ?: return
        val config = fm.findFragmentByTag(TAG_CONFIG) ?: return
        val me = fm.findFragmentByTag(TAG_ME) ?: return
        val show = when (tab) {
            TAB_CONFIG -> config
            TAB_ME -> me
            else -> home
        }

        if (animate && changed) {
            binding.root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        val tx = fm.beginTransaction().setReorderingAllowed(true)
        if (animate && changed) tx.setCustomAnimations(R.anim.fade_in, R.anim.fade_out)
        listOf(home, config, me).forEach { if (it === show) tx.show(it) else tx.hide(it) }
        tx.commit()
    }

    override fun onStart() {
        super.onStart()
        // App 常驻内存、很久没重新打开时，回到前台也检查一次本地配置是否过期
        NodeRepository.updateIfStale()
    }

    override fun onDestroy() {
        AnnouncementDialog.dismiss() // 避免窗口泄漏；旋转屏幕重建后会重新检查
        UpdateDialog.dismiss()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
    }

    private companion object {
        const val TAB_HOME = 0
        const val TAB_CONFIG = 1
        const val TAB_ME = 2
        const val TAG_HOME = "home"
        const val TAG_CONFIG = "config"
        const val TAG_ME = "me"
        const val KEY_TAB = "tab"
    }
}
