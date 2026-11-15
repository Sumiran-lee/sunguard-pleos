package com.example.hyundai_sun

import android.graphics.Typeface
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.cabin.SunCareAdvisor
import com.example.hyundai_sun.route.VisualPlayback
import com.example.hyundai_sun.ui.GrandeurView
import com.example.hyundai_sun.ui.GrandeurTopView
import com.example.hyundai_sun.ui.VehicleModeView
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.cabin.VehicleGeometry
import com.example.hyundai_sun.route.DriveAdvice
import com.example.hyundai_sun.route.DriveAnnouncer
import com.example.hyundai_sun.vehicle.VoiceGuide
import com.example.hyundai_sun.route.DriveForecast
import com.example.hyundai_sun.route.DriveKind
import com.example.hyundai_sun.route.DriveSnapshot
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.RouteAnalysis
import com.example.hyundai_sun.route.RouteSample
import com.example.hyundai_sun.route.SpeedRoutePlayback
import com.example.hyundai_sun.ui.AheadBarView
import com.example.hyundai_sun.ui.CabinTopView
import com.example.hyundai_sun.ui.DriveSceneView
import com.example.hyundai_sun.ui.RouteMapView
import com.example.hyundai_sun.vehicle.CarSpeedSource
import com.example.hyundai_sun.vehicle.DataSource
import com.example.hyundai_sun.vehicle.Seat
import com.example.hyundai_sun.vehicle.VehicleState
import com.example.hyundai_sun.vehicle.VehicleStore
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 주행 화면. 차량 속도로 경로 위를 달리며, 시뮬레이션과 같은 계산으로
 * 지금 할 일 · 차 안 햇빛 · 앞으로 20분을 보여 준다.
 * 위치는 GPS가 아니라 수신 속도를 경로 위에서 적분한 값이다.
 */
class DrivingActivity : AppCompatActivity() {
    // 차 화면처럼 dp 로 아주 큰 화면에서는 태블릿과 같은 비율로 키워 보인다
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(com.example.hyundai_sun.ui.UiScale.wrap(newBase))


    private lateinit var route: Route
    /** 도로 옆 실제 시설(OSM): 가로등·출구·다리. 자료가 없는 경로면 null. */
    private var roadside: com.example.hyundai_sun.ui.world.RoadsideData? = null
    /** 강·호수(OSM). 자료가 없는 경로면 null. */
    private var water: com.example.hyundai_sun.ui.world.WaterData? = null
    private lateinit var geometry: VehicleGeometry
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private lateinit var scene: DriveSceneView
    private lateinit var miniMap: RouteMapView
    private lateinit var cabinTop: GrandeurTopView
    private lateinit var navigationCar: GrandeurView
    private var paint = Paint.DEFAULT
    private var interior = Interior.DEFAULT
    private var visualMode: VehicleModeView? = null
    private var visualPaused = false
    private var resumeDistance = 0.0
    private var resumeClockMs = 0L
    private var captureAtMs = 0L
    private var visualClockMs = 0L
    private lateinit var aheadBar: AheadBarView
    private lateinit var turnIcon: ImageView
    private lateinit var navDistance: TextView
    private lateinit var navWhere: TextView
    private lateinit var sunIcon: ImageView
    private lateinit var sunText: TextView
    private lateinit var speedText: TextView
    private lateinit var speedUnit: TextView
    private lateinit var clockText: TextView
    private lateinit var adviceTitle: TextView
    private lateinit var adviceDetail: TextView
    private lateinit var adviceIconBox: FrameLayout
    /** 차 안 햇빛: 메인 화면 탑승자 창과 같은 실내 3D 보기 (해 방향 표시). */
    private lateinit var cabinInset: com.example.hyundai_sun.ui.GrandeurCabinView
    private lateinit var adviceIcon: ImageView
    private lateinit var whoText: TextView
    private lateinit var seatLegend: LinearLayout
    private lateinit var aheadTicks: LinearLayout
    private lateinit var aheadEvents: LinearLayout
    private lateinit var etaText: TextView
    private lateinit var restText: TextView

    // 위치와 시각
    private var distance = 0.0
    private lateinit var departureTime: ZonedDateTime
    /** 위 끌기 막대를 잡고 있는 동안은 막대를 코드로 움직이지 않는다. */
    private var scrubbing = false
    private lateinit var scrubBar: View
    private lateinit var scrub: android.widget.SeekBar
    private lateinit var scrubText: TextView
    private var lastScrubUiMs = 0L
    private lateinit var startClock: ZonedDateTime
    private var startWallMs = 0L
    private var lastFrame = 0L

    // 차량 값: 태블릿은 에뮬레이터 중계, 차(에뮬레이터)에서는 차량 API 속도
    private var relayState = VehicleState()
    private var relayConnected = false
    private var relay: RelayClient? = null
    private val localStore = VehicleStore(DataSource.VEHICLE, VehicleState())
    private var carSpeed: CarSpeedSource? = null
    private var fallbackOccupied: Set<Seat> = emptySet()

    private lateinit var turns: List<Turn>
    private data class Turn(val distance: Double, val delta: Double)

