package com.xiaotian.vpn.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.widget.Toast
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.ItemShareBinding
import com.xiaotian.vpn.databinding.SheetShareBinding

/**
 * “分享给好友”弹窗：微信 / QQ / X(推特) / 复制链接 / 更多。
 *
 * 做法（参考 GitHub 上 xyzlf/ShareSDK 里 ShareBySystem、ShareByQQ 无 SDK 兜底的写法）：
 * 不接各平台 SDK（太麻烦啦），
 * 直接用系统的 ACTION_SEND + setPackage 直接把文字链接交给对应 App：
 *  - 微信 / QQ：直接打开“选择好友”页面，发送的是文字 + 链接；
 *  - X：先试 X App 的发帖页；没装 App 就打开 x.com/intent/tweet（官方 Web Intent，装了 App 会自动跳进 App）；
 *  - 复制链接 / 更多（系统分享面板，微博、Telegram、短信等都在里面）。
 */
object ShareSheet {

    /** 下载页地址：改成你自己的官网 / 下载链接。 */
    const val SHARE_URL = "https://example.com"

    private const val PKG_WECHAT = "com.tencent.mm"
    private const val PKG_QQ = "com.tencent.mobileqq"
    private const val PKG_X = "com.twitter.android"

    private class Channel(
        val glyph: String,
        @StringRes val label: Int,
        val color: Int,
        /** 官方 Logo；不为 0 时显示图标（白色圆底），否则显示 glyph 文字 + 彩色圆底。 */
        @DrawableRes val icon: Int = 0,
        val action: (Context, String) -> Unit
    )

    fun show(context: Context) {
        val text = context.getString(R.string.share_text, SHARE_URL)
        val dialog = BottomSheetDialog(context)
        val sb = SheetShareBinding.inflate(LayoutInflater.from(context))

        val channels = listOf(
            Channel("微", R.string.share_wechat, Color.parseColor("#07C160"), R.drawable.ic_share_wx) { c, t -> sendTo(c, PKG_WECHAT, t, R.string.share_not_installed_wechat) },
            Channel("Q", R.string.share_qq, Color.parseColor("#12B7F5"), R.drawable.ic_share_qq) { c, t -> sendTo(c, PKG_QQ, t, R.string.share_not_installed_qq) },
            Channel("X", R.string.share_x, Color.parseColor("#000000"), R.drawable.ic_share_x) { c, t -> sendToX(c, t) },
            Channel("链", R.string.share_copy, Color.parseColor("#8E8E93")) { c, t -> copy(c, t) },
            Channel("···", R.string.share_more, Color.parseColor("#12ADA5")) { c, t -> systemChooser(c, t) }
        )

        channels.forEach { ch ->
            val item = ItemShareBinding.inflate(LayoutInflater.from(context), sb.channels, false)
            item.label.setText(ch.label)
            if (ch.icon != 0) {
                // 官方 Logo 自带配色（QQ 企鹅、X 都有黑色部分），统一垫白色圆底，深色模式下也看得清
                item.glyph.visibility = View.GONE
                item.icon.visibility = View.VISIBLE
                item.icon.setImageResource(ch.icon)
                item.circle.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            } else {
                item.glyph.text = ch.glyph
                item.circle.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ch.color)
                }
            }
            item.root.setOnClickListener {
                dialog.dismiss()
                ch.action(context, text)
            }
            sb.channels.addView(item.root)
        }

        dialog.setContentView(sb.root)
        dialog.show()
    }

    private fun textIntent(text: String) = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }

    /** 直接交给指定 App；没装（或被系统拦了）就提示。 */
    private fun sendTo(context: Context, pkg: String, text: String, @StringRes notInstalled: Int) {
        try {
            context.startActivity(textIntent(text).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, notInstalled, Toast.LENGTH_SHORT).show()
        }
    }

    /** X：App 发帖页 → 失败则走官方 Web Intent（浏览器 / 自动跳进 App）。 */
    private fun sendToX(context: Context, text: String) {
        try {
            context.startActivity(textIntent(text).setPackage(PKG_X).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        }
        val uri = Uri.parse("https://x.com/intent/tweet").buildUpon()
            .appendQueryParameter("text", context.getString(R.string.share_text_short))
            .appendQueryParameter("url", SHARE_URL)
            .build()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copy(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("share", text))
        Toast.makeText(context, R.string.share_copied, Toast.LENGTH_SHORT).show()
    }

    private fun systemChooser(context: Context, text: String) {
        try {
            context.startActivity(
                Intent.createChooser(textIntent(text), context.getString(R.string.share_title))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
