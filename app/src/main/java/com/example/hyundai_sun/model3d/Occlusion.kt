package com.example.hyundai_sun.model3d

import java.util.BitSet
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 꼭짓점마다 주변광 차폐(AO)를 굽는다. 발밑 공간, 대시보드 아래, 바퀴 안쪽, 차체와 바닥이 만나는 곳이 자연스럽게 어두워진다.
 *
 * 모델을 3cm 복셀로 채운 뒤 꼭짓점 법선 쪽 반구로 광선 몇 개를 쏘아, 가까이에서 막히는 비율을 센다.
 * 유리·커튼·선바이저처럼 빛이 지나가거나 자주 움직이는 파트는 가림체에서 뺀다. 지면(z=0)은 가림체다.
 */
object Occlusion {

    private const val CELL = 0.03
    private const val REACH = 0.60
    private const val X0 = -2.80
    private const val Y0 = -1.20
    private const val Z0 = -0.02
    private val NX = ceil(5.45 / CELL).toInt()
    private val NY = ceil(2.40 / CELL).toInt()
    private val NZ = ceil(1.60 / CELL).toInt()

    /** 빛을 막는 파트인지. */
    fun occludes(name: String): Boolean =
        !name.startsWith("glass:") && !name.startsWith("curtain:") && !name.startsWith("visor:") && !name.startsWith("occupant:")

    /** 안팎 양면이 보이는 파트(차체 껍데기). 뒷면 AO도 굽는다. */
    fun twoSided(part: Part): Boolean = part.material.inside != part.material.color || part.material.kind == Kind.PAINT

    /** 원뿔(법선에서 70도 이내) 안에 코사인 가중으로 고르게 퍼진 방향들. 국소 좌표(z가 법선). */
    private val DIRECTIONS: Array<DoubleArray> = run {
        val count = 14
        val maxSin = sin(Math.toRadians(70.0))
        Array(count) { i ->
            val r = sqrt((i + 0.5) / count) * maxSin
            val a = i * PI * (3 - sqrt(5.0))
            doubleArrayOf(r * cos(a), r * sin(a), sqrt(1 - r * r))
        }
    }

    private val STEPS: DoubleArray = run {
        val out = ArrayList<Double>()
        var t = CELL * 1.25
        while (t < REACH) { out.add(t); t *= 1.32 }
        out.toDoubleArray()
    }

    /** 마지막 굽기 단계별 시간(ms)과 광선을 쏜 꼭짓점 수. */
    @Volatile var stats: String = ""
        private set

    fun bake(model: Model3D) {
        val t0 = System.nanoTime()
        val grid = BitSet(NX * NY * NZ)
        for (part in model.parts) if (occludes(part.name)) voxelize(part, grid)
        val t1 = System.nanoTime()
        val cache = HashMap<Long, Float>(model.vertexCount)
        for (part in model.parts) {
            val v = part.vertices
            val back = twoSided(part)
            for (i in 0 until part.vertexCount) {
                val o = i * Part.STRIDE
                val px = v[o].toDouble(); val py = v[o + 1].toDouble(); val pz = v[o + 2].toDouble()
                val nx = v[o + 3].toDouble(); val ny = v[o + 4].toDouble(); val nz = v[o + 5].toDouble()
                v[o + Part.AO] = cache.getOrPut(key(px, py, pz, nx, ny, nz)) { open(grid, px, py, pz, nx, ny, nz) }
                v[o + Part.AO_BACK] = if (back) cache.getOrPut(key(px, py, pz, -nx, -ny, -nz)) { open(grid, px, py, pz, -nx, -ny, -nz) }
                else v[o + Part.AO]
            }
        }
        val t2 = System.nanoTime()
        stats = "voxel=${(t1 - t0) / 1_000_000}ms rays=${(t2 - t1) / 1_000_000}ms unique=${cache.size} filled=${grid.cardinality()}"
    }

    private fun key(x: Double, y: Double, z: Double, nx: Double, ny: Double, nz: Double): Long {
        fun q(value: Double, scale: Double, bits: Int) = ((value * scale).toLong() + (1L shl (bits - 1))) and ((1L shl bits) - 1)
        return (q(x, 1000.0, 13) shl 50) or (q(y, 1000.0, 12) shl 38) or (q(z, 1000.0, 12) shl 26) or
            (q(nx, 100.0, 9) shl 17) or (q(ny, 100.0, 9) shl 8) or q(nz, 100.0, 8)
    }

    private fun index(x: Double, y: Double, z: Double): Int {
        val i = ((x - X0) / CELL).toInt()
        val j = ((y - Y0) / CELL).toInt()
        val k = ((z - Z0) / CELL).toInt()
        if (i < 0 || j < 0 || k < 0 || i >= NX || j >= NY || k >= NZ) return -1
        return (k * NY + j) * NX + i
    }

    private fun voxelize(part: Part, grid: BitSet) {
        val v = part.vertices
        val s = Part.STRIDE
        for (t in 0 until part.vertexCount / 3) {
            val a = t * 3 * s
            val b = a + s
            val c = b + s
            val edge = max(
                max(dist(v, a, b), dist(v, b, c)),
                dist(v, c, a),
            )
            val k = max(1, ceil(edge / (CELL * 0.5)).toInt())
            for (p in 0..k) for (q in 0..(k - p)) {
                val u = p.toDouble() / k
                val w = q.toDouble() / k
                val r = 1 - u - w
                val x = v[a] * r + v[b] * u + v[c] * w
                val y = v[a + 1] * r + v[b + 1] * u + v[c + 1] * w
                val z = v[a + 2] * r + v[b + 2] * u + v[c + 2] * w
                val i = index(x, y, z)
                if (i >= 0) grid.set(i)
            }
        }
    }

    private fun dist(v: FloatArray, a: Int, b: Int): Double {
        val dx = (v[a] - v[b]).toDouble(); val dy = (v[a + 1] - v[b + 1]).toDouble(); val dz = (v[a + 2] - v[b + 2]).toDouble()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** 1 = 완전히 열림. */
    private fun open(grid: BitSet, px: Double, py: Double, pz: Double, nx: Double, ny: Double, nz: Double): Float {
        // 법선에 수직인 두 축
        val ax = if (abs(nx) < 0.9) 1.0 else 0.0
        val ay = if (abs(nx) < 0.9) 0.0 else 1.0
        var tx = ay * nz - 0.0 * ny; var ty = 0.0 * nx - ax * nz; var tz = ax * ny - ay * nx
        val tl = sqrt(tx * tx + ty * ty + tz * tz)
        tx /= tl; ty /= tl; tz /= tl
        val bx = ny * tz - nz * ty; val by = nz * tx - nx * tz; val bz = nx * ty - ny * tx
        val ox = px + nx * CELL * 1.1
        val oy = py + ny * CELL * 1.1
        val oz = pz + nz * CELL * 1.1
        var blocked = 0.0
        for (d in DIRECTIONS) {
            val dx = tx * d[0] + bx * d[1] + nx * d[2]
            val dy = ty * d[0] + by * d[1] + ny * d[2]
            val dz = tz * d[0] + bz * d[1] + nz * d[2]
            for (t in STEPS) {
                val z = oz + dz * t
                val cell = index(ox + dx * t, oy + dy * t, z)
                if (z < 0.0 || (cell >= 0 && grid.get(cell))) {
                    blocked += 1 - 0.75 * (t / REACH)
                    break
                }
            }
        }
        val open = 1 - blocked / DIRECTIONS.size
        return min(1.0, max(0.12, open)).toFloat()
    }
}
