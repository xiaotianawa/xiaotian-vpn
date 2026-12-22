package com.xiaotian.vpn.vpn

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.xiaotian.vpn.net.Api
import com.xiaotian.vpn.util.Prefs
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 线路列表：来自服务器的 xiaotian.yaml（Api.CONFIG_URL）。内存缓存 + 本地文件缓存（见 NodeCache）。
 *
 * 启动时优先读本地文件，立刻可用（不用等网络）；本地配置超过“自动更新间隔”才在后台静默更新，
 * 更新失败就继续用本地的。第一次使用（本地没有文件）才必须联网下载。
 * 后台定时更新由 ConfigUpdateService 触发，手动更新走 refresh()。
 */
object NodeRepository {

    enum class Status { IDLE, LOADING, READY, ERROR }

    fun interface Listener {
        fun onNodesChanged()
    }

    @Volatile
    var status: Status = Status.IDLE
        private set

    @Volatile
    var nodes: List<Node> = emptyList()
        private set

    /** 服务器下发的 xiaotian.yaml 原文（连接时整份交给内核）。nodes 不为空时它一定有值。 */
    @Volatile
    var profileYaml: String = ""
        private set

    /** 用户点“刷新”后正在强制刷新（界面据此让刷新图标转圈，列表保持显示）。 */
    @Volatile
    var refreshing: Boolean = false
        private set

    /** 本地配置上次成功更新的时间（毫秒）；0 = 还没有。 */
    @Volatile
    var updatedAt: Long = 0L
        private set

    /** 最近一次手动刷新是否失败（界面据此提示“继续使用本地配置”）。 */
    @Volatile
    var lastRefreshFailed: Boolean = false
        private set

    private lateinit var app: Context
    private val fetchLock = Any()
    private val updating = AtomicBoolean(false)

    /** 延迟（毫秒）。没有这个 key = 还没测；-1 = 超时；-2 = 失败（见 Latency）。 */
    private val latency = ConcurrentHashMap<String, Int>()

    private val testing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val main = Handler(Looper.getMainLooper())
    private val loadPool = Executors.newSingleThreadExecutor()
    // 每次测速要临时起一个内核实例，并发不要太高
    private val pingPool = Executors.newFixedThreadPool(4)
    private val pickPool = Executors.newFixedThreadPool(4)
    private val notifyPending = AtomicBoolean(false)

