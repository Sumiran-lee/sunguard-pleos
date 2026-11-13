package com.example.hyundai_sun.sun

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

/**
 * 태양 위치.
 * @param elevationDeg 지평선 위 고도. 대기 굴절 보정을 포함한 "눈에 보이는" 고도.
 * @param azimuthDeg 방위각. 북 0°, 동 90°, 남 180°, 서 270° (시계방향).
 */
data class SunPosition(val elevationDeg: Double, val azimuthDeg: Double) {
    /** 태양 중심이 지평선 위에 있는지. */
    val isUp: Boolean get() = elevationDeg > 0.0
}

/** 하루의 일출·남중·일몰. 극지방처럼 해가 안 뜨거나 안 지는 날은 일출/일몰이 null. */
data class SunTimes(
    val sunrise: ZonedDateTime?,
    val solarNoon: ZonedDateTime,
    val sunset: ZonedDateTime?,
)

/**
 * NOAA 태양 위치 알고리즘 (Jean Meeus, Astronomical Algorithms 기반).
 * 1800~2100년 범위에서 고도·방위 오차 약 0.01° 수준. 네트워크 없이 계산되므로 시연 중 시간을 바꿔도 즉시 반영된다.
 */
object SolarCalculator {

    /** 일출·일몰 기준 고도: 대기 굴절(34') + 태양 반지름(16'). 굴절 보정 전 기하학적 고도 기준. */
    private const val RISE_SET_GEOMETRIC_ELEVATION_DEG = -0.833

    fun position(instant: Instant, latitudeDeg: Double, longitudeDeg: Double): SunPosition {
        DemoSun.override(latitudeDeg, longitudeDeg)?.let { return it }  // 시연 경로: 숨은 설정의 해
        val orbit = orbitAt(julianDay(instant))
        val minutesOfUtcDay = Math.floorMod(instant.toEpochMilli(), MILLIS_PER_DAY) / 60_000.0
        val trueSolarTime = (minutesOfUtcDay + orbit.equationOfTimeMin + 4.0 * longitudeDeg).mod(1440.0)
        val hourAngle = Math.toRadians(trueSolarTime / 4.0 - 180.0)

        val latitude = Math.toRadians(latitudeDeg)
        val cosZenith = sin(latitude) * sin(orbit.declinationRad) +
            cos(latitude) * cos(orbit.declinationRad) * cos(hourAngle)
        val geometricElevation = 90.0 - Math.toDegrees(acos(cosZenith.coerceIn(-1.0, 1.0)))

        val azimuth = Math.toDegrees(
            atan2(sin(hourAngle), cos(hourAngle) * sin(latitude) - tan(orbit.declinationRad) * cos(latitude)),
        ) + 180.0

        return SunPosition(
            elevationDeg = geometricElevation + refractionDeg(geometricElevation),
            azimuthDeg = azimuth.mod(360.0),
        )
    }

    fun times(date: LocalDate, zone: ZoneId, latitudeDeg: Double, longitudeDeg: Double): SunTimes {
        val utcMidnight = date.atStartOfDay(ZoneOffset.UTC).toInstant()
        fun at(minutes: Double): Instant = utcMidnight.plusMillis((minutes * 60_000).roundToLong())

        // 각 사건 시각은 "그 시각의 궤도 값"으로 다시 계산해 두 번 보정한다.
        fun refine(minutesFor: (Orbit) -> Double?): Instant? {
            var minutes = minutesFor(orbitAt(julianDay(at(720.0 - 4.0 * longitudeDeg)))) ?: return null
            repeat(2) { minutes = minutesFor(orbitAt(julianDay(at(minutes)))) ?: return null }
            return at(minutes)
        }

        val latitude = Math.toRadians(latitudeDeg)
        fun riseSetHourAngleDeg(orbit: Orbit): Double? {
            val cosH = (cos(Math.toRadians(90.0 - RISE_SET_GEOMETRIC_ELEVATION_DEG)) -
                sin(latitude) * sin(orbit.declinationRad)) / (cos(latitude) * cos(orbit.declinationRad))
            return if (abs(cosH) > 1.0) null else Math.toDegrees(acos(cosH))
        }

        val noon = refine { 720.0 - 4.0 * longitudeDeg - it.equationOfTimeMin }!!
        val sunrise = refine { o -> riseSetHourAngleDeg(o)?.let { 720.0 - 4.0 * (longitudeDeg + it) - o.equationOfTimeMin } }
        val sunset = refine { o -> riseSetHourAngleDeg(o)?.let { 720.0 - 4.0 * (longitudeDeg - it) - o.equationOfTimeMin } }

        return SunTimes(sunrise?.atZone(zone), noon.atZone(zone), sunset?.atZone(zone))
    }

    private class Orbit(val declinationRad: Double, val equationOfTimeMin: Double)

    private fun julianDay(instant: Instant) = instant.toEpochMilli() / MILLIS_PER_DAY.toDouble() + 2440587.5

    private fun orbitAt(julianDay: Double): Orbit {
        val t = (julianDay - 2451545.0) / 36525.0 // J2000 기준 율리우스 세기

        val meanLongitude = (280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0)
        val meanAnomaly = Math.toRadians(357.52911 + t * (35999.05029 - 0.0001537 * t))
        val eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)

        val equationOfCenter = sin(meanAnomaly) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * meanAnomaly) * (0.019993 - 0.000101 * t) +
            sin(3 * meanAnomaly) * 0.000289
        val omega = Math.toRadians(125.04 - 1934.136 * t)
        val apparentLongitude = Math.toRadians(meanLongitude + equationOfCenter - 0.00569 - 0.00478 * sin(omega))

        val meanObliquity = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val obliquity = Math.toRadians(meanObliquity + 0.00256 * cos(omega))

        val declination = asin(sin(obliquity) * sin(apparentLongitude))

        val y = tan(obliquity / 2).pow(2)
        val l0 = Math.toRadians(meanLongitude)
        val equationOfTime = 4.0 * Math.toDegrees(
            y * sin(2 * l0) - 2 * eccentricity * sin(meanAnomaly) +
                4 * eccentricity * y * sin(meanAnomaly) * cos(2 * l0) -
                0.5 * y * y * sin(4 * l0) - 1.25 * eccentricity * eccentricity * sin(2 * meanAnomaly),
        )
        return Orbit(declination, equationOfTime)
    }

    /** 대기 굴절 보정량(도). 지평선 근처일수록 커서, 일몰 직전 해가 실제보다 약 0.5° 높아 보인다. */
    private fun refractionDeg(elevationDeg: Double): Double {
        if (elevationDeg > 85.0) return 0.0
        val te = tan(Math.toRadians(elevationDeg))
        val arcSeconds = when {
            elevationDeg > 5.0 -> 58.1 / te - 0.07 / te.pow(3) + 0.000086 / te.pow(5)
            elevationDeg > -0.575 -> 1735.0 + elevationDeg * (-518.2 + elevationDeg * (103.4 + elevationDeg * (-12.79 + elevationDeg * 0.711)))
            else -> -20.774 / te
        }
        return arcSeconds / 3600.0
    }

    private const val MILLIS_PER_DAY = 86_400_000L
}
