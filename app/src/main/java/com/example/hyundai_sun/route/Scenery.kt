package com.example.hyundai_sun.route

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 시뮬레이션에서 차 좌우로 지나가는 배경을 그리기 위한 도로 옆 높이 (tools/terrain.py).
 * 지형 자료의 높이로 산·숲·건물 단지의 대략적인 크기를, 시가지 여부로 산을 그릴지 건물을 그릴지 정한다. 그림용이다.
 */
class Scenery(
    private val stepM: Double,
    private val unitM: Double,
    private val data: ByteArray,
    private val urban: ByteArray,
) {
    /** 도로보다 높은 정도(m). 가까이 = 옆 40~200m, 멀리 = 300~1500m. */
    data class Side(val leftNearM: Double, val leftFarM: Double, val rightNearM: Double, val rightFarM: Double, val urban: Boolean)

    private val count = data.size / 4

    fun at(distanceM: Double): Side {
        val i = (distanceM / stepM).roundToInt().coerceIn(0, count - 1)
        fun h(k: Int) = (data[i * 4 + k].toInt() and 0xFF) * unitM
        return Side(h(0), h(1), h(2), h(3), urban.getOrNull(i)?.toInt() == 1)
    }

    companion object {
        fun parse(o: JSONObject?): Scenery? = o?.let {
            val decoder = java.util.Base64.getDecoder()
            Scenery(it.getDouble("stepM"), it.getDouble("unitM"), decoder.decode(it.getString("data")), decoder.decode(it.optString("urban", "")))
        }
    }
}
