package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.roundToInt

/**
 * 원형 아이콘 버튼(48dp). 아이콘은 24 단위 격자에 선으로 그린다(웹 미리보기의 SVG 와 같은 좌표).
 * glass: 흰 반투명 원판 + 그림자(3D 위에 떠 있는 버튼), 아니면 바탕 없음(독 안). active: 검은 원 + 흰 아이콘.
 */
class IconButton(context: Context, icon: Icon, glass: Boolean) : View(context) {
    enum class Icon { CLOSE, RESET, SLIDERS, PAUSE, PLAY }

    var icon = icon
        set(value) { if (field != value) { field = value; invalidate() } }
    var active = false
        set(value) { if (field != value) { field = value; background = plate(); invalidate() } }

    private val glass = glass
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()

    init {
        isClickable = true; isFocusable = true
        background = plate()
        applyPressEffect()
    }

    private fun plate() = when {
        active -> GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(INK) }
        glass -> GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xBFFFFFFF.toInt()); setStroke(dp(1f).toInt().coerceAtLeast(1), 0x80FFFFFF.toInt()) }
        else -> null
    }

    override fun onDraw(c: Canvas) {
        val k = dp(22f) / 24f
        c.save()
        c.translate((width - 24 * k) / 2, (height - 24 * k) / 2)
        c.scale(k, k)
        val ink = if (active) 0xFFFFFFFF.toInt() else INK
        stroke.color = ink; stroke.strokeWidth = 2f; fill.color = ink
        when (icon) {
            Icon.CLOSE -> { c.drawLine(6f, 6f, 18f, 18f, stroke); c.drawLine(18f, 6f, 6f, 18f, stroke) }
            Icon.RESET -> {
                // 6.5 반지름 원호(시작은 왼쪽 위), 화살촉
                r.set(5.5f, 5.5f, 18.5f, 18.5f)
                c.drawArc(r, 216f, 324f, false, stroke)
                path.reset(); path.moveTo(5f, 4.5f); path.lineTo(5f, 8.5f); path.lineTo(9f, 8.5f)
                c.drawPath(path, stroke)
            }
            Icon.SLIDERS -> {
                c.drawLine(4f, 7f, 13.8f, 7f, stroke); c.drawLine(18.2f, 7f, 20f, 7f, stroke)
                c.drawLine(4f, 17f, 5.8f, 17f, stroke); c.drawLine(10.2f, 17f, 20f, 17f, stroke)
                c.drawCircle(16f, 7f, 2.2f, stroke); c.drawCircle(8f, 17f, 2.2f, stroke)
            }
            Icon.PAUSE -> {
                r.set(6.5f, 5f, 10.1f, 19f); c.drawRoundRect(r, 1.2f, 1.2f, fill)
                r.set(13.9f, 5f, 17.5f, 19f); c.drawRoundRect(r, 1.2f, 1.2f, fill)
            }
            Icon.PLAY -> {
                path.reset(); path.moveTo(8f, 5.5f); path.lineTo(19f, 12f); path.lineTo(8f, 18.5f); path.close()
                fill.pathEffect = android.graphics.CornerPathEffect(1.5f)
                c.drawPath(path, fill); fill.pathEffect = null
            }
        }
        c.restore()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    companion object {
        const val INK = 0xFF15181D.toInt()
        fun size(context: Context) = (48 * context.resources.displayMetrics.density).roundToInt()
    }
}
