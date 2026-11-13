package com.example.hyundai_sun.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.BuildConfig
import com.example.hyundai_sun.R
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.RouteSample
import com.example.hyundai_sun.route.Traffic
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Overlay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 경로 지도. 북쪽이 위인 밝은 지도에 같은 출발 → 도착의 경로들을 그린다.
 * 고른 경로: 교통 색 선 + 진행 방향 오른쪽에 나란히 눈부심 줄(밤에는 가로등 없는 구간) + 터널.
 * 다른 경로: 회색 선 (누르면 그 경로를 고른다). 지금 보는 지점은 내비처럼 방향 화살표로 표시한다.
 */
class RouteMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var onRouteSelected: ((Int) -> Unit)? = null
    var onScrub: ((Double) -> Unit)? = null
    /** 작은 창일 때 누르면 불린다 (크게 보기). */
    var onTapped: (() -> Unit)? = null
    /** 크게 볼 때 두 손가락으로 벌리면(확대) 불린다. */
    var onZoomIn: (() -> Unit)? = null
    private var pinch = 1f
    private val scaler = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean { pinch = 1f; return interactive }
        override fun onScale(detector: android.view.ScaleGestureDetector): Boolean { pinch *= detector.scaleFactor; return true }
        override fun onScaleEnd(detector: android.view.ScaleGestureDetector) { if (pinch > 1.35f) onZoomIn?.invoke() }
    })
    /** 크게 볼 때만 경로를 끌어 위치를 옮기고 다른 경로를 누를 수 있다. */
    var interactive = false
        set(value) { if (field != value) { field = value; map.invalidate() } }
    var navigationMode = false

    private val map: MapView
    private val routeOverlay = RouteOverlay()
    private val copyright = CopyrightOverlay(context).apply { setTextSize(10) }
    private val hasTiles = BuildConfig.MAP_TILE_URL.isNotBlank()

    private var routes: List<Route> = emptyList()
    private var selected = 0
    private var samples: List<RouteSample> = emptyList()
    private var night = false
    private var progress = 0.0
    private var sunAzimuth: Double? = null
    private var reveal = 1f
    private var revealAnimator: ValueAnimator? = null

    init {
        Configuration.getInstance().userAgentValue = "HyundaiSun/1.0"
        map = MapView(context).apply {
            if (hasTiles) {
                setTileSource(UrlTileSource(BuildConfig.MAP_TILE_URL))
            } else {
                setUseDataConnection(false)
                overlayManager.tilesOverlay.isEnabled = false
            }
            setMultiTouchControls(false)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            overlays.add(routeOverlay)
            if (hasTiles) overlays.add(copyright)
        }
        addView(map, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        clipToOutline = true
    }

    fun bind(routes: List<Route>, selected: Int, samples: List<RouteSample>, night: Boolean, progress: Double, sunAzimuth: Double?) {
        val tripChanged = routes.map { it.id } != this.routes.map { it.id }
        val routeChanged = tripChanged || selected != this.selected
        this.routes = routes
        this.selected = selected
        this.samples = samples
        this.night = night
        this.progress = progress
        this.sunAzimuth = sunAzimuth
        contentDescription = routes.getOrNull(selected)?.let { "${it.name} ${it.direction} 지도" }
        if (tripChanged) fit()
        if (routeChanged) {
            revealAnimator?.cancel()
            revealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener { reveal = it.animatedValue as Float; map.invalidate() }
                start()
            }
        }
        map.invalidate()
    }

    private val spriteReady: () -> Unit = { map.invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); CarSprite.listen(spriteReady) }
    override fun onDetachedFromWindow() { CarSprite.unlisten(spriteReady); super.onDetachedFromWindow() }

    fun onResume() = map.onResume()
    fun onPause() = map.onPause()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { fit() }
    }

    private fun fit() {
        if (routes.isEmpty() || map.width == 0) return
        val box = BoundingBox.fromGeoPoints(routes.flatMap { r -> r.nodes.map { GeoPoint(it.latitude, it.longitude) } })
        map.zoomToBoundingBox(box, false, dp(if (width > dp(500f)) 64f else 28f).toInt())
    }

    // 터치: 작은 창이면 눌러서 크게, 크게 볼 때는 경로를 끌어 위치 이동
    private var scrubbing = false
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(ev: MotionEvent?) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaler.onTouchEvent(event)
        if (scaler.isInProgress || event.pointerCount > 1) { scrubbing = false; return true }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                if (interactive) {
                    val (fraction, distance) = routeOverlay.nearestOnSelected(event.x, event.y)
                    if (distance < dp(36f)) {
                        scrubbing = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onScrub?.invoke(fraction)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> if (scrubbing) onScrub?.invoke(routeOverlay.nearestOnSelected(event.x, event.y).first)
            MotionEvent.ACTION_UP -> {
                val tap = hypot(event.x - downX, event.y - downY) < dp(10f)
                if (!scrubbing && tap) {
                    if (!interactive) onTapped?.invoke()
                    else routeOverlay.alternativeAt(event.x, event.y)?.let { onRouteSelected?.invoke(it) }
                }
                scrubbing = false
            }
            MotionEvent.ACTION_CANCEL -> scrubbing = false
        }
        return true
    }

    private inner class RouteOverlay : Overlay() {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sp(14f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val dash = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
        private val sunDash = DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f)
        private val path = Path()
        private val p = Point()

        /** 마지막으로 그린 고른 경로·다른 경로의 화면 좌표 (터치 판정용). */
        private var selectedPx: List<PointF> = emptyList()
        private var alternativePx: Map<Int, List<PointF>> = emptyMap()

        private fun project(route: Route, fraction: Double): PointF {
            val pos = route.positionAtFraction(fraction)
            map.projection.toPixels(GeoPoint(pos.latitude, pos.longitude), p)
            return PointF(p.x.toFloat(), p.y.toFloat())
        }

        private fun nodesPx(route: Route): List<PointF> {
            val step = (route.nodes.size / 600).coerceAtLeast(1) // 너무 촘촘하면 솎아서 그린다
            return route.nodes.filterIndexed { i, _ -> i % step == 0 || i == route.nodes.lastIndex }.map {
                map.projection.toPixels(GeoPoint(it.latitude, it.longitude), p)
                PointF(p.x.toFloat(), p.y.toFloat())
            }
        }

        override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
            if (shadow || routes.isEmpty()) return
            val alt = mutableMapOf<Int, List<PointF>>()
            routes.forEachIndexed { i, r ->
                if (i == selected) return@forEachIndexed
                val pts = nodesPx(r)
                alt[i] = pts
                stroke(canvas, pts, color(R.color.ivi_route_casing), dp(9f))
                stroke(canvas, pts, color(R.color.ivi_route_alternative), dp(5f))
            }
            alternativePx = alt
            val route = routes.getOrNull(selected) ?: return
            val pts = nodesPx(route)
            selectedPx = pts
            stroke(canvas, pts, color(R.color.ivi_route_casing), dp(12f))

            val shown = samples.filter { it.startFraction < reveal }
            // 터널: 실제 터널 구간을 이어진 선으로, 짙은 테두리를 둘러 그린다 (위에 교통 색이 올라간다)
            val limit = reveal * route.lengthM
            route.tunnels.filter { it.start < limit }.forEach { t ->
                val tp = tunnelPath(route, t.start, minOf(t.endInclusive, limit))
                if (tp.size >= 2) stroke(canvas, tp, color(R.color.ivi_tunnel_casing), dp(11f))
            }
            // 눈부심 줄: 진행 방향 오른쪽에 나란히
            shown.forEach { s ->
                val on = if (night) s.night && !s.lit && !s.tunnel else s.glare > 0f
                if (!on) return@forEach
                val a = project(route, s.startFraction); val b = project(route, minOf(s.endFraction, reveal.toDouble()))
                val dx = b.x - a.x; val dy = b.y - a.y; val len = hypot(dx, dy).takeIf { it > 0 } ?: return@forEach
                val nx = -dy / len * dp(9f); val ny = dx / len * dp(9f)
                val c = if (night) color(R.color.ivi_unlit) else color(R.color.ivi_sun)
                val alpha = if (night) 220 else (120 + 135 * s.glare).toInt().coerceAtMost(255)
                segment(canvas, PointF(a.x + nx, a.y + ny), PointF(b.x + nx, b.y + ny), withAlpha(c, alpha), dp(4f), Paint.Cap.ROUND)
            }
            // 교통 선
            shown.forEach { s ->
                val a = project(route, s.startFraction); val b = project(route, minOf(s.endFraction, reveal.toDouble()))
                segment(canvas, a, b, if (navigationMode) color(R.color.ivi_accent) else trafficColor(s.traffic), dp(6.5f), Paint.Cap.ROUND)
            }
            pin(canvas, pts.first(), route.startName, color(R.color.ivi_accent))
            pin(canvas, pts.last(), route.endName, color(R.color.ivi_traffic_jam))
            puck(canvas, route)
        }

        private fun tunnelPath(route: Route, from: Double, to: Double): List<PointF> {
            val inner = route.nodes.filter { it.distanceM > from && it.distanceM < to }.map {
                map.projection.toPixels(GeoPoint(it.latitude, it.longitude), p)
                PointF(p.x.toFloat(), p.y.toFloat())
            }
            return listOf(project(route, from / route.lengthM)) + inner + project(route, to / route.lengthM)
        }

        private val carPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val carRect = android.graphics.RectF()

        private fun puck(canvas: Canvas, route: Route) {
            val here = project(route, progress)
            val ahead = project(route, (progress + 0.003).coerceAtMost(1.0))
            val behind = project(route, (progress - 0.003).coerceAtLeast(0.0))
            val angle = atan2((ahead.x - behind.x).toDouble(), -(ahead.y - behind.y).toDouble())
            sunAzimuth?.let { az ->
                val a = Math.toRadians(az)
                val sx = here.x + sin(a).toFloat() * dp(44f)
                val sy = here.y - cos(a).toFloat() * dp(44f)
                line.pathEffect = sunDash
                segment(canvas, PointF(sx, sy), here, color(R.color.ivi_sun), dp(2f), Paint.Cap.ROUND)
                line.pathEffect = null
                fill.color = Color.WHITE; canvas.drawCircle(sx, sy, dp(8f), fill)
                fill.color = color(R.color.ivi_sun); canvas.drawCircle(sx, sy, dp(5.5f), fill)
            }
            // 작은 지도는 내비처럼 파란 위치 원, 크게 볼 때만 위에서 본 그랜저
            val car = CarSprite.get(CarSprite.Kind.TOP)?.takeIf { interactive }
            if (car != null && !car.isRecycled) {
                // 우리가 만든 그랜저를 위에서 본 그림. 진행 방향으로 돌리고 아래에 옅은 위치 원.
                fill.color = withAlpha(color(R.color.ivi_accent), 34); canvas.drawCircle(here.x, here.y, dp(26f), fill)
                val h = dp(44f)
                val w = h * car.width / car.height
                canvas.save()
                canvas.rotate(Math.toDegrees(angle).toFloat(), here.x, here.y)
                carRect.set(here.x - w / 2, here.y - h / 2, here.x + w / 2, here.y + h / 2)
                canvas.drawBitmap(car, null, carRect, carPaint)
                canvas.restore()
                return
            }
            fill.color = withAlpha(color(R.color.ivi_accent), 40); canvas.drawCircle(here.x, here.y, dp(20f), fill)
            fill.color = Color.WHITE; canvas.drawCircle(here.x, here.y, dp(13f), fill)
            fill.color = color(R.color.ivi_accent); canvas.drawCircle(here.x, here.y, dp(10f), fill)
            canvas.save()
            canvas.rotate(Math.toDegrees(angle).toFloat(), here.x, here.y)
            path.reset()
            path.moveTo(here.x, here.y - dp(6.5f))
            path.lineTo(here.x + dp(5f), here.y + dp(5f))
            path.lineTo(here.x, here.y + dp(2.5f))
            path.lineTo(here.x - dp(5f), here.y + dp(5f))
            path.close()
            fill.color = Color.WHITE; canvas.drawPath(path, fill)
            canvas.restore()
        }

        private fun pin(canvas: Canvas, at: PointF, name: String, c: Int) {
            fill.color = Color.WHITE; canvas.drawCircle(at.x, at.y, dp(8f), fill)
            fill.color = c; canvas.drawCircle(at.x, at.y, dp(5.5f), fill)
            label.color = color(R.color.ivi_text_primary)
            label.textAlign = if (at.x > map.width / 2) Paint.Align.RIGHT else Paint.Align.LEFT
            val dx = if (label.textAlign == Paint.Align.RIGHT) -dp(12f) else dp(12f)
            label.style = Paint.Style.STROKE; label.strokeWidth = dp(4f); label.color = Color.WHITE
            canvas.drawText(name, at.x + dx, at.y + dp(5f), label)
            label.style = Paint.Style.FILL; label.color = color(R.color.ivi_text_primary)
            canvas.drawText(name, at.x + dx, at.y + dp(5f), label)
        }

        private fun stroke(canvas: Canvas, pts: List<PointF>, c: Int, width: Float) {
            if (pts.size < 2) return
            path.reset()
            path.moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
            line.color = c; line.strokeWidth = width; line.strokeCap = Paint.Cap.ROUND
            canvas.drawPath(path, line)
        }

        private fun segment(canvas: Canvas, a: PointF, b: PointF, c: Int, width: Float, cap: Paint.Cap) {
            line.color = c; line.strokeWidth = width; line.strokeCap = cap
            canvas.drawLine(a.x, a.y, b.x, b.y, line)
        }

        fun nearestOnSelected(x: Float, y: Float): Pair<Double, Float> {
            val route = routes.getOrNull(selected) ?: return 0.0 to Float.MAX_VALUE
            var best = 0.0
            var bestD = Float.MAX_VALUE
            for (k in 0..300) {
                val f = k / 300.0
                val pt = project(route, f)
                val d = hypot(pt.x - x, pt.y - y)
                if (d < bestD) { bestD = d; best = f }
            }
            return best to bestD
        }

        fun alternativeAt(x: Float, y: Float): Int? = alternativePx.entries.firstOrNull { (_, pts) ->
            pts.any { hypot(it.x - x, it.y - y) < dp(22f) }
        }?.key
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

    private companion object {
        const val LONG_TUNNEL_M = 1000.0
    }

    private fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    /** {z}/{x}/{y} 자리표시가 있는 일반 타일 주소. */
    private class UrlTileSource(private val template: String) : OnlineTileSourceBase(
        "Custom", 0, 19, 256, "", arrayOf(template), attributionFor(template),
    ) {
        override fun getTileURLString(index: Long): String = template
            .replace("{z}", MapTileIndex.getZoom(index).toString())
            .replace("{x}", MapTileIndex.getX(index).toString())
            .replace("{y}", MapTileIndex.getY(index).toString())
    }
}

/** 지도 서비스별 출처 표시 (각 서비스 이용 약관에서 요구). */
private fun attributionFor(url: String) = when {
    "maptiler.com" in url -> "© MapTiler © OpenStreetMap contributors"
    else -> "© OpenStreetMap contributors"
}
