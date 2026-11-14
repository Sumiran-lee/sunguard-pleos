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
import com.example.hyundai_sun.model3d.AMBIENT_SUN
import kotlin.math.roundToInt

/**
 * 시각 모드의 실내 설정 시트(화면에 그린 실내만 바뀐다. 실제 차량 제어 아님).
 * 스마트 비전 루프는 실차 설정 화면처럼 세로 루프 그림(앞→뒤 가로 띠 6줄)과 '모두 투명하게/불투명하게',
 * 전동 커튼(후석 도어 좌우·후면)은 알약 칩. 앰비언트 색은 고르지 않는다(햇빛 색 [AMBIENT_SUN] 고정). 설명 글 없이 단순하게.
 * 웹 미리보기(tools/web-preview/app.html?screen=visual&settings=1)와 같은 배치다.
 */
class CabinControlsView(context: Context, private val changed: (SunShades, Int, Boolean) -> Unit) : LinearLayout(context) {
    private var current = SunShades.NONE
    private var ambient = AMBIENT_SUN
    /** 루프 자동(햇빛 드는 구역만 불투명). 지붕 칸이나 모두 투명/불투명을 누르면 수동이 된다. */
    private var auto = true
    private var rendered = false
    private val autoSwitch = SwitchPill(context, "", 14f, flat = true).apply {
        contentDescription = "스마트 비전 루프 자동"
        setOnClickListener { auto = !auto; refresh(); changed(current, ambient, auto) }
    }
    private val roof = RoofMap()
    private val blindChips = linkedMapOf<Curtain, TextView>()
    /** 제목 '실내' 오른쪽 끝 (아이콘 버튼 자리). */
    val titleEnd = android.widget.FrameLayout(context)


    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(16))
        background = GradientDrawable().apply { setColor(0xCCFFFFFF.toInt()); cornerRadius = dp(24).toFloat(); setStroke(dp(1), 0x80FFFFFF.toInt()) }
        // 제목 줄: '실내' + 오른쪽 끝 자리(시각 모드가 새로고침 아이콘을 넣는다)
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(text("실내", 20f, IconButton.INK, bold = true), LayoutParams(0, -2, 1f))
            addView(titleEnd, LayoutParams(-2, -2))
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // 스마트 비전 루프: 제목 줄 오른쪽에 자동 스위치, 아래에 루프 그림(가로 띠 6줄)과 '모두 투명 / 모두 불투명'
        divider()
        switchRow("스마트 비전 루프 자동", autoSwitch)
        val roofRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        roofRow.addView(roof, LayoutParams(dp(108), dp(168)).apply { marginEnd = dp(16) })
        val side = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        side.addView(pill("모두 투명") { auto = false; set(current.copy(clearRoof = RoofZone.entries.toSet())) }, LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) })
        side.addView(pill("모두 불투명") { auto = false; set(current.copy(clearRoof = emptySet())) }, LayoutParams(-1, dp(48)))
        roofRow.addView(side, LayoutParams(0, -2, 1f))
        addView(roofRow, LayoutParams(-1, -2).apply { topMargin = dp(8) })

        divider()
        addView(text("전동 커튼", 15f, IconButton.INK, medium = true), LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val chips = LinearLayout(context).apply { orientation = HORIZONTAL }
        listOf(Curtain.REAR_LEFT_DOOR to "왼쪽", Curtain.REAR_RIGHT_DOOR to "오른쪽", Curtain.REAR_GLASS to "후면").forEachIndexed { i, (curtain, name) ->
            val chip = pill(name) {
                val closed = current.closedCurtains.toMutableSet()
                if (!closed.add(curtain)) closed.remove(curtain)
                set(current.copy(closedCurtains = closed))
            }
            blindChips[curtain] = chip
            chips.addView(chip, LayoutParams(0, dp(48), 1f).apply { if (i < 2) marginEnd = dp(8) })
        }
        addView(chips)
        refresh()
    }

    /** 제목 + 오른쪽 스위치 한 줄. index 를 주면 그 자리에 끼운다(시각 모드가 '차광 미리보기'를 맨 위에 넣는다). */
    fun switchRow(title: String, switch: View, index: Int = -1) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(text(title, 15f, IconButton.INK, medium = true), LayoutParams(0, -2, 1f))
        row.addView(switch, LayoutParams(-2, dp(44)).apply { marginEnd = -dp(12) })  // 토글을 시트 오른쪽 끝 쪽으로
        addView(row, index, LayoutParams(-1, dp(48)))
    }

    /** 제목 + 오른쪽 작은 아이콘 버튼 한 줄 (크기 고정). */
    fun buttonRow(title: String, button: View, index: Int = -1) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(text(title, 15f, IconButton.INK, medium = true), LayoutParams(0, -2, 1f))
        row.addView(button, LayoutParams(dp(44), dp(44)))
        row.setOnClickListener { button.performClick() }
        addView(row, index, LayoutParams(-1, dp(48)))
    }

    private fun divider() = addView(View(context).apply { setBackgroundColor(0x14000000) }, LayoutParams(-1, dp(1)).apply { setMargins(0, dp(12), 0, dp(12)) })

    /** @param shades 지금 화면에 적용된 상태(자동이면 자동 루프 값이 들어 있다) */
    fun update(shades: SunShades, color: Int, autoRoof: Boolean) {
        if (rendered && current == shades && ambient == color && auto == autoRoof) return
        current = shades; ambient = color; auto = autoRoof
        refresh()
    }

    private fun set(shades: SunShades) { current = shades; refresh(); changed(current, ambient, auto) }

    private fun refresh() {
        rendered = true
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

    private fun pill(label: String, clicked: () -> Unit) = text(label, 14f, IconButton.INK, medium = true).apply {
        gravity = Gravity.CENTER
        background = round(SURFACE, 18)
        isClickable = true; isFocusable = true
        setOnClickListener { clicked() }
        applyPressEffect()
    }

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
        private const val SURFACE = 0x1215181D // 유리 판 위 옅은 먹색(반투명)

    }
}
