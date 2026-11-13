package com.example.hyundai_sun.ui.world

import com.example.hyundai_sun.route.Route
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 경로의 한 구간을 부드러운 곡선(centripetal Catmull-Rom)으로 만들어 2 m 간격으로 샘플링한 중심선.
 * 좌표는 기준점(anchor) 기준 로컬 미터: x 동쪽, y 북쪽. 도로 높이는 0 (지형은 도로 기준 상대 높이).
 */
class RoadPath private constructor(
    private val along0: Double,
    private val step: Double,
    private val xs: DoubleArray,
    private val ys: DoubleArray,
    /** 도로 높이 (m, 다리·오르막). 지형 자료의 기준 높이(땅 위 도로 = 0) 기준. */
    private val zs: DoubleArray,
    /** 우리 차도 가운데가 경로선에서 오른쪽(+)으로 떨어진 거리 (m). */
    private val offs: DoubleArray,
    /** 차가 차도 가운데에서 오른쪽(+)으로 비켜 달리는 거리 (m): 차로 수가 짝수면 차선 위가 아니라 가운데 오른쪽 차로 가운데로. */
    private val drives: DoubleArray = DoubleArray(xs.size),
    /** 로컬 미터 원점의 위경도: 로컬 좌표를 실제 위치(지형 높이 격자)로 되돌릴 때. */
    val anchorLat: Double = 0.0,
    val anchorLon: Double = 0.0,
) {
    private val metresPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))

    /** 로컬 미터 (x 동쪽, y 북쪽) → 위도, 경도. */
    fun latOf(y: Double) = anchorLat + y / 111320.0
    fun lonOf(x: Double) = anchorLon + x / metresPerDegLon
    /** 위경도 → 이 경로 조각의 로컬 미터 (x 동쪽, y 북쪽). 먼 랜드마크를 실제 자리에 세울 때. */
    fun local(lat: Double, lon: Double): Pair<Double, Double> = (lon - anchorLon) * metresPerDegLon to (lat - anchorLat) * 111320.0

    val startM get() = along0
    val endM get() = along0 + step * (xs.size - 1)

    /** 위치와 진행 방향 단위 벡터. */
    class Pose(val x: Double, val y: Double, val tx: Double, val ty: Double, val z: Double = 0.0, val off: Double = 0.0) {
        /** 오른쪽(+) 방향 단위 벡터. */
        val rx get() = ty
        val ry get() = -tx
    }

    fun pose(alongM: Double): Pose {
        val f = ((alongM - along0) / step).coerceIn(0.0, xs.size - 1.001)
        val i = f.toInt()
        val t = f - i
        val x = xs[i] * (1 - t) + xs[i + 1] * t
        val y = ys[i] * (1 - t) + ys[i + 1] * t
        val z = zs[i] * (1 - t) + zs[i + 1] * t
        val off = offs[i] * (1 - t) + offs[i + 1] * t
        // 방향은 앞뒤 몇 샘플로 평균해 매끈하게
        val a = (i - 2).coerceAtLeast(0)
        val b = (i + 3).coerceAtMost(xs.size - 1)
        var dx = xs[b] - xs[a]
        var dy = ys[b] - ys[a]
        val len = hypot(dx, dy)
        if (len > 1e-6) { dx /= len; dy /= len } else { dx = 1.0; dy = 0.0 }
        return Pose(x, y, dx, dy, z, off)
    }

    /** 열 우선 4x4: 로컬 미터 → 차 좌표(x 앞, y 왼쪽, z 위). 차는 [alongM]의 노면 위에 있다. */
    fun toCarMatrix(alongM: Double): FloatArray {
        val q = pose(alongM)
        // 차는 실제 같은 방향 차도 가운데(경로선에서 off 만큼 오른쪽)에 있다
        val f = ((alongM - along0) / step).coerceIn(0.0, xs.size - 1.001)
        val i = f.toInt(); val t = f - i
        val side = q.off + drives[i] * (1 - t) + drives[i + 1] * t
        val p = Pose(q.x + q.rx * side, q.y + q.ry * side, q.tx, q.ty, q.z)
        val m = FloatArray(16)
        // car.x = tx*(x-px) + ty*(y-py); car.y = -ty*(x-px) + tx*(y-py); car.z = z
        m[0] = p.tx.toFloat(); m[4] = p.ty.toFloat(); m[8] = 0f; m[12] = (-(p.tx * p.x + p.ty * p.y)).toFloat()
        m[1] = (-p.ty).toFloat(); m[5] = p.tx.toFloat(); m[9] = 0f; m[13] = (p.ty * p.x - p.tx * p.y).toFloat()
        m[2] = 0f; m[6] = 0f; m[10] = 1f; m[14] = (-p.z).toFloat()
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
        return m
    }

    companion object {
        const val STEP_M = 2.0

        fun build(route: Route, fromM: Double, toM: Double, elevation: ((Double) -> Double)? = null, offset: ((Double) -> Double)? = null, smoothSamples: Int = 6, drive: ((Double) -> Double)? = null): RoadPath {
            val nodes = route.nodes
            val a0 = fromM.coerceIn(0.0, route.lengthM)
            val a1 = toM.coerceIn(a0 + STEP_M, route.lengthM).coerceAtLeast(a0 + STEP_M)
            var lo = nodes.indexOfLast { it.distanceM <= a0 }.coerceAtLeast(0)
            var hi = nodes.indexOfFirst { it.distanceM >= a1 }.let { if (it < 0) nodes.lastIndex else it }
            lo = (lo - 1).coerceAtLeast(0); hi = (hi + 1).coerceAtMost(nodes.lastIndex)
            val lat0 = nodes[lo].latitude; val lon0 = nodes[lo].longitude
            val k = 111320.0 * cos(Math.toRadians(lat0))
            val px = DoubleArray(hi - lo + 1) { (nodes[lo + it].longitude - lon0) * k }
            val py = DoubleArray(hi - lo + 1) { (nodes[lo + it].latitude - lat0) * 111320.0 }
            val pd = DoubleArray(hi - lo + 1) { nodes[lo + it].distanceM }
            val n = (((a1 - a0) / STEP_M).toInt() + 1).coerceAtLeast(2)
            val xs = DoubleArray(n); val ys = DoubleArray(n)
            var seg = 0
            for (i in 0 until n) {
                val d = a0 + i * STEP_M
                while (seg < pd.size - 2 && pd[seg + 1] <= d) seg++
                val span = (pd[seg + 1] - pd[seg]).coerceAtLeast(1e-3)
                val t = ((d - pd[seg]) / span).coerceIn(0.0, 1.0)
                val (x, y) = catmull(px, py, seg, t)
                xs[i] = x; ys[i] = y
            }
            // 경로선(OSRM)이 30~40 m 마다 좌우로 몇 도씩 꺾이는 잔떨림이 있어 도로가 출렁여 보인다: 그림용 중심선만 이동 평균 두 번
            // (기본 ±12 m: 헤어핀 꼭짓점은 2 m 안쪽으로만 움직인다. 커브가 완만한 산악 고속도로는 ±34 m. 차광 계산은 원래 경로선을 쓴다)
            repeat(2) { smooth(xs, smoothSamples); smooth(ys, smoothSamples) }
            val zs = DoubleArray(n) { elevation?.invoke(a0 + it * STEP_M) ?: 0.0 }
            val offs = DoubleArray(n) { offset?.invoke(a0 + it * STEP_M) ?: 0.0 }
            val drives = DoubleArray(n) { drive?.invoke(a0 + it * STEP_M) ?: 0.0 }
            return RoadPath(a0, STEP_M, xs, ys, zs, offs, drives, lat0, lon0)
        }

        /** 반지름 [r] 샘플 이동 평균. 끝에서는 창을 대칭으로 줄여 끝점이 제자리에 남는다. */
        private fun smooth(v: DoubleArray, r: Int) {
            val src = v.copyOf()
            for (i in v.indices) {
                val w = minOf(r, i, v.lastIndex - i)
                var s = 0.0
                for (k in -w..w) s += src[i + k]
                v[i] = s / (2 * w + 1)
            }
        }

        /** centripetal Catmull-Rom, 구간 [i, i+1] 에서 t. */
        private fun catmull(px: DoubleArray, py: DoubleArray, i: Int, t: Double): Pair<Double, Double> {
            val i0 = (i - 1).coerceAtLeast(0); val i1 = i; val i2 = (i + 1).coerceAtMost(px.lastIndex); val i3 = (i + 2).coerceAtMost(px.lastIndex)
            fun dt(a: Int, b: Int) = sqrt(hypot(px[b] - px[a], py[b] - py[a])).coerceAtLeast(1e-4)
            val t0 = 0.0; val t1 = t0 + dt(i0, i1); val t2 = t1 + dt(i1, i2); val t3 = t2 + dt(i2, i3)
            if (i1 == i2) return px[i1] to py[i1]
            val u = t1 + (t2 - t1) * t
            fun axis(p: DoubleArray): Double {
                val a1 = if (t1 > t0) (t1 - u) / (t1 - t0) * p[i0] + (u - t0) / (t1 - t0) * p[i1] else p[i1]
                val a2 = (t2 - u) / (t2 - t1) * p[i1] + (u - t1) / (t2 - t1) * p[i2]
                val a3 = if (t3 > t2) (t3 - u) / (t3 - t2) * p[i2] + (u - t2) / (t3 - t2) * p[i3] else p[i2]
                val b1 = if (t2 > t0) (t2 - u) / (t2 - t0) * a1 + (u - t0) / (t2 - t0) * a2 else a2
                val b2 = if (t3 > t1) (t3 - u) / (t3 - t1) * a2 + (u - t1) / (t3 - t1) * a3 else a2
                return (t2 - u) / (t2 - t1) * b1 + (u - t1) / (t2 - t1) * b2
            }
            return axis(px) to axis(py)
        }

    }
}
