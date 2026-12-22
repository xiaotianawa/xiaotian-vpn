package com.xiaotian.vpn.ui

import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.xiaotian.vpn.R
import com.xiaotian.vpn.util.ImageLoader
import com.xiaotian.vpn.util.dp

/**
 * 把公告正文（一小部分 Markdown）变成原生控件，塞进一个竖向 LinearLayout。
 * 思路参考 Android 上的 Markwon：按“块”拆开渲染，文字块用 Spannable，图片块异步加载；不用 WebView。
 *
 * 支持的写法（够写公告就行）：
 *   空行            分段
 *   # 标题           标题（1~3 个 # 都行，显示成同一种粗体大字）
 *   - 内容 / * 内容   列表（显示成“• 内容”）
 *   **加粗**
 *   [文字](https://...)   蓝色链接
 *   https://...           直接写网址，也自动变蓝色链接
 *   ![说明](https://...)  图片，要单独占一行，宽度自动铺满
 *
 * 只认 http / https 链接和图片；其它写法（javascript:、tel: 等）一律当普通文字，不可点击。
 */
object AnnouncementContent {

    private val IMAGE = Regex("""^!\[([^\]]*)]\((\S+?)\)$""")
    private val HEADING = Regex("""^#{1,3}\s+(.+)$""")
    private val BULLET = Regex("""^[-*•]\s+(.+)$""")

    // 依次尝试：**加粗** | [文字](链接) | 直接写的网址（只吃 ASCII，网址后面紧跟中文也不会被吃进去）
    private val INLINE = Regex(
        """\*\*(.+?)\*\*|\[([^\]]+)]\(([^)\s]+)\)|(https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+)"""
    )

    fun render(container: LinearLayout, markdown: String, onLink: (String) -> Unit) {
        val ctx = container.context
        container.removeAllViews()
        val linkColor = ctx.getColor(R.color.xt_link)
        val buf = SpannableStringBuilder()

        fun add(v: View, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) {
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
            lp.topMargin = if (container.childCount == 0) 0 else ctx.dp(10)
            container.addView(v, lp)
        }

        fun flush() {
            if (buf.isEmpty()) return
            add(textView(container, SpannableStringBuilder(buf), 15f, bold = false))
            buf.clear()
        }

        for (rawLine in markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = rawLine.trim()
            val image = IMAGE.matchEntire(line)
            val heading = HEADING.matchEntire(line)
            val bullet = BULLET.matchEntire(line)
            when {
                line.isEmpty() -> flush()
                image != null -> {
                    flush()
                    val url = image.groupValues[2]
                    if (isWebUrl(url)) {
                        // 不再预留骨架占位：图片加载成功后才显示并撑开高度
                        add(imageView(container, url, image.groupValues[1]))
                    }
                }
                heading != null -> {
                    flush()
                    val sb = SpannableStringBuilder()
                    appendInline(sb, heading.groupValues[1], false, linkColor, onLink)
                    add(textView(container, sb, 17f, bold = true))
                }
                else -> {
                    if (buf.isNotEmpty()) buf.append('\n')
                    if (bullet != null) {
                        buf.append("• ")
                        appendInline(buf, bullet.groupValues[1], false, linkColor, onLink)
                    } else {
                        appendInline(buf, line, false, linkColor, onLink)
                    }
                }
            }
        }
        flush()
    }

    // ---------------------------------------------------------------- 文字

    private fun textView(parent: View, text: CharSequence, sp: Float, bold: Boolean): TextView {
        val ctx = parent.context
        return TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(ctx.getColor(R.color.xt_text))
            setLineSpacing(ctx.dp(3).toFloat(), 1f)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            movementMethod = LinkMovementMethod.getInstance()
            highlightColor = Color.TRANSPARENT
        }
    }

    private fun appendInline(
        sb: SpannableStringBuilder,
        text: String,
        bold: Boolean,
        linkColor: Int,
        onLink: (String) -> Unit,
    ) {
        var last = 0
        for (m in INLINE.findAll(text)) {
            appendText(sb, text.substring(last, m.range.first), bold)
            last = m.range.last + 1

            val boldText = m.groups[1]?.value
            val linkLabel = m.groups[2]?.value
            when {
                boldText != null -> appendInline(sb, boldText, true, linkColor, onLink)
                linkLabel != null -> appendLink(sb, linkLabel, m.groups[3]!!.value, bold, linkColor, onLink)
                else -> {
                    // 直接写的网址：末尾的标点（句号、逗号、右括号等）不算网址的一部分
                    val raw = m.value
                    val url = raw.trimEnd('.', ',', ';', ':', '!', '?', ')', '\'')
                    appendLink(sb, url, url, bold, linkColor, onLink)
                    appendText(sb, raw.substring(url.length), bold)
                }
            }
        }
        appendText(sb, text.substring(last), bold)
    }

    private fun appendText(sb: SpannableStringBuilder, text: String, bold: Boolean) {
        if (text.isEmpty()) return
        val start = sb.length
        sb.append(text)
        if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun appendLink(
        sb: SpannableStringBuilder,
        label: String,
        url: String,
        bold: Boolean,
        linkColor: Int,
        onLink: (String) -> Unit,
    ) {
        val start = sb.length
        appendText(sb, label, bold)
        if (isWebUrl(url) && sb.length > start) {
            sb.setSpan(LinkSpan(url, linkColor, onLink), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private class LinkSpan(
        private val url: String,
        private val color: Int,
        private val onLink: (String) -> Unit,
    ) : ClickableSpan() {
        override fun onClick(widget: View) = onLink(url)

        override fun updateDrawState(ds: TextPaint) {
            ds.color = color
            ds.isUnderlineText = false
        }
    }

    // ---------------------------------------------------------------- 图片

    private fun imageView(parent: View, url: String, alt: String): ImageView {
        val ctx = parent.context
        val radius = ctx.dp(10).toFloat()
        val iv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = alt
            visibility = View.GONE // 加载完成前不占位
            // 圆角
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            clipToOutline = true
        }
        val targetWidth = (ctx.resources.displayMetrics.widthPixels * 0.85f).toInt()
        ImageLoader.load(url, targetWidth) { bmp ->
            if (bmp == null) {
                iv.visibility = View.GONE // 图片加载失败：直接不显示，不留一块空白
            } else {
                iv.setImageBitmap(bmp)
                iv.visibility = View.VISIBLE
                iv.requestLayout()
            }
        }
        return iv
    }

    fun isWebUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
