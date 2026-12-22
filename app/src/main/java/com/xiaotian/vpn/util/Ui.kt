package com.xiaotian.vpn.util

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.core.widget.NestedScrollView

fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun Context.dp(value: Int): Int = dp(value.toFloat())

/** 一像素级的分隔线高度（0.5dp，至少 1px） */
fun Context.hairline(): Int = (0.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1)

/**
 * 返回 false，不会影响原有的 click 事件。
 */
@SuppressLint("ClickableViewAccessibility")
fun View.setPressScale(scale: Float = 0.96f) {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate()
                .scaleX(scale).scaleY(scale)
                .setDuration(110)
                .setInterpolator(DecelerateInterpolator())
                .start()

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(280)
                .setInterpolator(OvershootInterpolator(2.2f))
                .start()
        }
        false
    }
}

/**
 * 大标题折叠：只有一个标题 View（title），位置、大小完全由滚动距离决定。
 *
 *  - 滚动距离 0：标题在大标题的位置（左上角，2 倍大小）；
 *  - 向上滚动：标题跟着内容上移，同时平滑缩小、向水平居中移动；
 *  - 到达顶栏：缩小到正常大小，居中；此时顶栏背景完全不透明，下方分隔线渐显；
 *  - 往回滚：完全按相反过程回到大标题，分隔线渐隐。
 * 因为是“滚动距离 → 状态”的纯函数，来回滚动不会出现两个标题。
 */
class CollapsingTitle(
    private val scroll: NestedScrollView,
    private val largeTitle: View,   // 占位用（INVISIBLE），提供大标题的位置
    private val navBar: View,       // 顶栏背景
    private val navLine: View,      // 顶栏下方细线
    private val title: TextView     // 真正显示的标题（小字号，靠缩放变大）
) {
    private val ctx = scroll.context
    private val largeScale = LARGE_SP / SMALL_SP

    fun attach() {
        scroll.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ -> update(scrollY) }
        )
        val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update(scroll.scrollY) }
        scroll.addOnLayoutChangeListener(relayout)
        largeTitle.addOnLayoutChangeListener(relayout)
        title.addOnLayoutChangeListener(relayout)
        update(scroll.scrollY)
    }

    private fun update(scrollY: Int) {
        if (title.width == 0 || largeTitle.height == 0 || scroll.width == 0) return

        val barHeight = ctx.dp(44).toFloat()
        val w = title.width.toFloat()
        val h = title.height.toFloat()

        // 大标题状态（scrollY = 0）与顶栏状态的位置
        val x0 = largeTitle.left.toFloat()
        val y0 = largeTitle.top + largeTitle.height / 2f
        val x1 = (scroll.width - w) / 2f
        val y1 = barHeight / 2f

        val distance = (y0 - y1).coerceAtLeast(1f)
        val p = (scrollY / distance).coerceIn(0f, 1f)
        val e = p * p * (3f - 2f * p) // smoothstep：起止都柔和

        val scale = largeScale + (1f - largeScale) * e
        title.pivotX = 0f
        title.pivotY = h / 2f
        title.scaleX = scale
        title.scaleY = scale
        title.translationX = x0 + (x1 - x0) * e
        title.translationY = maxOf(y0 - scrollY, y1) - h / 2f
        title.alpha = 1f

        navBar.alpha = p
        navLine.alpha = ((scrollY - distance) / ctx.dp(10)).coerceIn(0f, 1f)
    }

    private companion object {
        const val LARGE_SP = 34f
        const val SMALL_SP = 17f
    }
}
