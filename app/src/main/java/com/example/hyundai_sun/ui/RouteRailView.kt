package com.example.hyundai_sun.ui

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
import com.example.hyundai_sun.route.DriveKind
import com.example.hyundai_sun.route.RouteSample
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 주행 화면 오른쪽 세로 경로 막대 (작은 지도 대신). 아래가 지나온 길, 위가 도착. 파란 원이 내 차.
 * 앞길은 파란 선, 터널은 짙은 회색, 햇빛 드는 구간은 노랑(옆창)·주황(정면)으로 칠하고,
 * 해가 드는 쪽(왼쪽·오른쪽) 옆에 짧은 띠를 붙인다. 다음 햇빛은 "1분 뒤 · 왼쪽 창 햇빛" 처럼 글로.
 * 위아래로 끌면 경로 위 그 지점으로 옮긴다 ([onSeek]).
 */
class RouteRailView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 햇빛 구간 (경로 비율 0~1, 종류). */
    data class Sun(val from: Double, val to: Double, val kind: DriveKind)

    /** 끄는 동안 (경로 비율, 아직 끄는 중인지). */
    var onSeek: ((Double, Boolean) -> Unit)? = null

    private var samples: List<RouteSample> = emptyList()
    private var progress = 0.0
    private var suns: List<Sun> = emptyList()
    private var label: String? = null
    private var labelKind: DriveKind? = null
    private var dragging = false

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F2329.toInt(); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val rect = RectF()
    private val path = Path()

    fun bind(samples: List<RouteSample>, progress: Double, suns: List<Sun>, label: String?, labelKind: DriveKind?) {
        val p = progress.coerceIn(0.0, 1.0)
        if (samples == this.samples && p == this.progress && suns == this.suns && label == this.label) return
        this.samples = samples; this.progress = p; this.suns = suns; this.label = label; this.labelKind = labelKind
        contentDescription = label ?: "경로 진행"
        invalidate()
    }

    private val railX get() = width - dp(20f)
    private val railTop get() = dp(12f)
    private val railBottom get() = height - dp(14f)
    private fun y(f: Double) = (railBottom - (railBottom - railTop) * f).toFloat()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // 막대 둘레(오른쪽 64dp)만 잡는다: 왼쪽 빈 곳은 아래 화면으로 넘긴다
        if (e.actionMasked == MotionEvent.ACTION_DOWN && e.x < railX - dp(44f)) return false
        val f = ((railBottom - e.y) / (railBottom - railTop)).toDouble().coerceIn(0.0, 1.0)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                progress = f; invalidate()
                onSeek?.invoke(f, true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                onSeek?.invoke(f, false)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val x = railX
        val top = railTop; val bottom = railBottom
        val tw = dp(6f)

        // 흰 테두리, 지나온 길(회색), 앞길(파랑)
        line.strokeWidth = tw + dp(4f); line.color = Color.WHITE
        canvas.drawLine(x, top, x, bottom, line)
        line.strokeWidth = tw
        line.color = 0xFFB9C0CA.toInt(); canvas.drawLine(x, y(progress), x, bottom, line)
        line.color = 0xFF3E7BFA.toInt(); canvas.drawLine(x, top, x, y(progress), line)
        line.strokeCap = Paint.Cap.BUTT
        // 터널
        line.color = 0xFF4A515C.toInt()
        for (s in samples) if (s.tunnel) {
            val a = max(s.startFraction, progress); val b = s.endFraction
            if (b > a) canvas.drawLine(x, y(b), x, y(a), line)
        }
        // 햇빛: 막대 위를 칠하고, 해가 드는 쪽 옆에 짧은 띠
        val off = tw / 2 + dp(4f); val bw = dp(4f)
        for (sn in suns) {
            val a = max(sn.from, progress); val b = min(sn.to, 1.0)
            if (b <= a) continue
            val c = if (sn.kind == DriveKind.FRONT) 0xFFE8731A.toInt() else 0xFFF5B335.toInt()
            line.color = c; canvas.drawLine(x, y(b), x, y(a), line)
            fill.color = c
            val left = sn.kind == DriveKind.LEFT || sn.kind == DriveKind.FRONT || sn.kind == DriveKind.AHEAD
            val right = sn.kind == DriveKind.RIGHT || sn.kind == DriveKind.FRONT || sn.kind == DriveKind.AHEAD
            if (left) { rect.set(x - off - bw, y(b), x - off, y(a)); canvas.drawRoundRect(rect, bw / 2, bw / 2, fill) }
            if (right) { rect.set(x + off, y(b), x + off + bw, y(a)); canvas.drawRoundRect(rect, bw / 2, bw / 2, fill) }
        }
        line.strokeCap = Paint.Cap.ROUND

        // 다음 햇빛 글 (유리 알약 안): 그 구간 시작 높이
        label?.let { t ->
            val next = suns.firstOrNull { it.to > progress }
            val ly = (next?.let { y(max(it.from, progress)) } ?: y(progress)).coerceIn(top + dp(14f), bottom - dp(14f))
            text.textSize = sp(13f)
            val sunR = dp(6f)
            val tw2 = text.measureText(t)
            val right = x - off - bw - dp(8f)
            val left = right - (tw2 + sunR * 2 + dp(24f))
            rect.set(left, ly - dp(14f), right, ly + dp(14f))
            fill.color = 0xEBFFFFFF.toInt(); canvas.drawRoundRect(rect, dp(14f), dp(14f), fill)
            fill.style = Paint.Style.STROKE; fill.strokeWidth = dp(1f); fill.color = 0x14000000
            canvas.drawRoundRect(rect, dp(14f), dp(14f), fill); fill.style = Paint.Style.FILL
            drawSun(canvas, left + dp(10f) + sunR, ly, sunR, if (labelKind == DriveKind.FRONT) 0xFFE8731A.toInt() else 0xFFF5A623.toInt())
            canvas.drawText(t, left + dp(16f) + sunR * 2, ly + text.textSize * 0.36f, text)
        }

        // 내 차
        val cy = y(progress)
        val r = if (dragging) dp(13f) else dp(11f)
        fill.color = Color.WHITE; canvas.drawCircle(x, cy, r + dp(2.5f), fill)
        fill.color = 0xFF2F6FED.toInt(); canvas.drawCircle(x, cy, r, fill)
        fill.color = Color.WHITE
        path.reset()
        path.moveTo(x, cy - r * 0.55f); path.lineTo(x + r * 0.42f, cy + r * 0.45f); path.lineTo(x, cy + r * 0.22f); path.lineTo(x - r * 0.42f, cy + r * 0.45f); path.close()
        canvas.drawPath(path, fill)
    }

    private fun drawSun(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        fill.color = color
        c.drawCircle(x, y, r * 0.55f, fill)
        fill.strokeWidth = dp(1.5f); fill.style = Paint.Style.STROKE; fill.strokeCap = Paint.Cap.ROUND
        for (k in 0 until 8) {
            val a = Math.PI * k / 4
            val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
            c.drawLine(x + cs * r * 0.85f, y + sn * r * 0.85f, x + cs * r * 1.2f, y + sn * r * 1.2f, fill)
        }
        fill.style = Paint.Style.FILL
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    companion object {
        /** 남은 초를 "지금" / "30초 뒤" / "1분 뒤" 로. */
        fun whenText(s: Double): String = when {
            s < 5 -> "지금"
            s < 60 -> "${max(10, (s / 10).roundToInt() * 10)}초 뒤"
            else -> "${(s / 60).roundToInt()}분 뒤"
        }

        /** 햇빛 종류를 짧은 말로. */
        fun sideText(kind: DriveKind?): String? = when (kind) {
            DriveKind.FRONT -> "정면 눈부심"
            DriveKind.AHEAD -> "앞유리 햇빛"
            DriveKind.LEFT -> "왼쪽 창 햇빛"
            DriveKind.RIGHT -> "오른쪽 창 햇빛"
            else -> null
        }
    }
}
