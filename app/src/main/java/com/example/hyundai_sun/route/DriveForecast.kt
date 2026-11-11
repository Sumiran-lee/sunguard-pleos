package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometry
import com.example.hyundai_sun.vehicle.Seat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 주행 중 한 지점의 햇빛 상황. 주행 화면의 색과 안내가 모두 이것으로 정해진다. */
enum class DriveKind { FRONT, AHEAD, LEFT, RIGHT, SHADE, TUNNEL, CLEAR, NIGHT, ARRIVED }

/** 지금부터 startS~endS초 동안의 상황. */
data class DriveSpan(val startS: Double, val endS: Double, val kind: DriveKind, val shade: Route.Shade? = null) {
    val lengthS get() = endS - startS
}

/** 오른쪽 맨 위 "지금" 카드. highlight는 title 안에서 강조할 부분. */
data class DriveAdvice(val title: String, val highlight: String?, val detail: String, val icon: Icon) {
    enum class Icon { VISOR, SIDE, SHADE, NONE }
}

data class DriveEvent(val time: String, val kind: DriveKind, val text: String)

data class DriveSnapshot(
    val moment: RouteMoment,
    val kind: DriveKind,
    val shade: Route.Shade?,
    /** 지금부터 WINDOW_S초까지. */
    val spans: List<DriveSpan>,
    /** 도로 색칠용: 현재 위치 주변 거리(m)별 상황. 거리 오름차순. */
    val road: List<Pair<Double, DriveKind>>,
    /** road와 같은 순서로, 그늘이면 무엇의 그늘인지. */
    val roadShade: List<Route.Shade?>,
    val advice: DriveAdvice,
    val events: List<DriveEvent>,
    /** 앞에서 정면 눈부심이 시작되는 거리(m). 지금이 이미 눈부심이면 null. */
    val glareStartM: Double?,
    /** 터널 안이면 출구 거리(m)와 출구 밖이 정면 눈부심인지. */
    val tunnelExitM: Double?,
    /** 지금 머리 위를 덮은 구조물 (터널·지하차도·건물 통과로). 덮이지 않았으면 null. */
    val cover: Route.Cover?,
    val exitGlare: Boolean,
    /** 뒷좌석 탑승 시 앞으로 20분 동안 2열 왼쪽/오른쪽이 받는 햇빛 비율(%). */
    val rearPercent: Pair<Int, Int>?,
)

/**
 * 주행 화면 계산. 시뮬레이션과 같은 RouteSunProfile 계산을 쓰되, 시각은 "지금 이 지점의 시각"에서
 * 경로 계획 소요시간만큼 앞으로 간다고 본다.
 */
