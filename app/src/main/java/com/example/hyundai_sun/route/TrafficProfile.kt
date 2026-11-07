package com.example.hyundai_sun.route

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 차량 내비(NaviHelper)로 잰 경로의 실제 소요 시간.
 *
 * 내비는 출발지를 고를 수 없어서(항상 차의 현재 위치), 경로 출발점과 중간점을 경유지로 넣어 길 안내를 요청한다.
 * 경유지별 남은 시간의 차이가 곧 우리 경로 구간의 시간이고, 내비가 주는 정체 구간(위치·평균 속도)으로
 * 구간 안에서 어디가 막히는지를 나눈다. 결과는 경로를 빈틈없이 덮는 [segments].
 */
data class TrafficProfile(
    val routeId: String,
    /** 측정 시각 (epoch ms). */
    val measuredAtMs: Long,
    /** 경로를 몇 구간(경유지 사이)으로 나눠 쟀는지, 그중 몇 구간을 믿을 수 있었는지. */
    val legCount: Int,
    val measuredLegs: Int,
    val segments: List<Segment>,
) {
    data class Segment(val startM: Double, val endM: Double, val durationS: Double)

    /** 내비 경로 위의 한 지점(경유지·목적지)까지 남은 거리와 시간. */
    data class Stop(val distanceM: Double, val durationS: Double)

    /** 내비가 알려준 정체 구간. offset은 현재 위치부터 내비 경로를 따라간 거리. */
    data class Congestion(val offsetM: Double, val lengthM: Double, val speedKmh: Double)

    val isEmpty: Boolean get() = segments.isEmpty()

    /** 구간 시간을 반영해 점마다 출발부터 걸린 시간을 다시 매긴 경로. 잰 구간 밖은 정체 없는 시간을 그대로 쓴다. */
    fun applyTo(route: Route): Route {
        if (segments.isEmpty()) return route
        val factors = segments.map { s ->
            val free = route.positionAtDistance(s.endM).elapsedS - route.positionAtDistance(s.startM).elapsedS
            s to if (free > 0) s.durationS / free else 1.0
        }
        var elapsed = 0.0
        val nodes = route.nodes.mapIndexed { i, node ->
            if (i > 0) {
                val previous = route.nodes[i - 1]
                val length = node.distanceM - previous.distanceM
                val free = node.elapsedS - previous.elapsedS
                if (length > 0) {
                    // 점 사이 구간이 여러 측정 구간에 걸치면 겹친 길이만큼 배율을 섞는다
                    var covered = 0.0
                    var weighted = 0.0
                    factors.forEach { (s, factor) ->
                        val overlap = min(node.distanceM, s.endM) - max(previous.distanceM, s.startM)
                        if (overlap > 0) {
                            covered += overlap
                            weighted += overlap * factor
                        }
                    }
                    elapsed += free * (weighted + (length - covered).coerceAtLeast(0.0)) / length
                }
            }
            node.copy(elapsedS = elapsed)
        }
        return route.withNodes(nodes)
    }

    /** 릴레이용 한 줄 문자열. "측정시각|구간수|믿을 수 있는 구간수|시작,끝,시간;..." */
    fun encode(): String =
        "$measuredAtMs|$legCount|$measuredLegs|" +
            segments.joinToString(";") { "%.0f,%.0f,%.1f".format(Locale.ROOT, it.startM, it.endM, it.durationS) }

    companion object {
        /** 출발 시각이 측정 시각에서 이만큼 넘게 벗어나면 쓰지 않는다. */
        const val VALID_MS = 30 * 60 * 1000L

        // 내비 거리는 km 단위로 반올림돼 오고, 경유지에 들어가고 나오는 길이 조금 돌아가서 여유를 크게 둔다.
        private const val LENGTH_TOLERANCE = 0.35
        private const val MIN_LENGTH_TOLERANCE_M = 2_500.0
        private val PLAUSIBLE_SPEED_KMH = 2.0..140.0

        /**
         * @param stopRouteM 경유지·목적지가 우리 경로에서 놓인 거리 (출발점 0부터 순서대로, 마지막은 경로 길이)
         * @param stops 같은 순서로, 내비가 알려준 각 지점까지 남은 거리·시간
         */
        fun fromWaypoints(
            route: Route,
            measuredAtMs: Long,
            stopRouteM: List<Double>,
            stops: List<Stop>,
            congestion: List<Congestion>,
        ): TrafficProfile {
            require(stopRouteM.size == stops.size && stops.size >= 2)
            val segments = mutableListOf<Segment>()
            var measuredLegs = 0
            for (i in 0 until stops.lastIndex) {
                val leg = legSegments(route, stopRouteM[i], stopRouteM[i + 1], stops[i], stops[i + 1], congestion)
                if (leg != null) {
                    segments += leg
                    measuredLegs++
                }
            }
            return TrafficProfile(route.id, measuredAtMs, stops.lastIndex, measuredLegs, segments)
        }

        /** 경유지 사이 한 구간. 내비가 우리 경로와 다른 길로 갔거나 값이 이상하면 null. */
        private fun legSegments(
            route: Route,
            routeStart: Double,
            routeEnd: Double,
            from: Stop,
            to: Stop,
            congestion: List<Congestion>,
        ): List<Segment>? {
            val routeLength = routeEnd - routeStart
            val naviLength = to.distanceM - from.distanceM
            val duration = to.durationS - from.durationS
            if (routeLength <= 0 || duration <= 0) return null
            if (abs(naviLength - routeLength) > max(routeLength * LENGTH_TOLERANCE, MIN_LENGTH_TOLERANCE_M)) return null
            if (routeLength / duration * 3.6 !in PLAUSIBLE_SPEED_KMH) return null

            // 내비 경로 거리 → 우리 경로 거리
            val scale = if (naviLength > 0) routeLength / naviLength else 1.0
            fun toRoute(naviM: Double) = (routeStart + (naviM - from.distanceM) * scale).coerceIn(routeStart, routeEnd)
            fun freeTime(a: Double, b: Double) = route.positionAtDistance(b).elapsedS - route.positionAtDistance(a).elapsedS

            // 정체 구간을 우리 경로 위로 옮기고, 겹치는 부분은 앞 구간을 우선한다
            val pieces = mutableListOf<Segment>()
            var cursor = routeStart
            congestion
                .filter { it.speedKmh > 1.0 && it.lengthM > 0 }
                .sortedBy { it.offsetM }
                .forEach { c ->
                    val start = max(toRoute(c.offsetM), cursor)
                    val end = toRoute(c.offsetM + c.lengthM)
                    if (end <= start) return@forEach
                    if (start > cursor) pieces += Segment(cursor, start, freeTime(cursor, start))
                    pieces += Segment(start, end, (end - start) / (c.speedKmh / 3.6))
                    cursor = end
                }
            if (cursor < routeEnd) pieces += Segment(cursor, routeEnd, freeTime(cursor, routeEnd))

            // 구간 전체 시간은 경유지 시간 차이에 맞춘다
            val sum = pieces.sumOf { it.durationS }
            if (sum <= 0) return listOf(Segment(routeStart, routeEnd, duration))
            val k = duration / sum
            return pieces.map { it.copy(durationS = it.durationS * k) }
        }

        fun decode(routeId: String, text: String): TrafficProfile? = runCatching {
            val (measured, legs, measuredLegs, list) = text.split("|", limit = 4)
            val segments = list.split(";").filter { it.isNotBlank() }.map { item ->
                val (s, e, d) = item.split(",").map { it.toDouble() }
                Segment(s, e, d)
            }
            TrafficProfile(routeId, measured.toLong(), legs.toInt(), measuredLegs.toInt(), segments)
        }.getOrNull()
    }
}
