package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.cabin.SunCareAction
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.model3d.AMBIENT_SUN
import com.example.hyundai_sun.model3d.CameraMotion
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.roundToInt

/**
 * 차량 시각 모드 전체 화면(대시보드 캡처 대상 밖).
 * 왼쪽 위: 속도·기어 + 차 이름·시각. 오른쪽 위: 시점 초기화(바꿨을 때만) + 닫기 아이콘.
 * 위 가운데: 지금 알림 한 줄. 아래: 독 하나(시점 탭 | 차광 미리보기 | 실내 설정 · 일시정지). 실내 설정은 오른쪽 시트.
 * 웹 미리보기(tools/web-preview/app.html?screen=visual)와 같은 배치다.
 */
class VehicleModeView(context: Context, val close: () -> Unit, val pause: () -> Unit) : FrameLayout(context) {
    val renderer = GrandeurView(context)
    var camera = Camera.DRIVER  // 운전석 시점부터
    /** 차광 미리보기: 보통 켜 두고 보므로 기본값은 켬. 스위치는 실내 설정 시트 안에 있다. */
    var protection = true
    var orbit = 0f
    var cameraPitch = 0f
    var zoom = 1f
    var manualShades: SunShades? = null
    /** 스마트 비전 루프 자동(기본). 수동 블라인드가 있어도 루프는 햇빛을 따라간다. */
    var autoRoof = true
    /** 주행 중 실제 차량에 보낸 차광 상태 한 줄(블라인드·비전 루프). 있으면 상단 안내에 먼저 보여 준다. */
    var drivingStatus: String? = null
    var ambient = AMBIENT_SUN
    private var lastScene: VehicleScene? = null
    /** 촬영용 대본이 정하는 알림 문구·점 색(없으면 장면에서 고른다). */
    var adviceOverride: String? = null
    var adviceTintOverride: Int? = null
    private var controlsOpen = false
    private val cabinControls = CabinControlsView(context) { shades, color, auto -> manualShades = shades; ambient = color; autoRoof = auto; refreshCamera() }
    private val cabinPanel = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(cabinControls, LayoutParams(-1, -2))
    }
    /** 외부 · 운전석 · 실내(거울) · 앞유리(보닛에서 들여다보기) · 전체 */
    private val cameras = listOf(Camera.DRIVER, Camera.CHASE, Camera.REAR_SEAT, Camera.LOUNGE, Camera.WINDSHIELD, Camera.CABIN)

    private val speedText = text(46f, R.color.ivi_text_primary).apply {
        includeFontPadding = false; fontFeatureSettings = "tnum"; letterSpacing = -0.02f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFFFFFFFF.toInt()); setShadowLayer(dp(5).toFloat(), 0f, 0f, 0x80000000.toInt())
    }
    private val navHead = LinearLayout(context)
    /** 위쪽 떠 있는 판들: 3D 를 상태 표시줄 밑까지 채우고 이것들만 그만큼 내린다. */
    private val topViews = ArrayList<View>()
    fun setTopInset(px: Int) { topViews.forEach { it.translationY = px.toFloat() }; cabinPanel.translationY = px.toFloat() }
    private val navArrow = android.widget.ImageView(context).apply { setColorFilter(0xFFFFFFFF.toInt()) }
    private val navDist = text(28f, R.color.ivi_text_primary, "sans-serif-medium").apply {
        includeFontPadding = false; fontFeatureSettings = "tnum"; isSingleLine = true
        setTextColor(0xFFFFFFFF.toInt()); setShadowLayer(dp(3).toFloat(), 0f, 0f, 0x4D000000)
    }
    private val navUnit = text(15f, R.color.ivi_text_secondary)
    private val navDest = text(20f, R.color.ivi_text_primary, "sans-serif-medium")
    private val navEta = text(15f, R.color.ivi_text_secondary).apply { fontFeatureSettings = "tnum"; setTextColor(0xE6FFFFFF.toInt()); setShadowLayer(dp(3).toFloat(), 0f, 0f, 0x4D000000) }

    /** 왼쪽 위 내비 안내를 주행 화면과 같게 맞춘다. */
    fun navInfo(arrow: android.graphics.drawable.Drawable?, distance: CharSequence, unit: CharSequence, dest: CharSequence, eta: CharSequence) {
        navArrow.setImageDrawable(arrow?.constantState?.newDrawable()?.mutate())
        // 숫자(크게) + 단위(작게) + 목적지를 한 줄 글자로 (따로 두면 바뀐 폭이 반영되지 않아 잘렸다)
        val line = android.text.SpannableStringBuilder().apply {
            append(distance)
            if (unit.isNotEmpty()) { val st = length; append(" ").append(unit); setSpan(android.text.style.RelativeSizeSpan(0.55f), st, length, 33)
                setSpan(android.text.style.ForegroundColorSpan(0xE6FFFFFF.toInt()), st, length, 33) }
            if (dest.isNotEmpty()) { val st = length; append("  ").append(dest); setSpan(android.text.style.RelativeSizeSpan(0.72f), st, length, 33) }
        }
        if (navDist.text.toString() != line.toString() || navEta.text.toString() != eta.toString()) {
            navDist.text = line; navEta.text = eta
            navDist.requestLayout(); navHead.post { navHead.requestLayout(); (navHead.parent as? View)?.requestLayout() }
        }
    }
    private val subtitle = text(13f, R.color.ivi_text_secondary).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }
    private val adviceDot = View(context)
    /** 위 가운데 알림 판. 알릴 것이 없으면 숨긴다("추가 차광 권고 없음" 같은 빈 알림은 띄우지 않는다). */
    private lateinit var advice: View
    private val nameText = text(17f, R.color.ivi_text_primary).apply { text = "그랜저"; typeface = Typeface.DEFAULT_BOLD }
    /** 왼쪽 위 차 이름(촬영용은 싼타페). */
    var carName: String
        get() = nameText.text.toString()
        set(value) { nameText.text = value }
    private val adviceText = text(15f, R.color.ivi_text_primary, "sans-serif-medium").apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val tabs = SegmentedTabs(context).apply {
        fitted = false; dark = true
        setItems(listOf("운전석", "외부", "뒷자리", "실내", "앞유리", "전체"), dp(48), sp(15f))
        pill = true
        onSelected = { camera = cameras[it]; resetCamera(); select(it) }
    }
    private val protectionButton = SwitchPill(context, "", 15f, flat = true).apply {
        contentDescription = "차광 미리보기"
        setOnClickListener { protection = !protection; manualShades = null; on = protection; refreshCamera() }
    }
    private val settingsButton = IconButton(context, IconButton.Icon.SLIDERS, glass = false).apply {
        contentDescription = "실내 설정"
        setOnClickListener { controlsOpen = !controlsOpen; active = controlsOpen; cabinPanel.visibility = if (controlsOpen) VISIBLE else GONE }
    }
    private val pauseButton = IconButton(context, IconButton.Icon.PAUSE, glass = false).apply {
        contentDescription = "일시정지"
        setOnClickListener { pause() }
    }
    private val resetButton = IconButton(context, IconButton.Icon.RESET, glass = false).apply {
        contentDescription = "시점 초기화"
        setOnClickListener { resetCamera() }
    }

    init {
        setBackgroundColor(0xFFE9EEF4.toInt())
        isClickable = true; isFocusable = true
        renderer.backdrop = 0xFFE9EEF4.toInt() // 도로 장면의 지평선 색
        addView(renderer, LayoutParams(-1, -1))

        // 위 왼쪽: 내비 안내 (주행 화면과 같은 모양) · 아래 왼쪽: 속도
        val head = navHead.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(8), dp(26), dp(8))
            background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_nav_pill)
            addView(navArrow, LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(navDist, LinearLayout.LayoutParams(-2, -2))
                addView(navEta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14) })
        }
        addView(head, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(24), dp(24), 0, 0) })
        topViews += head
        head.visibility = GONE  // 차량 내부 보기에서는 주행 안내·속도를 띄우지 않는다 (사용자 요청)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = true
            addView(speedText)
            addView(text(17f, R.color.ivi_text_secondary).apply { text = "km/h"; setTextColor(0xE6FFFFFF.toInt()); setShadowLayer(dp(4).toFloat(), 0f, 0f, 0x80000000.toInt()) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(24), 0, 0, dp(28)) })
        (speedText.parent as View).visibility = GONE

        // 위 오른쪽: 시점 초기화(시점을 바꿨을 때만) + 닫기
        val corner = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        corner.addView(IconButton(context, IconButton.Icon.CLOSE, glass = true).apply {
            contentDescription = "시각 모드 닫기"
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(IconButton.size(context), IconButton.size(context)))
        addView(corner, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(24), dp(24), 0) })
        topViews += corner

        // 위 가운데: 지금 알림(선바이저·블라인드 권고, 터널 햇빛 예고). 운전자 눈높이에서 가장 먼저 보이는 자리.
        advice = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(22), 0)
            background = panel(GLASS, 24)
            addView(adviceDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) })
            addView(adviceText)
        }
        addView(advice, LayoutParams(-2, dp(48), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(36) })
        topViews += advice

        // 차광 미리보기 스위치는 실내 설정 시트 맨 위(제목 아래)에 둔다
        cabinControls.switchRow("차광 미리보기", protectionButton, 1)
        // 시점 새로고침: 실내 설정 시트 안 (끌어서 돌린 시점을 처음으로)
        cabinControls.titleEnd.addView(resetButton, android.widget.FrameLayout.LayoutParams(dp(44), dp(44)))
        // 아래: 독(시점 | 설정 · 일시정지)
        val footer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false }
        val dock = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = panel(GLASS, 32)
            addView(tabs, LinearLayout.LayoutParams(-2, -2))
            addView(divider(), LinearLayout.LayoutParams(dp(1), dp(28)).apply { setMargins(dp(6), 0, dp(6), 0) })
            addView(settingsButton, LinearLayout.LayoutParams(IconButton.size(context), IconButton.size(context)))
        }
        footer.addView(dock, LinearLayout.LayoutParams(-2, dp(64)))
        addView(footer, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(24) })

        // 실내 설정 시트: 오른쪽, 닫기 아래부터 독 위까지(짧은 화면은 스크롤)
        cabinPanel.visibility = GONE
        addView(cabinPanel, LayoutParams(dp(320), -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(96), dp(24), 0) })
        renderer.contentDescription = "차량 시점. 드래그로 좌우 상하 이동, 두 손가락으로 확대 축소. 실내는 거울처럼 뒤를 비추고 확대하면 뒷좌석으로 간다"
        renderer.setOnTouchListener(CameraGestures(renderer, { camera }, { CameraMotion.Pose(orbit, cameraPitch, zoom) }) {
            orbit = it.yaw; cameraPitch = it.pitch; zoom = it.zoom; refreshCamera()
        })
        renderer.onRenderError = { adviceText.text = "3D 화면 오류 · 닫기를 눌러 주행 화면으로 돌아가세요" }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 위 가운데 알림이 왼쪽 속도 판(약 300dp)·오른쪽 버튼과 겹치지 않게
        adviceText.maxWidth = (w - 2 * dp(340) - dp(62)).coerceIn(dp(160), dp(520))
        // Short automotive displays keep every control reachable by scrolling.
        // 레이아웃 중에 바꾸면 무시될 수 있어 다음 프레임에 적용한다. 아래 독(24+64)과 16dp 띄운다.
        post {
            cabinPanel.layoutParams = (cabinPanel.layoutParams as LayoutParams).apply {
                height = (h - dp(96 + 24 + 64 + 16)).coerceIn(dp(120), dp(640))
            }
        }
    }

    fun bind(scene: VehicleScene, speed: Float?, paused: Boolean, time: String, arrived: Boolean) {
        lastScene = scene
        nameText.text = scene.vehicle.label
        refreshCamera()
        if (controlsOpen) cabinControls.update(scene.copy(previewProtection = protection, shadeOverride = override(scene)).shades, ambient, autoRoof)
        speedText.text = "${((speed ?: 0f) * 3.6f).roundToInt().coerceAtLeast(0)}"
        subtitle.text = "${if (scene.inTunnel) "터널" else "경로 시뮬레이션"} · $time${if (arrived) " · 도착" else ""}"
        pauseButton.icon = if (paused) IconButton.Icon.PLAY else IconButton.Icon.PAUSE
        pauseButton.contentDescription = if (paused) "재생" else "일시정지"
        tabs.select(cameras.indexOf(camera))
        protectionButton.on = protection
        val actions = scene.plan.actions.filter { it.kind != SunCareAction.Kind.CLEAR && !(autoRoof && it.kind == SunCareAction.Kind.ROOF) }.joinToString(" · ") { it.text }
        val visors = scene.plan.actions.filter { it.kind == SunCareAction.Kind.VISOR }.joinToString(" · ") { it.text }
        val message = when {
            adviceOverride != null -> adviceOverride?.ifBlank { null }
            // 앰비언트 예고는 글로 알리지 않는다: 조명이 켜지는 것으로 보여 준다
            scene.ambientCue != null -> null
            manualShades != null && !autoRoof -> "루프·블라인드 수동 미리보기 · 실제 차량 제어 아님"
            drivingStatus != null -> listOf(drivingStatus, visors).filter { !it.isNullOrBlank() }.joinToString(" · ")
            protection -> (if (actions.isBlank()) "추가 차광 권고 없음" else actions) + " · 실제 차량 제어 아님"
            actions.isBlank() -> null
            else -> actions
        }
        advice.visibility = if (message == null) GONE else VISIBLE
        adviceText.text = message ?: ""
        // 점 색: 운전자 눈부심이면 빨강, 누군가 햇빛이면 주황, 아니면 초록
        val seats = scene.cabin?.seats
        val exposures = scene.occupied.mapNotNull { seats?.get(it)?.exposure }
        val tint = when {
            adviceTintOverride != null -> adviceTintOverride!!
            scene.ambientCue != null -> R.color.ivi_sun_direct
            !scene.sunVisible -> R.color.ivi_sun_shade
            seats?.get(Seat.DRIVER)?.exposure == SunExposure.GLARE -> R.color.ivi_sun_glare
            exposures.any { it == SunExposure.GLARE || it == SunExposure.DIRECT } -> R.color.ivi_sun_direct
            else -> R.color.ivi_sun_shade
        }
        adviceDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(tint)) }
    }

    /** 화면에 넘길 수동 상태: 루프가 자동이면 수동 블라인드에 자동 루프 값을 합친다. */
    /**
     * 화면에 넘길 가리개 상태. 수동으로 고른 값이 있으면 그것(루프가 자동이면 루프만 주행 값),
     * 없으면 주행 중 차량에 보낸 상태(scene.shadeOverride)를 그대로 그린다.
     */
    fun override(scene: VehicleScene): SunShades? = manualShades?.let {
        if (autoRoof) it.copy(clearRoof = scene.shadeOverride?.clearRoof ?: scene.autoClearRoof) else it
    } ?: scene.shadeOverride

    private fun resetCamera() { orbit = 0f; cameraPitch = 0f; zoom = 1f; refreshCamera() }
    private fun refreshCamera() {
        lastScene?.let { renderer.bind(it.copy(camera = camera, road = true, orbit = orbit, cameraPitch = cameraPitch, zoom = zoom,
            previewProtection = protection, shadeOverride = override(it), ambient = ambient)) }
    }

    private fun text(sizeSp: Float, colorRes: Int, family: String = "sans-serif") = TextView(context).apply {
        textSize = sizeSp; setTextColor(color(colorRes)); typeface = Typeface.create(family, Typeface.NORMAL)
    }
    private fun divider() = View(context).apply { setBackgroundColor(color(R.color.ivi_divider)) }
    private fun panel(c: Int, radiusDp: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(radiusDp).toFloat(); setStroke(dp(1), 0x80FFFFFF.toInt()) }
    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    companion object {
        /** 3D 위 떠 있는 판의 반투명 흰색(웹 .glass 와 같은 값). */
        /** 반투명 유리 판(뒤 3D 가 비친다). 그림자 대신 밝은 테 한 줄. */
        private const val GLASS = 0xBFFFFFFF.toInt()
    }
}
