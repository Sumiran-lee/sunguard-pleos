package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 차체 곡면을 만드는 작은 모델링 커널.
 *
 * 1) 형상은 암시적 솔리드([Field], 안쪽 양수)로 정의한다. 매끄러운 기본 면(옆면, 앞·뒤 얼굴, 윗면)을
 *    곡률이 이어지는 필렛([Blend.fillet])으로 교차시켜 만든다. 모서리 반지름을 자리마다 바꿀 수 있다.
 * 2) 겉면은 뼈대에서 쏜 광선으로 훑어([Shell]) 격자로 만든다. 줄 간격은 길이와 꺾임 각으로 정해
 *    평평한 곳은 성기게, 모서리는 촘촘하게 나눈다. 법선은 솔리드의 기울기에서 구해 항상 매끈하다.
 * 3) 창·패널 틈·휠 아치·램프 자리는 격자를 스칼라 함수로 잘라([Patch.split]) 만든다. 자른 선은 곡면 위에서
 *    이분법으로 찾으므로 격자 크기와 상관없이 정확하다. 잘린 가장자리에는 벽을 세울 수 있다([Patch.Cut.wall]).
 */

/** 암시적 솔리드. 안쪽이 양수, 표면이 0. 값은 표면까지 거리(m)에 가깝게 만든다. */
fun interface Field {
    fun at(x: Double, y: Double, z: Double): Double
}

/** C2 자연 3차 스플라인. 점은 (x0, y0, x1, y1, ...) x 오름차순. 범위 밖은 끝 기울기로 곧게 잇는다. */
class Spline(vararg p: Double) {
    private val n = p.size / 2
    private val xs = DoubleArray(n) { p[2 * it] }
    private val ys = DoubleArray(n) { p[2 * it + 1] }
    private val m = DoubleArray(n)

    init {
        // 삼중대각 풀이(자연 경계: 양 끝 2차 도함수 0)
        val c = DoubleArray(n)
        val d = DoubleArray(n)
        for (i in 1 until n - 1) {
            val h0 = xs[i] - xs[i - 1]
            val h1 = xs[i + 1] - xs[i]
            val a = h0 / 6
            val b = (h0 + h1) / 3
            val r = (ys[i + 1] - ys[i]) / h1 - (ys[i] - ys[i - 1]) / h0
            val k = b - a * c[i - 1]
            c[i] = (h1 / 6) / k
            d[i] = (r - a * d[i - 1]) / k
        }
        for (i in n - 2 downTo 1) m[i] = d[i] - c[i] * m[i + 1]
    }

    private fun segment(x: Double): Int {
        var lo = 0
        var hi = n - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (xs[mid] <= x) lo = mid else hi = mid - 1
        }
        return lo
    }

    operator fun invoke(x: Double): Double {
        if (x <= xs[0]) return ys[0] + slope(xs[0]) * (x - xs[0])
        if (x >= xs[n - 1]) return ys[n - 1] + slope(xs[n - 1]) * (x - xs[n - 1])
        val i = segment(x)
        val h = xs[i + 1] - xs[i]
        val a = (xs[i + 1] - x) / h
        val b = (x - xs[i]) / h
        return a * ys[i] + b * ys[i + 1] + ((a * a * a - a) * m[i] + (b * b * b - b) * m[i + 1]) * h * h / 6
    }

    fun slope(x: Double): Double {
        val q = x.coerceIn(xs[0], xs[n - 1])
        val i = segment(q)
        val h = xs[i + 1] - xs[i]
        val a = (xs[i + 1] - q) / h
        val b = (q - xs[i]) / h
        return (ys[i + 1] - ys[i]) / h + (-(3 * a * a - 1) * m[i] + (3 * b * b - 1) * m[i + 1]) * h / 6
    }
}

object Blend {
    /**
     * 두 면의 둥근 교차. a, b 는 각 면 안쪽으로 잰 거리, r 은 필렛 크기.
     * p=2 는 원호, p>2 는 이웃 면과 곡률이 이어지는 블렌드(반사 줄무늬가 꺾이지 않는다). r=0 이면 날 선 모서리.
     */
    fun fillet(a: Double, b: Double, r: Double, p: Double = 2.6): Double {
        val m = min(a, b)
        if (r <= 1e-9 || m >= r) return m
        val u = max(r - a, 0.0)
        val v = max(r - b, 0.0)
        if (u == 0.0) return r - v
        if (v == 0.0) return r - u
        return r - (u.pow(p) + v.pow(p)).pow(1 / p)
    }

