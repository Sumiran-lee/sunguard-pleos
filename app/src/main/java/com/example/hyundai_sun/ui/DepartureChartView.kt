package com.example.hyundai_sun.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.route.DepartureStat
import kotlin.math.roundToInt

/**
 * 출발 시각 띠. 하루를 15분 칸으로 나눠 칸마다 그 시각에 출발했을 때의 눈부심 시간을 막대로,
 * 해가 진 칸은 회색 바탕으로 보여준다. 좌우로 끌어 출발 시각을 고른다.
 */
class DepartureChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 끄는 동안 계속 불린다. 분 단위 (0~1439). */
    var onMinuteChanged: ((Int) -> Unit)? = null

    private var stats: List<DepartureStat> = emptyList()
    private var minute = 0
    private var nowMinute: Int? = null
    private var dragging = false
    private var grow = 1f
    private var growAnimator: ValueAnimator? = null
    /** 손잡이를 부드럽게 따라가게 그리는 위치. */
    private var drawnMinute = 0f
    private var thumbAnimator: ValueAnimator? = null

    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_sun) }
    private val night = Paint().apply { color = color(R.color.ivi_night_band) }
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_divider); strokeWidth = dp(1f) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.ivi_text_tertiary)
        textSize = sp(12f)
    }
    private val nowLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.ivi_accent); strokeWidth = dp(1.5f)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
    }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_accent); strokeWidth = dp(2.5f) }
    private val thumbHead = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_text_primary) }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = sp(12f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    init {
        isClickable = true
        contentDescription = "출발 시각"
    }

    fun setStats(stats: List<DepartureStat>) {
        this.stats = stats
        growAnimator?.cancel()
        growAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { grow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun setMinute(value: Int, now: Int?) {
        nowMinute = now
        if (value == minute && !dragging) { invalidate(); return }
        minute = value
        if (dragging) {
            drawnMinute = value.toFloat()
            invalidate()
        } else {
            thumbAnimator?.cancel()
            thumbAnimator = ValueAnimator.ofFloat(drawnMinute, value.toFloat()).apply {
                duration = 260
                interpolator = DecelerateInterpolator()
                addUpdateListener { drawnMinute = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    }

    private val padX get() = dp(8f)
    private val chartTop get() = dp(26f)
    private val chartBottom get() = height - dp(20f)

    override fun onDraw(canvas: Canvas) {
        val left = padX
        val w = width - 2 * padX
        val top = chartTop
        val bottom = chartBottom
        val step = w / 96f
        // 높이 = 주행 시간 중 햇빛 받는 시간 (꽉 차면 내내 햇빛). 짧은 경로도 막대가 보이게 주행 시간 기준으로 잰다.
        val maxGlare = maxOf(60.0, stats.maxOfOrNull { maxOf(it.durationS, it.sunlitS, it.glareS) } ?: 0.0)
        val full = bottom - top - dp(4f)

        stats.forEachIndexed { i, s ->
            val x = left + i * step
            if (s.night) canvas.drawRect(x, top - dp(6f), x + step + 0.5f, bottom, night)
        }
        stats.forEachIndexed { i, s ->
            val x = left + i * step
            if (s.sunlitS > 0) {
                val h = ((s.sunlitS / maxGlare) * full * grow).toFloat()
                bar.alpha = 95
                rect.set(x + step * 0.15f, bottom - h, x + step * 0.85f, bottom)
                canvas.drawRoundRect(rect, step * 0.3f, step * 0.3f, bar)
            }
            if (s.glareS > 0) {
                val h = ((s.glareS / maxGlare) * full * grow).toFloat()
                bar.alpha = 255
                rect.set(x + step * 0.15f, bottom - h, x + step * 0.85f, bottom)
                canvas.drawRoundRect(rect, step * 0.3f, step * 0.3f, bar)
            }
        }
        canvas.drawLine(left, bottom, left + w, bottom, base)
        listOf(0, 6, 12, 18, 24).forEach { h ->
            val x = left + h / 24f * w
            label.textAlign = when (h) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            canvas.drawText("${h}시", x, height - dp(4f), label)
        }
        nowMinute?.let {
            val x = left + it / 1440f * w
            canvas.drawLine(x, top - dp(6f), x, bottom, nowLine)
        }
        // 손잡이와 시각 말풍선
        val x = left + (drawnMinute + 7.5f) / 1440f * w
        canvas.drawLine(x, top - dp(4f), x, bottom, thumb)
        canvas.drawCircle(x, bottom, dp(7f), thumb.apply { style = Paint.Style.FILL })
        canvas.drawCircle(x, bottom, dp(4f), thumbHead)
        val text = "%02d:%02d".format((drawnMinute.roundToInt() / 60) % 24, drawnMinute.roundToInt() % 60)
        val tw = bubbleText.measureText(text) + dp(14f)
        val bx = x.coerceIn(left + tw / 2, left + w - tw / 2)
        rect.set(bx - tw / 2, 0f, bx + tw / 2, dp(20f))
        canvas.drawRoundRect(rect, dp(10f), dp(10f), bubble)
        canvas.drawText(text, bx, dp(14.5f), bubbleText)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                thumbAnimator?.cancel()
                moveTo(event.x)
            }
            MotionEvent.ACTION_MOVE -> moveTo(event.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                invalidate()
            }
        }
        return true
    }

    private fun moveTo(x: Float) {
        val slot = (((x - padX) / (width - 2 * padX)) * 96).toInt().coerceIn(0, 95)
        val value = slot * 15
        if (value != minute) {
            minute = value
            drawnMinute = value.toFloat()
            invalidate()
            onMinuteChanged?.invoke(value)
        }
    }

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
