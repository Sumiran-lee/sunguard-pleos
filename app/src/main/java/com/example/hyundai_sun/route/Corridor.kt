package com.example.hyundai_sun.route

import org.json.JSONObject
import kotlin.math.floor

/**
 * 도로를 곧게 편 좌표로 저장한 지형 높이 격자 (tools/terrain.py, Copernicus DEM 30m).
 * 시뮬레이션과 확대 지도에서 차 주변 땅을 실제 높이대로 솟게 그릴 때 쓴다.
 */
class Corridor(
    /** 진행 방향 격자 간격(m). */
    val stepM: Double,
    /** 좌우로 이 거리(m)까지 있다. */
    val lateralM: Double,
    val cols: Int,
    private val unitM: Double,
    private val zero: Int,
    private val data: ByteArray,
) {
    val rows = data.size / cols
    private val lateralStepM = 2 * lateralM / (cols - 1)

    /** 출발부터 alongM, 도로에서 오른쪽(+)/왼쪽(-) lateralM 지점이 도로보다 높은 정도(m). 사이 값은 이어서 구한다. */
    fun heightM(alongM: Double, lateralM: Double): Double {
        val r = (alongM / stepM).coerceIn(0.0, rows - 1.0)
        val c = ((lateralM + this.lateralM) / lateralStepM).coerceIn(0.0, cols - 1.0)
        val r0 = floor(r).toInt().coerceAtMost(rows - 2).coerceAtLeast(0)
        val c0 = floor(c).toInt().coerceAtMost(cols - 2).coerceAtLeast(0)
        val tr = r - r0
        val tc = c - c0
        val r1 = (r0 + 1).coerceAtMost(rows - 1)
        val top = value(r0, c0) * (1 - tc) + value(r0, c0 + 1) * tc
        val bottom = value(r1, c0) * (1 - tc) + value(r1, c0 + 1) * tc
        return top * (1 - tr) + bottom * tr
    }

    private fun value(r: Int, c: Int) = ((data[r * cols + c].toInt() and 0xFF) - zero) * unitM

    companion object {
        fun parse(o: JSONObject?): Corridor? = o?.let {
            Corridor(
                it.getDouble("stepM"), it.getDouble("lateralM"), it.getInt("cols"),
                it.getDouble("unitM"), it.getInt("zero"),
                java.util.Base64.getDecoder().decode(it.getString("data")),
            )
        }
    }
}
