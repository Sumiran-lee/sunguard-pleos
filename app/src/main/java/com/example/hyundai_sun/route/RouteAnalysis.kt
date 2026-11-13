package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometry
import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.vehicle.Seat
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToLong

/** 교통 상태. 내비 앱처럼 초록·노랑·주황·빨강으로 그린다. */
enum class Traffic { UNKNOWN, FREE, SLOW, DELAY, JAM }

/** 경로를 잘게 나눈 한 조각의 상태. 지도 선, 카드 막대, 재생 막대가 같이 쓴다. */
data class RouteSample(
    val startFraction: Double,
    val endFraction: Double,
    val traffic: Traffic,
    val tunnel: Boolean,
    /** 운전자 정면 눈부심이면 0보다 큰 세기(해가 낮고 정면일수록 1에 가깝다). */
    val glare: Float,
    /** 해가 진 뒤. */
    val night: Boolean,
    val lit: Boolean,
    /** 해가 떠 있고 터널·건물·산에 가리지 않아 차에 햇빛이 드는지 (방향은 상관없음). */
    val sunlit: Boolean = false,
)

/** 한 경로를 한 출발 시각으로 달렸을 때의 요약. */
data class RouteSummary(
    /** 교통을 반영해 시간을 다시 매긴 경로. */
    val route: Route,
    val samples: List<RouteSample>,
    val durationS: Double,
    val glareS: Double,
    /** 해 진 뒤 가로등 없는 구간을 달리는 시간. */
    val unlitS: Double,
    /** 달리는 동안 해가 떠 있는 구간이 있는지. 없으면 화면에서 눈부심 대신 가로등을 보여준다. */
    val hasDaylight: Boolean,
    /** 좌석별로 햇빛(정면 눈부심 또는 직사광)을 받는 시간. 사람은 빛을 가리지 않는다고 본다. */
    val seatSunS: Map<Seat, Double> = emptyMap(),
    /** 해가 진행 방향 오른쪽·왼쪽 옆에서 들어오는 시간 (선바이저를 옆 창으로 돌릴 때). */
    val rightSunS: Double = 0.0,
    val leftSunS: Double = 0.0,
    /** 가장 긴 정면 눈부심 구간의 시작·끝 (출발부터 초). */
    val longestGlare: ClosedFloatingPointRange<Double>? = null,
    /** 나서자마자 정면 눈부심인 터널 출구 수. */
    val glaringTunnelExits: Int = 0,
    /** 그런 출구 중 첫 번째를 지나는 때 (출발부터 초). */
    val firstGlaringExitS: Double? = null,
    /** 차에 햇빛이 드는 시간 (터널·건물·산 그늘 제외, 방향 무관). */
    val sunlitS: Double = 0.0,
)

/** 출발 시각 하나에 대한 눈부심 시간·소요 시간 (출발 시각 그래프의 막대 하나). */
data class DepartureStat(val minuteOfDay: Int, val glareS: Double, val durationS: Double, val night: Boolean, val sunlitS: Double = 0.0)

object RouteAnalysis {

    private const val SAMPLE_STEP_M = 200.0
    private const val MAX_SAMPLES = 300
    private const val CHART_SAMPLES = 80