class DriveForecast(
    private val route: Route,
    private val geometry: VehicleGeometry,
    occupied: Set<Seat>,
) {
    private val occupied = occupied + Seat.DRIVER
    private val tunnelLight by lazy { TunnelLightPredictor.forVehicle(route, geometry, this.occupied) }
    fun ambientCue(distanceM: Double, clock: ZonedDateTime, speedMps: Float?, shades: com.example.hyundai_sun.cabin.SunShades = com.example.hyundai_sun.cabin.SunShades.NONE) =
        tunnelLight.at(distanceM, clock, speedMps, shades)

    /** speedMps: 지금 차 속도. "N초 뒤" 안내는 계획 속도가 아니라 이 속도로 센다. */
    fun at(distanceM: Double, clock: ZonedDateTime, speedMps: Double? = null): DriveSnapshot {
        val here = route.positionAtDistance(distanceM)
        val departure = clock.minusNanos((here.elapsedS * 1e9).roundToLong())
        val now = moment(departure, here.distanceM)
        val (kind, shade) = classify(now)

        // 앞으로 20분: STEP_S마다 표본
        val samples = ArrayList<Triple<Double, DriveKind, Route.Shade?>>()
        var rearLeft = 0
        var rearRight = 0
        var t = 0.0
        while (t <= WINDOW_S) {
            val elapsed = here.elapsedS + t
            if (elapsed > route.durationS) {
                samples += Triple(t, DriveKind.ARRIVED, null)
            } else {
                val m = if (t == 0.0) now else moment(departure, distanceAtElapsed(elapsed))
                val (k, s) = if (t == 0.0) kind to shade else classify(m)
                samples += Triple(t, k, s)
                if (m.cabin.seats[Seat.REAR_LEFT]?.exposure.isSunny()) rearLeft++
                if (m.cabin.seats[Seat.REAR_RIGHT]?.exposure.isSunny()) rearRight++
            }
            t += STEP_S
        }
        val spans = merge(samples)

        val road = ArrayList<Pair<Double, DriveKind>>()
        val roadShade = ArrayList<Route.Shade?>()
        var d = (distanceM - ROAD_BEHIND_M).coerceAtLeast(0.0)
        val roadEnd = (distanceM + ROAD_AHEAD_M).coerceAtMost(route.lengthM)
        while (d <= roadEnd) {
            val (k, s) = classify(moment(departure, d))
            road += d to k
            roadShade += s
            d += ROAD_STEP_M
        }
        val glareStart = if (kind == DriveKind.FRONT) null
            else road.firstOrNull { it.first > distanceM && it.second == DriveKind.FRONT }?.first

        val tunnel = route.tunnels.firstOrNull { here.inTunnel && here.distanceM in it }
        val exitGlare = tunnel != null && spans.getOrNull(1)?.kind == DriveKind.FRONT
        val rearSeated = occupied.any { it == Seat.REAR_LEFT || it == Seat.REAR_CENTER || it == Seat.REAR_RIGHT }
        // 차이가 뚜렷할 때만 (햇빛 3분 이상, 비율 차 20%p 이상)
        val rear = if (rearSeated && (rearLeft + rearRight) * STEP_S >= 180 &&
            abs(rearLeft - rearRight) * 100 >= 20 * (rearLeft + rearRight)) {
            val l = (100.0 * rearLeft / (rearLeft + rearRight)).roundToInt()
            l to 100 - l
        } else null

        return DriveSnapshot(
            moment = now, kind = kind, shade = shade, spans = spans, road = road, roadShade = roadShade,
            advice = advise(spans, clock, distanceM, here.elapsedS, glareStart, speedMps, tunnel?.let { exitSeconds(here, it.endInclusive, speedMps) }),
            events = events(spans, clock),
            glareStartM = glareStart,
            tunnelExitM = tunnel?.endInclusive,
            cover = route.coverAt(distanceM),
            exitGlare = exitGlare,
            rearPercent = rear,
        )
    }

    /**
     * 지금부터 각 초 뒤(계획 속도로 달린다고 보고) 차 안 햇빛. 블라인드·비전 루프를 미리 판단할 때 쓴다.
     * 경로 끝을 넘으면 도착 지점에 머문다고 본다.
     */
    fun momentsAhead(distanceM: Double, clock: ZonedDateTime, aheadS: List<Double>): List<RouteMoment> {
        val here = route.positionAtDistance(distanceM)
        val departure = clock.minusNanos((here.elapsedS * 1e9).roundToLong())
        return aheadS.map { s -> moment(departure, if (s == 0.0) here.distanceM else distanceAtElapsed(here.elapsedS + s)) }
    }

    private fun moment(departure: ZonedDateTime, distanceM: Double) =
        RouteSunProfile.momentAt(route, geometry, departure, distanceM / route.lengthM, occupied)

    private fun classify(m: RouteMoment): Pair<DriveKind, Route.Shade?> {
        val p = m.position
        if (p.inTunnel) return DriveKind.TUNNEL to null
        if (!m.sun.isUp) return DriveKind.NIGHT to null
        route.shadeAt(p.distanceM, m.sun)?.let { return DriveKind.SHADE to it }
        val driver = m.cabin.seats[Seat.DRIVER]?.exposure
        if (driver == SunExposure.GLARE) return DriveKind.FRONT to null
        // 햇빛 받는 자리의 창으로 방향을 정한다 (운전석 → 동승석 → 뒷좌석 순)
        val window = Seat.entries.filter { it in occupied && m.cabin.seats[it]?.exposure.isSunny() }
            .firstNotNullOfOrNull { m.cabin.seats[it]?.window } ?: return DriveKind.CLEAR to null
        return when {
            window.isRightSide -> DriveKind.RIGHT
            window.isLeftSide -> DriveKind.LEFT
            window == com.example.hyundai_sun.cabin.Window.WINDSHIELD -> DriveKind.AHEAD
            else -> DriveKind.CLEAR
        } to null
    }

    /** 같은 상황끼리 잇고, 표본 하나짜리 짧은 흔들림은 앞 구간에 붙인다 (터널은 짧아도 남긴다). */
    private fun merge(samples: List<Triple<Double, DriveKind, Route.Shade?>>): List<DriveSpan> {
        val spans = mutableListOf<DriveSpan>()
        samples.forEachIndexed { i, (t, k, s) ->
            val start = if (i == 0) 0.0 else t - STEP_S / 2
            val end = if (i == samples.lastIndex) WINDOW_S else t + STEP_S / 2
            val last = spans.lastOrNull()
            if (last != null && last.kind == k) spans[spans.lastIndex] = last.copy(endS = end)
            else spans += DriveSpan(start, end, k, s)
        }
        // 잠깐 끼어든 짧은 구간(MIN_SPAN_S 미만)은 앞 구간에 흡수 (지금 구간과 터널은 유지)
        var i = 1
        while (i < spans.size - 1) {
            val s = spans[i]
            // 정면 눈부심은 짧아도 알릴 가치가 있어 한 표본짜리만 흡수
            val limit = if (s.kind == DriveKind.FRONT) STEP_S + 0.1 else MIN_SPAN_S
            // 터널 뒤에 붙이면 터널이 실제보다 길어진다 ("출구까지"가 틀어짐)
            if (s.lengthS < limit && s.kind != DriveKind.TUNNEL && s.kind != DriveKind.ARRIVED && spans[i - 1].kind != DriveKind.TUNNEL) {
                val prev = spans[i - 1]
                spans[i - 1] = prev.copy(endS = s.endS)
                spans.removeAt(i)
                if (i < spans.size && spans[i].kind == spans[i - 1].kind) {
                    spans[i - 1] = spans[i - 1].copy(endS = spans[i].endS)
                    spans.removeAt(i)
                }
            } else i++
        }
        return spans
    }

    private fun advise(
        all: List<DriveSpan>,
        clock: ZonedDateTime,
        distanceM: Double,
        hereElapsedS: Double,
        roadGlareM: Double?,
        speedMps: Double?,
        tunnelExitS: Double?,
    ): DriveAdvice {
        // 지금 상황이 몇 초 안에 바뀌면 다음 상황으로 안내한다 (터널·눈부심은 그대로)
        // 다음이 터널이면 건너뛰지 않는다 (아직 밖인데 "터널 안"이라고 하면 안 된다)
        val spans = if (all.size > 1 && all[0].lengthS < SKIP_S && all[0].kind != DriveKind.TUNNEL && all[0].kind != DriveKind.FRONT &&
            all[1].kind != DriveKind.TUNNEL) all.drop(1) else all
        val cur = spans.first()
        val next = spans.getOrNull(1)
        val passengerEmpty = Seat.PASSENGER !in occupied
        if (cur.kind == DriveKind.ARRIVED) return DriveAdvice("목적지에 도착했어요", null, "", DriveAdvice.Icon.NONE)
        if (cur.kind == DriveKind.TUNNEL) {
            val out = coverName(route.coverAt(distanceM))
            val exit = "출구까지 ${duration(tunnelExitS ?: cur.endS)}"
            return when (next?.kind) {
                DriveKind.FRONT -> DriveAdvice("$out 나가면 바로 정면 눈부심", "바로 정면 눈부심", "$exit · 지금 선바이저를 내려 두세요", DriveAdvice.Icon.VISOR)
                DriveKind.LEFT -> DriveAdvice("$out 나가면 왼쪽 창 햇빛", "왼쪽 창 햇빛", exit, DriveAdvice.Icon.SIDE)
                DriveKind.RIGHT -> DriveAdvice("$out 나가면 오른쪽 창 햇빛", "오른쪽 창 햇빛", exit, DriveAdvice.Icon.SIDE)
                else -> DriveAdvice(insideName(route.coverAt(distanceM)), null, exit, DriveAdvice.Icon.NONE)
            }
        }
        if (cur.kind != DriveKind.FRONT && next?.kind == DriveKind.FRONT) {
            // 눈부심 시작 지점: 시간 표본(10초 간격)으로 찾은 곳을, 도로 표본(25m 간격)이 가까이 있으면 그것으로 다듬는다
            val planM = distanceAtElapsed(hereElapsedS + next.startS)
            val glareM = roadGlareM?.takeIf { abs(it - planM) <= GLARE_SNAP_M } ?: planM
            val aheadM = (glareM - distanceM).coerceAtLeast(0.0)
            val moving = speedMps != null && speedMps >= MOVING_MPS
            val soon = if (moving) aheadM / speedMps!! <= SOON_S else aheadM <= SOON_M
            if (soon) {
                val lead = if (moving) "${duration(aheadM / speedMps!!)} 뒤" else "${meters(aheadM)} 앞"
                return DriveAdvice("$lead 정면 눈부심", lead, "운전석 선바이저를 내려 두세요 · ${duration(next.lengthS)} 동안", DriveAdvice.Icon.VISOR)
            }
        }
        return when (cur.kind) {
            DriveKind.FRONT -> DriveAdvice("정면 눈부심 · ${duration(cur.endS)} 더", "정면 눈부심", "운전석 선바이저를 내려 두세요", DriveAdvice.Icon.VISOR)
            DriveKind.RIGHT -> DriveAdvice("오른쪽 창으로 햇빛 ${duration(cur.endS)}", duration(cur.endS),
                if (passengerEmpty) "동승석이 비어 있어요. 동승석 선바이저를 오른쪽 창으로 펴 두세요" else "동승석 선바이저를 옆 창으로 펴 주세요",
                DriveAdvice.Icon.SIDE)
            DriveKind.AHEAD -> DriveAdvice("앞유리로 햇빛 ${duration(cur.endS)}", duration(cur.endS),
                "정면 시야 밖이라 눈부심은 아니에요", DriveAdvice.Icon.NONE)
            DriveKind.LEFT -> DriveAdvice("왼쪽 창으로 햇빛 ${duration(cur.endS)}", duration(cur.endS),
                "운전석 선바이저를 왼쪽 창으로 돌려 두세요", DriveAdvice.Icon.SIDE)
            DriveKind.SHADE -> {
                val what = if (cur.shade == Route.Shade.BUILDING) "건물 그늘" else "산 그늘"
                DriveAdvice(if (cur.endS >= WINDOW_S) what else "${duration(cur.endS)} 동안 $what", null,
                    nextSun(spans, clock) ?: "앞으로 20분 햇빛 없음", DriveAdvice.Icon.SHADE)
            }
            DriveKind.CLEAR -> DriveAdvice("차 안으로 드는 햇빛 없음", null, nextSun(spans, clock) ?: "앞으로 20분 햇빛 없음", DriveAdvice.Icon.NONE)
            DriveKind.NIGHT -> DriveAdvice("해 진 뒤", null, "", DriveAdvice.Icon.NONE)
            else -> DriveAdvice("", null, "", DriveAdvice.Icon.NONE)
        }
    }

    /** 출구까지 걸리는 시간: 달리는 중이면 지금 속도로, 아니면 계획 속도로. 10초 표본보다 정확하다. */
    private fun exitSeconds(here: RoutePosition, exitM: Double, speedMps: Double?): Double =
        if (speedMps != null && speedMps >= MOVING_MPS) (exitM - here.distanceM) / speedMps
        else (route.positionAtDistance(exitM).elapsedS - here.elapsedS).coerceAtLeast(0.0)

    private fun nextSun(spans: List<DriveSpan>, clock: ZonedDateTime): String? =
        spans.drop(1).firstOrNull { it.kind.isSunny() }?.let { "${time(clock, it.startS)}부터 ${name(it.kind)}" }

    private fun events(spans: List<DriveSpan>, clock: ZonedDateTime): List<DriveEvent> {
        val list = mutableListOf<DriveEvent>()
        for (i in 1 until spans.size) {
            val s = spans[i]
            val afterTunnel = spans[i - 1].kind == DriveKind.TUNNEL
            val text = when (s.kind) {
                DriveKind.FRONT -> if (afterTunnel) "터널 나가면 정면 눈부심" else "정면 햇빛 ${duration(s.lengthS)}"
                DriveKind.LEFT, DriveKind.RIGHT, DriveKind.AHEAD -> "${name(s.kind)} ${duration(s.lengthS)}"
                DriveKind.SHADE -> if (s.endS >= WINDOW_S) (if (s.shade == Route.Shade.BUILDING) "건물 그늘" else "산 그늘")
                    else "${if (s.shade == Route.Shade.BUILDING) "건물" else "산"} 그늘 ${duration(s.lengthS)}"
                DriveKind.NIGHT -> "해 짐"
                DriveKind.ARRIVED -> "도착"
                else -> null
            } ?: continue
            list += DriveEvent(time(clock, s.startS), s.kind, text)
            if (list.size == 2) break
        }
        return list
    }

    /** 계획 소요시간 기준으로 elapsedS에 도착하는 거리. */
    private fun distanceAtElapsed(elapsedS: Double): Double {
        val nodes = route.nodes
        var lo = 0
        var hi = nodes.lastIndex
        if (elapsedS <= nodes[0].elapsedS) return 0.0
        if (elapsedS >= nodes[hi].elapsedS) return route.lengthM
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (nodes[mid].elapsedS <= elapsedS) lo = mid else hi = mid
        }
        val a = nodes[lo]
        val b = nodes[hi]
        val span = b.elapsedS - a.elapsedS
        val f = if (span <= 0) 0.0 else (elapsedS - a.elapsedS) / span
        return a.distanceM + (b.distanceM - a.distanceM) * f
    }

    companion object {
        const val WINDOW_S = 20 * 60.0
        const val STEP_S = 10.0
        /** 이보다 짧게 끼어든 상황은 띠와 안내에서 앞 구간에 붙인다. */
        const val MIN_SPAN_S = 45.0
        /** 지금 상황이 이보다 짧게 남으면 다음 상황을 안내한다. */
        const val SKIP_S = 30.0
        /** 이 안에 정면 눈부심이 오면 미리 알린다. */
        const val SOON_S = 90.0
        /** 차가 거의 서 있으면 시간 대신 이 거리 안에서 거리로 알린다. */
        const val SOON_M = 1000.0
        /** 이 속도(약 11km/h) 아래는 서 있는 것으로 보고 초 대신 거리로 안내한다. */
        const val MOVING_MPS = 3.0
        /** 시간 표본과 도로 표본의 눈부심 시작이 이만큼 안에 있으면 같은 곳으로 본다. */
        const val GLARE_SNAP_M = 400.0
        const val ROAD_BEHIND_M = 40.0
        const val ROAD_AHEAD_M = 1500.0
        const val ROAD_STEP_M = 25.0
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun DriveKind.isSunny() = this == DriveKind.FRONT || this == DriveKind.AHEAD || this == DriveKind.LEFT || this == DriveKind.RIGHT
        private fun SunExposure?.isSunny() = this == SunExposure.GLARE || this == SunExposure.DIRECT

        /** 덮개 이름: 터널 / 지하차도 / 고가 아래. */
        /** "터널 안", "지하차도 안", "고가 아래". */
        fun insideName(cover: Route.Cover?) = if (cover == Route.Cover.BUILDING) "고가 아래" else "${coverName(cover)} 안"

        fun coverName(cover: Route.Cover?) = when (cover) {
            Route.Cover.UNDERPASS -> "지하차도"
            Route.Cover.BUILDING -> "고가 아래"
            else -> "터널"
        }

        fun name(kind: DriveKind) = when (kind) {
            DriveKind.FRONT -> "정면 햇빛"
            DriveKind.AHEAD -> "앞유리 햇빛"
            DriveKind.LEFT -> "왼쪽 창 햇빛"
            DriveKind.RIGHT -> "오른쪽 창 햇빛"
            DriveKind.SHADE -> "그늘"
            DriveKind.TUNNEL -> "터널"
            DriveKind.CLEAR -> "햇빛 없음"
            DriveKind.NIGHT -> "해 진 뒤"
            DriveKind.ARRIVED -> "도착"
        }

        fun time(clock: ZonedDateTime, afterS: Double): String = clock.plusSeconds(afterS.roundToLong()).format(TIME)

        fun meters(m: Double): String = when {
            m >= 1000 -> "%.1f km".format(m / 1000)
            else -> "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} m"
        }

        /** 60초 미만은 초(10초 단위), 그 이상은 분(올림). */
        fun duration(seconds: Double): String = when {
            seconds < 60 -> "${(ceil(seconds / 10).toInt() * 10).coerceAtLeast(10)}초"
            else -> "${ceil(seconds / 60 - 0.05).toInt()}분"
        }
    }
}
