package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * 위에서 본 차 둘레에 해를 그린다 (차 안 햇빛 카드). 화면 위가 차 앞, 오른쪽이 차 오른쪽.
 * 해는 실제 방향(차 기준 상대 방위)의 둘레에, 빛줄기는 차 쪽으로. 해가 없으면(그늘·터널·밤) 그리지 않는다.
 */
class SunAroundView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var relDeg: Double? = null
    private var strong = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    /** [relativeDeg] 0 정면, + 오른쪽 (null 이면 숨김). [strong] 정면 눈부심이면 진한 주황. */
    fun bind(relativeDeg: Double?, strong: Boolean) {
        if (relativeDeg == relDeg && strong == this.strong) return
        relDeg = relativeDeg; this.strong = strong; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val rel = relDeg ?: return
        val d = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        val rx = width / 2f - 22 * d; val ry = height / 2f - 22 * d
        val a = Math.toRadians(rel)
        val sx = cx + sin(a).toFloat() * rx; val sy = cy - cos(a).toFloat() * ry
        val color = if (strong) 0xFFFF8A2A.toInt() else 0xFFFFB443.toInt()
        // 빛줄기: 해에서 차 쪽으로 셋
        val dx = cx - sx; val dy = cy - sy
        val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f); val ux = dx / len; val uy = dy / len
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 3 * d
        p.color = (color and 0x00FFFFFF) or 0xB0000000.toInt()
        for (k in -1..1) {
            val ox = -uy * k * 9 * d; val oy = ux * k * 9 * d
            c.drawLine(sx + ux * 18 * d + ox, sy + uy * 18 * d + oy, sx + ux * 50 * d + ox * 1.5f, sy + uy * 50 * d + oy * 1.5f, p)
        }
        glow.shader = RadialGradient(sx, sy, 30 * d, intArrayOf((color and 0x00FFFFFF) or 0x88000000.toInt(), color and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, 30 * d, glow)
        p.style = Paint.Style.FILL; p.color = color
        c.drawCircle(sx, sy, 10 * d, p)
    }
}
