package com.example.hyundai_sun.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.hyundai_sun.R
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.RouteSample
import com.example.hyundai_sun.route.Traffic
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 확대한 지도: 차 뒤 위에서 앞을 내려다보는 3D 화면. 실제 지형 높이로 솟은 땅(음영), 시가지 건물,
 * 실제 모양대로 굽은 경로(교통 색 + 오른쪽 눈부심 줄), 차 모델, 해를 함께 그린다.
 * 땅과 건물 높이는 Copernicus DEM 30m (도로 양옆 1.2km까지), 경로는 우리 경로 자료 그대로.
 */
class Map3DView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 손가락을 오므리면(축소) 2D 지도로 돌아간다. */
    var onExit: (() -> Unit)? = null
    /** 위아래로 끌면 경로를 따라 앞뒤로 움직인다. 인자: 경로 위 거리(m). */
    var onScrub: ((Double) -> Unit)? = null

    private var route: Route? = null
    private var samples: List<RouteSample> = emptyList()
    private var distanceM = 0.0
    private var night = false
    private var inTunnel = false
    /** 해: 진행 방향 기준 상대 방위(°)와 고도(°). 해가 없으면 null. */
    private var sun: Pair<Double, Double>? = null

    private val terrain = TerrainMesh()
    private var heights = DoubleArray(0)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()

    // 카메라: 차 뒤 BACK m, 위 HEIGHT m에서 앞 LOOK m 지점을 본다
    private var camBack = 1500.0
    private var camHeight = 950.0
    private var camLook = 900.0
    private var drivingMode = false

    fun setDrivingCamera() {
        drivingMode = true
        camBack = 500.0
        camHeight = 420.0
        camLook = 150.0
        updateCamera()
    }
    private var focal = 1f
    private var cx = 0f
    private var cy = 0f
    private val fw = DoubleArray(3)
    private val up = DoubleArray(3)

    fun bind(route: Route, samples: List<RouteSample>, distanceM: Double, sunRelativeDeg: Double?, sunElevationDeg: Double, night: Boolean, inTunnel: Boolean) {
        this.route = route
        this.samples = samples
        this.distanceM = distanceM
        this.night = night
        this.inTunnel = inTunnel
        this.sun = sunRelativeDeg?.let { it to sunElevationDeg }
        contentDescription = "${route.name} 3D 지도"
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f
        cy = h * 0.40f
        focal = w * 0.95f
        updateCamera()
    }

    private fun updateCamera() {
        // 카메라 위치 (0, -back, height) → 바라보는 곳 (0, look, 0)
        val dy = camLook + camBack
        val dz = -camHeight
        val l = sqrt(dy * dy + dz * dz)
        fw[0] = 0.0; fw[1] = dy / l; fw[2] = dz / l
        // up = right × forward, right = (1, 0, 0)
        up[0] = 0.0; up[1] = -fw[2]; up[2] = fw[1]
    }

    /** 차 기준 좌표(오른쪽 m, 앞 m, 위 m) → 화면. 카메라 뒤면 null. out[2]에 깊이. */
    private fun project(right: Double, forward: Double, height: Double, out: FloatArray): Boolean {
        val dx = right
        val dy = forward + camBack
        val dz = height - camHeight
        val depth = dy * fw[1] + dz * fw[2]
        if (depth < 50) return false
        val yc = dy * up[1] + dz * up[2]
        out[0] = (cx + focal * dx / depth).toFloat()
        out[1] = (cy - focal * yc / depth).toFloat()
        out[2] = depth.toFloat()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val route = route ?: return
        drawSky(canvas)
        val origin = route.positionAtDistance(distanceM)
        val h0 = Math.toRadians(origin.headingDeg)
        val cosLat = cos(Math.toRadians(origin.latitude))
        // 경로 위 지점 → 차 기준 (오른쪽, 앞)
        fun local(lat: Double, lon: Double): Pair<Double, Double> {
            val east = (lon - origin.longitude) * 111_320 * cosLat
            val north = (lat - origin.latitude) * 111_320
            return (east * cos(h0) - north * sin(h0)) to (east * sin(h0) + north * cos(h0))
        }
        if (drivingMode) drawStreetGround(canvas, route, ::local)
        drawTerrain(canvas, route, ::local)
        if (drivingMode) {
            drawBuildings(canvas, route, ::local)
            drawRoute(canvas, route, ::local) // 내비 경로가 건물 뒤에 가려지지 않게 표시한다.
        } else {
            drawRoute(canvas, route, ::local)
            drawBuildings(canvas, route, ::local)
        }
        drawCar(canvas)
        drawSun(canvas)
    }

    private fun drawSky(canvas: Canvas) {
        fill.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(color(if (night) R.color.ivi_map3d_sky_night else R.color.ivi_map3d_sky), color(R.color.ivi_map3d_ground)),
            floatArrayOf(0f, 0.45f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fill.shader = null
    }

    /** 도로 주변 격자도 경로의 실제 거리 좌표에 고정해, 이동 속도대로 뒤로 흐른다. */
    private fun drawStreetGround(canvas: Canvas, route: Route, local: (Double, Double) -> Pair<Double, Double>) {
        val a = FloatArray(3)
        val b = FloatArray(3)
        stroke.color = Color.rgb(215, 225, 226)
        stroke.strokeWidth = dp(1f)
        var d = floor(max(0.0, distanceM - 250) / 25) * 25
        while (d < min(route.lengthM, distanceM + 950)) {
            val p = route.positionAtDistance(d)
            val (x, y) = local(p.latitude, p.longitude)
            val hd = Math.toRadians(p.headingDeg - route.positionAtDistance(distanceM).headingDeg)
            if (project(x - 500 * cos(hd), y + 500 * sin(hd), 0.0, a) &&
                project(x + 500 * cos(hd), y - 500 * sin(hd), 0.0, b)) {
                canvas.drawLine(a[0], a[1], b[0], b[1], stroke)
            }
            d += 25
        }
    }


    /** 실제 지형: 경로를 따라 굽은 띠(양옆 1.2km)를 실제 위치에 놓고 솟게 그린다. */
    private fun drawTerrain(canvas: Canvas, route: Route, local: (Double, Double) -> Pair<Double, Double>) {
        val c = route.corridor ?: return
        val city = route.scenery
        val cols = 41
        val step = c.lateralM * 2 / (cols - 1)
        val first = floor(min(route.lengthM, distanceM + if (drivingMode) 950.0 else AHEAD_M) / step) * step
        val last = max(0.0, distanceM - BEHIND_M)
        val rows = (((first - last) / step).toInt() + 1).coerceAtLeast(2)
        terrain.resize(rows, cols)
        if (heights.size != rows * cols) heights = DoubleArray(rows * cols)
        val light = sun?.let { (rel, el) ->
            val r = Math.toRadians(rel)
            val e = Math.toRadians(el)
            TerrainMesh.normalize(floatArrayOf((sin(r) * cos(e)).toFloat(), (cos(r) * cos(e)).toFloat(), max(sin(e), 0.35).toFloat()))
        } ?: TerrainMesh.DEFAULT_LIGHT
        val out = FloatArray(3)
        val rights = DoubleArray(rows * cols)
        val forwards = DoubleArray(rows * cols)
        for (r in 0 until rows) {
            val along = (first - r * step).coerceIn(0.0, route.lengthM)
            val p = route.positionAtDistance(along)
            val (bx, by) = local(p.latitude, p.longitude)
            val hd = Math.toRadians(p.headingDeg) - Math.toRadians(route.positionAtDistance(distanceM).headingDeg)
            val urban = city?.at(along)?.urban == true
            for (j in 0 until cols) {
                val lateral = -c.lateralM + j * step
                val i = r * cols + j
                rights[i] = bx + lateral * cos(hd)
                forwards[i] = by - lateral * sin(hd)
                heights[i] = if (urban) 0.0 else c.heightM(along, lateral).coerceAtLeast(0.0)
            }
        }
        for (r in 0 until rows) for (j in 0 until cols) {
            val i = r * cols + j
            val h = heights[i]
            val hl = heights[r * cols + max(j - 1, 0)]
            val hr = heights[r * cols + min(j + 1, cols - 1)]
            val hf = heights[max(r - 1, 0) * cols + j]
            val hb = heights[min(r + 1, rows - 1) * cols + j]
            val n = TerrainMesh.normalize(floatArrayOf(
                (-(hr - hl) / (2 * step) * EXAGGERATION).toFloat(),
                (-(hf - hb) / (2 * step) * EXAGGERATION).toFloat(),
                1f,
            ))
            val lit = max(0f, n[0] * light[0] + n[1] * light[1] + n[2] * light[2])
            val visible = project(rights[i], forwards[i], h * EXAGGERATION, out)
            val lateral = abs(-c.lateralM + j * step)
            val sideFade = 1 - TerrainMesh.smoothstep((lateral - c.lateralM * 0.8) / (c.lateralM * 0.2))
            val far = 1 - TerrainMesh.smoothstep((forwards[i] - AHEAD_M * 0.7) / (AHEAD_M * 0.3))
            val alpha = if (visible) (TerrainMesh.visible(h, route.buildings != null) * sideFade * far).toFloat() * (if (night) 0.6f else 1f) else 0f
            terrain.xy[i * 2] = out[0]
            terrain.xy[i * 2 + 1] = out[1]
            terrain.colors[i] = TerrainMesh.shade(h, lit, alpha)
        }
        terrain.draw(canvas)
    }

    /** 경로: 흰 테두리 + 교통 색, 진행 방향 오른쪽에 눈부심 줄. 멀수록 가늘게. */
    private fun drawRoute(canvas: Canvas, route: Route, local: (Double, Double) -> Pair<Double, Double>) {
        val from = max(0.0, distanceM - BEHIND_M)
        val to = min(route.lengthM, distanceM + if (drivingMode) 1100.0 else AHEAD_M * 1.4)
        val step = if (drivingMode) 10.0 else 40.0
        val a = FloatArray(3)
        val b = FloatArray(3)
        val pass = listOf(0, 1, 2) // 테두리, 교통, 눈부심
        pass.forEach { layer ->
            var d = from
            var prev: Pair<Double, Double>? = null
            var prevHeading = 0.0
            while (d <= to) {
                val p = route.positionAtDistance(d)
                val (x, y) = local(p.latitude, p.longitude)
                val heading = Math.toRadians(p.headingDeg) - Math.toRadians(route.positionAtDistance(distanceM).headingDeg)
                if (prev != null) {
                    val sample = samples.firstOrNull { d / route.lengthM in it.startFraction..it.endFraction }
                    val offset = if (layer == 2 && !drivingMode) GLARE_OFFSET_M else 0.0
                    val ok1 = project(prev.first + offset * cos(prevHeading), prev.second - offset * sin(prevHeading), 3.0, a)
                    val ok2 = project(x + offset * cos(heading), y - offset * sin(heading), 3.0, b)
                    val draw = when (layer) {
                        2 -> drivingMode || (sample != null && !night && sample.glare > 0f)
                        else -> true
                    }
                    if (ok1 && ok2 && draw) {
                        val scale = focal / ((a[2] + b[2]) / 2)
                        stroke.strokeWidth = (if (drivingMode) when (layer) { 0 -> 28f; 1 -> 22f; else -> 3.5f }
                            else when (layer) { 0 -> 64f; 1 -> 40f; else -> 22f }) * scale
                        stroke.color = if (drivingMode) when (layer) {
                            0 -> Color.WHITE
                            1 -> Color.rgb(128, 145, 156)
                            else -> color(R.color.ivi_accent)
                        } else when (layer) {
                            0 -> color(R.color.ivi_route_casing)
                            1 -> trafficColor(sample?.traffic)
                            else -> ColorUtils.setAlphaComponent(color(R.color.ivi_sun), (90 + 165 * (sample?.glare ?: 0f)).toInt().coerceAtMost(255))
                        }
                        canvas.drawLine(a[0], a[1], b[0], b[1], stroke)
                    }
                }
                prev = x to y
                prevHeading = heading
                d += step
            }
        }
    }

    private fun trafficColor(t: Traffic?) = color(
        when (t) {
            Traffic.FREE -> R.color.ivi_traffic_free
            Traffic.SLOW -> R.color.ivi_traffic_slow
            Traffic.DELAY -> R.color.ivi_traffic_delay
            Traffic.JAM -> R.color.ivi_traffic_jam
            else -> R.color.ivi_traffic_unknown
        },
    )

    /** 건물: 실제 건물 자료가 있으면 그 위치·크기·높이로, 없으면 시가지에 지표면 높이만큼 솟은 블록. 먼 것부터. */
    private fun drawBuildings(canvas: Canvas, route: Route, local: (Double, Double) -> Pair<Double, Double>) {
        val c = route.corridor
        val lot = 120.0
        class Block(val right: Double, val forward: Double, val heading: Double, val length: Double, val width: Double, val height: Double) {
            constructor(right: Double, forward: Double, heading: Double, size: Double, height: Double) : this(right, forward, heading, size, size, height)
        }
        val blocks = ArrayList<Block>()
        val baseHeading = Math.toRadians(route.positionAtDistance(distanceM).headingDeg)
        val real = route.buildings
        if (real != null) {
            val candidates = ArrayList<com.example.hyundai_sun.route.Buildings.Building>()
            real.forEachBetween(max(0.0, distanceM - if (drivingMode) 200.0 else BEHIND_M), distanceM + if (drivingMode) 950.0 else AHEAD_M) {
                if (!drivingMode || abs(it.lateralM) < 300.0) candidates += it
            }
            if (drivingMode) candidates.sortBy { abs(it.alongM - distanceM) + abs(it.lateralM) }
            else candidates.sortByDescending { it.heightM }
            candidates.take(if (drivingMode) 160 else MAX_REAL_BUILDINGS).forEach { b ->
                val p = route.positionAtDistance(b.alongM.coerceAtMost(route.lengthM))
                val (bx, by) = local(p.latitude, p.longitude)
                val hd = Math.toRadians(p.headingDeg) - baseHeading
                blocks += Block(bx + b.lateralM * cos(hd), by - b.lateralM * sin(hd), hd,
                    max(b.lengthM, if (drivingMode) 8.0 else MIN_BUILDING_M), max(b.widthM, if (drivingMode) 8.0 else MIN_BUILDING_M), b.heightM * if (drivingMode) 1.0 else EXAGGERATION)
            }
        }
        val city = route.scenery
        if (real == null && city != null) for (n in ceil((distanceM + AHEAD_M) / lot).toInt() downTo floor(max(0.0, distanceM - BEHIND_M) / lot).toInt()) {
            val along = n * lot
            if (along > route.lengthM || !city.at(along).urban) continue
            val p = route.positionAtDistance(along)
            val (bx, by) = local(p.latitude, p.longitude)
            val hd = Math.toRadians(p.headingDeg) - baseHeading
            listOf(-1, 1).forEach { side ->
                BUILDING_ROWS_M.forEachIndexed { row, offset ->
                    val r = noise(n, side * 5 + row)
                    if (r < 0.2) return@forEachIndexed
                    val real = c?.heightM(along, side * offset) ?: 0.0
                    if (real < 8) return@forEachIndexed
                    val lateral = side * offset
                    blocks += Block(bx + lateral * cos(hd), by - lateral * sin(hd), hd, lot * (0.45 + r * 0.25), real * EXAGGERATION)
                }
            }
        }
        blocks.sortByDescending { it.forward }
        val pts = Array(8) { FloatArray(3) }
        blocks.forEach { b ->
            if (b.forward > AHEAD_M * 1.1 || b.forward < -BEHIND_M) return@forEach
            val sl = b.length / 2
            val sw = b.width / 2
            val corners = listOf(-sw to -sl, sw to -sl, sw to sl, -sw to sl)
            var ok = true
            corners.forEachIndexed { k, (u, v) ->
                val x = b.right + u * cos(b.heading) + v * sin(b.heading)
                val y = b.forward - u * sin(b.heading) + v * cos(b.heading)
                ok = ok && project(x, y, 0.0, pts[k]) && project(x, y, b.height, pts[k + 4])
            }
            if (!ok) return@forEach
            val alpha = (255 * (1 - TerrainMesh.smoothstep((b.forward - AHEAD_M * 0.7) / (AHEAD_M * 0.3)))).toInt()
            // 옆면 넷 (카메라 쪽 면이 나중에 그려지도록 뒤쪽 면부터)
            listOf(2 to 3, 1 to 2, 3 to 0, 0 to 1).forEach { (i, j) ->
                fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_building), alpha)
                path.reset()
                path.moveTo(pts[i][0], pts[i][1]); path.lineTo(pts[j][0], pts[j][1])
                path.lineTo(pts[j + 4][0], pts[j + 4][1]); path.lineTo(pts[i + 4][0], pts[i + 4][1]); path.close()
                canvas.drawPath(path, fill)
            }
            fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_building_top), alpha)
            path.reset()
            path.moveTo(pts[4][0], pts[4][1]); (5..7).forEach { path.lineTo(pts[it][0], pts[it][1]) }; path.close()
            canvas.drawPath(path, fill)
        }
    }

    /** 차: 실제보다 크게(보이도록) 그린 흰 차체 + 파란 진행 표시. */
    private val spriteReady: () -> Unit = { invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); CarSprite.listen(spriteReady) }
    override fun onDetachedFromWindow() { CarSprite.unlisten(spriteReady); super.onDetachedFromWindow() }
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spriteRect = android.graphics.RectF()

    /**
     * 내 차: 우리가 만든 그랜저 모델을 지도 카메라와 같은 각도로 그린 그림. 아직 준비 전이면 예전 상자.
     * 지도 축척으로는 점보다 작아 [CAR_LENGTH_M] 처럼 키워서 그린다.
     */
    private fun drawCar(canvas: Canvas) {
        val sprite = CarSprite.get(if (drivingMode) CarSprite.Kind.DRIVE else CarSprite.Kind.PLAN)
        if (sprite != null && !sprite.isRecycled) {
            val length = if (drivingMode) 22.0 else CAR_LENGTH_M
            val k = length / 5.035 // 실제 차 길이 대비 키운 배율
            val a = FloatArray(3)
            val b = FloatArray(3)
            val c = FloatArray(3)
            if (!project(-k * 0.95, 0.0, 0.0, a) || !project(k * 0.95, 0.0, 0.0, b) || !project(0.0, CarSprite.CENTRE.x * k, CarSprite.CENTRE.z * k, c)) return
            // 지도에서 차 폭 1.9 m 가 차지하는 화면 px → 그림 배율
            val perMeter = kotlin.math.hypot((b[0] - a[0]).toDouble(), (b[1] - a[1]).toDouble()).toFloat() / 1.9f
            val scale = perMeter / CarSprite.pixelsPerMeter(if (drivingMode) CarSprite.Kind.DRIVE else CarSprite.Kind.PLAN)
            val w = sprite.width * scale
            val h = sprite.height * scale
            // 바닥 접지 그림자
            val shadow = FloatArray(3)
            project(0.0, 0.0, 0.0, shadow)
            fill.shader = RadialGradient(shadow[0], shadow[1], w * 0.42f, Color.argb(0x30, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawCircle(shadow[0], shadow[1], w * 0.42f, fill)
            fill.shader = null
            spriteRect.set(c[0] - w / 2, c[1] - h / 2, c[0] + w / 2, c[1] + h / 2)
            spritePaint.alpha = if (inTunnel) 0xC8 else 0xFF
            canvas.drawBitmap(sprite, null, spriteRect, spritePaint)
            return
        }
        val l = (if (drivingMode) 22.0 else CAR_LENGTH_M) / 2
        val w = (if (drivingMode) 9.0 else CAR_WIDTH_M) / 2
        val hgt = if (drivingMode) 5.0 else CAR_HEIGHT_M
        val p = Array(8) { FloatArray(3) }
        listOf(-w to -l, w to -l, w to l, -w to l).forEachIndexed { k, (x, y) ->
            project(x, y, 0.0, p[k]); project(x, y, hgt, p[k + 4])
        }
        // 그림자: 화면에 보이는 차 크기만큼만 (카메라가 멀어져도 차보다 커지지 않게)
        val shadow = FloatArray(3)
        project(0.0, 0.0, 0.0, shadow)
        val radius = (kotlin.math.hypot((p[0][0] - p[2][0]).toDouble(), (p[0][1] - p[2][1]).toDouble()).toFloat() * 0.75f).coerceAtLeast(dp(6f))
        fill.shader = RadialGradient(shadow[0], shadow[1], radius, Color.argb(0x22, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(shadow[0], shadow[1], radius, fill)
        fill.shader = null
        listOf(2 to 3, 1 to 2, 3 to 0, 0 to 1).forEach { (i, j) ->
            fill.color = color(if (inTunnel) R.color.ivi_tunnel_side else R.color.ivi_vehicle_side)
            path.reset()
            path.moveTo(p[i][0], p[i][1]); path.lineTo(p[j][0], p[j][1])
            path.lineTo(p[j + 4][0], p[j + 4][1]); path.lineTo(p[i + 4][0], p[i + 4][1]); path.close()
            canvas.drawPath(path, fill)
        }
        fill.color = color(if (inTunnel) R.color.ivi_tunnel else R.color.ivi_vehicle_body)
        path.reset()
        path.moveTo(p[4][0], p[4][1]); (5..7).forEach { path.lineTo(p[it][0], p[it][1]) }; path.close()
        canvas.drawPath(path, fill)
        // 앞유리와 진행 방향
        val g = Array(4) { FloatArray(3) }
        listOf(-w * 0.85 to l * 0.25, w * 0.85 to l * 0.25, w * 0.85 to l * 0.62, -w * 0.85 to l * 0.62).forEachIndexed { k, (x, y) -> project(x, y, hgt, g[k]) }
        fill.color = color(R.color.ivi_glass)
        path.reset(); path.moveTo(g[0][0], g[0][1]); (1..3).forEach { path.lineTo(g[it][0], g[it][1]) }; path.close()
        canvas.drawPath(path, fill)
        val a = FloatArray(3)
        val b = FloatArray(3)
        project(0.0, -l * 0.55, hgt, a); project(0.0, l * 0.1, hgt, b)
        stroke.color = color(R.color.ivi_accent)
        stroke.strokeWidth = dp(3f)
        canvas.drawLine(a[0], a[1], b[0], b[1], stroke)
    }

    /** 해: 실제 방향(진행 방향 기준)과 고도대로 하늘에. */
    private fun drawSun(canvas: Canvas) {
        val (rel, el) = sun ?: return
        if (inTunnel) return
        val far = 200_000.0
        val r = Math.toRadians(rel)
        val e = Math.toRadians(max(el, 0.3))
        val out = FloatArray(3)
        if (!project(far * sin(r) * cos(e), far * cos(r) * cos(e), far * sin(e) + camHeight, out)) return
        if (out[0] < -dp(40f) || out[0] > width + dp(40f) || out[1] < -dp(40f) || out[1] > height + dp(40f)) return
        val glow = dp(90f)
        fill.shader = RadialGradient(out[0], out[1], glow, ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x55), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(out[0], out[1], glow, fill)
        fill.shader = null
        fill.color = color(R.color.ivi_sun)
        canvas.drawCircle(out[0], out[1], dp(12f), fill)
    }

    // 손가락: 오므리면 2D 지도로, 위아래로 끌면 앞뒤로 이동
    private var exitScale = 1f
    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { exitScale = 1f; return true }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            exitScale *= detector.scaleFactor
            // 벌리면 조금 더 가까이, 오므리면 멀리
            camBack = (camBack / detector.scaleFactor).coerceIn(900.0, 2600.0)
            camHeight = (camHeight / detector.scaleFactor).coerceIn(560.0, 1650.0)
            updateCamera()
            invalidate()
            return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) {
            if (exitScale < 0.7f) onExit?.invoke()
        }
    })
    private var lastY = 0f
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drivingMode) return true
        scaler.onTouchEvent(event)
        if (scaler.isInProgress || event.pointerCount > 1) { dragging = false; return true }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastY = event.y; dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                val dy = event.y - lastY
                lastY = event.y
                // 화면 높이만큼 끌면 약 3km
                onScrub?.invoke(distanceM + dy / height * 3000.0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun noise(k: Int, salt: Int): Double {
        var h = k * 374761393 + salt * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535.0
    }

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private companion object {
        const val AHEAD_M = 4200.0
        const val BEHIND_M = 700.0
        /** 높이 과장 배율. */
        const val EXAGGERATION = 1.6
        const val GLARE_OFFSET_M = 46.0
        // 차는 실제(약 4.6m)보다 크게 그려야 보인다
        const val CAR_LENGTH_M = 150.0
        const val CAR_WIDTH_M = 62.0
        const val CAR_HEIGHT_M = 26.0
        val BUILDING_ROWS_M = listOf(150.0, 300.0, 480.0, 700.0)
        /** 실제 건물: 한 화면에 그리는 최대 개수(높은 것부터), 보이도록 키우는 최소 크기(m). */
        const val MAX_REAL_BUILDINGS = 450
        const val MIN_BUILDING_M = 30.0
    }
}
