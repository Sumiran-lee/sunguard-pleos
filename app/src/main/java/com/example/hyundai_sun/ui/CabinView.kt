package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.CabinSun
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.cabin.VehicleGeometry
import com.example.hyundai_sun.cabin.Window
import com.example.hyundai_sun.route.Corridor
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.Buildings
import com.example.hyundai_sun.route.Scenery
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.tanh

/**
 * 비스듬히 내려다본(3D) 차량 실내와 하늘의 해.
 * 바닥(북쪽이 위인 지도 평면)을 기울여 타원으로 눕히고, 해는 고도만큼 바닥에서 띄워 그린다.
 * 차는 진행 방향으로 돌려 바닥에 놓고, 지붕을 걷어낸 상태로 좌석별 햇빛 상태(눈부심/직사광/그늘)를 보여준다.
 * 가상 데이터 모드에서는 좌석을 눌러 탑승자를 바꿀 수 있다.
 */
class CabinView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onSeatTap: ((Seat) -> Unit)? = null

    private var geometry: VehicleGeometry = VehicleGeometries.GRANDEUR
    private var sun: SunPosition? = null
    private var dayPath: List<SunPosition> = emptyList()
    private var cabin: CabinSun? = null
    private var occupied: Set<Seat> = emptySet()
    private var headingDeg = 0.0
    private var editable = false
    private var pressedSeat: Seat? = null
    /** 터널 안이면 차를 어둡게 그린다. */
    private var inTunnel = false
    /** 작은 창이면 라벨·방위 글자를 그리지 않는다. */
    private var compact = false

    // 차 주변 땅(실제 지형 높이)과 시가지 건물. 경로 위치가 바뀌면 뒤로 흘러간다.
    private var scenery: Scenery? = null
    private var buildings: Buildings? = null
    private var corridor: Corridor? = null
    private var route: Route? = null
    /** 지금 해를 가린 것 (산·건물). 좌석 상태 글자에 쓴다. */
    private var shade: Route.Shade? = null
    /** 해를 가린 건물 (건물 그늘일 때). */
    private var blocker: Buildings.Blocker? = null
    private var distanceM = 0.0
    private val sceneRect = RectF()

    // 화면 배치. 차량 좌표(m) → 화면(px)
    private var centerXpx = 0f
    private var centerYpx = 0f
    private var scale = 1f
    private var ringRadius = 0f

    /** 앞범퍼 위치(1열 눈 기준, m). */
    private val frontBumperX get() = geometry.frontBumperX
    private val rearBumperX get() = frontBumperX - geometry.overallLength
    private val vehicleCenterX get() = (frontBumperX + rearBumperX) / 2

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = CornerPathEffect(dp(4f)) }
    private val namePaint = textPaint(14f, R.color.ivi_text_secondary, Typeface.DEFAULT)
    private val statusPaint = textPaint(17f, R.color.ivi_text_primary, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    private val markerTextPaint = textPaint(14f, R.color.ivi_text_secondary, Typeface.DEFAULT)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // 차체 그림자(setShadowLayer)를 그리기 위해
        isClickable = true
    }

    fun bind(
        geometry: VehicleGeometry,
        sun: SunPosition,
        dayPath: List<SunPosition>,
        cabin: CabinSun,
        occupied: Set<Seat>,
        headingDeg: Double,
        editable: Boolean,
    ) {
        val geometryChanged = geometry != this.geometry
        this.geometry = geometry
        this.sun = sun
        this.dayPath = dayPath
        this.cabin = cabin
        this.occupied = occupied
        this.headingDeg = headingDeg
        this.editable = editable
        contentDescription = geometry.seats.joinToString(", ") { "${it.label} ${status(it).text}" }
        if (geometryChanged) layoutVehicle()
        invalidate()
    }

    /**
     * 지금 달리는 경로 위치와 주변 지형. 땅은 실제 거리 비율 그대로(바닥 원 가장자리 = 도로에서 1.2km) 그리고,
     * 도로는 곧게 펴서 차가 늘 화면 위쪽으로 달린다.
     */
    fun setRoad(route: Route?, distanceM: Double, shade: Route.Shade?, blocker: Buildings.Blocker?) {
        this.blocker = blocker
        this.route = route
        this.scenery = route?.scenery
        this.buildings = route?.buildings
        this.corridor = route?.corridor
        this.distanceM = distanceM
        this.shade = shade
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutVehicle()

    private fun layoutVehicle() {
        if (width == 0 || height == 0) return
        // 바닥 원(반지름 R)은 세로로 TILT만큼 눌리고, 해는 최대 R*LIFT까지 올라간다. 둘 다 화면에 들어가게 R을 정한다.
        // 작은 창(지도와 자리를 바꿨을 때)에서는 글자를 빼고 차와 해만 크게 그린다
        compact = width < dp(560f) || height < dp(380f)
        ringRadius = if (compact) min(width / 2f - dp(18f), (height - dp(36f)) / (LIFT + TILT))
        else min(width / 2f - dp(44f), (height - dp(120f)) / (LIFT + TILT))
        centerXpx = width / 2f
        centerYpx = (if (compact) dp(22f) else dp(78f)) + ringRadius * LIFT
        val byWidth = (width - if (compact) dp(60f) else dp(320f)) / geometry.overallWidth.toFloat() // 좌우에 라벨 자리를 남긴다
        val byRing = ringRadius * 0.5f / (geometry.overallLength.toFloat() / 2) // 차 길이는 바닥 원 지름의 절반: 해와 하늘이 보일 여유
        scale = max(min(byWidth, byRing), dp(20f))
    }

    /** 차체 두께(화면 px). 지붕을 걷어낸 차의 옆면 높이. */
    private val bodyDepth get() = (geometry.overallHeight * 0.35 * scale * LIFT).toFloat()

    /**
     * 시점: 테슬라 주행 화면처럼 차 뒤 위에서 앞을 바라본다. 차는 항상 화면 위쪽을 향하고,
     * 진행 방향이 바뀌면 바닥의 방위(N·E·S·W)와 해가 돌아간다. 정면의 해는 차 앞 하늘에 뜬다.
     */
    private fun screenAngle(azimuthDeg: Double) = Math.toRadians(azimuthDeg - headingDeg)
    private val carScreenDeg get() = 0.0

    /** 바닥 평면의 점 → 화면. height는 바닥에서 띄운 높이(px). */
    private fun project(x: Float, y: Float, height: Float = 0f) =
        PointF(x, centerYpx + (y - centerYpx) * TILT - height * LIFT)

    /** 하늘의 해 위치(화면). 방위는 바닥 원 위 방향, 고도는 높이로. */
    private fun skyPoint(sun: SunPosition): PointF {
        val el = Math.toRadians(max(sun.elevationDeg, 0.0))
        val ground = onRing(screenAngle(sun.azimuthDeg), (ringRadius * cos(el)).toFloat())
        return project(ground.x, ground.y, (ringRadius * sin(el)).toFloat())
    }

    // 차량 좌표 → 화면 좌표. y(왼쪽+)는 화면 왼쪽, x(앞+)는 화면 위쪽.
    private fun screenX(y: Double) = centerXpx - (y * scale).toFloat()
    private fun screenY(x: Double) = centerYpx - ((x - vehicleCenterX) * scale).toFloat()
    private fun px(meters: Double) = (meters * scale).toFloat()

    private val bodyRect: RectF
        get() {
            val half = geometry.overallWidth / 2
            return RectF(screenX(half), screenY(frontBumperX), screenX(-half), screenY(rearBumperX))
        }

    // 화면은 지도처럼 북쪽이 위. 차는 진행 방향만큼 돌려 그리고, 해는 실제 방위에 둔다.
    // 차 안의 요소(차체·좌석·그림자)는 차 기준으로 그린 뒤 캔버스를 돌려서 맞춘다.
    override fun onDraw(canvas: Canvas) {
        val sun = sun ?: return
        val cabin = cabin ?: return
        val sunInVehicle = Math.toRadians(cabin.relativeBearingDeg)
        val covered = cabin.seats.values.any { it.exposure == SunExposure.COVERED }
        inTunnel = covered

        drawRing(canvas)
        drawSunPath(canvas)
        if (sun.isUp) drawSunWash(canvas, skyPoint(sun))

        // 바닥: 도로(터널 안이면 터널 단면), 해를 가린 것의 그림자, 차 그림자
        drawRoad(canvas, dark = covered)
        if (covered) drawTunnelArches(canvas, nearCar = false)
        else if (sun.isUp && shade != null) drawBlockerShadow(canvas, sun)
        if (sun.isUp && !covered && shade == null) onGround(canvas) { drawGroundShadow(canvas, sun, sunInVehicle) }
        // 차체 옆면: 바닥에서 지붕 높이까지 같은 모양을 겹겹이 쌓는다
        val layers = 10
        for (i in 0..layers) {
            onGround(canvas, lift = bodyDepth * i / layers / LIFT) { drawBodySide(canvas, bottom = i == 0) }
        }
        // 윗면(지붕을 걷어낸 실내)
        onGround(canvas, lift = bodyDepth / LIFT) {
            drawBody(canvas)
            drawGlass(canvas, cabin)
            geometry.seats.forEach { drawSeat(canvas, it) }
            drawSteeringWheel(canvas)
        }
        if (covered) drawTunnelArches(canvas, nearCar = true)

        if (compact) {
            if (sun.isUp) skyPoint(sun).let { fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), if (shade != null) 0x70 else 0xFF); canvas.drawCircle(it.x, it.y, dp(9f), fill) }
            if (sun.isUp && !covered) drawBlocker(canvas, sun)
        } else {
            drawSunMarker(canvas, sun)
            if (sun.isUp && !covered) drawBlocker(canvas, sun)
            drawLabels(canvas)
        }
    }

    // ── 배경: 도로, 실제 지형 표면, 시가지 건물, 터널 ──────────────────────────────

    /** 바닥 원 반지름(m, 차량 좌표). */
    private val ringM get() = (ringRadius / scale).toDouble()
    /** 지형을 그리는 범위(차량 좌표 m). 이 가장자리가 실제로는 도로에서 [Corridor.lateralM]. */
    private val terrainExtentM get() = ringM * 1.25
    /** 실제 거리(m) / 화면 거리(차량 좌표 m). */
    private fun realPerScene(c: Corridor) = c.lateralM / terrainExtentM
    private val laneHalfM get() = geometry.overallWidth * 0.85
    private val roadHalfM get() = laneHalfM * 1.3
    private val ringClip get() = Path().apply { addCircle(centerXpx, centerYpx, ringRadius, Path.Direction.CW) }

    /** 앞뒤 끝으로 갈수록 흐려진다 (0~1). */
    private fun sceneFade(forwardM: Double): Float {
        val t = ((abs(forwardM) / ringM - 0.55) / 0.45).coerceIn(0.0, 1.0)
        return (1 - t * t * (3 - 2 * t)).toFloat()
    }

    /** 차가 지금까지 화면에서 움직인 거리(m). 차선·터널 조명이 실제 속도대로 흘러간다. */
    private val sceneTravelM get() = corridor?.let { distanceM / realPerScene(it) } ?: (distanceM / 40.0)

    private fun drawRoad(canvas: Canvas, dark: Boolean) {
        val top = vehicleCenterX + ringM
        val bottom = vehicleCenterX - ringM
        onGround(canvas) {
            canvas.save()
            canvas.clipPath(ringClip)
            if (dark) {
                fill.color = color(R.color.ivi_tunnel_floor)
                canvas.drawCircle(centerXpx, centerYpx, ringRadius, fill)
            }
            fill.color = color(if (dark) R.color.ivi_tunnel_road else R.color.ivi_road)
            canvas.drawRect(screenX(roadHalfM), screenY(top), screenX(-roadHalfM), screenY(bottom), fill)
            // 차선: 달리면 뒤로 흘러간다
            fill.color = color(if (dark) R.color.ivi_tunnel_lane else R.color.ivi_lane)
            val dash = DASH_PERIOD_M * 0.45
            var x = top + DASH_PERIOD_M - (sceneTravelM % DASH_PERIOD_M)
            while (x > bottom - DASH_PERIOD_M) {
                listOf(laneHalfM, -laneHalfM).forEach { y ->
                    sceneRect.set(screenX(y + 0.07), screenY(x), screenX(y - 0.07), screenY(x - dash))
                    canvas.drawRoundRect(sceneRect, px(0.07), px(0.07), fill)
                }
                x -= DASH_PERIOD_M
            }
            canvas.restore()
        }
    }

    /**
     * 터널 안: 차를 감싸는 둥근 단면이 반투명하게 뒤로 흘러가고, 양쪽 위 조명이 은은하게 빛난다.
     * 차 앞쪽 단면은 차보다 먼저, 차 근처·뒤쪽 단면은 차 위에 그린다.
     */
    private fun drawTunnelArches(canvas: Canvas, nearCar: Boolean) {
        val radius = laneHalfM * 2.0
        val height = geometry.overallHeight * 1.7
        val period = TUNNEL_ARCH_PERIOD_M
        val top = vehicleCenterX + ringM
        var x = top + period - (sceneTravelM % period)
        val path = Path()
        while (x > vehicleCenterX - ringM) {
            val forward = x - vehicleCenterX
            val isNear = forward <= geometry.overallLength * 0.15
            if (isNear == nearCar) {
                val fade = sceneFade(forward) * if (nearCar) 0.65f else 1f
                path.reset()
                for (i in 0..ARCH_SEGMENTS) {
                    val th = Math.PI * i / ARCH_SEGMENTS
                    val p = project(screenX(radius * cos(th)), screenY(x), px(height * sin(th)))
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                stroke.color = ColorUtils.setAlphaComponent(color(R.color.ivi_tunnel_arch), (110 * fade).toInt())
                stroke.strokeWidth = dp(if (nearCar) 2f else 1.5f)
                canvas.drawPath(path, stroke)
                // 아치 양쪽 위 조명
                listOf(0.22, 0.78).forEach { q ->
                    val th = Math.PI * q
                    val p = project(screenX(radius * cos(th)), screenY(x), px(height * sin(th)))
                    val glow = dp(22f)
                    fill.shader = RadialGradient(p.x, p.y, glow, ColorUtils.setAlphaComponent(color(R.color.ivi_tunnel_light), (150 * fade).toInt()), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    canvas.drawCircle(p.x, p.y, glow, fill)
                    fill.shader = null
                    fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_tunnel_light_core), (240 * fade).toInt())
                    canvas.drawCircle(p.x, p.y, dp(2.6f), fill)
                }
                // 가까운 조명이 차체에 비친다
                if (nearCar && abs(forward) < geometry.overallLength) {
                    val center = project(centerXpx, screenY(x), bodyDepth / LIFT)
                    val glow = px(geometry.overallLength * 0.8)
                    val strength = (1 - abs(forward) / geometry.overallLength).toFloat()
                    fill.shader = RadialGradient(center.x, center.y, glow, ColorUtils.setAlphaComponent(color(R.color.ivi_tunnel_light), (55 * strength).toInt()), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    canvas.drawCircle(center.x, center.y, glow, fill)
                    fill.shader = null
                }
            }
            x -= period
        }
    }

    /** 지금 해를 가린 것의 방위별 높이(°): 산이면 산 지평선, 건물이면 그 건물이 차지하는 방위만. */
    private fun blockerElevation(sun: SunPosition): ((Double) -> Double)? {
        val r = route ?: return null
        val d = distanceM.coerceIn(0.0, r.lengthM)
        when (shade) {
            Route.Shade.MOUNTAIN -> {
                val h = r.mountainHorizon ?: return null
                return { az: Double -> h.elevationDeg(d, az) }
            }
            Route.Shade.BUILDING -> {
                val b = blocker
                val elevation = b?.elevationDeg ?: (sun.elevationDeg + 3)
                val half = max(b?.halfWidthDeg ?: 0.0, MIN_BUILDING_HALF_DEG)
                return { az: Double -> if (abs((az - sun.azimuthDeg + 540).mod(360.0) - 180) <= half) elevation else 0.0 }
            }
            null -> return null
        }
    }

    /**
     * 해를 가린 것: 해 쪽 하늘 가장자리에 실제 각도대로 세운다 (산이면 능선, 건물이면 건물 한 채).
     * 해를 그린 뒤에 그려서 해가 그 뒤로 숨는다. 차가 그늘에 있을 때만.
     */
    private fun drawBlocker(canvas: Canvas, sun: SunPosition) {
        val elevation = blockerElevation(sun) ?: return
        if (shade == Route.Shade.BUILDING) {
            drawSkylineLayer(canvas, sun, elevation, R.color.ivi_building, R.color.ivi_building_top, span = 25.0, taper = false)
            val b = blocker
            if (b != null && !compact) {
                val shown = Math.toRadians(b.elevationDeg * blockerBoost(b.elevationDeg))
                val top = onRing(screenAngle(sun.azimuthDeg), (ringRadius * cos(shown)).toFloat())
                val p = project(top.x, top.y, (ringRadius * sin(shown)).toFloat())
                drawCentered(canvas, "%.0fm 건물".format(b.heightM), p.x, p.y - dp(14f), markerTextPaint)
            }
        } else {
            drawSkylineLayer(canvas, sun, elevation, R.color.ivi_skyline_mountain, R.color.ivi_skyline_ridge, span = SKYLINE_SPAN_DEG, taper = true)
        }
    }

    /**
     * 해를 가린 것이 차까지 드리운 그림자: 가장자리의 산·건물 밑동에서 해 반대쪽으로 바닥에 눕힌 모양.
     * 산이면 높은 봉우리일수록 길게, 건물이면 건물 폭 그대로. 차를 덮을 만큼 뻗는다.
     */
    private fun drawBlockerShadow(canvas: Canvas, sun: SunPosition) {
        val elevation = blockerElevation(sun) ?: return
        val span = if (shade == Route.Shade.BUILDING) max(blocker?.halfWidthDeg ?: 0.0, MIN_BUILDING_HALF_DEG) else SKYLINE_SPAN_DEG
        val theta = screenAngle(sun.azimuthDeg)
        val awayX = -sin(theta).toFloat()
        val awayY = cos(theta).toFloat()
        val samples = (-span..span step 2.0)
        val heights = samples.map { a -> max(0.0, elevation((sun.azimuthDeg + a).mod(360.0))) }
        val highest = heights.maxOrNull()?.takeIf { it > 0 } ?: return
        val near = ArrayList<PointF>()
        val far = ArrayList<PointF>()
        samples.forEachIndexed { i, a ->
            val g = onRing(theta + Math.toRadians(a), ringRadius)
            val length = if (shade == Route.Shade.BUILDING) ringRadius * 1.7f
            else ringRadius * (0.35f + 1.25f * (heights[i] / highest).toFloat()) * TerrainMesh.smoothstep((span - abs(a)) / 15.0).toFloat()
            near += project(g.x, g.y)
            far += project(g.x + awayX * length, g.y + awayY * length)
        }
        val path = Path().apply {
            moveTo(near[0].x, near[0].y)
            near.drop(1).forEach { lineTo(it.x, it.y) }
            far.asReversed().forEach { lineTo(it.x, it.y) }
            close()
        }
        val ground = RectF(centerXpx - ringRadius, centerYpx - ringRadius * TILT, centerXpx + ringRadius, centerYpx + ringRadius * TILT)
        canvas.save()
        canvas.clipPath(Path().apply { addOval(ground, Path.Direction.CW) })
        fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_cast_shadow), SHADOW_ALPHA.toInt())
        fill.maskFilter = android.graphics.BlurMaskFilter(dp(8f), android.graphics.BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, fill)
        fill.maskFilter = null
        canvas.restore()
    }

    private infix fun ClosedFloatingPointRange<Double>.step(step: Double): List<Double> {
        val out = ArrayList<Double>()
        var x = start
        while (x <= endInclusive + 1e-9) { out += x; x += step }
        return out
    }

    private fun drawSkylineLayer(canvas: Canvas, sun: SunPosition, elevation: (Double) -> Double, fillColor: Int, edgeColor: Int, span: Double, taper: Boolean) {
        val azimuths = ArrayList<Double>()
        val heights = ArrayList<Double>()
        var a = -span
        while (a <= span) {
            val az = sun.azimuthDeg + a
            val fade = if (taper) TerrainMesh.smoothstep((span - abs(a)) / 18.0) else 1.0
            azimuths += az
            heights += max(0.0, elevation(az.mod(360.0))) * fade
            a += 1.0
        }
        // 가린 것이 있는 구간만 그린다 (높이 0인 양옆까지 그리면 가장자리에 선만 남는다)
        val first = heights.indexOfFirst { it > 0 }
        val last = heights.indexOfLast { it > 0 }
        if (first < 0) return
        val boost = blockerBoost(heights.max())
        val tops = ArrayList<PointF>()
        val bottoms = ArrayList<PointF>()
        for (i in first..last) {
            val el = Math.toRadians(heights[i] * boost)
            val ground = onRing(screenAngle(azimuths[i]), ringRadius)
            val top = onRing(screenAngle(azimuths[i]), (ringRadius * cos(el)).toFloat())
            tops += project(top.x, top.y, (ringRadius * sin(el)).toFloat())
            bottoms += project(ground.x, ground.y)
        }
        val path = Path().apply {
            moveTo(bottoms[0].x, bottoms[0].y)
            tops.forEach { lineTo(it.x, it.y) }
            bottoms.asReversed().forEach { lineTo(it.x, it.y) }
            close()
        }
        val topY = tops.minOf { it.y }
        val bottomY = bottoms.maxOf { it.y }
        fill.shader = LinearGradient(0f, topY, 0f, bottomY, color(edgeColor), color(fillColor), Shader.TileMode.CLAMP)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = color(R.color.ivi_skyline_edge)
        stroke.strokeWidth = dp(1.2f)
        stroke.strokeJoin = Paint.Join.ROUND
        if (taper) {
            canvas.drawPath(Path().apply { moveTo(tops[0].x, tops[0].y); tops.drop(1).forEach { lineTo(it.x, it.y) } }, stroke)
        } else {
            stroke.color = color(R.color.ivi_building_edge)
            canvas.drawPath(path, stroke)
        }
        stroke.strokeJoin = Paint.Join.MITER
    }

    /**
     * 해가 낮으면 가린 것도 몇 도밖에 안 솟아 선처럼 보인다: 가장 높은 곳이 MIN_BLOCKER_DEG 가 되게 키운다.
     * 실제보다 높게만 그리므로 해는 여전히 그 뒤에 숨는다.
     */
    private fun blockerBoost(peakDeg: Double) = if (peakDeg <= 0) 1.0 else max(1.0, MIN_BLOCKER_DEG / peakDeg)

    /** 바닥 평면 좌표로 그리기: 차 진행 방향으로 돌린 뒤 바닥 기울기만큼 누르고, lift(평면 단위 px)만큼 띄운다. */
    private inline fun onGround(canvas: Canvas, lift: Float = 0f, draw: () -> Unit) {
        canvas.save()
        canvas.translate(0f, -lift * LIFT)
        canvas.scale(1f, TILT, centerXpx, centerYpx)
        canvas.rotate(carScreenDeg.toFloat(), centerXpx, centerYpx)
        draw()
        canvas.restore()
    }

    /** 화면에서 위쪽 기준 시계방향 각도(라디안)의 원 위 점. */
    private fun onRing(angle: Double, radius: Float = ringRadius) =
        PointF(centerXpx + radius * sin(angle).toFloat(), centerYpx - radius * cos(angle).toFloat())

    /** 화면 중심을 기준으로 시계방향 회전. */
    private fun rotate(x: Float, y: Float, degrees: Double): PointF {
        val a = Math.toRadians(degrees)
        val dx = x - centerXpx
        val dy = y - centerYpx
        return PointF(
            centerXpx + (dx * cos(a) - dy * sin(a)).toFloat(),
            centerYpx + (dx * sin(a) + dy * cos(a)).toFloat(),
        )
    }

    private fun drawRing(canvas: Canvas) {
        // 바닥 원은 기울어진 타원으로 보인다
        val ground = RectF(centerXpx - ringRadius, centerYpx - ringRadius * TILT, centerXpx + ringRadius, centerYpx + ringRadius * TILT)
        fill.shader = RadialGradient(centerXpx, centerYpx, ringRadius, color(R.color.ivi_surface), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawOval(ground, fill)
        fill.shader = null
        stroke.color = color(R.color.ivi_divider)
        stroke.strokeWidth = dp(1.5f)
        stroke.pathEffect = null
        canvas.drawOval(ground, stroke)

        if (compact) return
        listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (letter, deg) ->
            val ring = onRing(screenAngle(deg))
            val p = project(ring.x, ring.y)
            fill.color = color(R.color.ivi_background)
            canvas.drawCircle(p.x, p.y, dp(13f), fill)
            markerTextPaint.color = color(if (letter == "N") R.color.ivi_text_primary else R.color.ivi_text_tertiary)
            drawCentered(canvas, letter, p.x, p.y, markerTextPaint)
        }
        markerTextPaint.color = color(R.color.ivi_text_secondary)
    }

    /** 오늘 해가 지나가는 길(일출 → 일몰)을 하늘에 점선 호로 그린다. */
    private fun drawSunPath(canvas: Canvas) {
        val visible = dayPath.filter { it.elevationDeg > 0 }
        if (visible.size < 2) return
        val path = Path()
        visible.forEachIndexed { i, s ->
            val p = skyPoint(s)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        stroke.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x70)
        stroke.strokeWidth = dp(1.5f)
        stroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(5f), dp(5f)), 0f)
        canvas.drawPath(path, stroke)
        stroke.pathEffect = null
    }

    private fun drawSunWash(canvas: Canvas, p: PointF) {
        val radius = ringRadius * 0.9f
        fill.shader = RadialGradient(
            p.x, p.y, radius,
            ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x22), Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(p.x, p.y, radius, fill)
        fill.shader = null
    }

    /** 바닥 그림자: 전고 / tan(고도) 만큼 해 반대쪽으로 늘어난다. 해가 낮으면 너무 길어지므로 화면에 맞게 자른다. */
    private fun drawGroundShadow(canvas: Canvas, sun: SunPosition, sunAngle: Double) {
        val lengthM = (geometry.overallHeight / tan(Math.toRadians(max(sun.elevationDeg, 0.5))))
            .coerceAtMost(geometry.overallLength * 0.6)
        val dx = (-sin(sunAngle) * px(lengthM)).toFloat()
        val dy = (cos(sunAngle) * px(lengthM)).toFloat()
        val r = bodyRect
        val inset = px(0.25) // 둥근 모서리만큼 안쪽 점을 써서 그림자 모서리가 차체보다 튀어나오지 않게
        val corners = listOf(
            PointF(r.left + inset, r.top), PointF(r.right - inset, r.top),
            PointF(r.right, r.top + inset), PointF(r.right, r.bottom - inset),
            PointF(r.right - inset, r.bottom), PointF(r.left + inset, r.bottom),
            PointF(r.left, r.bottom - inset), PointF(r.left, r.top + inset),
        )
        val hull = convexHull(corners + corners.map { PointF(it.x + dx, it.y + dy) })
        val path = Path().apply {
            moveTo(hull[0].x, hull[0].y)
            hull.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        fill.color = Color.argb(0x09, 0, 0, 0)
        fill.pathEffect = CornerPathEffect(px(0.4))
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(centerXpx, centerYpx, ringRadius, Path.Direction.CW) }) // 바깥 원 안에서만
        canvas.drawPath(path, fill)
        canvas.restore()
        fill.pathEffect = null
    }

    /** 차체 옆면 한 겹. 맨 아래 겹에만 디자인 가이드 Shadow Level 1(Y 6, Blur 24, 8%)을 준다. */
    private fun drawBodySide(canvas: Canvas, bottom: Boolean) {
        val radius = px(0.42)
        bodyPaint.color = color(if (inTunnel) R.color.ivi_tunnel_side else R.color.ivi_vehicle_side)
        if (bottom) bodyPaint.setShadowLayer(dp(12f), 0f, dp(6f), Color.argb(0x14, 0, 0, 0)) else bodyPaint.clearShadowLayer()
        canvas.drawRoundRect(bodyRect, radius, radius, bodyPaint)
        bodyPaint.clearShadowLayer()
    }

    private fun drawBody(canvas: Canvas) {
        val r = bodyRect
        val radius = px(0.42)
        bodyPaint.color = color(if (inTunnel) R.color.ivi_tunnel else R.color.ivi_vehicle_body)
        canvas.drawRoundRect(r, radius, radius, bodyPaint)

        stroke.color = color(R.color.ivi_vehicle_outline)
        stroke.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(r, radius, radius, stroke)

        // 사이드미러
        fill.color = color(R.color.ivi_vehicle_outline)
        val mirrorX = 0.95
        listOf(1.0, -1.0).forEach { side ->
            val y = side * (geometry.overallWidth / 2 + 0.07)
            val m = RectF(screenX(y + 0.07), screenY(mirrorX + 0.06), screenX(y - 0.07), screenY(mirrorX - 0.06))
            m.sort()
            canvas.drawRoundRect(m, px(0.04), px(0.04), fill)
        }
    }

    private fun drawGlass(canvas: Canvas, cabin: CabinSun) {
        val g = geometry
        val litWindows = geometry.seats
            .filter { it in occupied }
            .mapNotNull { seat -> cabin.seats[seat]?.takeIf { it.exposure == SunExposure.GLARE || it.exposure == SunExposure.DIRECT }?.window }
            .toSet()

        fun paintFor(window: Window): Paint = glassPaint.apply {
            color = when {
                inTunnel -> color(R.color.ivi_tunnel_glass)
                window in litWindows -> ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x66)
                else -> color(R.color.ivi_vehicle_glass)
            }
        }

        val wb = g.windshieldBottom
        val wt = g.windshieldTop
        canvas.drawPath(trapezoid(wb.x, g.glassHalfWidth - 0.02, wt.x, g.glassHalfWidth - 0.08), paintFor(Window.WINDSHIELD))

        val rt = g.rearGlassTop
        val rb = g.rearGlassBottom
        canvas.drawPath(trapezoid(rt.x, g.glassHalfWidth - 0.12, rb.x, g.glassHalfWidth - 0.08), paintFor(Window.REAR_GLASS))

        // 옆창: 차체 가장자리 안쪽 얇은 띠. 맨 앞 창은 A필러 아래쪽에서 시작한다.
        val aPillarBase = wb.x - 0.30
        listOf(true, false).forEach { left ->
            val side = if (left) 1.0 else -1.0
            g.sideGlass.forEach { glass ->
                val outer = side * (g.overallWidth / 2 - 0.05)
                val inner = side * (g.overallWidth / 2 - 0.12)
                val rect = RectF(screenX(outer), screenY(minOf(glass.frontX, aPillarBase)), screenX(inner), screenY(glass.rearX))
                rect.sort()
                canvas.drawRoundRect(rect, px(0.03), px(0.03), paintFor(Window.side(left, glass.row)))
            }
        }
    }

    /** 앞뒤 두 x 위치에서 폭이 다른 사다리꼴. */
    private fun trapezoid(x1: Double, half1: Double, x2: Double, half2: Double) = Path().apply {
        moveTo(screenX(half1), screenY(x1))
        lineTo(screenX(-half1), screenY(x1))
        lineTo(screenX(-half2), screenY(x2))
        lineTo(screenX(half2), screenY(x2))
        close()
    }

    /** 좌석 크기는 같은 줄 옆 좌석과의 간격으로 정한다 (독립 시트는 넓게, 3인 벤치는 좁게). */
    private fun seatRect(seat: Seat): RectF {
        val eye = geometry.eyes.getValue(seat)
        val front = eye.x >= geometry.firstRowX - VehicleGeometry.SAME_ROW_M
        val nearestNeighbor = geometry.seats
            .filter { it != seat && geometry.sameRow(it, seat) }
            .minOfOrNull { kotlin.math.abs(geometry.eyes.getValue(it).y - eye.y) } ?: 0.8
        val halfWidth = minOf(0.25, nearestNeighbor / 2 - 0.02)
        val centerX = eye.x - if (front) 0.18 else 0.15
        val halfLength = if (front) 0.29 else 0.26
        return RectF(
            screenX(eye.y + halfWidth), screenY(centerX + halfLength),
            screenX(eye.y - halfWidth), screenY(centerX - halfLength),
        )
    }

    private fun drawSeat(canvas: Canvas, seat: Seat) {
        val rect = seatRect(seat)
        val status = status(seat)
        val radius = px(0.08)

        canvas.save()
        if (seat == pressedSeat) canvas.scale(PRESSED_SCALE, PRESSED_SCALE, rect.centerX(), rect.centerY())

        fill.color = color(status.fill)
        canvas.drawRoundRect(rect, radius, radius, fill)
        stroke.color = color(if (seat in occupied) status.color else R.color.ivi_vehicle_outline)
        stroke.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(rect, radius, radius, stroke)

        if (seat in occupied) {
            val eye = geometry.eyes.getValue(seat)
            fill.color = color(if (inTunnel) R.color.ivi_tunnel_occupant else R.color.ivi_vehicle_occupant)
            canvas.drawCircle(screenX(eye.y), screenY(eye.x - 0.04), px(0.105), fill)
        }
        canvas.restore()
    }

    private fun drawSteeringWheel(canvas: Canvas) {
        val driver = geometry.eyes.getValue(Seat.DRIVER)
        val x = screenY(driver.x + 0.42)
        stroke.color = color(R.color.ivi_text_tertiary)
        stroke.strokeWidth = dp(3f)
        stroke.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(screenX(driver.y + 0.17), x, screenX(driver.y - 0.17), x, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
    }

    private fun drawSunMarker(canvas: Canvas, sun: SunPosition) {
        val azimuth = screenAngle(sun.azimuthDeg)
        val ringPoint = onRing(azimuth)
        if (!sun.isUp) {
            // 지평선 아래: 바닥 원 가장자리에 빈 동그라미
            val p = project(ringPoint.x, ringPoint.y)
            stroke.color = color(R.color.ivi_sun_none)
            stroke.strokeWidth = dp(2f)
            canvas.drawCircle(p.x, p.y, dp(9f), stroke)
            val label = project(onRing(azimuth, ringRadius + dp(40f)).x, onRing(azimuth, ringRadius + dp(40f)).y)
            drawCentered(canvas, "해 없음", label.x, label.y, markerTextPaint)
            return
        }

        val p = skyPoint(sun)
        // 해 바로 아래 바닥 지점까지 점선: 해가 얼마나 높이 떠 있는지 보여준다
        val el = Math.toRadians(sun.elevationDeg)
        val groundRing = onRing(azimuth, (ringRadius * cos(el)).toFloat())
        val ground = project(groundRing.x, groundRing.y)
        stroke.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x99)
        stroke.strokeWidth = dp(1.5f)
        stroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f)
        canvas.drawLine(p.x, p.y, ground.x, ground.y, stroke)
        stroke.pathEffect = null
        fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0x55)
        canvas.drawOval(RectF(ground.x - dp(7f), ground.y - dp(7f) * TILT, ground.x + dp(7f), ground.y + dp(7f) * TILT), fill)

        // 해에서 차 쪽으로 뻗는 빛줄기
        val roof = PointF(centerXpx, centerYpx - bodyDepth)
        val tip = PointF(p.x + (roof.x - p.x) * 0.45f, p.y + (roof.y - p.y) * 0.45f)
        stroke.shader = LinearGradient(
            p.x, p.y, tip.x, tip.y,
            ColorUtils.setAlphaComponent(color(R.color.ivi_sun), 0xAA), Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        stroke.strokeWidth = dp(3f)
        stroke.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(p.x, p.y, tip.x, tip.y, stroke)
        stroke.shader = null
        stroke.strokeCap = Paint.Cap.BUTT

        // 산·건물에 가려졌으면 반투명하게 (해가 뒤에 숨어 있음)
        val hidden = shade != null
        fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), if (hidden) 0x18 else 0x40)
        canvas.drawCircle(p.x, p.y, dp(20f), fill)
        fill.color = ColorUtils.setAlphaComponent(color(R.color.ivi_sun), if (hidden) 0x70 else 0xFF)
        canvas.drawCircle(p.x, p.y, dp(11f), fill)

        // 건물 그늘이면 그 자리에 "00m 건물"이 붙으니 고도 글자는 겹치지 않게 뺀다
        if (!(shade == Route.Shade.BUILDING && blocker != null)) {
            drawCentered(canvas, "고도 %.1f°".format(sun.elevationDeg), p.x, p.y - dp(34f), markerTextPaint)
        }
    }

    private class Label(val seat: Seat, val status: Status, val align: Paint.Align, val textX: Float, var top: Float)

    /** 좌석 라벨은 차 바깥쪽(좌석이 있는 옆면, 가운데 좌석은 뒤쪽)에 두고, 같은 쪽 라벨끼리 겹치면 아래로 민다. */
    private fun drawLabels(canvas: Canvas) {
        val labels = geometry.seats.map { labelFor(it) }
        labels.groupBy { it.align }.values.forEach { group ->
            var bottom = Float.NEGATIVE_INFINITY
            group.sortedBy { it.top }.forEach { label ->
                if (label.top < bottom) label.top = bottom
                bottom = label.top + LABEL_HEIGHT_DP * resources.displayMetrics.density
            }
        }
        labels.forEach { label ->
            statusPaint.color = color(label.status.color)
            listOf(namePaint, statusPaint).forEach { it.textAlign = label.align }
            canvas.drawText(label.seat.label, label.textX, label.top + dp(14f), namePaint)
            canvas.drawText(label.status.text, label.textX, label.top + dp(36f), statusPaint)
        }
    }

    private fun labelFor(seat: Seat): Label {
        val eye = geometry.eyes.getValue(seat)
        val seatCenterY = seatRect(seat).centerY()
        val body = bodyRect
        val gap = dp(22f)
        val status = status(seat)

        // 차 기준(회전 전) 위치와 바깥 방향
        val (anchorX, anchorY) = when {
            eye.y > 0.1 -> body.left - gap to seatCenterY
            eye.y < -0.1 -> body.right + gap to seatCenterY
            else -> centerXpx to body.bottom + gap
        }
        val (outX, outY) = when {
            eye.y > 0.1 -> -1f to 0f
            eye.y < -0.1 -> 1f to 0f
            else -> 0f to 1f
        }
        // 바닥 평면에서 돌린 뒤, 기울기와 차체 높이를 반영해 화면 위치로
        val rotated = rotate(anchorX, anchorY, carScreenDeg)
        val anchor = project(rotated.x, rotated.y, bodyDepth / LIFT)
        val a = Math.toRadians(carScreenDeg)
        val rawX = outX * cos(a) - outY * sin(a)
        val rawY = (outX * sin(a) + outY * cos(a)) * TILT
        val length = kotlin.math.hypot(rawX, rawY).coerceAtLeast(1e-6)
        val outScreenX = rawX / length
        val outScreenY = rawY / length

        // 글자 상자를 바깥 방향으로 상자 크기만큼 밀어내 차체와 겹치지 않게 한다.
        val boxWidth = maxOf(namePaint.measureText(seat.label), statusPaint.measureText(status.text))
        val boxHeight = dp(LABEL_HEIGHT_DP - 6f)
        val push = (kotlin.math.abs(outScreenX) * boxWidth / 2 + kotlin.math.abs(outScreenY) * boxHeight / 2).toFloat()
        val boxCenterX = anchor.x + (outScreenX * push).toFloat()
        val top = anchor.y + (outScreenY * push).toFloat() - boxHeight / 2

        // 상자 안에서는 차에 가까운 쪽으로 글자를 붙인다.
        val (align, textX) = when {
            outScreenX < -0.4 -> Paint.Align.RIGHT to boxCenterX + boxWidth / 2
            outScreenX > 0.4 -> Paint.Align.LEFT to boxCenterX - boxWidth / 2
            else -> Paint.Align.CENTER to boxCenterX
        }
        return Label(seat, status, align, textX, top)
    }
    private class Status(val text: String, val color: Int, val fill: Int, val window: Window?)

    private fun status(seat: Seat): Status {
        if (seat !in occupied) return Status("빈 좌석", R.color.ivi_text_tertiary, if (inTunnel) R.color.ivi_tunnel_seat else R.color.ivi_vehicle_seat_empty, null)
        val seatSun = cabin?.seats?.get(seat) ?: return Status("-", R.color.ivi_text_tertiary, R.color.ivi_vehicle_seat_empty, null)
        return when (seatSun.exposure) {
            SunExposure.GLARE -> Status("눈부심", R.color.ivi_sun_glare, R.color.ivi_sun_glare_fill, seatSun.window)
            SunExposure.DIRECT -> Status("직사광", R.color.ivi_sun_direct, R.color.ivi_sun_direct_fill, seatSun.window)
            SunExposure.SHADE -> Status("그늘", R.color.ivi_sun_shade, R.color.ivi_sun_shade_fill, null)
            SunExposure.NO_SUN -> Status("해 없음", R.color.ivi_sun_none, R.color.ivi_surface, null)
            SunExposure.COVERED -> Status("터널", R.color.ivi_tunnel, R.color.ivi_tunnel_seat, null)
            SunExposure.TERRAIN -> Status(if (shade == Route.Shade.BUILDING) "건물 그늘" else "산 그늘", R.color.ivi_sun_shade, R.color.ivi_sun_shade_fill, null)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editable) return false
        val hit = seatAt(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedSeat = hit
                invalidate()
                return hit != null
            }
            MotionEvent.ACTION_MOVE -> if (pressedSeat != null && hit != pressedSeat) {
                pressedSeat = null
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val seat = pressedSeat
                pressedSeat = null
                invalidate()
                if (seat != null && hit == seat) {
                    performClick()
                    onSeatTap?.invoke(seat)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedSeat = null
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun seatAt(x: Float, y: Float): Seat? {
        val slop = dp(6f)
        // 화면 좌표 → 바닥 평면(기울기·차체 높이 되돌리기) → 회전 전 차 기준 좌표
        val planeY = centerYpx + (y + bodyDepth - centerYpx) / TILT
        val p = rotate(x, planeY, -carScreenDeg)
        return geometry.seats.firstOrNull { seat ->
            seatRect(seat).apply { inset(-slop, -slop) }.contains(p.x, p.y)
        }
    }

    private fun drawCentered(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, x, y - (paint.descent() + paint.ascent()) / 2, paint)
    }

    private fun convexHull(points: List<PointF>): List<PointF> {
        val sorted = points.sortedWith(compareBy({ it.x }, { it.y }))
        fun cross(o: PointF, a: PointF, b: PointF) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val lower = mutableListOf<PointF>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) lower.removeAt(lower.lastIndex)
            lower += p
        }
        val upper = mutableListOf<PointF>()
        for (p in sorted.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) upper.removeAt(upper.lastIndex)
            upper += p
        }
        return lower.dropLast(1) + upper.dropLast(1)
    }

    private fun textPaint(sp: Float, colorRes: Int, typeface: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        color = color(colorRes)
        this.typeface = typeface
    }

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private companion object {
        /** 바닥을 내려다보는 각도 35°: 바닥은 세로로 sin(35°)만큼 눌리고, 높이는 cos(35°)만큼 보인다. */
        const val VIEW_PITCH_DEG = 35.0
        const val LABEL_HEIGHT_DP = 50f // 좌석 라벨 두 줄(이름, 상태)의 높이
        /** 차선 간격(m, 화면 기준). */
        const val DASH_PERIOD_M = 2.2
        /** 터널 단면 간격(m, 화면 기준). */
        const val TUNNEL_ARCH_PERIOD_M = 2.8
        const val ARCH_SEGMENTS = 24
        /** 지형 격자: 좌우 칸 수(자료 간격 그대로), 앞뒤는 그 TERRAIN_DETAIL배 촘촘히. */
        const val TERRAIN_COLS = 41
        const val TERRAIN_DETAIL = 1.0
        /** 높이 과장 배율. 화면에서 산이 잘 보이도록. */
        const val TERRAIN_EXAGGERATION = 1.4
        /** 그림자: 해가 이보다 높으면 그림자가 짧아 그리지 않는다. 해 쪽으로 이만큼(실제 m)까지 가리는 땅을 찾는다. */
        const val SHADOW_MAX_ELEVATION_DEG = 35.0
        const val SHADOW_STEP_M = 60.0
        const val SHADOW_REACH_M = 1800.0
        const val SHADOW_ALPHA = 60f
        /** 해 양옆 이 각도(°)까지 하늘 가장자리 실루엣을 그린다. */
        const val SKYLINE_SPAN_DEG = 55.0
        /** 건물 실루엣을 보이게 그리는 최소 폭(해 양옆 °). */
        const val MIN_BUILDING_HALF_DEG = 6.0
        /** 가린 것(산·건물)을 그릴 때 최소 높이(°). */
        const val MIN_BLOCKER_DEG = 14.0
        /** 건물 그림자 최대 길이 (바닥 원 반지름 대비). 해가 낮으면 끝없이 길어져 줄무늬가 된다. */
        const val BUILDING_SHADOW_MAX = 0.35
        /** 시가지 블록 간격(실제 m)과 도로에서 떨어진 줄(실제 m). */
        const val CITY_LOT_M = 110.0
        val CITY_ROWS_M = listOf(380.0, 560.0, 760.0, 960.0)
        /** 실제 건물: 한 화면에 그리는 최대 개수(높은 것부터), 보이도록 키우는 최소 크기(실제 m). */
        const val MAX_REAL_BUILDINGS = 220
        const val MIN_BUILDING_M = 24.0
        val TILT = sin(Math.toRadians(VIEW_PITCH_DEG)).toFloat()
        val LIFT = cos(Math.toRadians(VIEW_PITCH_DEG)).toFloat()
    }
}
