package com.example.hyundai_sun.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View

/** Pleos 디자인 가이드 버튼 인터랙션: 누르는 동안 95%로 줄어들고, 손가락이 영역 밖으로 나가면 취소된다. */
@SuppressLint("ClickableViewAccessibility")
fun View.applyPressEffect() {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.scaleTo(PRESSED_SCALE)
            MotionEvent.ACTION_MOVE -> {
                val inside = event.x in 0f..v.width.toFloat() && event.y in 0f..v.height.toFloat()
                v.scaleTo(if (inside) PRESSED_SCALE else 1f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.scaleTo(1f)
        }
        false // 클릭 처리는 원래대로
    }
}

private fun View.scaleTo(scale: Float) {
    if (scaleX == scale) return
    animate().scaleX(scale).scaleY(scale).setDuration(PRESS_DURATION_MS).start()
}

const val PRESSED_SCALE = 0.95f
private const val PRESS_DURATION_MS = 100L
