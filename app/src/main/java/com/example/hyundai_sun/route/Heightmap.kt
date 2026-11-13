package com.example.hyundai_sun.route

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * 위경도 그대로의 지형 높이 격자 (tools/heightmap.py, Copernicus DEM 1초 격자).
 * [Corridor]는 도로를 곧게 편 좌표라 굽이 많은 고갯길에서 격자가 접히고 겹친다: 이 격자는 어느 도로 구간에서 봐도 같은 높이다.
 */
class Heightmap(
    private val lat0: Double,
    private val lon0: Double,
    private val cellDeg: Double,
    private val rows: Int,
    private val cols: Int,
    private val unitM: Double,
    private val data: ShortArray,
    private val roadStepM: Double,
    private val road: ShortArray,
) {
    private fun v(r: Int, c: Int) = (data[r.coerceIn(0, rows - 1) * cols + c.coerceIn(0, cols - 1)].toInt() and 0xFFFF) * unitM

    private fun cr(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double =
        0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t)

    /** 실제 땅 높이(m, 해발). 격자 사이는 bicubic(Catmull-Rom)으로 매끈하게. */
    fun heightM(lat: Double, lon: Double): Double {
        val fr = (lat - lat0) / cellDeg; val fc = (lon - lon0) / cellDeg
        val r = floor(fr).toInt(); val c = floor(fc).toInt()
        val tr = fr - r; val tc = fc - c
        val p = DoubleArray(4) { i -> cr(v(r - 1 + i, c - 1), v(r - 1 + i, c), v(r - 1 + i, c + 1), v(r - 1 + i, c + 2), tc) }
        return cr(p[0], p[1], p[2], p[3], tr)
    }

    /** 출발부터 [alongM] 지점의 도로 높이(m, 해발): 계곡은 메우고 고개는 깎은 도로 경사. */
    fun roadM(alongM: Double): Double {
        val f = (alongM / roadStepM).coerceIn(0.0, road.size - 1.0)
        val i = floor(f).toInt().coerceAtMost(road.size - 2).coerceAtLeast(0)
        val t = f - i
        fun z(k: Int) = (road[k.coerceIn(0, road.size - 1)].toInt() and 0xFFFF) * unitM
        // 30 m 표본 사이를 부드럽게 (직선으로 이으면 표본마다 경사가 꺾여 3D 노면에 턱이 보인다)
        return cr(z(i - 1), z(i), z(i + 1), z(i + 2), t)
    }

    companion object {
        private fun shorts(b64: String): ShortArray {
            val buf = ByteBuffer.wrap(java.util.Base64.getDecoder().decode(b64)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(buf.remaining()).also { buf.get(it) }
        }

        fun parse(o: JSONObject?): Heightmap? = o?.let {
            Heightmap(
                it.getDouble("lat0"), it.getDouble("lon0"), it.getDouble("cellDeg"), it.getInt("rows"), it.getInt("cols"),
                it.getDouble("unitM"), shorts(it.getString("data")), it.getDouble("roadStepM"), shorts(it.getString("road")),
            )
        }
    }
}
