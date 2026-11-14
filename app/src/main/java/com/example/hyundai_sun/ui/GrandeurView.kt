package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.AttributeSet
import android.util.Log
import android.view.TextureView
import com.example.hyundai_sun.cabin.AmbientZone
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.model3d.CameraRig
import com.example.hyundai_sun.model3d.CityScene
import com.example.hyundai_sun.model3d.GrandeurModel
import com.example.hyundai_sun.model3d.Model3D
import com.example.hyundai_sun.model3d.SantaFeModel
import com.example.hyundai_sun.model3d.Vehicle
import com.example.hyundai_sun.model3d.GrandeurShader
import com.example.hyundai_sun.model3d.Inset
import com.example.hyundai_sun.model3d.Kind
import com.example.hyundai_sun.route.Buildings
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.ui.world.RoadsideData
import com.example.hyundai_sun.ui.world.WaterData
import com.example.hyundai_sun.ui.world.World
import com.example.hyundai_sun.ui.world.WorldRenderer
import com.example.hyundai_sun.model3d.Mat4
import com.example.hyundai_sun.model3d.ModelCache
import com.example.hyundai_sun.BuildConfig
import java.util.zip.GZIPInputStream
import com.example.hyundai_sun.model3d.Part
import com.example.hyundai_sun.model3d.length
import com.example.hyundai_sun.model3d.minus
import com.example.hyundai_sun.model3d.PostFx
import com.example.hyundai_sun.model3d.Rig
import com.example.hyundai_sun.model3d.SceneLook
import com.example.hyundai_sun.model3d.VehicleScene
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * 그랜저 3D 뷰. TextureView + 전용 렌더 스레드 + EGL14 + GLES2.
 * 장면([VehicleScene])이 바뀔 때만 그린다. 배경이 투명(0)이면 바닥 없이 차와 그림자만 그린다.
 */
class GrandeurView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    TextureView(context, attrs), TextureView.SurfaceTextureListener {

    @Volatile private var frame = VehicleScene()
    @Volatile private var renderThread: RenderThread? = null
    private val dashboard = AtomicReference<Bitmap?>(null)
    private val clusterImage = AtomicReference<Bitmap?>(null)

    /** 배경색 0xAARRGGBB. 알파 0이면 투명. */
    @Volatile var backdrop: Int = 0xFFF2F3F5.toInt()
        set(value) { field = value; renderThread?.requestFrame() }

    /** 3D 화면을 덮는 UI 영역(픽셀). 차는 나머지 빈 곳에 맞춰 그린다. */
    @Volatile var inset: Inset = Inset.NONE
        set(value) { if (field != value) { field = value; renderThread?.requestFrame() } }

    /** 렌즈 후처리(해 광원·빛줄기·블룸·심도). 지원하지 않는 GPU 에서는 저절로 꺼진다. */
    @Volatile var lens: Boolean = true
    /** false 면 GL 후처리의 해 원반·별빛을 그리지 않는다 (메인 카드는 위에 직접 그린다). 빛·그림자 계산은 그대로. */
    @Volatile var sunDisc: Boolean = true
    /**
     * 카메라만 다른 시점으로 (장면은 그대로). 예: 장면은 지붕을 걷어 낸 실내 절개(CABIN), 카메라는 앞유리 시점(WINDSHIELD).
     * null 이면 장면의 카메라 그대로.
     */
    @Volatile var viewCamera: com.example.hyundai_sun.model3d.Camera? = null
    /** 이 이름(접두어)으로 시작하는 부품은 그리지 않는다. 예: 메인 '앞유리' 화면의 거울. 계산에는 영향 없음. */
    @Volatile var hiddenParts: List<String> = emptyList()
        set(value) { if (field != value) { field = value; renderThread?.requestFrame() } }

    /** 그릴 차. 화면을 붙이기 전에 정한다(렌더 스레드가 만들어질 때 모델을 고른다). */
    var vehicle: Vehicle = Vehicle.GRANDEUR
        set(value) {
            field = value
            if (value == Vehicle.SANTA_FE && !isInEditMode) useSantaFe(context)
        }

    var onRenderError: (() -> Unit)? = null

    /** 도로 옆 실제 건물. 도로 장면(터널 밖)에서만 그린다. */
    @Volatile private var city: CityBlocks? = null

    /** 지금 위치 주변 건물을 세운다. 매 프레임 불러도 차가 [CityBlocks.REBUILD_M] 움직일 때만 새로 고른다. */
    fun buildings(source: Buildings?, distanceM: Double) {
        val current = city
        if (source == null) {
            if (current != null) { city = null; renderThread?.requestFrame() }
            return
        }
        if (current != null && !current.stale(source, distanceM)) return
        city = CityBlocks.build(source, distanceM)
        renderThread?.requestFrame()
    }
    /** 도로 장면의 바깥 세계(실제 경로·지형·다리). 있으면 평평한 바닥·하늘 대신 그린다. */
    private val world = World()

    /** 지금 위치 주변 세계를 준비한다. 매 프레임 불러도 된다. [route]가 null 이면 예전 바닥으로 돌아간다. */
    fun world(route: Route?, roadside: RoadsideData?, distanceM: Double, water: WaterData? = null) {
        world.update(route, roadside, water, distanceM) { renderThread?.requestFrame() }
    }

    /** 마지막 프레임에 바깥 세계를 그렸는지. 바뀔 때 [onWorldShown]을 UI 스레드에서 부른다 (2D 도로 화면을 겹칠지 정할 때). */
    @Volatile var worldShown: Boolean = false
        private set
    var onWorldShown: ((Boolean) -> Unit)? = null
    private fun noteWorldShown(shown: Boolean) {
        if (worldShown == shown) return
        worldShown = shown
        post { onWorldShown?.invoke(shown) }
    }
    var onFirstFrame: (() -> Unit)? = null
    private var presented = false

