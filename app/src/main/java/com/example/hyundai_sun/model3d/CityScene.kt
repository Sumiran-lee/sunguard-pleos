package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 촬영용 도심 주행 장면의 건물 줄(도로 양옆). 차는 원점에 있고 도로가 -x 로 흐르므로 건물도 [PERIOD] 마다 반복해 옮겨 그린다.
 * 건물 바닥 그림자는 차 그림자와 같은 평면 투영 그림자로 그리고, 차가 그 그림자 속에 있는지는 [carLight] 가 같은 기하로 계산한다.
 *
 * 꼭짓점 속성: uv = 벽면 좌표(가로 m, 높이 m: 셰이더가 창 격자를 그린다), ao = (건물 톤 0..1, 지붕이면 1).
 */
object CityScene {
    const val PERIOD = 264.0

    /** 도로 반폭 5.3 m + 보도. 건물은 이보다 바깥. */
    class Building(val x0: Double, val x1: Double, val y0: Double, val y1: Double, val h: Double, val tone: Double)

    val buildings: List<Building> by lazy {
        val r = java.util.Random(20261113L)
        val out = ArrayList<Building>()
        for (side in intArrayOf(1, -1)) {
            var x = 0.0
            while (x < PERIOD - 10) {
                // 블록마다 교차로(14 m)
                val blockEnd = min(PERIOD, x + 58 + r.nextDouble() * 30)
                while (x < blockEnd - 8) {
                    val w = min(blockEnd - x, 12.0 + r.nextDouble() * 18)
                    val setback = 9.0 + r.nextDouble() * 2.5
                    val depth = 12.0 + r.nextDouble() * 14
                    // 높이: 저층 상가 ~ 고층 오피스. 가끔 아주 높다
                    val h = when (r.nextInt(10)) { 0, 1 -> 42.0 + r.nextDouble() * 30; 2, 3, 4 -> 22.0 + r.nextDouble() * 18; else -> 9.0 + r.nextDouble() * 14 }
                    val tone = if (h > 40 && r.nextBoolean()) 0.85 + r.nextDouble() * 0.15 else r.nextDouble() * 0.65
                    val ya = setback; val yb = setback + depth
                    out += Building(x, x + w - 0.6, side * ya, side * yb, h, tone)
                    x += w
                }
                x = blockEnd + 14
            }
        }
        out
    }

    /** 한 주기 분량 건물 메시(벽 4면 + 지붕). */
    val part: Part by lazy {
        val data = ArrayList<Float>()
        fun put(p: Vec3, n: Vec3, u: Double, v: Double, tone: Double, roof: Double) {
            data += p.x.toFloat(); data += p.y.toFloat(); data += p.z.toFloat()
            data += n.x.toFloat(); data += n.y.toFloat(); data += n.z.toFloat()
            data += u.toFloat(); data += v.toFloat(); data += tone.toFloat(); data += roof.toFloat()
        }
        fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, n: Vec3, w: Double, h: Double, tone: Double, roof: Double) {
            put(a, n, 0.0, 0.0, tone, roof); put(b, n, w, 0.0, tone, roof); put(c, n, w, h, tone, roof)
            put(a, n, 0.0, 0.0, tone, roof); put(c, n, w, h, tone, roof); put(d, n, 0.0, h, tone, roof)
        }
        for (b in buildings) {
            val ya = min(b.y0, b.y1); val yb = max(b.y0, b.y1)
            val w = b.x1 - b.x0; val d = yb - ya
            fun v(x: Double, y: Double, z: Double) = Vec3(x, y, z)
            // 도로 쪽(안쪽) 면, 바깥 면, 앞뒤 면
            quad(v(b.x0, ya, 0.0), v(b.x1, ya, 0.0), v(b.x1, ya, b.h), v(b.x0, ya, b.h), Vec3(0.0, -1.0, 0.0), w, b.h, b.tone, 0.0)
            quad(v(b.x1, yb, 0.0), v(b.x0, yb, 0.0), v(b.x0, yb, b.h), v(b.x1, yb, b.h), Vec3(0.0, 1.0, 0.0), w, b.h, b.tone, 0.0)
            quad(v(b.x0, yb, 0.0), v(b.x0, ya, 0.0), v(b.x0, ya, b.h), v(b.x0, yb, b.h), Vec3(-1.0, 0.0, 0.0), d, b.h, b.tone, 0.0)
            quad(v(b.x1, ya, 0.0), v(b.x1, yb, 0.0), v(b.x1, yb, b.h), v(b.x1, ya, b.h), Vec3(1.0, 0.0, 0.0), d, b.h, b.tone, 0.0)
            quad(v(b.x0, ya, b.h), v(b.x1, ya, b.h), v(b.x1, yb, b.h), v(b.x0, yb, b.h), Vec3(0.0, 0.0, 1.0), w, d, b.tone, 1.0)
        }
        Part("city", Material(Kind.MATTE, 0x8C9096), data.toFloatArray())
    }

    /** 이 주행 거리에서 그릴 건물 줄의 x 이동량들(앞뒤로 한 주기씩). */
    fun offsets(distanceM: Double): DoubleArray {
        val base = -(distanceM % PERIOD)
        return doubleArrayOf(base - PERIOD, base, base + PERIOD)
    }

    /**
     * 차가 햇빛을 받는 정도(0 = 건물 그림자 속, 1 = 햇빛). 차 길이를 따라 5점, 지붕 높이(1.5 m)에서 해 쪽으로 광선을 쏘아 건물 상자에 맞는지 본다.
     * @param sun 차량 좌표의 해 방향(단위 벡터, z > 0)
     */
    fun carLight(distanceM: Double, sun: Vec3): Float {
        if (sun.z <= 0.01) return 0f
        var lit = 0
        val offs = offsets(distanceM)
        for (k in 0 until 5) {
            val p = Vec3(-2.0 + k * 1.0, 0.0, 1.5)
            val hit = offs.any { off -> buildings.any { b -> ray(p, sun, b, off) } }
            if (!hit) lit++
        }
        return lit / 5f
    }

    private fun ray(p: Vec3, d: Vec3, b: Building, off: Double): Boolean {
        var t0 = 0.0; var t1 = 1e9
        fun slab(o: Double, dir: Double, lo: Double, hi: Double): Boolean {
            if (abs(dir) < 1e-9) return o in lo..hi
            var a = (lo - o) / dir; var c = (hi - o) / dir
            if (a > c) { val s = a; a = c; c = s }
            t0 = max(t0, a); t1 = min(t1, c)
            return t0 <= t1
        }
        return slab(p.x, d.x, b.x0 + off, b.x1 + off) && slab(p.y, d.y, min(b.y0, b.y1), max(b.y0, b.y1)) && slab(p.z, d.z, 0.0, b.h)
    }
}
