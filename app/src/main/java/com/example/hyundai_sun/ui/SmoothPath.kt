package com.example.hyundai_sun.ui

import com.example.hyundai_sun.route.Route
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 화면에 그릴 때 쓰는 매끈한 경로.
 * 경로는 지도 점을 직선으로 이은 꺾은선이라 굽은 길·교차로에서 꺾인 각이 그대로 보인다.
 * 꺾이는 점마다 앞뒤 최대 [MAX_CUT_M] 구간을 2차 베지어 곡선으로 바꿔(모서리 둥글리기) 진짜 곡선처럼 그린다.
 * 직선 구간은 그대로 둬서 위치가 원래 경로와 거의 같다. 경로 거리(m)로 찾는다.
 */
class SmoothPath(route: Route) {
    /** 원래 경로 거리, 위도, 경도. */
    private val dist: DoubleArray
    private val lat: DoubleArray
    private val lon: DoubleArray

    init {
        val n = route.nodes
        val cosLat = cos(Math.toRadians(n.first().latitude))
        fun ex(i: Int) = n[i].longitude * M_PER_DEG * cosLat
        fun ny(i: Int) = n[i].latitude * M_PER_DEG
        val d = ArrayList<Double>(n.size * 3)
        val la = ArrayList<Double>(n.size * 3)
        val lo = ArrayList<Double>(n.size * 3)
        fun add(dd: Double, x: Double, y: Double) {
            if (d.isNotEmpty() && dd <= d.last()) return
            d += dd; la += y / M_PER_DEG; lo += x / (M_PER_DEG * cosLat)
        }
        add(n[0].distanceM, ex(0), ny(0))
        for (i in 1 until n.lastIndex) {
            val px = ex(i - 1); val py = ny(i - 1)
            val vx = ex(i); val vy = ny(i)
            val qx = ex(i + 1); val qy = ny(i + 1)
            val l1 = hypot(vx - px, vy - py)
            val l2 = hypot(qx - vx, qy - vy)
            if (l1 < 0.5 || l2 < 0.5) { add(n[i].distanceM, vx, vy); continue }
            val c = (((vx - px) * (qx - vx) + (vy - py) * (qy - vy)) / (l1 * l2)).coerceIn(-1.0, 1.0)
            val turnDeg = Math.toDegrees(acos(c))
            if (turnDeg < MIN_TURN_DEG) { add(n[i].distanceM, vx, vy); continue }
            val cut = min(MAX_CUT_M, min(l1, l2) * 0.45)
            val ax = vx - (vx - px) / l1 * cut; val ay = vy - (vy - py) / l1 * cut
            val bx = vx + (qx - vx) / l2 * cut; val by = vy + (qy - vy) / l2 * cut
            val dv = n[i].distanceM
            for (k in 0..STEPS) {
                val t = k.toDouble() / STEPS
                val u = 1 - t
                val x = u * u * ax + 2 * u * t * vx + t * t * bx
                val y = u * u * ay + 2 * u * t * vy + t * t * by
                add(dv - cut + 2 * cut * t, x, y)
            }
        }
        add(n.last().distanceM, ex(n.lastIndex), ny(n.lastIndex))
        dist = d.toDoubleArray(); lat = la.toDoubleArray(); lon = lo.toDoubleArray()
    }

    /** 거리 d의 (위도, 경도). */
    fun point(d: Double, out: DoubleArray) {
        val x = d.coerceIn(dist.first(), dist.last())
        var lo0 = 0; var hi = dist.lastIndex
        while (hi - lo0 > 1) { val m = (lo0 + hi) ushr 1; if (dist[m] <= x) lo0 = m else hi = m }
        val span = dist[hi] - dist[lo0]
        val t = if (span <= 0) 0.0 else (x - dist[lo0]) / span
        out[0] = lat[lo0] + (lat[hi] - lat[lo0]) * t
        out[1] = lon[lo0] + (lon[hi] - lon[lo0]) * t
    }

    private val a = DoubleArray(2)
    private val b = DoubleArray(2)

    /** 거리 d의 진행 방향(rad, 북쪽 0, 동쪽 +). 곡선 위 앞뒤 [HEADING_M] 점으로 구한다. */
    fun heading(d: Double): Double {
        point(d - HEADING_M, a); point(d + HEADING_M, b)
        val de = (b[1] - a[1]) * cos(Math.toRadians(a[0]))
        val dn = b[0] - a[0]
        return atan2(de, dn)
    }

    private fun hypot(x: Double, y: Double) = sqrt(x * x + y * y)

    companion object {
        private const val M_PER_DEG = 111_320.0
        /** 모서리를 둥글릴 때 꺾이는 점에서 앞뒤로 최대 몇 m까지 곡선으로 바꿀지. */
        const val MAX_CUT_M = 30.0
        private const val MIN_TURN_DEG = 2.0
        private const val STEPS = 8
        private const val HEADING_M = 3.0
    }
}
