package com.example.hyundai_sun.ui

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup

/** 자식을 가로로 늘어놓고 폭이 차면 다음 줄로 넘긴다(할 일 알약 칩용). */
class FlowLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    var gapX = (8 * resources.displayMetrics.density).toInt()
    var gapY = (8 * resources.displayMetrics.density).toInt()

    /** 1 이면 한 줄만: 넘치는 자식은 숨기고 [more](마지막 자식으로 넣는다)에 "+n" 을 띄운다. */
    var singleLine = false
    var more: android.widget.TextView? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limit = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
        else MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val childSpec = MeasureSpec.makeMeasureSpec(limit.coerceAtMost(1 shl 20), MeasureSpec.AT_MOST)
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        if (singleLine) {
            val items = (0 until childCount).map { getChildAt(it) }.filter { it !== more }
            items.forEach { it.visibility = VISIBLE; it.measure(childSpec, unspecified) }
            val m = more
            var shown = items.size
            fun width(n: Int): Int {
                var w = items.take(n).sumOf { it.measuredWidth } + gapX * maxOf(n - 1, 0)
                if (n < items.size && m != null) {
                    m.text = "+${items.size - n}"; m.measure(unspecified, unspecified)
                    w += (if (n > 0) gapX else 0) + m.measuredWidth
                }
                return w
            }
            while (shown > 1 && width(shown) > limit) shown--
            items.forEachIndexed { i, c -> c.visibility = if (i < shown) VISIBLE else GONE }
            if (m != null) {
                m.visibility = if (shown < items.size) VISIBLE else GONE
                if (shown < items.size) { m.text = "+${items.size - shown}" }
                m.measure(unspecified, unspecified)
            }
            // 첫 칩이 혼자서도 넘치면 폭에 맞춰 줄인다(글자 …)
            if (shown >= 1 && items[0].measuredWidth > limit - (if (m?.visibility == VISIBLE) m.measuredWidth + gapX else 0)) {
                val w = limit - (if (m?.visibility == VISIBLE) m.measuredWidth + gapX else 0)
                items[0].measure(MeasureSpec.makeMeasureSpec(maxOf(w, 0), MeasureSpec.EXACTLY), unspecified)
            }
        }
        var x = 0; var y = 0; var line = 0; var widest = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (!singleLine) c.measure(childSpec, unspecified)
            if (x > 0 && x + c.measuredWidth > limit) { y += line + gapY; x = 0; line = 0 }
            x += c.measuredWidth + gapX
            line = maxOf(line, c.measuredHeight)
            widest = maxOf(widest, x - gapX)
        }
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else widest + paddingLeft + paddingRight
        setMeasuredDimension(w, y + line + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val limit = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > limit) { y += line + gapY; x = 0; line = 0 }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + gapX
            line = maxOf(line, c.measuredHeight)
        }
    }
}
