package com.xiaotian.vpn.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/** 高度最多占屏幕的一半：公告很长时在里面滚动，按钮始终看得到。 */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ScrollView(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
    }
}
