package com.xiaotian.vpn.vpn

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * 线路配置的后台定时更新。
 *
 * 用系统自带的 JobScheduler（和 WorkManager 底层是同一套，不需要额外依赖）：
 *  - 任务每 15 分钟醒来检查一次，只有距离上次更新达到设置里的“更新间隔”才真正下载；
 *  - 有网络才会触发；重启手机后系统会自动恢复任务；
 *    （周期任务刚安排好时系统通常会立刻执行一次，所以不能“一触发就更新”）
 *  - 系统为了省电可能会把触发时间往后挪，所以实际更新时间可能比设定的稍晚；
 *  - 更新成功后会发一条“代理配置已更新”的通知（见 UpdateNotifier）。
 */
class ConfigUpdateService : JobService() {

    @Volatile
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        NodeRepository.init(applicationContext)
        if (!NodeRepository.isDueForBackgroundUpdate()) return false // 没到时间：不下载、不发通知
        worker = Thread {
            val result = NodeRepository.updateInBackground()
            // 成功：发“代理配置已更新”通知，然后等下个周期；失败：让系统稍后按退避策略重试（不打扰用户）
            if (result != null) UpdateNotifier.notifyUpdated(applicationContext, result)
            jobFinished(params, result == null)
        }.also { it.start() }
        return true // 还有后台线程在干活
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // 系统要求停止（网络断了等）：下次条件满足时重新跑
        return true
    }
}

object ConfigUpdateScheduler {

    private const val JOB_ID = 1001

    /** 检查周期：系统允许的最小值。是否真正更新由 isDueForBackgroundUpdate() 决定。 */
    private val CHECK_MS = JobInfo.getMinPeriodMillis()

    /** App 启动时调用：任务不存在，或者还是旧版本的周期，才重新安排。 */
    fun ensure(context: Context) {
        val js = context.getSystemService(JobScheduler::class.java) ?: return
        val pending = js.getPendingJob(JOB_ID)
        if (pending != null && pending.isPeriodic && pending.intervalMillis == CHECK_MS) return
        schedule(context)
    }

    /** 安排（或覆盖）后台检查任务；修改更新间隔后调用，会尽快按新间隔检查一次。 */
    fun schedule(context: Context) {
        val js = context.getSystemService(JobScheduler::class.java) ?: return
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, ConfigUpdateService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(CHECK_MS, JobInfo.getMinFlexMillis())
            .setPersisted(true)
            .build()
        try {
            js.schedule(info)
        } catch (_: Exception) {
            // 安排失败不影响使用：回到前台时仍会检查是否过期
        }
    }
}
