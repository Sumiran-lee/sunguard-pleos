package com.example.hyundai_sun.cabin

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/** Physical light strips in the cabin. Positive vehicle y is LEFT. */
enum class AmbientZone(val bearing: Double, val label: String) {
    FRONT(0.0, "앞"), RIGHT(90.0, "오른쪽"), REAR(180.0, "뒤"), LEFT(-90.0, "왼쪽"), ROOF(0.0, "위쪽")
}

/** A prediction, not a hardware acknowledgement. Countdown follows current route speed. */
data class AmbientCue(val secondsToLight: Double, val relativeDeg: Double, val elevationDeg: Double, val distanceM: Double) {
    val progress: Float get() = ((10.0 - secondsToLight) / 10.0).coerceIn(0.0, 1.0).toFloat()
    val strength: Float get() { val t = progress; return 0.24f + 0.76f * t * t * (3 - 2 * t) }
    fun weight(zone: AmbientZone): Float {
        if (elevationDeg >= 65.0) return if (zone == AmbientZone.ROOF) 1f else 0f
        if (zone == AmbientZone.ROOF) return 0f
        return cos(Math.toRadians(relativeDeg - zone.bearing)).coerceAtLeast(0.0).pow(2).toFloat()
    }
    val directionLabel: String get() {
        if (elevationDeg >= 65.0) return "위쪽"
        val r = (relativeDeg + 540.0).mod(360.0) - 180.0
        val side = if (r < 0) "왼쪽" else "오른쪽"
        return when { abs(r) < 22.5 -> "정면"; abs(r) < 67.5 -> "$side 앞"; abs(r) < 112.5 -> side; abs(r) < 157.5 -> "$side 뒤"; else -> "뒤쪽" }
    }
    val label: String get() = "햇빛 ${kotlin.math.ceil(secondsToLight).toInt().coerceIn(1, 10)}초 전 · $directionLabel 앰비언트 예고"
}