    fun smooth(e0: Double, e1: Double, x: Double): Double {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
        return t * t * t * (t * (6 * t - 15) + 10)
    }

    fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t
}

/** 매개변수 (u, v) → 표면 점. 광선이 표면을 못 만나면 null. normal 은 그 점의 바깥 단위 법선. */
class Sheet(val point: (Double, Double) -> Vec3?, val normal: (Vec3) -> Vec3)

/** 여러 [Patch] 가 함께 쓰는 꼭짓점 묶음. */
class Verts(val sheet: Sheet) {
    var u = DoubleArray(4096)
    var v = DoubleArray(4096)
    val p = ArrayList<Vec3>()
    val n = ArrayList<Vec3?>()
    val base = ArrayList<Vec3?>()

    fun add(pu: Double, pv: Double, point: Vec3, normal: Vec3? = null): Int {
        val i = p.size
        if (i == u.size) { u = u.copyOf(i * 2); v = v.copyOf(i * 2) }
        u[i] = pu; v[i] = pv
        p.add(point); n.add(normal); base.add(normal)
        return i
    }

    fun baseNormal(i: Int): Vec3 = base[i] ?: sheet.normal(p[i]).also { base[i] = it }
    fun normal(i: Int): Vec3 = n[i] ?: baseNormal(i).also { n[i] = it }
}

/** 삼각형 목록(꼭짓점 번호 3개씩). */
class Patch(val verts: Verts, val tris: IntArray) {
    val triangleCount get() = tris.size / 3

    /** Each side owns its bevel normals; finishing one side must not deform the other. */
    fun copy(): Patch {
        val fresh = Verts(verts.sheet)
        for (i in verts.p.indices) {
            fresh.add(verts.u[i], verts.v[i], verts.p[i], verts.base[i])
            fresh.n[i] = verts.n[i]
        }
        return Patch(fresh, tris.copyOf())
    }

    /**
     * [keep] 은 g ≥ 0 인 쪽, [drop] 은 나머지. [edges] 는 자른 선의 선분(자른 꼭짓점 a, b, 그리고 keep 쪽 꼭짓점 k)을 3개씩.
     */
    class Cut(val keep: Patch, val drop: Patch, val edges: IntArray) {
        /**
         * 자른 가장자리에서 표면 안쪽으로 깊이 [depth] 의 벽을 세운다(패널 틈·창 턱).
         * 벽 법선은 keep 쪽에서 틈 쪽을 향한다.
         * @param lean 벽 아랫변을 틈 쪽으로 미는 거리(0 이면 표면에 수직)
         */
        fun wall(b: MeshBuilder, tag: Tag, depth: Double, lean: Double = 0.0, xf: Xf = Xf.IDENTITY) {
            val vs = keep.verts
            fun out(i: Int, j: Int, k: Int): Vec3 {
                val e = (vs.p[j] - vs.p[i]).normalized()
                val w = (vs.p[i] + vs.p[j]) * 0.5 - vs.p[k]
                return (w - e * (w dot e)).normalized()
            }
            for (t in edges.indices step 3) {
                val i = edges[t]
                val j = edges[t + 1]
                val o = out(i, j, edges[t + 2])
                val a = vs.p[i]
                val c = vs.p[j]
                val a2 = a - vs.baseNormal(i) * depth + o * lean
                val c2 = c - vs.baseNormal(j) * depth + o * lean
                val n = xf.normal(o)
                b.tri(tag, xf.point(a), xf.point(c), xf.point(c2), n, n, n)
                b.tri(tag, xf.point(a), xf.point(c2), xf.point(a2), n, n, n)
            }
        }

        /** 자른 가장자리 꼭짓점의 법선을 틈 쪽으로 [deg] 도 눕힌다(패널 모서리가 빛을 받는 둥근 턱). */
        fun bevel(deg: Double) {
            val vs = keep.verts
            val acc = HashMap<Int, Vec3>()
            for (t in edges.indices step 3) {
                val i = edges[t]
                val j = edges[t + 1]
                val e = (vs.p[j] - vs.p[i]).normalized()
                val w = (vs.p[i] + vs.p[j]) * 0.5 - vs.p[edges[t + 2]]
                val o = (w - e * (w dot e)).normalized()
                acc[i] = (acc[i] ?: Vec3(0.0, 0.0, 0.0)) + o
                acc[j] = (acc[j] ?: Vec3(0.0, 0.0, 0.0)) + o
            }
            val a = Math.toRadians(deg)
            for ((i, o) in acc) {
                val n = vs.baseNormal(i)
                val d = (o - n * (o dot n)).normalized()
                vs.n[i] = (n * cos(a) + d * sin(a)).normalized()
            }
        }
    }

