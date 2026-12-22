package com.xiaotian.vpn.ui

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.DialogAnnouncementBinding
import com.xiaotian.vpn.net.Announcement
import com.xiaotian.vpn.util.Prefs
import com.xiaotian.vpn.util.dp
import com.xiaotian.vpn.util.setPressScale

/**
 * 打开 App 后的公告弹窗。
 *
 *  - 数据来自服务端（Announcement.fetch），样式是原生的；
 *  - 默认每次打开 App 都弹；服务端写 showOnce=true 才变成“同一条（按 id）关掉后不再弹”；
 *  - 可关闭的公告（默认）：点“知道了”/ 点外面 / 返回键都能关；
 *  - 不可关闭的公告（closable=false）：没有按钮，点外面和返回键都无效，一直显示，
 *    直到服务端把它关掉（enabled=false 或过了 endAt）；
 *  - 公告里的链接用系统默认浏览器打开。
 */
object AnnouncementDialog {

    private var dialog: Dialog? = null

    /** 在子线程拉取公告，有公告再回主线程弹出。拉取失败 / 没有公告都静默。 */
    fun check(activity: AppCompatActivity) {
        Thread {
            val a = Announcement.fetch() ?: return@Thread
            activity.runOnUiThread { show(activity, a) }
        }.start()
    }

    /** Activity 销毁时调用：关掉弹窗但不算“已读”。 */
    fun dismiss() {
        dialog?.let {
            it.setOnDismissListener(null)
            if (it.isShowing) it.dismiss()
        }
        dialog = null
    }

    private fun show(activity: AppCompatActivity, a: Announcement) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (dialog?.isShowing == true) return

        val prefs = Prefs.get(activity)
        if (a.closable && a.showOnce && prefs.getString(Prefs.ANNOUNCEMENT_READ_ID, null) == a.id) return

        val b = DialogAnnouncementBinding.inflate(LayoutInflater.from(activity))
        b.title.text = a.title
        b.title.visibility = if (a.title.isEmpty()) View.GONE else View.VISIBLE
        AnnouncementContent.render(b.content, a.content) { openInBrowser(activity, it) }

        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(b.root)
        d.setCancelable(a.closable)
        d.setCanceledOnTouchOutside(a.closable)

        if (a.closable) {
            b.ok.text = a.button.ifEmpty { activity.getString(R.string.announcement_ok) }
            b.ok.setPressScale(0.97f)
            b.ok.setOnClickListener { d.dismiss() }
        } else {
            b.ok.visibility = View.GONE
        }

        d.setOnDismissListener {
            dialog = null
            // 只有“只弹一次”的公告，且是用户自己关掉的，才记为已读
            if (a.closable && a.showOnce) prefs.edit().putString(Prefs.ANNOUNCEMENT_READ_ID, a.id).apply()
        }

        dialog = d
        d.show()
        d.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val width = minOf(activity.resources.displayMetrics.widthPixels - activity.dp(48), activity.dp(420))
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    /** 用系统默认浏览器打开链接（只放行 http / https，渲染时已经过滤过一次）。 */
    fun openInBrowser(context: Context, url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}
