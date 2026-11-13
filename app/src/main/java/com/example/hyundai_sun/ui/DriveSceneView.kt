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
import kotlin.math.ceil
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
    /** true 면 길·하늘은 그리지 않고 안내 표지(태그)만 그린다: 뒤에 GL 세계가 깔릴 때. */
    var overlayOnly = false
        set(value) { if (field != value) { field = value; invalidate() } }
    /** true 면 GL 세계가 산 터널(실제 3D 굴)까지 그린다: 터널 안에서도 2D 터널 그림을 덮지 않는다. */
    var worldTunnels = false
    /** 길 위 주황 말풍선 ("출구 160 m", "여기부터 정면 눈부심") 표시. */
    var showTags = false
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
    /** 차가 있는 곳의 길 높이 (지하차도로 내려가면 음수). 카메라도 같이 내려간다. */
    private var camLift = 0.0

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

    /** 경로 위 거리 d → 차 기준 (오른쪽 m, 앞 m, 도로 방향 rad, 길 높이 m). */
    private var smoothRoute: Route? = null
    private var smooth: SmoothPath? = null
    private val pt = DoubleArray(2)

    /** 모서리를 둥글린 경로 위 점: (위도, 경도, 방향 rad). 길·차·건물·터널 모두 이 선을 기준으로 그린다. */
    private fun smoothPose(route: Route, d: Double): DoubleArray {
        if (smoothRoute !== route) { smoothRoute = route; smooth = SmoothPath(route) }
        val sp = smooth!!
        sp.point(d, pt)
        return doubleArrayOf(pt[0], pt[1], sp.heading(d))
    }

    private fun base(route: Route, d: Double, out: DoubleArray) {
        val (lat, lon, heading) = smoothPose(route, d)
        val east = (lon - lon0) * 111_320 * cosLat
        val north = (lat - lat0) * 111_320
        out[0] = east * cos(h0) - north * sin(h0)
        out[1] = east * sin(h0) + north * cos(h0)
        out[2] = heading - h0
        out[3] = elevAt(route, d)
    }

    /** 도로 기준점에서 옆으로 lateral m, 높이 h m인 점 → 화면. 카메라 너무 가까우면 false. */
    private fun proj(b: DoubleArray, lateral: Double, h: Double, out: FloatArray): Boolean {
        val x = b[0] + lateral * cos(b[2])
        val y = b[1] - lateral * sin(b[2])
        return projXY(x, y, h + b[3], out)
    }

    private fun projXY(x: Double, y: Double, h: Double, out: FloatArray): Boolean {
        val z = y + BACK
        if (z < NEAR) return false
        out[0] = (cx + focal * x / z).toFloat()
        out[1] = (hy + focal * (camH + camLift - h) / z).toFloat()
        out[2] = z.toFloat()
        return true
    }

    // ------------------------------------------------------------ 그리기

    override fun onDraw(canvas: Canvas) {
        val f = frame ?: return
        val route = f.route
        val origin = route.positionAtDistance(f.distanceM)
        // 카메라도 그리는 길과 같은 부드러운 선 위에 둔다 (안 그러면 굽은 길에서 차가 길 밖으로 살짝 밀려 보인다)
        val pose = smoothPose(route, f.distanceM)
        h0 = pose[2]
        lat0 = pose[0]
        lon0 = pose[1]
        cosLat = cos(Math.toRadians(lat0))
        camLift = elevAt(route, f.distanceM)
        // 산 터널·지하차도(박스형) 안은 터널 화면. 고가 아래(건물 통과로)는 바깥 화면에 머리 위 구조물을 그린다.
        val inside = route.coverAt(f.distanceM)
        // 3D 세계가 지하차도 벽·천장까지 그리므로 지하차도에서도 태그만. 긴 터널만 2D 터널 그림으로
        if (overlayOnly && (inside != Route.Cover.TUNNEL || worldTunnels)) { drawTag(canvas, f, dark = false); return }
        if (inside == Route.Cover.TUNNEL || inside == Route.Cover.UNDERPASS) drawTunnel(canvas, f) else drawOutside(canvas, f, Math.toDegrees(pose[2]))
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
        val portal = route.tunnels.withIndex().firstOrNull { (i, t) ->
            route.coverOf(i) == Route.Cover.TUNNEL && t.start > f.distanceM && t.start < f.distanceM + VIEW_M
        }?.value?.start
        val farM = min(route.lengthM, portal ?: (f.distanceM + VIEW_M))
        drawRoad(canvas, f, farM)
        drawBuildings(canvas, f, farM)
        drawCovers(canvas, f, farM)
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
        // 실제 지형 높이 한 겹만 그린다 (예전에는 같은 모양을 1.45배 키운 옅은 겹을 뒤에 깔아 산이 두 개처럼 보였다)
        listOf(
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

    private val ba = DoubleArray(4)
    private val bb = DoubleArray(4)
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
        while (d < farM) { ds += d; d += step; step = min(step * 1.07, 20.0) }
        ds += farM
        val near = nearPath(route, f.distanceM, farM)
        for (i in ds.size - 2 downTo 0) {
            if (comesBack(route, ds[i], f.distanceM, near)) continue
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
            if (m >= 0 && !comesBack(route, m, f.distanceM, near)) {
                base(route, m, ba); base(route, min(m + DASH_LEN, farM), bb)
                LANES.forEach { lane -> quad(ba, bb, lane - 0.09, lane + 0.09, 0.02, 0xF2FFFFFF.toInt(), canvas) }
            }
            m += DASH_GAP
        }
    }

    /** 바로 앞 [NEAR_AHEAD_M] 길의 점들 (차 기준 x, y). */
    private fun nearPath(route: Route, distanceM: Double, farM: Double): List<DoubleArray> {
        val pts = ArrayList<DoubleArray>()
        var d = max(0.0, distanceM - 12)
        val end = min(farM, distanceM + NEAR_AHEAD_M)
        while (d <= end) { val b = DoubleArray(4); base(route, d, b); pts += b; d += 10.0 }
        return pts
    }

    /**
     * 경로가 블록을 돌거나 나들목에서 되돌아와, 나중에 지날 구간이 지금 달리는 길 바로 옆을 지나는지.
     * 그런 구간은 지금 길 옆에 "또 하나의 도로"처럼 보여 헷갈리므로 그리지 않는다. 가까워지면(앞 NEAR_AHEAD_M 안) 보통대로 그린다.
     */
    private fun comesBack(route: Route, d: Double, distanceM: Double, near: List<DoubleArray>): Boolean {
        if (d <= distanceM + NEAR_AHEAD_M) return false
        base(route, d, bb)
        return near.any { p -> val dx = p[0] - bb[0]; val dy = p[1] - bb[1]; dx * dx + dy * dy < COMES_BACK_M * COMES_BACK_M }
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
            // 지붕은 카메라보다 낮을 때만 보인다. 높은 건물은 아래에서 올려다보는 셈이라 지붕을 그리면 뒤집힌 판처럼 이상하게 보인다.
            if (b.h >= camH + camLift - 0.5) return@forEach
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

    /**
     * 지하차도·건물 통과로: 도로 위를 가로지르는 구조물. 면마다 도로 곡선을 따라 3m 간격으로 이은 한 덩어리로 그린다
     * (조각조각 네모로 그리면 이음매가 보이고 곡선이 각져 보인다).
     * 지하차도: 높이 6.5m 상판(윗면·옆 두께·난간)과 굵은 교각. 카메라가 상판보다 높아 윗면이 보인다.
     *   차가 들어가면 차 뒤쪽 상판은 그리지 않는다 (안 그러면 차가 다리 위에 올라탄 것처럼 보인다).
     * 건물 통과로: 양옆이 막힌 통로 위에 건물을 얹는다 (천장은 카메라보다 높게).
     */
    private fun drawCovers(canvas: Canvas, f: Frame, farM: Double) {
        val route = f.route
        val covers = route.tunnels.withIndex()
            .filter { (i, t) ->
                val kind = route.coverOf(i)
                val after = if (kind == Route.Cover.UNDERPASS) UNDERPASS_RAMP_M else 0.0  // 지하차도는 나와서 올라가는 옹벽까지
                kind != Route.Cover.TUNNEL && t.endInclusive + after > f.distanceM - 12 && t.start < farM
            }
            .sortedByDescending { it.value.start }
        for ((i, t) in covers) {
            if (route.coverOf(i) == Route.Cover.BUILDING) drawBuildingPassage(canvas, f, t, farM)
            else drawUnderpass(canvas, f, t, farM)
        }
    }

    /**
     * 지하차도 (박스형). 실제처럼 길 자체가 내려간다 (elevAt): 입구 앞 UNDERPASS_RAMP_M 동안 땅 아래 UNDERPASS_DEPTH_M까지
     * 내려가고, 지하차도를 지나면 같은 길이로 다시 올라온다. 카메라도 차를 따라 내려간다.
     *  - 내려간 길 양옆은 콘크리트 옹벽 (길 높이 → 땅 높이), 위 가장자리에 갓돌과 난간.
     *  - 입구는 땅 높이까지 올라오는 콘크리트 벽에 뚫린 네모난 구멍. 박스 지붕은 땅이고, 그 위로 다른 길이 지나간다.
     * 차가 박스 안에 들어가면 터널 화면(drawTunnel)으로 바뀐다.
     */
    private fun drawUnderpass(canvas: Canvas, f: Frame, t: ClosedFloatingPointRange<Double>, farM: Double) {
        val route = f.route
        val s = t.start
        val e = t.endInclusive
        val ramp = UNDERPASS_RAMP_M
        val wall = ROAD_HALF + 2.6                 // 옹벽 (가드레일 바깥)
        val depth = { d: Double -> -elevAt(route, d) }   // 그 지점 길이 땅보다 얼마나 아래인지

        // 1) 출구 쪽 오르막 옹벽 (멀리 있으니 먼저)
        if (e < farM && e + ramp > f.distanceM - 12) cutWalls(route, steps(max(e, f.distanceM - 12), min(e + ramp, farM)), wall, depth, f, canvas)
        if (s < f.distanceM + 1) return
        // 2) 박스 지붕 = 땅. 배경 땅과 같은 그라데이션으로 칠해 이음매 없이 이어지게 한다.
        val roofEnd = min(e, farM)
        fill.shader = LinearGradient(0f, hy, 0f, height.toFloat(), 0xFFE6EAEE.toInt(), 0xFFF3F5F7.toInt(), Shader.TileMode.CLAMP)
        strip(route, steps(s, roofEnd), -wall - 0.6, UNDERPASS_DEPTH_M, wall + 0.6, UNDERPASS_DEPTH_M, 0, canvas, fogged = false, keepShader = true)
        fill.shader = null
        // 지붕 양옆에도 옹벽 위와 같은 갓돌·난간을 이어서, 내리막 옹벽 → 지붕 → 오르막 옹벽이 곡선을 따라 한 구조물로 보이게
        val roofDs = steps(s, roofEnd)
        for (side in doubleArrayOf(-1.0, 1.0)) {
            strip(route, roofDs, side * wall, UNDERPASS_DEPTH_M, side * (wall + 0.6), UNDERPASS_DEPTH_M, 0xFFEDF0F3.toInt(), canvas)
            railing(route, roofDs, side * (wall + 0.3), { UNDERPASS_DEPTH_M }, canvas)
        }
        // 지붕이 끝나는 곳(출구 위): 가로 갓돌과 난간 → 그 너머 올라오는 길이 출구라는 게 보인다
        if (e < farM) {
            base(route, e, bb)
            strip(route, listOf(e, e + 0.8), -wall - 0.3, UNDERPASS_DEPTH_M + 0.6, wall + 0.3, UNDERPASS_DEPTH_M + 0.6, 0xFFEDF0F3.toInt(), canvas)
            face(bb, -wall - 0.3, wall + 0.3, UNDERPASS_DEPTH_M, UNDERPASS_DEPTH_M + 0.6, fog(0xFFC9D0D8.toInt(), bb), canvas)
            railing(route, listOf(e + 0.4, e + 0.41), 0.0, { UNDERPASS_DEPTH_M + 0.6 }, canvas, across = wall + 0.3)
        }
        // 3) 입구 앞 내리막 옹벽
        cutWalls(route, steps(max(s - ramp, f.distanceM - 12), s), wall, depth, f, canvas)

        // 4) 입구: 콘크리트 벽에 위 모서리를 비스듬히 깎은(헌치) 구멍. 구멍 안으로 안쪽 벽·바닥·조명이 깊이 따라 보인다.
        base(route, s, ba)
        val top = UNDERPASS_DEPTH_M
        val open = ROAD_HALF + 0.4
        val openH = top - 1.2
        val haunch = 0.9
        val hole = Path()
        val corners = arrayOf(doubleArrayOf(-open, 0.0), doubleArrayOf(-open, openH - haunch), doubleArrayOf(-open + haunch, openH),
            doubleArrayOf(open - haunch, openH), doubleArrayOf(open, openH - haunch), doubleArrayOf(open, 0.0))
        var ok = true
        corners.forEachIndexed { i, (l, h) ->
            if (!proj(ba, l, h, p1)) ok = false
            else if (i == 0) hole.moveTo(p1[0], p1[1]) else hole.lineTo(p1[0], p1[1])
        }
        hole.close()
        if (ok) {
            canvas.save()
            canvas.clipPath(hole)
            canvas.drawColor(0xFF1B1F24.toInt())
            val inDs = steps(s, e)
            // 안쪽 벽: 입구 쪽은 밝게(바깥 빛), 안으로 갈수록 어둡게
            for (side in doubleArrayOf(-1.0, 1.0)) {
                var a = s
                while (a < e) {
                    val b = min(a + 4, e)
                    val k = smooth(((a - s) / 30).coerceIn(0.0, 1.0)).toFloat()
                    strip(route, listOf(a, b + 0.3), side * open, 0.0, side * open, openH,
                        ColorUtils.blendARGB(if (side < 0) 0xFF8C949E.toInt() else 0xFF7F8792.toInt(), 0xFF23282E.toInt(), k), canvas, fogged = false)
                    a = b
                }
            }
            // 바닥: 입구 쪽은 들어온 햇빛으로 밝고, 안으로 갈수록 어둡게
            var fa = s
            while (fa < e) {
                val fb = min(fa + 4, e)
                val k = smooth(((fa - s) / 30).coerceIn(0.0, 1.0)).toFloat()
                strip(route, listOf(fa, fb + 0.3), -open, 0.0, open, 0.0, ColorUtils.blendARGB(0xFF9AA1AA.toInt(), 0xFF2E343B.toInt(), k), canvas, fogged = false)
                fa = fb
            }
            var m = s + 2
            while (m < e - 2) {
                val dash = listOf(m, min(m + DASH_LEN, e))
                LANES.forEach { lane -> strip(route, dash, lane - 0.09, 0.02, lane + 0.09, 0.02, 0x80C8CED6.toInt(), canvas, fogged = false) }
                m += DASH_GAP
            }
            // 벽 위쪽 조명 줄 (양쪽)
            fill.color = 0xFFFFE9C2.toInt()
            var k = s + 2
            while (k < e - 1) {
                base(route, k, bb)
                for (x in doubleArrayOf(-open + 0.05, open - 0.05)) {
                    if (proj(bb, x, openH - 0.5, p3) && proj(bb, x, openH - 0.5, p4)) {
                        val r = max(1.2f, (focal * 0.22 / p3[2]).toFloat())
                        rect.set(p3[0] - r, p3[1] - r * 0.45f, p3[0] + r, p3[1] + r * 0.45f)
                        canvas.drawRoundRect(rect, r, r, fill)
                    }
                }
                k += 4
            }
            base(route, e, bb)
            if (proj(bb, -open, 0.0, p3) && proj(bb, open, openH, p4)) {
                fill.color = if (f.sunElevationDeg > 0) 0xFFF6EFE2.toInt() else 0xFF4A5260.toInt()
                canvas.drawRect(min(p3[0], p4[0]), min(p3[1], p4[1]), max(p3[0], p4[0]), max(p3[1], p4[1]), fill)
            }
            canvas.restore()
        }
        // 입구 벽 (구멍만 빼고): 위는 밝고 아래는 조금 어둡게
        if (proj(ba, -wall, 0.0, p1) && proj(ba, wall, top + 0.5, p2)) {
            val wallPath = Path()
            wallPath.addRect(min(p1[0], p2[0]), min(p1[1], p2[1]), max(p1[0], p2[0]), max(p1[1], p2[1]), Path.Direction.CW)
            // 정면이 비스듬하면 사각형이 아니라 실제 네 모서리로
            if (proj(ba, -wall, top + 0.5, p3) && proj(ba, wall, 0.0, p4)) {
                wallPath.reset()
                wallPath.moveTo(p1[0], p1[1]); wallPath.lineTo(p3[0], p3[1]); wallPath.lineTo(p2[0], p2[1]); wallPath.lineTo(p4[0], p4[1]); wallPath.close()
            }
            if (ok) wallPath.op(hole, Path.Op.DIFFERENCE)
            val tp = min(p2[1], p3[1]); val bt = max(p1[1], p4[1])
            val base = fog(0xFFC9D0D8.toInt(), ba)
            fill.shader = LinearGradient(0f, tp, 0f, bt, ColorUtils.blendARGB(base, Color.WHITE, 0.25f), ColorUtils.blendARGB(base, 0xFF8F98A3.toInt(), 0.25f), Shader.TileMode.CLAMP)
            canvas.drawPath(wallPath, fill)
            fill.shader = null
        }
        // 구멍 테두리 그늘 (벽 두께가 보이게)
        if (ok) {
            line.color = 0x66404850
            line.strokeWidth = max(1.5f, (focal * 0.25 / p1[2]).toFloat())
            canvas.drawPath(hole, line)
        }
        // 입구 벽 윗면 (두께 0.8m): 위에서 내려다보면 벽이 두툼하게 보인다
        strip(route, listOf(s, s + 0.8), -wall - 0.3, top + 0.6, wall + 0.3, top + 0.6, 0xFFF1F3F6.toInt(), canvas)
        base(route, s, ba)
        face(ba, -wall - 0.3, wall + 0.3, top + 0.2, top + 0.6, fog(0xFFEEF1F4.toInt(), ba), canvas)  // 갓돌
        face(ba, -wall - 0.3, wall + 0.3, top + 0.1, top + 0.2, fog(0xFFA9B1BB.toInt(), ba), canvas)  // 갓돌 그늘
        railing(route, listOf(s, s + 0.01), 0.0, { top + 0.6 }, canvas, across = wall + 0.3)
    }

    /** 내려간 길 양옆 옹벽: 길 높이에서 땅 높이까지. 위 가장자리에 갓돌과 난간. */
    private fun cutWalls(route: Route, ds: List<Double>, wall: Double, depth: (Double) -> Double, f: Frame, canvas: Canvas) {
        if (ds.size < 2) return
        for (side in doubleArrayOf(-1.0, 1.0)) {
            val l = side * wall
            // 도로 쪽에서 보이는 면: 아래는 그늘, 위는 밝게
            rampStrip(route, ds, l, { 0.0 }, l, { d -> depth(d) * 0.4 }, if (side < 0) 0xFFAFB6BF.toInt() else 0xFFA5ADB7.toInt(), canvas)
            rampStrip(route, ds, l, { d -> depth(d) * 0.4 }, l, depth, if (side < 0) 0xFFC4CAD2.toInt() else 0xFFB9C0C9.toInt(), canvas)
            // 패널 이음줄 6m마다
            var j = ceil(ds.first() / 6.0) * 6.0
            while (j < ds.last()) {
                if (depth(j) > 0.3) rampStrip(route, listOf(j, j + 0.2), l, { 0.0 }, l, depth, 0xFF98A0AA.toInt(), canvas)
                j += 6.0
            }
            // 갓돌 (땅 높이, 바깥으로 0.6m)
            rampStrip(route, ds, l, depth, l + side * 0.6, depth, 0xFFEDF0F3.toInt(), canvas)
            railing(route, ds, l + side * 0.3, depth, canvas)
        }
    }

    private var elevRoute: Route? = null
    private var elevRanges: List<ClosedFloatingPointRange<Double>> = emptyList()

    /** 경로 거리 d의 길 높이 (땅 = 0, 지하차도 앞뒤로 내려간다). */
    private fun elevAt(route: Route, d: Double): Double {
        if (elevRoute !== route) {
            elevRoute = route
            elevRanges = route.tunnels.filterIndexed { i, _ -> route.coverOf(i) == Route.Cover.UNDERPASS }
        }
        var z = 0.0
        for (t in elevRanges) {
            val k = when {
                d < t.start - UNDERPASS_RAMP_M || d > t.endInclusive + UNDERPASS_RAMP_M -> 0.0
                d < t.start -> smooth((d - (t.start - UNDERPASS_RAMP_M)) / UNDERPASS_RAMP_M)
                d <= t.endInclusive -> 1.0
                else -> smooth(1 - (d - t.endInclusive) / UNDERPASS_RAMP_M)
            }
            z = min(z, -UNDERPASS_DEPTH_M * k)
        }
        return z
    }

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    /**
     * 난간: lateral 위치에 높이 h(d)에서 1m 위로 기둥을 2.5m마다 세우고 손잡이로 잇는다.
     * across가 있으면 기준점에서 도로를 가로지르는 난간 (입구 벽 위).
     */
    private fun railing(route: Route, ds: List<Double>, lateral: Double, h: (Double) -> Double, canvas: Canvas, across: Double = 0.0) {
        railPaint.color = 0xFF8C96A1.toInt()
        if (across > 0) {
            base(route, ds[0], ba)
            val hh = h(ds[0])
            if (!proj(ba, -across, hh + 1.0, p1) || !proj(ba, across, hh + 1.0, p2)) return
            railPaint.strokeWidth = max(1f, (focal * 0.08 / p1[2]).toFloat())
            canvas.drawLine(p1[0], p1[1], p2[0], p2[1], railPaint)
            var x = -across
            while (x <= across) {
                if (proj(ba, x, hh, p3) && proj(ba, x, hh + 1.0, p4)) canvas.drawLine(p3[0], p3[1], p4[0], p4[1], railPaint)
                x += 1.5
            }
            return
        }
        path.reset()
        var started = false
        var lastPost = Double.NEGATIVE_INFINITY
        for (d in ds) {
            base(route, d, ba)
            val hh = h(d)
            if (hh < 0.4) continue
            if (!proj(ba, lateral, hh + 1.0, p1)) continue
            if (!started) { path.moveTo(p1[0], p1[1]); started = true } else path.lineTo(p1[0], p1[1])
            if (d - lastPost >= 2.5 && proj(ba, lateral, hh, p2)) {
                railPaint.strokeWidth = max(1f, (focal * 0.07 / p2[2]).toFloat())
                canvas.drawLine(p2[0], p2[1], p1[0], p1[1], railPaint)
                lastPost = d
            }
        }
        if (started) {
            railPaint.strokeWidth = max(1.2f, dp(1.4f))
            canvas.drawPath(path, railPaint)
        }
    }

    /** 0~1을 부드럽게 (처음과 끝이 완만). */
    private fun smooth(x: Double) = x * x * (3 - 2 * x)

    /** strip과 같되, 높이가 지점마다 달라지는 면 (옹벽처럼 점점 높아지는 벽). */
    private fun rampStrip(
        route: Route, ds: List<Double>, l0: Double, h0: (Double) -> Double, l1: Double, h1: (Double) -> Double,
        color: Int, canvas: Canvas, fogged: Boolean = true,
    ) {
        stripA.clear(); stripB.clear()
        for (d in ds) {
            base(route, d, ba)
            val a = FloatArray(3)
            val b = FloatArray(3)
            if (proj(ba, l0, h0(d), a) && proj(ba, l1, h1(d), b)) { stripA += a; stripB += b }
        }
        if (stripA.size < 2) return
        path.reset()
        path.moveTo(stripA[0][0], stripA[0][1])
        for (k in 1 until stripA.size) path.lineTo(stripA[k][0], stripA[k][1])
        for (k in stripB.indices.reversed()) path.lineTo(stripB[k][0], stripB[k][1])
        path.close()
        fill.color = if (fogged) fogAt(color, (stripA.first()[2] + stripA.last()[2]) / 2.0) else color
        canvas.drawPath(path, fill)
    }

    /**
     * 건물 통과로 (아차산로 위 2호선 구의역 고가): 도로 왼쪽에 둥근 기둥이 줄지어 서고,
     * 기둥머리 가로보 위로 거더 여러 줄과 두꺼운 상판, 그 위 역사. 오른쪽(인도 쪽)은 트여 있다.
     * 상판 아랫면은 카메라보다 높게 둬서 아래로 지나갈 때 앞이 보이게 한다.
     */
    private fun drawBuildingPassage(canvas: Canvas, f: Frame, t: ClosedFloatingPointRange<Double>, farM: Double) {
        val route = f.route
        val under = camH + 2.5
        val deckTop = under + 2.6
        val boxTop = deckTop + 6.0
        val left = -(ROAD_HALF + 14)
        val right = ROAD_HALF + 2.5
        val from = max(t.start, f.distanceM - 12)
        val to = min(t.endInclusive, farM)
        if (to <= from) return
        val ds = steps(from, to)

        groundShadow(route, ds, left, right, canvas)
        // 상판 아랫면과 거더(길이 방향 보) 여러 줄
        strip(route, ds, left, under + 0.9, right, under + 0.9, 0xFF97A0AB.toInt(), canvas)
        var g = left + 1.5
        while (g < right - 0.5) {
            strip(route, ds, g - 0.45, under, g - 0.45, under + 0.9, 0xFF858E99.toInt(), canvas)
            strip(route, ds, g - 0.45, under, g + 0.45, under, 0xFF7B848F.toInt(), canvas)
            g += 3.2
        }
        // 기둥 줄: 먼 것부터
        val bents = ArrayList<Double>()
        var d = t.endInclusive - 2
        while (d >= t.start + 2) { bents += d; d -= PILLAR_GAP_M }
        for (bd in bents) {
            if (bd > farM || bd < f.distanceM - 12) continue
            column(route, bd, -(ROAD_HALF + 1.8), 0.75, 0.0, under - 1.0, canvas)
            column(route, bd, left + 1.6, 0.75, 0.0, under - 1.0, canvas)
            capBeam(route, bd, left, right - 1.0, under, 1.0, canvas)
        }
        // 오른쪽 옆면: 기울어진 턱 + 세로 면 + 역사
        strip(route, ds, right - 1.0, under, right, under + 0.6, 0xFFA2ABB6.toInt(), canvas)
        strip(route, ds, right, under + 0.6, right, deckTop, 0xFFC6CDD5.toInt(), canvas)
        strip(route, ds, right - 1, deckTop, right - 1, boxTop, 0xFFDDE2E8.toInt(), canvas)
        strip(route, ds, right - 1, deckTop + 2.2, right - 1, deckTop + 3.4, 0xFFAEB9C6.toInt(), canvas)
        if (t.start < f.distanceM - 2) return
        base(route, t.start, ba)
        face(ba, left, right, under, deckTop, fog(0xFFC7CDD5.toInt(), ba), canvas)
        face(ba, left + 2, right - 1, deckTop, boxTop, fog(0xFFE4E8ED.toInt(), ba), canvas)
        face(ba, left + 3, right - 2, deckTop + 2.2, deckTop + 3.4, fog(0xFFB4BFCC.toInt(), ba), canvas)
    }

    /** 구조물 아래 바닥 그림자 (옅게). */
    private fun groundShadow(route: Route, ds: List<Double>, l0: Double, l1: Double, canvas: Canvas) {
        strip(route, ds, l0, 0.02, l1, 0.02, 0x1F2A3440, canvas, fogged = false)
    }

    /** 멀수록 하늘색에 섞는다 (대기 원근). b는 기준점(차 기준 좌표). */
    private fun fog(color: Int, b: DoubleArray): Int = fogAt(color, b[1] + BACK)

    private fun fogAt(color: Int, z: Double): Int {
        val k = ((z - 40) / 700).coerceIn(0.0, 0.75).toFloat()
        return ColorUtils.blendARGB(color, 0xFFEEF2F6.toInt(), k)
    }

    /** 둥근 기둥: 위아래 중심을 화면에 투영하고, 가로 그라데이션(왼쪽 밝게 → 오른쪽 어둡게)으로 원기둥처럼 칠한다. */
    private fun column(route: Route, d: Double, lateral: Double, radius: Double, h0: Double, h1: Double, canvas: Canvas) {
        base(route, d, ba)
        if (!proj(ba, lateral, h0, p1) || !proj(ba, lateral, h1, p2)) return
        val r0 = (focal * radius / p1[2]).toFloat()
        val r1 = (focal * radius / p2[2]).toFloat()
        val tone = fog(0xFFC9D0D8.toInt(), ba)
        fill.shader = LinearGradient(p1[0] - r0, 0f, p1[0] + r0, 0f,
            intArrayOf(ColorUtils.blendARGB(tone, Color.WHITE, 0.35f), tone, ColorUtils.blendARGB(tone, 0xFF6F7883.toInt(), 0.35f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        path.reset()
        path.moveTo(p1[0] - r0, p1[1]); path.lineTo(p2[0] - r1, p2[1]); path.lineTo(p2[0] + r1, p2[1]); path.lineTo(p1[0] + r0, p1[1])
        path.quadTo(p1[0], p1[1] + r0 * 0.35f, p1[0] - r0, p1[1])  // 바닥은 둥글게
        path.close()
        canvas.drawPath(path, fill)
        fill.shader = null
    }

    /** 기둥머리 가로보: 윗변 l0~l1, 아래로 갈수록 좁아지는 T자 머리 (높이 depth). */
    private fun capBeam(route: Route, d: Double, l0: Double, l1: Double, hTop: Double, depth: Double, canvas: Canvas) {
        base(route, d, ba)
        val taper = 1.2
        if (!proj(ba, l0, hTop, p1) || !proj(ba, l1, hTop, p2) || !proj(ba, l1 - taper, hTop - depth, p3) || !proj(ba, l0 + taper, hTop - depth, p4)) return
        path.reset()
        path.moveTo(p1[0], p1[1]); path.lineTo(p2[0], p2[1]); path.lineTo(p3[0], p3[1]); path.lineTo(p4[0], p4[1]); path.close()
        fill.color = fog(0xFFBBC3CD.toInt(), ba)
        canvas.drawPath(path, fill)
        face(ba, l0 + taper, l1 - taper, hTop - depth, hTop - depth + 0.18, fog(0xFF8E97A2.toInt(), ba), canvas)  // 아랫변 그늘선
    }

    /** from~to를 곡선이 매끄럽게 보이도록 COVER_STEP_M 간격으로. */
    private fun steps(from: Double, to: Double): List<Double> {
        val ds = ArrayList<Double>()
        var d = from
        while (d < to) { ds += d; d += COVER_STEP_M }
        ds += to
        return ds
    }

    private val stripA = ArrayList<FloatArray>()
    private val stripB = ArrayList<FloatArray>()

    /**
     * 도로를 따라 이어지는 면 하나: 각 지점에서 (옆 l0, 높이 h0) 선과 (옆 l1, 높이 h1) 선을 이어 한 경로로 칠한다.
     * l0=l1이면 세로 벽, h0=h1이면 가로 판.
     */
    private fun strip(route: Route, ds: List<Double>, l0: Double, h0: Double, l1: Double, h1: Double, color: Int, canvas: Canvas, fogged: Boolean = true, keepShader: Boolean = false) {
        stripA.clear(); stripB.clear()
        for (d in ds) {
            base(route, d, ba)
            val a = FloatArray(3)
            val b = FloatArray(3)
            if (proj(ba, l0, h0, a) && proj(ba, l1, h1, b)) { stripA += a; stripB += b }
        }
        if (stripA.size < 2) return
        // 멀수록 옅게: 조각마다 색을 조금씩 바꾸되, 이웃 조각과 한 점씩 겹쳐 이음매가 안 보이게
        var i = 0
        while (i < stripA.size - 1) {
            val j = min(i + STRIP_CHUNK, stripA.size - 1)
            path.reset()
            path.moveTo(stripA[i][0], stripA[i][1])
            for (k in i + 1..j) path.lineTo(stripA[k][0], stripA[k][1])
            for (k in j downTo i) path.lineTo(stripB[k][0], stripB[k][1])
            path.close()
            if (keepShader) fill.color = Color.WHITE  // 미리 걸어 둔 shader로 칠한다
            else fill.color = if (fogged) fogAt(color, (stripA[i][2] + stripA[j][2]) / 2.0) else color
            canvas.drawPath(path, fill)
            i = j
        }
    }

    /** ba~bb 사이, 옆으로 lateral m 위치의 세로 띠 (높이 h0~h1). */
    private fun band(canvas: Canvas, lateral: Double, h0: Double, h1: Double, color: Int) {
        if (!proj(ba, lateral, h0, p1) || !proj(bb, lateral, h0, p2) || !proj(bb, lateral, h1, p3) || !proj(ba, lateral, h1, p4)) return
        path.reset()
        path.moveTo(p1[0], p1[1]); path.lineTo(p2[0], p2[1]); path.lineTo(p3[0], p3[1]); path.lineTo(p4[0], p4[1]); path.close()
        fill.color = color
        canvas.drawPath(path, fill)
    }

    /** 도로를 가로지르는 세로 면: 기준점 b에서 옆 l0~l1, 높이 h0~h1. */
    private fun face(b: DoubleArray, l0: Double, l1: Double, h0: Double, h1: Double, color: Int, canvas: Canvas) {
        if (!proj(b, l0, h0, p1) || !proj(b, l1, h0, p2) || !proj(b, l1, h1, p3) || !proj(b, l0, h1, p4)) return
        path.reset()
        path.moveTo(p1[0], p1[1]); path.lineTo(p2[0], p2[1]); path.lineTo(p3[0], p3[1]); path.lineTo(p4[0], p4[1]); path.close()
        fill.color = color
        canvas.drawPath(path, fill)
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
        if (!showTags) return  // 주황 말풍선(출구·정면 눈부심 등)은 끈다 (사용자 요청)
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
        /** 이만큼 앞까지는 늘 그린다. 그 뒤 구간이 이 안의 길에서 COMES_BACK_M 안으로 돌아오면 그리지 않는다. */
        const val NEAR_AHEAD_M = 400.0
        const val COMES_BACK_M = 40.0
        /** 지하차도: 길이 땅 아래로 내려가는 깊이와, 내려가고 올라오는 비탈 길이 (m). */
        const val UNDERPASS_DEPTH_M = 6.0
        const val UNDERPASS_RAMP_M = 70.0
        /** 구조물을 도로 곡선에 맞춰 나누는 간격 (m). */
        const val COVER_STEP_M = 3.0
        /** 고가 구조물 기둥 간격 (m). */
        const val PILLAR_GAP_M = 10.0
        /** 긴 면을 몇 점씩 끊어 원근 색을 바꿀지. */
        const val STRIP_CHUNK = 6
        val LANES = listOf(-1.87, 1.87)
        const val DASH_GAP = 16.0
        const val DASH_LEN = 7.0
        const val MAX_BUILDINGS = 220
    }
}