    /** g(점) 의 부호로 나눈다. 경계는 실제 삼각형의 변 위에서 찾아 이웃 면과 틈이 벌어지지 않는다. */
    fun split(g: (Vec3) -> Double): Cut {
        val vs = verts
        val value = HashMap<Int, Double>()
        fun gv(i: Int) = value.getOrPut(i) { g(vs.p[i]) }
        val crossing = HashMap<Long, Int>()
        fun cross(i: Int, j: Int): Int {
            // i 는 g ≥ 0, j 는 g < 0
            val key = if (i < j) i.toLong() shl 32 or j.toLong() else j.toLong() shl 32 or i.toLong()
            return crossing.getOrPut(key) {
                // Clip the rendered triangle, not the underlying analytic surface. Recasting
                // an already clipped edge can jump between shell branches and open cracks.
                var lo = 0.0
                var hi = 1.0
                repeat(24) {
                    val mid = (lo + hi) / 2
                    val q = vs.p[i] + (vs.p[j] - vs.p[i]) * mid
                    if (g(q) >= 0) lo = mid else hi = mid
                }
                val t = (lo + hi) / 2
                vs.add(
                    vs.u[i] + (vs.u[j] - vs.u[i]) * t,
                    vs.v[i] + (vs.v[j] - vs.v[i]) * t,
                    vs.p[i] + (vs.p[j] - vs.p[i]) * t,
                    (vs.baseNormal(i) * (1 - t) + vs.baseNormal(j) * t).normalized(),
                )
            }
        }
        val keep = IntList()
        val drop = IntList()
        val edges = IntList()
        for (t in tris.indices step 3) {
            val a = tris[t]
            val b = tris[t + 1]
            val c = tris[t + 2]
            val ia = gv(a) >= 0
            val ib = gv(b) >= 0
            val ic = gv(c) >= 0
            val count = (if (ia) 1 else 0) + (if (ib) 1 else 0) + (if (ic) 1 else 0)
            when (count) {
                3 -> keep.add(a, b, c)
                0 -> drop.add(a, b, c)
                else -> {
                    // 혼자 다른 꼭짓점 p, 나머지 q, r (돌림 순서 유지)
                    val (p, q, r) = when {
                        ia == ib -> Triple(c, a, b)
                        ia == ic -> Triple(b, c, a)
                        else -> Triple(a, b, c)
                    }
                    val alone = gv(p) >= 0
                    val pq = if (alone) cross(p, q) else cross(q, p)
                    val pr = if (alone) cross(p, r) else cross(r, p)
                    val single = if (alone) keep else drop
                    val pair = if (alone) drop else keep
                    single.add(p, pq, pr)
                    pair.add(pq, q, r)
                    pair.add(pq, r, pr)
                    edges.add(pq, pr, if (alone) p else q)
                }
            }
        }
        return Cut(Patch(vs, keep.toArray()), Patch(vs, drop.toArray()), edges.toArray())
    }

    /** g ≥ 0 인 쪽만. */
    fun keep(g: (Vec3) -> Double): Patch = split(g).keep

    /**
     * 모든 g 가 ≥ 0 인 영역을 떼어 낸다. 조건을 하나씩 차례로 잘라서, 격자 한 칸보다 얇은 띠도 놓치지 않는다
     * (각 g 는 그 근처에서 한쪽으로만 변하는 매끄러운 함수여야 한다. 띠는 아래 끝과 위 끝을 따로 준다).
     * @return keep 은 나머지, drop 은 떼어 낸 영역, edges 는 둘의 경계(나머지 쪽 기준)
     */
    fun carve(vararg g: (Vec3) -> Double): Cut {
        var inside = this
        val outside = IntList()
        for (f in g) {
            val c = inside.split(f)
            for (t in c.drop.tris) outside.add(t)
            inside = c.keep
            if (inside.tris.isEmpty()) break
        }
        val rest = Patch(verts, outside.toArray())
        // 경계: 나머지 쪽 삼각형의 변 가운데 떼어 낸 영역과 함께 쓰는 변
        val shared = HashSet<Long>()
        fun key(i: Int, j: Int) = if (i < j) i.toLong() shl 32 or j.toLong() else j.toLong() shl 32 or i.toLong()
        val it = inside.tris
        for (t in it.indices step 3) {
            shared.add(key(it[t], it[t + 1])); shared.add(key(it[t + 1], it[t + 2])); shared.add(key(it[t + 2], it[t]))
        }
        val edges = IntList()
        val ot = rest.tris
        for (t in ot.indices step 3) {
            val a = ot[t]; val b = ot[t + 1]; val c = ot[t + 2]
            if (key(a, b) in shared) edges.add(a, b, c)
            if (key(b, c) in shared) edges.add(b, c, a)
            if (key(c, a) in shared) edges.add(c, a, b)
        }
        return Cut(rest, inside, edges.toArray())
    }