    init {
        if (!isInEditMode) registerSantaFe(context)
        isOpaque = false
        surfaceTextureListener = this
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // 모델(메시+AO)은 처음 한 번 만드는 데 시간이 걸린다. 캐시 파일을 정하고 화면이 뜨기 전에 미리 만든다.
        if (!isInEditMode) {
            GrandeurModel.useCache(context.cacheDir, installKey(context))
            val assets = context.applicationContext.assets
            GrandeurModel.useBundled {
                runCatching {
                    val revision = assets.open("models/grandeur.sha256").bufferedReader().use { it.readText().trim() }
                    if (revision == BuildConfig.GRANDEUR_MODEL_REVISION)
                        ModelCache.read(GZIPInputStream(assets.open("models/grandeur.mesh"))) else null
                }.getOrNull()
            }
            GrandeurModel.prepareAsync()
        }
    }

    private fun installKey(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.lastUpdateTime}"
    }.getOrDefault("0")

    fun bind(value: VehicleScene) {
        if (value.vehicle != vehicle) vehicle = value.vehicle
        if (frame == value) return
        val now = System.nanoTime()
        synchronized(motion) {
            val dt = (now - motionT) / 1e9
            val dd = value.distanceM - frame.distanceM
            // 주행 화면은 50 ms 마다 위치를 준다. 그 사이를 렌더 스레드가 메우도록 속도를 잰다 (되감기·건너뛰기는 멈춘 것으로).
            motionV = if (dt in 0.01..0.5 && dd in 0.0..(80.0 * dt)) motionV * 0.5 + dd / dt * 0.5 else 0.0
            if (dd != 0.0 && (dd < 0 || dd > 40.0)) shownD = value.distanceM
            motionT = now
        }
        frame = value
        renderThread?.requestFrame()
    }

    /** 주행 화면(내비 3D)만 켠다: 50 ms 마다 오는 위치 사이를 메워 매 프레임 그린다. 다른 뷰(위에서 본 차 등)는 받을 때만 그린다. */
    var smoothMotion = false
    /** 차가 알려 준 전조등(로우빔) 상태. null 이면 어두울 때(해 고도 2° 아래·터널) 켠 것으로 그린다. */
    @Volatile var headlightsFromCar: Boolean? = null

    private val motion = Object()
    private var motionT = 0L
    private var motionV = 0.0
    private var shownD = 0.0

    private var shownT = 0L

    /**
     * 지금 그릴 장면. 주행 화면은 50 ms 마다(그것도 들쭉날쭉) 위치를 주므로, 그린 위치를 잰 속도로 매 프레임 앞으로 보내고
     * 받은 위치(+지난 시간만큼 앞)로 조금씩 당겨 맞춘다. 움직이는 중이면 true.
     */
    private fun smoothed(): Pair<VehicleScene, Boolean> {
        val f = frame
        val now = System.nanoTime()
        synchronized(motion) {
            val dt = if (shownT == 0L) 0.0 else ((now - shownT) / 1e9).coerceIn(0.0, 0.1)
            shownT = now
            if (!smoothMotion || motionV < 0.3) { shownD = f.distanceM; return f to false }
            val target = f.distanceM + motionV * ((now - motionT) / 1e9).coerceIn(0.0, 0.1)
            shownD += motionV * dt
            shownD += (target - shownD) * (dt * 6.0).coerceAtMost(1.0)
            if (kotlin.math.abs(target - shownD) > 6.0) shownD = target
            return f.copy(distanceM = shownD) to true
        }
    }

    /** 17인치 화면에 띄울 그림. 소유권을 넘긴다(렌더 스레드가 다 쓰고 recycle). */
    /** 0 보다 크면 프레임 사이를 이만큼 쉰다 (보이지 않는 화면의 GPU 부담 줄이기). */
    @Volatile var minFrameMs = 0L

    fun dashboard(bitmap: Bitmap) {
        dashboard.getAndSet(bitmap)?.recycle()
        renderThread?.requestFrame()
    }

    /** 9.9인치 클러스터에 띄울 그림. 소유권을 넘긴다. */
    fun cluster(bitmap: Bitmap) {
        clusterImage.getAndSet(bitmap)?.recycle()
        renderThread?.requestFrame()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
        presented = false
        val (bw, bh) = buffer(w, h)
        surface.setDefaultBufferSize(bw, bh)
        renderThread = RenderThread(surface, bw, bh, owned = true).also { it.start() }
    }

    /**
     * 화면에 붙이지 않은 이 뷰로 바깥에서 받은 화면(안드로이드 오토 차 화면)에 그린다.
     * 화면 주인은 호스트라 여기서 풀지 않는다.
     */
    fun attachSurface(surface: android.view.Surface, w: Int, h: Int) {
        detachSurface()
        renderThread = RenderThread(surface, w, h, owned = false).also { it.start() }
    }

    /** 바깥 화면이 크기만 바뀌었을 때. */
    fun surfaceResized(w: Int, h: Int) { renderThread?.resize(w, h) }

    /** 바깥 화면을 내려놓는다. 호스트가 화면을 없애기 전에 EGL 을 다 풀도록 렌더 스레드가 끝날 때까지 기다린다. */
    fun detachSurface() {
        val thread = renderThread ?: return
        renderThread = null
        thread.stopRendering()
        runCatching { thread.join(3000) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {
        val (bw, bh) = buffer(w, h)
        renderThread?.resize(bw, bh)
    }

    /**
     * 그리는 버퍼 크기 = 화면 크기 × [renderScale]. 큰 태블릿(2560×1600)에서 3D 장면을 원래 크기로 그리면
     * GPU 가 모자라 화면 전체가 끊겼다. 조금 작게 그려 늘려 보여도 눈으로는 거의 차이가 없다.
     */
    var renderScale = 1f
        set(value) { field = value; if (width > 0 && height > 0) onSizeChanged(width, height, width, height) }
    private fun buffer(w: Int, h: Int) = (w * renderScale).toInt().coerceAtLeast(1) to (h * renderScale).toInt().coerceAtLeast(1)

    /**
     * 뷰 크기가 바뀌면 그릴 버퍼 크기도 맞춘다. 처음 만들어진 크기(예: 배치 전 큰 크기) 그대로 남으면
     * 화면에 맞춰 늘려 보여서 차가 납작·길쭉해지고, 덜 그린 곳이 줄무늬로 남았다.
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            val (bw, bh) = buffer(w, h)
            surfaceTexture?.setDefaultBufferSize(bw, bh)
            renderThread?.resize(bw, bh)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderThread?.stopRendering()
        renderThread = null
        dashboard.getAndSet(null)?.recycle()
        clusterImage.getAndSet(null)?.recycle()
        // SurfaceTexture 는 렌더 스레드가 EGL 을 다 내려놓은 뒤에 풀어 준다.
        return false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (!presented) { presented = true; onFirstFrame?.invoke() }
    }

    /** @param surface SurfaceTexture(이 뷰) 또는 Surface(안드로이드 오토). [owned] 이면 끝날 때 풀어 준다. */
    private inner class RenderThread(private val surface: Any, w: Int, h: Int, private val owned: Boolean) : Thread("Grandeur-EGL") {
        private val lock = Object()
        @Volatile private var alive = true
        @Volatile private var dirty = true
        @Volatile private var width = w
        @Volatile private var height = h

        fun requestFrame() = synchronized(lock) { dirty = true; lock.notifyAll() }
        fun resize(w: Int, h: Int) { width = w; height = h; requestFrame() }
        fun stopRendering() = synchronized(lock) { alive = false; lock.notifyAll() }

        override fun run() {
            var display = EGL14.EGL_NO_DISPLAY
            var context = EGL14.EGL_NO_CONTEXT
            var window = EGL14.EGL_NO_SURFACE
            var acquired = false
            try {
                display = DisplayPool.acquire()
                acquired = true
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                // ES3 를 함께 지원하는 설정을 먼저 찾는다(EGL_OPENGL_ES3_BIT_KHR = 0x40)
                var renderable = EGL14.EGL_OPENGL_ES2_BIT or 0x40
                fun choose(samples: Int, stencil: Int): Boolean {
                    val attributes = intArrayOf(
                        EGL14.EGL_RENDERABLE_TYPE, renderable,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                        EGL14.EGL_DEPTH_SIZE, 24, EGL14.EGL_STENCIL_SIZE, stencil,
                        EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples,
                        EGL14.EGL_NONE,
                    )
                    return EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0
                }
                fun pick(): Boolean? = when {
                    choose(4, 8) -> true
                    choose(0, 8) -> true
                    choose(4, 0) -> false
                    choose(0, 0) -> false
                    else -> null
                }
                var stencilOrNull = pick()
                if (stencilOrNull == null) { renderable = EGL14.EGL_OPENGL_ES2_BIT; stencilOrNull = pick() }
                val stencil = stencilOrNull ?: error("No EGL config")
                // ES3 이면 렌즈 후처리(MSAA 해석)를 쓴다. 안 되면 ES2 로 예전처럼.
                if (renderable and 0x40 != 0) context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                val es3 = context != EGL14.EGL_NO_CONTEXT
                if (!es3) context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
                check(context != EGL14.EGL_NO_CONTEXT) { "EGL context failed" }
                window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
                check(window != EGL14.EGL_NO_SURFACE) { "EGL surface failed" }
                check(EGL14.eglMakeCurrent(display, window, window, context)) { "EGL make current failed" }
                var current = vehicle
                var renderer = Renderer(stencil, es3, current.model)
                try {
                    while (alive) {
                        synchronized(lock) {
                            while (alive && !dirty) lock.wait()
                            dirty = false
                        }
                        if (!alive) break
                        val bitmap = dashboard.getAndSet(null)
                        try {
                            if (bitmap != null) renderer.upload(bitmap, cluster = false)
                        } finally {
                            bitmap?.recycle()
                        }
                        val gauge = clusterImage.getAndSet(null)
                        try {
                            if (gauge != null) renderer.upload(gauge, cluster = true)
                        } finally {
                            gauge?.recycle()
                        }
                        val (scene, moving) = smoothed()
                        // 차종이 바뀌면(메인에서 그랜저↔싼타페) 이 GL 문맥에서 모델 버퍼를 새로 올린다
                        // 새 차 모델이 아직 읽히는 중이면 지금 차를 계속 그리며 기다린다 (화면이 멈춘 것처럼 보이지 않게)
                        if (scene.vehicle != current && !scene.vehicle.isReady) {
                            if (scene.vehicle == Vehicle.SANTA_FE) SantaFeModel.prepareAsync()
                            postDelayed({ renderThread?.requestFrame() }, 120)
                        } else if (scene.vehicle != current) {
                            renderer.release()
                            current = scene.vehicle
                            renderer = Renderer(stencil, es3, current.model)
                        }
                        renderer.headlights = headlightsFromCar
                        // 실제 창 크기로 그린다: 뷰 크기가 바뀐 뒤 크기 알림이 늦거나 빠지면 예전 크기로 그려
                        // 위쪽이 비어 검정·초록 줄무늬가 남고 차가 늘어나 보였다
                        val sz = IntArray(1)
                        val fw = if (EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, sz, 0) && sz[0] > 0) sz[0] else width.coerceAtLeast(1)
                        val fh = if (EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, sz, 0) && sz[0] > 0) sz[0] else height.coerceAtLeast(1)
                        if (scene.vehicle != current) continue  // 새 차가 준비될 때까지 마지막 화면(지금 차)을 그대로 둔다
                        val shown = scene
                        val k = renderScale
                        val ins = if (k == 1f) inset else inset.let { Inset(it.left * k, it.top * k, it.right * k, it.bottom * k) }
                        val override = viewCamera?.let { CameraRig.viewProjection(shown.copy(camera = it), fw, fh, ins) }
                        noteWorldShown(renderer.draw(shown, fw, fh, backdrop, ins, camera = override, lens = lens, city = city, world = world, sunDisc = sunDisc, hidden = hiddenParts))
                        // 루프·블라인드가 움직이는 중이거나 차가 달리는 중이면 다음 프레임도 그린다 (위치 사이를 메워 매끄럽게)
                        if (renderer.shadesMoving || renderer.animating || moving) synchronized(lock) { dirty = true }
                        // 버퍼 크기 변경은 화면을 한 번 넘긴(swap) 뒤에 적용된다: 아직 예전 크기로 그렸으면 한 번 더 그린다
                        if (fw != width || fh != height) synchronized(lock) { dirty = true }
                        if (!EGL14.eglSwapBuffers(display, window)) {
                            // 화면이 사라지는 중이면 정상 종료
                            if (!alive) break
                            error("EGL swap failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                        }
                        // 가려진 화면은 천천히 그린다 (차량 내부 보기 뒤의 내비: 차 안 화면에 1초에 한 번만 비친다)
                        val gap = minFrameMs
                        if (gap > 0) Thread.sleep(gap)
                    }
                } finally {
                    renderer.release()
                }
            } catch (e: InterruptedException) {
                // 종료
            } catch (e: Throwable) {
                Log.e("GrandeurGL", "Renderer stopped", e)
                if (alive) post { onRenderError?.invoke() }
            } finally {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglReleaseThread()
                }
                if (acquired) DisplayPool.release()
                if (owned) (surface as? SurfaceTexture)?.release()
            }
        }
    }

    /** 여러 3D 뷰가 같은 EGL display 를 쓴다. 하나가 사라져도 다른 뷰가 끊기지 않게 참조 수를 센다. */
    private object DisplayPool {
        private var references = 0
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY

        @Synchronized fun acquire(): EGLDisplay {
            if (references == 0) {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                check(display != EGL14.EGL_NO_DISPLAY) { "No EGL display" }
                check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1)) { "EGL init failed" }
            }
            references++
            return display
        }

        @Synchronized fun release() {
            references--
            if (references == 0) {
                EGL14.eglTerminate(display)
                display = EGL14.EGL_NO_DISPLAY
            }
        }
    }

    /** GL 스레드 전용. */
    private class Renderer(private val stencil: Boolean, private val es3: Boolean = false, private val model: Model3D = GrandeurModel.model) {
        /** 차가 알려 준 전조등 상태 (null 이면 어두울 때 자동). */
        var headlights: Boolean? = null
        private val program = link(GrandeurShader.VERTEX, GrandeurShader.FRAGMENT)
        private val uniforms = HashMap<String, Int>()
        private fun u(name: String) = uniforms.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }
        private val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        private val aNormal = GLES20.glGetAttribLocation(program, "aNormal")
        private val aUv = GLES20.glGetAttribLocation(program, "aUv")
        private val aAo = GLES20.glGetAttribLocation(program, "aAo")
        private val floor = GrandeurModel.floor
        private val sky = GrandeurModel.sky
        private val parts: List<Part> = model.parts + floor + sky + GrandeurModel.tunnel + CityScene.part
        private val floorIndex = model.parts.size
        private val skyIndex = model.parts.size + 1
        private val tunnelIndex = model.parts.size + 2
        private val cityIndex = model.parts.size + 3
        private fun cityAt(offset: Double) = Mat4.identity().also { it[12] = offset.toFloat() }
        private val centres: List<Vec3> = parts.map { SceneLook.centroid(it) }
        private val buffers = IntArray(parts.size)
        private val texture = IntArray(2) // 0: 17인치 화면, 1: 클러스터
        private var hasScreen = false
        private var hasCluster = false
        private val identity = Mat4.identity()
        private val post = PostPipeline(es3)

        init {
            GLES20.glGenBuffers(buffers.size, buffers, 0)
            parts.forEachIndexed { i, p ->
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[i])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.vertices.size * 4, direct(p.vertices), GLES20.GL_STATIC_DRAW)
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glGenTextures(2, texture, 0)
            val blank = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF0B0D10.toInt()) }
            for (t in texture) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, blank, 0)
            }
            blank.recycle()
        }

        private fun direct(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).also { it.position(0) }

        fun upload(bitmap: Bitmap, cluster: Boolean) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[if (cluster) 1 else 0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            if (cluster) hasCluster = true else hasScreen = true
        }

        /** 전동 커튼이 올라온 정도(0 내려감 ~ 1 다 올라옴). 닫힘/열림이 바뀌면 부드럽게 따라간다 (민범 커튼). */
        private val raise = floatArrayOf(-1f, -1f, -1f)
        private var raiseAt = 0L
        var animating = false
            private set

        private fun curtainIndex(name: String): Int = when {
            !name.startsWith("curtain:") -> -1
            name.startsWith("curtain:REAR_LEFT_DOOR") -> 0
            name.startsWith("curtain:REAR_RIGHT_DOOR") -> 1
            else -> 2
        }

        /** 그린 뒤 바깥 세계를 그렸으면 true. */
        fun draw(target: VehicleScene, w: Int, h: Int, backdrop: Int, inset: Inset, camera: Pair<Rig, FloatArray>? = null, lens: Boolean = false, city: CityBlocks? = null, world: World? = null, sunDisc: Boolean = true, hidden: List<String> = emptyList()): Boolean {
            val s = shades.follow(target)
            val look = SceneLook(s, backdrop)
            val now = System.nanoTime()
            val dt = ((now - raiseAt) / 1e9f).coerceIn(0f, 0.1f)
            raiseAt = now
            animating = false
            for (k in 0..2) {
                val goal = look.curtains[k]
                if (raise[k] < 0f) raise[k] = goal
                // 처음 빠르고 끝에서 느려지는 감속(약 0.9초)
                raise[k] += (goal - raise[k]) * (1f - kotlin.math.exp(-dt * 4.2f))
                if (kotlin.math.abs(goal - raise[k]) < 0.004f) raise[k] = goal else animating = true
            }
            val toPost = lens && post.begin(w, h)
            if (!toPost) GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, w, h)
            val transparent = look.transparent
            if (transparent) GLES20.glClearColor(0f, 0f, 0f, 0f)
            else GLES20.glClearColor(look.backdropRgb[0], look.backdropRgb[1], look.backdropRgb[2], 1f)
            GLES20.glClearStencil(0)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT or GLES20.GL_STENCIL_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LEQUAL)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glUseProgram(program)

            val (rig, vp) = camera ?: navigationRig(s, w, h, inset, world) ?: CameraRig.viewProjection(s, w, h, inset)
            GLES20.glUniformMatrix4fv(u("uVp"), 1, false, vp, 0)
            GLES20.glUniform3f(u("uEye"), rig.eye.x.toFloat(), rig.eye.y.toFloat(), rig.eye.z.toFloat())
            val sun = look.sun
            GLES20.glUniform3f(u("uSun"), sun[0], sun[1], sun[2])
            GLES20.glUniform1f(u("uSunI"), look.sunIntensity)
            GLES20.glUniform1f(u("uShadowFade"), look.shadowFade)
            GLES20.glUniform1f(u("uShadowAlpha"), look.shadowOpacity)
            GLES20.glUniform1f(u("uCabinDim"), look.cabinDim)
            GLES20.glUniform1f(u("uTunnel"), if (s.inTunnel) 1f else 0f)
            GLES20.glUniform1f(u("uTunnelExit"), s.tunnelExitDistanceM.toFloat())
            for (zone in AmbientZone.entries) {
                val a = look.ambient(zone)
                val name = "uAmbient" + zone.name.lowercase().replaceFirstChar { it.uppercase() }
                GLES20.glUniform4f(u(name), a[0], a[1], a[2], a[3])
            }
            val shadow = look.shadowDirection
            GLES20.glUniform3f(u("uShadowDir"), shadow[0], shadow[1], shadow[2])
            GLES20.glUniform1f(u("uOutdoor"), if (s.road) 1f else 0f)
            GLES20.glUniform1f(u("uRoad"), if (s.road) 1f else 0f)
            GLES20.glUniform1f(u("uTravel"), (s.distanceM % 11000.0).toFloat())
            GLES20.glUniform3f(u("uSunTint"), look.sunTint[0], look.sunTint[1], look.sunTint[2])
            GLES20.glUniform1f(u("uCarLit"), look.carLit)
            GLES20.glUniform1f(u("uCabinLift"), look.cabinLift)
            GLES20.glUniform1f(u("uCity"), if (s.city) 1f else 0f)
            GLES20.glUniform3f(u("uBg"), look.floorLinear[0], look.floorLinear[1], look.floorLinear[2])
            // 실내로 들어오는 햇빛도 루프가 바뀌는 만큼, 블라인드가 올라온 만큼 서서히
            GLES20.glUniform3f(u("uRoofA"), shades.roof[0], shades.roof[1], shades.roof[2])
            GLES20.glUniform3f(u("uRoofB"), shades.roof[3], shades.roof[4], shades.roof[5])
            GLES20.glUniform3f(u("uCurtain"), raise[0], raise[1], raise[2])
            GLES20.glUniform4f(u("uVisor"), look.visors[0], look.visors[1], look.visors[2], look.visors[3])
            GLES20.glUniform1i(u("uScreen"), 0)
            GLES20.glUniform1f(u("uFlat"), 0f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glEnableVertexAttribArray(aNormal)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glEnableVertexAttribArray(aAo)

            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)

            // 0) 바깥 세계(실제 지형·도로·다리): 하늘부터 구조물까지. 차 프로그램 상태는 다시 맞춘다.
            val chunk = if (camera == null && s.road) world?.chunk?.takeIf { !s.inTunnel || it.tunnelGeometry } else null
            if (chunk != null && world != null) {
                val wr = worldRenderer ?: WorldRenderer().also { worldRenderer = it }
                // 바깥 세계는 건물 그늘 구간에서도 해를 켠다: 그늘은 섀도맵이 실제 건물로 그린다 (차 조명만 그늘을 따른다).
                val worldSun = if (s.sunElevationDeg > 0 && !s.inTunnel) 1f else 0f
                wr.draw(WorldRenderer.Frame(chunk, s.distanceM, world.headingAt(s.distanceM), vp, farViewProjection(rig, w, h, inset),
                    floatArrayOf(rig.eye.x.toFloat(), rig.eye.y.toFloat(), rig.eye.z.toFloat()),
                    floatArrayOf(rig.target.x.toFloat(), rig.target.y.toFloat(), rig.target.z.toFloat()), sun, worldSun,
                    s.camera == com.example.hyundai_sun.model3d.Camera.NAVIGATION && tunnelBlend < 0.5 && !chunk.nearBore(s.distanceM), w, h,
                    s.sunElevationDeg, s.sunRelativeDeg, headlights ?: (s.sunElevationDeg < 2.0 || s.inTunnel)))
                GLES20.glUseProgram(program)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
                GLES20.glEnableVertexAttribArray(aPosition)
                GLES20.glEnableVertexAttribArray(aNormal)
                GLES20.glEnableVertexAttribArray(aUv)
                GLES20.glEnableVertexAttribArray(aAo)
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
            }
            // 1) 하늘(도로 장면) → 바닥
            if (!transparent && s.road && chunk == null) {
                GLES20.glDepthMask(false)
                GLES20.glUniform1f(u("uKind"), GrandeurShader.SKY)
                bindPart(skyIndex, identity)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, sky.vertexCount)
                GLES20.glDepthMask(true)
            }
            if (!transparent && chunk == null) {
                GLES20.glUniform1f(u("uKind"), GrandeurShader.FLOOR)
                bindPart(floorIndex, identity)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, floor.vertexCount)
            }
            // 산 터널은 세계에 실제 아치형 터널을 만들었으니 차 주변 기본 터널 통은 그리지 않는다
            if (!transparent && s.road && s.inTunnel && chunk?.inBore(s.distanceM) != true) {
                GLES20.glUniform1f(u("uKind"), GrandeurShader.TUNNEL)
                bindPart(tunnelIndex, identity)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, GrandeurModel.tunnel.vertexCount)
            }
            // 도로 옆 건물: 창밖 풍경이라 차보다 먼저 그린다
            val blocks = city?.takeIf { chunk == null && !transparent && s.road && !s.inTunnel && it.vertexCount > 0 }
            if (blocks != null) drawCity(blocks, s)
            // 2) 해 방향 바닥 그림자: 스텐실로 픽셀마다 한 번만 어둡게
            if (stencil && look.groundShadow) {
                GLES20.glEnable(GLES20.GL_STENCIL_TEST)
                GLES20.glStencilFunc(GLES20.GL_EQUAL, 0, 0xFF)
                GLES20.glStencilOp(GLES20.GL_KEEP, GLES20.GL_KEEP, GLES20.GL_INCR)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
                GLES20.glUniform1f(u("uFlat"), 1f)
                GLES20.glUniform1f(u("uKind"), GrandeurShader.SHADOW)
                for (i in model.parts.indices) {
                    val p = model.parts[i]
                    if (!look.castsShadow(p)) continue
                    bindPart(i, transformFor(p, s))
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, p.vertexCount)
                }
                GLES20.glUniform1f(u("uFlat"), 0f)
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDisable(GLES20.GL_STENCIL_TEST)
            }
            // 3) 불투명 → 4) 반투명(뒤에서 앞으로)
            // 커튼은 내려가는 동안에도 그린다(닫힘 상태가 아니라 지금 올라온 정도로 보이기를 정한다)
            val styles = shades.styles(s, model.parts).mapIndexed { i, st0 ->
                val part = model.parts[i]
                val k = curtainIndex(part.name)
                val st = if (k < 0) st0 else st0.copy(visible = raise[k] > 0.01f && !(k == 2 && s.vehicle == Vehicle.SANTA_FE))
                if (hidden.any { part.name.startsWith(it) }) st.copy(visible = false) else st
            }
            for (i in model.parts.indices) {
                val st = styles[i]
                if (st.visible && st.alpha >= 0.99f) drawPart(i, st, s, look)
            }
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            model.parts.indices
                .filter { styles[it].visible && styles[it].alpha < 0.99f }
                .sortedByDescending { centres[it].distanceSquared(rig.eye) }
                .forEach {
                    // 거의 불투명한 부품(불투명 루프·닫힌 블라인드)은 깊이를 남겨 해 눈부심·심도가 그 뒤를 보지 않게 한다
                    GLES20.glDepthMask(styles[it].alpha >= 0.9f)
                    drawPart(it, styles[it], s, look)
                }
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
            if (toPost) {
                GLES20.glDisableVertexAttribArray(aPosition); GLES20.glDisableVertexAttribArray(aNormal)
                GLES20.glDisableVertexAttribArray(aUv); GLES20.glDisableVertexAttribArray(aAo)
                val p = PostFx.params(s)
                val far = rig.far.toFloat()
                val sunPos = if (p.sunStrength > 0f && sunDisc) PostFx.sunScreen(vp, p.sun, far) else null
                val focus = if (p.focusM > 0f) p.focusM else (rig.target - rig.eye).length().toFloat()
                post.apply(far, {
                    // 깊이: 바닥·터널과 보이는 불투명/거의 불투명 부품(유리는 빼서 창밖이 보인다)
                    GLES20.glUniformMatrix4fv(post.depthUniform("uVp"), 1, false, vp, 0)
                    fun depth(index: Int, transform: FloatArray, count: Int) {
                        GLES20.glUniformMatrix4fv(post.depthUniform("uModel"), 1, false, transform, 0)
                        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[index])
                        GLES20.glVertexAttribPointer(post.depthPosition, 3, GLES20.GL_FLOAT, false, Part.STRIDE * 4, 0)
                        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)
                    }
                    if (!transparent && chunk == null) depth(floorIndex, identity, floor.vertexCount)
                    if (chunk != null) worldRenderer?.drawDepth(chunk, s.distanceM, post.depthUniform("uModel"), post.depthPosition)
                    if (!transparent && s.road && s.inTunnel) depth(tunnelIndex, identity, GrandeurModel.tunnel.vertexCount)
                    if (blocks != null) {
                        GLES20.glUniformMatrix4fv(post.depthUniform("uModel"), 1, false, cityTransform(blocks, s), 0)
                        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cityBuffer[0])
                        GLES20.glVertexAttribPointer(post.depthPosition, 3, GLES20.GL_FLOAT, false, Part.STRIDE * 4, 0)
                        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, blocks.vertexCount)
                    }
                    for (i in model.parts.indices) {
                        val st = styles[i]
                        if (st.visible && st.alpha >= 0.9f) depth(i, transformFor(model.parts[i], s), model.parts[i].vertexCount)
                    }
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                }, p, sunPos, focus, opaque = !transparent, dofScale = if (chunk != null) 0.22f else 1f) // 실제 세계는 멀리까지 선명하게
            }
            return chunk != null
        }

        /** 화면에 그린 결과를 비트맵으로(위아래 뒤집어 맞춘다). 작은 오프스크린 그림용. */
        fun read(w: Int, h: Int): Bitmap {
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            buf.position(0)
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(buf)
            val flip = android.graphics.Matrix().apply { preScale(1f, -1f) }
            return Bitmap.createBitmap(raw, 0, 0, w, h, flip, false).also { if (it !== raw) raw.recycle() }
        }

        private fun Vec3.distanceSquared(o: Vec3) = (x - o.x) * (x - o.x) + (y - o.y) * (y - o.y) + (z - o.z) * (z - o.z)

        private fun transformFor(p: Part, s: VehicleScene): FloatArray =
            SceneLook.wheelTransform(model, p, s.distanceM) ?: identity  // 커튼은 민범 방식(uReveal 로 올라오는 만큼 보이기)

        private val shades = ShadeMotion(model.parts)
        val shadesMoving get() = shades.moving

        private fun bindPart(index: Int, transform: FloatArray) = bindBuffer(buffers[index], transform)

        private fun bindBuffer(buffer: Int, transform: FloatArray) {
            GLES20.glUniformMatrix4fv(u("uModel"), 1, false, transform, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
            val stride = Part.STRIDE * 4
            GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, stride, 0)
            GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 12)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, stride, 24)
            GLES20.glVertexAttribPointer(aAo, 2, GLES20.GL_FLOAT, false, stride, Part.AO * 4)
        }

        private fun drawPart(index: Int, st: com.example.hyundai_sun.model3d.PartStyle, s: VehicleScene, look: SceneLook) {
            val p = parts[index]
            val m = look.material(p, st, hasScreen, hasCluster)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[if (p.name == "cluster") 1 else 0])
            GLES20.glUniform3f(u("uColor"), m.color[0], m.color[1], m.color[2])
            GLES20.glUniform3f(u("uInside"), m.inside[0], m.inside[1], m.inside[2])
            GLES20.glUniform1f(u("uInsideKind"), m.insideKind)
            GLES20.glUniform1f(u("uAlpha"), st.alpha)
            GLES20.glUniform1f(u("uKind"), m.kind)
            GLES20.glUniform1f(u("uCoat"), m.coat)
            GLES20.glUniform1f(u("uCabin"), st.cabinLight.toFloat())
            GLES20.glUniform4f(u("uHi"), m.highlight[0], m.highlight[1], m.highlight[2], st.highlightAmount)
            GLES20.glUniform1f(u("uReflect"), st.reflect)
            GLES20.glUniform1f(u("uEmit"), m.emit)
            GLES20.glUniform1f(u("uTex"), m.texture)
            GLES20.glUniform1f(u("uQuilt"), m.quilt)
            val curtain = curtainIndex(p.name)
            if (curtain >= 0) GLES20.glUniform2f(u("uReveal"), 1f - raise[curtain], if (curtain == 2) 1f else 0f) else GLES20.glUniform2f(u("uReveal"), 0f, 0f)
            val c = centres[index]
            GLES20.glUniform3f(u("uCenter"), c.x.toFloat(), c.y.toFloat(), c.z.toFloat())
            bindPart(index, transformFor(p, s))
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, p.vertexCount)
        }

        // 건물 상자: 한 버퍼에 담아 한 번에 그린다. 새로 고른 건물이 오면 다시 올린다.
        private val cityBuffer = IntArray(1).also { GLES20.glGenBuffers(1, it, 0) }
        private var cityUploaded: CityBlocks? = null
        private val cityMatrix = Mat4.identity()
        private val cityColor = SceneLook.linear(CITY_COLOR)

        /** 건물을 만든 기준 위치에서 지금 위치까지 앞뒤로 옮긴다. */
        private fun cityTransform(blocks: CityBlocks, s: VehicleScene): FloatArray {
            cityMatrix[12] = (blocks.anchorM - s.distanceM).toFloat()
            return cityMatrix
        }

        private fun drawCity(blocks: CityBlocks, s: VehicleScene) {
            if (cityUploaded !== blocks) {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cityBuffer[0])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, blocks.vertices.size * 4, direct(blocks.vertices), GLES20.GL_STATIC_DRAW)
                cityUploaded = blocks
            }
            // 무광 재질(햇빛 받는 면은 밝고 반대 면은 어둡게)
            GLES20.glUniform3f(u("uColor"), cityColor[0], cityColor[1], cityColor[2])
            GLES20.glUniform3f(u("uInside"), cityColor[0], cityColor[1], cityColor[2])
            GLES20.glUniform1f(u("uInsideKind"), Kind.MATTE.ordinal.toFloat())
            GLES20.glUniform1f(u("uAlpha"), 1f)
            GLES20.glUniform1f(u("uKind"), Kind.MATTE.ordinal.toFloat())
            GLES20.glUniform1f(u("uCoat"), 0f)
            GLES20.glUniform1f(u("uCabin"), 0f)
            GLES20.glUniform4f(u("uHi"), 0f, 0f, 0f, 0f)
            GLES20.glUniform1f(u("uReflect"), 0f)
            GLES20.glUniform1f(u("uEmit"), 0f)
            GLES20.glUniform1f(u("uTex"), 0f)
            GLES20.glUniform1f(u("uQuilt"), 0f)
            bindBuffer(cityBuffer[0], cityTransform(blocks, s))
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, blocks.vertexCount)
        }

        private var worldRenderer: WorldRenderer? = null
        /** 내비 카메라가 지하차도 안 시점으로 옮겨 간 정도 (0 = 위, 1 = 굴 안). */
        private var tunnelBlend = 0.0

        /**
         * 주행(내비) 화면 + 바깥 세계가 있을 때: 내비처럼 차 뒤 높은 곳에서 길 앞쪽을 멀리 내려다본다
         * (기본 NAVIGATION 카메라는 차 바로 뒤 7 m 에 붙어 시야가 좁다). model3d 의 카메라 정의는 건드리지 않는다.
         */
        private fun navigationRig(s: VehicleScene, width: Int, height: Int, inset: Inset, world: World?): Pair<Rig, FloatArray>? {
            if (s.camera != com.example.hyundai_sun.model3d.Camera.NAVIGATION || !s.road || world?.chunk == null) return null
            val w = width.coerceAtLeast(1).toDouble()
            val h = height.coerceAtLeast(1).toDouble()
            val l = (inset.left / w).coerceIn(0.0, 0.6)
            val t = (inset.top / h).coerceIn(0.0, 0.6)
            val r = (inset.right / w).coerceIn(0.0, 0.6)
            val b = (inset.bottom / h).coerceIn(0.0, 0.6)
            val free = (w / h) * (1 - l - r) / (1 - t - b)
            // 지하차도 앞뒤에서는 천장 밑으로 내려와 굴 안을 뒤에서 본다 (입구 80 m 앞부터 서서히).
            // 목표는 거리로 정한다 (입구 앞부터 서서히). 순간 이동(구간 건너뛰기) 때만 프레임당 한계로 부드럽게.
            tunnelBlend += (world.tunnelView(s.distanceM) - tunnelBlend).coerceIn(-0.04, 0.04)
            // 산 터널: 높은 내비 시점은 터널 천장 위라 굴이 안 보인다. 터널 안(천장 아래)으로 카메라를 내린다
            val bore = world.chunk?.boreBlend(s.distanceM) ?: 0.0
            val rig = if (bore > tunnelBlend) {
                val k = bore
                fun mix(x: Double, y: Double) = x + (y - x) * k
                Rig(Vec3(mix(-19.0, -12.5), 0.0, mix(11.5, 4.4)), Vec3(mix(25.0, 40.0), 0.0, mix(0.0, 1.6)), Vec3(0.0, 0.0, 1.0), mix(52.0, 62.0), near = 0.3, far = 420.0)
            } else {
                val k = tunnelBlend
                fun mix(a: Double, b: Double) = a + (b - a) * k
                Rig(Vec3(mix(-19.0, -8.5), 0.0, mix(11.5, 3.1)), Vec3(mix(25.0, 30.0), 0.0, mix(0.0, 1.4)), Vec3(0.0, 0.0, 1.0),
                    mix(52.0, 62.0), near = 0.3, far = 420.0)
            }
            return rig to Mat4.multiply(CameraRig.frame(l, t, r, b), rig.viewProjection(free))
        }

        /** 세계의 먼 부분(산·하늘)용 투영: 같은 리그에 near/far 만 넓힌다. 차는 원래 투영으로 그 위에 그린다. */
        private fun farViewProjection(rig: Rig, width: Int, height: Int, inset: Inset): FloatArray {
            val w = width.coerceAtLeast(1).toDouble()
            val h = height.coerceAtLeast(1).toDouble()
            val l = (inset.left / w).coerceIn(0.0, 0.6)
            val t = (inset.top / h).coerceIn(0.0, 0.6)
            val r = (inset.right / w).coerceIn(0.0, 0.6)
            val b = (inset.bottom / h).coerceIn(0.0, 0.6)
            val free = (w / h) * (1 - l - r) / (1 - t - b)
            return Mat4.multiply(CameraRig.frame(l, t, r, b), rig.copy(near = 8.0, far = 7000.0).viewProjection(free))
        }

        fun release() {
            worldRenderer?.release()
            post.destroy()
            GLES20.glDeleteBuffers(buffers.size, buffers, 0)
            GLES20.glDeleteBuffers(1, cityBuffer, 0)
            GLES20.glDeleteTextures(2, texture, 0)
            GLES20.glDeleteProgram(program)
        }

    }

    companion object {
        /** 건물 벽 색(밝은 회색). 2D 주행 화면의 건물 색과 맞춘다. */
        private const val CITY_COLOR = 0xD3D8DF
        /** 싼타페 모델: APK 에 구워 둔 파일을 쓰고(없거나 낡았으면 직접 만든다) 백그라운드에서 미리 읽는다. */
        fun useSantaFe(context: Context) {
            registerSantaFe(context)
            SantaFeModel.prepareAsync()
        }

        /**
         * 싼타페 모델을 앱에 들어 있는 파일에서 읽도록 알려 둔다 (읽기는 처음 쓸 때). 이걸 하기 전에 누가 모델을 쓰면
         * (지도 위 차 그림 등) 파일 대신 처음부터 만들어서 40초 가까이 걸렸다.
         */
        fun registerSantaFe(context: Context) {
            val assets = context.applicationContext.assets
            SantaFeModel.useBundled {
                runCatching {
                    val revision = assets.open("models/santafe.sha256").bufferedReader().use { it.readText().trim() }
                    if (revision == BuildConfig.GRANDEUR_MODEL_REVISION) ModelCache.read(GZIPInputStream(assets.open("models/santafe.mesh")))
                    else { Log.w("SantaFeModel", "bundled revision $revision != ${BuildConfig.GRANDEUR_MODEL_REVISION}"); null }
                }.onFailure { Log.w("SantaFeModel", "bundled read failed", it) }.getOrNull()
            }
        }

        internal fun link(vertex: String, fragment: String): Int {
            fun compile(type: Int, source: String): Int {
                val shader = GLES20.glCreateShader(type)
                GLES20.glShaderSource(shader, source)
                GLES20.glCompileShader(shader)
                val result = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, result, 0)
                if (result[0] == 0) {
                    val log = GLES20.glGetShaderInfoLog(shader)
                    GLES20.glDeleteShader(shader)
                    error("Shader compile failed: $log")
                }
                return shader
            }
            val v = compile(GLES20.GL_VERTEX_SHADER, vertex)
            val f = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, v)
            GLES20.glAttachShader(p, f)
            GLES20.glLinkProgram(p)
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            val result = IntArray(1)
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, result, 0)
            check(result[0] != 0) { GLES20.glGetProgramInfoLog(p) }
            return p
        }

        /**
         * 오프스크린으로 여러 장 그려 비트맵(premultiplied, 배경 투명)으로 돌려준다. 지도 위 차 그림처럼 각도가 고정된 작은 그림용.
         * GL 문맥 하나에서 모델을 한 번만 올리고, 2배로 그려 줄여(계단 현상 제거) 결과를 메인 스레드로 넘긴다. 실패하면 빈 목록.
         */
        fun snapshot(scene: VehicleScene, shots: List<Shot>, done: (List<Bitmap>) -> Unit) {
            Thread({
                val bitmaps = runCatching { offscreen(scene, shots) }
                    .onFailure { Log.e("GrandeurGL", "Snapshot failed", it) }.getOrDefault(emptyList())
                android.os.Handler(android.os.Looper.getMainLooper()).post { done(bitmaps) }
            }, "Grandeur-snapshot").start()
        }

        private fun offscreen(scene: VehicleScene, shots: List<Shot>): List<Bitmap> {
            scene.vehicle.model // 준비될 때까지 이 스레드에서 기다린다
            val pw = shots.maxOf { it.width } * 2
            val ph = shots.maxOf { it.height } * 2
            val display = DisplayPool.acquire()
            var context = EGL14.EGL_NO_CONTEXT
            var surface = EGL14.EGL_NO_SURFACE
            try {
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                val attributes = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_DEPTH_SIZE, 24, EGL14.EGL_STENCIL_SIZE, 8, EGL14.EGL_NONE,
                )
                check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) { "No pbuffer config" }
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
                surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, pw, EGL14.EGL_HEIGHT, ph, EGL14.EGL_NONE), 0)
                check(context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) { "Pbuffer failed" }
                check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "make current failed" }
                val renderer = Renderer(stencil = true, model = scene.vehicle.model)
                try {
                    return shots.map { shot ->
                        val w = shot.width * 2
                        val h = shot.height * 2
                        val vp = Mat4.multiply(shot.rig.projection(w.toDouble() / h), shot.rig.view())
                        renderer.draw(shot.scene ?: scene, w, h, 0, Inset.NONE, camera = shot.rig to vp, lens = false)
                        val big = renderer.read(w, h)
                        Bitmap.createScaledBitmap(big, shot.width, shot.height, true).also { if (it !== big) big.recycle() }
                    }
                } finally {
                    renderer.release()
                }
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                DisplayPool.release()
            }
        }
    }

    /** 오프스크린 한 장: 카메라와 크기(px). */
    /** @param scene 이 장만 다른 장면(도장 등)으로 그릴 때. 없으면 snapshot 의 장면. */
    data class Shot(val rig: Rig, val width: Int, val height: Int, val scene: VehicleScene? = null)
}
