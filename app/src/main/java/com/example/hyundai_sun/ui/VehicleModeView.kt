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
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.cabin.SunCareAction
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.VehicleScene
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.roundToInt

/**
 * 차량 시각 모드 전체 화면(대시보드 캡처 대상 밖).
 * 왼쪽 위: 속도·기어 + 차 이름·시각. 오른쪽 위: 닫기. 아래: 지금 권고 한 줄, 시점 탭 + 차광 미리보기 + 일시정지.
 * 웹 미리보기(tools/web-preview/app.html?screen=visual)와 같은 배치다.
 */
class VehicleModeView(context: Context, val close: () -> Unit, val pause: () -> Unit) : FrameLayout(context) {
    val renderer = GrandeurView(context)
    var camera = Camera.CHASE
    var protection = false
    var orbit = 0f
    private val cameras = listOf(Camera.CHASE, Camera.DRIVER, Camera.CABIN)

    private val speedText = text(44f, R.color.ivi_text_primary, "sans-serif-light").apply {
        includeFontPadding = false; fontFeatureSettings = "tnum"
    }
    private val subtitle = text(13f, R.color.ivi_text_secondary).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val adviceDot = View(context)
    private val adviceText = text(15f, R.color.ivi_text_primary, "sans-serif-medium").apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val tabs = SegmentedTabs(context).apply {
        fitted = false; dark = true
        setItems(listOf("외부 추적", "운전석", "실내 전체"), dp(40), sp(15f))
        background = panel(0xE6FFFFFF.toInt(), 14)
        elevation = dp(2).toFloat()
        onSelected = { camera = cameras[it]; orbit = 0f; select(it) }
    }
    private val protectionButton = SwitchPill(context, "차광 미리보기", 15f).apply {
        setOnClickListener { protection = !protection; on = protection }
    }
    private val pauseButton = text(15f, R.color.ivi_text_primary, "sans-serif-medium").apply {
        gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0)
        background = panel(0xF2FFFFFF.toInt(), 24); elevation = dp(2).toFloat()
        isClickable = true; isFocusable = true
        setOnClickListener { pause() }
        applyPressEffect()
    }

    init {
        setBackgroundColor(0xFFE9EEF4.toInt())
        isClickable = true; isFocusable = true
        renderer.backdrop = 0xFFE9EEF4.toInt() // 도로 장면의 지평선 색
        addView(renderer, LayoutParams(-1, -1))

        // 왼쪽 위: 속도 | 차 이름·상태
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(22), dp(14))
            background = panel(0xF0FFFFFF.toInt(), 20); elevation = dp(6).toFloat()
            addView(speedText)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(13f, R.color.ivi_text_tertiary).apply { text = "km/h" })
                addView(text(13f, R.color.ivi_text_secondary, "sans-serif-medium").apply { text = "D" })
            }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, dp(22), 0) })
            addView(View(context).apply { setBackgroundColor(color(R.color.ivi_divider)) }, LinearLayout.LayoutParams(dp(1), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(18f, R.color.ivi_text_primary).apply { text = "더 뉴 그랜저"; typeface = Typeface.DEFAULT_BOLD })
                addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(20) })
        }
        addView(head, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(24), dp(24), 0, 0) })

        // 오른쪽 위: 닫기
        val closeButton = text(15f, R.color.ivi_text_primary, "sans-serif-medium").apply {
            text = "닫기"; gravity = Gravity.CENTER; setPadding(dp(22), 0, dp(22), 0)
            contentDescription = "시각 모드 닫기"
            background = panel(0xF2FFFFFF.toInt(), 24); elevation = dp(2).toFloat()
            isClickable = true; isFocusable = true
            setOnClickListener { close() }
            applyPressEffect()
        }
        addView(closeButton, LayoutParams(-2, dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(24), dp(24), 0) })

        // 아래: 권고 한 줄 + 조작 줄
        val footer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val advice = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(20), dp(12))
            background = panel(0xF0FFFFFF.toInt(), 20); elevation = dp(6).toFloat()
            addView(adviceDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) })
            addView(adviceText)
        }
        footer.addView(advice, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(16) })
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            addView(tabs, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
            addView(protectionButton, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(10) })
            addView(pauseButton, LinearLayout.LayoutParams(-2, dp(48)))
        }
        footer.addView(controls)
        footer.clipChildren = false
        addView(footer, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(24) })

        var start = 0f; var initial = 0f
        renderer.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start = event.x; initial = orbit }
                MotionEvent.ACTION_MOVE -> if (camera == Camera.CHASE) orbit = initial + (event.x - start) * 0.25f
                MotionEvent.ACTION_UP -> renderer.performClick()
            }; true
        }
        renderer.onRenderError = { adviceText.text = "3D 화면 오류 · 닫기를 눌러 주행 화면으로 돌아가세요" }
    }

    fun bind(scene: VehicleScene, speed: Float?, paused: Boolean, time: String, arrived: Boolean) {
        renderer.bind(scene.copy(camera = camera, road = true, orbit = orbit, previewProtection = protection))
        speedText.text = "${((speed ?: 0f) * 3.6f).roundToInt().coerceAtLeast(0)}"
        subtitle.text = "경로 시뮬레이션 · $time${if (arrived) " · 도착" else ""}"
        pauseButton.text = if (paused) "재생" else "일시정지"
        tabs.select(cameras.indexOf(camera))
        protectionButton.on = protection
        val actions = scene.plan.actions.filter { it.kind != SunCareAction.Kind.CLEAR }.joinToString(" · ") { it.text }
        adviceText.text = when {
            protection -> (if (actions.isBlank()) "추가 차광 권고 없음" else actions) + " · 실제 차량 제어 아님"
            actions.isBlank() -> "추가 차광 권고 없음"
            else -> actions
        }
        // 점 색: 운전자 눈부심이면 빨강, 누군가 햇빛이면 주황, 아니면 초록
        val seats = scene.cabin?.seats
        val exposures = scene.occupied.mapNotNull { seats?.get(it)?.exposure }
        val tint = when {
            !scene.sunVisible -> R.color.ivi_sun_shade
            seats?.get(Seat.DRIVER)?.exposure == SunExposure.GLARE -> R.color.ivi_sun_glare
            exposures.any { it == SunExposure.GLARE || it == SunExposure.DIRECT } -> R.color.ivi_sun_direct
            else -> R.color.ivi_sun_shade
        }
        adviceDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(tint)) }
    }

    private fun text(sizeSp: Float, colorRes: Int, family: String = "sans-serif") = TextView(context).apply {
        textSize = sizeSp; setTextColor(color(colorRes)); typeface = Typeface.create(family, Typeface.NORMAL)
    }
    private fun panel(c: Int, radiusDp: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(radiusDp).toFloat() }
    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity
}
