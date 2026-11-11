package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.model3d.AMBIENT_WHITE
import kotlin.math.roundToInt

/**
 * 시각 모드의 실내 설정 시트(화면에 그린 실내만 바뀐다. 실제 차량 제어 아님).
 * 스마트 비전 루프는 실차 설정 화면처럼 세로 루프 그림(앞→뒤 가로 띠 6줄)과 '모두 투명하게/불투명하게',
 * 전동 커튼(후석 도어 좌우·후면)은 알약 칩, 앰비언트 무드램프는 색 점.
 * 웹 미리보기(tools/web-preview/app.html?screen=visual&settings=1)와 같은 배치다.
 */
class CabinControlsView(context: Context, private val changed: (SunShades, Int, Boolean) -> Unit) : LinearLayout(context) {
    private var current = SunShades.NONE
    private var ambient = AMBIENT_WHITE
    /** 루프 자동(햇빛 드는 구역만 불투명). 지붕 칸이나 모두 투명/불투명을 누르면 수동이 된다. */
    private var auto = true
    private var rendered = false
    private val autoSwitch = SwitchPill(context, "자동", 14f, flat = true).apply {
        setOnClickListener { auto = !auto; refresh(); changed(current, ambient, auto) }
    }
    private val roofCount = caption()
    private val ambientName = caption()
    private val roof = RoofMap()
    private val blindChips = linkedMapOf<Curtain, TextView>()
    private val dots = ArrayList<Pair<Int, View>>()

    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(16))
        background = GradientDrawable().apply { setColor(0xF2FFFFFF.toInt()); cornerRadius = dp(24).toFloat() }
        elevation = dp(8).toFloat()
        addView(text("실내", 20f, IconButton.INK, bold = true))

        // 스마트 비전 루프: 차 설정 화면처럼 왼쪽 세로 루프 그림(가로 띠 6줄), 오른쪽 '모두 투명하게 / 모두 불투명하게'
        section("스마트 비전 루프", roofCount)
        val roofRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        roofRow.addView(roof, LayoutParams(dp(124), dp(196)).apply { marginEnd = dp(16) })
        val side = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        side.addView(pill("모두 투명하게") { auto = false; set(current.copy(clearRoof = RoofZone.entries.toSet())) }, LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })
        side.addView(pill("모두 불투명하게") { auto = false; set(current.copy(clearRoof = emptySet())) }, LayoutParams(-1, dp(44)).apply { bottomMargin = dp(14) })
        side.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(caption().apply { text = "빛에 따라\n자동"; setLineSpacing(0f, 1.1f) }, LayoutParams(0, -2, 1f))
            addView(autoSwitch, LayoutParams(-2, dp(40)))
        })
        roofRow.addView(side, LayoutParams(0, -2, 1f))
        addView(roofRow)
        addView(caption().apply { text = "줄을 눌러 하나씩 바꿀 수 있어요" ; textSize = 12f }, LayoutParams(-1, -2).apply { topMargin = dp(8) })

        section("전동 커튼", null)
        val chips = LinearLayout(context).apply { orientation = HORIZONTAL }
        listOf(Curtain.REAR_LEFT_DOOR to "왼쪽 도어", Curtain.REAR_RIGHT_DOOR to "오른쪽 도어", Curtain.REAR_GLASS to "후면").forEachIndexed { i, (curtain, name) ->
            val chip = pill(name) {
                val closed = current.closedCurtains.toMutableSet()
                if (!closed.add(curtain)) closed.remove(curtain)
                set(current.copy(closedCurtains = closed))
            }
            blindChips[curtain] = chip
            chips.addView(chip, LayoutParams(0, dp(44), 1f).apply { if (i < 2) marginEnd = dp(8) })
        }
        addView(chips)

        section("앰비언트 무드램프", ambientName)
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        AMBIENT.forEachIndexed { i, (name, rgb) ->
            val dot = Dot(rgb).apply {
                contentDescription = "앰비언트 $name"
                setOnClickListener { ambient = rgb; refresh(); changed(current, ambient, auto) }
            }
            dots.add(rgb to dot)
            row.addView(dot, LayoutParams(dp(44), dp(44)))
            if (i < AMBIENT.size - 1) row.addView(View(context), LayoutParams(0, 1, 1f))
        }
        addView(row)
        addView(caption().apply {
            text = "터널에서 햇빛이 들기 10초 전, 그 방향 조명이 앰버로 먼저 밝아집니다 · 화면 미리보기"
            setLineSpacing(0f, 1.2f)
        }, LayoutParams(-1, -2).apply { topMargin = dp(16) })
        refresh()
    }

    /** @param shades 지금 화면에 적용된 상태(자동이면 자동 루프 값이 들어 있다) */
    fun update(shades: SunShades, color: Int, autoRoof: Boolean) {
        if (rendered && current == shades && ambient == color && auto == autoRoof) return
        current = shades; ambient = color; auto = autoRoof
        refresh()
    }

    private fun set(shades: SunShades) { current = shades; refresh(); changed(current, ambient, auto) }

    private fun refresh() {
        rendered = true
        roofCount.text = (if (auto) "자동 · " else "수동 · ") + "투명 ${current.clearRoof.size} / 6줄"
        autoSwitch.on = auto
        roof.invalidate()
        roof.contentDescription = "스마트 비전 루프, 6줄 중 투명 ${current.clearRoof.size}줄"
        for ((curtain, chip) in blindChips) {
            val closed = curtain in current.closedCurtains
            chip.background = round(if (closed) IconButton.INK else SURFACE, 22)
            chip.setTextColor(if (closed) 0xFFFFFFFF.toInt() else IconButton.INK)
            chip.isSelected = closed
            chip.contentDescription = "${curtain.label} ${if (closed) "닫힘" else "열림"}"
        }
        ambientName.text = AMBIENT.firstOrNull { it.second == ambient }?.first ?: ""
        dots.forEach { (rgb, v) -> v.isSelected = rgb == ambient; v.invalidate() }
    }

    /**
     * 위에서 본 루프(위가 앞). 실차 설정 화면 그림처럼 한 장의 유리에 가로 띠 6줄.
     * 불투명 = 우윳빛 무광 유리, 투명 = 하늘이 비치는 짙은 유리. 줄을 누르면 그 줄만 바뀐다.
     */
    private inner class RoofMap : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val glass = android.graphics.Path()
        private val bands = Array(RoofZone.entries.size) { RectF() }

        init {
            isClickable = true; isFocusable = true
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val frame = dp(7).toFloat()
            // 차 지붕 테두리(검은 프레임): 앞이 더 둥근 모서리
            p.shader = null; p.style = Paint.Style.FILL; p.color = 0xFF1B1E23.toInt()
            rect.set(0f, 0f, w, h)
            val outer = floatArrayOf(dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
            glass.reset(); glass.addRoundRect(rect, outer, android.graphics.Path.Direction.CW)
            c.drawPath(glass, p)
            rect.set(frame, frame, w - frame, h - frame)
            val inner = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(9).toFloat(), dp(9).toFloat(), dp(9).toFloat(), dp(9).toFloat())
            glass.reset(); glass.addRoundRect(rect, inner, android.graphics.Path.Direction.CW)
            c.save()
            c.clipPath(glass)
            val n = RoofZone.entries.size
            val bh = (h - 2 * frame) / n
            for (zone in RoofZone.entries) {
                val i = zone.row
                val b = bands[i]
                b.set(frame, frame + i * bh, w - frame, frame + (i + 1) * bh)
                val clear = zone in current.clearRoof
                p.shader = if (clear) LinearGradient(b.left, b.top, b.right, b.bottom, 0xFF55606E.toInt(), 0xFF262B33.toInt(), Shader.TileMode.CLAMP)
                else LinearGradient(b.left, b.top, b.left, b.bottom, 0xFFF7F8FA.toInt(), 0xFFE2E5EA.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(b, p)
            }
            p.shader = null
            // 투명한 줄에만 비치는 하늘 반사(대각선 하이라이트)
            p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF), floatArrayOf(0.25f, 0.42f, 0.6f), Shader.TileMode.CLAMP)
            for (zone in RoofZone.entries) if (zone in current.clearRoof) c.drawRect(bands[zone.row], p)
            p.shader = null
            // 띠 사이 이음선
            p.color = 0x33000000
            for (i in 1 until n) c.drawRect(frame, frame + i * bh - dp(1) / 2f, w - frame, frame + i * bh + dp(1) / 2f, p)
            c.restore()
            // 앞 표시
            p.color = 0xFF8E949C.toInt()
            val cx = w / 2
            val path = android.graphics.Path().apply { moveTo(cx, frame * 0.25f); lineTo(cx - dp(5), frame * 0.25f + dp(5)); lineTo(cx + dp(5), frame * 0.25f + dp(5)); close() }
            c.drawPath(path, p)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val i = bands.indexOfFirst { e.y >= it.top && e.y < it.bottom && e.x >= 0 && e.x <= width }
                if (i >= 0) {
                    val z = RoofZone.entries[i]
                    auto = false
                    val clear = current.clearRoof.toMutableSet()
                    if (!clear.add(z)) clear.remove(z)
                    set(current.copy(clearRoof = clear))
                    performClick()
                }
            }
            return true
        }

        override fun performClick(): Boolean { super.performClick(); return true }
    }

    /** 앰비언트 색 점. 고르면 바깥에 검은 고리. */
    private inner class Dot(private val rgb: Int) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { isClickable = true; isFocusable = true; applyPressEffect() }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            p.style = Paint.Style.FILL; p.color = 0xFF000000.toInt() or rgb
            c.drawCircle(cx, cy, dp(17).toFloat(), p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = 0x1A000000
            c.drawCircle(cx, cy, dp(17).toFloat(), p)
            if (isSelected) {
                p.strokeWidth = dp(2).toFloat(); p.color = IconButton.INK
                c.drawCircle(cx, cy, dp(21).toFloat(), p)
            }
        }
    }

    private fun section(title: String, value: TextView?) {
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
        head.addView(text(title, 14f, IconButton.INK, medium = true), LayoutParams(0, -2, 1f))
        value?.let { head.addView(it) }
        addView(head, LayoutParams(-1, -2).apply { setMargins(0, dp(18), 0, dp(10)) })
    }

    private fun pill(label: String, clicked: () -> Unit) = text(label, 14f, IconButton.INK, medium = true).apply {
        gravity = Gravity.CENTER
        background = round(SURFACE, 18)
        isClickable = true; isFocusable = true
        setOnClickListener { clicked() }
        applyPressEffect()
    }

    private fun caption() = text("", 13f, 0xFF9DA2AA.toInt())

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false, medium: Boolean = false) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        typeface = when {
            bold -> Typeface.DEFAULT_BOLD
            medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }

    private fun round(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    companion object {
        private const val SURFACE = 0xFFF0F2F5.toInt()

        /** 공식 앰비언트 64색 가운데 고른 6색. 앰버(오렌지)는 햇빛 예고 전용이라 뺐다. */
        val AMBIENT = listOf(
            "화이트" to AMBIENT_WHITE, "베이지" to 0xF4E8E8, "스카이 블루" to 0xB7E3FC,
            "블루" to 0x188EFC, "민트" to 0x04C7C1, "퍼플" to 0x8A25FD,
        )
    }
}
