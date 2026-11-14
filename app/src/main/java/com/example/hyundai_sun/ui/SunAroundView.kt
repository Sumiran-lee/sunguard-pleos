package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 위에서 본 차 둘레에 해를 그린다 (차 안 햇빛 카드). 화면 위가 차 앞, 오른쪽이 차 오른쪽.
 * 해(빛무리 + 원반 + 짧은 살)는 실제 방향의 둘레에, 해에서 차로 부드럽게 퍼지는 빛 기둥.
 * 해가 차에 들지 않으면(그늘·터널·밤) 그리지 않는다.
 */
class SunAroundView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var relDeg: Double? = null
    private var strong = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beam = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    /** [relativeDeg] 0 정면, + 오른쪽 (null 이면 숨김). [strong] 정면 눈부심이면 진한 주황. */
    fun bind(relativeDeg: Double?, strong: Boolean) {
        if (relativeDeg == relDeg && strong == this.strong) return
        relDeg = relativeDeg; this.strong = strong; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val rel = relDeg ?: return
        val d = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        val rx = width / 2f - 26 * d; val ry = height / 2f - 26 * d
        val a = Math.toRadians(rel)
        val sx = cx + sin(a).toFloat() * rx; val sy = cy - cos(a).toFloat() * ry
        val rgb = if (strong) 0xF07A1A else 0xF5A623
        fun col(alpha: Int) = (alpha shl 24) or rgb

        // 빛 기둥: 해에서 차 쪽으로 넓어지며 옅어지는 쐐기
        val dx = cx - sx; val dy = cy - sy
        val len = hypot(dx, dy).coerceAtLeast(1f); val ux = dx / len; val uy = dy / len
        val nx = -uy; val ny = ux
        val reach = len * 0.62f
        val w0 = 7 * d; val w1 = 34 * d
        val ex = sx + ux * reach; val ey = sy + uy * reach
        path.reset()
        path.moveTo(sx + nx * w0, sy + ny * w0); path.lineTo(ex + nx * w1, ey + ny * w1)
        path.lineTo(ex - nx * w1, ey - ny * w1); path.lineTo(sx - nx * w0, sy - ny * w0); path.close()
        beam.shader = LinearGradient(sx, sy, ex, ey, col(0x70), col(0x00), Shader.TileMode.CLAMP)
        c.drawPath(path, beam)

        // 빛무리
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(sx, sy, 30 * d, intArrayOf(col(0x66), col(0x00)), null, Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, 30 * d, p)
        p.shader = null
        // 짧은 살 8개
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 2.2f * d; p.color = col(0xFF)
        for (k in 0 until 8) {
            val t = Math.PI * k / 4
            val cs = cos(t).toFloat(); val sn = sin(t).toFloat()
            c.drawLine(sx + cs * 13 * d, sy + sn * 13 * d, sx + cs * 18 * d, sy + sn * 18 * d, p)
        }
        // 원반 (흰 테두리로 또렷하게)
        p.style = Paint.Style.FILL; p.color = 0xFFFFFFFF.toInt(); c.drawCircle(sx, sy, 10.5f * d, p)
        p.color = col(0xFF); c.drawCircle(sx, sy, 8.5f * d, p)
    }
}
