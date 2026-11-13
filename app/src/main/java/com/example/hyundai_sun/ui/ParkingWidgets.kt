package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import kotlin.math.cos
import kotlin.math.sin

private fun View.dpf(v: Float) = v * resources.displayMetrics.density

/** 머무는 동안 10분 칸마다 햇빛(주황) · 그늘(초록) · 해 없음(회색). */
class ExposureBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** 칸별 직사광 비율. null 이면 해가 없는 칸. */
    var cells: List<Double?> = emptyList()
        set(value) { field = value; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        if (cells.isEmpty()) return
        val gap = dpf(2f)
        val w = (width - gap * (cells.size - 1)) / cells.size
        val h = height.toFloat()
        val sun = ContextCompat.getColor(context, R.color.ivi_sun)
        val shade = ContextCompat.getColor(context, R.color.ivi_sun_shade)
        cells.forEachIndexed { i, v ->
            r.set(i * (w + gap), 0f, i * (w + gap) + w, h)
            p.color = when {
                v == null -> 0xFFE3E6EA.toInt()
                v < 0.15 -> shade
                else -> blend(0xFFF6D9A6.toInt(), sun, ((v - 0.15) / 0.85).toFloat())
            }
            if (v != null && v < 0.15) p.alpha = 150
            canvas.drawRoundRect(r, dpf(2.5f), dpf(2.5f), p)
            p.alpha = 255
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
        )
    }
}

/** 그림자 미리보기 시각 막대: 도착 ~ 출차 사이를 끌어서 고른다. */
class TimeScrubView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var fraction = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var onScrub: ((Float) -> Unit)? = null

    /** 막대 위 칸별 햇빛(고른 칸). 비어 있으면 회색 막대. */
    var cells: List<Double?> = emptyList()
        set(value) { field = value; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        val pad = dpf(12f)
        val cy = height / 2f
        val track = dpf(6f)
        val left = pad
        val right = width - pad
        r.set(left, cy - track / 2, right, cy + track / 2)
        p.color = 0xFFE3E6EA.toInt()
        canvas.drawRoundRect(r, track / 2, track / 2, p)
        if (cells.isNotEmpty()) {
            val w = (right - left) / cells.size
            cells.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                p.color = ContextCompat.getColor(context, if (v < 0.15) R.color.ivi_sun_shade else R.color.ivi_sun)
                p.alpha = if (v < 0.15) 120 else (110 + 145 * v).toInt().coerceAtMost(255)
                r.set(left + i * w, cy - track / 2, left + (i + 1) * w, cy + track / 2)
                canvas.drawRect(r, p)
            }
            p.alpha = 255
        }
        val x = left + (right - left) * fraction
        p.color = Color.WHITE
        p.setShadowLayer(dpf(4f), 0f, dpf(1f), 0x40000000)
        canvas.drawCircle(x, cy, dpf(11f), p)
        p.clearShadowLayer()
        p.color = ContextCompat.getColor(context, R.color.ivi_accent)
        canvas.drawCircle(x, cy, dpf(4f), p)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val pad = dpf(12f)
                fraction = (event.x - pad) / (width - 2 * pad)
                onScrub?.invoke(fraction)
                return true
            }
            MotionEvent.ACTION_UP -> { performClick(); return true }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}

/** 운전대 그림: 조향각만큼 돈다(기어비 약 14 : 1). */
class SteeringWheelView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** 앞바퀴 조향각(도, 오른쪽 +). */
    var wheelDeg = 0.0
        set(value) { field = value; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f - dpf(3f)
        val cx = width / 2f
        val cy = height / 2f
        canvas.save()
        canvas.rotate((wheelDeg * 14.0).coerceIn(-540.0, 540.0).toFloat(), cx, cy)
        p.color = ContextCompat.getColor(context, R.color.ivi_text_primary)
        p.strokeWidth = dpf(3.2f)
        canvas.drawCircle(cx, cy, r, p)
        p.strokeWidth = dpf(2.6f)
        // 가운데 허브와 살 셋(왼쪽·오른쪽·아래)
        canvas.drawCircle(cx, cy, r * 0.28f, p)
        for (a in listOf(180.0, 0.0, 90.0)) {
            val rad = Math.toRadians(a)
            canvas.drawLine(cx + (cos(rad) * r * 0.28).toFloat(), cy + (sin(rad) * r * 0.28).toFloat(), cx + (cos(rad) * r).toFloat(), cy + (sin(rad) * r).toFloat(), p)
        }
        // 12시 표시
        p.color = ContextCompat.getColor(context, R.color.ivi_accent)
        p.strokeWidth = dpf(3.2f)
        canvas.drawLine(cx, cy - r - dpf(1f), cx, cy - r + dpf(4f), p)
        canvas.restore()
    }
}