    private var forecast: DriveForecast? = null
    private var forecastSeats: Set<Seat>? = null
    private var snapshot: DriveSnapshot? = null
    private var snapshotAtMs = 0L
    private var snapshotAtM = -1.0
    private var mapSamples: List<RouteSample> = emptyList()
    private lateinit var routeRail: com.example.hyundai_sun.ui.RouteRailView
    /** 마지막 속도 (m/s): 앞으로 햇빛 구간(초)을 경로 위치로 바꿀 때. */
    private var lastSpeedMps: Double? = null
    private val announcer = DriveAnnouncer()
    private var voice: VoiceGuide? = null
    /** 차에서만: 블라인드·스마트 비전 루프 제어. */
    private var shadeControl: com.example.hyundai_sun.vehicle.ShadeController? = null
    /** 어두워지면 차 전조등·미등을 켠다 (차 SDK, 태블릿에서는 없음). */
    private var lightControl: com.example.hyundai_sun.vehicle.LightController? = null
    private lateinit var roofPanel: com.example.hyundai_sun.ui.RoofPanelView
    /** 블라인드·비전 루프를 언제 움직일지 (와리가리 방지). */
    private val shadeScheduler = com.example.hyundai_sun.cabin.ShadeScheduler()
    private var shadePlan = com.example.hyundai_sun.cabin.ShadePlan.NONE
    private var lastShadeCheckMs = 0L
    private var debugOccupied: Set<Seat>? = null
    private var shadeHoldUntilMs = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private var lastLog = 0L
    /** DEBUG 빌드 전용: 차 속도 신호가 없는 태블릿에서 고정 속도로 달려 본다 (--ef debug_speed_kmh 150). */
    private var debugSpeedMps: Float? = null
    private var cueWasActive = false

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            // 고정 속도(debug_speed_kmh)는 차량 시각 모드에서도 그대로 (일시정지만 따른다)
            val speed = debugSpeedMps?.takeIf { visualMode == null }
                ?: VisualPlayback.speed(visualMode != null, visualPaused, if (visualMode != null) debugSpeedMps ?: VisualPlayback.plannedSpeed(route, distance) else 0f, speedMps(now))
            if (visualMode != null && !visualPaused && distance < route.lengthM) visualClockMs += (now-lastFrame).coerceIn(0L,500L)
            distance = SpeedRoutePlayback.advance(distance, route.lengthM, speed, (now - lastFrame) / 1000.0, speed != null)
            lastFrame = now
            render(now, speed)
            updateScrubUi()
            handler.postDelayed(this, FRAME_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.hyundai_sun.sun.DemoSun.load(this)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_driving)
        val root = findViewById<View>(R.id.driveRoot)
        val pad = resources.getDimensionPixelSize(R.dimen.drive_pad)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // 왼쪽 3D 화면은 가장자리까지 꽉 채우고(상태 표시줄 밑까지), 오른쪽 열만 여백을 둔다
            v.setPadding(bars.left, 0, bars.right, bars.bottom)  // 아래 작업 표시줄 위까지
            findViewById<View>(R.id.rightColumn).setPadding(0, bars.top + pad, pad, pad)
            (findViewById<View>(R.id.navChip).layoutParams as android.view.ViewGroup.MarginLayoutParams).topMargin =
                bars.top + resources.getDimensionPixelSize(R.dimen.drive_chip_margin)
            findViewById<View>(R.id.navChip).requestLayout()
            insets
        }

        val id = intent.getStringExtra(EXTRA_ROUTE) ?: DEFAULT_ROUTE
        route = Route.parse(assets.open("routes/$id.json").bufferedReader().use { it.readText() })
        roadside = com.example.hyundai_sun.ui.world.RoadsideData.load(assets, id)
        water = com.example.hyundai_sun.ui.world.WaterData.load(assets, id)
        geometry = VehicleGeometries.GRANDEUR // 사용자 차량 고정
        paint = Paint.byCode(intent.getStringExtra(EXTRA_PAINT))
        interior = Interior.resolve(paint, Interior.byName(intent.getStringExtra(EXTRA_INTERIOR)))
        if (BuildConfig.DEBUG) com.example.hyundai_sun.ui.world.WorldBuilder.mountainStyle = intent.getIntExtra("debug_mountain_style", 0)
        // (고정 속도 시험 기능은 껐다: 속도는 차(SDK)에서만)
        if (BuildConfig.DEBUG) debugOccupied = intent.getStringArrayExtra("debug_occupied")
            ?.mapNotNull { n -> Seat.entries.firstOrNull { it.name == n } }?.toSet()
        fallbackOccupied = intent.getStringArrayExtra(EXTRA_OCCUPIED).orEmpty()
            .mapNotNull { n -> Seat.entries.firstOrNull { it.name == n } }.toSet()
        val departure = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_DEPARTURE, System.currentTimeMillis())).atZone(zone)
        departureTime = departure
        distance = savedInstanceState?.getDouble("distance") ?: intent.getDoubleExtra(EXTRA_START_M, 0.0).coerceIn(0.0, route.lengthM)
        startClock = savedInstanceState?.getLong("clockMs")?.let { Instant.ofEpochMilli(it).atZone(zone) }
            ?: intent.getLongExtra(EXTRA_START_CLOCK, 0L).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone) }
            ?: departure.plusSeconds(route.positionAtDistance(distance).elapsedS.toLong())
        startWallMs = SystemClock.elapsedRealtime()
        turns = findTurns()

        bindViews()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (visualMode != null) closeVisualMode() else finish() }
        })
        if (savedInstanceState?.getBoolean("visualMode") == true) {
            openVisualMode()
            resumeDistance = savedInstanceState.getDouble("resumeDistance")
            resumeClockMs = savedInstanceState.getLong("resumeClockMs")
            visualClockMs = savedInstanceState.getLong("clockMs")
            visualPaused = savedInstanceState.getBoolean("visualPaused")
            visualMode?.camera = Camera.entries.firstOrNull { it.name == savedInstanceState.getString("visualCamera") } ?: Camera.CHASE
            visualMode?.protection = savedInstanceState.getBoolean("visualProtection")
            visualMode?.orbit = savedInstanceState.getFloat("visualYaw")
            visualMode?.cameraPitch = savedInstanceState.getFloat("visualPitch")
            visualMode?.zoom = savedInstanceState.getFloat("visualZoom", 1f).coerceIn(0.70f, 1.90f)
            visualMode?.ambient = savedInstanceState.getInt("visualAmbient", com.example.hyundai_sun.model3d.AMBIENT_SUN)
            visualMode?.autoRoof = savedInstanceState.getBoolean("visualAutoRoof", true)
            if (savedInstanceState.getBoolean("visualManual")) {
                visualMode?.manualShades = com.example.hyundai_sun.cabin.SunShades(
                    clearRoof = savedInstanceState.getStringArray("visualRoof").orEmpty().mapNotNull { n -> com.example.hyundai_sun.cabin.RoofZone.entries.firstOrNull { it.name == n } }.toSet(),
                    closedCurtains = savedInstanceState.getStringArray("visualBlinds").orEmpty().mapNotNull { n -> com.example.hyundai_sun.cabin.Curtain.entries.firstOrNull { it.name == n } }.toSet())
            }
        } else if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_VISUAL, false)) {
            openVisualMode()
            // 디버그: 시작 시점(CHASE 외부, DRIVER 운전석, LOUNGE 실내, CABIN 전체)
            if (BuildConfig.DEBUG) intent.getStringExtra("debug_camera")?.let { n -> Camera.entries.firstOrNull { it.name == n } }?.let { visualMode?.camera = it }
            if (BuildConfig.DEBUG && intent.getBooleanExtra("debug_paused", false)) visualPaused = true
        }
        // 디버그: 차광을 몇 초 뒤부터 시작 (시연 영상에서 루프·블라인드가 바뀌는 순간을 보여 주려고)
        if (BuildConfig.DEBUG) {
            shadeHoldUntilMs = SystemClock.elapsedRealtime() + intent.getIntExtra("debug_shade_delay_s", 0) * 1000L
            // 디버그: debug_shade_hold 로 시작하면 아래 방송을 받을 때까지 차광을 미룬다 (녹화 시작 뒤 원하는 순간에 바뀌게)
            //   adb shell am broadcast --user current -a com.example.hyundai_sun.DEBUG_SHADE_GO
            if (intent.getBooleanExtra("debug_shade_hold", false)) {
                shadeHoldUntilMs = Long.MAX_VALUE
                androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context, i: android.content.Intent) { shadeHoldUntilMs = 0L }
                }, android.content.IntentFilter("com.example.hyundai_sun.DEBUG_SHADE_GO"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            }
        }
        voice = VoiceGuide(this)
        relay = RelayClient(
            onConnectionChanged = { value -> runOnUiThread { relayConnected = value; if (value) relayState = VehicleState() } },
            onValue = { key, value -> runOnUiThread { relayState = relayState.with(key, value) } },
        ).also { it.start() }
        // 차량 API는 차(에뮬레이터)에만 있다. 태블릿은 중계만 쓴다.
        if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE)) {
            carSpeed = CarSpeedSource(this, localStore).also { it.start() }
            shadeControl = runCatching { com.example.hyundai_sun.vehicle.ShadeController(this).also { it.start() } }.getOrNull()
            lightControl = runCatching { com.example.hyundai_sun.vehicle.LightController(this).also { it.start() } }.getOrNull()
        }

        // 작은 지도의 눈부심 표시: 전체 경로 분석은 무거워서 백그라운드
        val g = geometry
        worker.execute {
            val samples = runCatching { RouteAnalysis.summarize(route, null, g, departure).samples }.getOrDefault(emptyList())
            runOnUiThread { if (!isDestroyed) mapSamples = samples }
        }
    }

    private fun bindViews() {
        scene = findViewById(R.id.scene)
        scene.worldTunnels = roadside?.map?.mountain == true || route.id.startsWith("demo_")  // 시연 경로도 실제 3D 산 터널
        navigationCar = findViewById(R.id.navigationCar)
        navigationCar.backdrop = 0 // 주행 장면 위에 차만 얹는다
        navigationCar.renderScale = 0.6f  // 큰 화면 3D 를 조금 작게 그려 GPU 부담을 줄인다 (끊김)
        navigationCar.smoothMotion = true
        navigationCar.lens = false // 주행 장면이 해를 따로 그린다: 차 그림 위에 두 번째 해를 얹지 않는다
        navigationCar.onRenderError = { scene.showVehicle = true; scene.overlayOnly = false; scene.invalidate() }
        // 3D 세계가 그려지면 2D 길은 숨기고 안내 표지만 겹친다. 세계가 없으면(터널·준비 전·실패) 예전 2D 화면 그대로.
        scene.showVehicle = true
        navigationCar.onWorldShown = { shown -> scene.overlayOnly = shown; scene.showVehicle = !shown }
        // 내비 지도가 있는 경로는 3D 만 쓴다 (2D 옛 화면이 세계를 다시 만드는 순간마다 잠깐 덮였다)
        if (roadside?.map != null) scene.visibility = View.GONE
        miniMap = findViewById(R.id.miniMap)
        cabinTop = findViewById(R.id.cabinTop)
        cabinTop.appearance(paint, interior)
        cabinInset = com.example.hyundai_sun.ui.GrandeurCabinView(this).apply {
            useAsInset(); showSeatChips = false; sunEdge = true; zoomInterior(1.45f)
            visibility = View.GONE
            appearance(paint, interior)
        }
        findViewById<FrameLayout>(R.id.cabinInsetHolder).addView(cabinInset, FrameLayout.LayoutParams(-1, -1))
        com.example.hyundai_sun.ui.CarSprite.prepare(paint, interior)
        findViewById<View>(R.id.visualModeButton).setOnClickListener { openVisualMode() }
        scrubBar = findViewById(R.id.scrubBar)
        routeRail = findViewById(R.id.routeRail)
        // 세로 막대를 위아래로 끌면 경로 위 그 지점으로 옮긴다 (예전 위치 끌기 막대처럼)
        routeRail.onSeek = { f, dragging ->
            scrubbing = dragging
            jumpTo(route.lengthM * f)
        }
        scrub = findViewById(R.id.scrub)
        scrubText = findViewById(R.id.scrubText)
        setUpScrub()
        // 디자인 시안·촬영용: 화면 위 안내(내비 카드·속도·버튼·세로 막대)를 모두 숨긴 3D 장면만
        if (intent.getBooleanExtra(EXTRA_CLEAN_UI, false)) {
            for (id in intArrayOf(R.id.navChip, R.id.speedChip, R.id.routeRail, R.id.topScrim)) findViewById<View>(id).visibility = View.GONE
        }
        // 디자인 시안용: 오른쪽 열을 숨겨 3D 화면을 가로 전체로
        if (intent.getBooleanExtra(EXTRA_NO_PANEL, false)) findViewById<View>(R.id.rightColumn).visibility = View.GONE
        roofPanel = findViewById(R.id.roofPanel)
        roofPanel.aspect = 0.5f
        findViewById<com.example.hyundai_sun.ui.GrandeurTopView>(R.id.cabinTop).renderer.apply { backdrop = 0xFFFFFFFF.toInt(); sunDisc = false; lens = false }  // 흰 카드 바탕, 3D 쪽 해 빛무리 없이
        aheadBar = findViewById(R.id.aheadBar)
        turnIcon = findViewById(R.id.turnIcon)
        navDistance = findViewById(R.id.navDistance)
        navWhere = findViewById(R.id.navWhere)
        sunIcon = findViewById(R.id.sunIcon)
        sunText = findViewById(R.id.sunText)
        speedText = findViewById(R.id.speedText)
        speedUnit = findViewById(R.id.speedUnit)
        clockText = findViewById(R.id.clockText)
        adviceTitle = findViewById(R.id.adviceTitle)
        adviceDetail = findViewById(R.id.adviceDetail)
        adviceIconBox = findViewById(R.id.adviceIconBox)
        adviceIcon = findViewById(R.id.adviceIcon)
        whoText = findViewById(R.id.whoText)
        seatLegend = findViewById(R.id.seatLegend)
        aheadTicks = findViewById(R.id.aheadTicks)
        aheadEvents = findViewById(R.id.aheadEvents)
        etaText = findViewById(R.id.etaText)
        restText = findViewById(R.id.restText)
        findViewById<View>(R.id.sceneFrame).clipToOutline = false
        findViewById<View>(R.id.miniMapFrame).clipToOutline = true
        miniMap.navigationMode = true
        findViewById<View>(R.id.endButton).setOnClickListener {
            // 주행 화면만 따로 열었을 때(뒤에 첫 화면이 없을 때)도 끝내면 경로 고르는 첫 화면으로 간다
            if (isTaskRoot) startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
        repeat(5) {
            aheadTicks.addView(text("", R.dimen.drive_small, R.color.ivi_text_tertiary).apply {
                gravity = when (it) { 0 -> Gravity.START; 4 -> Gravity.END; else -> Gravity.CENTER }
                fontFeatureSettings = "tnum"
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    // ------------------------------------------------------------ 차량 값

    private fun speedMps(now: Long): Float? {
        fun fresh(s: VehicleState) = s.speedMps?.takeIf { now - s.speedReceivedAtMs in 0..SpeedRoutePlayback.FRESHNESS_MS }
        return (if (relayConnected) fresh(relayState) else null) ?: fresh(localStore.state)
    }

    private fun occupiedSeats(): Set<Seat> {
        // 디버그: adb로 정한 탑승 좌석(debug_occupied)이 있으면 차 좌석 센서보다 먼저 쓴다 (에뮬레이터는 아무도 안 앉은 것으로 나온다)
        if (debugOccupied != null) return debugOccupied!!.filter { it in geometry.seats }.toSet() + Seat.DRIVER
        val live = relayState.occupied.ifEmpty { localStore.state.occupied }
        val seats = if (live.isEmpty()) fallbackOccupied else live.filterValues { it }.keys
        return seats.filter { it in geometry.seats }.toSet() + Seat.DRIVER
    }

    // ------------------------------------------------------------ 화면

    private fun clock(now: Long): ZonedDateTime = if (visualMode != null) Instant.ofEpochMilli(visualClockMs).atZone(zone) else startClock.plusNanos((now - startWallMs) * 1_000_000)

    private fun render(now: Long, speed: Float?) {
        lastSpeedMps = speed?.toDouble()
        val clock = clock(now)
        val occupied = occupiedSeats()
        if (forecast == null || occupied != forecastSeats) {
            forecast = DriveForecast(route, geometry, occupied)
            forecastSeats = occupied
            snapshot = null
        }
        // 무거운 앞날 계산은 1초마다 또는 25m 움직였을 때
        if (snapshot == null || now - snapshotAtMs >= 1000 || abs(distance - snapshotAtM) >= 25) {
            snapshot = forecast!!.at(distance, clock, speed?.toDouble())
            snapshotAtMs = now
            snapshotAtM = distance
            announcer.update(snapshot!!, distance, speed?.toDouble(), now / 1000.0)?.let { say(it) }
            renderPanels(snapshot!!, clock, occupied)
        }
        val s = snapshot!!
        val here = route.positionAtDistance(distance)
        val sun = s.moment.sun
        val relative = CabinSunModel.relativeBearing(sun.azimuthDeg, here.headingDeg)
        val tag = when {
            s.tunnelExitM != null -> s.tunnelExitM to "출구 ${meters(s.tunnelExitM - distance)}"
            s.glareStartM != null -> s.glareStartM to "여기부터 정면 눈부심"
            else -> null
        }
        scene.bind(DriveSceneView.Frame(
            route = route,
            distanceM = distance,
            sunRelativeDeg = relative.takeIf { sun.isUp },
            sunElevationDeg = sun.elevationDeg,
            sunHidden = s.kind == DriveKind.SHADE,
            kind = s.kind,
            road = s.road,
            tagM = tag?.first,
            tagText = tag?.second,
            tunnelExitM = s.tunnelExitM,
            exitGlare = s.exitGlare,
        ))
        val visible = sun.isUp && !here.inTunnel && s.kind != DriveKind.SHADE
        val vehicleScene = VehicleScene(paint = paint, interior = interior, camera = Camera.NAVIGATION,
            distanceM = distance, sunRelativeDeg = relative, sunElevationDeg = sun.elevationDeg, sunVisible = visible,
            plan = SunCareAdvisor.plan(geometry, sun, here.headingDeg, occupied, visible), cabin = s.moment.cabin, occupied = occupied)
        val predictionSpeed = if (visualMode != null && visualPaused) debugSpeedMps ?: VisualPlayback.plannedSpeed(route, distance) else speed
        val cueShades = visualMode?.manualShades ?: if (visualMode?.protection == true) vehicleScene.plan.shades else com.example.hyundai_sun.cabin.SunShades.NONE
        val cue = forecast!!.ambientCue(distance, clock, predictionSpeed, cueShades)
        lightControl?.ambient(cue)  // 실제 차 앰비언트 라이트도 같은 방향으로 (Pleos Vehicle SDK)
        // 3D 차의 루프·블라인드는 실제 차량에 보낸 차광 일정(ShadeScheduler → ShadeController)과 같게 그린다
        val visualScene = vehicleScene.copy(ambientCue = cue, inTunnel = here.inTunnel,
            tunnelExitDistanceM = route.tunnels.filter { distance in it }.maxOfOrNull { it.endInclusive - distance } ?: 120.0,
            shadeOverride = com.example.hyundai_sun.ui.GrandeurTopView.toShades(shadePlan))
        visualMode?.drivingStatus = shadeLine(shadePlan) ?: "비전 루프 투명 · 블라인드 내림"
        // 어두워지면(해 고도 2° 아래·터널) 차 전조등을 켜고, 3D 화면도 차가 알려 준 실제 상태로 그린다
        lightControl?.update(sun.elevationDeg < 2.0 || here.inTunnel)
        navigationCar.headlightsFromCar = lightControl?.lowBeamOn
        visualMode?.renderer?.headlightsFromCar = lightControl?.lowBeamOn
        navigationCar.bind(visualScene.copy(road = true))
        // 3D 시각 모드가 떠 있으면 그쪽 렌더러만 세계를 만든다 (같은 덩어리를 두 번 만들지 않게)
        // 차량 내부 보기 중에도 내비 3D 를 그린다: 차 안 가운데 화면에 지금 내비 화면이 그대로 비친다
        navigationCar.world(route, roadside, distance, water)
        cabinTop.bindScene(visualScene.copy(shadeOverride = visualMode?.override(visualScene), previewProtection = visualMode?.protection == true, ambient = visualMode?.ambient ?: com.example.hyundai_sun.model3d.AMBIENT_WHITE))
        // 앰비언트 예고는 글로 알리지 않는다(조명 자체로 보여 준다)
        if (cue == null && cueWasActive) renderPanels(s, clock, occupied)
        cueWasActive = cue != null
        visualMode?.bind(visualScene, speed, visualPaused, clock.format(TIME), distance >= route.lengthM)
        visualMode?.navInfo(turnIcon.drawable, navDistance.text, findViewById<TextView>(R.id.navUnit).text, navWhere.text, findViewById<TextView>(R.id.navEta).text)
        // 창밖으로 보이는 도로 옆 실제 건물 (2D 주행 화면과 같은 자료)
        visualMode?.renderer?.buildings(route.buildings, distance)
        visualMode?.renderer?.world(route, roadside, distance, water)
        // 차량 내부 보기 중에는 뒤의 내비를 천천히 그리고, 차 안 화면 캡처도 1초에 한 번만 (메인 스레드가 멈칫해 끊겨 보였다)
        navigationCar.minFrameMs = if (visualMode != null) 120L else 0L
        if (visualMode != null && now - captureAtMs >= 1000) {
            captureAtMs = now
            captureDashboard()
            // 싼타페는 12.3인치 8:3 계기판(넓은 그림), 그랜저는 9.9인치 슬림 화면
            val santaFe = visualMode?.renderer?.vehicle == com.example.hyundai_sun.model3d.Vehicle.SANTA_FE
            visualMode?.renderer?.cluster(
                if (santaFe) com.example.hyundai_sun.ui.DashArt.wideCluster(((speed ?: 0f) * 3.6f).roundToInt().coerceAtLeast(0), clock.format(TIME),
                    cue?.let { "${kotlin.math.ceil(it.secondsToLight).toInt().coerceIn(1, 10)}초 후 ${it.directionLabel} 햇빛" } ?: s.advice.title,
                    cue != null || s.kind == DriveKind.FRONT || s.kind == DriveKind.AHEAD)
                else drawCluster(speed, clock, s, cue))
        }
        speedText.text = speed?.let { "${(it * 3.6f).roundToInt().coerceAtLeast(0)}" } ?: "—"
        speedUnit.text = "km/h"
        renderNav()

        if (BuildConfig.DEBUG && now - lastLog >= 1000) {
            lastLog = now
            Log.i(TAG, "route=${route.id} distanceM=${distance.roundToInt()} speedKph=${speed?.times(3.6f)} kind=${s.kind} clock=${clock.format(TIME)}")
        }
    }

    /** 태블릿이 차(에뮬레이터)에 붙어 있으면 차 스피커(Pleos TTS)로, 아니면 이 기기에서 읽는다. */
    private fun say(text: String) {
        val sent = relayConnected && relay?.send(RELAY_SPEAK_KEY, text) == true
        if (sent) Log.i(TAG, "speak via car: $text") else voice?.speak(text)
    }

    private fun renderPanels(s: DriveSnapshot, clock: ZonedDateTime, occupied: Set<Seat>) {
        val here = s.moment.position
        clockText.text = clock.format(TIME)

        // 지금
        val a = s.advice
        adviceTitle.text = SpannableString(a.title).apply {
            a.highlight?.let { h ->
                val i = a.title.indexOf(h)
                if (i >= 0) setSpan(ForegroundColorSpan(GLARE), i, i + h.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val sunCare = SunCareAdvisor.plan(geometry, s.moment.sun, here.headingDeg, occupied,
            s.moment.sun.isUp && !here.inTunnel && s.kind != DriveKind.SHADE)
        val careText = sunCare.actions.filter { it.kind != com.example.hyundai_sun.cabin.SunCareAction.Kind.CLEAR }
            .take(2).joinToString(" · ") { it.text }
        // 한 줄만 (같은 말이 두 줄로 겹쳐 보였다): 안내 문장, 없으면 차가 하는 일
        adviceDetail.text = a.detail.ifBlank { careText }
        adviceDetail.visibility = if (adviceDetail.text.isEmpty()) View.INVISIBLE else View.VISIBLE  // 자리는 남긴다 (차 그림 크기 고정)
        val icon = when (a.icon) {
            DriveAdvice.Icon.VISOR -> R.drawable.ic_tip_visor
            DriveAdvice.Icon.SIDE -> R.drawable.ic_drive_side
            DriveAdvice.Icon.SHADE -> R.drawable.ic_drive_shade
            DriveAdvice.Icon.NONE -> null
        }
        adviceIconBox.visibility = View.GONE  // 아이콘은 쓰지 않는다
        if (icon != null && adviceIconBox.visibility == View.VISIBLE) {
            val warm = a.icon != DriveAdvice.Icon.SHADE
            adviceIconBox.setBackgroundResource(if (warm) R.drawable.bg_icon_warm else R.drawable.bg_icon_calm)
            adviceIcon.setImageResource(icon)
            ImageViewCompat.setImageTintList(adviceIcon, android.content.res.ColorStateList.valueOf(if (warm) GLARE else color(R.color.ivi_text_secondary)))
        }

        // 해 칩
        val sun = s.moment.sun
        val (sunLabel, sunTint) = when {
            here.inTunnel -> "${DriveForecast.insideName(s.cover)} · 출구 ${meters((s.tunnelExitM ?: here.distanceM) - here.distanceM)}" to color(R.color.ivi_text_primary)
            !sun.isUp -> "해 진 뒤" to color(R.color.ivi_text_tertiary)
            s.kind == DriveKind.SHADE -> (if (s.shade == Route.Shade.BUILDING) "건물에 가려짐" else "산에 가려짐") to color(R.color.ivi_text_secondary)
            else -> "해 ${direction(s.moment.cabin.relativeBearingDeg)} · 고도 ${sun.elevationDeg.roundToInt()}°" to
                (if (s.kind == DriveKind.FRONT) GLARE else CabinTopView.SUN)
        }
        sunText.text = sunLabel
        ImageViewCompat.setImageTintList(sunIcon, android.content.res.ColorStateList.valueOf(sunTint))

        // 차 안 햇빛
        val sunVisible = sun.isUp && !here.inTunnel && s.kind != DriveKind.SHADE
        val shade = updateShade(here.distanceM, clock, occupied, sun.isUp)
        // 3D 위 시점에도 차광 일정(올린 블라인드·불투명 루프 칸)을 그대로 보여 준다
        cabinTop.bind(geometry.seats.toSet(), s.moment.cabin, occupied, sunVisible, sun.elevationDeg, shade)
        // 위에서 본 차 둘레의 해: 실제 방향 (해가 차에 들 때만)
        findViewById<com.example.hyundai_sun.ui.SunAroundView>(R.id.sunAround).bind(
            s.moment.cabin.relativeBearingDeg.takeIf { sunVisible }, s.kind == DriveKind.FRONT)
        roofPanel.bind(shade)
        shadeControl?.update(shade)
        whoText.text = who(occupied)
        seatLegend.removeAllViews()
        // 차 안 햇빛 옆 상태: 점 + 좌석 + 상태 (탄 좌석만), 아래 비전 루프
        listOf(Seat.DRIVER to "운전석", Seat.PASSENGER to "동승석").filter { it.first in occupied }.forEach { (seat, name) ->
            val e = s.moment.cabin.seats[seat]?.exposure
            seatLegend.addView(legendRow(name, seatState(e, s.moment.cabin.seats[seat]?.window), CabinTopView.seatColor(e)))
        }
        // 비전 루프 상태는 루프 그림 아래 글("모두 투명" 등)과 겹쳐서 여기에는 쓰지 않는다

        // 앞으로 20분
        aheadBar.bind(s.spans)
        listOf(0, 5, 10, 15, 20).forEachIndexed { i, min ->
            (aheadTicks.getChildAt(i) as TextView).text = if (min == 0) "지금" else DriveForecast.time(clock, min * 60.0)
        }
        aheadEvents.removeAllViews()
        s.events.forEach { e ->
            aheadEvents.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
                addView(text(e.time, R.dimen.drive_body, R.color.ivi_text_secondary).apply { fontFeatureSettings = "tnum" },
                    LinearLayout.LayoutParams(dp(48), -2))
                addView(dot(AheadBarView.color(e.kind)), LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) })
                addView(text(e.text, R.dimen.drive_body, R.color.ivi_text_primary))
            })
        }

        // 도착
        val leftS = route.durationS - here.elapsedS
        etaText.text = if (here.distanceM >= route.lengthM - 1) "도착" else "${clock.plusSeconds(leftS.toLong()).format(TIME)} 도착"
        findViewById<TextView>(R.id.navEta).text = etaText.text
        restText.text = "남은 거리 ${km(route.lengthM - here.distanceM)}"

        miniMap.bind(listOf(route), 0, mapSamples, !sun.isUp, here.distanceM / route.lengthM, sun.azimuthDeg.takeIf { sun.isUp && !here.inTunnel })
        // 오른쪽 세로 막대: 앞으로 20분 햇빛 구간(초)을 지금 속도(없으면 계획 평균 속도)로 경로 위치로 옮긴다
        run {
            val v = lastSpeedMps?.takeIf { it > 1.0 } ?: (route.lengthM / route.durationS.coerceAtLeast(1.0))
            val len = route.lengthM
            val sunKinds = setOf(DriveKind.FRONT, DriveKind.AHEAD, DriveKind.LEFT, DriveKind.RIGHT)
            val suns = s.spans.filter { it.kind in sunKinds }
                .map { com.example.hyundai_sun.ui.RouteRailView.Sun((here.distanceM + it.startS * v) / len, (here.distanceM + it.endS * v) / len, it.kind) }
            val next = s.spans.firstOrNull { it.kind in sunKinds }
            val label = next?.let { "${com.example.hyundai_sun.ui.RouteRailView.whenText(it.startS)} · ${com.example.hyundai_sun.ui.RouteRailView.sideText(it.kind)}" }
            routeRail.bind(mapSamples, here.distanceM / len, suns, null, next?.kind)  // 글 없이 색 띠만 (사용자 요청)
        }
    }

    private fun renderNav() {
        val left = route.lengthM - distance
        val turn = turns.firstOrNull { it.distance > distance + 10 }
        if (left < 5) {
            turnIcon.setImageResource(R.drawable.ic_nav_arrive)
            showDistance("도착")
            navWhere.text = "· ${route.endName}"
            return
        }
        if (turn != null && turn.distance - distance < NAV_TURN_RANGE_M) {
            val sharp = abs(turn.delta) >= 100
            turnIcon.setImageResource(if (turn.delta > 0) R.drawable.ic_nav_right else R.drawable.ic_nav_left)
            showDistance(meters(turn.distance - distance))
            navWhere.text = "· ${route.endName}"
        } else {
            turnIcon.setImageResource(if (left < 300.0) R.drawable.ic_nav_arrive else R.drawable.ic_nav_straight)
            showDistance(meters(turn?.let { it.distance - distance } ?: left))
            navWhere.text = "· ${route.endName}"
        }
    }

    /** 경로 모양에서 회전 지점 찾기 (70m 사이 방향이 40° 넘게 바뀌는 곳). 내비 SDK 안내로 바꿀 자리. */
    private fun findTurns(): List<Turn> {
        val found = mutableListOf<Turn>()
        var d = 50.0
        while (d < route.lengthM - 50) {
            val before = route.positionAtDistance(d - 35).headingDeg
            val after = route.positionAtDistance(d + 35).headingDeg
            val delta = (after - before + 540.0).mod(360.0) - 180
            if (abs(delta) > 40 && isJunction(d)) {
                val last = found.lastOrNull()
                if (last == null || d - last.distance > 150) found += Turn(d, delta)
                else if (abs(delta) > abs(last.delta)) found[found.lastIndex] = Turn(d, delta)
            }
            d += 15
        }
        return found
    }

    /**
     * 실제 갈림길인지: 지도(navmap)에 이 근처에서 경로를 벗어나 갈라지는 다른 도로가 있어야 한다.
     * 고갯길 커브는 같은 길이라 회전 안내를 하지 않는다 (경로 모양만 보면 커브마다 좌회전·우회전이 나왔다). 지도가 없으면 모양만 본다.
     */
    private fun isJunction(d: Double): Boolean {
        val map = roadside?.map ?: return true
        return map.roads.any { r ->
            val k = r.kind
            if (k == com.example.hyundai_sun.ui.world.NavMap.Kind.RAIL || k == com.example.hyundai_sun.ui.world.NavMap.Kind.CYCLE) return@any false
            // 위나 아래로 지나가기만 하는 길(고속도로 본선·고가·다리)은 갈림길이 아니다
            if (k == com.example.hyundai_sun.ui.world.NavMap.Kind.MAJOR || r.bridge || r.layer != 0 || maxOf(r.z0, r.z1) > 3.0) return@any false
            if (r.aMax < d - 120 || r.aMin > d + 120) return@any false
            var touches = false; var leaves = false
            for (k in 0 until r.pts.size - 1 step 2) {
                val a = r.pts[k]; val l = abs(r.pts[k + 1])
                if (abs(a - d) < 40 && l < 20) touches = true
                if (abs(a - d) < 120 && l > 35) leaves = true
            }
            touches && leaves
        }
    }

    // ------------------------------------------------------------ 도움

    private fun seatState(e: SunExposure?, window: com.example.hyundai_sun.cabin.Window?) = when (e) {
        SunExposure.GLARE -> "정면 눈부심"
        SunExposure.DIRECT -> when {
            window == null -> "햇빛"
            window.isLeftSide || window.isRightSide -> "옆창 햇빛"
            window == com.example.hyundai_sun.cabin.Window.WINDSHIELD -> "앞유리 햇빛"
            window == com.example.hyundai_sun.cabin.Window.ROOF -> "지붕 유리 햇빛"
            else -> "뒷유리 햇빛"
        }
        SunExposure.COVERED -> "터널"
        SunExposure.NO_SUN -> "해 없음"
        else -> "그늘"
    }

    private fun who(occupied: Set<Seat>): String {
        val rear = occupied.count { it != Seat.DRIVER && it != Seat.PASSENGER }
        return buildList {
            add("운전석")
            if (Seat.PASSENGER in occupied) add("동승석")
            if (rear > 0) add("뒷좌석 ${rear}명")
        }.joinToString(" · ") + " 탑승"
    }

    private fun direction(rel: Double): String {
        val a = abs(rel)
        val side = if (rel >= 0) "오른쪽" else "왼쪽"
        return when {
            a < 20 -> "정면"
            a < 70 -> "$side 앞"
            a < 110 -> side
            a < 160 -> "$side 뒤"
            else -> "뒤"
        }
    }

    /** "4.2 km" → 숫자는 크게, 단위는 작게 나눠 보인다. */
    private fun showDistance(t: String) {
        val i = t.lastIndexOf(' ')
        navDistance.text = if (i > 0) t.substring(0, i) else t
        findViewById<TextView>(R.id.navUnit).text = if (i > 0) t.substring(i + 1) else ""
    }

    private fun meters(m: Double): String = when {
        m >= 10_000 -> "${(m / 1000).roundToInt()} km"
        m >= 1000 -> "%.1f km".format(m / 1000)
        else -> "${(m / 10).roundToInt() * 10} m"
    }

    private fun km(m: Double): String = when {
        m >= 10_000 -> "${(m / 1000).roundToInt()} km"
        m >= 1000 -> "%.1f km".format(m / 1000)
        else -> "${m.roundToInt().coerceAtLeast(0)} m"
    }

    private fun legendRow(name: String, state: String, swatch: Int?) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(5), 0, dp(5))
        addView(if (swatch != null) dot(swatch) else View(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setStroke(dp(1), 0xFFC3CAD4.toInt()); setColor(0xFFFFFFFF.toInt()) }
        }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })
        addView(text(name, R.dimen.drive_body, R.color.ivi_text_secondary), LinearLayout.LayoutParams(dp(56), -2))
        addView(text(state, R.dimen.drive_body, R.color.ivi_text_primary).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
    }

    private fun pill(label: String, good: Boolean) = text(label, R.dimen.drive_small, if (good) R.color.ivi_sun_shade else R.color.ivi_text_secondary).apply {
        setBackgroundResource(if (good) R.drawable.bg_pill_good else R.drawable.bg_pill)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }

    private fun dot(c: Int) = View(this).apply { background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(c) } }

    private fun text(value: String, sizeRes: Int, colorRes: Int) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(sizeRes))
        setTextColor(color(colorRes))
    }

    private fun color(res: Int) = ContextCompat.getColor(this, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun openVisualMode() {
        if (visualMode != null) return
        resumeDistance = distance
        resumeClockMs = clock(SystemClock.elapsedRealtime()).toInstant().toEpochMilli()
        visualClockMs = resumeClockMs
        visualPaused = false
        visualMode = VehicleModeView(this, ::closeVisualMode) { visualPaused = !visualPaused }.also { view ->
            view.renderer.renderScale = 0.65f  // 실내 3D 도 조금 작게 그려 끊김을 줄인다
            val pad = dp(12)
            ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                v.setPadding(bars.left, 0, bars.right, bars.bottom)  // 3D 는 좌우·위 끝까지 (아래 작업 표시줄은 피한다)
                (v as VehicleModeView).setTopInset(bars.top)
                insets
            }
            findViewById<FrameLayout>(android.R.id.content).addView(view, FrameLayout.LayoutParams(-1,-1))
            ViewCompat.requestApplyInsets(view)
        }
        lastFrame = SystemClock.elapsedRealtime()
        captureAtMs = 0L
        snapshot = null
    }

    private fun closeVisualMode() {
        val view = visualMode ?: return
        (view.parent as ViewGroup).removeView(view)
        visualMode = null
        navigationCar.minFrameMs = 0L
        distance = resumeDistance
        startClock = Instant.ofEpochMilli(resumeClockMs).atZone(zone)
        startWallMs = SystemClock.elapsedRealtime()
        lastFrame = startWallMs
        snapshot = null
    }

    /** 9.9인치 클러스터 그림: 기어, 속도, 시각, 지금 햇빛 안내 한 줄. 검은 바탕에 흰 글자. */
    private fun drawCluster(speed: Float?, clock: ZonedDateTime, s: DriveSnapshot, cue: com.example.hyundai_sun.cabin.AmbientCue?): Bitmap {
        val bitmap = Bitmap.createBitmap(640, 128, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF07090C.toInt())
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        p.color = 0xFFFFFFFF.toInt()
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.textSize = 66f
        canvas.drawText("${((speed ?: 0f) * 3.6f).roundToInt().coerceAtLeast(0)}", 200f, 80f, p)
        p.textSize = 18f
        p.color = 0xFF8C939C.toInt()
        canvas.drawText("km/h", 200f, 108f, p)
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        p.textSize = 30f
        p.color = 0xFFFFFFFF.toInt()
        canvas.drawText("D", 56f, 76f, p)
        p.textAlign = android.graphics.Paint.Align.RIGHT
        p.textSize = 22f
        canvas.drawText(clock.format(TIME), 616f, 46f, p)
        val glare = s.kind == DriveKind.FRONT || s.kind == DriveKind.AHEAD
        p.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        p.textSize = 19f
        p.color = if (glare) 0xFFF0A53C.toInt() else 0xFFB8BEC6.toInt()
        val title = (cue?.let { "${kotlin.math.ceil(it.secondsToLight).toInt().coerceIn(1, 10)}초 후 ${it.directionLabel} 햇빛" } ?: s.advice.title).let { if (it.length > 18) it.take(17) + "…" else it }
        canvas.drawText(title, 616f, 92f, p)
        return bitmap
    }

    /** Only the app's own driving subtree is captured, never the overlay or another app. */
    private fun captureDashboard() {
        val target = visualMode?.renderer ?: return
        val root = findViewById<View>(R.id.driveRoot)
        if (root.width <= 0 || root.height <= 0) return
        val width = 720
        val height = (root.height.toFloat()/root.width*width).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(width.toFloat()/root.width,height.toFloat()/root.height)
        root.draw(canvas)
        val origin = IntArray(2); root.getLocationInWindow(origin)
        // TextureView is not included by View.draw(Canvas); composite each GL child explicitly.
        for (texture in listOf(navigationCar,cabinTop.renderer)) {
            if (!texture.isAvailable || texture.width <= 0 || texture.height <= 0) continue
            val image = texture.getBitmap(texture.width.coerceAtMost(384),texture.height.coerceAtMost(384)) ?: continue
            val at = IntArray(2); texture.getLocationInWindow(at)
            val left=at[0]-origin[0]; val top=at[1]-origin[1]
            canvas.drawBitmap(image,null,Rect(left,top,left+texture.width,top+texture.height),null)
            image.recycle()
        }
        // 싼타페 내비 화면은 8:3: 늘이지 않고 꽉 차게 잘라 넣는다
        target.dashboard(if (target.vehicle == com.example.hyundai_sun.model3d.Vehicle.SANTA_FE) com.example.hyundai_sun.ui.DashArt.fitWide(bitmap) else bitmap)
    }

    // ------------------------------------------------------------ 생명주기

    override fun onResume() {
        super.onResume()
        miniMap.onResume()
        lastFrame = SystemClock.elapsedRealtime()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        miniMap.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("visualMode",visualMode != null)
        outState.putBoolean("visualPaused",visualPaused)
        outState.putDouble("resumeDistance",resumeDistance)
        outState.putLong("resumeClockMs",resumeClockMs)
        outState.putString("visualCamera",visualMode?.camera?.name)
        outState.putBoolean("visualProtection",visualMode?.protection == true)
        outState.putFloat("visualYaw", visualMode?.orbit ?: 0f)
        outState.putFloat("visualPitch", visualMode?.cameraPitch ?: 0f)
        outState.putFloat("visualZoom", visualMode?.zoom ?: 1f)
        outState.putInt("visualAmbient", visualMode?.ambient ?: com.example.hyundai_sun.model3d.AMBIENT_SUN)
        outState.putBoolean("visualManual", visualMode?.manualShades != null)
        outState.putBoolean("visualAutoRoof", visualMode?.autoRoof != false)
        outState.putStringArray("visualRoof", visualMode?.manualShades?.clearRoof?.map { it.name }?.toTypedArray())
        outState.putStringArray("visualBlinds", visualMode?.manualShades?.closedCurtains?.map { it.name }?.toTypedArray())
        outState.putDouble("distance", distance)
        outState.putLong("clockMs", clock(SystemClock.elapsedRealtime()).toInstant().toEpochMilli())
        super.onSaveInstanceState(outState)
    }

    /**
     * 1초에 한 번, 앞으로 3분 예측(10초 간격)을 보고 블라인드·비전 루프 상태를 정한다.
     * 순간 그늘이나 건물 사이 짧은 햇빛에는 움직이지 않는다 (ShadeScheduler).
     */
    private fun updateShade(distanceM: Double, clock: ZonedDateTime, occupied: Set<Seat>, sunUp: Boolean): com.example.hyundai_sun.cabin.ShadePlan {
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastShadeCheckMs < 1000) return shadePlan
        if (nowMs < shadeHoldUntilMs) return shadePlan
        lastShadeCheckMs = nowMs
        val samples = (forecast ?: return shadePlan).momentsAhead(distanceM, clock, com.example.hyundai_sun.cabin.ShadeScheduler.AHEAD).zip(com.example.hyundai_sun.cabin.ShadeScheduler.AHEAD).map { (m, t) ->
            com.example.hyundai_sun.cabin.ShadeScheduler.Sample(t,
                if (m.position.inTunnel) null else com.example.hyundai_sun.cabin.ShadePlan.of(geometry, m.cabin, occupied, m.sun.elevationDeg, false))
        }
        val before = shadePlan
        shadePlan = shadeScheduler.update(nowMs / 1000.0, samples, sunUp)
        if (shadePlan != before) Log.i("ShadePlan", "blinds=${shadePlan.blinds} roof=${shadePlan.roofOpaque.sorted()} @${"%.0f".format(distanceM)}m")
        shadeSpeech(before, shadePlan)?.let { say(it) }
        return shadePlan
    }

    /**
     * 테스트용 끌기 막대 (디버그 빌드만): 잡고 밀면 경로 위 그 지점으로 옮긴다.
     * 시각도 그 지점에 도착하는 계획 시각으로 맞춰서 해 위치가 실제 주행과 같게 한다. 놓으면 거기서부터 계속 달린다.
     */
    private fun setUpScrub() {
        if (!BuildConfig.DEBUG) return
        scrubBar.visibility = if (SHOW_SCRUB) View.VISIBLE else View.GONE  // 상단 시뮬레이션 막대: 지금은 숨김
        scrub.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                jumpTo(route.lengthM * progress / bar.max)
            }
            override fun onStartTrackingTouch(bar: android.widget.SeekBar) { scrubbing = true }
            override fun onStopTrackingTouch(bar: android.widget.SeekBar) { scrubbing = false }
        })
    }

    private fun jumpTo(d: Double) {
        distance = d.coerceIn(0.0, route.lengthM)
        startClock = departureTime.plusSeconds(route.positionAtDistance(distance).elapsedS.toLong())
        startWallMs = SystemClock.elapsedRealtime()
        lastFrame = startWallMs
        snapshot = null
        updateScrubUi(force = true)
    }

    private fun updateScrubUi(force: Boolean = false) {
        if (!BuildConfig.DEBUG) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastScrubUiMs < 250) return
        lastScrubUiMs = now
        if (!scrubbing) scrub.progress = (distance / route.lengthM * scrub.max).toInt()
        scrubText.text = "%.1f / %.1f km · %s".format(distance / 1000, route.lengthM / 1000, clock(now).toLocalTime().withNano(0).withSecond(0))
    }

    /** 카드 아래 한 줄: 무엇을 가렸는지. */
    private fun shadeLine(p: com.example.hyundai_sun.cabin.ShadePlan): String? {
        if (p.isEmpty) return null
        val parts = mutableListOf<String>()
        if (p.blinds.isNotEmpty()) parts += p.blinds.sortedBy { it.ordinal }.joinToString(", ") { blindName(it) } + " 블라인드 올림"
        if (p.roofOpaque.isNotEmpty()) parts += "비전 루프 ${p.roofOpaque.size}칸 가림"
        return parts.joinToString(" · ")
    }

    /**
     * 차광이 바뀔 때 한 마디. 블라인드가 움직이거나, 비전 루프를 처음 가리거나 다 걷을 때만 말한다
     * (루프 칸이 하나씩 늘고 줄 때마다 말하면 시끄럽다).
     */
    private fun shadeSpeech(old: com.example.hyundai_sun.cabin.ShadePlan, new: com.example.hyundai_sun.cabin.ShadePlan): String? {
        val parts = mutableListOf<String>()
        val up = new.blinds - old.blinds
        val down = old.blinds - new.blinds
        if (up.isNotEmpty()) parts += up.sortedBy { it.ordinal }.joinToString(", ") { blindName(it) } + " 블라인드를 올릴게요"
        if (down.isNotEmpty()) parts += down.sortedBy { it.ordinal }.joinToString(", ") { blindName(it) } + " 블라인드를 내릴게요"
        if (old.roofOpaque.isEmpty() && new.roofOpaque.isNotEmpty()) parts += "비전 루프 ${new.roofOpaque.size}칸을 불투명하게 바꿀게요"
        if (old.roofOpaque.isNotEmpty() && new.roofOpaque.isEmpty()) parts += "비전 루프를 다시 투명하게 할게요"
        if (parts.isEmpty()) return null
        val why = if (up.isNotEmpty() || (old.roofOpaque.isEmpty() && new.roofOpaque.isNotEmpty())) "햇빛이 들어와서 " else ""
        return why + parts.joinToString(". ") + "."
    }

    private fun blindName(w: com.example.hyundai_sun.cabin.Window) = when (w) {
        com.example.hyundai_sun.cabin.Window.RIGHT_ROW1 -> "동승석"
        com.example.hyundai_sun.cabin.Window.LEFT_ROW2 -> "뒷좌석 왼쪽"
        com.example.hyundai_sun.cabin.Window.RIGHT_ROW2 -> "뒷좌석 오른쪽"
        else -> w.label
    }

    override fun onDestroy() {
        shadeControl?.release()
        lightControl?.release()
        relay?.stop()
        carSpeed?.release()
        voice?.release()
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        /** true 면 주행 화면을 열자마자 차량 시각 모드로 들어간다. */
        const val EXTRA_VISUAL = "visual_mode"
        const val EXTRA_PAINT = "paint"
        const val EXTRA_INTERIOR = "interior"
        const val EXTRA_ROUTE = "route_id"
        const val EXTRA_DEPARTURE = "departure_ms"
        const val EXTRA_START_M = "start_m"
        const val EXTRA_CLEAN_UI = "clean_ui"
        const val EXTRA_NO_PANEL = "no_panel"
        const val EXTRA_START_CLOCK = "start_clock_ms"
        const val EXTRA_VEHICLE = "vehicle"
        const val EXTRA_OCCUPIED = "occupied"
        private const val DEFAULT_ROUTE = "gangneung_incheon_yeongdong"
        private const val TAG = "DriveScreen"
        private const val FRAME_MS = 50L
        private const val NAV_TURN_RANGE_M = 3000.0
        /** 테스트용 상단 위치 끌기 막대를 보일지 (지금은 숨김). */
        private const val SHOW_SCRUB = false
        private val GLARE = 0xFFE8731A.toInt()
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}