    operator fun plus(o: Patch) = Patch(verts, tris + o.tris)

    /** @param offset 표면 법선 반대쪽(안쪽)으로 밀어 넣는 깊이 */
    fun emit(b: MeshBuilder, tag: Tag, xf: Xf = Xf.IDENTITY, offset: Double = 0.0) {
        val vs = verts
        for (t in tris.indices step 3) {
            val i = tris[t]
            val j = tris[t + 1]
            val k = tris[t + 2]
            val ni = vs.normal(i)
            val nj = vs.normal(j)
            val nk = vs.normal(k)
            b.tri(
                tag,
                xf.point(vs.p[i] - vs.baseNormal(i) * offset), xf.point(vs.p[j] - vs.baseNormal(j) * offset), xf.point(vs.p[k] - vs.baseNormal(k) * offset),
                xf.normal(ni), xf.normal(nj), xf.normal(nk),
            )
        }
    }
}

/** 모델링 좌표 → 차량 좌표(점과 법선). */
class Xf(val point: (Vec3) -> Vec3, val normal: (Vec3) -> Vec3) {
    companion object {
        val IDENTITY = Xf({ it }, { it })
    }
}

class IntList {
    private var a = IntArray(1024)
    var size = 0
        private set

    fun add(x: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = x
    }

    fun add(x: Int, y: Int, z: Int) { add(x); add(y); add(z) }
    fun toArray() = a.copyOf(size)
}

/**
 * 솔리드 겉면을 뼈대에서 쏜 광선으로 훑는 매개화.
 *
 * 뼈대는 둘레 매개변수 τ∈[0,1] 마다 아래 점 A, 위 점 B, 수평 바깥 방향 N 을 준다(B−A 는 N 과 수직축이 이루는 평면 안).
 * 세로 매개변수 s:
 *  - [0,1] 벽: A→B 선분 위 점에서 선분에 수직인 바깥 방향으로 쏜다.
 *  - [1,2] 부채: B 에서 그 방향을 수직 위쪽까지 돌린다(벽과 윗면이 만나는 모서리).
 *  - [2,3] 뚜껑: B 의 평면 위치에서 spine(τ) 까지 가며 위로 쏜다(윗면).
 */
