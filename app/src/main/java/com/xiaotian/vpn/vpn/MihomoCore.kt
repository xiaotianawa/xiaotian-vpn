package com.xiaotian.vpn.vpn

import android.content.Context
import android.os.ParcelFileDescriptor
import com.xiaotian.vpn.util.Latency
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * Mihomo（Clash.Meta）内核的薄封装。
 *
 * 内核是 mihomo-core/ 目录下的 Go 代码用 gomobile 编出来的 mihomocore.aar（见 mihomo-core/README.md）。
 * 思路参考 ClashMetaForAndroid / FlClash：内核跑在 App 进程里，直接读写 VpnService 给的 TUN 文件描述符。
 *
 * 用反射调用：
 *   - 没放 aar 时 App 照常编译、运行，点连接会提示“缺少内核”，而不是编译失败；
 *   - 只依赖 6 个静态方法：start(home, yaml, optionsJson) / stop() / totalUp() / totalDown() /
 *     measureProxyDelay(json, url, ms) / parseProxies(yaml)。
 *   这是 App 里唯一的内核；规则和线路都来自服务器的 xiaotian.yaml，不在 App 里写死。
 */
object MihomoCore {

    /** 测延迟用的地址：用 http，省掉 TLS 握手，数字更接近真实往返。 */
    const val DELAY_URL = "http://www.gstatic.com/generate_204"

    private const val LIB = "mihomocore.Mihomocore"
    private const val GEO_ASSET = "mihomo/country.mmdb"
    private const val GEO_FILE = "country.mmdb"
    private const val DELAY_TIMEOUT_MS = 8_000L

    @Volatile
    private var running = false
    private var lastUp = 0L
    private var lastDown = 0L

    /** 内核类是否可用（aar 在不在、native 库能不能加载）。 */
    val isAvailable: Boolean by lazy {
        try {
            Class.forName(LIB)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun home(context: Context) = File(context.filesDir, "mihomo")

    /** App 启动时调一次：把内置的 GeoIP 库拷到内核工作目录（只在缺失/大小不对时拷，几十毫秒）。 */
    fun prepare(context: Context) {
        try {
            ensureGeoData(context)
        } catch (_: Throwable) {
            // 拷贝失败不致命：start() 里会再试一次，真不行内核会尝试自己下载
        }
    }

    @Synchronized
    private fun ensureGeoData(context: Context): File {
        val dir = home(context).also { it.mkdirs() }
        val target = File(dir, GEO_FILE)
        val size = geoAssetSize(context)
        if (target.isFile && target.length() == size) return dir
        val tmp = File(dir, "$GEO_FILE.tmp")
        context.assets.open(GEO_ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            error("GeoIP 库写入失败")
        }
        return dir
    }

    private var geoSize = -1L

    /**
     * 内置 GeoIP 库的大小。不能用 assets.openFd()：打包时这个文件会被压缩，
     * 压缩过的资源 openFd 会报 "This file can not be opened as a file descriptor; it is probably compressed"。
     * 所以顺着读一遍数字节数（几十毫秒），每个进程只数一次。
     */
    @Synchronized
    private fun geoAssetSize(context: Context): Long {
        if (geoSize >= 0) return geoSize
        var total = 0L
        val buf = ByteArray(64 * 1024)
        context.assets.open(GEO_ASSET).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
            }
        }
        geoSize = total
        return total
    }

    private fun method(name: String, vararg types: Class<*>) =
        Class.forName(LIB).getMethod(name, *types)

    /**
     * 启动内核。
     *
     * profileYaml：服务器下发的完整 yaml，原样交给内核——节点、代理组、DNS、分流规则都以它为准，App 不改也不内置。
     * options：只放手机上才有的信息，由内核合并进配置（见 mihomo-core/profile.go 的 Options）：
     *   tunFd 隧道文件描述符、mtu、selected 选中的节点名、hosts 提前解析好的节点域名。
     */
    @Synchronized
    fun start(context: Context, profileYaml: String, options: JSONObject) {
        check(isAvailable) { "Mihomo core missing" }
        val dir = try {
            ensureGeoData(context)
        } catch (t: Throwable) {
            // 还没交给内核，fd 还在我们手里：关掉，否则系统状态栏的“钥匙”图标会一直留着
            try { ParcelFileDescriptor.adoptFd(options.getInt("tunFd")).close() } catch (_: Throwable) {}
            throw t
        }
        stop()
        try {
            method("start", String::class.java, String::class.java, String::class.java)
                .invoke(null, dir.absolutePath, profileYaml, options.toString())
        } catch (e: InvocationTargetException) {
            throw RuntimeException(e.targetException?.message ?: "内核启动失败")
        }
        lastUp = 0L // Go 侧启动时已把统计清零
        lastDown = 0L
        running = true
    }

    /**
     * 解析配置里的 proxies，返回 JSON 数组字符串（每项是一个完整的 proxy 对象，含 name）。
     * 配置不合法时抛异常，消息是内核给的原因。
     */
    fun parseProxies(profileYaml: String): String {
        check(isAvailable) { "Mihomo core missing" }
        try {
            return method("parseProxies", String::class.java).invoke(null, profileYaml) as String
        } catch (e: InvocationTargetException) {
            throw RuntimeException(e.targetException?.message ?: "配置解析失败")
        }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        try {
            method("stop").invoke(null)
        } catch (_: Throwable) {
        }
    }

    /**
     * 取出“上次查询以来”的上传/下载字节数，返回 (up, down)。
     * 内核给的是累计值，这里自己做差。
     */
    @Synchronized
    fun queryTraffic(): Pair<Long, Long> {
        if (!running) return 0L to 0L
        return try {
            val up = method("totalUp").invoke(null) as Long
            val down = method("totalDown").invoke(null) as Long
            val du = (up - lastUp).coerceAtLeast(0L)
            val dd = (down - lastDown).coerceAtLeast(0L)
            lastUp = up
            lastDown = down
            du to dd
        } catch (_: Throwable) {
            0L to 0L
        }
    }

    /**
     * 测一个节点：不需要先连接，内核临时建一个出站，访问 url 并计时（毫秒）。
     * App 自己被排除在 VPN 之外，所以连接中测也是直连节点，不会绕回隧道。
     * 失败返回 Latency.TIMEOUT / Latency.FAILED。阻塞，请在子线程调用。
     */
    fun measureDelay(proxyJson: String, url: String = DELAY_URL): Int {
        if (!isAvailable) return Latency.FAILED
        return try {
            val ms = method(
                "measureProxyDelay", String::class.java, String::class.java, Long::class.javaPrimitiveType!!
            ).invoke(null, proxyJson, url, DELAY_TIMEOUT_MS) as Long
            if (ms > 0) ms.toInt() else Latency.FAILED
        } catch (t: Throwable) {
            classify(t)
        }
    }

    /** 内核抛出的异常 → 超时 / 失败。 */
    private fun classify(t: Throwable): Int {
        val root = if (t is InvocationTargetException) t.targetException ?: t else t
        val msg = root.message.orEmpty().lowercase()
        return if ("timeout" in msg || "deadline" in msg || "timed out" in msg) Latency.TIMEOUT else Latency.FAILED
    }
}
