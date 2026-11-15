package com.example.hyundai_sun

import android.animation.ValueAnimator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.parking.AutoPark
import com.example.hyundai_sun.parking.Gear
import com.example.hyundai_sun.parking.ParkPlan
import com.example.hyundai_sun.parking.ParkingAdvisor
import com.example.hyundai_sun.parking.ParkingLot
import com.example.hyundai_sun.parking.Recommendation
import com.example.hyundai_sun.parking.Slot
import com.example.hyundai_sun.parking.SlotKind
import com.example.hyundai_sun.parking.TipKind
import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.ui.ExposureBarView
import com.example.hyundai_sun.ui.ParkSprites
import com.example.hyundai_sun.ui.ParkingLotView
import com.example.hyundai_sun.ui.SegmentedTabs
import com.example.hyundai_sun.ui.SteeringWheelView
import com.example.hyundai_sun.ui.TimeScrubView
import com.example.hyundai_sun.ui.applyPressEffect
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 주차 모드: 야외 주차장 세 곳에서 머무는 동안 햇빛이 덜 드는 빈 칸과 세우는 방향을 추천하고,
 * 고른 칸으로 자동 주차하는 과정을 화면에서 시뮬레이션한다(실제 차량 제어 아님).
 */
class ParkingActivity : AppCompatActivity() {
    // 차 화면처럼 dp 로 아주 큰 화면에서는 태블릿과 같은 비율로 키워 보인다
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(com.example.hyundai_sun.ui.UiScale.wrap(newBase))


    companion object {
        const val EXTRA_PAINT = "paint"
        const val EXTRA_INTERIOR = "interior"
        /** 처음 고를 주차장 번호(ParkingLot.ALL). 촬영용은 강변 공원. */
        const val EXTRA_LOT = "lot"
        /** true 면 화면이 뜨고 잠시 뒤 1순위 자리에 바로 자동 주차(촬영용). */
        const val EXTRA_AUTOPLAY = "autoplay"
        /** 자동 주차 재생 배속(실제 속도 9 km/h 이하 경로를 화면에서 빠르게). */
        private const val PLAYBACK = 2.0
        private val STAYS = listOf(30, 60, 120, 240)
        private val STAY_LABELS = listOf("30분", "1시간", "2시간", "4시간")
        private val ARRIVALS = listOf<LocalTime?>(null, LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(15, 0))
        private val ARRIVAL_LABELS = listOf("지금", "09:00", "12:00", "15:00")
        private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        /** 세 주차장 모두 서울 근처라 시각은 서울 기준. */
        val ZONE: ZoneId = ZoneId.of("Asia/Seoul")

        /** 8방위 이름. */
        fun direction(deg: Double): String = listOf("북", "북동", "동", "남동", "남", "남서", "서", "북서")[((deg + 22.5).mod(360.0) / 45).toInt() % 8]
    }

    private lateinit var lotView: ParkingLotView
    private lateinit var paint: Paint
    private lateinit var interior: Interior

    private var lotIndex = 0
    private var stayIndex = 2
    private var arrivalIndex = 0
    private var scrub = 0f