class Shell(
    val field: Field,
    private val skeleton: (Double) -> Frame,
    private val reach: Double = 1.6,
    private val step: Double = 0.03,
    /** 법선을 잴 면(없으면 [field]). 합집합의 날 선 이음 근처 점이 다른 면의 법선을 갖지 않게 한다. */
    private val normalField: Field? = null,
) {
    /** @param a 아래 점, b 위 점(둘 다 솔리드 안쪽), n 수평 바깥 단위 방향(x, y), spine 윗면에서 모이는 평면 점(x, y) */
    class Frame(val a: Vec3, val b: Vec3, val nx: Double, val ny: Double, val sx: Double, val sy: Double)

    val sheet = Sheet(::point, ::normal)

    fun normal(p: Vec3): Vec3 {
        val h = 1e-4
        val field = normalField ?: this.field
        val gx = field.at(p.x + h, p.y, p.z) - field.at(p.x - h, p.y, p.z)
        val gy = field.at(p.x, p.y + h, p.z) - field.at(p.x, p.y - h, p.z)
        val gz = field.at(p.x, p.y, p.z + h) - field.at(p.x, p.y, p.z - h)
        return Vec3(-gx, -gy, -gz).normalized()
    }

    /** 원점(안쪽)에서 방향 d 로 처음 표면을 만나는 점. */
    fun cast(o: Vec3, d: Vec3): Vec3? {
        var t0 = 0.0
        var f0 = field.at(o.x, o.y, o.z)
        if (f0 <= 0) return null
        var t1 = 0.0
        var f1 = f0
        while (f1 > 0) {
            t0 = t1; f0 = f1
            // 거리에 가까운 값이므로 그만큼은 안전하게 건너뛴다
            t1 = t0 + max(step, f0 * 0.9)
            if (t1 > reach) return null
            f1 = field.at(o.x + d.x * t1, o.y + d.y * t1, o.z + d.z * t1)
        }
        // 일리노이 법
        var side = 0
        repeat(40) {
            val t = (t0 * f1 - t1 * f0) / (f1 - f0)
            val f = field.at(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t)
            if (abs(f) < 1e-9 || t1 - t0 < 1e-9) return Vec3(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t)
            if (f > 0) {
                t0 = t; f0 = f
                if (side == 1) f1 *= 0.5
                side = 1
            } else {
                t1 = t; f1 = f
                if (side == -1) f0 *= 0.5
                side = -1
            }
        }
        val t = (t0 + t1) / 2
        return Vec3(o.x + d.x * t, o.y + d.y * t, o.z + d.z * t)
    }

    fun point(tau: Double, s: Double): Vec3? {
        val f = skeleton(tau)
        val ab = f.b - f.a
        val len = ab.length()
        // A→B 를 (수평 N 성분, 수직 성분)으로
        val eh = (ab.x * f.nx + ab.y * f.ny) / len
        val ev = ab.z / len
        // 수직 바깥 방향: (N, 위) 평면에서 −90° 돌린 것
        val ph = ev
        val pv = -eh
        return when {
            s <= 1.0 -> cast(f.a + ab * s.coerceAtLeast(0.0), Vec3(f.nx * ph, f.ny * ph, pv))
            s <= 2.0 -> {
                val full = acos(pv.coerceIn(-1.0, 1.0)) // 수직 위까지 남은 각
                val beta = full * (s - 1.0)
                val h = ph * cos(beta) - pv * sin(beta)
                val w = ph * sin(beta) + pv * cos(beta)
                // (ph, pv) 를 위쪽으로 beta 만큼 돌린다
                val hh = if (ph >= 0) h else -h
                cast(f.b, Vec3(f.nx * hh, f.ny * hh, w))
            }
            else -> {
                val w = (s - 2.0).coerceAtMost(1.0)
                cast(Vec3(f.b.x + (f.sx - f.b.x) * w, f.b.y + (f.sy - f.b.y) * w, f.b.z), Vec3(0.0, 0.0, 1.0))
            }
        }
    }

    /**
     * 둘레 줄(τ) 위치를 정한다: 몇 가지 높이에서 훑어, 길이 [l0] 또는 꺾임 [thetaDeg] 마다 한 줄.
     */
    fun columns(levels: DoubleArray, l0: Double, thetaDeg: Double, dense: Int = 900, extra: DoubleArray = DoubleArray(0)): DoubleArray {
        val weight = DoubleArray(dense)
        val theta = Math.toRadians(thetaDeg)
        for (s in levels) {
            val pts = Array(dense + 1) { point(it.toDouble() / dense, s) }
            for (k in 0 until dense) {
                val a = pts[k] ?: continue
                val b = pts[k + 1] ?: continue
                var w = (b - a).length() / l0
                val c = pts.getOrNull(k + 2)
                if (c != null) w += angle(b - a, c - b) / theta
                weight[k] = max(weight[k], w)
            }
        }
        return place(weight, 1.0 / dense) + extra
    }

    /** 누적 가중치를 같은 간격으로 나눈 매개변수 값들(0 과 끝 포함). */
    private fun place(weight: DoubleArray, ds: Double): DoubleArray {
        val total = weight.sum()
        val count = max(2, ceil(total).toInt())
        val out = DoubleArray(count + 1)
        var k = 0
        var acc = 0.0
        for (j in 0..count) {
            val target = total * j / count
            while (k < weight.size - 1 && acc + weight[k] < target) { acc += weight[k]; k++ }
            val frac = if (weight[k] > 1e-12) ((target - acc) / weight[k]).coerceIn(0.0, 1.0) else 0.0
            out[j] = (k + frac) * ds
        }
        out[count] = weight.size * ds
        return out
    }

    private fun angle(a: Vec3, b: Vec3): Double {
        val la = a.length()
        val lb = b.length()
        if (la < 1e-9 || lb < 1e-9) return 0.0
        return acos(((a dot b) / (la * lb)).coerceIn(-1.0, 1.0))
    }

    /**
     * 격자를 만든다. 세로 줄마다 s 를 따로 정해(길이 [l0], 꺾임 [thetaDeg]) 모서리에 줄이 몰린다.
     * @param rows 세로 칸 수(모든 줄이 같다)
     */
    fun grid(taus: DoubleArray, rows: Int, l0: Double, thetaDeg: Double, sFrom: Double = 0.0, sTo: Double = 3.0, dense: Int = 260): Patch {
        val verts = Verts(sheet)
        val theta = Math.toRadians(thetaDeg)
        val index = Array(taus.size) { IntArray(rows + 1) { -1 } }
        val ds = (sTo - sFrom) / dense
        for ((i, tau) in taus.withIndex()) {
            val pts = Array(dense + 1) { point(tau, sFrom + ds * it) }
            val weight = DoubleArray(dense)
            for (k in 0 until dense) {
                val a = pts[k] ?: continue
                val b = pts[k + 1] ?: continue
                var w = (b - a).length() / l0
                val c = pts.getOrNull(k + 2)
                if (c != null) w += angle(b - a, c - b) / theta
                weight[k] = w
            }
            val total = weight.sum()
            var k = 0
            var acc = 0.0
            for (j in 0..rows) {
                val target = total * j / rows
                while (k < dense - 1 && acc + weight[k] < target) { acc += weight[k]; k++ }
                val frac = if (weight[k] > 1e-12) ((target - acc) / weight[k]).coerceIn(0.0, 1.0) else 0.0
                val s = if (j == rows) sTo else sFrom + (k + frac) * ds
                val p = point(tau, s) ?: continue
                index[i][j] = verts.add(tau, s, p)
            }
        }
        val tris = IntList()
        for (i in 0 until taus.size - 1) for (j in 0 until rows) {
            val a = index[i][j]
            val b = index[i + 1][j]
            val c = index[i + 1][j + 1]
            val d = index[i][j + 1]
            if (a < 0 || b < 0 || c < 0 || d < 0) continue
            tris.add(a, b, c)
            tris.add(a, c, d)
        }
        return Patch(verts, tris.toArray())
    }

    companion object {
        /**
         * 모서리가 둥근 직사각형 윤곽(평면). τ=0 은 앞 중심, 0.5 근처가 옆, 1 은 뒤 중심. 길이 비례로 매개화한다.
         * @return (x, y, 바깥 법선 x, 법선 y). x 는 뒤로 갈수록 커지는 좌표(n).
         */
        fun roundedRect(front: Double, rear: Double, half: Double, radius: Double): (Double) -> DoubleArray {
            val flat = half - radius
            val arc = Math.PI / 2 * radius
            val side = rear - front - 2 * radius
            val total = flat + arc + side + arc + flat
            return { tau ->
                var d = tau.coerceIn(0.0, 1.0) * total
                when {
                    d <= flat -> doubleArrayOf(front, d, -1.0, 0.0)
                    d <= flat + arc -> {
                        val a = (d - flat) / radius
                        doubleArrayOf(front + radius - radius * cos(a), flat + radius * sin(a), -cos(a), sin(a))
                    }
                    d <= flat + arc + side -> doubleArrayOf(front + radius + (d - flat - arc), half, 0.0, 1.0)
                    d <= flat + arc + side + arc -> {
                        val a = (d - flat - arc - side) / radius
                        doubleArrayOf(rear - radius + radius * sin(a), flat + radius * cos(a), sin(a), cos(a))
                    }
                    else -> {
                        d -= flat + arc + side + arc
                        doubleArrayOf(rear, flat - d, 1.0, 0.0)
                    }
                }
            }
        }
    }
}

