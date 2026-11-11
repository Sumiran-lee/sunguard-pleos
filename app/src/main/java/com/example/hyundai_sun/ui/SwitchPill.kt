package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import kotlin.math.roundToInt

/** 켜고 끄는 알약 버튼: 왼쪽 작은 스위치 + 글자. 3D 화면 위에 떠 있는 흰 알약. */
class SwitchPill(context: Context, label: String, textSizeSp: Float = 14f, flat: Boolean = false) : LinearLayout(context) {
    private val track = object : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            p.color = if (on) ContextCompat.getColor(context, R.color.ivi_accent) else 0xFFD5D9DF.toInt()
            r.set(0f, 0f, width.toFloat(), h)
            c.drawRoundRect(r, h / 2, h / 2, p)
            p.color = 0xFFFFFFFF.toInt()
            c.drawCircle(if (on) width - h / 2 else h / 2, h / 2, h / 2 - dp(2), p)
        }
    }
    private val text = TextView(context).apply {
        this.text = label; textSize = textSizeSp
        setTextColor(ContextCompat.getColor(context, R.color.ivi_text_primary))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    var on = false
        set(value) {
            if (field == value) return
            field = value; track.invalidate(); isSelected = value
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(if (flat) 14 else 12), 0, dp(if (flat) 14 else 16), 0)
        if (!flat) {
            background = GradientDrawable().apply { setColor(0xF2FFFFFF.toInt()); cornerRadius = dp(24).toFloat() }
            elevation = dp(2).toFloat()
        }
        isClickable = true; isFocusable = true
        contentDescription = label
        addView(track, LayoutParams(dp(34), dp(20)))
        addView(text, LayoutParams(-2, -2).apply { marginStart = dp(10) })
        applyPressEffect()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
}
