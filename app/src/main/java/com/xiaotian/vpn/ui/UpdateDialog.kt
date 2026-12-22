package com.xiaotian.vpn.ui

import android.app.Dialog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.PackageInfoCompat
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.DialogAnnouncementBinding
import com.xiaotian.vpn.net.Api
import com.xiaotian.vpn.net.AppUpdate
import com.xiaotian.vpn.util.Links
import com.xiaotian.vpn.util.Prefs
import com.xiaotian.vpn.util.dp
import com.xiaotian.vpn.util.setPressScale

/** 更新公告弹窗，样式复用公告弹窗。 */
object UpdateDialog {

    private const val CACHE_KEY = "forced_update_json"
    private var dialog: Dialog? = null
    private var checking = false

    /**
     * manual=true：设置页点击，会提示结果。
     * manual=false：启动时静默检查；没弹窗或用户关掉弹窗后回调 onDone（用来接着弹公告）。
     */
    fun check(activity: AppCompatActivity, manual: Boolean, onDone: () -> Unit = {}) {
        if (manual) {
            if (checking) return
            checking = true
            toast(activity, R.string.update_checking)
        }
        val app = activity.applicationContext
        Thread {
            val prefs = Prefs.get(app)
            val current = PackageInfoCompat.getLongVersionCode(
                app.packageManager.getPackageInfo(app.packageName, 0)
            )
            val fetched = try {
                val json = Api.getText(Api.UPDATE_URL, noCache = true, accept = "application/json")
                AppUpdate.parse(json).also {
                    // 记住强制更新，避免断网重开就绕过
                    prefs.edit().putString(CACHE_KEY, if (it.isForced(current)) json else null).apply()
                }
            } catch (_: Exception) {
                null
            }
            val info = fetched ?: prefs.getString(CACHE_KEY, null)
                ?.let { AppUpdate.parse(it) }
                ?.takeIf { it.isForced(current) }

            activity.runOnUiThread {
                if (manual) checking = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                when {
                    info != null && info.hasUpdate(current) -> show(activity, info, current, onDone)
                    else -> {
                        if (manual) toast(activity, if (info == null) R.string.update_failed else R.string.update_latest)
                        onDone()
                    }
                }
            }
        }.start()
    }

    fun dismiss() {
        dialog?.let {
            it.setOnDismissListener(null)
            it.dismiss()
        }
        dialog = null
    }

    private fun show(activity: AppCompatActivity, u: AppUpdate, current: Long, onDone: () -> Unit) {
        if (dialog?.isShowing == true) return
        val forced = u.isForced(current)
        val url = u.url.takeIf { AnnouncementContent.isWebUrl(it) } ?: Links.OFFICIAL

        val b = DialogAnnouncementBinding.inflate(LayoutInflater.from(activity))
        val title = u.title.ifEmpty { activity.getString(R.string.update_title) }
        b.title.text = "$title ${u.versionName}".trim()
        AnnouncementContent.render(b.content, u.content) { AnnouncementDialog.openInBrowser(activity, it) }

        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(b.root)
        d.setCancelable(!forced)
        d.setCanceledOnTouchOutside(!forced)

        b.ok.setText(R.string.update_now)
        b.ok.setPressScale(0.97f)
        b.ok.setOnClickListener {
            AnnouncementDialog.openInBrowser(activity, url)
            if (!forced) d.dismiss() // 强制更新时弹窗保留
        }
        if (!forced) {
            b.later.visibility = View.VISIBLE
            b.later.setOnClickListener { d.dismiss() }
        }
        d.setOnDismissListener {
            dialog = null
            onDone()
        }

        dialog = d
        d.show()
        d.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val width = minOf(activity.resources.displayMetrics.widthPixels - activity.dp(48), activity.dp(420))
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun toast(activity: AppCompatActivity, res: Int) =
        Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
}