    /** 任何入口（Activity / 后台任务 / VpnManager）用之前调用一次，可重复调用。 */
    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        updatedAt = Prefs.get(app).getLong(Prefs.NODES_UPDATED_AT, 0L)
    }

    fun intervalMillis(): Long = Prefs.updateIntervalMin(app) * 60_000L

    /** 下次该更新的时间点（毫秒）；还没有本地配置时返回 0。 */
    fun nextUpdateAt(): Long = if (updatedAt == 0L) 0L else updatedAt + intervalMillis()

    /** 本地配置已经超过更新间隔（或系统时间被往回调过）。 */
    fun isStale(): Boolean {
        val now = System.currentTimeMillis()
        return updatedAt == 0L || now < updatedAt || now - updatedAt >= intervalMillis()
    }

    /**
     * 后台任务是否该更新了。还没有本地配置时不算（首次下载由打开 App 时完成，不需要通知）。
     * 留 1 分钟余量，避免只差几秒就要再等一个检查周期。
     */
    fun isDueForBackgroundUpdate(): Boolean {
        if (updatedAt == 0L) return false
        val now = System.currentTimeMillis()
        return now < updatedAt || now - updatedAt >= intervalMillis() - 60_000L
    }

    fun addListener(l: Listener) {
        listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun latencyOf(id: String): Int? = latency[id]

    /** 这条线路正在检测（排队中或测速中）。界面据此显示“检测中”。 */
    fun isTesting(id: String): Boolean = id in testing

    /** 把连接后用真实隧道测到的结果写回缓存。 */
    fun setLatency(id: String, ms: Int) {
        latency[id] = ms
        notifyChanged()
    }

    /**
     * 异步加载（已加载或正在加载时直接返回）。force = 失败后点“重试”。
     * 有本地配置：马上 READY，过期了再后台静默更新；没有本地配置：联网下载（首次使用）。
     */
    fun load(force: Boolean = false) {
        if (status == Status.LOADING) return
        if (status == Status.READY && !force) return

        if (!force && nodes.isEmpty() && loadFromCache()) {
            notifyChanged()
            updating.set(true)
            loadPool.execute {
                try {
                    probeAll()
                    if (isStale() && updateQuietly()) probeAll(onlyMissing = true)
                } finally {
                    updating.set(false)
                }
            }
            return
        }

        status = Status.LOADING
        notifyChanged()
        loadPool.execute {
            try {
                fetchAndStore()
                probeAll()
            } catch (e: Exception) {
                status = Status.ERROR
                notifyChanged()
            }
        }
    }

    /** 回到前台 / 定时检查：本地配置过期了就在后台静默更新一次。 */
    fun updateIfStale() {
        if (!::app.isInitialized || nodes.isEmpty()) return
        if (status == Status.LOADING || refreshing || !isStale()) return
        if (!updating.compareAndSet(false, true)) return
        loadPool.execute {
            try {
                if (updateQuietly()) probeAll(onlyMissing = true)
            } finally {
                updating.set(false)
            }
        }
    }

    /** 一次后台更新的结果：更新后一共几条线路，比更新前新增 / 移除了几条。 */
    class UpdateResult(val total: Int, val added: Int, val removed: Int) {
        val changed: Boolean get() = added > 0 || removed > 0
    }

    /**
     * 给后台任务用：同步更新本地配置，只拉取和保存，不测速。在子线程调用。
     * 成功返回更新结果（用来发“配置已更新”通知），失败返回 null。
     */
    fun updateInBackground(): UpdateResult? {
        // 后台任务可能是冷启动拉起来的，内存里还没有线路：先读本地缓存，才能比较出“变了什么”
        if (nodes.isEmpty()) loadFromCache()
        val before = nodes.mapTo(HashSet()) { it.id }
        if (!updateQuietly()) return null
        val after = nodes.mapTo(HashSet()) { it.id }
        return UpdateResult(
            total = after.size,
            added = after.count { it !in before },
            removed = before.count { it !in after }
        )
    }

    /**
     * 手动强制刷新：不使用任何缓存，重新下载一次 yaml，然后重测所有线路延迟。
     * 刷新失败时保留旧线路，只重测延迟。
     */
    fun refresh() {
        if (status == Status.LOADING || refreshing) return
        refreshing = true
        notifyChanged()
        loadPool.execute {
            lastRefreshFailed = false
            try {
                fetchAndStore(forceFresh = true)
            } catch (e: Exception) {
                lastRefreshFailed = true
                if (nodes.isEmpty()) status = Status.ERROR
            }
            if (nodes.isNotEmpty()) {
                latency.clear()
                probeAll()
            }
            refreshing = false
            notifyChanged()
        }
    }

    /** 有线路正在检测延迟（排队中或测速中）。 */
    fun isTestingAny(): Boolean = testing.isNotEmpty()

    /**
     * 只重测延迟：不下载、不更新配置，直接用现有线路重新测一遍。
     * 配置更新走 refresh()（配置页的手动更新）。可在主线程调用，测速在线程池里跑。
     */
    fun retest() {
        if (status == Status.LOADING || refreshing || nodes.isEmpty()) return
        latency.clear()
        probeAll() // 已经在检测中的线路不会重复排队
    }

    /** 连接时用：没有线路就同步拉一次。在子线程调用。 */
    fun ensureLoadedBlocking() {
        if (nodes.isNotEmpty()) return
        if (loadFromCache()) {
            notifyChanged()
            return
        }
        fetchAndStore()
    }

    /** 用 generate_204 测一个节点，结果写进缓存。 */
    private fun measure(n: Node): Int {
        testing.add(n.id)
        try {
            val ms = MihomoCore.measureDelay(n.proxy)
            latency[n.id] = ms
            return ms
        } finally {
            testing.remove(n.id)
        }
    }

    /** 列表里已经有测通的线路，自动选择可以直接用。 */
    fun hasResults(): Boolean = nodes.any { (latency[it.id] ?: 0) > 0 }

    /**
     * “自动选择”：直接复用已有的测速结果（进入 App、手动重测时测的），不重新测。
     * 正好还在测，就等这一轮测完（最多约 8 秒）；完全没有可用结果时才现测。在子线程调用。
     */
    fun pickFastestBlocking(): Node? {
        val list = nodes.take(40)
        if (list.isEmpty()) return null
        fun best(): Node? = list.filter { (latency[it.id] ?: 0) > 0 }.minByOrNull { latency[it.id]!! }

        // 刚打开 App 就点连接：避免只在先测完的几条里挑
        val deadline = System.currentTimeMillis() + 8_000L
        try {
            while (list.any { it.id in testing } && System.currentTimeMillis() < deadline) Thread.sleep(100)
        } catch (_: InterruptedException) {
        }
        best()?.let { return it }

        val tasks = list.map { n -> Callable { measure(n) } }
        try {
            pickPool.invokeAll(tasks, 8, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
        notifyChanged()
        return best() ?: list.first()
    }

    // ------------------------------------------------------------------

    private fun loadFromCache(): Boolean {
        val cached = NodeCache.load(app) ?: return false
        // 本地副本解析不出线路（文件坏了 / 内核没装好）：当作没有本地配置，回退到联网获取
        val list = try {
            ConfigProfile.parse(cached.first)
        } catch (e: Exception) {
            return false
        }
        if (list.isEmpty()) return false
        profileYaml = cached.first
        nodes = list
        if (cached.second > 0L) updatedAt = cached.second
        status = Status.READY
        return true
    }

    private fun updateQuietly(forceFresh: Boolean = false): Boolean = try {
        fetchAndStore(forceFresh)
        true
    } catch (e: Exception) {
        false
    }

    private fun fetchAndStore(forceFresh: Boolean = false) {
        synchronized(fetchLock) {
            val yaml = Api.getText(Api.CONFIG_URL, noCache = forceFresh)
            val list = ConfigProfile.parse(yaml) // 解析不了（不是合法配置）会抛异常，旧的线路保持不变
            if (list.isEmpty()) throw Api.ApiException("empty")

            // 先落盘再换内存：写盘失败不影响本次使用，只是下次启动还要联网
            val now = System.currentTimeMillis()
            try {
                NodeCache.save(app, yaml)
                Prefs.get(app).edit().putLong(Prefs.NODES_UPDATED_AT, now).apply()
                updatedAt = now
            } catch (_: Exception) {
            }

            // 线路没了就把它的延迟也清掉；还在的保留，不用重测
            val ids = list.mapTo(HashSet()) { it.id }
            latency.keys.retainAll(ids)

            profileYaml = yaml // 先放配置再放线路：别的线程看到线路时，配置一定已经就位
            nodes = list
            status = Status.READY
            notifyChanged()
        }
    }

    /**
     * 测所有线路。先把没在测的线路全部标成“检测中”（排队的也算），
     * 每测完一条就通知界面把“检测中”换成延迟。已经在测的线路不会重复排队。
     */
    private fun probeAll(onlyMissing: Boolean = false) {
        val todo = nodes.filter { (!onlyMissing || !latency.containsKey(it.id)) && testing.add(it.id) }
        if (todo.isEmpty()) return
        notifyChanged()
        for (n in todo) {
            pingPool.execute {
                measure(n)
                notifyChanged()
            }
        }
    }

    /** 合并通知：一批延迟结果回来，只刷新一次界面。 */
    private fun notifyChanged() {
        if (!notifyPending.compareAndSet(false, true)) return
        main.postDelayed({
            notifyPending.set(false)
            listeners.forEach { it.onNodesChanged() }
        }, 120L)
    }
}
