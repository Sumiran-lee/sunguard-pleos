package com.example.hyundai_sun

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.navi.NaviTrafficSource
import com.example.hyundai_sun.navi.TmapPredictionSource
import com.example.hyundai_sun.route.DepartureStat
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.RouteAnalysis
import com.example.hyundai_sun.route.RoutePosition
import com.example.hyundai_sun.route.RouteSunProfile
import com.example.hyundai_sun.route.RouteSummary
import com.example.hyundai_sun.route.TrafficProfile
import com.example.hyundai_sun.route.SpeedRoutePlayback
import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.sun.SunTimes
import com.example.hyundai_sun.ui.GrandeurCabinView
import com.example.hyundai_sun.ui.DepartureChartView
import com.example.hyundai_sun.ui.RouteBarView
import com.example.hyundai_sun.ui.RouteMapView
import com.example.hyundai_sun.ui.applyPressEffect
import com.example.hyundai_sun.ui.compassName
import com.example.hyundai_sun.ui.relativeName
import com.example.hyundai_sun.vehicle.DataSource
import com.example.hyundai_sun.vehicle.CarSpeedSource
import com.example.hyundai_sun.vehicle.Gear
import com.example.hyundai_sun.vehicle.PleosVehicleSource
import com.example.hyundai_sun.vehicle.VehicleState
import com.example.hyundai_sun.vehicle.VehicleStore
import com.example.hyundai_sun.vehicle.VoiceGuide
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

// 같은 APK가 세 가지로 동작한다.
// - 에뮬레이터(차량): Vehicle SDK로 차량 값을 읽고, 내비로 실시간 교통을 재고, 태블릿으로도 보낸다.
// - 태블릿 + 에뮬레이터 연결: 에뮬레이터가 보낸 차량 값과 교통을 쓴다.
// - 태블릿 연결 대기: 마지막 수신 값을 유지하고 연결 상태를 표시한다. 좌석 클릭으로 값을 만들지 않는다.
class MainActivity : AppCompatActivity() {

    /** 같은 출발 → 도착을 잇는 경로 묶음. 검색창 목록의 한 줄. */
    private class Trip(val id: String, val start: String, val end: String, val routes: List<Route>)

    private val zone = ZoneId.of("Asia/Seoul") // 기기 시간대와 상관없이 한국 시간으로 계산
    /** 사용자 차량은 그랜저로 고정한다. */
    private var geometry = VehicleGeometries.GRANDEUR
    /** 외장색. 차량 버튼에서 고른다. */
    private var paint = com.example.hyundai_sun.model3d.Paint.DEFAULT
    private var interior = com.example.hyundai_sun.model3d.Interior.DEFAULT
    /** 차대번호로 차종을 알아냈는지. 모르면 화면에서 고른 차(테스트용)를 쓴다. */
    private var vehicleFromVin = false
    private var resolvedVin: String? = null
    private lateinit var vinModel: com.example.hyundai_sun.vehicle.VinModel
    private lateinit var trips: List<Trip>
    private var tripIndex = 0
    private var routeIndex = 0
    private val trip get() = trips[tripIndex]
    private val route get() = trip.routes[routeIndex]

    // 시뮬레이션 입력. live면 출발 시각이 실제 시각을 따라간다.
    private var live = true
    private var date: LocalDate = LocalDate.now(zone)
    private var departureMinute = 0
    private var progress = 0.0 // 경로 진행률 0~1
    private var mapBig = false