internal fun dist2(ax: Double, ay: Double, bx: Double, by: Double) = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))

/** 모서리가 둥근 볼록 다각형(2D). at() 은 안쪽으로 잰 거리(안쪽 양수). 점은 (x0, y0, x1, y1, ...) 둘레 순서. */
class Convex(private val r: Double, vararg p: Double) {
    private val count = p.size / 2
    private val ax = DoubleArray(count) { p[2 * it] }
    private val ay = DoubleArray(count) { p[2 * it + 1] }
    private val nx = DoubleArray(count)
    private val ny = DoubleArray(count)

    init {
        var area = 0.0
        for (i in 0 until count) {
            val j = (i + 1) % count
            area += ax[i] * ay[j] - ax[j] * ay[i]
        }
        val turn = if (area > 0) 1.0 else -1.0
        for (i in 0 until count) {
            val j = (i + 1) % count
            val ex = ax[j] - ax[i]
            val ey = ay[j] - ay[i]
            val len = sqrt(ex * ex + ey * ey)
            // 안쪽 법선
            nx[i] = -ey / len * turn
            ny[i] = ex / len * turn
        }
    }

    fun at(x: Double, y: Double): Double {
        var d = (x - ax[0]) * nx[0] + (y - ay[0]) * ny[0]
        for (i in 1 until count) d = Blend.fillet(d, (x - ax[i]) * nx[i] + (y - ay[i]) * ny[i], r)
        return d
    }
}

