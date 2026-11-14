package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.example.hyundai_sun.cabin.ShadePlan
import kotlin.math.min

/**
 * 스마트 비전 루프 패널 (그랜저 설정 화면의 지붕 그림처럼): 위가 차 앞, 가로 띠 6칸.
 * 투명한 칸은 짙은 유리, 불투명으로 가린 칸은 뿌연 흰 유리. 아래에 한 줄로 상태.
 */
class RoofPanelView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var opaque: Set<Int> = emptySet()

    fun bind(plan: ShadePlan) {
        if (plan.roofOpaque == opaque) return
        opaque = plan.roofOpaque
        invalidate()
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val clip = Path()
    /** 지붕 유리 폭 ÷ 길이. 주행 화면에서는 위에서 본 차 길이에 맞춰 더 길쭉하게. */
    var aspect = 0.62f
        set(v) { field = v; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val n = ShadePlan.ROOF_ZONES
        text.textSize = dp(11f)
        val captionH = dp(20f)
        val maxW = width - dp(4f)
        val maxH = height - captionH - dp(4f)
        val w = min(maxW, maxH * aspect)
        val h = min(maxH, w / aspect)
        val left = (width - w) / 2
        val top = (maxH - h) / 2
        val gap = dp(3f)
        val band = (h - gap * (n - 1)) / n
        val r = min(dp(6f), band / 3)
        for (i in 0 until n) {
            val t = top + i * (band + gap)
            rect.set(left, t, left + w, t + band)
            // 맨 앞·맨 뒤 칸은 바깥 모서리를 더 둥글게 (지붕 유리 모양)
            val outer = w * 0.28f
            val on = i in opaque
            fill.shader = null
            fill.color = if (on) OPAQUE else CLEAR
            clip.reset()
            val radii = when (i) {
                0 -> floatArrayOf(outer, outer, outer, outer, r, r, r, r)
                n - 1 -> floatArrayOf(r, r, r, r, outer, outer, outer, outer)
                else -> floatArrayOf(r, r, r, r, r, r, r, r)
            }
            clip.addRoundRect(rect, radii, Path.Direction.CW)
            canvas.drawPath(clip, fill)
            if (!on) {
                // 유리 결: 위쪽에 아주 옅은 흰 빛
                fill.shader = LinearGradient(0f, t, 0f, t + band, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                canvas.drawPath(clip, fill)
                fill.shader = null
            }
        }
        text.color = if (opaque.isEmpty()) LABEL else CAPTION_ON
        canvas.drawText(caption(), width / 2f, height - dp(5f), text)
    }

    private fun caption(): String = when {
        opaque.isEmpty() -> "모두 투명"
        opaque.size == ShadePlan.ROOF_ZONES -> "모두 가림"
        opaque.all { it < ShadePlan.ROOF_ZONES / 2 } -> "앞 ${opaque.size}칸 가림"
        opaque.all { it >= ShadePlan.ROOF_ZONES / 2 } -> "뒤 ${opaque.size}칸 가림"
        else -> "${opaque.size}칸 가림"
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private companion object {
        const val CLEAR = 0xFFDCE6EF.toInt()
        const val OPAQUE = 0xFF2B3036.toInt()
        const val FRAME = 0xFF2E343C.toInt()
        const val FRAME_EDGE = 0xFF1C2127.toInt()
        const val GLASS_TOP = 0xFF4A5868.toInt()
        const val GLASS_BOTTOM = 0xFF5E6D7E.toInt()
        const val FROST_TOP = 0xFFF4F6F8.toInt()
        const val FROST_BOTTOM = 0xFFD8DDE3.toInt()
        const val SEAM = 0xFF262B32.toInt()
        const val LABEL = 0xFF8A93A0.toInt()
        const val CAPTION_ON = 0xFF3D4652.toInt()
    }
}
