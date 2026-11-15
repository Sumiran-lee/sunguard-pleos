package com.example.hyundai_sun.auto

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.PopupWindow
import android.widget.TextView
import com.example.hyundai_sun.MainActivity
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 안드로이드 오토 차 화면(Surface) 위에 앱 전용 가상 화면을 만들고, 앱의 기존 화면(메인·주행·주차·촬영)을 그 위에서 그대로 돌린다.
 * 차 화면의 터치(누르기·끌기·확대)는 그 화면의 맨 위 창(팝업 또는 액티비티)으로 넘긴다.
 *
 * 순서: 가상 화면 생성 → 안내 판(Presentation)을 띄워 앱 창이 보이는 상태를 만든 뒤 → 메인 화면을 그 화면에 띄운다.
 * 일정 시간 안에 메인 화면이 그 화면에 붙지 않으면 [onFailed] 로 알린다(차 화면은 3D 전용 화면으로 바뀐다).
 */
class AppDisplay(private val context: Context) {

    var onFailed: ((String) -> Unit)? = null
    var onReady: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var display: VirtualDisplay? = null
    private var splash: Presentation? = null
    private var width = 0
    private var height = 0
    private var surface: Surface? = null

    val displayId: Int get() = display?.display?.displayId ?: -1
    val ready: Boolean get() = top() != null

    /** 차 화면을 붙인다. 가상 화면이 이미 있으면(모드 전환 뒤) 화면만 다시 잇는다. */
    fun attach(surface: Surface, width: Int, height: Int, dpi: Int) {
        Tracker.install(context)
        this.surface = surface
        val existing = display
        if (existing != null) {
            existing.surface = surface
            if (this.width != width || this.height != height) existing.resize(width, height, density(width, height))
            this.width = width; this.height = height
            // 지난번에 앱 화면을 못 띄웠으면 다시 해 본다
            if (top() == null) { showSplash(); handler.postDelayed({ launchHome() }, 400) }
            return
        }
        this.width = width; this.height = height
        val manager = context.getSystemService(DisplayManager::class.java)
        val created = runCatching {
            manager.createVirtualDisplay("SunGuardAuto", width, height, density(width, height), surface, 0)
        }.onFailure { Log.e(TAG, "virtual display failed", it) }.getOrNull()
        if (created == null) { onFailed?.invoke("가상 화면을 만들지 못했습니다"); return }
        display = created
        Log.i(TAG, "virtual display ${created.display.displayId} ${width}x$height dpi=${density(width, height)} (car dpi $dpi)")
        showSplash()
        // 안내 판이 화면에 실제로 나온 뒤(앱 창이 보이는 상태) 메인 화면을 띄운다
        handler.postDelayed({ launchHome() }, 400)
    }

    /** 차 화면을 잠시 떼어 낸다(3D 전용 모드로 바꿀 때). 앱 화면은 그대로 살아 있다. */
    fun detachSurface() {
        display?.surface = null
        surface = null
    }

    /** 차 화면에서 오토 버튼이 늘 덮는 테두리(px). 앱 화면 내용을 그 안쪽으로 줄여 버튼에 가리지 않게 한다. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        Tracker.insets.set(left, top, right, bottom)
        Tracker.applyInsets()
    }

    /** 오토 연결이 끝났을 때: 그 화면의 앱 화면을 닫고 가상 화면을 없앤다. */
    fun release() {
        handler.removeCallbacksAndMessages(null)
        dismissSplash()
        val id = displayId
        Tracker.activities.filter { Tracker.displayOf(it) == id }.forEach { runCatching { it.finishAndRemoveTask() } }
        display?.release()
        display = null
        surface = null
    }

    /** 처음부터: 그 화면의 앱 화면을 닫고 메인 화면을 다시 띄운다. */
    fun home() {
        val id = displayId
        if (id < 0) return
        Tracker.activities.filter { Tracker.displayOf(it) == id }.forEach { runCatching { it.finish() } }
        handler.postDelayed({ launchHome() }, 150)
    }

    fun back() {
        Tracker.popupOn(displayId)?.let { runCatching { it.dismiss() }; return }
        val activity = top() ?: return
        if (activity is MainActivity && activity.isTaskRoot) return // 맨 처음 화면은 닫지 않는다
        @Suppress("DEPRECATION")
        if (activity is androidx.activity.ComponentActivity) activity.onBackPressedDispatcher.onBackPressed() else activity.onBackPressed()
    }

