package com.example.hyundai_sun.route

import com.example.hyundai_sun.sun.SunPosition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** 경로 위의 한 지점. */
data class RoutePosition(
    val latitude: Double,
    val longitude: Double,
    /** 진행 방향. 북 0°, 시계방향. */
    val headingDeg: Double,
    /** 출발부터 거리(m). */
    val distanceM: Double,
    /** 출발부터 걸린 시간(s). */
    val elapsedS: Double,
    val inTunnel: Boolean,
)

/**
 * 미리 만들어 둔 주행 경로 (tools/build_route.py 로 생성한 assets/routes 폴더의 JSON).
 * 점마다 출발부터의 거리와 시간을 갖고 있어서, 거리나 시간으로 위치·진행 방향을 바로 구할 수 있다.
 */
class Route(
    val id: String,
    val name: String,
    val direction: String,
    val startName: String,
    val endName: String,
    val nodes: List<Node>,
    val tunnels: List<ClosedFloatingPointRange<Double>>,
    /** 같은 출발 → 도착을 잇는 경로끼리 같은 값. 화면에서 대안 경로로 함께 보여준다. */
    val trip: String = id,
    /** 승용차 고속도로 통행료 추정(원). */
    val tollWon: Int = 0,
    /** 가로등이 있는 구간 (터널 포함). */
    val lighting: List<ClosedFloatingPointRange<Double>> = emptyList(),
    /** 산(지형)에 해가 가리는지 판단할 지평선. 없으면 지형을 보지 않는다. */
    val horizon: Horizon? = null,
    /** 시뮬레이션 배경(차 좌우로 지나가는 산·건물)용 도로 옆 높이. */
    val scenery: Scenery? = null,
    /** 차 주변 지형 높이 격자. */
    val corridor: Corridor? = null,
    /** 도로 양옆 실제 건물 (위치·크기·높이). */
    val buildings: Buildings? = null,
    /** 산(지형)만 반영한 지평선. 없으면 [horizon]이 곧 산 지평선. */
    val terrainHorizon: Horizon? = null,
    /** [tunnels]와 같은 순서로, 무엇이 머리 위를 덮는지. 비어 있으면 모두 터널. */
    val tunnelKinds: List<Cover> = emptyList(),
    /** 위경도 그대로의 지형 높이 (굽은 고갯길용). 있으면 3D 세계가 [corridor] 대신 쓴다. */
    val heightmap: Heightmap? = null,
) {
    /** 해를 가린 것. */
    enum class Shade { MOUNTAIN, BUILDING }

    /** 머리 위를 덮는 구조물. 터널은 산을 뚫은 것, 지하차도는 다른 길 아래, 건물 통과로는 건물 아래. */
    enum class Cover { TUNNEL, UNDERPASS, BUILDING }

    /** i번째 터널 구간의 종류. */
    fun coverOf(i: Int): Cover = tunnelKinds.getOrNull(i) ?: Cover.TUNNEL

    /** 이 지점을 덮는 구조물. 덮이지 않았으면 null. */
    fun coverAt(distanceM: Double): Cover? =
        tunnels.indexOfFirst { distanceM in it }.takeIf { it >= 0 }?.let { coverOf(it) }

    /** 산만 본 지평선 (건물 자료가 없으면 지형 지평선 그대로). */
    val mountainHorizon: Horizon? get() = terrainHorizon ?: horizon

    /** 이 지점에서 해를 가린 게 산인지 건물인지. 안 가렸으면 null. */
    fun shadeAt(distanceM: Double, sun: SunPosition): Shade? {
        if (!isTerrainShaded(distanceM, sun)) return null
        val mountain = terrainHorizon ?: return Shade.MOUNTAIN
        return if (sun.elevationDeg < mountain.elevationDeg(distanceM, sun.azimuthDeg)) Shade.MOUNTAIN else Shade.BUILDING
    }

    /** 같은 경로를 시간만 바꿔 다시 만든다 (실시간 교통 반영). */
    fun withNodes(nodes: List<Node>) = Route(id, name, direction, startName, endName, nodes, tunnels, trip, tollWon, lighting, horizon, scenery, corridor, buildings, terrainHorizon, tunnelKinds, heightmap)

    fun isLit(distanceM: Double) = lighting.any { distanceM in it }

    /** 그 지점에서 해가 산(지형) 뒤에 있는지. */
    fun isTerrainShaded(distanceM: Double, sun: SunPosition): Boolean =
        sun.isUp && horizon != null && sun.elevationDeg < horizon.elevationDeg(distanceM, sun.azimuthDeg)
    data class Node(val latitude: Double, val longitude: Double, val distanceM: Double, val elapsedS: Double)

    init {
        require(nodes.size >= 2) { "경로 점이 2개 이상이어야 함" }
    }

    val lengthM: Double get() = nodes.last().distanceM
    val durationS: Double get() = nodes.last().elapsedS

    fun positionAtFraction(fraction: Double) = positionAtDistance(fraction.coerceIn(0.0, 1.0) * lengthM)

    fun positionAtDistance(distanceM: Double): RoutePosition {
        val d = distanceM.coerceIn(0.0, lengthM)
        val (a, b, t) = segmentAt(d)
        // 진행 방향은 앞뒤 일정 거리의 두 점으로 구해 곡선에서 흔들리지 않게 한다.
        val behind = pointAt((d - HEADING_WINDOW_M).coerceAtLeast(0.0))
        val ahead = pointAt((d + HEADING_WINDOW_M).coerceAtMost(lengthM))
        return RoutePosition(
            latitude = lerp(a.latitude, b.latitude, t),
            longitude = lerp(a.longitude, b.longitude, t),
            headingDeg = bearing(behind.first, behind.second, ahead.first, ahead.second),
            distanceM = d,
            elapsedS = lerp(a.elapsedS, b.elapsedS, t),
            inTunnel = tunnels.any { d in it },
        )
    }

    private fun pointAt(d: Double): Pair<Double, Double> {
        val (a, b, t) = segmentAt(d)
        return lerp(a.latitude, b.latitude, t) to lerp(a.longitude, b.longitude, t)
    }

    /** d가 속한 구간의 두 점과 그 사이 비율. */
    private fun segmentAt(d: Double): Triple<Node, Node, Double> {
        var lo = 0
        var hi = nodes.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (nodes[mid].distanceM <= d) lo = mid else hi = mid
        }
        val a = nodes[lo]
        val b = nodes[hi]
        val span = b.distanceM - a.distanceM
        return Triple(a, b, if (span > 0) (d - a.distanceM) / span else 0.0)
    }

    companion object {
        private const val HEADING_WINDOW_M = 25.0

        fun parse(json: String): Route {
            val o = JSONObject(json)
            val points = o.getJSONArray("points")
            val nodes = (0 until points.length()).map { i ->
                val p = points.getJSONArray(i)
                Node(p.getDouble(0), p.getDouble(1), p.getDouble(2), p.getDouble(3))
            }
            return Route(
                id = o.getString("id"),
                name = o.getString("name"),
                direction = o.getString("direction"),
                startName = o.getString("startName"),
                endName = o.getString("endName"),
                nodes = nodes,
                tunnels = ranges(o.optJSONArray("tunnels")),
                trip = o.optString("trip", o.getString("id")),
                tollWon = o.optInt("tollWon", 0),
                lighting = ranges(o.optJSONArray("lighting")),
                horizon = Horizon.parse(o.optJSONObject("horizon")),
                scenery = Scenery.parse(o.optJSONObject("scenery")),
                corridor = Corridor.parse(o.optJSONObject("corridor")),
                buildings = Buildings.parse(o.optJSONObject("buildings")),
                terrainHorizon = Horizon.parse(o.optJSONObject("terrainHorizon")),
                tunnelKinds = covers(o.optJSONArray("tunnels")),
                heightmap = Heightmap.parse(o.optJSONObject("heightmap")),
            )
        }

        private fun ranges(array: JSONArray?): List<ClosedFloatingPointRange<Double>> =
            (0 until (array?.length() ?: 0)).map { i ->
                val r = array!!.getJSONArray(i)
                r.getDouble(0)..r.getDouble(1)
            }

        /** 터널 구간의 세 번째 값: "underpass"(지하차도), "building"(건물 통과로). 없으면 터널. */
        private fun covers(array: JSONArray?): List<Cover> =
            (0 until (array?.length() ?: 0)).map { i ->
                when (array!!.getJSONArray(i).optString(2)) {
                    "underpass" -> Cover.UNDERPASS
                    "building" -> Cover.BUILDING
                    else -> Cover.TUNNEL
                }
            }

        /** 두 지점 사이 초기 방위(북 0°, 시계방향). */
        fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dl = Math.toRadians(lon2 - lon1)
            val y = sin(dl) * cos(p2)
            val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
            return Math.toDegrees(atan2(y, x)).mod(360.0)
        }

        private fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
    }
}
