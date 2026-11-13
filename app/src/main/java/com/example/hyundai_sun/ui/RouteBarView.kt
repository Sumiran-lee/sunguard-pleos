package com.example.hyundai_sun.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.route.RouteSample
import com.example.hyundai_sun.route.Traffic

/**
 * 경로를 따라 펼친 두 줄 막대.
 * 위: 교통(터널은 빗금), 아래: 운전자 눈부심 구간(밤에는 가로등 없는 구간).
 * [scrubbable]이면 손잡이를 끌어 경로 위치를 고를 수 있다 (재생 막대).
 */
class RouteBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var scrubbable = false
    var onProgressChanged: ((Double) -> Unit)? = null

    private var samples: List<RouteSample> = emptyList()
    private var nightMode = false
    private var progress = 0.0
    private var dragging = false
    /** 새 데이터가 들어오면 왼쪽부터 칠해지는 연출 (0~1). */
    private var reveal = 1f
    private var revealAnimator: ValueAnimator? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hatch = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = hatchShader() }
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_text_primary) }
    private val thumbRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val thumbShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f); color = 0x1F000000 }
    private val thumbDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.ivi_accent) }
    private val clip = Path()

    fun setSamples(samples: List<RouteSample>, night: Boolean, animate: Boolean) {
        val changed = samples !== this.samples
        this.samples = samples
        nightMode = night
        if (changed && animate) {
            revealAnimator?.cancel()
            revealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 520
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { reveal = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        invalidate()
    }

    fun setProgress(value: Double) {
        progress = value.coerceIn(0.0, 1.0)
        invalidate()
    }

    private val inset get() = if (scrubbable) dp(10f) else 0f
    private val trafficHeight get() = if (scrubbable) dp(10f) else dp(7f)
    private val glareHeight get() = if (scrubbable) dp(8f) else dp(5f)
    private val gap get() = if (scrubbable) dp(10f) else dp(4f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wanted = (trafficHeight + gap + glareHeight + if (scrubbable) dp(26f) else 0f).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(wanted, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val left = inset
        val right = width - inset
        val w = right - left
        val top = (height - (trafficHeight + gap + glareHeight)) / 2f
        val traffic = RectF(left, top, right, top + trafficHeight)
        val glare = RectF(left, traffic.bottom + gap, right, traffic.bottom + gap + glareHeight)
        val visible = left + w * reveal

        // 교통 줄
        rounded(canvas, traffic) {
            paint.color = color(R.color.ivi_surface)
            canvas.drawRect(traffic, paint)
            samples.forEach { s ->
                val x0 = left + (s.startFraction * w).toFloat()
                if (x0 > visible) return@forEach
                val x1 = minOf(left + (s.endFraction * w).toFloat() + 0.8f, visible)
                paint.color = trafficColor(s.traffic)
                canvas.drawRect(x0, traffic.top, x1, traffic.bottom, paint)
                if (s.tunnel) canvas.drawRect(x0, traffic.top, x1, traffic.bottom, hatch)
            }
        }
        // 눈부심(밤에는 가로등 없음) 줄
        rounded(canvas, glare) {
            paint.color = color(R.color.ivi_surface)
            canvas.drawRect(glare, paint)
            samples.forEach { s ->
                val x0 = left + (s.startFraction * w).toFloat()
                if (x0 > visible) return@forEach
                val x1 = minOf(left + (s.endFraction * w).toFloat() + 0.8f, visible)
                // 낮: 햇빛 드는 구간은 옅게, 정면 눈부심은 진하게
                val on = if (nightMode) s.night && !s.lit && !s.tunnel else s.glare > 0f || s.sunlit
                if (!on) return@forEach
                paint.color = when {
                    nightMode -> color(R.color.ivi_unlit)
                    s.glare > 0f -> color(R.color.ivi_sun_direct)
                    else -> color(R.color.ivi_sun)
                }
                paint.alpha = if (nightMode || s.glare > 0f) 255 else 140
                canvas.drawRect(x0, glare.top, x1, glare.bottom, paint)
                paint.alpha = 255
            }
        }
        if (scrubbable) {
            // 지금 위치: 교통 줄 위에 흰 유리 손잡이 (옅은 그림자 + 흰 원 + 파란 점)
            val x = left + (progress * w).toFloat()
            val y = traffic.centerY()
            val r = if (dragging) dp(12f) else dp(10f)
            thumbShadow.shader = android.graphics.RadialGradient(x, y + dp(1.5f), r + dp(5f),
                intArrayOf(0x33000000, 0x14000000, 0x00000000), floatArrayOf(0.55f, 0.8f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y + dp(1.5f), r + dp(5f), thumbShadow)
            canvas.drawCircle(x, y, r, thumbRing)
            canvas.drawCircle(x, y, r, thumbEdge)
            canvas.drawCircle(x, y, r * 0.42f, thumbDot)
        }
    }

    private inline fun rounded(canvas: Canvas, rect: RectF, draw: () -> Unit) {
        canvas.save()
        clip.reset()
        clip.addRoundRect(rect, rect.height() / 2, rect.height() / 2, Path.Direction.CW)
        canvas.clipPath(clip)
        draw()
        canvas.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!scrubbable) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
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
        progress = ((x - inset) / (width - 2 * inset)).toDouble().coerceIn(0.0, 1.0)
        invalidate()
        onProgressChanged?.invoke(progress)
    }

    private fun trafficColor(t: Traffic) = color(
        when (t) {
            Traffic.UNKNOWN -> R.color.ivi_traffic_unknown
            Traffic.FREE -> R.color.ivi_traffic_free
            Traffic.SLOW -> R.color.ivi_traffic_slow
            Traffic.DELAY -> R.color.ivi_traffic_delay
            Traffic.JAM -> R.color.ivi_traffic_jam
        },
    )

    /** 터널 빗금: 짙은 사선을 반복. */
    private fun hatchShader(): BitmapShader {
        val size = dp(6f).toInt().coerceAtLeast(4)
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 30, 33, 38); strokeWidth = size / 2.6f }
        c.drawLine(-1f, size + 1f, size + 1f, -1f, p)
        c.drawLine(-1f, 1f, 1f, -1f, p)
        c.drawLine(size - 1f, size + 1f, size + 1f, size - 1f, p)
        return BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
