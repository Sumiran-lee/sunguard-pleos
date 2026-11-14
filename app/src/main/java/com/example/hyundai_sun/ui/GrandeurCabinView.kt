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
    private var route: Route? = null
    private var blocker: Buildings.Blocker? = null
    private var sunNow: SunPosition? = null
    private var heading = 0.0
    private var tunnel = false
    private var compact = false
    var onSeatTap: ((Seat) -> Unit)? = null
    private val overlay = SunOverlay(context)
    private val cameras = listOf(Camera.EXTERIOR, Camera.CABIN, Camera.TOP)
    /** '앞유리' 탭: 지붕을 걷어 낸 실내(CABIN)를 앞유리 쪽에서 가까이 (보닛은 화면 밖, 실내만). */
    private var interiorView = false
    /** 시점 탭: 글자만, 고른 탭은 진하게 + 짧은 밑줄. */
    private val tabBar = SegmentedTabs(context).apply {
        fitted = false; dark = false; sliding = true
        setItems(listOf("외관", "실내", "좌석"), dp(38), 15f * resources.displayMetrics.scaledDensity)
        pill = true
        onSelected = {
            val from = cameras.indexOf(scene.camera)
            interiorView = false
            pushTransition(if (it >= from) 1 else -1)
            scene = scene.copy(camera = cameras[it], orbit = 0f, cameraPitch = 0f, zoom = 1f)
            update()
            onViewChanged?.invoke()
        }
    }
    /** 시점을 바꿀 때 지금 화면 사진: 옆으로 밀려 나가고 새 화면이 반대쪽에서 밀고 들어온다. */
    private val pushSnap = android.widget.ImageView(context).apply { visibility = GONE; scaleType = android.widget.ImageView.ScaleType.FIT_XY }
    private fun pushTransition(dir: Int) {
        if (renderer.width == 0) return
        val bmp = runCatching { renderer.getBitmap() }.getOrNull() ?: return
        val w = renderer.width * 0.35f
        val ease = android.view.animation.PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
        pushSnap.animate().cancel(); renderer.animate().cancel()
        pushSnap.setImageBitmap(bmp); pushSnap.visibility = VISIBLE; pushSnap.alpha = 1f; pushSnap.translationX = 0f
        pushSnap.animate().translationX(-dir * w).alpha(0f).setDuration(420).setInterpolator(ease)
            .withEndAction { pushSnap.visibility = GONE; pushSnap.setImageDrawable(null) }.start()
        renderer.translationX = dir * w; renderer.alpha = 0f
        renderer.animate().translationX(0f).alpha(1f).setDuration(420).setInterpolator(ease).start()
    }
    /** '탑승자' 켜기·끄기 칩 (탭 줄 안). 누르면 [onOccupant]. */
    val occupantChip: TextView = TextView(context).apply {
        text = "탑승자"; textSize = 15f; gravity = Gravity.CENTER
        setPadding(dp(18), 0, dp(18), 0)
        setOnClickListener { onOccupant?.invoke() }
    }
    var onOccupant: (() -> Unit)? = null
    /** 탭 바탕: 연회색 알약 (차량 시각 모드 아래 독과 같은 모양). */
    private val tabs = LinearLayout(context).apply {
        setPadding(dp(4), dp(4), dp(4), dp(4))
        clipToPadding = false; clipChildren = false
        background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFFEEF0F3.toInt()); cornerRadius = dp(30).toFloat() }
        gravity = Gravity.CENTER_VERTICAL
        addView(tabBar)
        // 시점과 따로 켜고 끄는 '탑승자' (외관+탑승자, 실내+탑승자 모두 된다)
        addView(View(context).apply { setBackgroundColor(0x1F000000) }, LinearLayout.LayoutParams(dp(1), dp(20)).apply { setMargins(dp(6), 0, dp(6), 0) })
        addView(occupantChip, LinearLayout.LayoutParams(-2, dp(38)))
    }
    /** 탭과 같은 모양: 켜면 흰 알약이 떠 있고 굵은 검정 글씨. */
    fun setOccupant(on: Boolean) {
        occupantChip.background = if (on) android.graphics.drawable.GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(24).toFloat() } else null
        occupantChip.elevation = if (on) dp(2).toFloat() else 0f
        occupantChip.setTextColor(color(if (on) R.color.ivi_text_primary else R.color.ivi_text_secondary))
        occupantChip.typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
    }

    /** '탑승자 햇빛' 작은 창으로 쓴다: 지붕 없는 실내를 앞유리 쪽에서, 탭·상태 줄 없이. */
    private var inset = false
    /** 외관·실내·좌석 탭을 바꿨을 때. */
    var onViewChanged: (() -> Unit)? = null
    /** 지금 외관 시점인지 (탑승자 창은 외관일 때만 띄운다). */
    val isExterior: Boolean get() = !interiorView && scene.camera == Camera.EXTERIOR
    /** 좌석 범례를 창 밖에 그린다: [onLegend] 로 (좌석, 상태, 색) 목록을 넘긴다. */
    var legendOutside = false
    var onLegend: ((List<Triple<String, String, Int>>) -> Unit)? = null
    private var lastLegend: List<Triple<String, String, Int>>? = null
    /** 좌석 글자 칩("운전자 앞유리 햇빛" 등). 주행 화면에서는 끈다. */
    var showSeatChips = true
    /** 해가 화면 밖에 있어도 어느 쪽에서 오는지 가장자리에 해를 그린다 (주행 화면). */
    var sunEdge = false
    fun useAsInset() {
        inset = true
        showInterior(true)
    }

    /** 작은 창에서 좌석을 더 크게 (주행 화면): 실내 시점 확대. */
    fun zoomInterior(zoom: Float) {
        scene = scene.copy(zoom = zoom.coerceIn(INTERIOR_ZOOM, INTERIOR_ZOOM_MAX)); update()
    }

    /** 앞유리 쪽 실내 시점 켜기/끄기 (큰 화면에서 '크게 보기'). 끄면 외관으로. */
    fun showInterior(on: Boolean) {
        interiorView = on
        scene = if (on) scene.copy(camera = Camera.CABIN, orbit = 0f, cameraPitch = INTERIOR_PITCH, zoom = INTERIOR_ZOOM)
            else scene.copy(camera = Camera.EXTERIOR, orbit = 0f, cameraPitch = 0f, zoom = 1f)
        update()
    }

    private inner class TextTabs(context: Context, labels: List<String>, val onSelected: (Int) -> Unit) : LinearLayout(context) {
        private val items = labels.mapIndexed { i, label ->
            TextView(context).apply {
                text = label; textSize = 15f
                setPadding(0, dp(6), 0, dp(10))
                setOnClickListener { select(i); onSelected(i) }
            }
        }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.ivi_text_primary) }
        private var selected = 0
        init {
            orientation = HORIZONTAL
            setWillNotDraw(false)
            items.forEachIndexed { i, v -> addView(v, LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(22) }) }
            select(0)
        }
        fun select(i: Int) {
            selected = i
            items.forEachIndexed { k, v ->
                v.setTextColor(color(if (k == i) R.color.ivi_text_primary else R.color.ivi_text_tertiary))
                v.typeface = Typeface.create("sans-serif-medium", if (k == i) Typeface.BOLD else Typeface.NORMAL)
            }
            invalidate()
        }
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val v = items.getOrNull(selected) ?: return
            if (v.width == 0) return
            val r = dp(2).toFloat()
            canvas.drawRoundRect(v.left.toFloat(), v.bottom - dp(4f), v.left + minOf(v.width.toFloat(), dp(26).toFloat()), v.bottom - dp(4f) + r * 2, r, r, bar)
        }
        private fun dp(v: Float) = v * resources.displayMetrics.density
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
    /** 시뮬레이션 재생 중 지금 햇빛 상태 한마디 (정면 햇빛, 건물 그늘 …). */
    private val statusTitle = TextView(context).apply {
        textSize = 22f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(color(R.color.ivi_text_primary))
        compoundDrawablePadding = dp(10)
    }
    private val statusSub = TextView(context).apply {
        textSize = 13f
        setTextColor(color(R.color.ivi_text_secondary))
        setPadding(dp(19), dp(2), 0, 0)
    }
    private val status = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(statusTitle); addView(statusSub)
        visibility = GONE
    }

    /** 재생 중 상태: 색 점 + 큰 글씨 한 줄 + 회색 보조 줄(시각 · 해 고도). text 가 null 이면 숨긴다. */
    fun setStatus(text: String?, tint: Int, sub: String? = null) {
        if (text == null || inset) { status.visibility = GONE; return }
        statusTitle.text = text
        statusTitle.setCompoundDrawablesRelative(android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(tint); setSize(dp(9), dp(9)); setBounds(0, 0, dp(9), dp(9))
        }, null, null, null)
        statusSub.text = sub
        statusSub.visibility = if (sub == null) GONE else VISIBLE
        status.visibility = VISIBLE
    }

    /** 카드 위를 덮는 UI(정보 판, 미니 지도). 차는 나머지 빈 곳에 그린다. */
    var safeArea: Inset = Inset.NONE
        set(value) { if (field != value) { field = value; renderer.inset = frame; overlay.invalidate() } }

    /** 좌석 라벨을 차 바깥 오른쪽에 둘 자리(실내 절개 시점, 빈 곳이 넉넉할 때만). 탑뷰는 좌우에 이미 자리가 있다. */
    private val frame: Inset get() =
        if (interiorView) Inset(top = if (inset) 0f else dp(48).toFloat(), bottom = if (inset && !legendOutside) dp(64).toFloat() else 0f) else if (scene.cutaway && scene.camera != Camera.TOP && !compact && width - safeArea.left - safeArea.right > dp(560))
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
        renderer.backdrop = 0xFFFFFFFF.toInt()  // 카드와 같은 흰 바탕 (구분 없이)
        renderer.sunDisc = false  // 해는 아래 SunOverlay 가 부드럽게 그린다 (GL 별빛 모양 대신)
        addView(renderer, LayoutParams(-1, -1))
        addView(pushSnap, LayoutParams(-1, -1))
        addView(overlay, LayoutParams(-1, -1))
        addView(tabs, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(20), dp(2), 0, 0) })
        controls.addView(protect, LinearLayout.LayoutParams(-2, dp(44)))
        controls.addView(care, LinearLayout.LayoutParams(-2, -2))
        addView(controls, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(14), 0, dp(14), dp(14)) })
        addView(status, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(20), dp(66), 0, 0) })
        addView(renderStatus, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(72) })
        renderer.onFirstFrame = { renderStatus.visibility = GONE; overlay.invalidate() }
        renderer.onRenderError = {
            renderStatus.visibility = VISIBLE
            renderStatus.text = "3D 화면을 표시하지 못했습니다 · 햇빛 계산은 계속됩니다"
        }
        renderer.setOnTouchListener(CameraGestures(renderer, { scene.camera }, { CameraMotion.Pose(scene.orbit, scene.cameraPitch, scene.zoom) }) {
            scene = if (interiorView) scene.copy(
                orbit = it.yaw.coerceIn(-INTERIOR_YAW, INTERIOR_YAW),
                cameraPitch = it.pitch.coerceIn(INTERIOR_PITCH - 8f, INTERIOR_PITCH + 10f),
                zoom = it.zoom.coerceIn(INTERIOR_ZOOM, INTERIOR_ZOOM_MAX),
            ) else scene.copy(orbit = it.yaw, cameraPitch = it.pitch, zoom = it.zoom)
            update()
        })
        update()
    }

    fun appearance(paint: com.example.hyundai_sun.model3d.Paint, interior: Interior) {
        scene = scene.copy(paint = paint, interior = interior); update()
    }

    fun setRoad(route: Route?, distanceM: Double, shade: Route.Shade?, blocker: Buildings.Blocker?) {
        this.shade = shade; this.route = route; this.blocker = blocker
        tunnel = route?.positionAtDistance(distanceM)?.inTunnel == true
        scene = scene.copy(distanceM = distanceM)
    }

    fun bind(geometry: VehicleGeometry, sun: SunPosition, dayPath: List<SunPosition>, cabin: CabinSun, occupied: Set<Seat>, headingDeg: Double, editable: Boolean) {
        sunNow = sun; heading = headingDeg
        val visible = sun.isUp && shade == null && !tunnel
        val plan = SunCareAdvisor.plan(geometry, sun, headingDeg, occupied, visible)
        scene = scene.copy(sunRelativeDeg = cabin.relativeBearingDeg, sunElevationDeg = sun.elevationDeg,
            sunVisible = visible, cabin = cabin, occupied = occupied, plan = plan)
        contentDescription = geometry.seats.joinToString(", ") { "${it.label}: ${cabin.seats[it]?.exposure}" }
        update()
    }

    private fun update() {
        tabBar.select(if (interiorView) null else cameras.indexOf(scene.camera))
        protect.on = scene.previewProtection
        // 평소 권고는 정보 판 '출발 전'에 이미 있다. 미리보기 중에만 무엇을 적용했는지 한 줄로 쓴다.
        val applied = scene.plan.actions.filter { it.kind != SunCareAction.Kind.CLEAR }.joinToString(" · ") { it.text }
        care.text = "$applied · 실제 차량 제어 아님"
        // 적용한 것이 없으면 빈 알림("추가 차광 권고 없음")은 띄우지 않는다
        care.visibility = if (scene.previewProtection && !compact && applied.isNotBlank()) VISIBLE else GONE
        renderer.inset = frame
        // 실내: 지붕을 걷어 낸 절개 장면(CABIN)을 앞유리 쪽에서 들여다본다 (주행 화면 '앞유리' 시점, 뚜껑 없이)
        renderer.viewCamera = if (interiorView) Camera.WINDSHIELD else null
        // 앞유리 화면은 실내만: 룸미러·사이드미러를 숨긴다 (주행 화면은 그대로)
        renderer.hiddenParts = if (interiorView) listOf("mirror:", "in:roomMirror") else emptyList()
        renderer.bind(scene); overlay.invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        compact = !inset && (w < dp(330) || h < dp(260))
        renderer.inset = frame
        tabs.visibility = if (compact || inset) GONE else VISIBLE
        controls.visibility = GONE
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
            val vp = CameraRig.viewProjection(viewScene, width, height, frame).second
            // 스튜디오 비네트: 가운데는 그대로, 가장자리만 아주 살짝 어둡게 (차가 떠 보이게)
            vignette.shader = android.graphics.RadialGradient(width * 0.5f, height * 0.58f, maxOf(width, height) * 0.72f,
                intArrayOf(0x00000000, 0x00000000, 0x1A5A6474), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
            // (비네트 없이: 흰 바탕 그대로)
            val cx = -0.07
            val radius = if (scene.camera == Camera.TOP) 2.9 else 3.2
            // 지면 원: 가까운 쪽은 또렷하게, 먼 쪽은 옅고 굵게(초점 밖처럼) 그려 깊이를 준다
            val eye = CameraRig.rig(viewScene, width.toDouble() / height).eye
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
                    p.color = android.graphics.Color.argb((0x24 * (1f - 0.7f * t)).roundToInt(), 0x8E, 0x9A, 0xAA)
                    c.drawLine(prev.x, prev.y, q.x, q.y, p)
                }
                prev = q
            }
            p.strokeCap = Paint.Cap.BUTT
            // 해: 실제 방향의 하늘에 부드러운 원반 + 빛무리. 그늘이면 해를 가린 산 능선·건물을 해 앞에 세운다
            val sun = sunNow
            if (sun != null && sun.isUp && !tunnel && scene.camera != Camera.TOP) {
                // 건물 그늘이면 해는 건물 바로 뒤에 숨긴다 (drawBlocker 가 그린다)
                if (shade != Route.Shade.BUILDING) drawSun(c, vp, sun, dimmed = shade != null)
                if (shade != null) drawBlocker(c, vp, sun)
            }
            if (interiorView && !inset) drawRoundFrame(c)
            // 모델이 아직 준비 중이면 좌석 표시를 못 그린다: 준비될 때까지 다시 그린다
            if (scene.cutaway && !GrandeurModel.isReady) postInvalidateDelayed(300)
            if (scene.cutaway && GrandeurModel.isReady && showSeatChips) { if (interiorView) drawSeatChips(c, vp) else drawPins(c, vp) }
            if (sunEdge && sun != null && sun.isUp && !tunnel) drawSunEdge(c, vp, sun)
        }

        private val vignette = Paint()
        /** 화면에 실제로 쓰는 카메라의 장면 (실내 탭은 앞유리 시점). */
        private val viewScene get() = if (interiorView) scene.copy(camera = Camera.WINDSHIELD) else scene
        private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
            strokeWidth = resources.displayMetrics.density * 1.4f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(resources.displayMetrics.density * 2f, resources.displayMetrics.density * 4f), 0f)
        }
        private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }

        /** 차 기준(앞 x, 왼쪽 y, 위 z) 방향: 방위·고도(°) → 단위 벡터. */
        private fun dirOf(azimuthDeg: Double, elevationDeg: Double) =
            CabinSunModel.directionInVehicle(elevationDeg, CabinSunModel.relativeBearing(azimuthDeg, heading))

        /** 먼 방향(방위·고도)의 화면 위치. 카메라 뒤쪽이면 null. */
        private fun far(vp: FloatArray, azimuthDeg: Double, elevationDeg: Double): android.graphics.PointF? {
            val d = dirOf(azimuthDeg, elevationDeg)
            return project(vp, -0.07 + d.x * FAR_M, d.y * FAR_M, d.z * FAR_M)
        }

        /**
         * 해 쪽 지평선을 차 지붕 위로 끌어올리는 화면 이동량(px). 산·건물·해를 이 높이 위에 세워 차를 가리지 않게 한다.
         * 방향(좌우)과 서로의 높이 차는 실제 각도 그대로.
         */
        private fun lift(vp: FloatArray, sun: SunPosition): Float? {
            val horizon = far(vp, sun.azimuthDeg, 0.0) ?: return null
            val roof = project(vp, -0.07, 0.0, 1.55) ?: return null
            val base = minOf(horizon.y, roof.y - dp(14))
            return base - horizon.y
        }

        /** 해 방향 표시: 차 가운데에서 해 쪽(땅 위 방향)으로 뻗은 선이 화면 가장자리와 만나는 곳에 해 + 차로 오는 빛줄기. */
        private fun drawSunEdge(c: Canvas, vp: FloatArray, sun: SunPosition) {
            val d = dirOf(sun.azimuthDeg, sun.elevationDeg)
            val gl = hypot(d.x, d.y).coerceAtLeast(1e-6)
            val p0 = project(vp, -0.07, 0.0, 0.7) ?: return
            val p1 = project(vp, -0.07 + d.x / gl * 0.4, d.y / gl * 0.4, 0.7) ?: return
            var dx = p1.x - p0.x; var dy = p1.y - p0.y
            val len = hypot(dx, dy); if (len < 1e-3f) return
            dx /= len; dy /= len
            val m = dp(30).toFloat()
            val tx = if (dx > 0) (width - m - p0.x) / dx else if (dx < 0) (m - p0.x) / dx else Float.MAX_VALUE
            val ty = if (dy > 0) (height - m - p0.y) / dy else if (dy < 0) (m - p0.y) / dy else Float.MAX_VALUE
            val t = minOf(tx, ty).coerceAtLeast(0f)
            val sx = p0.x + dx * t; val sy = p0.y + dy * t
            // 빛줄기: 해에서 차 쪽으로 짧게 셋
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(3).toFloat()
            p.color = android.graphics.Color.argb(170, 255, 170, 60)
            for (k in -1..1) {
                val ox = -dy * k * dp(10); val oy = dx * k * dp(10)
                c.drawLine(sx - dx * dp(22) + ox, sy - dy * dp(22) + oy, sx - dx * dp(58) + ox * 1.6f, sy - dy * dp(58) + oy * 1.6f, p)
            }
            p.style = Paint.Style.FILL
            sunPaint.shader = android.graphics.RadialGradient(sx, sy, dp(34).toFloat(), intArrayOf(0x99FFC046.toInt(), 0x00FFB040), null, android.graphics.Shader.TileMode.CLAMP)
            c.drawCircle(sx, sy, dp(34).toFloat(), sunPaint)
            sunPaint.shader = null
            sunPaint.color = 0xFFFFA62A.toInt()
            c.drawCircle(sx, sy, dp(11).toFloat(), sunPaint)
        }

        /** 해: 하얀 심 + 따뜻한 빛무리 + 아주 옅은 넓은 빛. 그늘이면 흐리게. */
        private fun drawSun(c: Canvas, vp: FloatArray, sun: SunPosition, dimmed: Boolean) {
            // 예전 GL 해 자리(차 둘레 3.7 m 하늘). 그늘이면 흐리게 그리고, 가린 산·건물이 그 앞에 선다
            val d = dirOf(sun.azimuthDeg, sun.elevationDeg)
            val rr = com.example.hyundai_sun.model3d.PostFx.STUDIO_SUN_RADIUS
            val at = project(vp, -0.07 + d.x * rr, d.y * rr, d.z * rr) ?: return
            if (at.x < -dp(60) || at.x > width + dp(60)) return
            val k = if (dimmed) 0.5f else 1f
            // 해가 차 바로 뒤에 숨으면(차 실루엣 안) 그리지 않는다. 빛무리는 자르지 않는다 (잘린 자리가 네모 자국으로 보였다)
            val eye = CameraRig.rig(viewScene, width.toDouble() / height).eye
            val behind = hypot(-0.07 + d.x * rr - eye.x, d.y * rr - eye.y) > hypot(-0.07 - eye.x, eye.y)
            val hull = carHull(vp)
            if (behind && hull != null) {
                val r = android.graphics.RectF(); hull.computeBounds(r, true)
                val region = android.graphics.Region().apply { setPath(hull, android.graphics.Region(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())) }
                if (region.contains(at.x.toInt(), at.y.toInt())) return
            }
            // 예전 화면처럼: 해에서 바닥으로 내린 점선 + 바닥 점, 그 점에서 차로 오는 점선
            val gl = hypot(d.x, d.y).coerceAtLeast(1e-6)
            val foot = project(vp, -0.07 + d.x / gl * 3.2, d.y / gl * 3.2, 0.01)
            val car = project(vp, -0.07, 0.0, 0.01)
            if (foot != null) {
                c.save()
                if (behind && hull != null) c.clipOutPath(hull)  // 해가 차 뒤면 점선도 차 뒤로
                guide.color = android.graphics.Color.argb((150 * k).roundToInt(), 0xE2, 0xA0, 0x37)
                c.drawLine(at.x, at.y + dp(12), foot.x, foot.y, guide)
                if (car != null) {
                    guide.color = android.graphics.Color.argb((110 * k).roundToInt(), 0xE2, 0xA0, 0x37)
                    c.drawLine(foot.x, foot.y, car.x + (foot.x - car.x) * 0.45f, car.y + (foot.y - car.y) * 0.45f, guide)
                }
                sunPaint.shader = null
                sunPaint.color = android.graphics.Color.argb((90 * k).roundToInt(), 0xE2, 0xA0, 0x37)
                c.drawOval(foot.x - dp(10), foot.y - dp(4), foot.x + dp(10), foot.y + dp(4), sunPaint)
                c.restore()
            }
            val big = maxOf(width, height) * 0.55f
            sunPaint.shader = android.graphics.RadialGradient(at.x, at.y, big,
                intArrayOf(android.graphics.Color.argb((80 * k).roundToInt(), 255, 205, 120), android.graphics.Color.argb((28 * k).roundToInt(), 255, 220, 160), 0x00FFE8C0),
                floatArrayOf(0f, 0.35f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawCircle(at.x, at.y, big, sunPaint)
            val halo = dp(74).toFloat()
            sunPaint.shader = android.graphics.RadialGradient(at.x, at.y, halo,
                intArrayOf(android.graphics.Color.argb((245 * k).roundToInt(), 255, 196, 70), android.graphics.Color.argb((170 * k).roundToInt(), 255, 170, 55), android.graphics.Color.argb((60 * k).roundToInt(), 255, 160, 60), 0x00FFB040),
                floatArrayOf(0f, 0.16f, 0.42f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawCircle(at.x, at.y, halo, sunPaint)
            sunPaint.shader = null
            sunPaint.color = android.graphics.Color.argb((255 * k).roundToInt(), 255, 178, 36)  // 노란 주황 해
            c.drawCircle(at.x, at.y, dp(9).toFloat(), sunPaint)
        }

        /** 지금 해를 가린 것의 방위별 높이(°): 산이면 실제 지형 지평선, 건물이면 그 건물이 차지하는 방위만. */
        private fun blockerElevation(sun: SunPosition): ((Double) -> Double)? {
            val r = route ?: return null
            val d = scene.distanceM.coerceIn(0.0, r.lengthM)
            return when (shade) {
                Route.Shade.MOUNTAIN -> r.mountainHorizon?.let { h -> { az: Double -> h.elevationDeg(d, az) } }
                Route.Shade.BUILDING -> {
                    val b = blocker
                    val el = b?.elevationDeg ?: (sun.elevationDeg + 3)
                    val half = maxOf(b?.halfWidthDeg ?: 0.0, 14.0)  // 차 둘레에 세우면 좁은 건물은 기둥처럼 보여서 넓게
                    ({ az: Double -> if (abs((az - sun.azimuthDeg + 540).mod(360.0) - 180) <= half) el else 0.0 })
                }
                null -> null
            }
        }

        /** 차 겉모양 꼭짓점 표본 (모델 좌표). 실루엣을 상자로 잡으면 차 둘레가 네모나게 비어 보여서 실제 모양으로. */
        private val bodyPoints: FloatArray? by lazy {
            if (!GrandeurModel.isReady) return@lazy null
            val parts = GrandeurModel.model.parts.filter { !it.name.startsWith("seat:") }
            val total = parts.sumOf { it.vertexCount }
            val step = (total / 2400).coerceAtLeast(1)
            val out = ArrayList<Float>()
            var n = 0
            for (part in parts) for (v in 0 until part.vertexCount) {
                if (n++ % step != 0) continue
                val o = v * com.example.hyundai_sun.model3d.Part.STRIDE
                out += part.vertices[o]; out += part.vertices[o + 1]; out += part.vertices[o + 2]
            }
            out.toFloatArray()
        }

        /** 차 실루엣: 모델 꼭짓점을 화면에 투영한 볼록 껍질. 차 뒤에 있는 것을 그릴 때 이 부분을 비운다. */
        private fun carHull(vp: FloatArray): android.graphics.Path? {
            val src = (if (GrandeurModel.isReady) bodyPoints else null) ?: return null
            val pts = ArrayList<android.graphics.PointF>(src.size / 3)
            // 차 윤곽은 그랜저 모델에서 뽑는다. 싼타페는 더 높고 넓으니 그만큼 키운다
            val santa = scene.vehicle == com.example.hyundai_sun.model3d.Vehicle.SANTA_FE
            val sz = if (santa) 1.25 else 1.0; val sy = if (santa) 1.06 else 1.0
            for (k in 0 until src.size / 3) pts += project(vp, src[3 * k].toDouble(), src[3 * k + 1] * sy, src[3 * k + 2] * sz + (if (santa) 0.05 else 0.0)) ?: continue
            if (pts.size < 3) return null
            val sorted = pts.sortedWith(compareBy({ it.x }, { it.y }))
            fun cross(o: android.graphics.PointF, a: android.graphics.PointF, b: android.graphics.PointF) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
            val hull = ArrayList<android.graphics.PointF>()
            for (pass in 0..1) {
                val start = hull.size
                for (q in if (pass == 0) sorted else sorted.asReversed()) {
                    while (hull.size >= start + 2 && cross(hull[hull.size - 2], hull[hull.size - 1], q) <= 0) hull.removeAt(hull.size - 1)
                    hull += q
                }
                hull.removeAt(hull.size - 1)
            }
            return android.graphics.Path().apply { moveTo(hull[0].x, hull[0].y); hull.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        }

        /**
         * 해를 가린 것: 지면 원 바로 바깥 해 쪽에 실제 각도대로 세운다 (산이면 실제 지형 능선, 건물이면 그 건물 한 채).
         * 해가 낮아 몇 도밖에 안 되면 선처럼 보여서 가장 높은 곳이 14° 가 되게 키운다 (실제보다 높게만 → 해는 여전히 그 뒤).
         * 바닥에는 해 반대쪽으로 그림자를 눕힌다. 차보다 멀리 있는 부분은 차 실루엣만큼 비워 차 뒤에 선 것처럼.
         */
        private fun drawBlocker(c: Canvas, vp: FloatArray, sun: SunPosition) {
            val elevation = blockerElevation(sun) ?: return
            val building = shade == Route.Shade.BUILDING
            val span = if (building) maxOf(blocker?.halfWidthDeg ?: 0.0, 14.0) + 2.0 else 55.0
            val az = ArrayList<Double>(); val el = ArrayList<Double>()
            var a = -span
            while (a <= span) {
                val fade = if (building) 1.0 else ((span - abs(a)) / 18.0).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
                az += sun.azimuthDeg + a; el += maxOf(0.0, elevation((sun.azimuthDeg + a).mod(360.0))) * fade
                a += 1.0
            }
            val first = el.indexOfFirst { it > 0 }; val last = el.indexOfLast { it > 0 }
            if (first < 0) return
            val boost = maxOf(1.0, 14.0 / el.max())
            val rb = BLOCKER_RADIUS_M
            // 가장 높은 곳이 차 지붕(1.5 m)보다 확실히 높게: 차 뒤에 서도 지붕 위로 보인다. 모양(봉우리 비율)은 그대로
            val peakZ = maxOf(rb * kotlin.math.tan(Math.toRadians(el.max() * boost)), 2.15).coerceAtMost(2.6)
            val zScale = peakZ / el.max()
            val tops = ArrayList<android.graphics.PointF>(); val bottoms = ArrayList<android.graphics.PointF>()
            for (k in first..last) {
                val g = dirOf(az[k], 0.0)
                val t = dirOf(az[k], el[k] * boost)
                val gl = hypot(g.x, g.y)
                val bottom = project(vp, -0.07 + g.x / gl * rb, g.y / gl * rb, 0.01) ?: return
                // 꼭대기: 같은 바닥점 위로 실제 각도만큼 (원 둘레에서 본 높이)
                val top = project(vp, -0.07 + g.x / gl * rb, g.y / gl * rb, el[k] * zScale) ?: return
                tops += top; bottoms += bottom
            }
            val eye = CameraRig.rig(viewScene, width.toDouble() / height).eye
            val mid = dirOf(sun.azimuthDeg, 0.0)
            val behindCar = hypot(-0.07 + mid.x * rb - eye.x, mid.y * rb - eye.y) > hypot(-0.07 - eye.x, eye.y)
            val hull = carHull(vp)

            // 바닥 그림자: 가린 것 밑동에서 해 반대쪽으로, 지면 원 안에서만
            val away = dirOf(sun.azimuthDeg + 180.0, 0.0)
            val awl = hypot(away.x, away.y)
            val highest = el.max()
            val near = ArrayList<android.graphics.PointF>(); val farPts = ArrayList<android.graphics.PointF>()
            for (k in first..last step 2) {
                val g = dirOf(az[k], 0.0); val gl = hypot(g.x, g.y)
                val bx = -0.07 + g.x / gl * rb; val by = g.y / gl * rb
                val len = if (building) rb * 1.7 else rb * (0.35 + 1.25 * el[k] / highest)
                near += project(vp, bx, by, 0.01) ?: return
                farPts += project(vp, bx + away.x / awl * len, by + away.y / awl * len, 0.01) ?: return
            }
            val ground = android.graphics.Path()
            for (k in 0..72) {
                val ang = 2 * PI * k / 72
                val q = project(vp, -0.07 + 3.3 * cos(ang), 3.3 * sin(ang), 0.01) ?: continue
                if (ground.isEmpty) ground.moveTo(q.x, q.y) else ground.lineTo(q.x, q.y)
            }
            ground.close()
            path.reset()
            path.moveTo(near[0].x, near[0].y); near.drop(1).forEach { path.lineTo(it.x, it.y) }
            farPts.asReversed().forEach { path.lineTo(it.x, it.y) }; path.close()
            c.save()
            c.clipPath(ground)
            if (hull != null) c.clipOutPath(hull)
            // 차 가까이로 갈수록 옅어져 차 둘레에 끊긴 경계가 보이지 않게 (차 그림자는 GL 이 그린다)
            val carC = project(vp, -0.07, 0.0, 0.01)
            val carE = project(vp, -0.07 + 3.0, 0.0, 0.01)
            val carS = project(vp, -0.07, 3.0, 0.01)
            blockPaint.color = android.graphics.Color.WHITE
            if (carC != null && carE != null && carS != null) {
                val rx = maxOf(hypot(carE.x - carC.x, carE.y - carC.y), hypot(carS.x - carC.x, carS.y - carC.y)).coerceAtLeast(1f)
                val ry = minOf(hypot(carE.x - carC.x, carE.y - carC.y), hypot(carS.x - carC.x, carS.y - carC.y)).coerceAtLeast(1f)
                val shadowC = androidx.core.graphics.ColorUtils.setAlphaComponent(color(R.color.ivi_cast_shadow), 60)
                blockPaint.shader = android.graphics.RadialGradient(carC.x, carC.y, rx,
                    intArrayOf(shadowC and 0x00FFFFFF, shadowC and 0x00FFFFFF, shadowC, shadowC), floatArrayOf(0f, 0.62f, 0.95f, 1f),
                    android.graphics.Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(android.graphics.Matrix().apply { setScale(1f, ry / rx, carC.x, carC.y) })
                }
            } else blockPaint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(color(R.color.ivi_cast_shadow), 60)
            blockPaint.maskFilter = android.graphics.BlurMaskFilter(dp(8).toFloat(), android.graphics.BlurMaskFilter.Blur.NORMAL)
            c.drawPath(path, blockPaint)
            blockPaint.maskFilter = null
            blockPaint.shader = null
            blockPaint.color = android.graphics.Color.WHITE  // 실루엣은 불투명 (그림자 투명도가 남아 유리 상자처럼 비쳤다)
            c.restore()

            // 실루엣
            path.reset()
            path.moveTo(bottoms[0].x, bottoms[0].y)
            tops.forEach { path.lineTo(it.x, it.y) }
            bottoms.asReversed().forEach { path.lineTo(it.x, it.y) }
            path.close()
            c.save()
            // 건물·산이 차 앞에 와도 차를 덮지 않게 늘 차 모양은 비운다
            if (hull != null) c.clipOutPath(hull)
            val topY = tops.minOf { it.y }; val bottomY = bottoms.maxOf { it.y }
            if (building) {
                // 해: 건물 꼭대기 바로 뒤 (빛무리가 건물 위로 번지고, 원반은 건물에 반쯤 가린다)
                val sx = tops.sumOf { it.x.toDouble() }.toFloat() / tops.size
                val sy = topY + dp(6)
                val halo = dp(70).toFloat()
                sunPaint.shader = android.graphics.RadialGradient(sx, sy, halo,
                    intArrayOf(0xCCFFC446.toInt(), 0x66FFB040, 0x00FFB040), floatArrayOf(0f, 0.35f, 1f), android.graphics.Shader.TileMode.CLAMP)
                c.drawCircle(sx, sy, halo, sunPaint)
                sunPaint.shader = null
                sunPaint.color = 0xFFFFB224.toInt()
                c.drawCircle(sx, sy, dp(10).toFloat(), sunPaint)
            }
            val (hi, lo) = if (building) color(R.color.ivi_building_top) to color(R.color.ivi_building) else color(R.color.ivi_skyline_ridge) to color(R.color.ivi_skyline_mountain)
            blockPaint.shader = android.graphics.LinearGradient(0f, topY, 0f, bottomY, hi, lo, android.graphics.Shader.TileMode.CLAMP)
            blockPaint.alpha = 110  // 예전처럼 은은한 반투명 (뒤의 해가 비쳐 보인다)
            c.drawPath(path, blockPaint)
            blockPaint.alpha = 255
            blockPaint.shader = null
            edgePaint.strokeWidth = dp(1).toFloat() * 1.2f
            edgePaint.color = color(if (building) R.color.ivi_building_edge else R.color.ivi_skyline_edge)
            if (building) c.drawPath(path, edgePaint) else {
                path.reset(); path.moveTo(tops[0].x, tops[0].y); tops.drop(1).forEach { path.lineTo(it.x, it.y) }
                c.drawPath(path, edgePaint)
            }
            c.restore()
        }

        /**
         * 좌석 라벨은 차를 가리지 않게 차 실루엣 바깥 좌우에 세로로 줄 세우고, 좌석 점에서 가는 꺾은선으로 잇는다.
         * 화면에서 왼쪽에 있는 좌석은 왼쪽, 오른쪽 좌석은 오른쪽(자리가 모자라면 반대쪽). 웹 app.html drawPins 와 같다.
         */
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG)

        /** 앞유리 탭: 둥근 창 안으로만 보이게 바깥을 바탕색으로 부드럽게 덮는다. */
        private fun drawRoundFrame(c: Canvas) {
            val cx = width / 2f; val cy = height * 0.56f
            val rx = width * 0.52f; val ry = height * 0.58f
            framePaint.shader = android.graphics.RadialGradient(cx, cy, rx,
                intArrayOf(0x00EDEEF1, 0x00EDEEF1, 0xFFEDEEF1.toInt()), floatArrayOf(0f, 0.74f, 1f),
                android.graphics.Shader.TileMode.CLAMP).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setScale(1f, ry / rx, cx, cy) })
            }
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), framePaint)
            framePaint.shader = null
        }

        /** 앞유리 탭: 좌석 방석 위에는 색 점만, 글자는 둥근 창 아래 한 줄 범례로 (선·머리 위 칩 없이). */
        /** 탑승자 창: 각 좌석 위에 작은 상태 알약 (● 그늘 / ● 햇빛 …). 창 밖 범례 없이. */
        private fun drawSeatPills(c: Canvas, vp: FloatArray) {
            val pill = Paint(Paint.ANTI_ALIAS_FLAG)
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(11).toFloat(); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); color = 0xFF1F2329.toInt() }
            for (seat in listOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT)) {
                val occupied = seat in scene.occupied
                if (!occupied) continue
                val centre = (seatCentres[seat] ?: continue).let { it + com.example.hyundai_sun.cabin.Vec3(0.0, 0.0, scene.vehicle.cabinLift) }
                // 좌석 방석 위 점 → 짧은 선 → 창 가장자리 쪽 알약 (실내·좌석 탭의 핀처럼, 얼굴을 가리지 않게)
                // 뒷자리는 앞좌석에 가려지니 등받이 위쪽(바깥 창 쪽)에 점을 찍고 알약도 그 높이로 (앞좌석 사람을 가리지 않게)
                val rear = seat == Seat.REAR_LEFT || seat == Seat.REAR_RIGHT || seat == Seat.REAR_CENTER
                val at = (if (rear) project(vp, centre.x + 0.05, centre.y * 1.25, 1.18) else project(vp, centre.x - 0.12, centre.y, 0.62)) ?: continue
                val exposure = scene.cabin?.seats?.get(seat)?.exposure
                val (state, tint) = when {
                    exposure == SunExposure.GLARE -> "눈부심" to R.color.ivi_sun_glare
                    exposure == SunExposure.DIRECT -> "햇빛" to R.color.ivi_sun_direct
                    else -> "그늘" to R.color.ivi_sun_shade
                }
                val dot = dp(3).toFloat(); val padL = dp(7).toFloat(); val padR = dp(8).toFloat(); val h = dp(20).toFloat()
                val w = padL + dot * 2 + dp(4) + txt.measureText(state) + padR
                val leftSide = at.x < width / 2f
                val l = if (leftSide) dp(6).toFloat() else width - dp(6) - w
                val t = at.y - h / 2
                // 선
                pill.color = 0xFFFFFFFF.toInt(); pill.setShadowLayer(dp(2).toFloat(), 0f, 0f, 0x55000000)
                val lineEnd = if (leftSide) l + w else l
                pill.strokeWidth = resources.displayMetrics.density * 1.5f; pill.style = Paint.Style.STROKE
                c.drawLine(at.x, at.y, lineEnd, at.y, pill)
                pill.style = Paint.Style.FILL
                c.drawCircle(at.x, at.y, dp(4).toFloat(), pill)
                pill.clearShadowLayer(); pill.color = color(tint)
                c.drawCircle(at.x, at.y, resources.displayMetrics.density * 2.5f, pill)
                // 알약
                pill.color = 0xF2FFFFFF.toInt(); pill.setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x33000000)
                c.drawRoundRect(l, t, l + w, t + h, h / 2, h / 2, pill)
                pill.clearShadowLayer(); pill.color = color(tint)
                c.drawCircle(l + padL + dot, at.y, dot, pill)
                c.drawText(state, l + padL + dot * 2 + dp(4), at.y + txt.textSize * 0.36f, txt)
            }
        }

        private fun drawSeatChips(c: Canvas, vp: FloatArray) {
            class Item(val who: String, val state: String, val tint: Int, val occupied: Boolean)
            val items = ArrayList<Item>()
            for (seat in listOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT)) {
                val occupied = seat in scene.occupied
                if (seat == Seat.REAR_CENTER && !occupied) continue
                val exposure = scene.cabin?.seats?.get(seat)?.exposure
                val (state, tint) = when {
                    !occupied -> "빈 좌석" to R.color.ivi_sun_none
                    exposure == SunExposure.GLARE -> "눈부심" to R.color.ivi_sun_glare
                    exposure == SunExposure.DIRECT -> "햇빛" to R.color.ivi_sun_direct
                    else -> "그늘" to R.color.ivi_sun_shade
                }
                items += Item(seat.label, state, color(tint), occupied)
            }
            if (items.isEmpty()) return
            if (legendOutside) { drawSeatPills(c, vp); return }
            if (false) {
                // 범례는 창 밖(메인 화면이 탑승자 창 아래)에 그린다
                val list = items.map { Triple(it.who, it.state, it.tint) }
                if (list != lastLegend) { lastLegend = list; post { onLegend?.invoke(list) } }
                return
            }
            // 범례: 둥근 창 아래 가운데 한 줄 (흰 알약 하나)
            p.textSize = dp(if (inset) 11 else 13).toFloat()
            val gapItem = dp(if (inset) 10 else 18).toFloat(); val dot = dp(4).toFloat(); val pad = dp(if (inset) 10 else 16).toFloat(); val h = dp(if (inset) 26 else 34).toFloat()
            fun wOf(it: Item): Float {
                p.typeface = Typeface.DEFAULT; val a = p.measureText(it.who)
                p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); return dot * 2 + dp(6) + a + dp(5) + p.measureText(it.state)
            }
            // 좁은 창(탑승자 창)은 두 개씩 여러 줄, 넓으면 한 줄
            val rows = if (inset) items.chunked(2) else listOf(items.toList())
            var top = height - rows.size * (h + dp(6)) - dp(if (inset) 6 else 12) + dp(6)
            for (row in rows) {
                val total = pad * 2 + row.sumOf { wOf(it).toDouble() }.toFloat() + gapItem * (row.size - 1)
                var x = (width - total) / 2
                rect.set(x, top, x + total, top + h)
                p.style = Paint.Style.FILL
                p.color = 0x1A000000; c.drawRoundRect(rect.left, rect.top + dp(2), rect.right, rect.bottom + dp(2), h / 2, h / 2, p)
                p.color = 0xF5FFFFFF.toInt(); c.drawRoundRect(rect, h / 2, h / 2, p)
                x += pad
                val base = top + h / 2 + dp(9) / 2f
                for (it in row) {
                    p.color = it.tint; c.drawCircle(x + dot, top + h / 2, dot, p)
                    x += dot * 2 + dp(6)
                    p.typeface = Typeface.DEFAULT; p.color = color(R.color.ivi_text_secondary); p.textAlign = Paint.Align.LEFT
                    c.drawText(it.who, x, base, p); x += p.measureText(it.who) + dp(5)
                    p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    p.color = color(if (it.occupied) R.color.ivi_text_primary else R.color.ivi_text_tertiary)
                    c.drawText(it.state, x, base, p); x += p.measureText(it.state) + gapItem
                }
                top += h + dp(6)
            }
        }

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

    private companion object {
        /** 해와 해를 가린 것을 세우는 거리(m, 차 기준): 지면 원(3.2 m) 바깥 하늘. */
        const val SUN_RADIUS_M = 6.5
        /** '앞유리' 탭 확대: 보닛이 화면 밖으로 나가고 실내만 보이게. */
        const val INTERIOR_ZOOM = 1.08f
        const val INTERIOR_ZOOM_MAX = 1.6f
        /** 앞유리 시점을 조금 위로 (17° → 23°): 실내와 보닛 끝만 보이게. */
        const val INTERIOR_PITCH = 6f
        /** 좌우로 돌릴 수 있는 범위(°). */
        const val INTERIOR_YAW = 35f
        /** 먼 방향을 화면에 투영할 거리(m). */
        const val FAR_M = 400.0
        /** 해를 가린 산·건물을 세우는 자리: 지면 원(3.2 m) 바로 바깥. */
        const val BLOCKER_RADIUS_M = 3.45
    }
}
