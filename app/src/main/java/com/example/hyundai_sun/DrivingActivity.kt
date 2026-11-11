package com.example.hyundai_sun

import android.graphics.Typeface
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

    private lateinit var route: Route
    private lateinit var geometry: VehicleGeometry
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private lateinit var scene: DriveSceneView
    private lateinit var miniMap: RouteMapView
    private lateinit var cabinTop: CabinTopView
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
    private val announcer = DriveAnnouncer()
    private var voice: VoiceGuide? = null
    /** 차에서만: 블라인드·스마트 비전 루프 제어. */
    private var shadeControl: com.example.hyundai_sun.vehicle.ShadeController? = null
    private lateinit var roofPanel: com.example.hyundai_sun.ui.RoofPanelView
    /** 블라인드·비전 루프를 언제 움직일지 (와리가리 방지). */
    private val shadeScheduler = com.example.hyundai_sun.cabin.ShadeScheduler()
    private var shadePlan = com.example.hyundai_sun.cabin.ShadePlan.NONE
    private var lastShadeCheckMs = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private var lastLog = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val speed = speedMps(now)
            distance = SpeedRoutePlayback.advance(distance, route.lengthM, speed, (now - lastFrame) / 1000.0, speed != null)
            lastFrame = now
            render(now, speed)
            updateScrubUi()
            handler.postDelayed(this, FRAME_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_driving)
        val root = findViewById<View>(R.id.driveRoot)
        val pad = resources.getDimensionPixelSize(R.dimen.drive_pad)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad)
            insets
        }

        val id = intent.getStringExtra(EXTRA_ROUTE) ?: DEFAULT_ROUTE
        route = Route.parse(assets.open("routes/$id.json").bufferedReader().use { it.readText() })
        geometry = intent.getStringExtra(EXTRA_VEHICLE)?.let { VehicleGeometries.byName(it) } ?: VehicleGeometries.GRANDEUR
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
        voice = VoiceGuide(this)
        relay = RelayClient(
            onConnectionChanged = { value -> runOnUiThread { relayConnected = value; if (value) relayState = VehicleState() } },
            onValue = { key, value -> runOnUiThread { relayState = relayState.with(key, value) } },
        ).also { it.start() }
        // 차량 API는 차(에뮬레이터)에만 있다. 태블릿은 중계만 쓴다.
        if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE)) {
            carSpeed = CarSpeedSource(this, localStore).also { it.start() }
            shadeControl = runCatching { com.example.hyundai_sun.vehicle.ShadeController(this).also { it.start() } }.getOrNull()
        }

        // 작은 지도의 눈부심 표시: 전체 경로 분석은 무거워서 백그라운드
        val g = geometry
        worker.execute {
            val samples = runCatching { RouteAnalysis.summarize(route, null, g, departure).samples }.getOrDefault(emptyList())
            runOnUiThread { mapSamples = samples }
        }
    }

    private fun bindViews() {
        scene = findViewById(R.id.scene)
        miniMap = findViewById(R.id.miniMap)
        cabinTop = findViewById(R.id.cabinTop)
        scrubBar = findViewById(R.id.scrubBar)
        scrub = findViewById(R.id.scrub)
        scrubText = findViewById(R.id.scrubText)
        setUpScrub()
        roofPanel = findViewById(R.id.roofPanel)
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
        findViewById<View>(R.id.sceneFrame).clipToOutline = true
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
        val live = relayState.occupied.ifEmpty { localStore.state.occupied }
        val seats = if (live.isEmpty()) fallbackOccupied else live.filterValues { it }.keys
        return seats.filter { it in geometry.seats }.toSet() + Seat.DRIVER
    }

    // ------------------------------------------------------------ 화면

    private fun clock(now: Long): ZonedDateTime = startClock.plusNanos((now - startWallMs) * 1_000_000)

    private fun render(now: Long, speed: Float?) {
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
        speedText.text = speed?.let { "${(it * 3.6f).roundToInt().coerceAtLeast(0)}" } ?: "—"
        speedUnit.text = if (speed == null) "속도 대기" else "km/h"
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
        adviceDetail.text = a.detail
        adviceDetail.visibility = if (a.detail.isEmpty()) View.GONE else View.VISIBLE
        val icon = when (a.icon) {
            DriveAdvice.Icon.VISOR -> R.drawable.ic_tip_visor
            DriveAdvice.Icon.SIDE -> R.drawable.ic_drive_side
            DriveAdvice.Icon.SHADE -> R.drawable.ic_drive_shade
            DriveAdvice.Icon.NONE -> null
        }
        adviceIconBox.visibility = if (icon == null) View.GONE else View.VISIBLE
        if (icon != null) {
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
        cabinTop.bind(geometry.seats.toSet(), s.moment.cabin, occupied, sunVisible, shade)
        roofPanel.bind(shade)
        shadeControl?.update(shade)
        whoText.text = who(occupied)
        seatLegend.removeAllViews()
        listOf(Seat.DRIVER to "운전석", Seat.PASSENGER to "동승석").forEach { (seat, name) ->
            val e = s.moment.cabin.seats[seat]?.exposure
            val taken = seat in occupied
            seatLegend.addView(legendRow(name, if (taken) seatState(e, s.moment.cabin.seats[seat]?.window) else "빈 자리",
                if (taken) CabinTopView.seatColor(e) else null))
        }
        shadeLine(shade)?.let { line ->
            seatLegend.addView(text(line, R.dimen.drive_body, R.color.ivi_text_secondary).apply { setPadding(0, dp(12), 0, 0) })
        }
        s.rearPercent?.let { (l, r) ->
            val leftBetter = l <= r
            seatLegend.addView(text("", R.dimen.drive_body, R.color.ivi_text_secondary).apply {
                val side = if (leftBetter) "왼쪽" else "오른쪽"
                val line = "뒷좌석은 ${side}이 덜 눈부셔요"
                text = SpannableString(line).apply {
                    val i = line.indexOf(side)
                    setSpan(ForegroundColorSpan(color(R.color.ivi_sun_shade)), i, i + side.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                setPadding(0, dp(14), 0, dp(8))
            })
            seatLegend.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(pill("왼쪽 $l%", leftBetter))
                addView(pill("오른쪽 $r%", !leftBetter), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            })
        }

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
        restText.text = "남은 거리 ${km(route.lengthM - here.distanceM)}"

        miniMap.bind(listOf(route), 0, mapSamples, !sun.isUp, here.distanceM / route.lengthM, sun.azimuthDeg.takeIf { sun.isUp && !here.inTunnel })
    }

    private fun renderNav() {
        val left = route.lengthM - distance
        val turn = turns.firstOrNull { it.distance > distance + 10 }
        if (left < 5) {
            turnIcon.setImageResource(R.drawable.ic_turn_arrive)
            navDistance.text = "도착"
            navWhere.text = route.endName
            return
        }
        if (turn != null && turn.distance - distance < NAV_TURN_RANGE_M) {
            val sharp = abs(turn.delta) >= 100
            turnIcon.setImageResource(if (turn.delta > 0) R.drawable.ic_turn_right else R.drawable.ic_turn_left)
            navDistance.text = meters(turn.distance - distance)
            navWhere.text = (if (turn.delta > 0) if (sharp) "우회전" else "오른쪽 방향" else if (sharp) "좌회전" else "왼쪽 방향") +
                " · ${route.endName} 방향"
        } else {
            turnIcon.setImageResource(if (left < NAV_TURN_RANGE_M) R.drawable.ic_turn_arrive else R.drawable.ic_turn_straight)
            navDistance.text = meters(turn?.let { it.distance - distance } ?: left)
            navWhere.text = if (turn == null) "${route.endName}까지" else "직진 · ${route.name}"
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
            if (abs(delta) > 40) {
                val last = found.lastOrNull()
                if (last == null || d - last.distance > 150) found += Turn(d, delta)
                else if (abs(delta) > abs(last.delta)) found[found.lastIndex] = Turn(d, delta)
            }
            d += 15
        }
        return found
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
        lastShadeCheckMs = nowMs
        val samples = (forecast ?: return shadePlan).momentsAhead(distanceM, clock, com.example.hyundai_sun.cabin.ShadeScheduler.AHEAD).zip(com.example.hyundai_sun.cabin.ShadeScheduler.AHEAD).map { (m, t) ->
            com.example.hyundai_sun.cabin.ShadeScheduler.Sample(t,
                if (m.position.inTunnel) null else com.example.hyundai_sun.cabin.ShadePlan.of(geometry, m.cabin, occupied, m.sun.elevationDeg, false))
        }
        val before = shadePlan
        shadePlan = shadeScheduler.update(nowMs / 1000.0, samples, sunUp)
        if (shadePlan != before) Log.i("ShadePlan", "blinds=${shadePlan.blinds} roof=${shadePlan.roofOpaque.sorted()} @${"%.0f".format(distanceM)}m")
        return shadePlan
    }

    /**
     * 테스트용 끌기 막대 (디버그 빌드만): 잡고 밀면 경로 위 그 지점으로 옮긴다.
     * 시각도 그 지점에 도착하는 계획 시각으로 맞춰서 해 위치가 실제 주행과 같게 한다. 놓으면 거기서부터 계속 달린다.
     */
    private fun setUpScrub() {
        if (!BuildConfig.DEBUG) return
        scrubBar.visibility = View.VISIBLE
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

    private fun blindName(w: com.example.hyundai_sun.cabin.Window) = when (w) {
        com.example.hyundai_sun.cabin.Window.RIGHT_ROW1 -> "동승석"
        com.example.hyundai_sun.cabin.Window.LEFT_ROW2 -> "뒷좌석 왼쪽"
        com.example.hyundai_sun.cabin.Window.RIGHT_ROW2 -> "뒷좌석 오른쪽"
        else -> w.label
    }

    override fun onDestroy() {
        shadeControl?.release()
        relay?.stop()
        carSpeed?.release()
        voice?.release()
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ROUTE = "route_id"
        const val EXTRA_DEPARTURE = "departure_ms"
        const val EXTRA_START_M = "start_m"
        const val EXTRA_START_CLOCK = "start_clock_ms"
        const val EXTRA_VEHICLE = "vehicle"
        const val EXTRA_OCCUPIED = "occupied"
        private const val DEFAULT_ROUTE = "gangneung_incheon_yeongdong"
        private const val TAG = "DriveScreen"
        private const val FRAME_MS = 50L
        private const val NAV_TURN_RANGE_M = 3000.0
        private val GLARE = 0xFFE8731A.toInt()
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}
