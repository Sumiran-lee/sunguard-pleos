package com.example.hyundai_sun.route

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 도로 양옆 실제 건물 (tools/buildings.py, 국토교통부 GIS건물통합정보).
 * 도로를 곧게 편 좌표로 저장되어 있고, 출발부터 거리 순으로 정렬돼 있다.
 */
class Buildings(
    /** 출발부터 거리(m). */
    private val alongM: DoubleArray,
    /** 도로에서 오른쪽(+)/왼쪽(-) 거리(m). */
    private val lateralM: FloatArray,
    /** 도로 방향 길이(m). */
    private val lengthM: FloatArray,
    /** 도로 옆 방향 폭(m). */
    private val widthM: FloatArray,
    private val heightM: FloatArray,
) {
    class Building(val alongM: Double, val lateralM: Double, val lengthM: Double, val widthM: Double, val heightM: Double)

    /** 해를 가린 건물: 실제 높이, 차에서 거리, 차에서 올려다본 각도(°), 좌우로 차지하는 각도의 절반(°). */
    class Blocker(val heightM: Double, val distanceM: Double, val elevationDeg: Double, val halfWidthDeg: Double)

    val size get() = alongM.size

    /** 출발부터 [fromM, toM] 사이 건물을 [visit]에 넘긴다. */
    inline fun forEachBetween(fromM: Double, toM: Double, visit: (Building) -> Unit) {
        var i = firstAtOrAfter(fromM)
        while (i < size) {
            val b = get(i)
            if (b.alongM > toM) break
            visit(b)
            i++
        }
    }

    /**
     * 출발부터 distanceM 지점에서 해(방위·고도)를 가리는 건물 중 가장 높이 올려다보이는 것.
     * 도로를 곧게 편 좌표라 방위는 차 진행 방향 + 건물이 놓인 쪽으로 어림한다.
     */
    fun blockerAt(distanceM: Double, headingDeg: Double, sunAzimuthDeg: Double, sunElevationDeg: Double): Blocker? {
        var best: Blocker? = null
        forEachBetween(distanceM - SHADE_FAR_M, distanceM + SHADE_FAR_M) { b ->
            val forward = b.alongM - distanceM
            val dist = kotlin.math.hypot(forward, b.lateralM)
            val radius = kotlin.math.max(b.lengthM, b.widthM) / 2
            if (dist - radius < SHADE_NEAR_M || dist > SHADE_FAR_M) return@forEachBetween
            val elevation = Math.toDegrees(kotlin.math.atan2(b.heightM - EYE_M, dist - radius * 0.5))
            if (elevation <= sunElevationDeg) return@forEachBetween
            val bearing = headingDeg + Math.toDegrees(kotlin.math.atan2(b.lateralM, forward))
            val half = Math.toDegrees(kotlin.math.atan2(radius, dist))
            val diff = kotlin.math.abs((bearing - sunAzimuthDeg + 540.0).mod(360.0) - 180.0)
            if (diff > half + AZIMUTH_SLACK_DEG) return@forEachBetween
            if (best == null || elevation > best!!.elevationDeg) best = Blocker(b.heightM, dist, elevation, half)
        }
        return best
    }

    fun get(i: Int) = Building(alongM[i], lateralM[i].toDouble(), lengthM[i].toDouble(), widthM[i].toDouble(), heightM[i].toDouble())

    fun firstAtOrAfter(m: Double): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (alongM[mid] < m) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        private const val RECORD_BYTES = 10
        // tools/buildings.py 와 같은 값: 바로 옆(방음벽 높이 안쪽)과 너무 먼 건물은 보지 않는다
        private const val SHADE_NEAR_M = 25.0
        private const val SHADE_FAR_M = 600.0
        private const val EYE_M = 1.2
        /** 지평선 자료가 5° 간격이라 그만큼 여유를 둔다. */
        private const val AZIMUTH_SLACK_DEG = 2.5

        fun parse(o: JSONObject?): Buildings? = o?.let {
            val buf = ByteBuffer.wrap(java.util.Base64.getDecoder().decode(it.getString("data"))).order(ByteOrder.LITTLE_ENDIAN)
            val n = buf.remaining() / RECORD_BYTES
            val along = DoubleArray(n)
            val lateral = FloatArray(n)
            val length = FloatArray(n)
            val width = FloatArray(n)
            val height = FloatArray(n)
            for (k in 0 until n) {
                along[k] = (buf.int.toLong() and 0xFFFFFFFFL).toDouble()
                lateral[k] = buf.short.toFloat()
                length[k] = (buf.get().toInt() and 0xFF) * 2f
                width[k] = (buf.get().toInt() and 0xFF) * 2f
                height[k] = (buf.short.toInt() and 0xFFFF).toFloat()
            }
            Buildings(along, lateral, length, width, height)
        }
    }
}
