package com.xiaotian.vpn.vpn

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.xiaotian.vpn.util.Prefs
import java.util.concurrent.CopyOnWriteArraySet

enum class VpnState { DISCONNECTED, CONNECTING, CONNECTED }

data class Node(
    val id: String,
    val code: String,
    val name: String,
    val region: String,
    val host: String = "",
    val port: Int = 0,
    /** xiaotian.yaml 里这个节点的 proxy 对象（JSON 字符串，含 name），测延迟时直接用。 */
    val proxy: String = ""
) {
    val isAuto: Boolean get() = id == VpnManager.AUTO_ID
}

/**
 * 连接状态的唯一入口：界面只依赖这里的
 * state / currentNode / nodes / 实时流量 / connect() / disconnect() / selectNode()。
 *
 * 真正干活的是 XtVpnService（建立 TUN + Mihomo 内核）；线路列表来自 NodeRepository（后端接口）。
 * 约定：VpnService 通过 onConnected / onFailed / onStopped 回报状态，这三个方法都在主线程调用。
 */
object VpnManager {

    const val AUTO_ID = "auto"

    val AUTO = Node(AUTO_ID, "AUTO", "自动选择", "最快线路 · 自动切换")

    fun interface Listener {
        fun onVpnChanged()
    }

    var state: VpnState = VpnState.DISCONNECTED
        private set

    /** 界面展示用的线路列表：自动选择 + 后端线路。 */
    val nodes: List<Node> get() = listOf(AUTO) + NodeRepository.nodes

    /** 用户选中的线路（持久化 id；线路还没加载出来时先显示“自动选择”）。 */
    val currentNode: Node
        get() {
            if (selectedId == AUTO_ID) return AUTO
            val list = NodeRepository.nodes
            // 先按 id 找；线路 id 变了（比如机场改了名字）就按 host:port 找回原来选的那条
            return list.firstOrNull { it.id == selectedId }
                ?: selectedEndpoint?.let { ep -> list.firstOrNull { "${it.host}:${it.port}" == ep } }
                ?: AUTO
        }

    /** 实际连上的线路（选“自动选择”时是被选中的那条）。 */
    var connectedNode: Node? = null
        private set

    /** “自动选择”本次开启期间锁定的线路 id；重新开启或切换线路时清空。只在内存里，不持久化。 */
    @Volatile private var autoPickId: String? = null

    /** 这次连接需要测速选线（界面据此决定连接中的提示语）。 */
    val pickingFastest: Boolean get() = currentNode.isAuto && autoPickId == null &&
        (NodeRepository.isTestingAny() || !NodeRepository.hasResults())

    // ---- 实时数据（由服务线程每秒更新，界面每秒读取）
    @Volatile var downBps = 0L
    @Volatile var upBps = 0L
    @Volatile var totalDown = 0L
    @Volatile var totalUp = 0L

    /**
     * 当前线路的延迟（毫秒）：直接取线路列表里测好的结果，不会定时重测。
     * 0 = 还没测；-1 = 超时；-2 = 失败（见 Latency）。只有在线路弹窗点右上角刷新才会更新。
     */
    val latencyMs: Int
        get() = connectedNode?.let { NodeRepository.latencyOf(it.id) } ?: 0

    /** 当前线路正在检测。 */
    val latencyTesting: Boolean
        get() = connectedNode?.let { NodeRepository.isTesting(it.id) } ?: false

    private var connectedAtElapsed = 0L
    private var lastError: String? = null

    private lateinit var appContext: Context
    private var selectedId = AUTO_ID
    private var selectedEndpoint: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    /** 在 MainActivity.onCreate 里调用一次。 */
    fun attach(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        MihomoCore.prepare(appContext)
        NodeRepository.init(appContext)
        val prefs = Prefs.get(appContext)
        selectedId = prefs.getString(Prefs.NODE_ID, AUTO_ID) ?: AUTO_ID
        selectedEndpoint = prefs.getString(Prefs.NODE_ENDPOINT, null)
        // 线路加载完成 / 延迟刷新 → 通知界面
        NodeRepository.addListener { notifyChanged() }
    }

