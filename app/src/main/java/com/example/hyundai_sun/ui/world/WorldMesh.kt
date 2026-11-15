package com.example.hyundai_sun.ui.world

import kotlin.math.sqrt

/** 월드 꼭짓점: 위치 3, 노멀 3, uv 2, 재질 1 = float 9개. */
internal class WorldMesh {
    var data = FloatArray(1 shl 15)
        private set
    var size = 0
        private set
    val vertexCount get() = size / STRIDE

    fun trim(): FloatArray = data.copyOf(size)

    fun vertex(x: Double, y: Double, z: Double, nx: Double, ny: Double, nz: Double, u: Double, v: Double, m: Int) {
        if (size + STRIDE > data.size) data = data.copyOf(data.size * 2)
        val d = data; val o = size
        d[o] = x.toFloat(); d[o + 1] = y.toFloat(); d[o + 2] = z.toFloat()
        d[o + 3] = nx.toFloat(); d[o + 4] = ny.toFloat(); d[o + 5] = nz.toFloat()
        d[o + 6] = u.toFloat(); d[o + 7] = v.toFloat(); d[o + 8] = m.toFloat()
        size += STRIDE
    }

    fun vertex(p: P, n: P, u: Double, v: Double, m: Int) = vertex(p.x, p.y, p.z, n.x, n.y, n.z, u, v, m)

    /** 재질 값에 소수(색 변화·섞임 비율)를 담는 꼭짓점. */
    fun vertexF(p: P, n: P, u: Double, v: Double, m: Double) {
        vertex(p.x, p.y, p.z, n.x, n.y, n.z, u, v, 0)
        data[size - 1] = m.toFloat()
    }

    /** 삼각형, 노멀은 면에서 계산 (a→b→c 반시계가 앞면). */
    fun tri(a: P, b: P, c: P, m: Int, ua: Double = 0.0, va: Double = 0.0, ub: Double = 0.0, vb: Double = 0.0, uc: Double = 0.0, vc: Double = 0.0) {
        val n = (b - a).cross(c - a).unit()
        vertex(a, n, ua, va, m); vertex(b, n, ub, vb, m); vertex(c, n, uc, vc, m)
    }

    /** 사각형 a,b,c,d (반시계), 노멀은 면에서 계산. uv 는 a=(u0,v0) … c=(u1,v1). */
    fun quad(a: P, b: P, c: P, d: P, m: Int, u0: Double = 0.0, v0: Double = 0.0, u1: Double = 1.0, v1: Double = 1.0) {
        val n = (c - a).cross(d - b).unit()
        quadN(a, b, c, d, n, m, u0, v0, u1, v1)
    }

    /** 사각형, 노멀 지정. */
    fun quadN(a: P, b: P, c: P, d: P, n: P, m: Int, u0: Double = 0.0, v0: Double = 0.0, u1: Double = 1.0, v1: Double = 1.0) {
        vertex(a, n, u0, v0, m); vertex(b, n, u1, v0, m); vertex(c, n, u1, v1, m)
        vertex(a, n, u0, v0, m); vertex(c, n, u1, v1, m); vertex(d, n, u0, v1, m)
    }

    /** 꼭짓점마다 노멀·uv 를 따로 주는 사각형 (지형·도로 띠). */
    fun quadV(a: P, na: P, ua: Double, va: Double, b: P, nb: P, ub: Double, vb: Double,
              c: P, nc: P, uc: Double, vc: Double, d: P, nd: P, ud: Double, vd: Double, m: Int) {
        vertex(a, na, ua, va, m); vertex(b, nb, ub, vb, m); vertex(c, nc, uc, vc, m)
        vertex(a, na, ua, va, m); vertex(c, nc, uc, vc, m); vertex(d, nd, ud, vd, m)
    }

    /** 축에 맞춘 상자 (local 축 t·r·z 로 기울어질 수 있음): 중심 c, 반축 벡터 et, er, ez. */
    fun box(c: P, et: P, er: P, ez: P, m: Int, bottom: Boolean = false) {
        val p000 = c - et - er - ez; val p100 = c + et - er - ez; val p110 = c + et + er - ez; val p010 = c - et + er - ez
        val p001 = c - et - er + ez; val p101 = c + et - er + ez; val p111 = c + et + er + ez; val p011 = c - et + er + ez
        quadN(p001, p101, p111, p011, ez.unit(), m)              // top
        quadN(p100, p110, p111, p101, et.unit(), m)              // +t
        quadN(p010, p000, p001, p011, (-et).unit(), m)           // -t
        quadN(p110, p010, p011, p111, er.unit(), m)              // +r
        quadN(p000, p100, p101, p001, (-er).unit(), m)           // -r
        if (bottom) quadN(p010, p110, p100, p000, (-ez).unit(), m)
    }

    companion object {
        const val STRIDE = 9
    }
}

/** 간단한 3D 점/벡터 (double). */
internal data class P(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: P) = P(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: P) = P(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = P(x * s, y * s, z * s)
    operator fun unaryMinus() = P(-x, -y, -z)
    fun cross(o: P) = P(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun dot(o: P) = x * o.x + y * o.y + z * o.z
    fun length() = sqrt(x * x + y * y + z * z)
    fun unit(): P { val l = length(); return if (l > 1e-9) P(x / l, y / l, z / l) else P(0.0, 0.0, 1.0) }

    companion object { val UP = P(0.0, 0.0, 1.0) }
}
