package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R

/** Pleos 가이드의 Tabs(Box 타입, Fitted). 회색 바탕 위에 선택된 항목만 흰 카드로 떠 있다. */
class SegmentedTabs @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    var onSelected: ((Int) -> Unit)? = null
    private var selected: Int? = null

    init {
        orientation = HORIZONTAL
        val pad = dp(4f).toInt()
        setPadding(pad, pad, pad, pad)
        background = rounded(R.color.ivi_surface, dp(14f))
    }

    fun setItems(labels: List<String>) {
        removeAllViews()
        labels.forEachIndexed { index, label ->
            val item = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = resources.getDimensionPixelSize(R.dimen.tabs_height)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.tabs_text))
                setOnClickListener { onSelected?.invoke(index) }
                applyPressEffect()
            }
            addView(item, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        refresh()
    }

    /** null이면 아무것도 선택하지 않은 상태. */
    fun select(index: Int?) {
        if (selected == index) return
        selected = index
        refresh()
    }

    private fun refresh() {
        for (i in 0 until childCount) {
            val item = getChildAt(i) as TextView
            val isSelected = i == selected
            item.isSelected = isSelected
            item.setTextColor(ContextCompat.getColor(context, if (isSelected) R.color.ivi_text_primary else R.color.ivi_text_secondary))
            item.background = if (isSelected) rounded(R.color.ivi_background, dp(11f)) else null
            item.elevation = if (isSelected) dp(2f) else 0f
        }
    }

    private fun rounded(colorRes: Int, radius: Float) = GradientDrawable().apply {
        setColor(ContextCompat.getColor(context, colorRes))
        cornerRadius = radius
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