    fun addListener(l: Listener) {
        listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    // ---------------------------------------------------------------- 用户操作

    fun connect() {
        if (state != VpnState.DISCONNECTED) return
        autoPickId = null // 关闭后再打开：按最新测速结果重新选线
        startService(XtVpnService.ACTION_START)
    }

    fun disconnect() {
        if (state == VpnState.DISCONNECTED) return
        if (XtVpnService.running) {
            appContext.startService(Intent(appContext, XtVpnService::class.java).setAction(XtVpnService.ACTION_STOP))
        } else {
            onStopped()
        }
    }

    fun selectNode(node: Node) {
        if (node.id == selectedId) return
        selectedId = node.id
        autoPickId = null
        selectedEndpoint = if (node.isAuto) null else "${node.host}:${node.port}"
        Prefs.get(appContext).edit()
            .putString(Prefs.NODE_ID, node.id)
            .putString(Prefs.NODE_ENDPOINT, selectedEndpoint)
            .apply()
        // 已经在连接/已连接时，切换线路 = 重新连接
        if (state != VpnState.DISCONNECTED) startService(XtVpnService.ACTION_START) else notifyChanged()
    }

    /** 分应用代理改动后调用：VPN 开着就重建隧道让新名单生效，没开则下次连接时生效。 */
    fun reconnect() {
        if (state != VpnState.DISCONNECTED) startService(XtVpnService.ACTION_START)
    }

    fun connectedSeconds(): Long =
        if (state == VpnState.CONNECTED) (SystemClock.elapsedRealtime() - connectedAtElapsed) / 1000 else 0L

    /** 取走连接失败的原因（只取一次），界面用来弹提示。 */
    fun consumeError(): String? = lastError.also { lastError = null }

    // ---------------------------------------------------------------- 给 VpnService 用

    /** 本次使用的转发总量（上传 + 下载），从连接开始累计，用户关闭 VPN 后清零。 */
    val totalForwarded: Long get() = totalUp + totalDown

    /** 在服务的后台线程调用：保证线路已加载，并决定这次连哪一条。 */
    fun nodeToConnect(): Node {
        NodeRepository.ensureLoadedBlocking()
        val sel = currentNode
        if (!sel.isAuto) return sel
        // 分应用代理等改动引起的重建隧道：沿用本次已选的线路，不换线
        NodeRepository.nodes.firstOrNull { it.id == autoPickId }?.let { return it }
        val best = NodeRepository.pickFastestBlocking() ?: error("没有可用线路")
        autoPickId = best.id
        return best
    }

    fun onConnected(node: Node) {
        connectedNode = node
        state = VpnState.CONNECTED
        connectedAtElapsed = SystemClock.elapsedRealtime()
        notifyChanged()
    }

    fun onFailed(message: String) {
        lastError = message
        resetSession()
        state = VpnState.DISCONNECTED
        notifyChanged()
    }

    fun onStopped() {
        resetSession()
        state = VpnState.DISCONNECTED
        notifyChanged()
    }

    /** 每秒一次：up/down 是这一个统计周期内的字节数，dt 是周期长度（秒）。 */
    fun onTraffic(up: Long, down: Long, dt: Double) {
        upBps = (up / dt).toLong()
        downBps = (down / dt).toLong()
        totalUp += up
        totalDown += down
    }

    // ----------------------------------------------------------------

    private fun startService(action: String) {
        // 已连接状态下切换线路只是重连：保留本次转发总量，直到用户关闭 VPN 才清零
        val keepTotals = state != VpnState.DISCONNECTED
        val up = totalUp
        val down = totalDown
        resetSession()
        if (keepTotals) {
            totalUp = up
            totalDown = down
        }
        state = VpnState.CONNECTING
        notifyChanged()
        try {
            ContextCompat.startForegroundService(
                appContext, Intent(appContext, XtVpnService::class.java).setAction(action)
            )
        } catch (t: Throwable) {
            onFailed(t.message ?: "无法启动 VPN 服务")
        }
    }

    private fun resetSession() {
        connectedNode = null
        connectedAtElapsed = 0L
        downBps = 0L
        upBps = 0L
        totalDown = 0L
        totalUp = 0L
    }

    private fun notifyChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it.onVpnChanged() }
        } else {
            main.post { listeners.forEach { it.onVpnChanged() } }
        }
    }
}
