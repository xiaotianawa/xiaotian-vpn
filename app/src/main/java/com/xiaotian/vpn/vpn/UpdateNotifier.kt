package com.xiaotian.vpn.vpn

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xiaotian.vpn.MainActivity
import com.xiaotian.vpn.R

/**
 * 后台自动更新线路配置成功后，在状态栏发一条“代理配置已更新”的通知。
 *
 * 和 VPN 连接时那条常驻通知（vpn_status 渠道，静音、不可划掉）分开：
 * 这条是一次性的，点一下进 App，也可以划掉。
 */
object UpdateNotifier {

    private const val CHANNEL_ID = "config_update"
    private const val NOTIF_ID = 2

    fun notifyUpdated(context: Context, result: NodeRepository.UpdateResult) {
        val app = context.applicationContext
        // Android 13+ 没授权通知就不发（连接时会请求这个权限）；用户在系统里关了通知也不发
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        createChannel(app, nm)

        val text = when {
            !result.changed -> app.getString(R.string.notif_update_same, result.total)
            else -> app.getString(R.string.notif_update_changed, result.added, result.removed, result.total)
        }
        val open = PendingIntent.getActivity(
            app, 2,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle(app.getString(R.string.notif_update_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            nm.notify(NOTIF_ID, n) // 固定 id：连续多次更新只保留最新一条，不会堆一排
        } catch (_: SecurityException) {
        }
    }

    private fun createChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < 26) return
        val ch = NotificationChannel(
            CHANNEL_ID, context.getString(R.string.notif_update_channel), NotificationManager.IMPORTANCE_DEFAULT
        )
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }
}
