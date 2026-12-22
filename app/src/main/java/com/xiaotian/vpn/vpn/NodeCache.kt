package com.xiaotian.vpn.vpn

import android.content.Context
import android.util.AtomicFile
import java.io.File

/**
 * 服务器下发的 xiaotian.yaml 的本地副本。
 *
 *  - 放在 noBackupFilesDir：应用私有目录，其他 App 读不到，并且不会被系统云备份 / 换机迁移带走；
 *  - 用 AtomicFile 写入：先写临时文件再替换，写到一半被杀进程也不会留下半截坏文件；
 *  - 存的是 yaml 原文，线路列表每次由内核从它解析出来，所以规则 / 节点永远以服务器的文件为准。
 */
object NodeCache {

    private const val FILE = "profile.yaml"
    private const val LEGACY_FILE = "nodes_cache.json" // 旧版本缓存的是后端转换出来的 JSON，已经不用

    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, FILE))

    fun save(ctx: Context, yaml: String) {
        val f = file(ctx)
        val out = f.startWrite()
        try {
            out.write(yaml.toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
        try { File(ctx.noBackupFilesDir, LEGACY_FILE).delete() } catch (_: Exception) {}
    }

    /** 读本地副本：返回 (yaml 原文, 保存时间)；没有或读不出来返回 null。 */
    fun load(ctx: Context): Pair<String, Long>? {
        val f = file(ctx)
        val raw = try {
            f.readFully()
        } catch (e: Exception) {
            return null
        }
        val text = String(raw, Charsets.UTF_8)
        if (text.isBlank()) return null
        return text to f.baseFile.lastModified()
    }
}
