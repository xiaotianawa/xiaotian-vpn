package com.xiaotian.vpn.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.xiaotian.vpn.R

class IosSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26000000 }
    private val rect = RectF()

    private val onColor = ContextCompat.getColor(context, R.color.xt_primary)
    private val offColor = ContextCompat.getColor(context, R.color.xt_switch_off)

    private var fraction = 0f
    private var animator: ValueAnimator? = null

    var isOn: Boolean = false
        private set

    /** 用户点击导致状态变化时回调（代码里 setChecked 不会触发）。 */
    var onCheckedChange: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        super.setOnClickListener { toggle(notify = true) }
    }

    fun setOn(value: Boolean, animate: Boolean = false) {
        if (isOn == value && !animate) return
        isOn = value
        animateTo(if (value) 1f else 0f, animate)
    }

    fun toggle() {
        toggle(notify = true)
    }

    private fun toggle(notify: Boolean) {
        isOn = !isOn
        animateTo(if (isOn) 1f else 0f, true)
        if (notify) onCheckedChange?.invoke(isOn)
    }

    private fun animateTo(target: Float, animate: Boolean) {
        animator?.cancel()
        if (!animate) {
            fraction = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = 240
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((51 * density).toInt(), (31 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        trackPaint.color = ColorUtils.blendARGB(offColor, onColor, fraction)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint)

        val pad = 2f * density
        val r = h / 2f - pad
        val cx = (pad + r) + (w - 2f * (pad + r)) * fraction
        val cy = h / 2f
        canvas.drawCircle(cx, cy + density, r + 0.5f * density, shadowPaint)
        canvas.drawCircle(cx, cy, r, thumbPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