/** 꺾은선(2D). dist() 는 선까지의 거리. [smooth] 는 점들을 지나는 매끄러운 곡선으로 촘촘히 다시 찍는다. */
class Path2(private val closed: Boolean, private val p: DoubleArray) {
    private val count = p.size / 2

    fun dist(x: Double, y: Double): Double {
        var best = Double.MAX_VALUE
        val last = if (closed) count else count - 1
        for (i in 0 until last) {
            val j = (i + 1) % count
            val ax = p[2 * i]
            val ay = p[2 * i + 1]
            val ex = p[2 * j] - ax
            val ey = p[2 * j + 1] - ay
            val t = (((x - ax) * ex + (y - ay) * ey) / (ex * ex + ey * ey)).coerceIn(0.0, 1.0)
            val dx = x - (ax + ex * t)
            val dy = y - (ay + ey * t)
            val d = dx * dx + dy * dy
            if (d < best) best = d
        }
        return sqrt(best)
    }

    /** 부호 있는 거리: 선의 진행 방향 왼쪽이 양수. */
    fun signed(x: Double, y: Double): Double {
        var best = Double.MAX_VALUE
        var sign = 1.0
        val last = if (closed) count else count - 1
        for (i in 0 until last) {
            val j = (i + 1) % count
            val ax = p[2 * i]
            val ay = p[2 * i + 1]
            val ex = p[2 * j] - ax
            val ey = p[2 * j + 1] - ay
            val t = (((x - ax) * ex + (y - ay) * ey) / (ex * ex + ey * ey)).coerceIn(0.0, 1.0)
            val dx = x - (ax + ex * t)
            val dy = y - (ay + ey * t)
            val d = dx * dx + dy * dy
            if (d < best) { best = d; sign = if (ex * (y - ay) - ey * (x - ax) >= 0) 1.0 else -1.0 }
        }
        return sign * sqrt(best)
    }

    companion object {
        fun line(vararg p: Double) = Path2(false, p)

        /** 점들을 지나는 캣멀-롬 곡선을 [per] 등분씩 찍은 꺾은선. */
        fun smooth(closed: Boolean, per: Int, vararg p: Double): Path2 {
            val n = p.size / 2
            fun pt(i: Int): Int = if (closed) ((i % n) + n) % n else i.coerceIn(0, n - 1)
            val out = ArrayList<Double>()
            val segments = if (closed) n else n - 1
            for (i in 0 until segments) for (k in 0 until per) {
                val t = k.toDouble() / per
                for (c in 0..1) {
                    val p0 = p[2 * pt(i - 1) + c]
                    val p1 = p[2 * pt(i) + c]
                    val p2 = p[2 * pt(i + 1) + c]
                    val p3 = p[2 * pt(i + 2) + c]
                    out.add(0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t))
                }
            }
            if (!closed) { out.add(p[2 * n - 2]); out.add(p[2 * n - 1]) }
            return Path2(closed, out.toDoubleArray())
        }
    }
}

/**
 * 겉면 조각 모음. 한 격자에서 잘라 낸 조각마다 태그와 안쪽 오프셋을 붙이고, 자른 가장자리의 벽도 모아 두었다가 한꺼번에 내보낸다.
 */
class Skin {
    private class Piece(val patch: Patch, val tag: Tag, val offset: Double)
    private class Wall(val cut: Patch.Cut, val tag: Tag, val depth: Double, val lean: Double)

    private val pieces = ArrayList<Piece>()
    private val walls = ArrayList<Wall>()

    fun add(patch: Patch, tag: Tag, offset: Double = 0.0) { if (patch.tris.isNotEmpty()) pieces.add(Piece(patch, tag, offset)) }
    fun wall(cut: Patch.Cut, tag: Tag, depth: Double, lean: Double = 0.0) { walls.add(Wall(cut, tag, depth, lean)) }

