package com.example.hyundai_sun.ui

import kotlin.math.roundToInt

private val COMPASS_16 = listOf(
    "북", "북북동", "북동", "동북동", "동", "동남동", "남동", "남남동",
    "남", "남남서", "남서", "서남서", "서", "서북서", "북서", "북북서",
)

/** 북 기준 시계방향 각도 → 16방위 이름. */
fun compassName(degrees: Double): String = COMPASS_16[((degrees.mod(360.0)) / 22.5).roundToInt() % 16]

/** 차 정면 기준 각도(0 정면, +오른쪽, -왼쪽) → "왼쪽 앞" 같은 8방향 이름. */
fun relativeName(relativeDeg: Double): String {
    val a = kotlin.math.abs(relativeDeg)
    val side = if (relativeDeg > 0) "오른쪽" else "왼쪽"
    return when {
        a <= 22.5 -> "정면"
        a <= 67.5 -> "$side 앞"
        a <= 112.5 -> side
        a <= 157.5 -> "$side 뒤"
        else -> "뒤"
    }
}