    /**
     * @param timed 교통을 반영한 경로. 교통 정보가 없으면 null (그때는 정체 없는 시간으로 달린다).
     */
    fun summarize(route: Route, timed: Route?, geometry: VehicleGeometry, departure: ZonedDateTime, samples: Int = sampleCount(route)): RouteSummary {
        val drive = timed ?: route
        val list = ArrayList<RouteSample>(samples)
        var glareS = 0.0
        var sunlitS = 0.0
        var unlitS = 0.0
        var daylight = false
        val seatSun = geometry.seats.associateWith { 0.0 }.toMutableMap()
        var rightS = 0.0
        var leftS = 0.0
        var run: ClosedFloatingPointRange<Double>? = null
        var longest: ClosedFloatingPointRange<Double>? = null
        var exits = 0
        var firstExit: Double? = null
        for (i in 0 until samples) {
            val a = i.toDouble() / samples
            val b = (i + 1).toDouble() / samples
            val m = (a + b) / 2
            val position = drive.positionAtFraction(m)
            val dt = drive.positionAtFraction(b).elapsedS - drive.positionAtFraction(a).elapsedS
            val time = departure.plusNanos((position.elapsedS * 1e9).roundToLong())
            val sun = SolarCalculator.position(time.toInstant(), position.latitude, position.longitude)
            val night = !sun.isUp
            val lit = drive.isLit(position.distanceM)
            var glare = 0f
            var sunlit = false
            if (!night) {
                daylight = true
                if (!position.inTunnel && !drive.isTerrainShaded(position.distanceM, sun)) {
                    sunlit = true
                    sunlitS += dt
                    val cabin = CabinSunModel.evaluate(geometry, sun, position.headingDeg)
                    cabin.seats.forEach { (seat, s) ->
                        if (s.exposure == SunExposure.GLARE || s.exposure == SunExposure.DIRECT) seatSun[seat] = seatSun.getValue(seat) + dt
                    }
                    val relative = cabin.relativeBearingDeg
                    // 해가 옆에 있어도 지붕에 가리면 상관없다. 앞좌석에 옆 창으로 실제 빛이 들 때만 센다.
                    val front = listOf(Seat.DRIVER, Seat.PASSENGER).mapNotNull { cabin.seats[it]?.window }
                    if (front.any { it.isRightSide }) rightS += dt
                    if (front.any { it.isLeftSide }) leftS += dt
                    if (cabin.seats.getValue(Seat.DRIVER).exposure == SunExposure.GLARE) {
                        glare = strength(sun.elevationDeg, relative)
                        glareS += dt
                    }
                }
            } else if (!lit && !position.inTunnel) {
                unlitS += dt
            }
            // 가장 긴 연속 눈부심 구간, 나서자마자 눈부신 터널 출구
            if (glare > 0f) {
                val from = position.elapsedS - dt / 2
                run = run?.let { it.start..(position.elapsedS + dt / 2) } ?: from..(position.elapsedS + dt / 2)
                if (list.lastOrNull()?.tunnel == true) {
                    exits++
                    if (firstExit == null) firstExit = position.elapsedS
                }
            } else if (run != null) {
                if (longest == null || run.length > longest.length) longest = run
                run = null
            }
            list += RouteSample(a, b, traffic(route, timed, a, b), position.inTunnel, glare, night, lit, sunlit)
        }
        if (run != null && (longest == null || run.length > longest.length)) longest = run
        return RouteSummary(drive, list, drive.durationS, glareS, unlitS, daylight, seatSun, rightS, leftS, longest, exits, firstExit, sunlitS)
    }

    /** 하루 동안 15분 간격으로 출발했을 때의 눈부심 시간. 정체 없는 시간으로 계산한다. */
    fun departures(route: Route, geometry: VehicleGeometry, day: ZonedDateTime, stepMinutes: Int = 15): List<DepartureStat> {
        val start = day.toLocalDate().atStartOfDay(day.zone)
        val origin = route.positionAtFraction(0.0)
        return (0 until 24 * 60 step stepMinutes).map { minute ->
            val departure = start.plusMinutes(minute.toLong())
            val summary = summarize(route, null, geometry, departure, CHART_SAMPLES)
            val sun = SolarCalculator.position(departure.toInstant(), origin.latitude, origin.longitude)
            DepartureStat(minute, summary.glareS, summary.durationS, !sun.isUp, summary.sunlitS)
        }
    }

    /** 해가 낮을수록, 정면일수록 강하다. 0.2 ~ 1. */
    private fun strength(elevationDeg: Double, relativeDeg: Double): Float {
        val front = cos(Math.toRadians(relativeDeg)).coerceAtLeast(0.0)
        val low = ((35.0 - elevationDeg) / 30.0).coerceIn(0.0, 1.0)
        return max(0.2, front * front * (0.4 + 0.6 * low)).toFloat()
    }

    /** 정체 없는 시간 대비 실제 걸리는 시간으로 교통 상태를 정한다. */
    private fun traffic(free: Route, timed: Route?, a: Double, b: Double): Traffic {
        timed ?: return Traffic.UNKNOWN
        val freeS = free.positionAtFraction(b).elapsedS - free.positionAtFraction(a).elapsedS
        val timedS = timed.positionAtFraction(b).elapsedS - timed.positionAtFraction(a).elapsedS
        if (timedS <= 0) return Traffic.FREE
        val ratio = freeS / timedS
        return when {
            ratio > 0.8 -> Traffic.FREE
            ratio > 0.55 -> Traffic.SLOW
            ratio > 0.35 -> Traffic.DELAY
            else -> Traffic.JAM
        }
    }

    private val ClosedFloatingPointRange<Double>.length get() = endInclusive - start

    private fun sampleCount(route: Route) = (route.lengthM / SAMPLE_STEP_M).toInt().coerceIn(40, MAX_SAMPLES)
}
