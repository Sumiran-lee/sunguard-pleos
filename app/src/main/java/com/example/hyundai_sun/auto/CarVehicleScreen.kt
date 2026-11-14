package com.example.hyundai_sun.auto

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.OnBackPressedCallback
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.vehicle.Seat
import com.example.hyundai_sun.cabin.SunCareAdvisor
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.CameraMotion
import com.example.hyundai_sun.model3d.Inset
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.model3d.Vehicle
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.ui.GrandeurView

/**
 * 안드로이드 오토 화면. 내비게이션 템플릿의 지도 자리(차 화면 Surface)에 두 가지 중 하나를 그린다.
 * - 앱 화면(기본): 앱의 모든 화면(메인·주행·주차·촬영·차량 시각 뷰)을 [AppDisplay] 가상 화면에서 그대로 돌린다. 차 화면 터치는 앱으로 넘긴다.
 * - 3D 화면: 차 전용으로 줄인 3D 차량 화면(시점·차종·커튼·해 방향 버튼). 앱 화면을 띄우지 못하면 저절로 이쪽으로 온다.
 */
class CarVehicleScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    /** 화면에 붙이지 않고 렌더러로만 쓴다(그릴 곳은 차 화면 Surface). */
    private val view = GrandeurView(carContext).apply {
        backdrop = 0xFFE9EEF4.toInt()
        smoothMotion = true
    }

    private var vehicle: Vehicle
    private var paint: Paint
    private var interior: Interior
    private var cameraIndex = 0
    private var pose = CameraMotion.Pose()
    private var sunIndex = 0
    /** null 이면 자동(햇빛 계획), true 올림, false 내림. */
    private var curtains: Boolean? = null
    private var distanceM = 0.0

    private var width = 0
    private var height = 0
    private var density = 1f
    private var attached = false
    private var dpi = 160
    private var surface: android.view.Surface? = null

    /** true: 앱 화면, false: 3D 화면. */
    private var appMode = true
    /** 앱 화면을 띄우지 못한 까닭(있으면 3D 화면 카드에 보인다). */
    private var appProblem: String? = null
    private val app = AppDisplay(carContext).apply {
        onFailed = { reason ->
            appProblem = reason
            if (appMode) switchMode(app = false)
        }
        onReady = { appProblem = null; invalidate() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val drive = object : Runnable {
        override fun run() {
            // 시속 60 km 로 달리는 도로 장면 (렌더러가 사이를 메운다)
            distanceM += SPEED_MPS * TICK_MS / 1000.0
            push()
            handler.postDelayed(this, TICK_MS)
        }
    }

    init {
        val saved = carContext.getSharedPreferences("grandeur", CarContext.MODE_PRIVATE)
        paint = Paint.byCode(saved.getString("paint", null))
        interior = Interior.resolve(paint, Interior.byName(saved.getString("interior", null)))
        vehicle = paint.vehicle
        view.vehicle = vehicle
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                carContext.getCarService(AppManager::class.java).setSurfaceCallback(this@CarVehicleScreen)
            }
            override fun onStart(owner: LifecycleOwner) { handler.removeCallbacks(drive); handler.post(drive) }
            override fun onStop(owner: LifecycleOwner) { handler.removeCallbacks(drive) }
            override fun onDestroy(owner: LifecycleOwner) {
                handler.removeCallbacks(drive)
                runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(null) }
                view.detachSurface()
                app.release()
            }
        })
        // 차의 뒤로 버튼: 앱 화면에서는 앱의 뒤로, 3D 화면에서는 앱 화면으로
        carContext.onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (appMode) app.back() else if (appProblem == null) switchMode(app = true) else carContext.finishCarApp()
            }
        })
    }

    // ---- 차 화면 Surface ----

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        width = container.width; height = container.height
        density = (container.dpi / 160f).takeIf { it > 0f } ?: 1f
        dpi = container.dpi
        this.surface = surface
        Log.i(TAG, "surface ${width}x$height dpi=${container.dpi}")
        if (appMode) app.attach(surface, width, height, dpi) else { view.attachSurface(surface, width, height); attached = true; push() }
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        attached = false
        surface = null
        view.detachSurface()
        app.detachSurface()
    }

    /** 앱 화면 ↔ 3D 화면. 같은 차 화면을 한쪽에서 떼어 다른 쪽에 붙인다. */
    private fun switchMode(app: Boolean) {
        if (appMode == app) { invalidate(); return }
        appMode = app
        val s = surface
        if (app) {
            attached = false
            view.detachSurface()
            if (s != null) this.app.attach(s, width, height, dpi)
        } else {
            this.app.detachSurface()
            // 가상 화면이 차 화면을 다 놓을 때까지 잠깐 기다렸다가 3D 렌더러를 붙인다
            if (s != null) handler.postDelayed({
                if (!appMode && surface === s) { view.attachSurface(s, width, height); attached = true; push() }
            }, 150)
        }
        invalidate()
    }

    override fun onClick(x: Float, y: Float) {
        if (appMode) app.click(x, y)
    }

    /** 오토 버튼이 늘 덮는 곳을 뺀 영역: 앱 화면 내용을 그 안에 둔다. */
    override fun onStableAreaChanged(stableArea: Rect) {
        if (width <= 0 || height <= 0 || stableArea.isEmpty) return
        app.setInsets(stableArea.left, stableArea.top, (width - stableArea.right).coerceAtLeast(0), (height - stableArea.bottom).coerceAtLeast(0))
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        if (appMode) return
        if (width <= 0 || height <= 0 || visibleArea.isEmpty) return
        // 버튼·카드가 덮는 곳을 빼고 남은 곳에 차를 맞춘다
        view.inset = Inset(
            visibleArea.left.toFloat(), visibleArea.top.toFloat(),
            (width - visibleArea.right).toFloat().coerceAtLeast(0f), (height - visibleArea.bottom).toFloat().coerceAtLeast(0f),
        )
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        if (appMode) { app.scroll(distanceX, distanceY); return }
        val camera = CAMERAS[cameraIndex].first
        if (camera == Camera.CABIN) return
        pose = CameraMotion.drag(camera, pose, -distanceX / density, -distanceY / density, height / density)
        push()
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (appMode) { app.scale(focusX, focusY, scaleFactor); return }
        pose = CameraMotion.scale(pose, scaleFactor)
        push()
    }

    // ---- 장면 ----

    private fun scene(): VehicleScene {
        val (camera, _) = CAMERAS[cameraIndex]
        val (relative, elevation) = SUNS[sunIndex].let { it.second to it.third }
        val geometry = if (vehicle == Vehicle.SANTA_FE) VehicleGeometries.SANTA_FE else VehicleGeometries.GRANDEUR
        val occupied = setOf(Seat.DRIVER)
        // 차는 북쪽(0°)을 향한다고 보고 해 방위를 상대 방향으로 둔다
        val sun = SunPosition(elevation, (relative + 360.0).mod(360.0))
        val plan = SunCareAdvisor.plan(geometry, sun, 0.0, occupied, true)
        var scene = VehicleScene(
            paint = paint, interior = interior, camera = camera, road = true, distanceM = distanceM,
            orbit = pose.yaw, cameraPitch = pose.pitch, zoom = pose.zoom,
            sunRelativeDeg = relative, sunElevationDeg = elevation, sunVisible = true,
            plan = plan, previewProtection = true, occupied = occupied,
        )
        curtains?.let { up ->
            val wanted = if (up) Curtain.entries.toSet() else emptySet()
            scene = scene.copy(shadeOverride = scene.shades.copy(closedCurtains = wanted))
        }
        return scene
    }

    private fun push() {
        if (attached) view.bind(scene())
    }

    // ---- 템플릿 ----

    override fun onGetTemplate(): Template = if (appMode) appTemplate() else viewTemplate()

    /** 앱 화면: 화면 대부분을 앱에 내주고 버튼 셋만(처음 화면 · 뒤로 · 3D 화면). */
    private fun appTemplate(): Template {
        val strip = ActionStrip.Builder()
            .addAction(text("처음 화면") { app.home() })
            .addAction(text("뒤로") { app.back() })
            .addAction(text("3D 화면") { switchMode(app = false) })
            .build()
        // 지도 버튼은 두지 않는다(앱 화면 오른쪽 아래를 가리지 않게). 터치는 앱으로 바로 간다.
        return NavigationTemplate.Builder().setActionStrip(strip).build()
    }

    /** 3D 화면: 차 전용 조작. */
    private fun viewTemplate(): Template {
        val camera = CAMERAS[cameraIndex].second
        val sun = SUNS[sunIndex].first
        val shown = scene()
        val closed = shown.shades.closedCurtains.isNotEmpty()
        val strip = ActionStrip.Builder()
            .addAction(text(camera) {
                cameraIndex = (cameraIndex + 1) % CAMERAS.size
                pose = CameraMotion.Pose()
            })
            .addAction(text(if (vehicle == Vehicle.SANTA_FE) "싼타페" else "그랜저") {
                vehicle = if (vehicle == Vehicle.SANTA_FE) Vehicle.GRANDEUR else Vehicle.SANTA_FE
                paint = Paint.defaultFor(vehicle)
                interior = Interior.resolve(paint, Interior.DEFAULT)
                view.vehicle = vehicle
            })
            .addAction(text(if (closed) "커튼 내리기" else "커튼 올리기") { curtains = !closed })
            .addAction(text("해 $sun") { sunIndex = (sunIndex + 1) % SUNS.size; curtains = null })
            .build()
        val map = ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(icon(R.drawable.ic_car_zoom_in) { pose = CameraMotion.scale(pose, 1.15f) })
            .addAction(icon(R.drawable.ic_car_zoom_out) { pose = CameraMotion.scale(pose, 1f / 1.15f) })
            .addAction(icon(R.drawable.ic_car_apps) { appProblem = null; switchMode(app = true) })
            .build()
        val status = buildString {
            append("해 ").append(sun).append(" · 높이 ").append(SUNS[sunIndex].third.toInt()).append("°")
        }
        val detail = appProblem ?: if (closed) "전동 커튼 올림 · 차광 중" else "차광 미리보기"
        return NavigationTemplate.Builder()
            .setActionStrip(strip)
            .setMapActionStrip(map)
            .setNavigationInfo(MessageInfo.Builder("선가드 · $camera").setText("$status\n$detail").build())
            .build()
    }

    private fun text(title: String, onClick: () -> Unit) = Action.Builder()
        .setTitle(title)
        .setOnClickListener { onClick(); push(); invalidate() }
        .build()

    private fun icon(res: Int, onClick: () -> Unit) = Action.Builder()
        .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build())
        .setOnClickListener { onClick(); push(); invalidate() }
        .build()

    private companion object {
        const val TAG = "SunGuardAuto"
        const val TICK_MS = 50L
        const val SPEED_MPS = 60.0 / 3.6
        /** 앱 '시각 뷰' 탭과 같은 시점. */
        val CAMERAS = listOf(
            Camera.CHASE to "외부",
            Camera.DRIVER to "운전석",
            Camera.REAR_SEAT to "뒷자리",
            Camera.LOUNGE to "실내",
            Camera.WINDSHIELD to "앞유리",
            Camera.CABIN to "전체",
        )
        /** (이름, 차 기준 상대 방위°(+오른쪽, 방위각과 같은 방향), 고도°) */
        val SUNS = listOf(
            Triple("왼쪽 앞", -45.0, 32.0),
            Triple("오른쪽 앞", 45.0, 32.0),
            Triple("왼쪽", -90.0, 25.0),
            Triple("뒤쪽", 180.0, 22.0),
            Triple("낮은 정면", 0.0, 8.0),
        )
    }
}
