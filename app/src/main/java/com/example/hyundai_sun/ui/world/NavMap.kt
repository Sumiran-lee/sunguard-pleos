package com.example.hyundai_sun.ui.world

import org.json.JSONArray
import org.json.JSONObject

/**
 * 내비 지도 자료 (tools/navmap_osm.py). 모두 도로를 곧게 편 좌표: a = 출발부터 거리(m), l = 진행 방향 오른쪽(+) 거리(m).
 *
 * 실제 자료만 담는다: OSM 도로·철도·녹지·교차로 이름, 국토부 건물 윤곽·높이. 꾸밈 요소는 없다.
 */
class NavMap(
    /** 우리 도로 높이 [a, z] (다리 = OSM layer × 7 m, 오르내림 5 %). */
    private val elevA: DoubleArray,
    private val elevZ: DoubleArray,
    /** 실제 같은 방향 차도가 경로선에서 오른쪽(+)으로 떨어진 거리 [a, m] (OSRM 경로선이 반대 차도 위에 있는 구간 보정). */
    private val offA: DoubleArray,
    private val offV: DoubleArray,
    val roads: List<Road>,
    val areas: List<Area>,
    val buildings: List<Footprint>,
    val labels: List<Label>,
    private val speed: List<Triple<Double, Double, Int>>,
    /** 도심 일반도로 경로: 반대 방향 차도·교차 도로도 실제 선형으로 그린다. */
    val city: Boolean = false,
    /** 산악 고속도로(navmap_osm.py --terrain): 도로 높이는 지형 자료를 따르고, 숲·산 터널을 그린다. */
    val mountain: Boolean = false,
    /** 왕복 2차로 지방도(navmap_osm.py --local): 중앙분리대 없이 가운데 노란 겹선, 반대 차로를 함께 그린다. */
    val local: Boolean = false,
) {
    enum class Kind { MAJOR, LINK, ARTERIAL, LOCAL, STREET, CYCLE, RAIL }

    /** 다른 도로 한 가닥. [pts] = a, l 번갈아. [z0]/[z1] 은 양 끝이 다리에 이어질 때 그 높이(오르막 시작점). */
    class Road(val kind: Kind, val widthM: Double, val lanes: Int, val oneway: Boolean, val bridge: Boolean, val layer: Int,
               val name: String, val z0: Double, val z1: Double, val pts: FloatArray) {
        val aMin = minOf(pts, 0); val aMax = maxOf(pts, 0)
    }

    class Area(val green: Boolean, val pts: FloatArray) {
        val aMin = minOf(pts, 0); val aMax = maxOf(pts, 0)
        val lMin = minOf(pts, 1); val lMax = maxOf(pts, 1)

        /** 점이 다각형 안인지 (짝홀 규칙). */
        fun contains(a: Double, l: Double): Boolean {
            if (a < aMin || a > aMax || l < lMin || l > lMax) return false
            var inside = false
            val n = pts.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val ai = pts[2 * i]; val li = pts[2 * i + 1]; val aj = pts[2 * j]; val lj = pts[2 * j + 1]
                if ((li > l) != (lj > l) && a < (aj - ai) * (l - li) / (lj - li) + ai) inside = !inside
                j = i
            }
            return inside
        }
    }

    /** 건물 바닥 윤곽(반시계, a·l) 과 실제 높이(m). */
    class Footprint(val heightM: Double, val pts: FloatArray) {
        val aMin = minOf(pts, 0); val aMax = maxOf(pts, 0)
        val lMid = (minOf(pts, 1) + maxOf(pts, 1)) / 2
    }

    enum class LabelKind { BRIDGE, ROAD, LANDMARK }
    class Label(val kind: LabelKind, val text: String, val a: Double, val l: Double, val z: Double)

    fun elevationAt(a: Double): Double = interp(elevA, elevZ, a)
    fun offsetAt(a: Double): Double = interp(offA, offV, a)

    private fun interp(xa: DoubleArray, ya: DoubleArray, a: Double): Double {
        if (xa.isEmpty()) return 0.0
        if (a <= xa[0]) return ya[0]
        if (a >= xa.last()) return ya.last()
        var lo = 0; var hi = xa.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (xa[m] <= a) lo = m else hi = m }
        val t = (a - xa[lo]) / (xa[hi] - xa[lo])
        return ya[lo] + (ya[hi] - ya[lo]) * t
    }

    /** OSM maxspeed (km/h). 모르면 null. */
    fun maxSpeedAt(a: Double): Int? = speed.firstOrNull { a >= it.first && a < it.second }?.third

    /** 점이 녹지(공원·잔디·숲) 안인지. */
    fun greenAt(a: Double, l: Double): Boolean = areas.any { it.green && it.contains(a, l) }

    companion object {
        private fun minOf(p: FloatArray, off: Int): Double { var m = Float.MAX_VALUE; var i = off; while (i < p.size) { if (p[i] < m) m = p[i]; i += 2 }; return m.toDouble() }
        private fun maxOf(p: FloatArray, off: Int): Double { var m = -Float.MAX_VALUE; var i = off; while (i < p.size) { if (p[i] > m) m = p[i]; i += 2 }; return m.toDouble() }

        private fun deci(a: JSONArray, from: Int = 0): FloatArray = FloatArray(a.length() - from) { a.getInt(from + it) / 10f }

        /** navmap JSON → [RoadsideData] (차로·다리·출구는 기존 구조로, 나머지는 [RoadsideData.map]). */
        fun parse(o: JSONObject): RoadsideData {
            fun ranges(key: String): List<Triple<Double, Double, Int>> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).mapNotNull { val r = a.getJSONArray(it); if (r.isNull(2)) null else Triple(r.getDouble(0), r.getDouble(1), r.getInt(2)) }
            }
            val elev = o.optJSONArray("elev") ?: JSONArray()
            val elevA = DoubleArray(elev.length()) { elev.getJSONArray(it).getDouble(0) }
            val elevZ = DoubleArray(elev.length()) { elev.getJSONArray(it).getDouble(1) }
            val off = o.optJSONArray("offset") ?: JSONArray()
            val offA = DoubleArray(off.length()) { off.getJSONArray(it).getDouble(0) }
            val offV = DoubleArray(off.length()) { off.getJSONArray(it).getDouble(1) }
            val roads = o.optJSONArray("roads")?.let { a ->
                (0 until a.length()).map {
                    val r = a.getJSONObject(it)
                    val kind = when (r.getString("k")) {
                        "major" -> Kind.MAJOR; "link" -> Kind.LINK; "arterial" -> Kind.ARTERIAL; "local" -> Kind.LOCAL
                        "cycle" -> Kind.CYCLE; "rail" -> Kind.RAIL; else -> Kind.STREET
                    }
                    Road(kind, r.getDouble("w"), r.optInt("n", 2), r.optInt("o") == 1, r.optInt("b") == 1, r.optInt("y"), r.optString("nm"),
                        r.optDouble("z0", 0.0), r.optDouble("z1", 0.0), deci(r.getJSONArray("p")))
                }
            } ?: emptyList()
            val areas = o.optJSONArray("areas")?.let { a ->
                (0 until a.length()).map { val r = a.getJSONObject(it); Area(r.getString("k") != "sand", deci(r.getJSONArray("p"))) }
            } ?: emptyList()
            val buildings = o.optJSONArray("buildings")?.let { a ->
                (0 until a.length()).map { val r = a.getJSONArray(it); Footprint(r.getDouble(0), deci(r, 1)) }
            } ?: emptyList()
            val labels = o.optJSONArray("labels")?.let { a ->
                (0 until a.length()).map {
                    val r = a.getJSONObject(it)
                    val k = when (r.getString("k")) { "bridge" -> LabelKind.BRIDGE; "landmark" -> LabelKind.LANDMARK; else -> LabelKind.ROAD }
                    Label(k, r.getString("t"), r.getDouble("a"), r.getDouble("l"), r.optDouble("z", 0.0))
                }
            } ?: emptyList()
            val exits = o.optJSONArray("exits")?.let { a ->
                (0 until a.length()).map {
                    val e = a.getJSONObject(it)
                    RoadsideData.Exit(e.getDouble("a"), e.optString("ref"), e.optString("name"), e.optString("nameEn"), e.optString("dest"),
                        e.optString("destRef"), e.optString("side") == "L")
                }
            } ?: emptyList()
            val lamps = o.optJSONArray("lamps")?.let { a -> (0 until a.length()).map { val r = a.getJSONArray(it); doubleArrayOf(r.getDouble(0), r.getDouble(1)) } } ?: emptyList()
            val bridges = o.optJSONArray("bridges")?.let { a -> (0 until a.length()).map { val r = a.getJSONArray(it); r.getDouble(0)..r.getDouble(1) } } ?: emptyList()
            val map = NavMap(elevA, elevZ, offA, offV, roads.sortedBy { it.aMin }, areas, buildings.sortedBy { it.aMin }, labels, ranges("maxspeed"),
                city = o.optBoolean("city"), mountain = o.optString("style").startsWith("mountain"), local = o.optString("style").endsWith("_local"))
            return RoadsideData(o.optString("source"), o.optString("fetched"), lamps, exits, bridges, ranges("lanes"), ranges("oppLanes"), map)
        }
    }
}
