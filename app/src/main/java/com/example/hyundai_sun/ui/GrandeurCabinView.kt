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
        set(value) { if (field != value) { field = value; renderer.inset = frame; overlay.invalidate() } }

    /** 좌석 라벨을 차 바깥 오른쪽에 둘 자리(실내 절개 시점, 빈 곳이 넉넉할 때만). 탑뷰는 좌우에 이미 자리가 있다. */
    private val frame: Inset get() =
        if (scene.cutaway && scene.camera != Camera.TOP && !compact && width - safeArea.left - safeArea.right > dp(560))
            safeArea.copy(right = safeArea.right + dp(128)) else safeArea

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
        care.text = "$applied · 실제 차량 제어 아님"
        // 적용한 것이 없으면 빈 알림("추가 차광 권고 없음")은 띄우지 않는다
        care.visibility = if (scene.previewProtection && !compact && applied.isNotBlank()) VISIBLE else GONE
        renderer.inset = frame
        renderer.bind(scene); overlay.invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        compact = w < dp(330) || h < dp(260)
        renderer.inset = frame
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
            val vp = CameraRig.viewProjection(scene, width, height, frame).second
            val cx = -0.07
            val radius = if (scene.camera == Camera.TOP) 2.9 else 3.2
            // 지면 원: 가까운 쪽은 또렷하게, 먼 쪽은 옅고 굵게(초점 밖처럼) 그려 깊이를 준다
            val eye = CameraRig.rig(scene, width.toDouble() / height).eye
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            var prev: android.graphics.PointF? = null
            for (k in 0..96) {
                val a = 2 * PI * k / 96
                val x = cx + radius * cos(a)
                val y = radius * sin(a)
                val q = project(vp, x, y, 0.01)
                if (q != null && prev != null) {
                    val far = (hypot(x - eye.x, y - eye.y) - hypot(cx - eye.x, eye.y)) / radius // -1 가까움 .. 1 멂
                    val t = ((far + 1) / 2).coerceIn(0.0, 1.0).toFloat()
                    p.strokeWidth = dp(1).toFloat() * (1f + 1.6f * t)
                    p.color = android.graphics.Color.argb((0x3A * (1f - 0.65f * t)).roundToInt(), 0x8E, 0x9A, 0xAA)
                    c.drawLine(prev.x, prev.y, q.x, q.y, p)
                }
                prev = q
            }
            p.strokeCap = Paint.Cap.BUTT
            // 해 자체(원반·헤일로·빛줄기)는 GL 렌즈 후처리가 그린다. 여기서는 땅까지 내린 점선과 고도 라벨만.
            val sunAt = com.example.hyundai_sun.model3d.PostFx.studioSun(scene)
            if (sunAt != null) {
                val sky = project(vp, sunAt.x, sunAt.y, sunAt.z)
                val foot = project(vp, sunAt.x, sunAt.y, 0.01)
                if (sky != null) {
                    if (foot != null) {
                        p.strokeWidth = dp(1).toFloat()
                        p.color = 0x66E2A037
                        p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(2).toFloat(), dp(4).toFloat()), 0f)
                        c.drawLine(sky.x, sky.y + dp(26), foot.x, foot.y, p)
                        p.pathEffect = null
                        p.style = Paint.Style.FILL
                        p.color = 0x40E2A037
                        rect.set(foot.x - dp(9), foot.y - dp(3), foot.x + dp(9), foot.y + dp(3))
                        c.drawOval(rect, p)
                    }
                    p.style = Paint.Style.FILL
                    p.textSize = dp(12).toFloat()
                    p.textAlign = Paint.Align.CENTER
                    p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    val label = "해 ${scene.sunElevationDeg.roundToInt()}°"
                    val tw = p.measureText(label)
                    val top = sky.y + dp(34)
                    rect.set(sky.x - tw / 2 - dp(9), top, sky.x + tw / 2 + dp(9), top + dp(22))
                    p.color = 0xE6FFFFFF.toInt()
                    c.drawRoundRect(rect, dp(11).toFloat(), dp(11).toFloat(), p)
                    p.color = 0xFF8A6A2E.toInt()
                    c.drawText(label, sky.x, top + dp(15), p)
                }
            }
            if (scene.cutaway && GrandeurModel.isReady) drawPins(c, vp)
        }

        /**
         * 좌석 라벨은 차를 가리지 않게 차 실루엣 바깥 좌우에 세로로 줄 세우고, 좌석 점에서 가는 꺾은선으로 잇는다.
         * 화면에서 왼쪽에 있는 좌석은 왼쪽, 오른쪽 좌석은 오른쪽(자리가 모자라면 반대쪽). 웹 app.html drawPins 와 같다.
         */
        private fun drawPins(c: Canvas, vp: FloatArray) {
            val pad = dp(8).toFloat()
            val dot = dp(4).toFloat()
            val h = dp(24).toFloat()
            val gap = dp(6).toFloat()
            // 차 실루엣의 화면 범위(차체 상자 8꼭짓점)
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            for (x in doubleArrayOf(-2.62, 2.48)) for (y in doubleArrayOf(-0.96, 0.96)) for (z in doubleArrayOf(0.0, 1.48)) {
                val q = project(vp, x, y, z) ?: continue
                minX = minOf(minX, q.x); maxX = maxOf(maxX, q.x)
            }
            if (minX > maxX) return
            val midX = (minX + maxX) / 2
            class Pin(val seat: Seat, val at: android.graphics.PointF, val state: String, val tint: Int, val occupied: Boolean, val w: Float, val whoW: Float) {
                var right = true
                var y = 0f
            }
            val pins = ArrayList<Pin>()
            for (seat in listOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT)) {
                val occupied = seat in scene.occupied
                if (seat == Seat.REAR_CENTER && !occupied) continue
                // 싼타페는 실내를 올려 쓴다(같은 좌석 메시)
                val centre = (seatCentres[seat] ?: continue).let { it + com.example.hyundai_sun.cabin.Vec3(0.0, 0.0, scene.vehicle.cabinLift) }
                val at = project(vp, centre.x - 0.12, centre.y, 1.02) ?: continue
                val exposure = scene.cabin?.seats?.get(seat)?.exposure
                val (state, tint) = when {
                    !occupied -> "빈 좌석" to R.color.ivi_sun_none
                    exposure == SunExposure.GLARE -> "눈부심" to R.color.ivi_sun_glare
                    exposure == SunExposure.DIRECT -> "햇빛" to R.color.ivi_sun_direct
                    else -> "그늘" to R.color.ivi_sun_shade
                }
                p.textSize = dp(12).toFloat()
                p.typeface = Typeface.DEFAULT
                val whoW = p.measureText(seat.label)
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                val w = pad + dot * 2 + dp(6) + whoW + dp(5) + p.measureText(state) + pad
                pins += Pin(seat, at, state, tint, occupied, w, whoW)
            }
            if (pins.isEmpty()) return
            val off = dp(28).toFloat()
            val widest = pins.maxOf { it.w }
            val roomRight = width - safeArea.right - dp(8) - (maxX + off) >= widest
            val roomLeft = (minX - off) - (safeArea.left + dp(8)) >= widest
            for (pin in pins) {
                val wantRight = pin.at.x >= midX
                pin.right = when {
                    wantRight && roomRight -> true
                    !wantRight && roomLeft -> false
                    // 둘 다 모자라면 오른쪽: 왼쪽 위에는 메인 정보 카드가 있다
                    else -> true
                }
            }
            // 한쪽마다 위에서 아래로, 겹치지 않게 내려 쌓고 화면 안으로 끌어올린다
            val top = safeArea.top + dp(8)
            val bottom = height - safeArea.bottom - dp(8)
            for (side in listOf(true, false)) {
                val list = pins.filter { it.right == side }.sortedBy { it.at.y }
                var next = top + h / 2
                for (pin in list) { pin.y = maxOf(pin.at.y, next); next = pin.y + h + gap }
                var limit = bottom - h / 2
                for (pin in list.asReversed()) { pin.y = minOf(pin.y, limit); limit = pin.y - h - gap }
            }
            for (pin in pins) {
                val dir = if (pin.right) 1f else -1f
                // 자리가 모자라면 화면 안으로 당긴다(차 가장자리에 조금 걸칠 수 있다)
                val edge = if (pin.right) minOf(maxX + off, width - safeArea.right - dp(8) - pin.w) else maxOf(minX - off, safeArea.left + dp(8) + pin.w)
                val left = if (pin.right) edge else edge - pin.w
                // 연결선: 좌석 점 → 라벨 앞 꺾임 → 라벨
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1).toFloat()
                p.color = 0x5915181D
                path.reset()
                path.moveTo(pin.at.x, pin.at.y)
                path.lineTo(edge - dir * dp(12), pin.y)
                path.lineTo(edge, pin.y)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
                p.color = 0xFFFFFFFF.toInt()
                c.drawCircle(pin.at.x, pin.at.y, dp(4).toFloat(), p)
                p.color = color(pin.tint)
                c.drawCircle(pin.at.x, pin.at.y, dp(5) / 2f, p)
                rect.set(left, pin.y - h / 2, left + pin.w, pin.y + h / 2)
                p.color = 0xF5FFFFFF.toInt()
                c.drawRoundRect(rect, h / 2, h / 2, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1).toFloat() / 2
                p.color = 0x1A15181D
                c.drawRoundRect(rect, h / 2, h / 2, p)
                p.style = Paint.Style.FILL
                p.color = color(pin.tint)
                c.drawCircle(left + pad + dot, pin.y, dot, p)
                val base = pin.y + dp(4)
                var x = left + pad + dot * 2 + dp(6)
                p.textAlign = Paint.Align.LEFT
                p.typeface = Typeface.DEFAULT
                p.color = color(R.color.ivi_text_secondary)
                c.drawText(pin.seat.label, x, base, p)
                x += pin.whoW + dp(5)
                p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                p.color = color(if (pin.occupied) R.color.ivi_text_primary else R.color.ivi_text_tertiary)
                c.drawText(pin.state, x, base, p)
            }
        }
    }
}
