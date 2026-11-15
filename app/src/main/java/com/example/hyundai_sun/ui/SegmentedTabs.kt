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

    /** true 면 항목이 폭을 똑같이 나눠 갖는다(가이드 Fitted). false 면 글자 폭만큼(카드 위 작은 탭). */
    var fitted = true

    /** true 면 선택 항목을 검은 알약에 흰 글자로(3D 화면 위 큰 탭). */
    var dark = false

    /** 독 안 탭: 바탕 없이 항목을 완전히 둥근 알약으로(반지름 = 높이/2). */
    var pill = false
        set(value) { field = value; if (value) { setPadding(0, 0, 0, 0); background = null }; refresh() }
    private var selected: Int? = null

    /** 흰 알약 하나가 고른 항목으로 미끄러져 간다 (튕김 없이). pill·!dark 에서 쓴다. */
    var sliding = false
    private val indicator = android.graphics.RectF()
    private var indicatorAnim: android.animation.ValueAnimator? = null
    private val indicatorPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); setShadowLayer(dp(3f), 0f, dp(1f), 0x26000000)
    }

    private fun targetRect(): android.graphics.RectF? {
        val v = selected?.let { getChildAt(it) } ?: return null
        if (v.width == 0) return null
        return android.graphics.RectF(v.left.toFloat(), v.top.toFloat(), v.right.toFloat(), v.bottom.toFloat())
    }

    private fun moveIndicator(animate: Boolean) {
        val t = targetRect() ?: return
        indicatorAnim?.cancel()
        if (!animate || indicator.isEmpty) { indicator.set(t); invalidate(); return }
        val from = android.graphics.RectF(indicator)
        indicatorAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = android.view.animation.PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
            addUpdateListener { va ->
                val k = va.animatedValue as Float
                indicator.set(from.left + (t.left - from.left) * k, from.top + (t.top - from.top) * k, from.right + (t.right - from.right) * k, from.bottom + (t.bottom - from.bottom) * k)
                invalidate()
            }
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (sliding && indicatorAnim?.isRunning != true) targetRect()?.let { indicator.set(it) }
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (sliding && !indicator.isEmpty && selected != null) canvas.drawRoundRect(indicator, indicator.height() / 2, indicator.height() / 2, indicatorPaint)
        super.dispatchDraw(canvas)
    }

    init {
        orientation = HORIZONTAL
        val pad = dp(4f).toInt()
        setPadding(pad, pad, pad, pad)
        background = rounded(R.color.ivi_surface, dp(14f))
    }

    /** @param itemHeight 항목 높이(px), @param textSizePx 글자 크기(px). 기본은 가이드 탭 크기. */
    fun setItems(
        labels: List<String>,
        itemHeight: Int = resources.getDimensionPixelSize(R.dimen.tabs_height),
        textSizePx: Float = resources.getDimension(R.dimen.tabs_text),
    ) {
        removeAllViews()
        labels.forEachIndexed { index, label ->
            val item = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = itemHeight
                minWidth = dp(64f).toInt()
                val side = dp(if (pill) 18f else 14f).toInt()
                setPadding(side, 0, side, 0)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                setOnClickListener { onSelected?.invoke(index) }
                if (!sliding) applyPressEffect()  // 미끄러지는 알약에서는 누를 때 튕기는 크기 변화 없이
            }
            addView(item, if (fitted) LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f) else LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        refresh()
    }

    /** null이면 아무것도 선택하지 않은 상태. */
    fun select(index: Int?) {
        if (selected == index) return
        selected = index
        refresh()
        if (sliding) { setWillNotDraw(false); moveIndicator(animate = true) }
    }

    private fun refresh() {
        for (i in 0 until childCount) {
            val item = getChildAt(i) as TextView
            val isSelected = i == selected
            item.isSelected = isSelected
            item.setTextColor(
                if (isSelected && dark) 0xFFFFFFFF.toInt()
                else ContextCompat.getColor(context, if (isSelected) R.color.ivi_text_primary else R.color.ivi_text_secondary),
            )
            item.background = when {
                !isSelected -> null
                dark -> GradientDrawable().apply { setColor(ContextCompat.getColor(context, R.color.ivi_text_primary)); cornerRadius = if (pill) dp(24f) else dp(11f) }
                sliding -> null  // 알약은 dispatchDraw 에서 하나로 그린다
                pill -> GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(24f) }  // 흰 알약이 살짝 떠 있다 (iOS 세그먼트)
                else -> rounded(R.color.ivi_background, dp(11f))
            }
            item.elevation = if (isSelected && !sliding && (!pill || !dark)) dp(2f) else 0f
            if (pill && !dark) item.typeface = android.graphics.Typeface.create("sans-serif-medium", if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun rounded(colorRes: Int, radius: Float) = GradientDrawable().apply {
        setColor(ContextCompat.getColor(context, colorRes))
        cornerRadius = radius
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
