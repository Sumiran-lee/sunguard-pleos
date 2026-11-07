package com.example.hyundai_sun.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.route.ExposureSpan

/**
 * 경로 타임라인. 막대 색이 구간별 운전자 햇빛 상태(눈부심/직사광/그늘)를 보여주고,
 * 손잡이를 끌면 그 지점의 실내 햇빛을 미리 볼 수 있다.
 */
class TimelineBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** fromUser가 true면 사용자가 끌어서 바뀐 것. */
    var onProgressChanged: ((progress: Double, fromUser: Boolean) -> Unit)? = null

    var progress: Double = 0.0
        private set

    private var spans: List<ExposureSpan> = emptyList()
    private var dragging = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_background) }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = color(R.color.ivi_vehicle_outline)
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // 손잡이 그림자
        handleFill.setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(0x33, 0, 0, 0))
        minimumHeight = dp(52f).toInt()
        isClickable = true
    }

    fun setSpans(spans: List<ExposureSpan>) {
        this.spans = spans
        contentDescription = "경로 햇빛 타임라인"
        invalidate()
    }

    fun setProgress(value: Double) {
        progress = value.coerceIn(0.0, 1.0)
        invalidate()
    }

    private val trackLeft get() = paddingLeft + handleRadius
    private val trackRight get() = width - paddingRight - handleRadius
    private val handleRadius get() = dp(13f)

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val h = dp(10f)
        val left = trackLeft
        val width = trackRight - left
        val track = RectF(left, cy - h / 2, trackRight, cy + h / 2)

        // 구간 색은 둥근 막대 안으로 잘라서 그린다
        canvas.save()
        canvas.clipPath(android.graphics.Path().apply { addRoundRect(track, h / 2, h / 2, android.graphics.Path.Direction.CW) })
        if (spans.isEmpty()) {
            trackPaint.color = color(R.color.ivi_surface)
            canvas.drawRect(track, trackPaint)
        }
        spans.forEach { span ->
            trackPaint.color = color(colorOf(span.exposure))
            canvas.drawRect(left + (span.startFraction * width).toFloat(), track.top, left + (span.endFraction * width).toFloat() + 1f, track.bottom, trackPaint)
        }
        canvas.restore()

        val x = left + (progress * width).toFloat()
        val r = if (dragging) handleRadius * 1.1f else handleRadius
        canvas.drawCircle(x, cy, r, handleFill)
        canvas.drawCircle(x, cy, r, handleStroke)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                moveTo(event.x)
            }
            MotionEvent.ACTION_MOVE -> moveTo(event.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
            }
        }
        return true
    }

    private fun moveTo(x: Float) {
        progress = ((x - trackLeft) / (trackRight - trackLeft)).toDouble().coerceIn(0.0, 1.0)
        invalidate()
        onProgressChanged?.invoke(progress, true)
    }

    private fun colorOf(exposure: SunExposure) = when (exposure) {
        SunExposure.GLARE -> R.color.ivi_sun_glare
        SunExposure.DIRECT -> R.color.ivi_sun
        SunExposure.SHADE -> R.color.ivi_sun_shade
        SunExposure.NO_SUN -> R.color.ivi_vehicle_outline
        SunExposure.COVERED -> R.color.ivi_tunnel
        SunExposure.TERRAIN -> R.color.ivi_sun_shade
    }

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