    private var playing = false
    private var speedDriving = false
    private var drivingElapsedS = 0.0
    private var lastDriveLogMs = 0L
    private var lastFrameMs = 0L
    private val frame = object : Runnable {
        override fun run() {
            if (!playing) return
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastFrameMs) / 1000.0
            if (speedDriving) {
                drivingElapsedS += dt.coerceIn(0.0, 0.5)
                progress = SpeedRoutePlayback.advance(
                    progress * route.lengthM, route.lengthM, store.state.speedMps, dt, speedFresh(now),
                ) / route.lengthM
            } else {
                progress += dt / PLAYBACK_SECONDS
            }
            lastFrameMs = now
            if (progress >= 1.0) {
                progress = 1.0
                setPlaying(false)
            }
            render()
            if (playing) ticker.postDelayed(this, FRAME_MS)
        }
    }

    private lateinit var store: VehicleStore
    private var vehicleSource: PleosVehicleSource? = null
    private var carSpeedSource: CarSpeedSource? = null
    private val speedPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startSpeedSource()
    }
    private var trafficSource: NaviTrafficSource? = null
    private var server: RelayServer? = null
    private var voice: VoiceGuide? = null
    private var client: RelayClient? = null

    // 경로별 실시간 교통 (차량 내비가 잰 값, 태블릿은 릴레이로 받는다)
    private val traffic = mutableMapOf<String, TrafficProfile>()
    private val prediction = TmapPredictionSource { _, _, _ -> render() }
    private val timedCache = mutableMapOf<String, Pair<TrafficProfile, Route>>()
    private var summariesKey: List<Any?>? = null
    private var summaries: List<RouteSummary> = emptyList()

    // 출발 시각 그래프는 무거워서 백그라운드에서 계산한다
    private val worker = Executors.newSingleThreadExecutor()
    private val summaryWorker = Executors.newSingleThreadExecutor()
    private var chartKey: List<Any>? = null
    private var pendingKey: List<Any?>? = null

    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (live) render()
            ticker.postDelayed(this, TICK_MS)
        }
    }

    private lateinit var stage: FrameLayout
    private lateinit var cabinCard: FrameLayout
    private lateinit var cabinView: GrandeurCabinView
    private lateinit var cabinInfo: View
    private var swatchPaint: com.example.hyundai_sun.model3d.Paint? = null
    private lateinit var cabinTips: View
    private lateinit var mapTips: View
    private lateinit var mapTipList: LinearLayout
    private lateinit var legendText: TextView
    private lateinit var cabinBrief: TextView
    private lateinit var mapBrief: TextView
    private lateinit var sheetBody: View
    private lateinit var sheetArrow: ImageView
    private var sheetOpen = false
    private var adviceKey: Any? = null
    private lateinit var cabinChip: View
    private lateinit var placeText: TextView
    private lateinit var clockText: TextView
    private lateinit var stateText: TextView
    private lateinit var factText: TextView
    private lateinit var mapCard: FrameLayout
    private lateinit var routeMap: RouteMapView
    private lateinit var mapChip: View
    private lateinit var map3d: com.example.hyundai_sun.ui.Map3DView
    private lateinit var map3dButton: TextView
    private var map3dOn = false
    private lateinit var mapLegend: LinearLayout
    private lateinit var swapButton: ImageView
    private lateinit var playCard: View
    private lateinit var heroCard: View
    /** 오른쪽 '탑승자 햇빛' 창: 지붕 없는 실내를 앞유리 쪽에서 (켜고 끌 수 있다). */
    private lateinit var insetCard: FrameLayout
    private lateinit var insetView: com.example.hyundai_sun.ui.GrandeurCabinView
    private lateinit var topActions: LinearLayout
    private lateinit var occupantSwitch: TextView
    private lateinit var mapButton: TextView
    private var insetOn = true
    private var animateSafeNext = false
    private var safeAnim: android.animation.ValueAnimator? = null
    private lateinit var briefRow: View
    private lateinit var briefDivider: View
    private lateinit var briefTitle: TextView
    private lateinit var briefSub: TextView
    private lateinit var playButton: ImageView
    private lateinit var playBar: RouteBarView
    private lateinit var startLabel: TextView
    private lateinit var endLabel: TextView
    private lateinit var barCaption: TextView
    private lateinit var departurePanel: View
    private lateinit var dateText: TextView
    private lateinit var departureText: TextView
    private lateinit var trafficBadge: TextView
    private lateinit var arrivalText: TextView
    private lateinit var chartCaption: TextView
    private lateinit var departureChart: DepartureChartView
    private lateinit var tripStart: TextView
    private lateinit var tripEnd: TextView
    private lateinit var routeCards: LinearLayout
    private lateinit var vehicleButton: TextView
    private lateinit var vehicleConnection: TextView
    private lateinit var startButton: TextView
    private lateinit var drivingStatus: TextView
    private val cards = mutableListOf<CardViews>()

    private class CardViews(
        val root: View,
        val name: TextView,
        val badges: LinearLayout,
        val duration: TextView,
        val glareValue: TextView,
        val glareLabel: TextView,
        val meta: TextView,
        val toll: TextView,
        val bar: RouteBarView,
        val hint: TextView,
        val background: GradientDrawable,
        var selected: Boolean = false,
        var animator: ValueAnimator? = null,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.hyundai_sun.sun.DemoSun.load(this)
        val appearance = getSharedPreferences("grandeur", MODE_PRIVATE)
        paint = com.example.hyundai_sun.model3d.Paint.byCode(appearance.getString("paint", null))
        interior = com.example.hyundai_sun.model3d.Interior.resolve(paint, com.example.hyundai_sun.model3d.Interior.byName(appearance.getString("interior", null)))
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
        // 디버그: adb로 주행 화면을 바로 열기 (차 홈 화면은 앱 안에서 연 화면만 보여 준다)
        //   adb shell am start -n com.example.hyundai_sun/.MainActivity --es debug_drive_route <경로 id> --ed start_m <m> ...
        if (BuildConfig.DEBUG && savedInstanceState == null) {
            intent.getStringExtra("debug_drive_route")?.let { id ->
                startActivity(Intent(this, DrivingActivity::class.java).putExtras(intent).putExtra(DrivingActivity.EXTRA_ROUTE, id))
            }
        }
        // 디버그: 출발 시각(하루 중 분)과 탑승 좌석을 adb로 정하기 (시연·캡처용)
        //   --ei debug_minute 840 --esa debug_occupied DRIVER,PASSENGER,REAR_LEFT,REAR_RIGHT
        if (BuildConfig.DEBUG) {
            intent.getIntExtra("debug_minute", -1).takeIf { it >= 0 }?.let { live = false; departureMinute = it }
            intent.getStringArrayExtra("debug_occupied")?.let { names ->
                val seats = names.mapNotNull { n -> com.example.hyundai_sun.vehicle.Seat.entries.firstOrNull { it.name == n } }
                window.decorView.postDelayed({
                    store.update { st -> st.copy(occupied = seats.associateWith { true }) }
                    render()
                }, 1500)
            }
        }
        trips = loadTrips()
        bindViews()
        // 싼타페 3D 모델을 미리 읽어 둔다: 처음 싼타페로 바꿀 때 몇 초씩 안 바뀌는 것처럼 보였다
        window.decorView.postDelayed({ if (!isDestroyed) com.example.hyundai_sun.ui.GrandeurView.useSantaFe(this) }, 3000)
        setUpControls()
        buildCards()

        if (packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) {
            startVehicleMode()
        } else {
            startTabletMode()
        }
        store.observe {
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) render()
        }
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post { layoutStage(animate = false) }
        }
        // 정보 판 폭이 바뀌면(할 일이 생기거나 없어지면) 3D 차 자리도 다시 잡는다
        cabinInfo.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) updateCabinSafeArea()
        }
    }

    /**
     * 3D 카드에서 UI 가 덮는 곳을 뺀 빈 곳에 차를 그린다(웹 미리보기 app.html 과 같은 식).
     * 왼쪽: 정보 판 폭의 42%(판은 위쪽만 덮으므로 다 빼지 않는다), 위: 시점 탭, 아래: 미니 지도와 겹치는 높이 또는 스위치 줄.
     */
    private fun updateCabinSafeArea() {
        if (mapBig || stage.height == 0) {
            cabinView.safeArea = com.example.hyundai_sun.model3d.Inset.NONE
            return
        }
        val headerWidth = (cabinCard.width - dp(40f)).toInt().coerceAtLeast(dp(160f).toInt())
        stateText.maxWidth = headerWidth
        cabinBrief.maxWidth = headerWidth
        // 출발 시간 카드를 펼쳐 차 칸이 낮으면: 상태 줄은 숨기고 차를 탭 아래 · 지도 왼쪽 빈 곳에 크게
        val short = cabinCard.layoutParams.height in 1 until dp(300f).toInt()
        if (short) {
            cabinView.safeArea = com.example.hyundai_sun.model3d.Inset(
                left = 0f, top = dp(50f), right = 0f, bottom = dp(4f),
            )
            return
        }
        val infoBottom = dp(58f).toInt()  // 시점 탭 아래
        // 차는 카드보다 작게: 둘레의 지면 원·해·해를 가린 산·건물이 차에 가리지 않고 보이게
        val side = cabinCard.layoutParams.width * 0.13f
        val showInset = insetOn && !mapBig
        val insetRight = if (showInset) cabinCard.layoutParams.width * 0.30f + dp(14f) else side
        val target = com.example.hyundai_sun.model3d.Inset(
            left = if (showInset) side * 0.4f else side,
            top = maxOf(infoBottom + dp(4f), cabinCard.layoutParams.height * 0.24f) + dp(10f),
            right = insetRight,
            bottom = dp(30f),
        )
        if (animateSafeNext) {
            animateSafeNext = false
            val from = cabinView.safeArea
            safeAnim?.cancel()
            safeAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 420; interpolator = EASE
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    fun l(a: Float, b: Float) = a + (b - a) * t
                    cabinView.safeArea = com.example.hyundai_sun.model3d.Inset(l(from.left, target.left), l(from.top, target.top), l(from.right, target.right), l(from.bottom, target.bottom))
                }
                start()
            }
        } else if (safeAnim?.isRunning != true) cabinView.safeArea = target
    }

    private fun loadTrips(): List<Trip> {
        val all = assets.list("routes").orEmpty().filter { it.endsWith(".json") }.map { name ->
            Route.parse(assets.open("routes/$name").bufferedReader().use { it.readText() })
        }
        return all.groupBy { it.trip }
            .filterKeys { it in SHOWN_TRIPS }
            .map { (id, routes) -> Trip(id, routes.first().startName, routes.first().endName, routes.sortedBy { it.durationS }) }
            .sortedBy { TRIP_ORDER.indexOf(it.id).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
    }

    private fun bindViews() {
        stage = findViewById(R.id.stage)
        cabinCard = findViewById(R.id.cabinCard)
        cabinView = findViewById(R.id.cabinView)
        cabinInfo = findViewById(R.id.cabinInfo)
        cabinTips = findViewById(R.id.cabinTips)
        mapTips = findViewById(R.id.mapTips)
        mapTipList = findViewById(R.id.mapTipList)
        legendText = findViewById(R.id.legendText)
        cabinBrief = findViewById(R.id.cabinBrief)
        mapBrief = findViewById(R.id.mapBrief)
        sheetBody = findViewById(R.id.sheetBody)
        sheetArrow = findViewById(R.id.sheetArrow)
        cabinChip = findViewById(R.id.cabinChip)
        placeText = findViewById(R.id.placeText)
        clockText = findViewById(R.id.clockText)
        // 숨은 시연 설정: 시각을 길게 누르면 시연 경로(복정역→수지)의 해 방향을 정한다
        clockText.setOnLongClickListener { showDemoSunDialog(); true }
        stateText = findViewById(R.id.stateText)
        factText = findViewById(R.id.factText)
        mapCard = findViewById(R.id.mapCard)
        routeMap = findViewById(R.id.routeMap)
        mapChip = findViewById(R.id.mapChip)
        map3d = findViewById(R.id.map3d)
        map3dButton = findViewById(R.id.map3dButton)
        mapLegend = findViewById(R.id.mapLegend)
        // 지도 범례(원활·서행·…)는 지도를 펼쳤을 때 브리핑 줄 자리에 띄운다
        swapButton = findViewById(R.id.swapButton)
        playCard = findViewById(R.id.playCard)
        heroCard = findViewById(R.id.heroCard)
        briefRow = findViewById(R.id.briefRow)
        briefDivider = findViewById(R.id.briefDivider)
        briefTitle = findViewById(R.id.briefTitle)
        briefSub = findViewById(R.id.briefSub)
        playButton = findViewById(R.id.playButton)
        playBar = findViewById(R.id.playBar)
        startLabel = findViewById(R.id.startLabel)
        endLabel = findViewById(R.id.endLabel)
        barCaption = findViewById(R.id.barCaption)
        departurePanel = findViewById(R.id.departurePanel)
        dateText = findViewById(R.id.dateText)
        departureText = findViewById(R.id.departureText)
        // 숨은 시연 설정: 새 메인 화면은 시각을 숨기므로 "출발 시각"을 길게 눌러 연다
        departureText.setOnLongClickListener { showDemoSunDialog(); true }
        trafficBadge = findViewById(R.id.trafficBadge)
        arrivalText = findViewById(R.id.arrivalText)
        chartCaption = findViewById(R.id.chartCaption)
        departureChart = findViewById(R.id.departureChart)
        tripStart = findViewById(R.id.tripStart)
        tripEnd = findViewById(R.id.tripEnd)
        routeCards = findViewById(R.id.routeCards)
        vehicleButton = findViewById(R.id.vehicleButton)
        vehicleConnection = findViewById(R.id.vehicleConnection)
        startButton = findViewById(R.id.startButton)
        drivingStatus = findViewById(R.id.drivingStatus)
        // 시안: 차 카드 왼쪽 위는 시점 탭, 그 아래 지금 햇빛 상태 한 줄 (시계는 출발 시간 카드에 있다)
        clockText.visibility = View.GONE
        cabinInfo.visibility = View.GONE  // "건물 그늘 · 몇 초 뒤 햇빛" 같은 상태 줄은 메인에서 뺀다
        cabinInfo.layoutParams = (cabinInfo.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = dp(62f).toInt(); marginStart = dp(2f).toInt()
        }
        cabinChip.visibility = View.GONE
        mapChip.visibility = View.GONE
        swapButton.setPadding(dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt())
        swapButton.visibility = View.GONE
        buildInsetAndActions()
    }

    /** 오른쪽 '탑승자 햇빛' 창과 오른쪽 위 버튼(탑승자 켜기·끄기, 경로 지도). */
    private fun buildInsetAndActions() {
        insetView = com.example.hyundai_sun.ui.GrandeurCabinView(this).apply {
            legendOutside = true
            useAsInset()
            zoomInterior(1.4f)  // 좌석만 꽉 차게 (보닛 쪽은 잘라 낸다)
            onLegend = { items -> showInsetLegend(items) }
        }
        cabinView.onViewChanged = {
            animateSafeNext = true
            layoutStage(animate = true)
            render()
        }
        // 탑승자 범례: 좌석 그림(잘라 낸 탑승자 창) 아래에 따로
        insetLegend = com.example.hyundai_sun.ui.FlowLayout(this).apply { gapX = dp(6f).toInt(); gapY = dp(6f).toInt() }
        stage.addView(insetLegend)
        insetCard = FrameLayout(this).apply {
            background = rounded(0xFFFFFFFF.toInt(), dp(18f))
            clipToOutline = true
            // 머리말 없이 실내 화면만 꽉 (차 7 : 실내 3)
            addView(insetView, FrameLayout.LayoutParams(-1, -1))
        }
        stage.addView(insetCard)
        // 탑승자: 외관·실내·좌석 탭 줄 안의 칩 (시점과 따로 켜고 끈다)
        occupantSwitch = cabinView.occupantChip
        cabinView.onOccupant = { setInset(!insetOn) }
        styleOccupant()
        // 경로 지도: 탭 줄과 같은 모양 (연회색 알약 안, 켜면 흰 알약)
        mapButton = TextView(this).apply {
            text = "경로 지도"; textSize = 14f
            gravity = android.view.Gravity.CENTER
            setPadding(dp(16f).toInt(), 0, dp(18f).toInt(), 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_map_outline, 0, 0, 0)
            compoundDrawablePadding = dp(8f).toInt()
            setOnClickListener { setMapBig(!mapBig) }
        }
        topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4f).toInt(), dp(4f).toInt(), dp(4f).toInt(), dp(4f).toInt())
            clipToPadding = false; clipChildren = false
            addView(mapButton, LinearLayout.LayoutParams(-2, dp(36f).toInt()))
        }
        styleMap()
        stage.addView(topActions)
    }

    private fun showInset(show: Boolean, animate: Boolean) {
        val slide = dp(48f)
        insetCard.animate().cancel()
        if (!animate) {
            insetCard.visibility = if (show) View.VISIBLE else View.GONE
            insetCard.alpha = 1f; insetCard.translationX = 0f
            return
        }
        if (show) {
            if (insetCard.visibility != View.VISIBLE) { insetCard.alpha = 0f; insetCard.translationX = slide; insetCard.visibility = View.VISIBLE }
            insetCard.animate().alpha(1f).translationX(0f).setDuration(380).setInterpolator(EASE).start()
        } else if (insetCard.visibility == View.VISIBLE) {
            insetCard.animate().alpha(0f).translationX(slide).setDuration(300).setInterpolator(EASE)
                .withEndAction { insetCard.visibility = View.GONE; insetCard.alpha = 1f; insetCard.translationX = 0f }.start()
        }
    }

    private lateinit var insetLegend: com.example.hyundai_sun.ui.FlowLayout

    /** 탑승자 창 아래 좌석 범례: 점 + 좌석 + 상태 알약. */
    private fun showInsetLegend(items: List<Triple<String, String, Int>>) {
        insetLegend.removeAllViews()
        for ((who, state, tint) in items) {
            insetLegend.addView(TextView(this).apply {
                textSize = 13f
                setPadding(dp(10f).toInt(), dp(5f).toInt(), dp(12f).toInt(), dp(5f).toInt())
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(14f); setColor(0xFFFFFFFF.toInt()); setStroke(dp(1f).toInt(), 0xFFE3E6EA.toInt()) }
                val line = android.text.SpannableStringBuilder("●  $who  ")
                line.setSpan(android.text.style.ForegroundColorSpan(tint), 0, 1, 33)
                line.setSpan(android.text.style.ForegroundColorSpan(color(R.color.ivi_text_secondary)), 3, line.length, 33)
                val st = line.length; line.append(state)
                line.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, line.length, 33)
                line.setSpan(android.text.style.ForegroundColorSpan(color(R.color.ivi_text_primary)), st, line.length, 33)
                text = line
            })
        }
    }

    private fun styleOccupant() {
        cabinView.setOccupant(insetOn)
        occupantSwitch.contentDescription = if (insetOn) "탑승자 보기 끄기" else "탑승자 보기 켜기"
    }

    private fun styleMap() {
        // 깔끔한 알약: 꺼짐 = 흰 바탕 + 옅은 테두리, 켜짐 = 검은 알약 "지도 닫기"
        val on = mapBig
        mapButton.text = if (on) "지도 닫기" else "경로 지도"
        mapButton.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(18f)
            if (on) setColor(0xFF1C1E22.toInt()) else { setColor(0xFFFFFFFF.toInt()); setStroke(dp(1f).toInt(), 0xFFDDE0E5.toInt()) }
        }
        val ink = if (on) 0xFFFFFFFF.toInt() else color(R.color.ivi_text_primary)
        mapButton.setTextColor(ink)
        mapButton.compoundDrawablesRelative[0]?.mutate()?.setTint(ink)
        mapButton.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    /** '탑승자 햇빛' 창 켜기/끄기. 켜면 큰 화면은 외관으로 돌아간다. */
    private fun setInset(on: Boolean) {
        insetOn = on
        animateSafeNext = true  // 왼쪽 차도 탑승자 창과 같이 부드럽게 옮겨 간다
        styleOccupant()
        // 탑승자 창을 켜고 꺼도 지금 고른 시점(외관·실내·좌석)은 그대로 둔다
        layoutStage(animate = true)
        render()
    }

    private fun setUpControls() {
        findViewById<View>(R.id.searchBox).apply {
            applyPressEffect()
            setOnClickListener { showTripPicker(it) }
        }

        vinModel = com.example.hyundai_sun.vehicle.VinModel(this)
        vehicleButton.applyPressEffect()
        vehicleButton.setOnClickListener { showVehiclePicker(it) }
        // 테스트용: 길게 누르면 차량 제어 메뉴 (에뮬레이터·실차에서만 동작)
        vehicleButton.setOnLongClickListener { showControlTest(it); true }

        playBar.scrubbable = true
        playBar.onProgressChanged = { value ->
            setPlaying(false) // 직접 끌면 재생을 멈춘다
            speedDriving = false
            progress = value
            render()
        }
        playButton.applyPressEffect()
        playButton.setOnClickListener { setPlaying(!playing) }
        barCaption.text = "위 교통 · 아래 햇빛 (진하면 정면 눈부심)"

        routeMap.onTapped = { setMapBig(true) }
        routeMap.onScrub = { fraction ->
            setPlaying(false)
            speedDriving = false
            progress = fraction
            render()
        }
        routeMap.onRouteSelected = { selectRoute(it) }
        routeMap.onZoomIn = { setMap3d(true) }  // 두 손가락으로 벌리면 3D 지형 지도
        map3d.onExit = { setMap3d(false) }
        map3d.onScrub = { meters ->
            val length = summaries.getOrNull(routeIndex)?.route?.lengthM ?: 1.0
            setPlaying(false)
            speedDriving = false
            progress = (meters / length).coerceIn(0.0, 1.0)
            render()
        }
        map3dButton.applyPressEffect()
        map3dButton.setOnClickListener { setMap3d(!map3dOn) }
        // 시뮬레이션이 작은 창일 때 누르면 다시 크게 (좌석을 바꿀 수 없는 차량 모드에서는 터치가 카드로 넘어온다)
        cabinCard.setOnClickListener { if (mapBig) setMapBig(false) }
        swapButton.applyPressEffect()
        swapButton.setOnClickListener { setMapBig(!mapBig) }

        departureChart.onMinuteChanged = { minute ->
            live = false
            departureMinute = minute
            render()
        }
        findViewById<TextView>(R.id.nowButton).apply {
            applyPressEffect()
            setOnClickListener {
                live = true
                render()
            }
        }
        findViewById<View>(R.id.sheetHeader).setOnClickListener { setSheetOpen(!sheetOpen) }
        findViewById<TextView>(R.id.dateButton).apply {
            applyPressEffect()
            setOnClickListener { showDatePicker(it) }
        }

        startButton.applyPressEffect()
        startButton.setOnClickListener { startDrive(visual = false) }
        findViewById<View>(R.id.filmingButton).apply {
            applyPressEffect()
            setOnClickListener {
                setPlaying(false)
                startActivity(Intent(this@MainActivity, FilmingActivity::class.java))
            }
        }
        findViewById<View>(R.id.parkingButton).apply {
            // 3초 꾹 누르면 시연 설정 (주행 속도 · 탑승자). 눌림 효과도 같이 처리한다
            var longFired = false
            val hold = Runnable { longFired = true; scaleX = 1f; scaleY = 1f; showDemoSettings() }
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { longFired = false; v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start(); v.postDelayed(hold, 3000) }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { v.removeCallbacks(hold); v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }
                }
                longFired  // 설정 창을 띄웠으면 클릭(주차 모드 열기)은 하지 않는다
            }
            setOnClickListener {
                setPlaying(false)
                startActivity(Intent(this@MainActivity, ParkingActivity::class.java)
                    .putExtra(ParkingActivity.EXTRA_PAINT, paint.code)
                    .putExtra(ParkingActivity.EXTRA_INTERIOR, interior.name))
            }
        }

        cabinView.onSeatTap = null
    }

    /** 주행 화면을 연다. visual 이면 바로 차량 시각 모드(경로 계획 속도로 달리는 시뮬레이션)로 들어간다. */
    private fun startDrive(visual: Boolean) {
        run {
            setPlaying(false)
            val departure = date.atStartOfDay(zone).plusMinutes(departureMinute.toLong())
            val occupied = geometry.seats.filter { store.state.isOccupied(it) }.map { it.name }.toTypedArray()
            startActivity(Intent(this, DrivingActivity::class.java)
                .putExtra(DrivingActivity.EXTRA_VISUAL, visual)
                .putExtra(DrivingActivity.EXTRA_ROUTE, route.id)
                .putExtra(DrivingActivity.EXTRA_DEPARTURE, departure.toInstant().toEpochMilli())
                // 시뮬레이션에서 보던 지점부터 출발 (끝까지 갔으면 처음부터)
                .putExtra(DrivingActivity.EXTRA_START_M, if (progress < 0.98) progress * route.lengthM else 0.0)
                // 시뮬레이션이 보여 주던 시각 그대로 (교통 반영 소요시간 기준)
                .putExtra(DrivingActivity.EXTRA_START_CLOCK, departure.plusSeconds(
                    if (progress < 0.98) (summaries.getOrNull(routeIndex)?.route ?: route).positionAtFraction(progress).elapsedS.toLong() else 0L,
                ).toInstant().toEpochMilli())
                .putExtra(DrivingActivity.EXTRA_VEHICLE, geometry.name)
                .putExtra(DrivingActivity.EXTRA_PAINT, paint.code)
                .putExtra(DrivingActivity.EXTRA_INTERIOR, interior.name)
                .putExtra(DrivingActivity.EXTRA_OCCUPIED, occupied)
                .apply { demoSpeedKmh().takeIf { it > 0 }?.let { putExtra("debug_speed_kmh", it.toFloat()) } })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 디버그: 차(에뮬레이터)에서 문장 하나를 Pleos TTS로 읽게 한다 (음성 녹음용)
        //   adb shell am start -n com.example.hyundai_sun/.MainActivity --es debug_say "문장"
        // 디버그: 이 기기 TTS 의 한국어 목소리마다 같은 문장을 파일로 만든다 (files/tts_samples/*.wav)
        if (BuildConfig.DEBUG) intent.getStringExtra("debug_tts_samples")?.let { text -> ttsSamples(text) }
        // 디버그: files/tts_batch.tsv (파일이름<TAB>문장) 의 모든 문장을 한 목소리로 파일로 만든다 → files/tts_batch/
        if (BuildConfig.DEBUG) intent.getStringExtra("debug_tts_batch")?.let { voiceName -> ttsBatch(voiceName) }
        if (BuildConfig.DEBUG) intent.getStringExtra("debug_say")?.let {
            if (voice == null) voice = VoiceGuide(this)  // 태블릿: 녹음한 현대차 음성 확인용
            if (intent.getBooleanExtra("media", false)) voice?.useMediaUsage()
            voice?.speak(it)
        }
    }

    private var sampleTts: android.speech.tts.TextToSpeech? = null
    private fun ttsBatch(voiceName: String) {
        val base = getExternalFilesDir(null)
        val rows = java.io.File(base, "tts_batch.tsv").readLines().mapNotNull { l -> l.split('\u0009').takeIf { it.size == 2 } }
        val dir = java.io.File(base, "tts_batch").apply { deleteRecursively(); mkdirs() }
        sampleTts = android.speech.tts.TextToSpeech(this) { status ->
            val t = sampleTts ?: return@TextToSpeech
            if (status != android.speech.tts.TextToSpeech.SUCCESS) return@TextToSpeech
            t.voices.orEmpty().firstOrNull { it.name == voiceName }?.let { t.voice = it }
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { Log.i("TtsBatch", "done $id") }
                @Deprecated("old") override fun onError(id: String?) { Log.w("TtsBatch", "error $id") }
            })
            rows.forEach { (name, text) -> t.synthesizeToFile(text, null, java.io.File(dir, name), name) }
            Log.i("TtsBatch", "queued ${rows.size} voice=${t.voice?.name}")
        }
    }

    private fun ttsSamples(text: String) {
        val dir = java.io.File(getExternalFilesDir(null), "tts_samples").apply { deleteRecursively(); mkdirs() }
        sampleTts = android.speech.tts.TextToSpeech(this) { status ->
            val t = sampleTts ?: return@TextToSpeech
            if (status != android.speech.tts.TextToSpeech.SUCCESS) return@TextToSpeech
            val voices = t.voices.orEmpty().filter { it.locale.language == "ko" }.sortedBy { it.name }
            Log.i("TtsSamples", "voices: " + voices.joinToString { it.name })
            voices.forEach { v ->
                t.voice = v
                t.synthesizeToFile(text, null, java.io.File(dir, v.name + ".wav"), v.name)
            }
        }
    }

    private fun startVehicleMode() {
        store = VehicleStore(DataSource.VEHICLE, VehicleState())
        // 태블릿 주행 화면의 음성 안내를 차 스피커(Pleos TTS)로 읽는다
        val speaker = VoiceGuide(this).also { voice = it }
        val relay = RelayServer { key, value -> if (key == RELAY_SPEAK_KEY) runOnUiThread { speaker.speak(value) } }.also { it.start() }
        server = relay
        vehicleSource = PleosVehicleSource(this, store).also { it.start() }
        if (ContextCompat.checkSelfPermission(this, SPEED_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            startSpeedSource()
        } else {
            speedPermission.launch(SPEED_PERMISSION)
        }
        trafficSource = NaviTrafficSource(
            context = this,
            routes = trips.flatMap { it.routes },
            // 재려면 내비 안내를 잠깐 켰다 꺼야 해서 주행 중에는 하지 않는다
            canMeasure = { !playing && (store.state.gear == Gear.PARK || store.state.gear == Gear.UNKNOWN) },
            bringToFront = {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
        ) { profile ->
            traffic[profile.routeId] = profile
            relay.publish("$TRAFFIC_KEY${profile.routeId}", profile.encode())
            render()
        }.also { it.start() }
        store.observe { store.state.encode().forEach { (k, v) -> relay.publish(k, v) } }
    }

    private fun startTabletMode() {
        store = VehicleStore(DataSource.WAITING, VehicleState())
        client = RelayClient(
            onConnectionChanged = { connected ->
                runOnUiThread {
                    val wanted = if (connected) DataSource.RELAY else DataSource.WAITING
                    if (store.source != wanted) {
                        store.switchTo(wanted, if (connected) VehicleState() else store.state)
                    }
                }
            },
            onValue = { key, value ->
                if (key.startsWith(TRAFFIC_KEY)) {
                    val profile = TrafficProfile.decode(key.removePrefix(TRAFFIC_KEY), value)
                    if (profile != null) runOnUiThread {
                        traffic[profile.routeId] = profile
                        render()
                    }
                } else {
                    store.update { it.with(key, value) }
                }
            },
        ).also { it.start() }
    }

    private fun startSpeedSource() {
        if (carSpeedSource == null) carSpeedSource = CarSpeedSource(this, store).also { it.start() }
    }

    private fun speedFresh(now: Long = SystemClock.elapsedRealtime()): Boolean =
        store.source != DataSource.WAITING && store.state.speedReceivedAtMs > 0 &&
            now - store.state.speedReceivedAtMs in 0..SpeedRoutePlayback.FRESHNESS_MS && store.state.speedMps != null

    // ---------------------------------------------------------------- 화면 갱신

    private fun render() {
        if (isDestroyed) return
        if (live) {
            val now = ZonedDateTime.now(zone)
            date = now.toLocalDate()
            departureMinute = now.hour * 60 + now.minute
        }
        val departure = date.atStartOfDay(zone).plusMinutes(departureMinute.toLong())
        val state = store.state
        val occupied = geometry.seats.filter { state.isOccupied(it) }.toSet()

        val profiles = trip.routes.map { trafficFor(it, departure) }
        if (prediction.enabled && profiles.any { it == null }) {
            ticker.removeCallbacks(requestPrediction)
            ticker.postDelayed(requestPrediction, PREDICTION_DELAY_MS)
        }
        val key = listOf(trip.id, departure, geometry, profiles.map { it?.measuredAtMs }, com.example.hyundai_sun.sun.DemoSun.version)
        if (key != summariesKey && key != pendingKey) {
            // 긴 경로는 계산이 무거워서 백그라운드에서 하고, 끝나면 다시 그린다
            pendingKey = key
            val routes = trip.routes
            val timedRoutes = routes.mapIndexed { i, r -> timed(r, profiles[i]) }
            val g = geometry
            summaryWorker.execute {
                val result = routes.mapIndexed { i, r -> RouteAnalysis.summarize(r, timedRoutes[i], g, departure) }
                runOnUiThread {
                    // 계산 중에 화면이 닫혔으면 버린다 (닫힌 뒤 작업을 또 맡기면 죽는다)
                    if (isDestroyed || pendingKey != key) return@runOnUiThread
                    pendingKey = null
                    summariesKey = key
                    summaries = result
                    renderCards(departure)
                    requestChart()
                    render()
                }
            }
        }
        tripStart.text = trip.start
        tripEnd.text = trip.end
        if (summaries.size != trip.routes.size || summariesKey?.first() != trip.id) return // 첫 계산이 끝나기 전
        val summary = summaries[routeIndex]
        val drive = summary.route
        val arrival = departure.plusSeconds(drive.durationS.toLong())
        val night = !summary.hasDaylight

        val moment = RouteSunProfile.momentAt(drive, geometry, departure, progress, occupied,
            elapsedOverrideS = drivingElapsedS.takeIf { speedDriving })
        val position = moment.position
        val sun = moment.sun

        // 시뮬레이션 정보
        clockText.text = moment.time.format(TIME)
        placeText.text = if (speedDriving) "${route.name} · %.0f m / %.0f m".format(position.distanceM, route.lengthM)
            else "${route.name} · 출발 후 %.0fkm · %s".format(position.distanceM / 1000, duration(position.elapsedS))
        renderState(drive, summary, position, sun, moment.cabin.relativeBearingDeg, departure)
        stateText.visibility = if (stateText.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        renderAdvice(summary, departure, occupied)
        val sunTimes = SolarCalculator.times(moment.time.toLocalDate(), zone, position.latitude, position.longitude)
        val shade = if (position.inTunnel) null else drive.shadeAt(position.distanceM, sun)
        val blocker = if (shade == Route.Shade.BUILDING) drive.buildings?.blockerAt(position.distanceM, position.headingDeg, sun.azimuthDeg, sun.elevationDeg) else null
        cabinView.setRoad(drive, position.distanceM, shade, blocker)
        cabinView.appearance(paint, interior)
        com.example.hyundai_sun.ui.CarSprite.prepare(paint, interior)
        cabinView.bind(geometry, sun, dayPath(sunTimes, position), moment.cabin, occupied, position.headingDeg, editable = false)
        if (insetOn && !mapBig) {
            insetView.setRoad(drive, position.distanceM, shade, blocker)
            insetView.appearance(paint, interior)
            insetView.bind(geometry, sun, dayPath(sunTimes, position), moment.cabin, occupied, position.headingDeg, editable = false)
        }
        // 재생 중에는 지금 햇빛 상태를 한마디로 (정면 햇빛 · 오른쪽 햇빛 · 건물 그늘 …)
        val playSample = summary.samples.firstOrNull { progress >= it.startFraction && progress < it.endFraction }
        val rel = moment.cabin.relativeBearingDeg
        val (statusText, statusTint) = when {
            !(playing || speedDriving) || !sun.isUp -> null to 0
            position.inTunnel -> "터널" to color(R.color.ivi_text_tertiary)
            shade == Route.Shade.BUILDING -> "건물 그늘" to color(R.color.ivi_sun_shade)
            shade == Route.Shade.MOUNTAIN -> "산 그늘" to color(R.color.ivi_sun_shade)
            (playSample?.glare ?: 0f) > 0f -> "정면 눈부심" to color(R.color.ivi_sun_direct)
            kotlin.math.abs(rel) < 30 -> "정면 햇빛" to color(R.color.ivi_sun_direct)
            rel in 30.0..150.0 -> "오른쪽 햇빛" to color(R.color.ivi_sun)
            rel in -150.0..-30.0 -> "왼쪽 햇빛" to color(R.color.ivi_sun)
            else -> "뒤쪽 햇빛" to color(R.color.ivi_sun)
        }
        cabinView.setStatus(statusText, statusTint, "${moment.time.format(TIME)} · 해 고도 ${sun.elevationDeg.roundToInt()}°")

        // 지도와 재생 막대
        routeMap.bind(trip.routes, routeIndex, summary.samples, false, progress, sun.azimuthDeg.takeIf { sun.isUp && !position.inTunnel })
        if (map3dOn) map3d.bind(drive, summary.samples, position.distanceM, moment.cabin.relativeBearingDeg.takeIf { sun.isUp }, sun.elevationDeg, night, position.inTunnel)
        playBar.setSamples(summary.samples, false, animate = true)
        playBar.setProgress(progress)
        startLabel.text = departure.format(TIME)
        endLabel.text = arrival.format(TIME)
        barCaption.text = if (speedDriving) "속도로 경로 이동 · GPS 위치 아님" else "위 교통 · 아래 햇빛 (진하면 정면 눈부심)"
        renderLegend()

        // 출발 시각 패널
        val today = LocalDate.now(zone)
        dateText.text = "${date.format(DATE)}${if (date == today) " · 오늘" else ""}"
        departureText.text = "${departure.format(TIME)} 출발"
        renderBadge(profiles[routeIndex], liveTraffic(route, departure) != null)
        val originTimes = SolarCalculator.times(date, zone, drive.nodes[0].latitude, drive.nodes[0].longitude)
        arrivalText.text = "${arrival.format(TIME)} 도착"
        chartCaption.text = "출발 시각별 햇빛 (진하면 눈부심) · ${route.name} · ${season(date)} · 일출 ${originTimes.sunrise?.format(TIME) ?: "-"} 일몰 ${originTimes.sunset?.format(TIME) ?: "-"}"
        val nowMinute = ZonedDateTime.now(zone).let { if (it.toLocalDate() == date) it.hour * 60 + it.minute else null }
        departureChart.setMinute(departureMinute / 15 * 15, nowMinute)

        tripStart.text = trip.start
        tripEnd.text = trip.end
        vehicleButton.text = "${paint.vehicle.label} · ${paint.label}"
        if (swatchPaint != paint) {
            swatchPaint = paint
            // 지금 고른 외장색 견본 원(웹 미리보기와 같은 18dp, 얇은 테두리)
            val size = dp(18f).toInt()
            val swatch = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF000000.toInt() or paint.rgb)
                setStroke(dp(1f).toInt(), 0x1F000000)
                setSize(size, size)
            }
            vehicleButton.setCompoundDrawablesRelativeWithIntrinsicBounds(swatch, null, ContextCompat.getDrawable(this, R.drawable.ic_chevron_down), null)
            vehicleButton.compoundDrawablePadding = dp(10f).toInt()
        }
        vehicleConnection.text = when {
            store.source == DataSource.WAITING && state.occupied.isEmpty() -> "탑승 정보 연결 대기"
            store.source == DataSource.WAITING -> "연결 끊김 · 마지막 탑승 정보"
            state.occupied.isEmpty() -> "탑승 정보 수신 중"
            else -> "탑승 정보 실시간 연결"
        }
        val speed = state.speedMps?.times(3.6f)
        val fresh = speedFresh()
        val driveLabel = when {
            speedDriving && progress >= 1.0 -> "도착"
            speedDriving && !playing -> "일시정지"
            speedDriving && !fresh -> "속도 연결 대기"
            speedDriving && (speed ?: 0f) < 0f -> "후진 · 경로 이동 정지"
            speedDriving && (speed ?: 0f) < 0.1f -> "정차 중"
            speedDriving -> "주행 중"
            else -> "주행 대기"
        }
        drivingStatus.text = "$driveLabel · ${if (fresh) "%.0f km/h".format(speed) else "속도 수신 대기"}\n" +
            if (speedDriving) "경로 시뮬레이션 · %.0f m / %.0f m".format(progress * route.lengthM, route.lengthM)
            else "에뮬레이터 속도로 경로 시뮬레이션"
        drivingStatus.contentDescription = "drive playing=$playing speedMode=$speedDriving fresh=$fresh speedKph=${if (fresh) speed else null} distanceM=${progress * route.lengthM} lengthM=${route.lengthM}"
        val logTime = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG && logTime - lastDriveLogMs >= 1000) {
            lastDriveLogMs = logTime
            Log.i("SpeedDrive", drivingStatus.contentDescription.toString())
        }
        startButton.text = when {
            speedDriving && progress >= 1.0 -> "다시 주행 시작"
            speedDriving && playing -> "주행 일시정지"
            speedDriving -> "주행 계속"
            else -> "주행 시작"
        }
        cards.forEachIndexed { i, c -> setCardSelected(c, i == routeIndex) }
    }

    /** 지금 보는 지점의 상황 한 줄 + 보조 설명. */
    private fun renderState(drive: Route, summary: RouteSummary, position: RoutePosition, sun: SunPosition, relative: Double, departure: ZonedDateTime) {
        val sample = summary.samples.firstOrNull { progress >= it.startFraction && progress < it.endFraction } ?: summary.samples.last()
        when {
            !sun.isUp -> {
                stateText.text = ""
                factText.text = ""
            }
            position.inTunnel -> {
                val tunnel = drive.tunnels.first { position.distanceM in it }
                val left = tunnel.endInclusive - position.distanceM
                val leftS = drive.positionAtDistance(tunnel.endInclusive).elapsedS - position.elapsedS
                val exitDistance = (tunnel.endInclusive + 30).coerceAtMost(drive.lengthM)
                val exit = drive.positionAtDistance(exitDistance)
                val exitTime = departure.plusSeconds(exit.elapsedS.toLong())
                val exitSun = SolarCalculator.position(exitTime.toInstant(), exit.latitude, exit.longitude)
                val exitGlare = summary.samples.firstOrNull { exitDistance / drive.lengthM in it.startFraction..it.endFraction }?.glare ?: 0f
                stateText.text = "터널 안 · 출구까지 %.1fkm".format(left / 1000)
                stateText.setTextColor(color(R.color.ivi_text_primary))
                factText.text = "약 ${seconds(leftS)} 뒤 출구\n" + when {
                    exitGlare > 0f -> "출구 직후 정면 눈부심 · 미리 선바이저를 내리세요"
                    exitSun.isUp -> "출구 밖은 해가 ${relativeName(com.example.hyundai_sun.cabin.CabinSunModel.relativeBearing(exitSun.azimuthDeg, exit.headingDeg))}에 있어요"
                    else -> "출구 밖은 해가 진 뒤예요"
                }
            }
            drive.shadeAt(position.distanceM, sun) != null -> {
                val shade = drive.shadeAt(position.distanceM, sun)
                val name = if (shade == Route.Shade.BUILDING) "건물" else "산"
                val leftS = shadeLeftS(drive, position, departure)
                stateText.text = if (leftS == null) "$name 그늘 · 한동안 이어져요" else "$name 그늘 · ${seconds(leftS)} 뒤 햇빛"
                stateText.setTextColor(color(R.color.ivi_sun_shade))
                val blocker = if (shade == Route.Shade.BUILDING) drive.buildings?.blockerAt(position.distanceM, position.headingDeg, sun.azimuthDeg, sun.elevationDeg) else null
                val what = if (blocker != null) "높이 %.0fm 건물(약 %.0fm 거리)".format(blocker.heightM, blocker.distanceM) else name
                factText.text = "해가 $what 뒤에 숨어 있어요\n태양 고도 %.0f° · 진행 방향 %s".format(sun.elevationDeg, compassName(position.headingDeg))
            }
            else -> {
                stateText.text = when {
                    sample.glare > 0f -> "운전석 정면 눈부심"
                    else -> "해가 ${relativeName(relative)}에 있어요"
                }
                stateText.setTextColor(color(if (sample.glare > 0f) R.color.ivi_sun_glare else R.color.ivi_text_primary))
                factText.text = "태양 고도 %.0f° · %s쪽 하늘\n진행 방향 %s".format(
                    sun.elevationDeg, compassName(sun.azimuthDeg), compassName(position.headingDeg),
                )
            }
        }
    }

    private fun renderCards(departure: ZonedDateTime) {
        val fastest = summaries.indices.minBy { summaries[it].durationS }
        val anyDay = summaries.any { it.hasDaylight }
        val acceptable = summaries.indices.filter { summaries[it].durationS - summaries[fastest].durationS <= ACCEPTABLE_EXTRA_S }
        val least = if (anyDay) acceptable.minBy { summaries[it].glareS } else null
        val leastHelps = least != null && summaries[fastest].glareS - summaries[least].glareS >= MEANINGFUL_GLARE_S
        cards.forEachIndexed { i, c ->
            val s = summaries[i]
            val r = trip.routes[i]
            val night = !s.hasDaylight
            c.name.text = r.name
            c.duration.text = duration(s.durationS)
            val minutes = (s.glareS / 60).roundToInt()
            c.glareValue.text = "${minutes}분"
            c.glareValue.setTextColor(
                color(
                    when {
                        night -> R.color.ivi_text_secondary
                        minutes >= 15 -> R.color.ivi_sun_glare
                        minutes >= 5 -> R.color.ivi_sun_direct
                        else -> R.color.ivi_sun_shade
                    },
                ),
            )
            c.glareLabel.text = "눈부심"
            c.meta.text = "${departure.plusSeconds(s.durationS.toLong()).format(TIME)} 도착 · %.0fkm".format(r.lengthM / 1000)
            c.toll.text = tollText(r.tollWon)
            c.bar.setSamples(s.samples, false, animate = true)
            // 배지
            c.badges.removeAllViews()
            if (i == fastest && trip.routes.size > 1) c.badges.addView(badge("가장 빠름", R.color.ivi_accent, R.color.ivi_accent_track))
            // 가장 빠른 길보다 눈부심이 확실히 적은, 너무 돌아가지 않는 길
            if (i == least && leastHelps && i != fastest) c.badges.addView(badge("덜 눈부신 길", R.color.ivi_sun_direct, R.color.ivi_sun_direct_fill, R.drawable.ic_badge_shade))
            c.badges.visibility = if (c.badges.childCount > 0) View.VISIBLE else View.GONE
            val showHint = i == least && leastHelps && i != fastest
            c.hint.visibility = if (showHint) View.VISIBLE else View.GONE
            if (showHint) {
                c.hint.text = "%d분 더 걸리고 눈부심이 %d분 줄어요".format(
                    ((s.durationS - summaries[fastest].durationS) / 60).roundToInt(),
                    ((summaries[fastest].glareS - s.glareS) / 60).roundToInt(),
                )
            }
        }
    }

    private fun tollText(won: Int): CharSequence {
        if (won <= 0) return "통행료 없음"
        val text = SpannableStringBuilder("통행료 ")
        if (geometry.electric) {
            val discounted = (won * (1 - EV_TOLL_DISCOUNT) / 100).roundToInt() * 100
            val start = text.length
            text.append(won(won))
            text.setSpan(android.text.style.StrikethroughSpan(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(color(R.color.ivi_text_tertiary)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append("  ")
            val s2 = text.length
            text.append(won(discounted))
            text.setSpan(ForegroundColorSpan(color(R.color.ivi_sun_shade)), s2, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append(" · 전기차 30% 할인")
        } else {
            text.append(won(won)).append(" (추정)")
        }
        return text
    }

    private fun renderBadge(profile: TrafficProfile?, live: Boolean) {
        val (label, fg, bg) = when {
            profile == null && prediction.enabled -> Triple("예상 교통 불러오는 중", R.color.ivi_text_secondary, R.color.ivi_surface)
            profile == null -> Triple("정체 없을 때 기준", R.color.ivi_text_secondary, R.color.ivi_surface)
            !live -> Triple("예상 교통 · TMAP", R.color.ivi_sun_direct, R.color.ivi_sun_direct_fill)
            profile.measuredLegs < profile.legCount -> Triple("실시간 교통 일부", R.color.ivi_sun_shade, R.color.ivi_sun_shade_fill)
            else -> Triple("실시간 교통", R.color.ivi_sun_shade, R.color.ivi_sun_shade_fill)
        }
        trafficBadge.text = label
        trafficBadge.visibility = View.GONE  // '정체 없을 때 기준 / TMAP 기준' 표시는 쓰지 않는다
        trafficBadge.setTextColor(color(fg))
        trafficBadge.background = rounded(color(bg), dp(10f))
    }

    private fun renderLegend() {
        val text = SpannableStringBuilder()
        fun mark(symbol: String, colorRes: Int, label: String) {
            val start = text.length
            text.append(symbol)
            text.setSpan(ForegroundColorSpan(color(colorRes)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append(" ").append(label).append("   ")
        }
        mark("●", R.color.ivi_traffic_free, "원활")
        mark("●", R.color.ivi_traffic_slow, "서행")
        mark("●", R.color.ivi_traffic_delay, "지체")
        mark("●", R.color.ivi_traffic_jam, "정체")
        mark("━", R.color.ivi_sun, "햇빛 · 진하면 눈부심")
        mark("▬", R.color.ivi_tunnel_casing, "터널")
        legendText.text = text
    }

    // ---------------------------------------------------------------- 경로 카드

    private fun buildCards() {
        routeCards.removeAllViews()
        cards.clear()
        trip.routes.forEachIndexed { i, _ ->
            val root = LayoutInflater.from(this).inflate(R.layout.item_route_card, routeCards, false)
            val bg = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(color(R.color.ivi_background))
                setStroke(dp(1.5f).toInt(), color(R.color.ivi_divider))
            }
            root.background = bg
            root.applyPressEffect()
            root.setOnClickListener { selectRoute(i) }
            cards += CardViews(
                root, root.findViewById(R.id.routeName), root.findViewById(R.id.badges), root.findViewById(R.id.duration),
                root.findViewById(R.id.glareValue), root.findViewById(R.id.glareLabel), root.findViewById(R.id.meta),
                root.findViewById(R.id.toll), root.findViewById(R.id.bar), root.findViewById(R.id.hint), bg,
            )
            routeCards.addView(root)
            // 카드가 위에서부터 차례로 떠오른다
            root.alpha = 0f
            root.translationY = dp(16f)
            root.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(360).setInterpolator(EASE).start()
        }
        summariesKey = null
    }

    /** 시연 경로 해 방향 설정 (숨은 창). 터널 전·후 해 방향 넷과 고도. */
    /** 시연 주행 속도 (km/h). 0 이면 실제 차 속도 / 기본 시뮬레이션. */
    private fun demoSpeedKmh(): Int = getSharedPreferences("demo_settings", MODE_PRIVATE).getInt("speed_kmh", 0)

    /** 주차모드 3초 꾹: 시연 설정 — 주행 속도, 탑승자. */
    private fun showDemoSettings() {
        val prefs = getSharedPreferences("demo_settings", MODE_PRIVATE)
        var speed = prefs.getInt("speed_kmh", 0)
        val pad = dp(20f).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val speedText = TextView(this).apply { textSize = 16f; setTextColor(color(R.color.ivi_text_primary)) }
        fun showSpeed() { speedText.text = if (speed == 0) "주행 속도 · 기본 (실제 차 속도)" else "주행 속도 · $speed km/h" }
        showSpeed()
        box.addView(speedText)
        box.addView(android.widget.SeekBar(this).apply {
            max = 16; progress = speed / 10   // 0 ~ 160 km/h, 10 단위
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, v: Int, fromUser: Boolean) { speed = v * 10; showSpeed() }
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f).toInt() })
        box.addView(TextView(this).apply {
            text = "탑승자"; textSize = 16f; setTextColor(color(R.color.ivi_text_primary)); setPadding(0, pad, 0, dp(4f).toInt())
        })
        val checks = geometry.seats.map { seat ->
            seat to android.widget.CheckBox(this).apply { text = seat.label; textSize = 15f; isChecked = store.state.isOccupied(seat) }
        }
        checks.forEach { (_, cb) -> box.addView(cb) }
        android.app.AlertDialog.Builder(this)
            .setTitle("시연 설정")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("적용") { _, _ ->
                prefs.edit().putInt("speed_kmh", speed).apply()
                val seats = checks.filter { it.second.isChecked }.map { it.first }
                store.update { st -> st.copy(occupied = seats.associateWith { true }) }
                render()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showDemoSunDialog() {
        val demo = com.example.hyundai_sun.sun.DemoSun
        val dirs = demo.dirs.toMutableList()
        val heights = demo.heights.toMutableList()
        val pad = dp(20f).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val onSwitch = android.widget.Switch(this).apply { text = "시연 해 방향 쓰기"; isChecked = demo.enabled; textSize = 16f }
        box.addView(onSwitch)
        box.addView(TextView(this).apply {
            text = "해가 '높게'면 스마트 비전 루프가 칸마다 바뀌고, '낮게'면 옆창·앞유리 눈부심이에요."
            textSize = 13f; setTextColor(color(R.color.ivi_text_secondary)); setPadding(0, dp(4f).toInt(), 0, 0)
        })
        fun radios(labels: List<String>, selected: Int, onPick: (Int) -> Unit) = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.HORIZONTAL
            labels.forEachIndexed { k, label ->
                addView(android.widget.RadioButton(this@MainActivity).apply {
                    text = label; id = View.generateViewId(); isChecked = k == selected
                    setOnCheckedChangeListener { _, on -> if (on) onPick(k) }
                })
            }
        }
        val dirValues = com.example.hyundai_sun.sun.DemoSun.Dir.entries
        val heightValues = com.example.hyundai_sun.sun.DemoSun.Height.entries
        demo.segmentTitles.forEachIndexed { i, title ->
            box.addView(TextView(this).apply {
                text = "${i + 1}. $title"; textSize = 15f; setTextColor(color(R.color.ivi_text_primary))
                setPadding(0, pad * 3 / 4, 0, 0)
            })
            box.addView(radios(dirValues.map { it.label }, dirValues.indexOf(dirs[i])) { dirs[i] = dirValues[it] })
            box.addView(radios(heightValues.map { "해 ${it.label}" }, heightValues.indexOf(heights[i])) { heights[i] = heightValues[it] })
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("시연 햇빛 (복정역 → 수지)")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("적용") { _, _ ->
                demo.enabled = onSwitch.isChecked
                demo.dirs = dirs.toList()
                demo.heights = heights.toList()
                demo.save(this)
                chartKey = null
                render()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun setCardSelected(card: CardViews, selected: Boolean) {
        if (card.selected == selected && card.animator != null) return
        card.selected = selected
        val from = if (selected) color(R.color.ivi_divider) else color(R.color.ivi_accent)
        val to = if (selected) color(R.color.ivi_accent) else color(R.color.ivi_divider)
        card.animator?.cancel()
        card.animator = ValueAnimator.ofObject(ArgbEvaluator(), from, to).apply {
            duration = 240
            addUpdateListener { card.background.setStroke(dp(if (selected) 2f else 1.5f).toInt(), it.animatedValue as Int) }
            start()
        }
        card.root.animate().translationZ(if (selected) dp(4f) else 0f).setDuration(240).start()
    }

    private fun selectRoute(index: Int) {
        if (index == routeIndex) return
        setPlaying(false)
        speedDriving = false
        routeIndex = index
        progress = 0.0 // 경로를 바꾸면 시뮬레이션은 출발점부터
        chartKey = null
        requestChart()
        render()
    }

    private fun selectTrip(index: Int) {
        if (index == tripIndex) return
        setPlaying(false)
        speedDriving = false
        tripIndex = index
        routeIndex = 0
        progress = 0.0
        chartKey = null
        buildCards()
        render()
    }

    private fun badge(text: String, fg: Int, bg: Int, icon: Int? = null) = TextView(this).apply {
        this.text = text
        textSize = 11f
        setTextColor(color(fg))
        icon?.let {
            val d = getDrawable(it)!!.mutate()
            val size = dp(13f).toInt()
            d.setBounds(0, 0, size, size)
            d.setTint(color(fg))
            setCompoundDrawablesRelative(d, null, null, null)
            compoundDrawablePadding = dp(4f).toInt()
        }
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = rounded(color(bg), dp(9f))
        setPadding(dp(7f).toInt(), dp(2f).toInt(), dp(7f).toInt(), dp(2f).toInt())
        maxLines = 1
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f).toInt() }
    }

    // ---------------------------------------------------------------- 출발 시각 그래프

    private fun requestChart() {
        val r = route
        val g = geometry
        val d = date
        val key = listOf(r.id, d, g, com.example.hyundai_sun.sun.DemoSun.version)
        if (key == chartKey || worker.isShutdown) return
        chartKey = key
        worker.execute {
            val stats: List<DepartureStat> = RouteAnalysis.departures(r, g, d.atStartOfDay(zone))
            runOnUiThread { if (chartKey == key) departureChart.setStats(stats) }
        }
    }

    // ---------------------------------------------------------------- 지도 ↔ 시뮬레이션

    private fun setMapBig(big: Boolean) {
        if (big == mapBig) return
        mapBig = big
        layoutStage(animate = true)
    }

    /**
     * 시안 배치: 위 큰 흰 카드(차 · 오른쪽 위 작은 지도 · 출발 전 브리핑 · 재생 막대), 아래 출발 시간 카드.
     * 출발 시간 카드를 펼치면 그만큼 위 카드가 줄어든다. 지도를 누르면 차와 지도가 자리를 바꾼다.
     */
    private fun layoutStage(animate: Boolean) {
        val w = stage.width
        val h = stage.height
        if (w == 0 || h == 0) return
        val m = dp(14f).toInt()
        val gap = dp(12f).toInt()
        val pad = dp(14f).toInt()
        // 출발 시각 시트는 접힌 높이만 자리를 차지하고, 펼치면 위 카드를 덮으며 올라온다 (기존 디자인)
        val heroBottom = h - m - resources.getDimensionPixelSize(R.dimen.sheet_header_height) - gap
        val innerL = m + pad
        val innerW = w - 2 * m - 2 * pad
        val playH = dp(80f).toInt()
        val briefH = dp(44f).toInt()
        val playTop = heroBottom - dp(8f).toInt() - playH
        val dividerTop = playTop - dp(6f).toInt()
        val briefTop = dividerTop - dp(6f).toInt() - briefH
        val cabinTop = m + pad
        val cabinBottom = briefTop - dp(6f).toInt()
        val rowsW = innerW
        // 오른쪽 '탑승자 햇빛' 창 (지도를 볼 때는 숨긴다)
        val barH = dp(64f).toInt()
        val insetW = (innerW * 0.30f).toInt()
        val insetVisible = insetOn && !mapBig

        if (animate) {
            TransitionManager.beginDelayedTransition(stage, ChangeBounds().apply { duration = 420; interpolator = EASE; excludeTarget(insetCard, true) })  // 탑승자 창은 따로 미끄러진다
        }
        place(heroCard, m, m, w - 2 * m, heroBottom - m)
        // 그림자는 elevation 으로: 큰 카드 위에 올린 것들은 카드보다 높아야 가려지지 않는다 (차 칸 자체는 그림자 없이)
        val z = dp(5f)
        heroCard.elevation = z
        heroCard.outlineProvider = null  // 그림자 없이: 큰 카드와 바탕을 구분 없이 흰색으로 (출발 시각 판만 떠 있다)
        cabinCard.outlineProvider = null
        listOf(briefRow, briefDivider, playCard).forEach { it.elevation = z }
        // 지도는 '경로 지도'를 눌렀을 때만, 차 칸 자리에 크게
        place(cabinCard, innerL, cabinTop, innerW, cabinBottom - cabinTop)
        cabinCard.elevation = z
        place(mapCard, innerL, cabinTop, innerW, cabinBottom - cabinTop)  // 탭 줄까지 덮는다
        mapCard.elevation = z + dp(4f)
        mapCard.visibility = if (mapBig) View.VISIBLE else View.GONE
        // 탑승자 창: 좌석 부분만 잘라서 (정사각형에 가깝게), 차 칸 세로 가운데에. 좌석 상태는 창 안 좌석 위에
        val insetH = minOf((insetW * 0.92f).toInt(), cabinBottom - cabinTop - barH - pad)
        val insetY = cabinTop + barH / 2 + (cabinBottom - cabinTop - barH / 2 - insetH) / 2
        place(insetCard, innerL + innerW - pad - insetW, insetY, insetW, insetH)
        place(insetLegend, innerL + innerW - pad - insetW, cabinTop + barH + insetH + dp(12f).toInt(), insetW, dp(80f).toInt())
        insetLegend.elevation = z + dp(3f)
        insetLegend.visibility = View.GONE
        // 탑승자 창: 옅은 그림자로 차 화면과 구분, 켜고 끌 때 옆에서 부드럽게 미끄러져 나온다
        insetCard.elevation = z + dp(10f)
        insetCard.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        showInset(insetVisible, animate)
        topActions.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        // 경로 지도 버튼: 브리핑 줄 오른쪽 끝
        place(topActions, innerL + innerW - topActions.measuredWidth, briefTop + (briefH - topActions.measuredHeight) / 2, topActions.measuredWidth, topActions.measuredHeight)
        topActions.elevation = z + dp(6f)
        styleMap()
        place(briefRow, innerL + dp(10f).toInt(), briefTop, rowsW - dp(10f).toInt() - topActions.measuredWidth - dp(8f).toInt(), briefH)
        place(briefDivider, innerL, dividerTop, rowsW, dp(1f).toInt())
        place(playCard, innerL + dp(4f).toInt(), playTop, rowsW - dp(4f).toInt(), playH)
        departurePanel.elevation = z + dp(16f)  // 펼친 시트는 카드·지도 위로

        routeMap.interactive = mapBig
        fadeTo(mapLegend, mapBig)  // 범례(원활·서행·…)는 지도 위 왼쪽 위 원래 자리
        briefRow.visibility = View.VISIBLE; briefRow.alpha = 1f  // 지도를 펼쳐도 브리핑 줄은 그대로
        fadeTo(map3dButton, mapBig)
        if (!mapBig) setMap3d(false)
        swapButton.contentDescription = if (mapBig) "시뮬레이션 크게 보기" else "지도 크게 보기"
        updateCabinSafeArea()
    }

    /** 확대 3D 지도 켜기/끄기. 지도를 크게 볼 때만. */
    private fun setMap3d(on: Boolean) {
        val next = on && mapBig
        if (next == map3dOn) return
        map3dOn = next
        map3dButton.text = if (next) "2D 지도" else "3D 확대"
        map3dButton.contentDescription = if (next) "2D 지도로 돌아가기" else "지도 확대해서 3D로 보기"
        map3d.animate().cancel()
        if (next) {
            map3d.visibility = View.VISIBLE
            map3d.scaleX = 1.08f; map3d.scaleY = 1.08f
            map3d.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(EASE).start()
            render()
        } else {
            map3d.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(300).setInterpolator(EASE)
                .withEndAction { map3d.visibility = View.GONE }.start()
        }
    }

    private fun setSheetOpen(open: Boolean) {
        if (open == sheetOpen) return
        sheetOpen = open
        TransitionManager.beginDelayedTransition(
            stage,
            android.transition.TransitionSet()
                .addTransition(ChangeBounds())
                .addTransition(Fade())
                .setDuration(380)
                .setInterpolator(EASE),
        )
        sheetBody.visibility = if (open) View.VISIBLE else View.GONE
        sheetArrow.animate().rotation(if (open) 180f else 0f).setDuration(380).setInterpolator(EASE).start()
        findViewById<View>(R.id.sheetHeader).contentDescription = if (open) "출발 시각 접기" else "출발 시각 펼치기"
    }

    /**
     * 출발 전 브리핑: 꼭 해 둘 일만 (없으면 아무것도 안 보인다).
     * 시뮬레이션은 시계 아래 정보 칸 맨 아래, 지도는 범례 판 아래에 같은 모양으로 붙인다.
     */
    private fun renderAdvice(summary: RouteSummary, departure: ZonedDateTime, occupied: Set<com.example.hyundai_sun.vehicle.Seat>) {
        val key = listOf(summary, occupied)
        if (key == adviceKey) return
        adviceKey = key
        val advice = com.example.hyundai_sun.route.TripAdvisor.advise(summary, departure, occupied)
        val tips = advice.tips
        fillTipChips(cabinTips as ViewGroup, tips)
        fillTips(mapTipList, tips, R.dimen.small_text, fixedWidth = false)
        listOf(cabinBrief, mapBrief).forEach {
            it.text = advice.briefing
            it.visibility = if (advice.briefing == null) View.GONE else View.VISIBLE
        }
        val empty = tips.isEmpty() && advice.briefing == null
        mapTips.visibility = View.GONE  // 지도 위에는 범례만 ('출발 전' 단락 없이)
        // 시안: 할 일은 차 아래 브리핑 줄 하나로 (차 위 칩·요약 줄은 쓰지 않는다)
        cabinTips.visibility = View.GONE
        cabinBrief.visibility = View.GONE
        val tip = tips.firstOrNull()
        briefTitle.text = "출발 전 · " + when {
            tip != null -> tip.action
            !summary.hasDaylight -> "해 진 뒤라 햇빛 걱정이 없어요"
            summary.glareS < 60 -> "눈부심 없이 갈 수 있어요"
            else -> "가는 길에 잠깐 눈부실 수 있어요"
        }
        briefSub.text = when {
            tip != null -> listOfNotNull(tip.reason, advice.briefing).distinct().joinToString(" · ")
            !summary.hasDaylight -> "도착할 때까지 해가 뜨지 않아요"
            else -> {
                val right = summary.rightSunS; val left = summary.leftSunS
                val side = maxOf(right, left)
                listOfNotNull(
                    summary.glareS.takeIf { it >= 60 }?.let { "정면 햇빛 ${(it / 60).roundToInt()}분" },
                    side.takeIf { it >= 60 }?.let { "${if (right >= left) "오른쪽" else "왼쪽"} 창으로 ${(it / 60).roundToInt()}분쯤 햇빛이 들어요" },
                ).joinToString(" · ").ifEmpty { "차 안으로 햇빛이 거의 들지 않아요" }
            }
        }
    }

    /** 머리글의 할 일: 아이콘 + 한 줄 글을 흰 알약에 담아 가로로 늘어놓는다(폭이 차면 다음 줄). */
    private fun fillTipChips(container: ViewGroup, tips: List<com.example.hyundai_sun.route.TripTip>) {
        container.removeAllViews()
        val px = resources.getDimension(R.dimen.tip_text)
        tips.forEach { tip ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((px * 0.85f).toInt(), (px * 0.5f).toInt(), (px * 1.05f).toInt(), (px * 0.5f).toInt())
                background = android.graphics.drawable.GradientDrawable().apply { setColor(0xF2FFFFFF.toInt()); cornerRadius = px * 2f }
                elevation = dp(1f)
            }
            val size = (px * 1.3f).toInt()
            chip.addView(android.widget.ImageView(this).apply {
                setImageResource(when (tip.kind) {
                    com.example.hyundai_sun.route.TripTip.Kind.VISOR -> R.drawable.ic_tip_visor
                    com.example.hyundai_sun.route.TripTip.Kind.SUNGLASSES -> R.drawable.ic_tip_sunglasses
                    com.example.hyundai_sun.route.TripTip.Kind.REAR_SEAT -> R.drawable.ic_tip_seat
                })
                imageTintList = android.content.res.ColorStateList.valueOf(color(R.color.ivi_text_primary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(size, size).apply { marginEnd = (px * 0.5f).toInt() })
            chip.addView(TextView(this).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
                setTextColor(color(R.color.ivi_text_primary))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                text = SpannableStringBuilder(tip.action).apply {
                    tip.emphasis.forEach { word ->
                        val at = indexOf(word)
                        if (at >= 0) setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            })
            container.addView(chip)
        }
    }

    /** 할 일 한 줄씩: 검정 선 아이콘 + 할 일. 박스 없음. */
    private fun fillTips(container: LinearLayout, tips: List<com.example.hyundai_sun.route.TripTip>, textSizeRes: Int, fixedWidth: Boolean) {
        container.removeAllViews()
        val px = resources.getDimension(textSizeRes)
        val maxText = resources.getDimensionPixelSize(R.dimen.tip_text_max)
        tips.forEachIndexed { i, tip ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.TOP
                if (i > 0) setPadding(0, (px * 0.7f).toInt(), 0, 0)
            }
            val size = (px * 1.45f).toInt()
            row.addView(
                android.widget.ImageView(this).apply {
                    setImageResource(
                        when (tip.kind) {
                            com.example.hyundai_sun.route.TripTip.Kind.VISOR -> R.drawable.ic_tip_visor
                            com.example.hyundai_sun.route.TripTip.Kind.SUNGLASSES -> R.drawable.ic_tip_sunglasses
                            com.example.hyundai_sun.route.TripTip.Kind.REAR_SEAT -> R.drawable.ic_tip_seat
                        },
                    )
                    imageTintList = android.content.res.ColorStateList.valueOf(color(R.color.ivi_text_primary))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(size, size).apply { marginEnd = (px * 0.6f).toInt() },
            )
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
                TextView(this).apply {
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
                    setTextColor(color(R.color.ivi_text_primary))
                    text = SpannableStringBuilder(tip.action).apply {
                        tip.emphasis.forEach { word ->
                            val at = indexOf(word)
                            if (at >= 0) setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    if (!fixedWidth) maxWidth = maxText
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    // 한국어는 글자 단위로 끊기니 어절 단위로 줄을 바꾼다
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                    if (android.os.Build.VERSION.SDK_INT >= 33) lineBreakWordStyle = android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE
                },
            )
            // 뒷좌석: 좌우 햇빛 드는 비율을 알약 두 개로 (덜 눈부신 쪽은 초록, 반대쪽은 회색)
            val left = tip.rearLeftPercent
            val right = tip.rearRightPercent
            if (left != null && right != null) {
                column.addView(
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(0, (px * 0.4f).toInt(), 0, 0)
                        addView(
                            TextView(this@MainActivity).apply {
                                text = "햇빛"
                                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * 0.8f)
                                setTextColor(color(R.color.ivi_text_tertiary))
                            },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (px * 0.45f).toInt() },
                        )
                        addView(seatPill("왼쪽", left, better = left < right, px))
                        addView(seatPill("오른쪽", right, better = right < left, px))
                    },
                )
            }
            row.addView(
                column,
                if (fixedWidth) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                else LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            container.addView(row)
        }
    }

    /** 뒷좌석 한쪽 햇빛 비율 알약: "왼쪽 48%". 덜 눈부신 쪽은 초록, 반대쪽은 회색. */
    private fun seatPill(side: String, percent: Int, better: Boolean, px: Float) = TextView(this).apply {
        val number = "$percent%"
        text = SpannableStringBuilder("$side ").apply {
            val start = length
            append(number)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * 0.8f)
        setTextColor(color(if (better) R.color.ivi_sun_shade else R.color.ivi_text_secondary))
        background = rounded(color(if (better) R.color.ivi_sun_shade_fill else R.color.ivi_surface), px * 0.7f)
        setPadding((px * 0.6f).toInt(), (px * 0.15f).toInt(), (px * 0.6f).toInt(), (px * 0.15f).toInt())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (px * 0.35f).toInt() }
    }

    private fun place(view: View, left: Int, top: Int, width: Int, height: Int) {
        view.layoutParams = (view.layoutParams as FrameLayout.LayoutParams).apply {
            this.width = width
            this.height = height
            this.leftMargin = left
            this.topMargin = top
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun fadeTo(view: View, visible: Boolean) {
        if (visible) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.visibility = View.VISIBLE
            }
            view.animate().alpha(1f).setDuration(260).setStartDelay(180).start()
        } else {
            view.animate().alpha(0f).setDuration(140).setStartDelay(0).withEndAction { view.visibility = View.INVISIBLE }.start()
        }
    }

    // ---------------------------------------------------------------- 팝업

    private fun showTripPicker(anchor: View) {
        val content = LayoutInflater.from(this).inflate(R.layout.popup_trips, null)
        val list = content.findViewById<LinearLayout>(R.id.tripList)
        val popup = popup(content, anchor.width)
        trips.forEachIndexed { i, t ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt())
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_list_item)
                isSelected = i == tripIndex
                setOnClickListener {
                    popup.dismiss()
                    selectTrip(i)
                }
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_history)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22f).toInt(), dp(22f).toInt()))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply {
                text = "${t.start} → ${t.end}"
                textSize = 16f
                setTextColor(color(R.color.ivi_text_primary))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            })
            texts.addView(TextView(this).apply {
                text = t.routes.joinToString(" · ") { it.name }
                textSize = 13f
                setTextColor(color(R.color.ivi_text_secondary))
            })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12f).toInt() })
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        popup.showAsDropDown(anchor, 0, dp(8f).toInt())
        com.example.hyundai_sun.auto.AppDisplay.Tracker.popupShown(popup, anchor) // 차 화면 터치를 팝업으로
    }

    /** 차대번호가 새로 들어오면 차종을 알아낸다. 알면 그 차로 바꾸고, 모르면 지금 차를 그대로 쓴다. */
    private fun resolveVehicle(vin: String?) {
        if (vin == null || vin == resolvedVin) return
        resolvedVin = vin
        vinModel.resolve(vin) { found ->
            if (found == null || resolvedVin != vin) return@resolve
            vehicleFromVin = true
            if (found != geometry) {
                geometry = found
                render()
            }
        }
    }

    /** 테스트용 차량 제어 메뉴: 앱에서 누르면 차(에뮬레이터)가 바뀌는지 확인한다. */
    private fun showControlTest(anchor: View) {
        val source = vehicleSource
        if (source == null) {
            android.widget.Toast.makeText(this, "차량 제어는 에뮬레이터·실차에서만 돼요", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val content = LayoutInflater.from(this).inflate(R.layout.popup_vehicles, null)
        content.findViewById<TextView>(R.id.vehicleNote).text = "차량 제어 테스트"
        val list = content.findViewById<LinearLayout>(R.id.vehicleList)
        val popup = popup(content, anchor.width)
        PleosVehicleSource.Control.entries.forEach { c ->
            list.addView(TextView(this).apply {
                text = c.label
                textSize = 16f
                setTextColor(color(R.color.ivi_text_primary))
                setPadding(dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt())
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_list_item)
                setOnClickListener {
                    popup.dismiss()
                    source.control(c) { message ->
                        Log.i("ControlTest", message)
                        runOnUiThread { android.widget.Toast.makeText(this@MainActivity, message, android.widget.Toast.LENGTH_LONG).show() }
                    }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        popup.showAsDropDown(anchor, 0, dp(8f).toInt())
        com.example.hyundai_sun.auto.AppDisplay.Tracker.popupShown(popup, anchor) // 차 화면 터치를 팝업으로
    }

    /** 차(그랜저 / 싼타페)와 그 차의 외장색·내장색. 색이 차종을 정한다(Paint.vehicle). */
    private fun showVehiclePicker(anchor: View) {
        val content = LayoutInflater.from(this).inflate(R.layout.popup_vehicles, null)
        val list = content.findViewById<LinearLayout>(R.id.vehicleList)
        val car = paint.vehicle
        content.findViewById<TextView>(R.id.vehicleNote).text = "${car.label} · 외장 / 내장 색상"
        val popup = popup(content, maxOf(anchor.width, dp(340f).toInt()))
        // 맨 위: 차 고르기. 바꾸면 그 차의 기본 색으로
        list.addView(com.example.hyundai_sun.ui.SegmentedTabs(this).apply {
            setItems(com.example.hyundai_sun.model3d.Vehicle.entries.map { it.label })
            select(car.ordinal)
            onSelected = { i ->
                val next = com.example.hyundai_sun.model3d.Vehicle.entries[i]
                if (next != paint.vehicle) {
                    paint = com.example.hyundai_sun.model3d.Paint.defaultFor(next)
                    interior = com.example.hyundai_sun.model3d.Interior.allowed(paint).first()
                    if (next == com.example.hyundai_sun.model3d.Vehicle.SANTA_FE) com.example.hyundai_sun.ui.GrandeurView.useSantaFe(this@MainActivity)
                    getSharedPreferences("grandeur", MODE_PRIVATE).edit()
                        .putString("paint", paint.code).putString("interior", interior.name).apply()
                    popup.dismiss()
                    render()
                    showVehiclePicker(anchor)
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12f).toInt(), dp(8f).toInt(), dp(12f).toInt(), dp(4f).toInt()) })
        val pad = dp(12f).toInt()
        fun header(text: String) = list.addView(TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(color(R.color.ivi_text_tertiary))
            setPadding(pad, pad + dp(6f).toInt(), pad, dp(4f).toInt())
        })
        fun row(label: String, left: Int, right: Int, selected: Boolean, select: () -> Unit) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, pad, pad, pad)
                setBackgroundResource(R.drawable.bg_list_item)
                isSelected = selected
                setOnClickListener {
                    select()
                    interior = com.example.hyundai_sun.model3d.Interior.resolve(paint, interior)
                    getSharedPreferences("grandeur", MODE_PRIVATE).edit()
                        .putString("paint", paint.code).putString("interior", interior.name).apply()
                    popup.dismiss()
                    render()
                }
            }
            row.addView(SwatchView(this, left, right), LinearLayout.LayoutParams(dp(26f).toInt(), dp(26f).toInt()).apply { marginEnd = pad })
            row.addView(TextView(this).apply {
                text = if (selected) "$label  ✓" else label
                textSize = 14f
                setTextColor(color(R.color.ivi_text_primary))
            })
            list.addView(row)
        }
        header("외장 색상")
        com.example.hyundai_sun.model3d.Paint.lineup(car).forEach { p -> row(p.label, p.rgb, p.rgb, p == paint) { paint = p } }
        header(if (paint.blackInk) "내장 색상 · 블랙 잉크는 블랙 모노톤" else "내장 색상")
        com.example.hyundai_sun.model3d.Interior.allowed(paint).forEach { i ->
            row(i.label, i.upper, i.seat, i == interior) { interior = i }
        }
        content.findViewById<View>(R.id.vehicleScroll).layoutParams.height = (resources.displayMetrics.heightPixels * 0.65f).toInt()
        popup.showAsDropDown(anchor, 0, dp(8f).toInt())
        com.example.hyundai_sun.auto.AppDisplay.Tracker.popupShown(popup, anchor) // 차 화면 터치를 팝업으로
    }

    /** 색 견본 원. 왼쪽 반과 오른쪽 반 색이 다르면 투톤. */
    private class SwatchView(context: android.content.Context, private val left: Int, private val right: Int) : View(context) {
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density
            color = 0xFFD0D4D9.toInt()
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = android.graphics.RectF(1f, 1f, width - 1f, height - 1f)
            fill.color = left or 0xFF000000.toInt()
            canvas.drawArc(r, 90f, 180f, true, fill)
            fill.color = right or 0xFF000000.toInt()
            canvas.drawArc(r, 270f, 180f, true, fill)
            canvas.drawOval(r, ring)
        }
    }

    private fun showDatePicker(anchor: View) {
        val content = LayoutInflater.from(this).inflate(R.layout.popup_date, null)
        val monthPicker = content.findViewById<NumberPicker>(R.id.monthPicker)
        val dayPicker = content.findViewById<NumberPicker>(R.id.dayPicker)
        val seasonText = content.findViewById<TextView>(R.id.seasonText)
        val today = LocalDate.now(zone)
        val months = (0 until 12).map { today.withDayOfMonth(1).plusMonths(it.toLong()) }
        listOf(monthPicker, dayPicker).forEach { style(it) }
        monthPicker.minValue = 0
        monthPicker.maxValue = months.lastIndex
        monthPicker.displayedValues = months.map { if (it.year != today.year) "${it.year % 100}년 ${it.monthValue}월" else "${it.monthValue}월" }.toTypedArray()
        monthPicker.wrapSelectorWheel = false
        monthPicker.value = months.indexOfFirst { it.year == date.year && it.monthValue == date.monthValue }.coerceAtLeast(0)

        fun firstDay(month: LocalDate) = if (month.year == today.year && month.monthValue == today.monthValue) today.dayOfMonth else 1
        fun fillDays() {
            val month = months[monthPicker.value]
            val first = firstDay(month)
            val days = (first..month.lengthOfMonth()).map { month.withDayOfMonth(it) }
            dayPicker.displayedValues = null
            dayPicker.minValue = 0
            dayPicker.maxValue = days.lastIndex
            dayPicker.displayedValues = days.map { "${it.dayOfMonth}일 (${it.format(WEEKDAY)})${if (it == today) " 오늘" else ""}" }.toTypedArray()
            dayPicker.wrapSelectorWheel = false
            dayPicker.value = (date.dayOfMonth - first).coerceIn(0, days.lastIndex)
        }
        fun apply() {
            val month = months[monthPicker.value]
            date = month.withDayOfMonth(firstDay(month) + dayPicker.value)
            live = live && date == today
            seasonText.text = season(date)
            chartKey = null
            requestChart()
            render()
        }
        fillDays()
        seasonText.text = season(date)
        monthPicker.setOnValueChangedListener { _, _, _ -> fillDays(); apply() }
        dayPicker.setOnValueChangedListener { _, _, _ -> apply() }
        val popupWidth = dp(340f).toInt()
        val popup = popup(content, popupWidth)
        content.findViewById<View>(R.id.dateDone).apply {
            applyPressEffect()
            setOnClickListener { popup.dismiss() }
        }
        // 출발 시각 패널 위로 띄운다
        content.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val at = IntArray(2).also { anchor.getLocationInWindow(it) }
        popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, at[0] - dp(20f).toInt(), at[1] - content.measuredHeight - dp(16f).toInt())
        com.example.hyundai_sun.auto.AppDisplay.Tracker.popupShown(popup, anchor) // 차 화면 터치를 팝업으로
    }

    private fun style(picker: NumberPicker) {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            picker.textSize = dp(19f)
            picker.selectionDividerHeight = 0
            picker.textColor = color(R.color.ivi_text_primary)
        }
        picker.descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
    }

    /** 내용 레이아웃의 고정 폭은 부모 없이 inflate하면 무시되므로 폭을 직접 준다. */
    private fun popup(content: View, width: Int) = PopupWindow(content, width, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
        elevation = dp(12f)
        setBackgroundDrawable(null)
        enterTransition = Fade().apply { duration = 180 }
        exitTransition = Fade().apply { duration = 120 }
        isOutsideTouchable = true
    }

    // ---------------------------------------------------------------- 교통

    /** 출발 시각 근처(±30분)에 잰 실시간 교통. 과거·미래 출발이나 오래된 값은 쓰지 않는다. */
    private fun trafficFor(route: Route, departure: ZonedDateTime): TrafficProfile? =
        liveTraffic(route, departure) ?: prediction.cached(route, slotStart(departure))

    /** 차량 내비가 잰 실시간 교통. 출발 시각 근처(±30분)일 때만. */
    private fun liveTraffic(route: Route, departure: ZonedDateTime): TrafficProfile? =
        traffic[route.id]?.takeIf { !it.isEmpty && abs(departure.toInstant().toEpochMilli() - it.measuredAtMs) <= TrafficProfile.VALID_MS }

    private fun slotStart(departure: ZonedDateTime) = departure.withMinute(departure.minute / 15 * 15).withSecond(0).withNano(0)

    /** 출발 시각을 끄는 동안 매번 묻지 않도록, 멈추고 잠시 뒤에 TMAP 예상 교통을 묻는다. */
    private val requestPrediction = Runnable {
        val departure = slotStart(date.atStartOfDay(zone).plusMinutes(departureMinute.toLong()))
        trip.routes.filter { liveTraffic(it, departure) == null }.forEach { prediction.request(it, departure) }
    }

    private fun timed(route: Route, profile: TrafficProfile?): Route? {
        profile ?: return null
        timedCache[route.id]?.let { (p, r) -> if (p == profile) return r }
        return profile.applyTo(route).also { timedCache[route.id] = profile to it }
    }

    // ---------------------------------------------------------------- 재생

    private fun setPlaying(on: Boolean) {
        if (on == playing) return
        if (on && progress >= 1.0) progress = 0.0 // 끝까지 갔으면 처음부터
        if (on) live = false // 재생하는 동안 출발 시각이 현재 시각을 따라 밀리지 않게 고정
        playing = on
        stage.keepScreenOn = on
        playButton.setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_play)
        playButton.contentDescription = if (on) "시뮬레이션 일시정지" else "시뮬레이션 재생"
        ticker.removeCallbacks(frame)
        if (on) {
            lastFrameMs = SystemClock.elapsedRealtime()
            ticker.post(frame)
        }
    }

    /** 일출부터 일몰까지 10분 간격의 해 위치. 3D 화면에서 하루 해가 지나가는 길로 그린다. */
    private fun dayPath(times: SunTimes, position: RoutePosition): List<SunPosition> {
        val sunrise = times.sunrise ?: return emptyList()
        val sunset = times.sunset ?: return emptyList()
        return generateSequence(sunrise) { it.plusMinutes(10) }
            .takeWhile { !it.isAfter(sunset) }
            .map { SolarCalculator.position(it.toInstant(), position.latitude, position.longitude) }
            .toList()
    }

    // ---------------------------------------------------------------- 도우미

    private fun duration(seconds: Double): String {
        val m = (seconds / 60).roundToInt()
        return if (m >= 60) "${m / 60}시간 ${m % 60}분" else "${m}분"
    }

    /** 지금 산·건물 그늘이 몇 초 뒤 끝나는지. 앞으로 SHADE_LOOKAHEAD_M 안에 안 끝나면 null. */
    private fun shadeLeftS(drive: Route, position: RoutePosition, departure: ZonedDateTime): Double? {
        var d = position.distanceM + SHADE_STEP_M
        val end = min(drive.lengthM, position.distanceM + SHADE_LOOKAHEAD_M)
        while (d <= end) {
            val p = drive.positionAtDistance(d)
            val s = SolarCalculator.position(departure.plusSeconds(p.elapsedS.toLong()).toInstant(), p.latitude, p.longitude)
            if (p.inTunnel || drive.shadeAt(d, s) == null) return p.elapsedS - position.elapsedS
            d += SHADE_STEP_M
        }
        return null
    }

    private fun seconds(s: Double) = if (s < 90) "${s.roundToInt()}초" else "${(s / 60).roundToInt()}분"
    private fun won(n: Int) = "%,d원".format(n)
    private fun season(d: LocalDate) = when (d.monthValue) { 3, 4, 5 -> "봄"; 6, 7, 8 -> "여름"; 9, 10, 11 -> "가을"; else -> "겨울" }
    private fun color(res: Int) = ContextCompat.getColor(this, res)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun rounded(c: Int, radius: Float) = GradientDrawable().apply { setColor(c); cornerRadius = radius }

    override fun onStart() {
        super.onStart()
        ticker.post(tick)
    }

    override fun onResume() {
        super.onResume()
        routeMap.onResume()
    }

    override fun onPause() {
        routeMap.onPause()
        super.onPause()
    }

    override fun onStop() {
        setPlaying(false)
        ticker.removeCallbacks(tick)
        super.onStop()
    }

    override fun onDestroy() {
        carSpeedSource?.release()
        vehicleSource?.release()
        vinModel.release()
        trafficSource?.release()
        prediction.release()
        server?.stop()
        voice?.release()
        client?.stop()
        worker.shutdownNow()
        summaryWorker.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        // 방향이 겹치지 않게 네 구간: 도심 동쪽, 장거리 서쪽, 장거리 동쪽, 장거리 남쪽
        /** 화면에 보일 여정 (1차: 청담→잠실, 대관령→횡계만). 다른 경로 파일은 그대로 두고 목록에서만 뺀다. */
        val SHOWN_TRIPS = setOf("cheongdam_jamsil", "daegwallyeong_hoenggye", "bokjeong_suji", "gangneung_incheon")
        val TRIP_ORDER = listOf("cheongdam_jamsil", "bokjeong_suji", "daegwallyeong_hoenggye", "gangneung_hoenggye", "yeouido_jamsil", "gangneung_incheon", "seoul_gangneung", "seoul_daejeon")
        const val SPEED_PERMISSION = "android.car.permission.CAR_SPEED"
        const val TRAFFIC_KEY = "traffic." // 릴레이 키: traffic.<경로 id>
        const val TICK_MS = 15_000L
        const val PREDICTION_DELAY_MS = 600L
        /** 화면 높이가 이보다 낮으면(스마트폰 가로) 폰 배치. */
        const val PHONE_MAX_HEIGHT_DP = 500f
        /** 그늘이 끝나는 곳을 찾을 때 간격과 최대 거리(m). */
        const val SHADE_STEP_M = 50.0
        const val SHADE_LOOKAHEAD_M = 15_000.0
        const val FRAME_MS = 33L
        const val PLAYBACK_SECONDS = 40.0 // 경로 길이와 상관없이 처음부터 끝까지 40초
        const val ACCEPTABLE_EXTRA_S = 25 * 60.0 // 가장 빠른 길보다 이만큼 넘게 느리면 추천하지 않는다
        const val MEANINGFUL_GLARE_S = 3 * 60.0
        const val EV_TOLL_DISCOUNT = 0.3 // 2026년 전기·수소차 고속도로 통행료 감면율
        val EASE = PathInterpolator(0.4f, 0f, 0.2f, 1f)
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)
        val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("E", Locale.KOREAN)
    }
}
