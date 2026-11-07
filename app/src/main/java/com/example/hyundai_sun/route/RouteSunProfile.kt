package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.CabinSun
import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometry
import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.roundToLong

/** 경로의 한 지점에서의 시각·위치·태양·좌석 햇빛. */
data class RouteMoment(
    val time: ZonedDateTime,
    val position: RoutePosition,
    val sun: SunPosition,
    val cabin: CabinSun,
)

/** 경로 구간별 운전자 햇빛 상태. 타임라인 막대 색에 쓴다. 구간은 경로 길이 대비 비율. */
data class ExposureSpan(val startFraction: Double, val endFraction: Double, val exposure: SunExposure)

object RouteSunProfile {

    private const val SAMPLE_STEP_M = 50.0

    /** 출발 시각에 출발해 경로의 fraction 지점에 도착했을 때의 상황. */
    fun momentAt(
        route: Route,
        geometry: VehicleGeometry,
        departure: ZonedDateTime,
        fraction: Double,
        occupied: Set<Seat>,
        elapsedOverrideS: Double? = null,
    ): RouteMoment {
        val position = route.positionAtFraction(fraction)
        val time = departure.plusNanos(((elapsedOverrideS ?: position.elapsedS) * 1e9).roundToLong())
        val sun = SolarCalculator.position(time.toInstant(), position.latitude, position.longitude)
        val cabin = CabinSunModel.evaluate(
            geometry, sun, position.headingDeg, occupied,
            covered = position.inTunnel,
            terrainShaded = route.isTerrainShaded(position.distanceM, sun),
        )
        return RouteMoment(time, position, sun, cabin)
    }

    /** 경로를 일정 간격으로 나눠 운전자 기준 햇빛 상태를 구하고, 같은 상태끼리 이어 붙인다. */
    fun driverSpans(
        route: Route,
        geometry: VehicleGeometry,
        departure: ZonedDateTime,
        occupied: Set<Seat>,
    ): List<ExposureSpan> {
        val samples = ceil(route.lengthM / SAMPLE_STEP_M).toInt().coerceAtLeast(1)
        val spans = mutableListOf<ExposureSpan>()
        for (i in 0 until samples) {
            val start = i.toDouble() / samples
            val end = (i + 1).toDouble() / samples
            val middle = (start + end) / 2
            val exposure = momentAt(route, geometry, departure, middle, occupied + Seat.DRIVER)
                .cabin.seats.getValue(Seat.DRIVER).exposure
            val last = spans.lastOrNull()
            if (last != null && last.exposure == exposure) {
                spans[spans.lastIndex] = last.copy(endFraction = end)
            } else {
                spans += ExposureSpan(start, end, exposure)
            }
        }
        return spans
    }
}
