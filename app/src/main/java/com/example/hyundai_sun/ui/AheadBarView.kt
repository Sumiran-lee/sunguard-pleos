package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.example.hyundai_sun.route.DriveForecast
import com.example.hyundai_sun.route.DriveKind
import com.example.hyundai_sun.route.DriveSpan

/** 앞으로 20분 햇빛 띠: 정면 · 옆창 · 그늘 · 터널을 색 구간으로. */
class AheadBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var spans: List<DriveSpan> = emptyList()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val rect = RectF()

    fun bind(spans: List<DriveSpan>) {
        if (spans == this.spans) return
        this.spans = spans
        contentDescription = spans.joinToString { "${DriveForecast.name(it.kind)} ${DriveForecast.duration(it.lengthS)}" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2
        clip.reset()
        rect.set(0f, 0f, w, h)
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        fill.color = color(DriveKind.CLEAR)
        canvas.drawRect(rect, fill)
        val gap = dp(2f)
        spans.forEach { s ->
            val l = (s.startS / DriveForecast.WINDOW_S * w).toFloat()
            val rr = (s.endS / DriveForecast.WINDOW_S * w).toFloat()
            fill.color = color(s.kind)
            canvas.drawRect(l + if (s.startS > 0) gap / 2 else 0f, 0f, rr - if (s.endS < DriveForecast.WINDOW_S) gap / 2 else 0f, h, fill)
        }
        canvas.restore()
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    companion object {
        fun color(kind: DriveKind): Int = when (kind) {
            DriveKind.FRONT -> 0xFFE8731A.toInt()
            DriveKind.LEFT, DriveKind.RIGHT, DriveKind.AHEAD -> 0xFFF3AC45.toInt()
            DriveKind.SHADE -> 0x66FFFFFF
            DriveKind.TUNNEL -> 0xFF3B424D.toInt()
            DriveKind.NIGHT -> 0xFF9AA3B0.toInt()
            DriveKind.CLEAR, DriveKind.ARRIVED -> 0x33FFFFFF  // 어두운 유리 위 옅은 흰 바탕
        }
    }
}
