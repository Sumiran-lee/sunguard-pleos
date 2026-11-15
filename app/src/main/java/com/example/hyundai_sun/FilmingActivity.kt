package com.example.hyundai_sun

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint as GPaint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.hyundai_sun.cabin.AmbientCue
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.CityScene
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.model3d.Vehicle
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.ui.IconButton
import com.example.hyundai_sun.ui.VehicleModeView
import com.example.hyundai_sun.ui.applyPressEffect
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 촬영용: 실제 싼타페(크리미 화이트 펄)에서 화면 공유로 찍을 세 장면을 대본대로 튼다. 실제 차량 제어·실제 경로가 아니다.
 *  1. 터널 출구: 터널 안에서 앰비언트가 자동으로 켜지고(햇빛 방향 색), 출구 10초 전 위쪽 알림 "운전석 선바이저를 내리세요".
 *     선바이저는 화면에서 내리지 않는다(운전자가 직접).
 *  2. 도심 주행: 도로 양옆 건물과 짙은 그림자. 아침·낮·석양(해 높이·방향·색이 다르다). 차가 그림자를 지나면 차도 어두워진다.
 *  3. 자동 주차: 주차 모드(강변 공원)를 싼타페로 열고 추천 자리에 바로 자동 주차.
 * 3D 화면은 차량 시각 모드(VehicleModeView)를 그대로 쓴다: 시점 탭·끌기·확대가 같다.
 */
class FilmingActivity : AppCompatActivity() {
    // 차 화면처럼 dp 로 아주 큰 화면에서는 태블릿과 같은 비율로 키워 보인다
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(com.example.hyundai_sun.ui.UiScale.wrap(newBase))


    enum class DayTime(val label: String, val clock: String, val elevation: Double, val relative: Double, val backdrop: Int) {
        MORNING("아침", "07:40", 12.0, 72.0, 0xFFEEE7DF.toInt()),
        NOON("낮", "12:30", 55.0, -40.0, 0xFFE9EEF4.toInt()),
        SUNSET("석양", "17:35", 5.0, -105.0, 0xFFF2DCC6.toInt()),
    }

    private sealed class Script {
        object Tunnel : Script()
        class City(val time: DayTime) : Script()
    }

