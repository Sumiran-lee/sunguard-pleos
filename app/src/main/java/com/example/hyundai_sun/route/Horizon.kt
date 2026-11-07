package com.example.hyundai_sun.route

import org.json.JSONObject
import kotlin.math.floor

/**
 * 경로 위 지형 지평선 (tools/terrain.py). 일정 간격마다 방위별로 "이 각도보다 낮은 해는 산에 가려진다".
 * 지표면 높이 자료라 큰 숲·건물 단지도 대략 들어간다.
 */
class Horizon(
    private val stepM: Double,
    private val azStepDeg: Double,
    private val offsetDeg: Double,
    private val scale: Double,
    private val data: ByteArray,
) {
    private val directions = (360.0 / azStepDeg).toInt()
    private val count = data.size / directions

    /** 출발부터 distanceM 지점에서 azimuthDeg 방향 지평선의 높이(°). 방위 사이는 이어서 보간한다. */
    fun elevationDeg(distanceM: Double, azimuthDeg: Double): Double {
        val i = (distanceM / stepM).toInt().coerceIn(0, count - 1)
        val a = azimuthDeg.mod(360.0) / azStepDeg
        val j0 = floor(a).toInt() % directions
        val j1 = (j0 + 1) % directions
        val t = a - floor(a)
        return value(i, j0) * (1 - t) + value(i, j1) * t
    }

    private fun value(i: Int, j: Int) = (data[i * directions + j].toInt() and 0xFF) / scale - offsetDeg

    companion object {
        fun parse(o: JSONObject?): Horizon? = o?.let {
            Horizon(
                it.getDouble("stepM"),
                it.getDouble("azStepDeg"),
                it.getDouble("offsetDeg"),
                it.getDouble("scale"),
                java.util.Base64.getDecoder().decode(it.getString("data")),
            )
        }
    }
}
