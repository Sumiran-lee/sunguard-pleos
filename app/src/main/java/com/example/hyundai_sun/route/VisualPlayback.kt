package com.example.hyundai_sun.route

/** Demo speed is explicitly selected; unavailable vehicle telemetry never starts a normal drive. */
object VisualPlayback {
    fun plannedSpeed(route: Route, distanceM: Double): Float {
        if (distanceM >= route.lengthM) return 0f
        val i = route.nodes.indexOfFirst { it.distanceM > distanceM }.coerceAtLeast(1)
        val a = route.nodes[i-1]; val b = route.nodes[i]
        val seconds = b.elapsedS-a.elapsedS
        if (seconds <= 0.0) return 0f
        return ((b.distanceM-a.distanceM)/seconds).coerceIn(0.0, 130.0/3.6).toFloat()
    }
    fun speed(visualMode: Boolean, paused: Boolean, planned: Float, live: Float?): Float? =
        if (visualMode) { if (paused) 0f else planned.takeIf { it.isFinite() && it >= 0f } ?: 0f } else live
}