    private var ranked: List<Recommendation> = emptyList()
    private var selected: Recommendation? = null
    private var plan: ParkPlan? = null
    private var arrival: Instant = Instant.now()
    private var animator: ValueAnimator? = null
    private var generation = 0
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val lot get() = ParkingLot.ALL[lotIndex]
    private val stay get() = STAYS[stayIndex]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 촬영·시연 중 화면이 어두워지거나 꺼지지 않게
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContentView(R.layout.activity_parking)
        val root = findViewById<View>(R.id.parkingRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        paint = Paint.byCode(intent.getStringExtra(EXTRA_PAINT))
        interior = Interior.resolve(paint, Interior.byName(intent.getStringExtra(EXTRA_INTERIOR)))
        lotIndex = intent.getIntExtra(EXTRA_LOT, 0).coerceIn(0, ParkingLot.ALL.size - 1)
        savedInstanceState?.let {
            lotIndex = it.getInt("lot", 0).coerceIn(0, ParkingLot.ALL.size - 1)
            stayIndex = it.getInt("stay", 2).coerceIn(0, STAYS.size - 1)
            arrivalIndex = it.getInt("arrival", 0).coerceIn(0, ARRIVALS.size - 1)
        }

        lotView = findViewById(R.id.lotView)
        lotView.myPaint = paint
        lotView.onSlotTap = ::onSlotTap
        if (paint == Paint.SANTA_FE_CREAMY_WHITE) com.example.hyundai_sun.ui.GrandeurView.useSantaFe(this)
        ParkSprites.prepare(ParkingLot.ALL.flatMap { l -> l.slots.mapNotNull { it.occupant?.paint } } + paint, interior)

        findViewById<View>(R.id.parkBack).apply { applyPressEffect(); setOnClickListener { leave() } }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })

        // 메인 화면 탭처럼: 연회색 알약 안에서 흰 알약이 미끄러진다
        fun SegmentedTabs.mainStyle() {
            pill = true; sliding = true
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFFEEF0F3.toInt()); cornerRadius = dp(40).toFloat() }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        listOf(R.id.lotTabs, R.id.stayTabs, R.id.arriveTabs).forEach { findViewById<SegmentedTabs>(it).mainStyle() }
        findViewById<SegmentedTabs>(R.id.lotTabs).apply {
            setItems(ParkingLot.ALL.map { it.short })
            select(lotIndex)
            onSelected = { i -> select(i); lotIndex = i; refresh() }
        }
        val smallTab = dp(44)
        val smallText = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics)
        findViewById<SegmentedTabs>(R.id.stayTabs).apply {
            setItems(STAY_LABELS, smallTab, smallText)
            select(stayIndex)
            onSelected = { i -> select(i); stayIndex = i; refresh() }
        }
        findViewById<SegmentedTabs>(R.id.arriveTabs).apply {
            setItems(ARRIVAL_LABELS, smallTab, smallText)
            select(arrivalIndex)
            onSelected = { i -> select(i); arrivalIndex = i; refresh() }
        }
        findViewById<TimeScrubView>(R.id.scrub).onScrub = { f -> scrub = f; updateSun() }
        findViewById<View>(R.id.parkButton).apply { applyPressEffect(); setOnClickListener { startParking() } }
        findViewById<View>(R.id.drivePause).apply { applyPressEffect(); setOnClickListener { togglePause() } }
        findViewById<View>(R.id.driveCancel).apply { applyPressEffect(); setOnClickListener { cancelParking() } }
        findViewById<View>(R.id.doneAgain).apply { applyPressEffect(); setOnClickListener { showOverview() } }
        findViewById<View>(R.id.doneClose).apply { applyPressEffect(); setOnClickListener { finish() } }

        buildLegend()
        findViewById<View>(R.id.lotChip).addOnLayoutChangeListener { v, _, _, right, _, _, _, _, _ ->
            lotView.leftInset = if (v.visibility == View.VISIBLE) right.toFloat() else 0f
            lotView.invalidate()
        }
        // 지도 위 떠 있는 UI 만큼 둘러보기 카메라를 비킨다
        val scrubCard = findViewById<View>(R.id.scrubCard)
        scrubCard.addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
            lotView.bottomInset = (lotView.height - top).toFloat().coerceAtLeast(0f)
            lotView.invalidate()
        }
        refresh()
        // 촬영용: 둘러보기를 잠깐 보여 준 뒤 1순위 자리로 자동 주차
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTOPLAY, false)) root.postDelayed({ if (!isFinishing) startParking() }, 2200)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("lot", lotIndex); outState.putInt("stay", stayIndex); outState.putInt("arrival", arrivalIndex)
    }

    override fun onDestroy() {
        animator?.cancel()
        worker.shutdownNow()
        super.onDestroy()
    }

    /** 이름표 아래 범례: 칸 색의 뜻. */
    private fun buildLegend() {
        val legend = findViewById<LinearLayout>(R.id.legend)
        legend.removeAllViews()
        for ((tint, label) in listOf((R.color.ivi_sun to 0.4f) to "햇빛 드는 빈자리", (R.color.ivi_accent to 0.34f) to "추천", (R.color.ivi_lot_ev to 0.3f) to "전기차 충전")) {
            legend.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color(tint.first), (tint.second * 255).toInt()))
                    cornerRadius = dp(3).toFloat()
                }
            }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { if (legend.childCount > 0) marginStart = dp(12) })
            legend.addView(TextView(this).apply {
                text = label
                setTextColor(color(R.color.ivi_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(5) })
        }
    }

    private fun leave() {
        if (lotView.mode == ParkingLotView.Mode.PARKING) cancelParking() else finish()
    }

    // ---------- 추천 계산 (배경 스레드)
    private fun arrivalInstant(): Instant {
        val t = ARRIVALS[arrivalIndex] ?: return Instant.now()
        return ZonedDateTime.now(ZONE).with(t).toInstant()
    }

    private fun refresh() {
        val myGen = ++generation
        arrival = arrivalInstant()
        val lot = lot
        val stay = stay
        val start = arrival
        lotView.lot = lot
        findViewById<TextView>(R.id.lotName).text = lot.name
        findViewById<TextView>(R.id.lotPlace).text = "${lot.place} · 빈자리 ${lot.freeSlots.count { it.kind == SlotKind.NORMAL }}"
        updateSun()
        worker.execute {
            val result = runCatching { ParkingAdvisor.ranked(lot, start, stay) }.getOrDefault(emptyList())
            main.post {
                if (myGen != generation || isFinishing) return@post
                ranked = result
                lotView.litRatio = result.associate { it.slot.id to if (it.exposure.sunUpMinutes > 0) it.exposure.litMinutes / it.exposure.sunUpMinutes else 0.0 }
                lotView.picks = result.take(3)
                select(result.firstOrNull())
            }
        }
    }

    private fun updateSun() {
        val at = arrival.plusSeconds((scrub * stay * 60).toLong())
        val sun = ParkingAdvisor.sun(lot, at)
        lotView.sun = sun
        val local = at.atZone(ZONE)
        findViewById<TextView>(R.id.parkClock).text = CLOCK.format(arrival.atZone(ZONE))
        val times = SolarCalculator.times(local.toLocalDate(), ZONE, lot.latitude, lot.longitude)
        findViewById<TextView>(R.id.parkSun).text = if (sun.isUp) {
            "해 ${direction(sun.azimuthDeg)}쪽 ${sun.elevationDeg.roundToInt()}° · 일몰 ${times.sunset?.let { CLOCK.format(it) } ?: "-"}"
        } else "해가 진 시간이에요 · 입구에서 가까운 자리를 골라요"
        findViewById<TextView>(R.id.scrubTime).text = CLOCK.format(local)
        findViewById<TextView>(R.id.scrubFrom).text = CLOCK.format(arrival.atZone(ZONE)) + "  "
        findViewById<TextView>(R.id.scrubTo).text = "  " + CLOCK.format(arrival.plusSeconds(stay * 60L).atZone(ZONE))
    }

    private fun onSlotTap(slot: Slot) {
        val pick = ranked.firstOrNull { it.slot.id == slot.id }
        when {
            pick != null -> select(pick)
            slot.occupant != null -> Unit
            slot.kind != SlotKind.NORMAL -> Toast.makeText(this, "${slot.kind.label} 칸은 추천하지 않아요", Toast.LENGTH_SHORT).show()
            else -> Toast.makeText(this, "${slot.id} 칸은 자동 주차 경로가 없어요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun select(pick: Recommendation?) {
        selected = pick
        lotView.selected = pick?.slot?.id
        plan = pick?.let { AutoPark.planOrNull(lot, it.slot, it.style) }
        lotView.plan = plan
        findViewById<TimeScrubView>(R.id.scrub).cells = pick?.let { cells(it) } ?: emptyList()
        val button = findViewById<TextView>(R.id.parkButton)
        button.text = pick?.let { "${it.slot.id} · ${it.style.label}로 자동 주차" } ?: "빈자리가 없어요"
        button.isEnabled = plan != null
        button.alpha = if (plan != null) 1f else 0.4f
        renderPicks()
    }

    private fun cells(r: Recommendation): List<Double?> =
        r.exposure.timeline.mapIndexed { i, v ->
            val at = arrival.plusSeconds(((i + 0.5) * r.stayMinutes / r.exposure.timeline.size * 60).toLong())
            if (ParkingAdvisor.sun(lot, at).isUp) v else null
        }

    /** 추천 카드: 위 세 개. 고른 칸이 그 밖이면 맨 위에 따로. */
    private fun renderPicks() {
        val list = findViewById<LinearLayout>(R.id.pickList)
        list.removeAllViews()
        val top = ranked.take(3)
        val sel = selected
        val cards = if (sel != null && top.none { it.slot.id == sel.slot.id }) listOf(sel) + top else top
        if (cards.isEmpty()) {
            list.addView(TextView(this).apply { text = "들어갈 수 있는 빈자리가 없어요"; setTextColor(color(R.color.ivi_text_secondary)) })
            return
        }
        for (r in cards) list.addView(card(r, ranked.indexOf(r) + 1, r.slot.id == sel?.slot?.id))
    }

    private fun card(r: Recommendation, rank: Int, on: Boolean): View {
        val pad = resources.getDimensionPixelSize(R.dimen.parking_card_pad)
        val body = resources.getDimension(R.dimen.body_text)
        val small = resources.getDimension(R.dimen.small_text)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = ContextCompat.getDrawable(context, if (on) R.drawable.bg_card_selected else R.drawable.bg_card)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            applyPressEffect()
            setOnClickListener { select(r) }
            val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(context).apply {
                text = if (rank in 1..3) "$rank" else "·"
                gravity = Gravity.CENTER
                setTextColor(color(if (on) R.color.ivi_background else R.color.ivi_accent))
                background = ContextCompat.getDrawable(context, if (on) R.drawable.bg_rank else R.drawable.bg_rank_idle)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, small)
            }, LinearLayout.LayoutParams(dp(26), dp(26)))
            head.addView(TextView(context).apply {
                text = r.slot.id + if (rank > 3) "  ·  추천 ${rank}위" else ""
                setTextColor(color(R.color.ivi_text_primary))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, body)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
            head.addView(TextView(context).apply {
                text = r.style.label
                setTextColor(color(R.color.ivi_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, small)
            })
            addView(head)
            addView(TextView(context).apply {
                text = r.headline
                setTextColor(color(if (r.exposure.litMinutes < 3) R.color.ivi_sun_shade else R.color.ivi_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, body)
                setPadding(0, dp(8), 0, 0)
            })
            addView(TextView(context).apply {
                text = r.styleReason + "\n" + r.detail
                setTextColor(color(R.color.ivi_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, small)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(3), 0, 0)
            })
            addView(ExposureBarView(context).apply { cells = cells(r) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10) })
        }
    }

    // ---------- 자동 주차
    private fun startParking() {
        val p = plan ?: return
        val pick = selected ?: return
        lotView.mode = ParkingLotView.Mode.PARKING
        lotView.planT = 0.0
        show(drive = true)
        findViewById<TextView>(R.id.driveSlot).text = "${pick.slot.id} · ${pick.style.label}"
        findViewById<TextView>(R.id.driveTitle).text = "자동 주차 중"
        findViewById<TextView>(R.id.drivePause).text = "일시정지"
        buildGears()
        buildPhases(p)
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, p.duration.toFloat()).apply {
            duration = (p.duration * 1000 / PLAYBACK).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { a -> onDriveFrame(p, (a.animatedValue as Float).toDouble()) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) finishParking() }
            })
            start()
        }
    }

    private fun onDriveFrame(p: ParkPlan, t: Double) {
        lotView.planT = t
        val now = p.at(t)
        val phase = p.phaseIndex(t)
        findViewById<TextView>(R.id.phaseChip).text = p.phases[phase].label
        setGear(now.gear)
        findViewById<TextView>(R.id.driveSpeed).text = "${(now.v * 3.6).roundToInt()} km/h"
        findViewById<TextView>(R.id.driveRemain).text = "%.1f m".format(p.remaining(t))
        findViewById<SteeringWheelView>(R.id.driveWheel).wheelDeg = now.steerDeg
        findViewById<TextView>(R.id.driveSteer).text = when {
            abs(now.steerDeg) < 1 -> "직진"
            now.steerDeg > 0 -> "오른쪽"
            else -> "왼쪽"
        }
        findViewById<ProgressBar>(R.id.driveProgress).progress = (t / p.duration * 1000).toInt()
        updatePhases(phase)
    }

    private fun togglePause() {
        val a = animator ?: return
        val label = findViewById<TextView>(R.id.drivePause)
        if (a.isPaused) { a.resume(); label.text = "일시정지"; findViewById<TextView>(R.id.driveTitle).text = "자동 주차 중" }
        else { a.pause(); label.text = "계속"; findViewById<TextView>(R.id.driveTitle).text = "일시정지됨" }
    }

    private fun cancelParking() {
        animator?.cancel()
        animator = null
        showOverview()
    }

    private fun finishParking() {
        val pick = selected ?: return
        lotView.mode = ParkingLotView.Mode.DONE
        show(done = true)
        val leaveAt = arrival.plusSeconds(stay * 60L)
        findViewById<TextView>(R.id.doneSlot).text = "${pick.slot.id} · ${pick.style.label} · ${CLOCK.format(leaveAt.atZone(ZONE))} 출차"
        findViewById<TextView>(R.id.doneHeadline).text = pick.headline
        findViewById<ExposureBarView>(R.id.doneBar).cells = cells(pick)
        findViewById<TextView>(R.id.doneFrom).text = CLOCK.format(arrival.atZone(ZONE))
        findViewById<TextView>(R.id.doneTo).text = CLOCK.format(leaveAt.atZone(ZONE))
        val tips = findViewById<LinearLayout>(R.id.doneTips)
        tips.removeAllViews()
        for ((icon, title, detail) in cabinTips(pick)) tips.addView(tipRow(icon, title, detail))
    }

    private fun cabinTips(r: Recommendation): List<Triple<Int, String, String>> =
        ParkingAdvisor.cabinTips(lot, r, arrival, ZONE).map { tip ->
            val icon = when (tip.kind) {
                TipKind.NONE -> R.drawable.ic_badge_shade
                TipKind.VISOR -> R.drawable.ic_tip_visor
                TipKind.SIDE -> R.drawable.ic_tip_seat
                TipKind.ROOF, TipKind.REAR -> R.drawable.ic_drive_shade
            }
            Triple(icon, tip.title, tip.detail)
        }

    private fun tipRow(icon: Int, title: String, detail: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(7), 0, dp(7))
        addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = title
                setTextColor(color(R.color.ivi_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.body_text) * 0.9f)
            })
            addView(TextView(context).apply {
                text = detail
                setTextColor(color(R.color.ivi_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.small_text))
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
    }

    private fun showOverview() {
        lotView.mode = ParkingLotView.Mode.OVERVIEW
        lotView.planT = 0.0
        show()
    }

    private fun show(drive: Boolean = false, done: Boolean = false) {
        findViewById<View>(R.id.overviewPanel).visibility = if (!drive && !done) View.VISIBLE else View.GONE
        findViewById<View>(R.id.drivePanel).visibility = if (drive) View.VISIBLE else View.GONE
        findViewById<View>(R.id.donePanel).visibility = if (done) View.VISIBLE else View.GONE
        findViewById<View>(R.id.scrubCard).visibility = if (!drive && !done) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.phaseChip).visibility = if (drive) View.VISIBLE else View.GONE
        findViewById<View>(R.id.lotChip).visibility = if (!drive) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.parkTitle).text = when { drive -> "자동 주차"; done -> "주차 모드"; else -> "주차 모드" }
        // 주차 중에는 둘러보기 카메라 여백이 필요 없다
        lotView.bottomInset = if (!drive && !done) lotView.height - findViewById<View>(R.id.scrubCard).top.toFloat() else 0f
        lotView.topInset = if (drive) dp(70).toFloat() else 0f
    }

    // ---------- 기어·단계
    private fun buildGears() {
        val row = findViewById<LinearLayout>(R.id.gearRow)
        row.removeAllViews()
        for (g in listOf(Gear.P, Gear.R, Gear.N, Gear.D)) {
            row.addView(TextView(this).apply {
                tag = g
                text = g.label
                gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.parking_gear_text))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        setGear(Gear.D, force = true)
    }

    private var shownGear: Gear? = null

    private fun setGear(g: Gear, force: Boolean = false) {
        if (g == shownGear && !force) return
        shownGear = g
        val row = findViewById<LinearLayout>(R.id.gearRow)
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i) as TextView
            val on = v.tag == g
            v.background = if (on) ContextCompat.getDrawable(this, R.drawable.bg_gear_active) else null
            v.setTextColor(color(if (on) R.color.ivi_background else R.color.ivi_text_tertiary))
        }
    }

    private fun buildPhases(p: ParkPlan) {
        val list = findViewById<LinearLayout>(R.id.phaseList)
        list.removeAllViews()
        for (phase in p.phases) {
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                addView(View(context), LinearLayout.LayoutParams(dp(12), dp(12)))
                addView(TextView(context).apply {
                    text = phase.label
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.body_text) * 0.9f)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
            })
        }
        shownPhase = -1
        updatePhases(0)
    }

    private var shownPhase = -1

    private fun updatePhases(current: Int) {
        if (current == shownPhase) return
        shownPhase = current
        val list = findViewById<LinearLayout>(R.id.phaseList)
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i) as LinearLayout
            val dot = row.getChildAt(0)
            val label = row.getChildAt(1) as TextView
            val state = when { i < current -> 0; i == current -> 1; else -> 2 }
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                when (state) {
                    0 -> setColor(color(R.color.ivi_sun_shade))
                    1 -> setColor(color(R.color.ivi_accent))
                    else -> { setColor(0); setStroke(dp(2), color(R.color.ivi_text_tertiary)) }
                }
            }
            label.setTextColor(color(when (state) { 1 -> R.color.ivi_text_primary; 0 -> R.color.ivi_text_secondary; else -> R.color.ivi_text_tertiary }))
            label.typeface = android.graphics.Typeface.create(if (state == 1) "sans-serif-medium" else "sans-serif", android.graphics.Typeface.NORMAL)
        }
    }

    private fun color(res: Int) = ContextCompat.getColor(this, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
}
