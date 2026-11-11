package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.hyundai_sun.route.DriveKind
import com.example.hyundai_sun.route.Route
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * 주행 화면 왼쪽의 3D 장면. 차 뒤 위에서 앞을 본다.
 * 실제 경로 모양대로 굽은 도로, 실제 건물(위치·크기·높이), 실제 지형 지평선(산 능선), 실제 방향의 해.
 * 정면 눈부심 구간은 도로를 주황으로, 그늘 구간은 어둡게 칠하고, 터널 안에서는 출구 너머 햇빛을 보여 준다.
 */
class DriveSceneView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    class Frame(
        val route: Route,
        val distanceM: Double,
        /** 진행 방향 기준 해 방위(°, 오른쪽 +)와 고도(°). 해가 졌으면 null. */
        val sunRelativeDeg: Double?,
        val sunElevationDeg: Double,
        /** 해가 산·건물에 가려졌는지. */
        val sunHidden: Boolean,
        val kind: DriveKind,
        val road: List<Pair<Double, DriveKind>>,
        val tagM: Double?,
        val tagText: String?,
        val tunnelExitM: Double?,
        val exitGlare: Boolean,
    )

    var showVehicle = true
    private var frame: Frame? = null

    fun bind(frame: Frame) {
        this.frame = frame
        invalidate()
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    private val rect = RectF()

    // 카메라: 차 BACK m 뒤, camH m 위에서 수평으로 앞을 본다. camH는 차가 화면 아래쪽에 오도록 크기에 맞춰 정한다.
    private var cx = 0f
    private var hy = 0f
    private var focal = 1f
    private var camH = 12.0

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f
        hy = h * HORIZON
        focal = w * 0.52f
        camH = BACK * (h * CAR_Y - hy) / focal
    }

    // ------------------------------------------------------------ 좌표

    private var h0 = 0.0
    private var lat0 = 0.0
    private var lon0 = 0.0
    private var cosLat = 1.0

    /** 경로 위 거리 d → 차 기준 (오른쪽 m, 앞 m, 도로 방향 rad). */
    private fun base(route: Route, d: Double, out: DoubleArray) {
        val p = route.positionAtDistance(d)
        val east = (p.longitude - lon0) * 111_320 * cosLat
        val north = (p.latitude - lat0) * 111_320
        out[0] = east * cos(h0) - north * sin(h0)
        out[1] = east * sin(h0) + north * cos(h0)
        out[2] = Math.toRadians(p.headingDeg) - h0
    }

    /** 도로 기준점에서 옆으로 lateral m, 높이 h m인 점 → 화면. 카메라 너무 가까우면 false. */
    private fun proj(b: DoubleArray, lateral: Double, h: Double, out: FloatArray): Boolean {
        val x = b[0] + lateral * cos(b[2])
        val y = b[1] - lateral * sin(b[2])
        return projXY(x, y, h, out)
    }

    private fun projXY(x: Double, y: Double, h: Double, out: FloatArray): Boolean {
        val z = y + BACK
        if (z < NEAR) return false
        out[0] = (cx + focal * x / z).toFloat()
        out[1] = (hy + focal * (camH - h) / z).toFloat()
        out[2] = z.toFloat()
        return true
    }

    // ------------------------------------------------------------ 그리기

    override fun onDraw(canvas: Canvas) {
        val f = frame ?: return
        val route = f.route
        val origin = route.positionAtDistance(f.distanceM)
        h0 = Math.toRadians(origin.headingDeg)
        lat0 = origin.latitude
        lon0 = origin.longitude
        cosLat = cos(Math.toRadians(lat0))
        if (origin.inTunnel) drawTunnel(canvas, f) else drawOutside(canvas, f, origin.headingDeg)
    }

    private fun drawOutside(canvas: Canvas, f: Frame, headingDeg: Double) {
        val w = width.toFloat()
        val h = height.toFloat()
        val night = f.sunRelativeDeg == null
        fill.shader = LinearGradient(0f, 0f, 0f, hy,
            if (night) intArrayOf(0xFFDCE1E9.toInt(), 0xFFE9EDF2.toInt()) else intArrayOf(0xFFF7F9FB.toInt(), 0xFFEDF1F5.toInt()),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, hy + 2, fill)
        fill.shader = LinearGradient(0f, hy, 0f, h, intArrayOf(0xFFE6EAEE.toInt(), 0xFFF3F5F7.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, hy, w, h, fill)
        fill.shader = null

        val sun = sunPoint(f)
        if (sun != null && f.sunHidden) glow(canvas, sun[0], sun[1], dp(110f), 0x66)
        drawRidges(canvas, f, headingDeg, night)
        if (sun != null && !f.sunHidden) {
            if (sun[0] in -dp(30f)..w + dp(30f)) {
                glow(canvas, sun[0], sun[1], dp(if (f.sunElevationDeg < 6) 130f else 170f), 0x8C)
                fill.color = 0xFFFFF1D6.toInt(); canvas.drawCircle(sun[0], sun[1], dp(15f), fill)
                fill.color = 0xFFFFD28A.toInt(); canvas.drawCircle(sun[0], sun[1], dp(10f), fill)
            } else {
                // 해가 화면 밖: 그쪽 가장자리를 따뜻하게
                glow(canvas, if (sun[0] > w) w + dp(20f) else -dp(20f), sun[1].coerceIn(dp(40f), hy), dp(340f), 0x70)
            }
        }

        val route = f.route
        val portal = route.tunnels.firstOrNull { it.start > f.distanceM && it.start < f.distanceM + VIEW_M }?.start
        val farM = min(route.lengthM, portal ?: (f.distanceM + VIEW_M))
        drawRoad(canvas, f, farM)
        drawBuildings(canvas, f, farM)
        if (portal != null) drawPortal(canvas, route, portal)
        if (f.kind == DriveKind.FRONT && sun != null && !f.sunHidden) glow(canvas, sun[0], sun[1] + dp(30f), w * 0.62f, 0x48)
        drawTag(canvas, f, dark = false)
        if (showVehicle) drawCar(canvas, dark = false)
    }

    private fun sunPoint(f: Frame): FloatArray? {
        val rel = f.sunRelativeDeg ?: return null
        val r = Math.toRadians(rel)
        val e = Math.toRadians(max(f.sunElevationDeg, 0.5))
        if (cos(r) <= 0.05) return floatArrayOf(if (rel > 0) width * 2f else -width.toFloat(), hy - dp(60f))
        return floatArrayOf((cx + focal * tan(r)).toFloat(), (hy - focal * tan(e) / cos(r)).toFloat())
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Int) {
        fill.shader = RadialGradient(x, y, r, Color.argb(alpha, 255, 196, 110), Color.argb(0, 255, 196, 110), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    /** 산 능선: 지형 지평선(방위별 높이각)을 그대로 실루엣으로. 먼 안개층 + 실제 능선. */
    private fun drawRidges(canvas: Canvas, f: Frame, headingDeg: Double, night: Boolean) {
        val horizon = f.route.mountainHorizon
        val w = width.toFloat()
        val step = dp(6f)
        listOf(
            Triple(1.45, dp(10f), if (night) 0xFFD3D9E2.toInt() else 0xFFE0E5EB.toInt()),
            Triple(1.0, 0f, if (night) 0xFFC2CAD5.toInt() else 0xFFCDD4DD.toInt()),
        ).forEach { (scale, lift, color) ->
            path.reset()
            path.moveTo(0f, hy + 1)
            var x = 0f
            while (x <= w + step) {
                val rel = Math.toDegrees(atan(((x - cx) / focal).toDouble()))
                val angle = horizon?.elevationDeg(f.distanceM, headingDeg + rel) ?: 0.0
                val e = Math.toRadians(max(angle * scale, 0.25) + 0.35)
                val y = hy - (focal * tan(e) / cos(Math.toRadians(rel))).toFloat() - lift
                path.lineTo(x, min(y, hy))
                x += step
            }
            path.lineTo(w, hy + 1)
            path.close()
            fill.color = color
            canvas.drawPath(path, fill)
        }
    }

    private val ba = DoubleArray(3)
    private val bb = DoubleArray(3)
    private val p1 = FloatArray(3)
    private val p2 = FloatArray(3)
    private val p3 = FloatArray(3)
    private val p4 = FloatArray(3)

    private fun quad(b0: DoubleArray, b1: DoubleArray, l0: Double, l1: Double, h: Double, color: Int, canvas: Canvas): Boolean {
        if (!proj(b0, l0, h, p1) || !proj(b0, l1, h, p2) || !proj(b1, l1, h, p3) || !proj(b1, l0, h, p4)) return false
        path.reset()
        path.moveTo(p1[0], p1[1]); path.lineTo(p2[0], p2[1]); path.lineTo(p3[0], p3[1]); path.lineTo(p4[0], p4[1]); path.close()
        fill.color = color
        canvas.drawPath(path, fill)
        return true
    }

    private fun kindAt(f: Frame, d: Double): DriveKind {
        var k = f.kind
        for ((m, kind) in f.road) { if (m > d) break; k = kind }
        return k
    }

    /** 도로 띠: 먼 곳부터. 거리 간격은 가까울수록 촘촘하게. */
    private fun drawRoad(canvas: Canvas, f: Frame, farM: Double) {
        val route = f.route
        val ds = ArrayList<Double>()
        var d = max(0.0, f.distanceM - 12)
        var step = 3.0
        while (d < farM) { ds += d; d += step; step = min(step * 1.07, 40.0) }
        ds += farM
        for (i in ds.size - 2 downTo 0) {
            base(route, ds[i], ba); base(route, ds[i + 1], bb)
            val k = kindAt(f, ds[i])
            val far = ((ds[i] - f.distanceM) / VIEW_M).coerceIn(0.0, 1.0).toFloat()
            val color = when (k) {
                DriveKind.SHADE -> 0xFFB7C0CC.toInt()
                DriveKind.FRONT -> ColorUtils.blendARGB(0xFFD6DBE2.toInt(), 0xFFF0943C.toInt(), 0.62f - 0.25f * far)
                else -> 0xFFD6DBE2.toInt()
            }
            quad(ba, bb, -ROAD_HALF - 0.6, ROAD_HALF + 0.6, 0.0, color, canvas)
            quad(ba, bb, -ROAD_HALF - 0.6, -ROAD_HALF + 0.0, 0.01, Color.WHITE, canvas)
            quad(ba, bb, ROAD_HALF, ROAD_HALF + 0.6, 0.01, Color.WHITE, canvas)
            // 가드레일
            quad(ba, bb, -ROAD_HALF - 2.2, -ROAD_HALF - 1.9, 0.9, 0xFFB3BCC8.toInt(), canvas)
            quad(ba, bb, ROAD_HALF + 1.9, ROAD_HALF + 2.2, 0.9, 0xFFB3BCC8.toInt(), canvas)
        }
        // 차선 점선: 경로 거리에 고정해 차가 달리면 뒤로 흐른다
        var m = floor((f.distanceM - 12) / DASH_GAP) * DASH_GAP
        while (m < min(farM, f.distanceM + 500)) {
            if (m >= 0) {
                base(route, m, ba); base(route, min(m + DASH_LEN, farM), bb)
                LANES.forEach { lane -> quad(ba, bb, lane - 0.09, lane + 0.09, 0.02, 0xF2FFFFFF.toInt(), canvas) }
            }
            m += DASH_GAP
        }
    }

    private class Box(val x: Double, val y: Double, val hd: Double, val l: Double, val w: Double, val h: Double)

    /** 실제 건물: 도로 옆 가까운 것 위주, 먼 것부터. */
    private fun drawBuildings(canvas: Canvas, f: Frame, farM: Double) {
        val buildings = f.route.buildings ?: return
        val list = ArrayList<com.example.hyundai_sun.route.Buildings.Building>()
        buildings.forEachBetween(max(0.0, f.distanceM - 30), min(farM, f.distanceM + 900)) {
            // 도로를 덮는 건물(가로 폭의 절반이 도로까지 닿는 것)은 뺀다
            val gap = abs(it.lateralM) - max(it.widthM, 6.0) / 2
            if (gap > ROAD_HALF + 3 && abs(it.lateralM) < 380) list += it
        }
        list.sortBy { abs(it.alongM - f.distanceM) + abs(it.lateralM) * 0.7 }
        val boxes = list.take(MAX_BUILDINGS).map { b ->
            base(f.route, b.alongM.coerceAtMost(f.route.lengthM), ba)
            Box(ba[0] + b.lateralM * cos(ba[2]), ba[1] - b.lateralM * sin(ba[2]), ba[2], max(b.lengthM, 6.0), max(b.widthM, 6.0), b.heightM)
        }.sortedByDescending { it.y }
        val sunDir = frame?.sunRelativeDeg?.let { Math.toRadians(it) }
        val c = Array(8) { FloatArray(3) }
        val faces = arrayOf(intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(2, 3), intArrayOf(3, 0))
        boxes.forEach { b ->
            val sl = b.l / 2
            val sw = b.w / 2
            val corners = arrayOf(-sw to -sl, sw to -sl, sw to sl, -sw to sl)
            var ok = true
            for (k in 0 until 4) {
                val (u, v) = corners[k]
                val x = b.x + u * cos(b.hd) + v * sin(b.hd)
                val y = b.y - u * sin(b.hd) + v * cos(b.hd)
                ok = ok && projXY(x, y, 0.0, c[k]) && projXY(x, y, b.h, c[k + 4])
            }
            if (!ok) return@forEach
            // 차 옆·뒤 건물은 화면을 가리기만 해서 그리지 않는다
            if ((0 until 4).any { c[it][2] < BACK + 6 }) return@forEach
            val fade = (1 - ((b.y - 550) / 350)).coerceIn(0.0, 1.0) * 0.94
            val alpha = (255 * fade).toInt()
            if (alpha <= 0) return@forEach
            // 옆면: 카메라에서 먼 면부터
            faces.sortedByDescending { (i, j) -> c[i][2] + c[j][2] }.forEach { (i, j) ->
                // 면의 바깥 방향과 해 방향으로 밝기
                val mx = (c[i][0] + c[j][0]) / 2 - (c[0][0] + c[2][0]) / 2
                val lit = sunDir != null && (mx * sin(sunDir)) > 0
                fill.color = ColorUtils.setAlphaComponent(if (lit) 0xFFE6EAEF.toInt() else 0xFFCCD3DC.toInt(), alpha)
                path.reset()
                path.moveTo(c[i][0], c[i][1]); path.lineTo(c[j][0], c[j][1])
                path.lineTo(c[j + 4][0], c[j + 4][1]); path.lineTo(c[i + 4][0], c[i + 4][1]); path.close()
                canvas.drawPath(path, fill)
            }
            fill.color = ColorUtils.setAlphaComponent(0xFFF6F7F9.toInt(), alpha)
            path.reset()
            path.moveTo(c[4][0], c[4][1]); (5..7).forEach { path.lineTo(c[it][0], c[it][1]) }; path.close()
            canvas.drawPath(path, fill)
            line.color = ColorUtils.setAlphaComponent(0xFFBAC3CE.toInt(), (alpha * 0.8).toInt())
            line.strokeWidth = dp(0.8f)
            canvas.drawPath(path, line)
        }
    }

    /** 앞에 터널이 있으면 입구: 산 덩어리 + 콘크리트 면 + 어두운 아치. 그 뒤 도로는 그리지 않는다. */
    private fun drawPortal(canvas: Canvas, route: Route, startM: Double) {
        base(route, startM, ba)
        // 산 덩어리
        path.reset()
        var first = true
        for (i in 0..24) {
            val t = i / 24.0
            val lat = -90 + 180 * t
            val hgt = 34 * sin(Math.PI * t) + 6
            if (!proj(ba, lat, hgt, p1)) return
            if (first) { path.moveTo(p1[0], p1[1]); first = false } else path.lineTo(p1[0], p1[1])
        }
        proj(ba, 90.0, 0.0, p1); path.lineTo(p1[0], p1[1])
        proj(ba, -90.0, 0.0, p1); path.lineTo(p1[0], p1[1])
        path.close()
        fill.color = 0xFFC6CED8.toInt()
        canvas.drawPath(path, fill)
        // 콘크리트 면
        bb[0] = ba[0]; bb[1] = ba[1] - 0.01; bb[2] = ba[2]
        if (proj(ba, -ROAD_HALF - 5, 0.0, p1) && proj(ba, ROAD_HALF + 5, 11.0, p2)) {
            fill.color = 0xFFDDE2E8.toInt()
            canvas.drawRect(min(p1[0], p2[0]), p2[1], max(p1[0], p2[0]), p1[1], fill)
        }
        // 아치
        if (proj(ba, -ROAD_HALF - 0.5, 0.0, p1) && proj(ba, ROAD_HALF + 0.5, 0.0, p2) && proj(ba, 0.0, 8.0, p3) && proj(ba, -ROAD_HALF - 0.5, 5.0, p4)) {
            path.reset()
            path.moveTo(p1[0], p1[1])
            path.lineTo(p4[0], p4[1])
            path.quadTo(p4[0], p3[1], p3[0], p3[1])
            path.quadTo(p2[0], p3[1], p2[0], p4[1])
            path.lineTo(p2[0], p2[1])
            path.close()
            fill.color = 0xFF2A2F36.toInt()
            canvas.drawPath(path, fill)
        }
    }

    /** 터널 안: 벽·천장·조명을 실제 굽은 대로, 출구는 밝게 (출구 밖이 눈부시면 빛이 번진다). */
    private fun drawTunnel(canvas: Canvas, f: Frame) {
        canvas.drawColor(0xFF1F242B.toInt())
        val route = f.route
        val exitM = f.tunnelExitM ?: route.tunnels.firstOrNull { f.distanceM in it }?.endInclusive ?: (f.distanceM + VIEW_M)
        val farM = min(exitM, f.distanceM + VIEW_M)
        val day = f.sunRelativeDeg != null
        var exitGlow: FloatArray? = null
        // 카메라가 차 위 높이 있어서 터널 천장은 카메라보다 높게 잡는다 (차도 실제보다 크게 그린다)
        val wallH = camH + 5
        // 출구(또는 멀리 소실점) 빛
        base(route, farM, ba)
        if (proj(ba, -ROAD_HALF - 1, 0.0, p1) && proj(ba, ROAD_HALF + 1, wallH, p2)) {
            val l = min(p1[0], p2[0]); val r = max(p1[0], p2[0]); val top = p2[1]; val bottom = p1[1]
            if (exitM <= f.distanceM + VIEW_M) {
                fill.shader = LinearGradient(0f, top, 0f, bottom,
                    if (day) intArrayOf(0xFFFFF6E6.toInt(), 0xFFFFD596.toInt()) else intArrayOf(0xFF566070.toInt(), 0xFF3A4250.toInt()),
                    null, Shader.TileMode.CLAMP)
                rect.set(l, top, r, bottom)
                canvas.drawRoundRect(rect, (r - l) * 0.35f, (r - l) * 0.35f, fill)
                fill.shader = null
            }
            if (day) exitGlow = floatArrayOf((l + r) / 2, (top + bottom) / 2)
        }
        val ds = ArrayList<Double>()
        var d = max(0.0, f.distanceM - 12)
        var step = 3.0
        while (d < farM) { ds += d; d += step; step = min(step * 1.07, 30.0) }
        ds += farM
        for (i in ds.size - 2 downTo 0) {
            base(route, ds[i], ba); base(route, ds[i + 1], bb)
            val near = (1 - ((ds[i] - f.distanceM) / 400)).coerceIn(0.0, 1.0).toFloat()
            quad(ba, bb, -ROAD_HALF - 1, ROAD_HALF + 1, 0.0, ColorUtils.blendARGB(0xFF2C3139.toInt(), 0xFF363C45.toInt(), near), canvas)
            wall(canvas, -ROAD_HALF - 1, wallH, ColorUtils.blendARGB(0xFF262B32.toInt(), 0xFF2F353D.toInt(), near))
            wall(canvas, ROAD_HALF + 1, wallH, ColorUtils.blendARGB(0xFF22272E.toInt(), 0xFF2B3038.toInt(), near))
            quad(ba, bb, -ROAD_HALF - 1, ROAD_HALF + 1, wallH, 0xFF1C2026.toInt(), canvas)
        }
        // 차선과 천장 조명 (거리 고정)
        var m = floor((f.distanceM - 12) / DASH_GAP) * DASH_GAP
        while (m < farM) {
            if (m >= 0) {
                base(route, m, ba); base(route, min(m + DASH_LEN, farM), bb)
                LANES.forEach { lane -> quad(ba, bb, lane - 0.09, lane + 0.09, 0.02, 0x88C8CED6.toInt(), canvas) }
                listOf(-ROAD_HALF + 0.6, ROAD_HALF - 0.6).forEach { x ->
                    quad(ba, bb, x - 0.2, x + 0.2, wallH - 0.05, 0xD9FFD9A0.toInt(), canvas)
                }
            }
            m += DASH_GAP
        }
        // 출구 빛은 벽 위로 번지게 마지막에. 가까울수록, 출구 밖이 눈부실수록 크게.
        exitGlow?.let { (gx, gy) ->
            val near = (1 - (exitM - f.distanceM) / VIEW_M).coerceIn(0.0, 1.0).toFloat()
            val r = dp(70f + 230f * near) * (if (f.exitGlare) 1.2f else 0.8f)
            glow(canvas, gx, gy, r, ((if (f.exitGlare) 0x99 else 0x60) * (0.5f + 0.5f * near)).toInt())
        }
        drawTag(canvas, f, dark = true)
        if (showVehicle) drawCar(canvas, dark = true)
    }

    private fun wall(canvas: Canvas, lateral: Double, height: Double, color: Int) {
        if (!proj(ba, lateral, 0.0, p1) || !proj(bb, lateral, 0.0, p2) || !proj(bb, lateral, height, p3) || !proj(ba, lateral, height, p4)) return
        path.reset()
        path.moveTo(p1[0], p1[1]); path.lineTo(p2[0], p2[1]); path.lineTo(p3[0], p3[1]); path.lineTo(p4[0], p4[1]); path.close()
        fill.color = color
        canvas.drawPath(path, fill)
    }

    /** 도로 위 표시: 눈부심 시작 지점(주황) 또는 터널 출구(흰색). */
    private fun drawTag(canvas: Canvas, f: Frame, dark: Boolean) {
        val m = f.tagM ?: return
        val label = f.tagText ?: return
        if (m < f.distanceM + 15) return
        base(f.route, m, ba)
        if (!proj(ba, 0.0, if (dark) 8.5 else 0.0, p1)) return
        text.textSize = dp(14f)
        val tw = text.measureText(label)
        val padX = dp(12f)
        val hgt = dp(30f)
        val x = p1[0]
        val bottom = p1[1] - dp(10f)
        rect.set(x - tw / 2 - padX, bottom - hgt, x + tw / 2 + padX, bottom)
        val bg = if (dark) Color.WHITE else 0xFFE8731A.toInt()
        fill.color = Color.argb(if (dark) 0x30 else 0x55, if (dark) 0 else 232, if (dark) 0 else 115, if (dark) 0 else 26)
        canvas.drawRoundRect(rect.left, rect.top + dp(3f), rect.right, rect.bottom + dp(3f), hgt / 2, hgt / 2, fill)
        fill.color = bg
        canvas.drawRoundRect(rect, hgt / 2, hgt / 2, fill)
        path.reset()
        path.moveTo(x - dp(6f), bottom - 1); path.lineTo(x + dp(6f), bottom - 1); path.lineTo(x, bottom + dp(6f)); path.close()
        canvas.drawPath(path, fill)
        text.color = if (dark) 0xFF15181D.toInt() else Color.WHITE
        canvas.drawText(label, x, rect.centerY() - (text.descent() + text.ascent()) / 2, text)
    }

    /** 내 차: 뒤에서 본 흰 차. 실제보다 크게. */
    private fun drawCar(canvas: Canvas, dark: Boolean) {
        val w = width * 0.2f
        val x = cx
        val bottom = height * CAR_Y + w * 0.12f
        val body = if (dark) 0xFFE6E9EE.toInt() else Color.WHITE
        val edge = if (dark) 0xFF8E97A4.toInt() else 0xFFCFD5DE.toInt()
        fill.shader = RadialGradient(x, bottom, w * 0.62f, Color.argb(0x40, 20, 30, 50), Color.argb(0, 20, 30, 50), Shader.TileMode.CLAMP)
        canvas.save(); canvas.scale(1f, 0.16f, x, bottom); canvas.drawCircle(x, bottom, w * 0.62f, fill); canvas.restore()
        fill.shader = null
        line.strokeWidth = dp(1.5f)
        line.color = edge
        // 아래 차체
        rect.set(x - w / 2, bottom - w * 0.46f, x + w / 2, bottom - w * 0.02f)
        fill.color = body; canvas.drawRoundRect(rect, w * 0.13f, w * 0.13f, fill); canvas.drawRoundRect(rect, w * 0.13f, w * 0.13f, line)
        // 위 캐빈
        rect.set(x - w * 0.36f, bottom - w * 0.68f, x + w * 0.36f, bottom - w * 0.40f)
        canvas.drawRoundRect(rect, w * 0.1f, w * 0.1f, fill); canvas.drawRoundRect(rect, w * 0.1f, w * 0.1f, line)
        rect.set(x - w * 0.3f, bottom - w * 0.635f, x + w * 0.3f, bottom - w * 0.455f)
        fill.color = 0xFF2B3442.toInt(); canvas.drawRoundRect(rect, w * 0.06f, w * 0.06f, fill)
        // 후미등
        fill.color = 0xFFE5484D.toInt()
        canvas.drawRect(x - w * 0.45f, bottom - w * 0.33f, x - w * 0.22f, bottom - w * 0.30f, fill)
        canvas.drawRect(x + w * 0.22f, bottom - w * 0.33f, x + w * 0.45f, bottom - w * 0.30f, fill)
        rect.set(x - w * 0.14f, bottom - w * 0.18f, x + w * 0.14f, bottom - w * 0.11f)
        fill.color = if (dark) 0xFFD5D9DF.toInt() else 0xFFEEF0F3.toInt(); canvas.drawRoundRect(rect, dp(3f), dp(3f), fill)
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private companion object {
        const val HORIZON = 0.36f
        /** 차 뒷바퀴가 놓이는 화면 높이 비율. */
        const val CAR_Y = 0.9f
        const val BACK = 18.0
        const val NEAR = 2.0
        const val VIEW_M = 1500.0
        const val ROAD_HALF = 5.6
        val LANES = listOf(-1.87, 1.87)
        const val DASH_GAP = 16.0
        const val DASH_LEN = 7.0
        const val MAX_BUILDINGS = 220
    }
}
