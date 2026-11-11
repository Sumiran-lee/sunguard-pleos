package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.example.hyundai_sun.cabin.CabinSun
import com.example.hyundai_sun.cabin.ShadePlan
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.Window
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** 주행 화면 오른쪽: 위에서 본 차. 좌석마다 햇빛 색, 햇빛이 드는 창, 해 방향 화살표. */
class CabinTopView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var seats: Set<Seat> = emptySet()
    private var cabin: CabinSun? = null
    private var occupied: Set<Seat> = emptySet()
    private var sunVisible = false
    private var shade: ShadePlan = ShadePlan.NONE

    /** shade: 올린 블라인드와 스마트 비전 루프 상태 (차가 실제로 움직이지 않아도 화면에는 보여 준다). */
    fun bind(seats: Set<Seat>, cabin: CabinSun, occupied: Set<Seat>, sunVisible: Boolean, shade: ShadePlan = ShadePlan.NONE) {
        this.seats = seats
        this.cabin = cabin
        this.occupied = occupied
        this.sunVisible = sunVisible
        this.shade = shade
        invalidate()
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val cabin = cabin ?: return
        val rows = if (seats.any { it.name.startsWith("THIRD") }) 3 else 2
        // 설계 좌표: 폭 120, 길이 (2열 282 / 3열 340). 화면에 맞춰 축소.
        val carW = 120f
        val carL = if (rows == 3) 336f else 282f
        val margin = 64f // 해 화살표 자리
        val s = min(width / (carW + margin * 2), height / (carL + margin * 1.2f))
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(s, s)
        canvas.translate(-carW / 2, -carL / 2)
        stroke.strokeWidth = 2f
        dashed.strokeWidth = 1.5f
        dashed.pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)

        // 해 화살표 (차 중심으로 들어오는 평행선 셋)
        val rel = Math.toRadians(cabin.relativeBearingDeg)
        if (sunVisible) {
            val dx = sin(rel).toFloat(); val dy = -cos(rel).toFloat()
            val px = -dy; val py = dx
            val ccx = carW / 2; val ccy = carL * 0.5f
            stroke.color = SUN
            stroke.strokeWidth = 3f
            for (o in listOf(-30f, 0f, 30f)) {
                val sx = ccx + dx * 128 + px * o; val sy = ccy + dy * (carL * 0.5f + 40) + py * o
                val ex = ccx + dx * 88 + px * o; val ey = ccy + dy * (carL * 0.5f + 6) + py * o
                canvas.drawLine(sx, sy, ex, ey, stroke)
                path.reset()
                path.moveTo(ex - dx * 9 + px * 6, ey - dy * 9 + py * 6); path.lineTo(ex, ey); path.lineTo(ex - dx * 9 - px * 6, ey - dy * 9 - py * 6)
                canvas.drawPath(path, stroke)
            }
            stroke.strokeWidth = 2f
        }

        // 차체
        rect.set(0f, 0f, carW, carL)
        fill.color = 0xFFFFFFFF.toInt(); canvas.drawRoundRect(rect, 48f, 48f, fill)
        stroke.color = 0xFFCFD5DE.toInt(); canvas.drawRoundRect(rect, 48f, 48f, stroke)

        val lit = cabin.seats.values.filter { it.exposure == SunExposure.GLARE || it.exposure == SunExposure.DIRECT }.mapNotNull { it.window }.toSet()
        val glass = 0xFFDFE6EE.toInt()
        // 앞유리
        path.reset(); path.moveTo(12f, 72f); path.quadTo(60f, 46f, 108f, 72f); path.lineTo(101f, 88f); path.quadTo(60f, 70f, 19f, 88f); path.close()
        fill.color = if (Window.WINDSHIELD in lit) SUN else glass; canvas.drawPath(path, fill)
        // 뒷유리
        val rb = carL - 32f
        path.reset(); path.moveTo(20f, rb); path.quadTo(60f, rb + 16f, 100f, rb); path.lineTo(96f, rb - 12f); path.quadTo(60f, rb, 24f, rb - 12f); path.close()
        fill.color = if (Window.REAR_GLASS in lit) SUN else glass; canvas.drawPath(path, fill)
        // 옆창 (열마다)
        val rowY = rowCenters(rows, carL)
        rowY.forEachIndexed { i, y ->
            val row = i + 1
            for (left in listOf(true, false)) {
                val w = Window.side(left, row)
                if (left) rect.set(2f, y - 26f, 8f, y + 24f) else rect.set(carW - 8f, y - 26f, carW - 2f, y + 24f)
                fill.color = if (w in lit) SUN else glass
                canvas.drawRoundRect(rect, 3f, 3f, fill)
                if (w in shade.blinds) drawBlind(canvas, left, y)
            }
        }
        // 핸들
        stroke.color = 0xFF9AA1AC.toInt(); canvas.drawCircle(36f, rowY[0] - 26f, 9f, stroke)
        // 좌석
        fun seat(seat: Seat, x: Float, y: Float) {
            if (seat !in seats) return
            rect.set(x - 17f, y - 19f, x + 17f, y + 19f)
            val e = cabin.seats[seat]?.exposure
            if (seat !in occupied) {
                fill.color = 0xFFFFFFFF.toInt(); canvas.drawRoundRect(rect, 10f, 10f, fill)
                dashed.color = 0xFFC3CAD4.toInt(); canvas.drawRoundRect(rect, 10f, 10f, dashed)
                return
            }
            fill.color = seatColor(e); canvas.drawRoundRect(rect, 10f, 10f, fill)
            fill.color = 0xBFFFFFFF.toInt(); canvas.drawCircle(x, y - 4f, 6f, fill)
        }
        seat(Seat.DRIVER, 36f, rowY[0]); seat(Seat.PASSENGER, 84f, rowY[0])
        val three = Seat.REAR_CENTER in seats
        if (three) { seat(Seat.REAR_LEFT, 28f, rowY[1]); seat(Seat.REAR_CENTER, 60f, rowY[1]); seat(Seat.REAR_RIGHT, 92f, rowY[1]) }
        else { seat(Seat.REAR_LEFT, 36f, rowY[1]); seat(Seat.REAR_RIGHT, 84f, rowY[1]) }
        if (rows == 3) {
            if (Seat.THIRD_CENTER in seats) { seat(Seat.THIRD_LEFT, 28f, rowY[2]); seat(Seat.THIRD_CENTER, 60f, rowY[2]); seat(Seat.THIRD_RIGHT, 92f, rowY[2]) }
            else { seat(Seat.THIRD_LEFT, 36f, rowY[2]); seat(Seat.THIRD_RIGHT, 84f, rowY[2]) }
        }
        canvas.restore()
    }

    /** 올린 블라인드: 창 안쪽에 주름 진 가림막. */
    private fun drawBlind(canvas: Canvas, left: Boolean, y: Float) {
        val x0 = if (left) 9f else carWidth - 19f
        rect.set(x0, y - 27f, x0 + 10f, y + 25f)
        fill.color = BLIND
        canvas.drawRoundRect(rect, 3f, 3f, fill)
        stroke.color = BLIND_PLEAT
        stroke.strokeWidth = 1.2f
        var py = y - 22f
        while (py < y + 22f) { canvas.drawLine(x0 + 2f, py, x0 + 8f, py, stroke); py += 5f }
        stroke.strokeWidth = 2f
    }

    private val carWidth = 120f

    private fun rowCenters(rows: Int, carL: Float) = if (rows == 3) listOf(126f, 190f, 252f) else listOf(126f, 192f).map { it * carL / 282f }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    companion object {
        const val SUN = 0xFFF3AC45.toInt()
        const val GLARE = 0xFFE8731A.toInt()
        const val SHADE = 0xFFC9D0DA.toInt()
        private const val BLIND = 0xFF5D6673.toInt()
        private const val BLIND_PLEAT = 0xFF8C95A1.toInt()

        fun seatColor(e: SunExposure?) = when (e) {
            SunExposure.GLARE -> GLARE
            SunExposure.DIRECT -> SUN
            else -> SHADE
        }
    }
}
