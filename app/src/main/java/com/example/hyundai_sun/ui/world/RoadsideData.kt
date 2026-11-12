package com.example.hyundai_sun.ui.world

import android.content.res.AssetManager
import org.json.JSONObject

/**
 * 도로 옆 실제 시설 자료 (tools/roadside_osm.py, OpenStreetMap). 가로등·출구 표지는 이 자료에 있는 위치에만 세운다.
 * 자료가 없으면 세우지 않는다. 꾸밈용으로 간격을 정해 늘어놓지 않는다.
 */
class RoadsideData(
    val source: String,
    val fetched: String,
    /** [출발부터 거리 m, 오른쪽(+) 거리 m]. */
    val lamps: List<DoubleArray>,
    val exits: List<Exit>,
    /** 이 방향 차도가 다리인 구간. */
    val bridges: List<ClosedFloatingPointRange<Double>>,
    private val lanes: List<Triple<Double, Double, Int>>,
    private val oppLanes: List<Triple<Double, Double, Int>>,
    /** 내비 지도 자료(주변 도로·녹지·건물 윤곽·이름표·높이). tools/navmap_osm.py 로 만든 경로만 있다. */
    val map: NavMap? = null,
) {
    class Exit(val alongM: Double, val ref: String, val name: String, val nameEn: String, val dest: String, val destRef: String, val left: Boolean = false)

    fun onBridge(alongM: Double) = bridges.any { alongM in it }
    fun hasBridgeData() = bridges.isNotEmpty() || map != null

    /** OSM lanes 태그. 모르면 null. */
    fun lanesAt(alongM: Double): Int? = lanes.firstOrNull { alongM >= it.first && alongM <= it.second }?.third
    fun oppositeLanesAt(alongM: Double): Int? = oppLanes.firstOrNull { alongM >= it.first && alongM <= it.second }?.third

    companion object {
        /** 내비 지도(navmap/)가 있으면 그것을, 없으면 예전 도로변 자료(roadside/)를 읽는다. */
        fun load(assets: AssetManager, routeId: String): RoadsideData? = runCatching {
            NavMap.parse(JSONObject(assets.open("navmap/$routeId.json").bufferedReader().use { it.readText() }))
        }.onFailure { if (it !is java.io.FileNotFoundException) android.util.Log.e("RoadsideData", "navmap $routeId", it) }.getOrNull()
            ?: runCatching {
                parse(JSONObject(assets.open("roadside/$routeId.json").bufferedReader().use { it.readText() }))
            }.getOrNull()

        fun parse(o: JSONObject): RoadsideData {
            fun ranges(key: String): List<Triple<Double, Double, Int>> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { val r = a.getJSONArray(it); Triple(r.getDouble(0), r.getDouble(1), r.getInt(2)) }
            }
            val lamps = o.optJSONArray("lamps")?.let { a -> (0 until a.length()).map { val r = a.getJSONArray(it); doubleArrayOf(r.getDouble(0), r.getDouble(1)) } } ?: emptyList()
            val exits = o.optJSONArray("exits")?.let { a ->
                (0 until a.length()).map {
                    val e = a.getJSONObject(it)
                    Exit(e.getDouble("alongM"), e.optString("ref"), e.optString("name"), e.optString("nameEn"), e.optString("dest"), e.optString("destRef"))
                }
            } ?: emptyList()
            val bridges = o.optJSONArray("bridges")?.let { a -> (0 until a.length()).map { val r = a.getJSONArray(it); r.getDouble(0)..r.getDouble(1) } } ?: emptyList()
            return RoadsideData(o.optString("source"), o.optString("fetched"), lamps, exits, bridges, ranges("lanes"), ranges("oppLanes"))
        }
    }
}

/**
 * 강·호수 (tools/water_osm.py, OpenStreetMap natural=water). 도로를 곧게 편 격자(진행 stepM × 좌우 lateralStepM)에서
 * 물인 칸을 [행, 시작열, 끝열] 로 저장한 것. 열 0 = 왼쪽 -lateralM.
 */
class WaterData(val source: String, val fetched: String, private val stepM: Double, private val lateralStepM: Double, private val lateralM: Double,
                private val rows: Map<Int, IntArray>) {
    /** 출발부터 [alongM], 오른쪽(+) [lateralM] 지점이 물인지. */
    fun at(alongM: Double, lateralM: Double): Boolean {
        val row = rows[Math.round(alongM / stepM).toInt()] ?: return false
        val col = Math.round((lateralM + this.lateralM) / lateralStepM).toInt()
        var i = 0
        while (i < row.size) { if (col >= row[i] && col <= row[i + 1]) return true; i += 2 }
        return false
    }

    companion object {
        fun load(assets: AssetManager, routeId: String): WaterData? = runCatching {
            parse(JSONObject(assets.open("water/$routeId.json").bufferedReader().use { it.readText() }))
        }.getOrNull()

        fun parse(o: JSONObject): WaterData {
            val flat = o.getJSONArray("rows")
            val map = HashMap<Int, MutableList<Int>>()
            var i = 0
            while (i + 2 < flat.length()) {
                map.getOrPut(flat.getInt(i)) { ArrayList() }.apply { add(flat.getInt(i + 1)); add(flat.getInt(i + 2)) }
                i += 3
            }
            return WaterData(o.optString("source"), o.optString("fetched"), o.getDouble("stepM"), o.getDouble("lateralStepM"), o.getDouble("lateralM"),
                map.mapValues { it.value.toIntArray() })
        }
    }
}