    private lateinit var root: FrameLayout
    private var player: VehicleModeView? = null
    private var popup: SunPopup? = null
    private var script: Script? = null
    private var t = 0.0
    private var paused = false
    private var lastFrame = 0L
    private var carLight = 1f
    private var lightCheckAt = -1.0
    private var lookAhead: String? = null

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val dt = if (lastFrame == 0L) 0.0 else ((now - lastFrame) / 1e9).coerceIn(0.0, 0.1)
            lastFrame = now
            if (!paused) t += dt
            render()
            if (player != null) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 촬영·시연 중 화면이 어두워지거나 꺼지지 않게
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        com.example.hyundai_sun.ui.GrandeurView.useSantaFe(this)
        root = FrameLayout(this).apply { setBackgroundColor(color(R.color.ivi_surface)) }
        setContentView(root)
        root.addView(landing(), FrameLayout.LayoutParams(-1, -1))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (player != null) stop() else finish() }
        })
    }

    override fun onPause() { super.onPause(); paused = true }

    // ---------- 첫 화면: 세 장면
    private fun landing(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(40), dp(48), dp(40))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconButton(this, IconButton.Icon.CLOSE, glass = false).apply {
            contentDescription = "촬영용 닫기"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(IconButton.size(this), IconButton.size(this)))
        head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("촬영용", 30f, R.color.ivi_text_primary, bold = true))
            addView(text("싼타페 · 크리미 화이트 펄 · 그레이 투톤 실내   대본대로 재생하는 시연 화면이며 실제 차량 제어가 아닙니다", 14f, R.color.ivi_text_secondary))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) })
        page.addView(head)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(card("1", "터널 출구", "터널 안에서 앰비언트 자동 켜짐\n출구 10초 전 위쪽 알림: 선바이저를 내리세요\n선바이저는 화면에서 내리지 않음", null) { play(Script.Tunnel, Camera.DRIVER) },
            LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(View(this), LinearLayout.LayoutParams(dp(20), 1))
        row.addView(card("2", "도심 주행", "건물 사이를 지나며 짙은 그림자\n그늘·햇빛 구간을 미리 알려 줌\n시간대를 골라 시작", DayTime.entries) { },
            LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(View(this), LinearLayout.LayoutParams(dp(20), 1))
        row.addView(card("3", "자동 주차", "강변 공원 주차장\n햇빛이 덜 드는 빈자리를 고르고\n싼타페로 바로 자동 주차", null) { park() },
            LinearLayout.LayoutParams(0, -1, 1f))
        page.addView(row, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(32) })
        return page
    }

    private fun card(number: String, title: String, body: String, times: List<DayTime>?, go: () -> Unit): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(28), dp(28), dp(28))
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(24).toFloat() }
            elevation = dp(2).toFloat()
        }
        c.addView(TextView(this).apply {
            text = number; gravity = Gravity.CENTER; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(R.color.ivi_accent))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x1A3E6AE1) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        c.addView(text(title, 26f, R.color.ivi_text_primary, bold = true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
        c.addView(text(body, 16f, R.color.ivi_text_secondary).apply { setLineSpacing(0f, 1.35f) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        c.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        if (times != null) {
            for (time in times) {
                c.addView(button("${time.label}  ${time.clock}", primary = time == DayTime.NOON) { play(Script.City(time), Camera.CHASE) },
                    LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(10) })
            }
        } else {
            c.addView(button("시작", primary = true, go = go), LinearLayout.LayoutParams(-1, dp(64)))
        }
        return c
    }

    private fun button(label: String, primary: Boolean, go: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = 18f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else color(R.color.ivi_text_primary))
        background = GradientDrawable().apply { setColor(if (primary) color(R.color.ivi_accent) else color(R.color.ivi_surface)); cornerRadius = dp(16).toFloat() }
        applyPressEffect()
        setOnClickListener { go() }
    }

    // ---------- 재생
    private fun play(s: Script, camera: Camera) {
        stop()
        script = s; t = 0.0; paused = false; lastFrame = 0L; carLight = 1f; lightCheckAt = -1.0; lookAhead = null; screensAt = -1.0
        val view = VehicleModeView(this, close = { stop() }, pause = {
            // 터널 대본이 끝나 멈춘 뒤 재생을 누르면 처음부터
            if (script is Script.Tunnel && t >= TUNNEL_END_S) { t = 0.0; paused = false } else paused = !paused
        })
        view.renderer.vehicle = Vehicle.SANTA_FE
        view.camera = camera
        view.ambient = com.example.hyundai_sun.model3d.AMBIENT_SUN
        // 촬영 장면에서는 선바이저·커튼을 화면에서 내리지 않는다(알림 카드로만 알린다). 필요하면 실내 설정에서 켤 수 있다.
        view.protection = false
        if (s is Script.City) view.renderer.backdrop = s.time.backdrop
        player = view
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        if (s is Script.Tunnel) {
            popup = SunPopup(this).also { p ->
                p.alpha = 0f
                view.addView(p, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(24) })
            }
        }
        // 화면 공유 촬영: 시스템 막대를 숨긴다(밀어서 잠깐 보기)
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stop() {
        Choreographer.getInstance().removeFrameCallback(frame)
        player?.let { root.removeView(it) }
        player = null; popup = null; script = null
        WindowInsetsControllerCompat(window, root).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun park() {
        startActivity(Intent(this, ParkingActivity::class.java)
            .putExtra(ParkingActivity.EXTRA_PAINT, Paint.SANTA_FE_CREAMY_WHITE.code)
            .putExtra(ParkingActivity.EXTRA_INTERIOR, Interior.SANTA_FE_GRAY.name)
            .putExtra(ParkingActivity.EXTRA_LOT, 1)
            .putExtra(ParkingActivity.EXTRA_AUTOPLAY, true))
    }

    private fun base(camera: Camera) = VehicleScene(
        paint = Paint.SANTA_FE_CREAMY_WHITE, interior = Interior.SANTA_FE_GRAY,
        camera = camera, occupied = setOf(Seat.DRIVER, Seat.PASSENGER), road = true, ambient = com.example.hyundai_sun.model3d.AMBIENT_SUN,
    )

    private fun render() {
        val view = player ?: return
        when (val s = script) {
            is Script.Tunnel -> tunnel(view)
            is Script.City -> city(view, s.time)
            null -> {}
        }
    }

    /**
     * 터널 대본(60 km/h): 0초 터널 안(출구 450 m) → 17초 알림 → 27초 출구, 앞 왼쪽 낮은 해(고도 14°) → 37초 끝(멈춤).
     */
    private fun tunnel(view: VehicleModeView) {
        val speed = 60 / 3.6
        val exitAt = 450.0
        val end = exitAt + speed * 10
        if (t * speed >= end) paused = true
        val d = (t * speed).coerceAtMost(end)
        val left = exitAt - d
        val inside = left > 0
        val secs = left / speed
        val rel = -18.0; val el = 14.0
        // 앰비언트: 1.5초까지 꺼져 있다가 또렷이 켜진다(잠깐 더 밝았다가 자리 잡음). 출구 10초 전부터 해 쪽이 주황으로 밝아지고,
        // 밖으로 나오면 2초에 걸쳐 평소 밝기로 내려간다. 글로 알리지 않고 조명으로만 보여 준다.
        val cue = if (inside && secs <= 10.0) AmbientCue(secs, rel, el, left) else null
        fun smooth(a: Double, b: Double, x: Double) = ((x - a) / (b - a)).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        val on = smooth(1.5, 2.6, t)
        val flash = smooth(1.5, 2.6, t) * (1 - smooth(2.6, 4.2, t))
        val out = if (inside) 0.0 else smooth(0.0, 2.0, -secs)
        val power = ((0.62 * on + 0.24 * flash) * (1 - out) + 0.18 * out).toFloat()
        val scene = base(view.camera).copy(
            distanceM = d, inTunnel = inside, tunnelExitDistanceM = left.coerceAtLeast(0.0),
            sunVisible = !inside, sunElevationDeg = el, sunRelativeDeg = rel, ambientCue = cue, ambientPower = power,
        )
        view.adviceOverride = "" // 위 한 줄 알림은 띄우지 않는다(선바이저 알림 카드만)
        view.bind(scene, speed.toFloat(), paused, "07:52", false)
        val note = when { inside && secs <= 10 -> "${ceil(secs).toInt().coerceIn(1, 10)}초 뒤 정면 햇빛"; inside -> null; else -> "선바이저를 내리세요" }
        screens(view, 60, "07:52", if (inside) "터널 출구" else "터널 통과", if (inside) "${left.toInt()} m" else "직진", note, !inside, d)
        // 위 알림: 출구 10초 전부터 출구 뒤 3초까지
        popup?.let { p ->
            val show = secs <= 10.0 && secs > -3.0
            val target = if (show) 1f else 0f
            p.alpha += (target - p.alpha) * 0.18f
            p.translationY = (1f - p.alpha) * -dp(24)
            p.visibility = if (p.alpha < 0.02f) View.INVISIBLE else View.VISIBLE
            p.update(secs.coerceAtLeast(0.0))
        }
    }

    /** 도심 대본(45 km/h, 끝없이). 차가 건물 그림자 속이면 차도 어두워지고, 10초 안의 그늘·햇빛 변화를 알려 준다. */
    private fun city(view: VehicleModeView, time: DayTime) {
        val speed = 45 / 3.6
        val d = t * speed
        val probe = base(view.camera).copy(sunElevationDeg = time.elevation, sunRelativeDeg = time.relative)
        val sun = probe.sunDirection
        val target = CityScene.carLight(d, sun)
        carLight += (target - carLight) * 0.35f
        if (t - lightCheckAt > 0.25 || lightCheckAt < 0) {
            lightCheckAt = t
            val now = target > 0.5f
            var k = 1
            lookAhead = null
            while (k <= 20) {
                val ahead = CityScene.carLight(d + speed * k * 0.5, sun) > 0.5f
                if (ahead != now) { lookAhead = "${ceil(k * 0.5).toInt()}초 뒤 ${if (ahead) "햇빛" else "건물 그늘"}"; break }
                k++
            }
        }
        val state = if (target > 0.5f) "햇빛" else "건물 그늘"
        view.adviceOverride = "도심 · ${time.label} · 지금 $state" + (lookAhead?.let { " · $it" } ?: "")
        view.adviceTintOverride = if (target > 0.5f) R.color.ivi_sun_direct else R.color.ivi_sun_shade
        val scene = probe.copy(distanceM = d, city = true, carLight = carLight, sunVisible = true)
        view.bind(scene, speed.toFloat(), paused, time.clock, false)
        screens(view, 45, time.clock, "도심 주행", time.label, lookAhead ?: "지금 $state", false, d)
    }

    /** 차 안 화면(계기판 + 내비)에 띄울 그림을 0.5초마다 새로 그린다. */
    private var screensAt = -1.0
    private fun screens(view: VehicleModeView, kph: Int, clock: String, title: String, sub: String, note: String?, warn: Boolean, travelM: Double) {
        if (screensAt >= 0 && kotlin.math.abs(t - screensAt) < 0.5) return
        screensAt = t
        view.renderer.cluster(com.example.hyundai_sun.ui.DashArt.wideCluster(kph, clock, note ?: sub, warn || note != null))
        view.renderer.dashboard(com.example.hyundai_sun.ui.DashArt.navScreen(title, sub, note, warn, travelM))
    }

    private fun text(value: String, size: Float, colorRes: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color(colorRes))
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private fun color(res: Int) = ContextCompat.getColor(this, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /**
     * 위쪽 알림 카드: 해 아이콘 | "N초 뒤 정면 햇빛" + "운전석 선바이저를 내리세요" | 남은 시간 고리.
     */
    private class SunPopup(context: Context) : LinearLayout(context) {
        private val title = TextView(context).apply { textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF15181D.toInt()) }
        private val body = TextView(context).apply { textSize = 17f; setTextColor(0xFF15181D.toInt()); text = "운전석 선바이저를 내리세요" }
        private val ring = Ring(context)

        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val d = resources.displayMetrics.density
            setPadding((20 * d).toInt(), (16 * d).toInt(), (24 * d).toInt(), (16 * d).toInt())
            background = GradientDrawable().apply { setColor(0xD9FFFFFF.toInt()); cornerRadius = 26 * d; setStroke((1 * d).toInt().coerceAtLeast(1), 0x80FFFFFF.toInt()) }
            addView(SunIcon(context), LayoutParams((52 * d).toInt(), (52 * d).toInt()))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title); addView(body)
            }, LayoutParams(-2, -2).apply { marginStart = (16 * d).toInt(); marginEnd = (28 * d).toInt() })
            addView(ring, LayoutParams((52 * d).toInt(), (52 * d).toInt()))
        }

        fun update(seconds: Double) {
            title.text = if (seconds > 0.05) "${ceil(seconds).toInt()}초 뒤 정면 햇빛" else "정면 햇빛"
            ring.value = (seconds / 10.0).toFloat().coerceIn(0f, 1f)
            ring.label = if (seconds > 0.05) "${ceil(seconds).toInt()}" else "0"
            ring.invalidate()
        }

        private class SunIcon(context: Context) : View(context) {
            private val p = GPaint(GPaint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val cx = width / 2f; val cy = height / 2f; val r = width / 2f
                p.style = GPaint.Style.FILL; p.color = 0xFFFFF1DC.toInt(); c.drawCircle(cx, cy, r, p)
                p.color = 0xFFF0A53C.toInt(); c.drawCircle(cx, cy, r * 0.30f, p)
                p.style = GPaint.Style.STROKE; p.strokeWidth = r * 0.09f; p.strokeCap = GPaint.Cap.ROUND
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    c.drawLine(cx + (r * 0.45f * Math.cos(a)).toFloat(), cy + (r * 0.45f * Math.sin(a)).toFloat(),
                        cx + (r * 0.62f * Math.cos(a)).toFloat(), cy + (r * 0.62f * Math.sin(a)).toFloat(), p)
                }
            }
        }

        private class Ring(context: Context) : View(context) {
            var value = 1f
            var label = ""
            private val p = GPaint(GPaint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val s = width.toFloat(); val w = s * 0.09f
                val box = RectF(w, w, s - w, s - w)
                p.style = GPaint.Style.STROKE; p.strokeWidth = w; p.strokeCap = GPaint.Cap.ROUND
                p.color = 0xFFECEEF1.toInt(); c.drawArc(box, 0f, 360f, false, p)
                p.color = 0xFFF0A53C.toInt(); c.drawArc(box, -90f, 360f * value, false, p)
                p.style = GPaint.Style.FILL; p.color = 0xFF15181D.toInt(); p.textSize = s * 0.38f; p.textAlign = GPaint.Align.CENTER
                p.typeface = Typeface.DEFAULT_BOLD
                c.drawText(label, s / 2, s / 2 - (p.descent() + p.ascent()) / 2, p)
            }
        }
    }

    companion object {
        /** 터널 대본 길이(초): 출구 450 m 를 60 km/h 로 + 출구 뒤 10초. */
        private const val TUNNEL_END_S = 450.0 / (60 / 3.6) + 10.0
    }
}
