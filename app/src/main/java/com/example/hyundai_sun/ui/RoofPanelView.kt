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
        val labelH = dp(16f)
        val captionH = dp(18f)
        // 지붕 유리: 세로로 긴 둥근 사각형 (차 지붕 비율)
        val maxW = width - dp(8f)
        val maxH = height - labelH - captionH - dp(6f)
        val w = min(maxW, maxH * aspect)
        val h = min(maxH, w / aspect)
        val left = (width - w) / 2
        val top = labelH + (maxH - h) / 2
        rect.set(left, top, left + w, top + h)
        val r = w * 0.16f

        // 지붕 테두리(차체 프레임)
        fill.color = FRAME
        canvas.drawRoundRect(RectF(rect.left - dp(4f), rect.top - dp(4f), rect.right + dp(4f), rect.bottom + dp(4f)), r + dp(4f), r + dp(4f), fill)

        canvas.save()
        clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.clipPath(clip)
        val band = h / n
        for (i in 0 until n) {
            val t = rect.top + band * i
            val b = t + band
            val on = i in opaque
            fill.color = 0xFFFFFFFF.toInt() // shader로 칠할 때 paint 투명도가 곱해지므로 앞 칸의 반사광 색을 지운다
            fill.shader = LinearGradient(0f, t, 0f, b,
                if (on) intArrayOf(FROST_TOP, FROST_BOTTOM) else intArrayOf(GLASS_TOP, GLASS_BOTTOM), null, Shader.TileMode.CLAMP)
            canvas.drawRect(rect.left, t, rect.right, b, fill)
            fill.shader = null
            if (!on) {
                // 유리 반사광
                fill.color = 0x26FFFFFF
                canvas.drawRect(rect.left + w * 0.12f, t + band * 0.18f, rect.left + w * 0.55f, t + band * 0.3f, fill)
            }
            // 칸 사이 선
            if (i > 0) {
                stroke.color = SEAM; stroke.strokeWidth = dp(1.5f)
                canvas.drawLine(rect.left, t, rect.right, t, stroke)
            }
        }
        canvas.restore()
        stroke.color = FRAME_EDGE; stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(rect, r, r, stroke)

        // 위: 차 앞 표시
        text.color = LABEL
        canvas.drawText("앞", width / 2f, labelH - dp(4f), text)
        // 아래: 상태
        text.color = if (opaque.isEmpty()) LABEL else CAPTION_ON
        canvas.drawText(caption(), width / 2f, height - dp(4f), text)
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