    private fun launchHome() {
        val id = displayId
        if (id < 0) return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .putExtra(EXTRA_AUTO, true)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(id)
        val started = runCatching { context.startActivity(intent, options.toBundle()) }
            .onFailure { Log.e(TAG, "launch on display $id failed", it) }.isSuccess
        if (!started) { onFailed?.invoke("앱 화면을 차 화면에 띄우지 못했습니다"); return }
        // 메인 화면이 이 화면에 붙었는지 확인한다(백그라운드 실행 제한 등으로 조용히 막히는 경우)
        var waited = 0
        handler.post(object : Runnable {
            override fun run() {
                if (top() != null) { dismissSplash(); onReady?.invoke(); return }
                waited += 250
                if (waited >= LAUNCH_TIMEOUT_MS) {
                    Log.w(TAG, "activity did not appear on display $id")
                    onFailed?.invoke("앱 화면이 차 화면에 열리지 않았습니다. 휴대폰 설정에서 이 앱의 '다른 앱 위에 표시'를 허용해 주세요")
                    return
                }
                handler.postDelayed(this, 250)
            }
        })
    }

    private fun top(): Activity? = Tracker.topOn(displayId)

    private fun showSplash() {
        val d = display?.display ?: return
        splash = runCatching {
            Presentation(context, d).apply {
                setContentView(TextView(this.context).apply {
                    text = "선가드"
                    textSize = 34f
                    setTextColor(Color.parseColor("#15181D"))
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.parseColor("#F2F3F5"))
                })
                show()
            }
        }.onFailure { Log.w(TAG, "splash failed", it) }.getOrNull()
    }

    private fun dismissSplash() {
        runCatching { splash?.dismiss() }
        splash = null
    }

    // ---- 터치 ----

    private var dragging = false
    private var dragX = 0f
    private var dragY = 0f
    private var downTime = 0L
    private val endDrag = Runnable { finishDrag() }

    /** 차 화면을 한 번 눌렀다 뗐다. */
    fun click(x: Float, y: Float) {
        finishDrag()
        val now = SystemClock.uptimeMillis()
        if (!sendTouch(MotionEvent.ACTION_DOWN, now, now, x, y)) return
        handler.postDelayed({ sendTouch(MotionEvent.ACTION_UP, now, SystemClock.uptimeMillis(), x, y) }, 60)
        dragX = x; dragY = y
    }

    /** 차 화면을 끌었다(지난번보다 [dx],[dy] 만큼 반대 방향으로 이동, 안드로이드 스크롤 규칙). */
    fun scroll(dx: Float, dy: Float) {
        val now = SystemClock.uptimeMillis()
        if (!dragging) {
            if (dragX == 0f && dragY == 0f) { dragX = width / 2f; dragY = height / 2f }
            downTime = now
            if (!sendTouch(MotionEvent.ACTION_DOWN, downTime, now, dragX, dragY)) return
            dragging = true
        }
        dragX = (dragX - dx).coerceIn(0f, width - 1f)
        dragY = (dragY - dy).coerceIn(0f, height - 1f)
        sendTouch(MotionEvent.ACTION_MOVE, downTime, now, dragX, dragY)
        handler.removeCallbacks(endDrag)
        handler.postDelayed(endDrag, 160)
    }

    private fun finishDrag() {
        handler.removeCallbacks(endDrag)
        if (!dragging) return
        dragging = false
        sendTouch(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), dragX, dragY)
    }

    /** 두 손가락 확대·축소: 초점 둘레 두 점을 벌리거나 모은다. */
    fun scale(focusX: Float, focusY: Float, factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        finishDrag()
        val start = 120f
        val end = (start * factor).coerceIn(20f, min(width, height) / 2f)
        val t0 = SystemClock.uptimeMillis()
        val steps = 6
        fun points(span: Float) = floatArrayOf(focusX - span, focusY, focusX + span, focusY)
        val target = target(focusX, focusY) ?: return
        fun send(action: Int, time: Long, span: Float, count: Int) {
            val p = points(span)
            val props = Array(count) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { x = p[i * 2] - target.second; y = p[i * 2 + 1] - target.third; pressure = 1f; size = 1f } }
            val e = MotionEvent.obtain(t0, time, action, count, props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            target.first(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, t0, start, 1)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), t0, start, 2)
        for (k in 1..steps) {
            val span = start + (end - start) * k / steps
            handler.postDelayed({ send(MotionEvent.ACTION_MOVE, t0 + k * 16L, span, 2) }, k * 16L)
        }
        handler.postDelayed({
            send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), t0 + (steps + 1) * 16L, end, 2)
            send(MotionEvent.ACTION_UP, t0 + (steps + 2) * 16L, end, 1)
        }, (steps + 1) * 16L)
    }

    /** (보낼 곳, 그 창의 왼쪽, 위쪽). 팝업이 떠 있으면 팝업, 아니면 맨 위 액티비티. */
    private fun target(x: Float, y: Float): Triple<(MotionEvent) -> Unit, Float, Float>? {
        val popup = Tracker.popupOn(displayId)
        if (popup != null) {
            val root = popup.contentView?.rootView
            if (root != null) {
                val at = IntArray(2); root.getLocationOnScreen(at)
                val inside = Rect(at[0], at[1], at[0] + root.width, at[1] + root.height).contains(x.roundToInt(), y.roundToInt())
                if (inside) return Triple({ e: MotionEvent -> root.dispatchTouchEvent(e); Unit }, at[0].toFloat(), at[1].toFloat())
                // 팝업 바깥을 누르면 닫는다(실제 터치와 같게)
                return Triple({ e: MotionEvent -> if (e.actionMasked == MotionEvent.ACTION_DOWN) runCatching { popup.dismiss() }; Unit }, 0f, 0f)
            }
        }
        val activity = top() ?: return null
        val decor = activity.window?.decorView ?: return null
        val at = IntArray(2); decor.getLocationOnScreen(at)
        return Triple({ e: MotionEvent -> activity.dispatchTouchEvent(e); Unit }, at[0].toFloat(), at[1].toFloat())
    }

    private var touchTarget: Triple<(MotionEvent) -> Unit, Float, Float>? = null

    private fun sendTouch(action: Int, down: Long, time: Long, x: Float, y: Float): Boolean {
        // 한 번의 누름(DOWN~UP)은 처음 고른 창으로 끝까지 보낸다
        if (action == MotionEvent.ACTION_DOWN) touchTarget = target(x, y)
        val t = touchTarget ?: return false
        val e = MotionEvent.obtain(down, time, action, x - t.second, y - t.third, 0)
        e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        runCatching { t.first(e) }.onFailure { Log.w(TAG, "touch failed", it) }
        e.recycle()
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touchTarget = null
        return true
    }

    /**
     * 태블릿 화면(가로 1280dp × 세로 720dp 이상)에 맞춰 만든 배치가 그대로 들어가게 밀도를 정한다.
     * 예: 800×480 → 100dpi(1280×768dp), 1920×720 → 160dpi(1920×720dp).
     */
    private fun density(w: Int, h: Int): Int = max(80, (160f * min(w / 1280f, h / 720f)).roundToInt())

    /** 앱의 화면·팝업이 어느 화면에 떠 있는지 기억한다. */
    object Tracker : Application.ActivityLifecycleCallbacks {
        private var installed = false
        val activities = mutableListOf<Activity>()
        private val resumed = mutableListOf<Activity>()
        private val popups = mutableListOf<Pair<PopupWindow, Int>>()

        fun install(context: Context) {
            if (installed) return
            installed = true
            (context.applicationContext as Application).registerActivityLifecycleCallbacks(this)
        }

        @Suppress("DEPRECATION")
        fun displayOf(activity: Activity): Int = runCatching {
            if (Build.VERSION.SDK_INT >= 30) activity.display?.displayId ?: -1 else activity.windowManager.defaultDisplay.displayId
        }.getOrDefault(-1)

        /** 차 화면 앱 내용의 안쪽 여백(오토 버튼 자리). */
        val insets = Rect()

        fun applyInsets() = activities.forEach { applyInsets(it) }

        private fun applyInsets(activity: Activity) {
            if (displayOf(activity) <= 0) return
            val content = activity.findViewById<View>(android.R.id.content) ?: return
            content.setPadding(insets.left, insets.top, insets.right, insets.bottom)
        }

        fun topOn(id: Int): Activity? {
            if (id < 0) return null
            return resumed.lastOrNull { displayOf(it) == id } ?: activities.lastOrNull { displayOf(it) == id && !it.isFinishing }
        }

        /** 팝업을 띄울 때 알린다(차 화면의 터치를 팝업으로 넘기려고). */
        fun popupShown(popup: PopupWindow, anchor: View) {
            val id = runCatching { anchor.display?.displayId ?: -1 }.getOrDefault(-1)
            popups.removeAll { it.first === popup }
            popups.add(popup to id)
        }

        fun popupOn(id: Int): PopupWindow? {
            popups.removeAll { !it.first.isShowing }
            return popups.lastOrNull { it.second == id }?.first
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            activities.add(activity)
            // 차 화면에 띄운 화면은 휴대폰이 잠겨 있어도 보이게 한다
            if (displayOf(activity) > 0 && Build.VERSION.SDK_INT >= 27) activity.setShowWhenLocked(true)
        }
        override fun onActivityResumed(activity: Activity) { resumed.remove(activity); resumed.add(activity); applyInsets(activity) }
        override fun onActivityPaused(activity: Activity) { resumed.remove(activity) }
        override fun onActivityDestroyed(activity: Activity) { activities.remove(activity); resumed.remove(activity) }
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    companion object {
        private const val TAG = "SunGuardAuto"
        private const val LAUNCH_TIMEOUT_MS = 4000
        /** 차 화면에서 띄운 메인 화면 표시. */
        const val EXTRA_AUTO = "sunguard.auto"
    }
}
