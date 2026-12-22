package com.xiaotian.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.xiaotian.vpn.MainActivity
import com.xiaotian.vpn.R
import com.xiaotian.vpn.util.Format
import com.xiaotian.vpn.util.PerApp
import com.xiaotian.vpn.util.PerAppMode
import com.xiaotian.vpn.util.RoutingMode
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 真正的 VPN 服务：建立 TUN → 交给 Mihomo 内核 → 每秒统计流量并刷新通知栏。
 *
 * 思路参考 ClashMetaForAndroid / FlClash：VpnService 负责拿到 TUN 文件描述符，内核直接读写它；
 * App 自身始终不进 VPN（见 applyPerApp），这样内核连节点服务器的 socket
 * 不会又被路由回 TUN，形成死循环。
 *
 * 只有这个类和 VpnManager 打交道；界面只看 VpnManager。
 */
class XtVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.xiaotian.vpn.action.START"
        const val ACTION_STOP = "com.xiaotian.vpn.action.STOP"
        const val MTU = 1500

        private const val CHANNEL_ID = "vpn_status"
        private const val NOTIF_ID = 1

        @Volatile
        var running = false
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val probe = Executors.newSingleThreadExecutor()

    private var ticker: ScheduledExecutorService? = null
    /** 每次“连接/断开”请求递增；后台任务发现自己过期就放弃。只在主线程递增。 */
    @Volatile
    private var generation = 0

    @Volatile
    private var node: Node? = null

    @Volatile
    private var connectedWall = 0L

    @Volatile
    private var lastTick = 0L

    @Volatile
    private var probing = false
    private var tickCount = 0

    // ------------------------------------------------------------ 生命周期

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            requestStop()
            return START_NOT_STICKY
        }
        // startForegroundService 之后必须马上 startForeground，否则会 ANR/崩溃
        startAsForeground(buildNotification(getString(R.string.notif_connecting), "", "", false))
        val gen = ++generation
        worker.execute { connectFlow(gen) }
        return START_NOT_STICKY
    }

    /** 用户在系统里关掉了这个 VPN，或被别的 VPN 顶掉。 */
    override fun onRevoke() {
        requestStop()
    }

    override fun onDestroy() {
        running = false
        generation++
        teardown()
        worker.shutdown()
        probe.shutdown()
        if (VpnManager.state != VpnState.DISCONNECTED) VpnManager.onStopped()
        super.onDestroy()
    }

    // ------------------------------------------------------------ 连接 / 断开

    private fun connectFlow(gen: Int) {
        try {
            teardown() // 切换线路 = 先拆掉旧的

            if (!MihomoCore.isAvailable) error(getString(R.string.err_core_missing))

            val target = VpnManager.nodeToConnect() // 没有线路就先拉；“自动选择”在这里测速选最快
            if (gen != generation) return
            node = target
            updateNotification(getString(R.string.notif_connecting), target.name, "")

            val hostIps = resolveNodeHost(target) // 在 VPN 之外解析节点域名

            val pfd = Builder()
                .setSession(getString(R.string.app_name))
                .setMtu(MTU)
                .addAddress("198.18.0.1", 30) // 必须和 mihomo-core/profile.go 的 fakeIPRange 首地址一致
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")
                .applyPerApp()
                .establish() ?: error(getString(R.string.err_vpn_denied))
            // detachFd：文件描述符从此归内核所有、由内核在 stop() 时关闭。
            // 如果 Java 这边也留着 ParcelFileDescriptor，两边各关一次会触发 fdsan 直接崩溃（CMFA 也是这么做的）。
            val tunFd = pfd.detachFd()
            try {
                // 服务器的 yaml 原样交给内核；这里只补手机上才有的信息（隧道、选中的节点、节点域名的 IP）
                val options = JSONObject()
                    .put("tunFd", tunFd)
                    .put("mtu", MTU)
                    .put("selected", target.id)
                    .put("hosts", JSONObject(hostIps))
                val yaml = NodeRepository.profileYaml
                val profile = if (RoutingMode.isGlobal(this)) RoutingMode.toGlobal(yaml, target.id) else yaml
                MihomoCore.start(applicationContext, profile, options)
            } catch (t: Throwable) {
                // 失败时描述符由内核（Go 的 Start）或 MihomoCore.start 负责关闭，这里不能再关：
                // 同一个 fd 关两次会触发 fdsan 直接闪退。
                throw t
            }

            if (gen != generation) {
                teardown()
                return
            }
            connectedWall = System.currentTimeMillis()
            lastTick = SystemClock.elapsedRealtime()
            tickCount = 0
            startTicker(gen)
            main.post { if (gen == generation) VpnManager.onConnected(target) }
        } catch (t: Throwable) {
            teardown()
            if (gen == generation) {
                main.post { fail(t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    /**
     * 按“分应用代理”设置决定哪些应用走 VPN（系统不允许同时使用允许名单和排除名单）。
     * 任何模式下 App 自身都不能进 VPN，否则内核连节点的流量会绕回隧道：
     * “仅允许”模式靠不把自己加进允许名单，另外两种模式靠显式排除。
     */
    private fun VpnService.Builder.applyPerApp(): VpnService.Builder {
        val mode = PerApp.mode(this@XtVpnService)
        val apps = PerApp.selected(this@XtVpnService) - packageName
        if (mode == PerAppMode.ONLY_SELECTED) {
            var added = 0
            for (pkg in apps) {
                try {
                    addAllowedApplication(pkg)
                    added++
                } catch (_: PackageManager.NameNotFoundException) {
                    // 应用已卸载
                }
            }
            // 允许名单为空时系统会让所有应用（包括自己）走 VPN，必须拦下
            if (added == 0) error(getString(R.string.err_per_app_empty))
        } else {
            addDisallowedApplication(packageName)
            if (mode == PerAppMode.EXCEPT_SELECTED) {
                for (pkg in apps) {
                    try {
                        addDisallowedApplication(pkg)
                    } catch (_: PackageManager.NameNotFoundException) {
                        // 应用已卸载
                    }
                }
            }
        }
        return this
    }

    private fun requestStop() {
        generation++
        worker.execute {
            teardown()
            main.post {
                VpnManager.onStopped()
                finishService()
            }
        }
    }

    private fun fail(message: String) {
        VpnManager.onFailed(message)
        finishService()
    }

    private fun finishService() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Synchronized
    private fun teardown() {
        ticker?.shutdownNow()
        ticker = null
        MihomoCore.stop() // 内核停止时会关闭 TUN 描述符，VPN 随之断开
    }

    private fun resolveNodeHost(n: Node): Map<String, String> {
        val host = n.host
        if (host.contains(':') || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)) return emptyMap()
        val all = InetAddress.getAllByName(host)
        val pick = all.firstOrNull { it is Inet4Address } ?: all.first()
        return mapOf(host to (pick.hostAddress ?: return emptyMap()))
    }

    // ------------------------------------------------------------ 每秒统计

    @Synchronized
    private fun startTicker(gen: Int) {
        ticker?.shutdownNow()
        val ex = Executors.newSingleThreadScheduledExecutor()
        ticker = ex
        ex.scheduleWithFixedDelay({ tick(gen) }, 1, 1, TimeUnit.SECONDS)
    }

    private fun tick(gen: Int) {
        if (gen != generation) return
        try {
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastTick).coerceAtLeast(1L) / 1000.0
            lastTick = now

            val (up, down) = MihomoCore.queryTraffic()
            VpnManager.onTraffic(up, down, dt)

            if (tickCount++ == 0) probeLatencyOnce()
            publishStats()
        } catch (_: Throwable) {
        }
    }

    /**
     * 连上后只做一次：线路列表里已经有这条线路的延迟（或正在测）就直接复用，不再重测；
     * 只有没有可用结果时，才经过真实隧道测一次并写回缓存。之后不会定时重测。
     */
    private fun probeLatencyOnce() {
        val n = node ?: return
        val cached = NodeRepository.latencyOf(n.id)
        if ((cached != null && cached > 0) || NodeRepository.isTesting(n.id)) return
        if (probing) return
        probing = true
        probe.execute {
            try {
                NodeRepository.setLatency(n.id, MihomoCore.measureDelay(n.proxy))
            } finally {
                probing = false
            }
        }
    }

    // ------------------------------------------------------------ 通知栏

    private fun publishStats() {
        val speed = "↓ ${Format.speed(VpnManager.downBps)}    ↑ ${Format.speed(VpnManager.upBps)}"
        val big = getString(R.string.notif_line, node?.name ?: "") + "\n" +
            speed + "\n" +
            getString(
                R.string.notif_total,
                Format.bytes(VpnManager.totalDown),
                Format.bytes(VpnManager.totalUp)
            )
        updateNotification(getString(R.string.notif_connected), speed, big)
    }

    private fun updateNotification(title: String, text: String, big: String) {
        val n = buildNotification(title, text, big, VpnManager.state == VpnState.CONNECTED)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
    }

    private fun buildNotification(title: String, text: String, big: String, chronometer: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, XtVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_power)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (big.isEmpty()) text else big))
            .setContentIntent(open)
            .addAction(0, getString(R.string.notif_disconnect), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (chronometer && connectedWall > 0L) {
            b.setShowWhen(true).setWhen(connectedWall).setUsesChronometer(true)
        } else {
            b.setShowWhen(false)
        }
        return b.build()
    }

    private fun startAsForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val ch = NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }
}
