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
 * 스마트 비전 루프는 위에서 본 지붕 도식(2열 × 3행)을 눌러 구역마다 투명/불투명, 후석 블라인드는 알약 칩, 앰비언트는 색 점.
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

        section("스마트 비전 루프", roofCount)
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(caption().apply { text = "햇빛이 드는 구역만 자동으로 불투명"; }, LayoutParams(0, -2, 1f))
            addView(autoSwitch, LayoutParams(-2, dp(40)))
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val map = LinearLayout(context).apply { orientation = HORIZONTAL }
        val rows = LinearLayout(context).apply { orientation = VERTICAL }
        listOf("앞", "가운데", "뒤").forEach { rows.addView(caption().apply { text = it; gravity = Gravity.END or Gravity.CENTER_VERTICAL }, LayoutParams(dp(34), 0, 1f)) }
        map.addView(rows, LayoutParams(dp(34), dp(162)).apply { marginEnd = dp(10) })
        map.addView(roof, LayoutParams(0, dp(162), 1f))
        addView(map)
        val quick = LinearLayout(context).apply { orientation = HORIZONTAL }
        quick.addView(pill("모두 투명") { auto = false; set(current.copy(clearRoof = RoofZone.entries.toSet())) }, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })
        quick.addView(pill("모두 불투명") { auto = false; set(current.copy(clearRoof = emptySet())) }, LayoutParams(0, dp(36), 1f))
        addView(quick, LayoutParams(-1, -2).apply { setMargins(dp(44), dp(10), 0, 0) })

        section("후석 블라인드", null)
        val chips = LinearLayout(context).apply { orientation = HORIZONTAL }
        listOf(Curtain.REAR_LEFT_DOOR to "왼쪽 문", Curtain.REAR_RIGHT_DOOR to "오른쪽 문", Curtain.REAR_GLASS to "뒤 유리").forEachIndexed { i, (curtain, name) ->
            val chip = pill(name) {
                val closed = current.closedCurtains.toMutableSet()
                if (!closed.add(curtain)) closed.remove(curtain)
                set(current.copy(closedCurtains = closed))
            }
            blindChips[curtain] = chip
            chips.addView(chip, LayoutParams(0, dp(44), 1f).apply { if (i < 2) marginEnd = dp(8) })
        }
        addView(chips)

        section("앰비언트", ambientName)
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
        roofCount.text = (if (auto) "자동 · " else "수동 · ") + "투명 ${current.clearRoof.size} / 6"
        autoSwitch.on = auto
        roof.invalidate()
        roof.contentDescription = "스마트 비전 루프, 투명 ${current.clearRoof.size}구역"
        for ((curtain, chip) in blindChips) {
            val closed = curtain in current.closedCurtains
            chip.background = round(if (closed) IconButton.INK else SURFACE, 22)
            chip.setTextColor(if (closed) 0xFFFFFFFF.toInt() else IconButton.INK)
            chip.isSelected = closed
            chip.contentDescription = "${curtain.label} 블라인드 ${if (closed) "닫힘" else "열림"}"
        }
        ambientName.text = AMBIENT.firstOrNull { it.second == ambient }?.first ?: ""
        dots.forEach { (rgb, v) -> v.isSelected = rgb == ambient; v.invalidate() }
    }

    /** 위에서 본 지붕: 검은 틀 안에 2열 × 3행 유리. 투명 구역은 하늘색, 불투명은 짙은 회색. */
    private inner class RoofMap : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; textSize = sp(13f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val rect = RectF()
        private val cells = Array(6) { RectF() }

        init {
            isClickable = true; isFocusable = true
        }

        private fun zone(row: Int, left: Boolean) = RoofZone.entries.first { it.row == row && it.left == left }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            p.shader = null; p.color = IconButton.INK
            rect.set(0f, 0f, w, h)
            c.drawRoundRect(rect, dp(22).toFloat(), dp(22).toFloat(), p)
            val pad = dp(6).toFloat()
            val gap = dp(4).toFloat()
            val cw = (w - 2 * pad - gap) / 2
            val ch = (h - 2 * pad - 2 * gap) / 3
            for (row in 0..2) for (col in 0..1) {
                // 화면 왼쪽 열 = 차 왼쪽(운전석) 구역
                val z = zone(row, col == 0)
                val clear = z in current.clearRoof
                val cell = cells[row * 2 + col]
                cell.set(pad + col * (cw + gap), pad + row * (ch + gap), pad + col * (cw + gap) + cw, pad + row * (ch + gap) + ch)
                p.shader = if (clear) LinearGradient(0f, cell.top, 0f, cell.bottom, 0xFFCFE4F6.toInt(), 0xFFA9CBEA.toInt(), Shader.TileMode.CLAMP) else null
                p.color = if (clear) 0xFFFFFFFF.toInt() else 0xFF2A2F37.toInt()
                val rr = dp(if (row == 0) 14 else 10).toFloat()
                c.drawRoundRect(cell, rr, rr, p)
                if (row == 0) {
                    // 앞줄 바깥 위 모서리만 더 둥글게(지붕 앞 끝): 아래쪽 모서리를 덮어 보통 반지름으로
                    val small = dp(10).toFloat()
                    rect.set(cell.left, cell.centerY(), cell.right, cell.bottom)
                    c.drawRoundRect(rect, small, small, p)
                }
                if (clear) {
                    t.color = 0xFF1E3C6E.toInt()
                    c.drawText("투명", cell.centerX(), cell.centerY() - (t.ascent() + t.descent()) / 2, t)
                }
            }
            p.shader = null
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val i = cells.indexOfFirst { it.contains(e.x, e.y) }
                if (i >= 0) {
                    val z = zone(i / 2, i % 2 == 0)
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
