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
 * 해: 노랑→주황 구슬 + 넓고 부드러운 빛무리. 해 쪽 차 옆에는 따뜻한 빛이 옅게 번진다.
 * 해가 차에 들지 않으면(그늘·터널·밤) 그리지 않는다.
 */
class SunAroundView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var relDeg: Double? = null
    private var strong = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    /** [relativeDeg] 0 정면, + 오른쪽 (null 이면 숨김). [strong] 정면 눈부심이면 조금 더 진하게. */
    fun bind(relativeDeg: Double?, strong: Boolean) {
        if (relativeDeg == relDeg && strong == this.strong) return
        relDeg = relativeDeg; this.strong = strong; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val rel = relDeg ?: return
        val d = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        val rx = width / 2f - 16 * d; val ry = height / 2f - 16 * d
        val a = Math.toRadians(rel)
        val sx = cx + sin(a).toFloat() * rx; val sy = cy - cos(a).toFloat() * ry
        val k = if (strong) 1f else 0.8f
        fun a(v: Int) = (v * k).toInt().coerceIn(0, 255) shl 24

        // 해 쪽 차 옆에 번지는 따뜻한 빛 (해와 차 사이)
        val wx = sx + (cx - sx) * 0.55f; val wy = sy + (cy - sy) * 0.55f
        p.shader = RadialGradient(wx, wy, 60 * d, intArrayOf(a(0x40) or 0xFFB040, 0x00FFB040), null, Shader.TileMode.CLAMP)
        c.drawCircle(wx, wy, 60 * d, p)
        // 빛무리
        p.shader = RadialGradient(sx, sy, 44 * d, intArrayOf(a(0x80) or 0xFFB43C, a(0x30) or 0xFFC060, 0x00FFC060), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, 44 * d, p)
        // 구슬: 가운데 밝은 노랑 → 가장자리 주황
        val r = 13 * d
        p.shader = RadialGradient(sx - r * 0.25f, sy - r * 0.25f, r * 1.3f, intArrayOf(0xFFFFE89A.toInt(), 0xFFFFB238.toInt(), 0xFFF5891E.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, r, p)
        p.shader = null
    }
}
