package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.*
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.CameraMotion
import com.example.hyundai_sun.model3d.CameraRig
import com.example.hyundai_sun.model3d.GrandeurModel
import com.example.hyundai_sun.model3d.Inset
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Mat4
import com.example.hyundai_sun.model3d.SceneLook
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.route.Buildings
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.*

/**
 * 메인 화면 3D 카드. 분석은 CabinSunModel, 그리기는 GrandeurView.
 * 오른쪽 위: 시점 탭(외관·실내·좌석). 왼쪽 아래: 차광 미리보기 스위치. 좌석 상태는 3D 좌석 위에 핀으로 붙인다.
 * 웹 미리보기(tools/web-preview/app.html)와 같은 배치다.
 */
class GrandeurCabinView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    val renderer = GrandeurView(context)
    private var scene = VehicleScene()
    private var shade: Route.Shade? = null
    private var tunnel = false
    private var compact = false
    var onSeatTap: ((Seat) -> Unit)? = null
    private val overlay = SunOverlay(context)
    private val cameras = listOf(Camera.EXTERIOR, Camera.CABIN, Camera.TOP)
    private val tabs = SegmentedTabs(context).apply {
        fitted = false
        setItems(listOf("외관", "실내", "좌석"), dp(36), sp(14f))
        onSelected = { scene = scene.copy(camera = cameras[it], orbit = 0f, cameraPitch = 0f, zoom = 1f); update() }
        background = rounded(0xEBE9EBEF.toInt(), dp(14).toFloat())
    }
    private val protect = SwitchPill(context, "차광 미리보기").apply {
        setOnClickListener { scene = scene.copy(previewProtection = !scene.previewProtection); update() }
    }
    private val care = TextView(context).apply {
        textSize = 13f; setTextColor(color(R.color.ivi_text_secondary)); maxLines = 2
        setPadding(dp(4), dp(8), 0, 0)
    }
    private val renderStatus = TextView(context).apply {
        text = "차량을 불러오는 중"
        textSize = 13f
        setTextColor(color(R.color.ivi_text_secondary))
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = rounded(0xF5FFFFFF.toInt(), dp(18).toFloat())
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val controls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** 카드 위를 덮는 UI(정보 판, 미니 지도). 차는 나머지 빈 곳에 그린다. */
    var safeArea: Inset = Inset.NONE
        set(value) { if (field != value) { field = value; renderer.inset = value; overlay.invalidate() } }

    init {
        clipChildren = true
        // 카드의 둥근 모서리(20dp)에 맞춰 3D 화면을 자른다.
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(20).toFloat())
            }
        }
        clipToOutline = true
        renderer.backdrop = 0xFFF2F3F5.toInt()
        addView(renderer, LayoutParams(-1, -1))
        addView(overlay, LayoutParams(-1, -1))
        addView(tabs, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(14), 0) })
        controls.addView(protect, LinearLayout.LayoutParams(-2, dp(44)))
        controls.addView(care, LinearLayout.LayoutParams(-2, -2))
        addView(controls, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(14), 0, dp(14), dp(14)) })
        addView(renderStatus, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(72) })
        renderer.onFirstFrame = { renderStatus.visibility = GONE; overlay.invalidate() }
        renderer.onRenderError = {
            renderStatus.visibility = VISIBLE
            renderStatus.text = "3D 화면을 표시하지 못했습니다 · 햇빛 계산은 계속됩니다"
        }
        renderer.setOnTouchListener(CameraGestures(renderer, { scene.camera }, { CameraMotion.Pose(scene.orbit, scene.cameraPitch, scene.zoom) }) {
            scene = scene.copy(orbit = it.yaw, cameraPitch = it.pitch, zoom = it.zoom); update()
        })
        update()
    }

    fun appearance(paint: com.example.hyundai_sun.model3d.Paint, interior: Interior) {
        scene = scene.copy(paint = paint, interior = interior); update()
    }

    fun setRoad(route: Route?, distanceM: Double, shade: Route.Shade?, blocker: Buildings.Blocker?) {
        this.shade = shade; tunnel = route?.positionAtDistance(distanceM)?.inTunnel == true
        scene = scene.copy(distanceM = distanceM)
    }

    fun bind(geometry: VehicleGeometry, sun: SunPosition, dayPath: List<SunPosition>, cabin: CabinSun, occupied: Set<Seat>, headingDeg: Double, editable: Boolean) {
        val visible = sun.isUp && shade == null && !tunnel
        val plan = SunCareAdvisor.plan(geometry, sun, headingDeg, occupied, visible)
        scene = scene.copy(sunRelativeDeg = cabin.relativeBearingDeg, sunElevationDeg = sun.elevationDeg,
            sunVisible = visible, cabin = cabin, occupied = occupied, plan = plan)
        contentDescription = geometry.seats.joinToString(", ") { "${it.label}: ${cabin.seats[it]?.exposure}" }
        update()
    }

    private fun update() {
        tabs.select(cameras.indexOf(scene.camera))
        protect.on = scene.previewProtection
        // 평소 권고는 정보 판 '출발 전'에 이미 있다. 미리보기 중에만 무엇을 적용했는지 한 줄로 쓴다.
        val applied = scene.plan.actions.filter { it.kind != SunCareAction.Kind.CLEAR }.joinToString(" · ") { it.text }
        care.text = if (applied.isBlank()) "추가 차광 권고 없음 · 실제 차량 제어 아님" else "$applied · 실제 차량 제어 아님"
        care.visibility = if (scene.previewProtection && !compact) VISIBLE else GONE
        renderer.bind(scene); overlay.invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        compact = w < dp(330) || h < dp(260)
        tabs.visibility = if (compact) GONE else VISIBLE
        controls.visibility = if (compact) GONE else VISIBLE
        care.maxWidth = (w - safeArea.right - dp(28)).toInt().coerceAtLeast(dp(120))
        update()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity
    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun rounded(c: Int, radius: Float) = android.graphics.drawable.GradientDrawable().apply { setColor(c); cornerRadius = radius }

    /**
     * 3D 화면과 같은 카메라로 투영한 해 표시(지면 원, 하늘의 해, 해에서 차로 오는 빛줄기)와 좌석 핀.
     */
    private inner class SunOverlay(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = android.graphics.Path()
        private val rect = RectF()
        private val seatCentres: Map<Seat, com.example.hyundai_sun.cabin.Vec3> by lazy {
            // 모델이 아직 준비 중이면 빈 지도(핀 없음). 다음 그리기에서 다시 묻지 않도록 준비된 뒤에만 계산한다.
            GrandeurModel.model.parts.filter { it.name.startsWith("seat:") }.mapNotNull { part ->
                Seat.entries.firstOrNull { part.name == "seat:${it.name}" }?.let { it to SceneLook.centroid(part) }
            }.toMap()
        }

        private fun project(vp: FloatArray, x: Double, y: Double, z: Double): android.graphics.PointF? {
            val c = Mat4.transform(vp, x, y, z)
            if (c[3] <= 0.05) return null
            return android.graphics.PointF(((c[0] / c[3] * 0.5 + 0.5) * width).toFloat(), ((0.5 - c[1] / c[3] * 0.5) * height).toFloat())
        }

        override fun onDraw(c: Canvas) {
            if (compact || width == 0 || height == 0) return
            val vp = CameraRig.viewProjection(scene, width, height, safeArea).second
            val cx = -0.07
            val radius = if (scene.camera == Camera.TOP) 2.9 else 3.2
            // 지면 원
            path.reset()
            var started = false
            for (k in 0..96) {
                val a = 2 * PI * k / 96
                val q = project(vp, cx + radius * cos(a), radius * sin(a), 0.01) ?: continue
                if (!started) { path.moveTo(q.x, q.y); started = true } else path.lineTo(q.x, q.y)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1).toFloat()
            p.color = 0x1F9AA6B5
            c.drawPath(path, p)
            if (scene.sunVisible && scene.sunElevationDeg > 0) {
                val d = scene.sunDirection
                val sky = project(vp, cx + d.x * radius, d.y * radius, d.z * radius)
                val horizontal = hypot(d.x, d.y).coerceAtLeast(1e-6)
                val ground = radius * cos(Math.toRadians(scene.sunElevationDeg))
                val foot = project(vp, cx + d.x / horizontal * ground, d.y / horizontal * ground, 0.01)
                val car = project(vp, cx, 0.0, 0.9)
                if (sky != null) {
                    if (foot != null) {
                        p.color = 0x55E2A037
                        p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(3).toFloat(), dp(3).toFloat()), 0f)
                        c.drawLine(sky.x, sky.y, foot.x, foot.y, p)
                        p.pathEffect = null
                    }
                    if (car != null) {
                        p.color = 0x66E7B65A
                        c.drawLine(sky.x, sky.y, car.x, car.y, p)
                    }
                    p.style = Paint.Style.FILL
                    p.color = 0x55FFE7B0
                    c.drawCircle(sky.x, sky.y, dp(18).toFloat(), p)
                    p.color = 0xFFE2A037.toInt()
                    c.drawCircle(sky.x, sky.y, dp(7).toFloat(), p)
                    p.textSize = dp(12).toFloat()
                    p.textAlign = Paint.Align.CENTER
                    p.typeface = Typeface.DEFAULT
                    p.color = 0xFF8A6A2E.toInt()
                    c.drawText("해 ${scene.sunElevationDeg.roundToInt()}°", sky.x, sky.y - dp(24), p)
                }
            }
            if (scene.cutaway && GrandeurModel.isReady) drawPins(c, vp)
        }

        /** 좌석마다 머리받침 위에 '좌석 · 상태' 알약. 빈 가운데 좌석은 생략. */
        private fun drawPins(c: Canvas, vp: FloatArray) {
            val pad = dp(8).toFloat()
            val dot = dp(4).toFloat()
            val h = dp(22).toFloat()
            for (seat in listOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT)) {
                val occupied = seat in scene.occupied
                if (seat == Seat.REAR_CENTER && !occupied) continue
                val centre = seatCentres[seat] ?: continue
                val at = project(vp, centre.x - 0.12, centre.y, 1.02) ?: continue
                val exposure = scene.cabin?.seats?.get(seat)?.exposure
                val (state, tint) = when {
                    !occupied -> "빈 좌석" to R.color.ivi_sun_none
                    exposure == SunExposure.GLARE -> "눈부심" to R.color.ivi_sun_glare
                    exposure == SunExposure.DIRECT -> "햇빛" to R.color.ivi_sun_direct
                    else -> "그늘" to R.color.ivi_sun_shade
                }
                p.textSize = dp(12).toFloat()
                p.textAlign = Paint.Align.LEFT
                p.typeface = Typeface.DEFAULT
                val whoW = p.measureText(seat.label)
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                val stateW = p.measureText(state)
                val w = pad + dot * 2 + dp(6) + whoW + dp(5) + stateW + pad
                // 탑뷰는 좌석이 촘촘해 알약이 겹친다: 차체 바깥 옆으로 빼고 가는 선으로 잇는다
                val side = if (scene.camera == Camera.TOP && seat != Seat.REAR_CENTER) {
                    val edge = project(vp, centre.x - 0.12, if (centre.y > 0) 1.0 else -1.0, 1.02)
                    edge?.let { e -> if (e.x >= at.x) 1 else -1 } to edge
                } else null to null
                val left: Float
                val bottom: Float
                p.style = Paint.Style.FILL
                if (side.first != null && side.second != null) {
                    val dir = side.first!!
                    val edgeX = side.second!!.x + dir * dp(10)
                    left = if (dir > 0) edgeX else edgeX - w
                    bottom = at.y + h / 2
                    p.color = 0x6615181D
                    c.drawRect(minOf(at.x, edgeX), at.y - dp(1) / 2f, maxOf(at.x, edgeX), at.y + dp(1) / 2f, p)
                    c.drawCircle(at.x, at.y, dp(3).toFloat(), p)
                    p.color = 0xF5FFFFFF.toInt()
                } else {
                    left = at.x - w / 2
                    bottom = at.y - dp(6)
                    p.color = 0xF5FFFFFF.toInt()
                    c.drawRect(at.x - dp(1), bottom, at.x + dp(1), bottom + dp(5), p)
                }
                rect.set(left, bottom - h, left + w, bottom)
                c.drawRoundRect(rect, h / 2, h / 2, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1).toFloat() / 2
                p.color = 0x1A15181D
                c.drawRoundRect(rect, h / 2, h / 2, p)
                p.style = Paint.Style.FILL
                p.color = color(tint)
                c.drawCircle(left + pad + dot, bottom - h / 2, dot, p)
                val base = bottom - h / 2 + dp(4)
                var x = left + pad + dot * 2 + dp(6)
                p.typeface = Typeface.DEFAULT
                p.color = color(R.color.ivi_text_secondary)
                c.drawText(seat.label, x, base, p)
                x += whoW + dp(5)
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                p.color = color(if (occupied) R.color.ivi_text_primary else R.color.ivi_text_tertiary)
                c.drawText(state, x, base, p)
            }
        }
    }
}
