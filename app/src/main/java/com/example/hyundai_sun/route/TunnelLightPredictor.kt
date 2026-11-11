package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.*
import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.vehicle.Seat
import java.time.ZonedDateTime
import kotlin.math.roundToLong

/** Sub-second near-field prediction; the 10-second timeline samples are too coarse for this cue. */
class TunnelLightPredictor(
    private val route: Route,
    private val lightAt: (Double, ZonedDateTime, SunShades) -> Light?,
) {
    data class Light(val relativeDeg: Double, val elevationDeg: Double)

    fun at(distanceM: Double, clock: ZonedDateTime, speedMps: Float?, shades: SunShades = SunShades.NONE): AmbientCue? {
        val speed = speedMps?.toDouble()?.takeIf { it.isFinite() && it > 0.2 } ?: return null
        if (!distanceM.isFinite()) return null
        // Merge overlapping/adjacent tunnel ranges; an overlap is not an exit.
        var end = route.tunnels.filter { distanceM in it }.maxOfOrNull { it.endInclusive } ?: return null
        while (true) {
            val merged = route.tunnels.filter { it.start <= end + 0.01 && it.endInclusive > end }.maxOfOrNull { it.endInclusive } ?: break
            end = merged
        }
        if (end >= route.lengthM) return null
        val exitS = (end - distanceM) / speed
        if (exitS > LEAD_SECONDS || exitS < 0) return null
        fun sample(t: Double): Light? {
            val d = (distanceM + speed * t).coerceAtMost(route.lengthM)
            val queryD = if (t == exitS) (end + 0.01).coerceAtMost(route.lengthM) else d
            if (route.positionAtDistance(queryD).inTunnel) return null
            return lightAt(queryD, clock.plusNanos((t * 1e9).roundToLong()), shades)
        }
        var previous = exitS
        var t = exitS
        while (t <= LEAD_SECONDS + 1e-8) {
            val light = sample(t)
            if (light != null) {
                var lo = previous; var hi = t
                repeat(12) { val mid = (lo + hi) / 2; if (sample(mid) != null) hi = mid else lo = mid }
                val chosen = sample(hi) ?: light
                return AmbientCue(hi, chosen.relativeDeg, chosen.elevationDeg, distanceM + speed * hi)
            }
            previous = t
            t = (t + 0.25).coerceAtMost(LEAD_SECONDS)
            if (previous == LEAD_SECONDS) break
        }
        return null
    }

    companion object {
        const val LEAD_SECONDS = 10.0
        fun forVehicle(route: Route, geometry: VehicleGeometry, occupied: Set<Seat>) = TunnelLightPredictor(route) { d, time, shades ->
            val p = route.positionAtDistance(d)
            val sun = SolarCalculator.position(time.toInstant(), p.latitude, p.longitude)
            if (!sun.isUp || route.shadeAt(d, sun) != null) null else {
                val cabin = CabinSunModel.evaluate(geometry, sun, p.headingDeg, occupied + Seat.DRIVER, shades = shades)
                if (cabin.seats.filterKeys { it in occupied || it == Seat.DRIVER }.values.none { it.exposure == SunExposure.DIRECT || it.exposure == SunExposure.GLARE }) null
                else Light(cabin.relativeBearingDeg, sun.elevationDeg)
            }
        }
    }
}