    /** 모든 g ≥ 0 인 영역을 같은 높이에서 [tag] 로 칠한다. 나머지를 돌려준다. 얇은 띠는 아래·위 끝을 따로 준다. */
    fun paint(patch: Patch, tag: Tag, vararg g: (Vec3) -> Double): Patch {
        val c = patch.carve(*g)
        add(c.drop, tag)
        return c.keep
    }

    /**
     * 모든 g ≥ 0 인 영역을 [sink] 만큼 들어간 판으로 만든다(유리·램프). 둘레에는 [rim] 재질의 턱을 세운다. 나머지를 돌려준다.
     */
    fun inset(patch: Patch, tag: Tag, sink: Double, rim: Tag, vararg g: (Vec3) -> Double): Patch {
        val c = patch.carve(*g)
        if (c.edges.isNotEmpty()) {
            c.bevel(30.0)
            wall(c, rim, sink)
        }
        add(c.drop, tag, sink)
        return c.keep
    }

    /**
     * 패널 틈: 선에서 [half] 안쪽은 깊이 [depth] 의 홈, 그 바깥 테두리는 법선을 눕혀 둥근 모서리처럼 보이게 한다.
     * @param zone 선이 적용되는 구역(모두 ≥ 0). 구역 밖은 건드리지 않는다.
     * @param signed 선까지의 부호 있는 거리(m)
     */
    fun groove(patch: Patch, gap: Tag, half: Double, bevel: Double, depth: Double, zone: Array<(Vec3) -> Double>, signed: (Vec3) -> Double): Patch {
        val area = patch.carve(*zone)
        if (area.drop.tris.isEmpty()) return patch
        // 선을 따라 둘로 가른 뒤 양쪽에서 홈을 떼어 낸다
        val halves = area.drop.split(signed)
        var main = area.keep
        for ((part, sgn) in listOf(halves.keep to 1.0, halves.drop to -1.0)) {
            if (part.tris.isEmpty()) continue
            val floor = part.carve({ half - sgn * signed(it) })
            floor.bevel(32.0)
            wall(floor, gap, depth)
            add(floor.drop, gap, depth)
            // 모서리 띠: 바깥 끝은 원래 법선이라 눕힌 법선이 이 폭 안에서만 번진다
            val band = floor.keep.carve({ half + bevel - sgn * signed(it) })
            main = main + band.keep + band.drop
        }
        return main
    }

    fun emit(b: MeshBuilder, xf: Xf) {
        for (p in pieces) p.patch.emit(b, p.tag, xf, p.offset)
        for (w in walls) w.cut.wall(b, w.tag, w.depth, w.lean, xf)
    }
}

/** 한 점에서 모든 방향으로 광선을 쏘아 만드는 덩어리(미러 하우징처럼 중심에서 겉면이 다 보이는 솔리드). */
object Blob {
    fun emit(b: MeshBuilder, field: Field, centre: Vec3, nu: Int, nv: Int, xf: Xf, tag: (Vec3, Vec3) -> Tag) {
        val shell = Shell(field, { throw IllegalStateException() }, reach = 1.0, step = 0.01)
        val w = nu + 1
        val pts = arrayOfNulls<Vec3>(w * (nv + 1))
        val nor = arrayOfNulls<Vec3>(w * (nv + 1))
        for (j in 0..nv) for (i in 0..nu) {
            val a = 2 * Math.PI * i / nu
            val q = -Math.PI / 2 + Math.PI * j / nv
            val d = Vec3(cos(q) * cos(a), cos(q) * sin(a), sin(q))
            val p = shell.cast(centre, d) ?: continue
            pts[j * w + i] = p
            nor[j * w + i] = shell.normal(p)
        }
        for (j in 0 until nv) for (i in 0 until nu) {
            val ia = j * w + i
            val ib = ia + 1
            val ic = ia + w + 1
            val id = ia + w
            val pa = pts[ia] ?: continue
            val pb = pts[ib] ?: continue
            val pc = pts[ic] ?: continue
            val pd = pts[id] ?: continue
            val mid = (pa + pb + pc + pd) * 0.25
            val t = tag(mid, nor[ia]!!)
            b.tri(t, xf.point(pa), xf.point(pb), xf.point(pc), xf.normal(nor[ia]!!), xf.normal(nor[ib]!!), xf.normal(nor[ic]!!))
            b.tri(t, xf.point(pa), xf.point(pc), xf.point(pd), xf.normal(nor[ia]!!), xf.normal(nor[ic]!!), xf.normal(nor[id]!!))
        }
    }
}
