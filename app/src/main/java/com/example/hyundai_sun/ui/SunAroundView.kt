package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 위에서 본 차 둘레에 햇빛 방향을 그린다 (차 안 햇빛 카드). 화면 위가 차 앞, 오른쪽이 차 오른쪽.
 * 테슬라 센서 표시처럼: 차를 감싼 타원 위, 해가 오는 쪽에 끝이 옅어지는 주황 호 + 그 바깥에 가는 선 해 아이콘.
 * 해가 차에 들지 않으면(그늘·터널·밤) 그리지 않는다.
 */
class SunAroundView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var relDeg: Double? = null
    private var strong = false
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val wash = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    /** [relativeDeg] 0 정면, + 오른쪽 (null 이면 숨김). [strong] 정면 눈부심이면 진한 주황. */
    fun bind(relativeDeg: Double?, strong: Boolean) {
        if (relativeDeg == relDeg && strong == this.strong) return
        relDeg = relativeDeg; this.strong = strong; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val rel = relDeg ?: return
        val d = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        // 차를 감싸는 타원 (차는 세로로 긴 모양)
        val ry = height / 2f - 10 * d
        val rx = minOf(width / 2f - 30 * d, ry * 0.56f)
        oval.set(cx - rx, cy - ry, cx + rx, cy + ry)
        val rgb = if (strong) 0xF07A1A else 0xF5A623
        val a = Math.toRadians(rel)
        val mid = rel - 90.0   // 차 기준 방위 → 그리기 각도 (오른쪽 0°, 시계방향)

        // 호: 가운데 진하고 양 끝으로 옅어진다 (±40°). 한 번에 그려 이음매 없이
        arc.strokeWidth = 5 * d
        val c0 = rgb; val c1 = (0xFF shl 24) or rgb
        val g = android.graphics.SweepGradient(cx, cy, intArrayOf(c0, c1, c0, c0), floatArrayOf(0f, 40f / 360f, 80f / 360f, 1f))
        g.setLocalMatrix(android.graphics.Matrix().apply { setRotate((mid - 40).toFloat(), cx, cy) })
        arc.shader = g
        c.drawArc(oval, (mid - 40).toFloat(), 80f, false, arc)
        arc.shader = null

        // 해 아이콘: 호 바깥, 가는 선 (원 + 짧은 살 8개)
        val out = 22 * d
        var sx = cx + sin(a).toFloat() * (rx + out); var sy = cy - cos(a).toFloat() * (ry + out)
        val m = 14 * d
        sx = sx.coerceIn(m, width - m); sy = sy.coerceIn(m, height - m)
        if (abs(sy - cy) > ry + out - 1) sy = sy.coerceIn(m, height - m)
        icon.color = (0xFF shl 24) or rgb; icon.strokeWidth = 1.8f * d
        c.drawCircle(sx, sy, 5.5f * d, icon)
        for (k in 0 until 8) {
            val t = Math.PI * k / 4
            c.drawLine(sx + cos(t).toFloat() * 8.5f * d, sy + sin(t).toFloat() * 8.5f * d, sx + cos(t).toFloat() * 11.5f * d, sy + sin(t).toFloat() * 11.5f * d, icon)
        }
    }
}
