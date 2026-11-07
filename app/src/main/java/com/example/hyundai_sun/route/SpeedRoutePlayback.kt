package com.example.hyundai_sun.route

/** GPS 측정이 아닌, 수신 속도를 적분한 지도 위 경로 시뮬레이션. */
object SpeedRoutePlayback {
    const val FRESHNESS_MS = 2500L

    fun advance(distanceM: Double, lengthM: Double, speedMps: Float?, deltaSeconds: Double, fresh: Boolean): Double {
        val speed = speedMps?.toDouble()?.takeIf { fresh && it.isFinite() && it >= 0 } ?: 0.0
        // 앱이 멈췄다가 돌아올 때 누적된 시간을 한꺼번에 이동하지 않는다.
        return (distanceM + speed * deltaSeconds.coerceIn(0.0, 0.5)).coerceIn(0.0, lengthM)
    }
}
