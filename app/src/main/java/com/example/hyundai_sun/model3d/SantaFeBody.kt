package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 디 올 뉴 싼타페(MX5) 외관 형상. 그랜저([GrandeurBody])와 같은 방식(암시적 솔리드 + 필렛)으로 만든다.
 *
 * 좌표 (n, y, z): n 은 앞 범퍼 끝에서 뒤로, y 는 옆, z 는 위(m).
 * 제원: 전장 4.830, 전폭 1.900, 전고 1.720(루프랙 제외), 축거 2.815. 바퀴 자리는 그랜저 모델과 같은 차량 좌표에 둔다
 * (앞 오버행 0.93 → 앞축 x 가 같고, 축거는 그랜저 사진 측정값 2.829 로 1.4 cm 차이).
 * 모양은 위키미디어 공용의 크리미 화이트 펄 캘리그래피 사진 24장(앞·옆·뒤)을 눈으로 맞춘 근사다. 상자형: 수직 얼굴, 평평한 보닛,
 * 곧은 벨트라인, 평평한 지붕, 거의 선 뒷유리, 각진 휠 아치.
 */
internal object SantaFeBody {
    const val LENGTH = 4.830
    const val NOSE_X = 2.372
    const val FRONT_AXLE = 0.930
    const val REAR_AXLE = 3.759
    const val AXLE_Z = 0.380
    const val TRACK_Y = 0.818
    const val BELT_Z = 1.205

    // ---------- 차체 ----------

    /** 중심선 윗면: 보닛 앞 끝(1.04) → 카울(1.17) → 벨트(1.20) → 테일게이트 위 끝. */
    private val TOP_C = Spline(
        -0.1, 1.036, 0.0, 1.052, 0.06, 1.074, 0.20, 1.094, 0.6, 1.124, 1.0, 1.152, 1.32, 1.170, 2.0, 1.190,
        3.5, 1.203, 4.6, 1.210, 4.95, 1.212,
    )

    /** 반폭(허리). 거의 일정하고 앞뒤 끝에서만 조금 모인다. */
    private val WIDTH = Spline(-0.2, 0.900, 0.15, 0.925, 0.5, 0.945, 0.93, 0.950, 2.4, 0.948, 3.76, 0.950, 4.4, 0.944, 4.7, 0.932, 5.0, 0.910)

    /** 앞 얼굴(높이 z → n): 수직. 아래 범퍼가 조금 물러나고 보닛 앞 끝은 둥글게 넘어간다. */
    private val FRONT_P = Spline(0.18, 0.075, 0.26, 0.036, 0.34, 0.014, 0.45, 0.004, 0.70, 0.000, 0.92, 0.003, 1.02, 0.014, 1.20, 0.06)

    /** 뒤 얼굴(높이 z → n): 범퍼 아래가 물러나고 테일게이트는 수직. */
    private val REAR_P = Spline(0.20, 4.750, 0.32, 4.795, 0.46, 4.824, 0.80, 4.830, 1.05, 4.826, 1.25, 4.815, 1.40, 4.80)

    /** 바닥: 앞 범퍼 립, 문 아래 로커, 뒤 범퍼. */
    private val BOTTOM = Spline(-0.2, 0.250, 0.0, 0.240, 0.35, 0.225, 0.7, 0.218, 1.3, 0.215, 3.4, 0.215, 4.1, 0.235, 4.5, 0.270, 4.95, 0.310)

    private const val PLAN_R = 0.13

    /** 옆면 반폭(높이 z): 어깨는 안으로 말리고(위), 로커는 조금 들어간다(아래). 펜더는 아치 둘레에서 살짝 솟는다. */
    fun sideY(n: Double, z: Double): Double {
        // 어깨 주름: 1.065 m 에서 곡률이 끊겨 차 옆을 가로지르는 또렷한 반사선이 생긴다(실차의 수평 캐릭터 라인).
        // 그 아래 벽은 위로 갈수록 아주 조금 바깥(1.2°)으로 서고, 위는 유리 쪽으로 빠르게 말린다.
        val shoulder = max(0.0, (z - 1.065) / 0.15)
        val draft = 0.021 * ((z - 0.45) / 0.62).coerceIn(0.0, 1.0)
        val low = max(0.0, (0.50 - z) / 0.28)
        return WIDTH(n) - 0.036 + draft - 0.050 * shoulder * shoulder - 0.022 * low * low + flare(n, z)
    }

    /** 휠 아치 둘레 펜더(각진 모양의 바깥 띠, 1 cm). */
    private fun flare(n: Double, z: Double): Double {
        var out = 0.0
        for (axle in doubleArrayOf(FRONT_AXLE, REAR_AXLE)) {
            val d = archShape(n - axle, z)
            // 클래딩 띠(아치에서 12 cm)만큼 2.4 cm 솟고 바깥 끝은 날이 서 있다
            out = max(out, 0.024 * (1 - Blend.smooth(0.115, 0.13, d)) * Blend.smooth(-0.02, 0.01, d))
        }
        return out
    }

    fun frontN(y: Double, z: Double) = FRONT_P(z) + 0.10 * abs(y).pow(3.0)
    fun rearN(y: Double, z: Double) = REAR_P(z) - 0.06 * abs(y).pow(3.0)
    fun bottomZ(n: Double) = BOTTOM(n)
    fun topZ(n: Double) = TOP_C(n)

    val body = Field { n, yy, z ->
        val y = abs(yy)
        var f = Blend.fillet(sideY(n, z) - y, n - frontN(y, z), PLAN_R)
        f = Blend.fillet(f, rearN(y, z) - n, PLAN_R)
        // 보닛·벨트 모서리: 앞 끝은 크게 둥글고 옆 어깨는 날이 서 있다
        val topR = 0.022 + 0.022 * (1 - Blend.smooth(0.0, 0.25, n))
        f = Blend.fillet(f, topZ(n) - z + 0.02 * (y / 0.95).pow(4.0), topR)
        Blend.fillet(f, z - bottomZ(n), 0.05)
    }

    // ---------- 온실 ----------

    /** 온실 중심선: 앞유리(카울 1.30 → 지붕 2.10), 평평한 지붕 1.685, 거의 선 뒷유리. */
    private val ROOF_C = Spline(
        1.20, 1.110, 1.30, 1.170, 1.50, 1.300, 1.70, 1.430, 1.90, 1.560, 2.05, 1.640, 2.20, 1.672, 2.50, 1.684,
        3.50, 1.686, 4.30, 1.680, 4.50, 1.676, 4.60, 1.664, 4.66, 1.628, 4.70, 1.540, 4.735, 1.400, 4.765, 1.250, 4.79, 1.120,
    )

    /** 옆 유리 폭 비율: A필러 아래는 안으로 들어가 있고 D필러 쪽은 거의 그대로. */
    private val GLASS_W = Spline(1.25, 0.880, 1.50, 0.930, 1.80, 0.965, 2.20, 0.985, 3.0, 0.990, 4.30, 0.985, 4.60, 0.970, 4.85, 0.950)

    /** 옆 유리면: 벨트에서 반폭 0.885, 위로 갈수록 조금 눕는다(상자형이라 아주 조금). */
    fun glassY(n: Double, z: Double): Double {
        val dz = z - BELT_Z
        return GLASS_W(n) * (0.885 - 0.16 * dz - (if (dz > 0) 0.30 * dz * dz else 0.0))
    }

    fun roofZ(n: Double, y: Double) = ROOF_C(n) - 0.018 * (y / 0.75).pow(2.0) * Blend.smooth(2.0, 2.4, n) * (1 - Blend.smooth(4.4, 4.6, n))

    private fun glassOpen(n: Double, y: Double, z: Double): Double {
        val side = (glassY(n, z) - y) * 0.97
        val slope = ROOF_C.slope(n)
        val top = (roofZ(n, y) - z) / sqrt(1 + slope * slope)
        return Blend.fillet(side, top, 0.045)
    }

    /** 뒤 모서리에서는 벨트 아래 온실 덩어리가 둥근 차체 모서리 밖으로 나오지 않게 차체 안쪽으로 가둔다. */
    val greenhouse = Field { n, yy, z ->
        val g = minOf(glassOpen(n, abs(yy), z), z - 1.02, n - 1.18, 4.80 - n)
        if (n > 4.3 && z < 1.21) minOf(g, maxOf(z - 1.195, body.at(n, yy, z) - 0.012, 4.3 - n)) else g
    }

    /** 합집합: 벨트라인은 날 선 경계(필렛 없음). */
    val whole = Field { n, y, z -> max(body.at(n, y, z), greenhouse.at(n, y, z)) }

    // ---------- 겉면 훑기 ----------

    private val bodyOutline = Shell.roundedRect(0.36, 4.47, 0.66, 0.24)
    val bodyShell = Shell(whole, { tau ->
        val g = bodyOutline(tau)
        val zb = bottomZ(g[0]) + 0.004
        Shell.Frame(Vec3(g[0], g[1], zb), Vec3(g[0], g[1], topZ(g[0]) - 0.30), g[2], g[3], g[0].coerceIn(0.80, 4.10), 0.0)
    }, normalField = body)

    private val glassOutline = Shell.roundedRect(1.85, 4.30, 0.64, 0.22)
    val glassShell = Shell(whole, { tau ->
        val g = glassOutline(tau)
        val k = abs(g[2]).pow(1.5)
        val inset = 0.16
        Shell.Frame(
            Vec3(g[0], g[1], 1.00 - 0.25 * k), Vec3(g[0] - g[2] * inset, g[1] - g[3] * inset, 1.50 - 0.10 * k), g[2], g[3],
            g[0].coerceIn(2.6, 3.6), 0.0,
        )
    }, normalField = greenhouse)

    fun xf(side: Int) = Xf(
        { p -> Vec3(NOSE_X - p.x, side * p.y, p.z) },
        { n -> Vec3(-n.x, side * n.y, n.z) },
    )

    /** 온실 겉면 점이 옆 유리면 쪽(양수)인지 윗면 쪽(음수)인지. */
    fun sideFace(p: Vec3): Double {
        val y = abs(p.y)
        val side = (glassY(p.x, p.z) - y) * 0.97
        val slope = ROOF_C.slope(p.x)
        val top = (roofZ(p.x, y) - p.z) / sqrt(1 + slope * slope)
        return top - side
    }

    fun frontPoint(y: Double, z: Double): Vec3? = bodyShell.cast(Vec3(1.2, y, z), Vec3(-1.0, 0.0, 0.0))
    fun rearPoint(y: Double, z: Double): Vec3? = bodyShell.cast(Vec3(4.0, y, z), Vec3(1.0, 0.0, 0.0))
    fun topPoint(n: Double, y: Double): Vec3? = bodyShell.cast(Vec3(n, y, 0.7), Vec3(0.0, 0.0, 1.0))
    fun sidePoint(n: Double, z: Double): Vec3? = bodyShell.cast(Vec3(n, 0.3, z), Vec3(0.0, 1.0, 0.0))
    fun normal(p: Vec3): Vec3 = bodyShell.normal(p)

    /**
     * 각진 휠 아치(옆모습). 축 중심 기준 dn, z 에서 아치 둘레까지 거리 비슷한 값(밖이 양수).
     * 위는 평평하고 모서리가 둥근 사다리꼴: 반폭 0.47, 위 0.44(축 위), 아래로는 열려 있다.
     */
    fun archShape(dn: Double, z: Double): Double {
        val u = abs(dn) / (0.47 - 0.06 * ((z - AXLE_Z) / 0.44).coerceIn(0.0, 1.0))
        val v = max(z - AXLE_Z, 0.0) / 0.44
        return (u.pow(4.0) + v.pow(4.0)).pow(0.25) * 0.45 - 0.45
    }

    /** 휠 아치 밖이면 양수. */
    fun arch(p: Vec3): Double {
        if (abs(p.y) < 0.55) return 1.0
        return minOf(archShape(p.x - FRONT_AXLE, p.z), archShape(p.x - REAR_AXLE, p.z))
    }

    /**
     * 뒤 얼굴(테일게이트·범퍼)을 뒤로 쏜 광선으로 다시 짠 격자. 둘레 훑기 격자는 수직 뒤 얼굴과 윗면이 만나는 곳에서 접혀
     * 조각이 생긴다(그랜저 rearCap 과 같은 이유). 같은 솔리드라 겉면은 그대로다.
     */
    fun rearCap(): Patch {
        val sheet = Sheet({ y, z -> rearPoint(y, z) }, ::normal)
        val vs = Verts(sheet)
        val ny = 110
        val nz = 80
        val index = Array(ny + 1) { IntArray(nz + 1) { -1 } }
        for (i in 0..ny) for (j in 0..nz) {
            val y = 0.925 * i / ny
            val z = 0.20 + (1.215 - 0.20) * j / nz
            val p = sheet.point(y, z) ?: continue
            index[i][j] = vs.add(y, z, p)
        }
        val tris = IntList()
        for (i in 0 until ny) for (j in 0 until nz) {
            val a = index[i][j]; val b = index[i + 1][j]
            val c = index[i + 1][j + 1]; val d = index[i][j + 1]
            if (minOf(a, b, c, d) >= 0) { tris.add(a, b, c); tris.add(a, c, d) }
        }
        return Patch(vs, tris.toArray())
    }

    /**
     * 옆 창 띠(벨트 ~ 지붕 모서리)를 옆으로 쏜 광선으로 다시 짠 격자. 둘레 훑기 격자는 벨트의 날 선 이음에서 접혀
     * 유리 삼각형이 겹치고(두 번 섞여 톱니처럼 밝게 보인다) 이 띠만 바꾼다.
     */
    fun sideCap(): Patch {
        // A필러처럼 창 띠 위쪽이 비스듬히 잘리는 곳: 광선 출발점이 솔리드 밖(앞유리 위)이면 옆 유리면을 그대로 이어 간 가상의 점을 준다.
        // 그래야 경계(sideFace = 0)를 걸친 칸이 빠지지 않고 정확히 잘린다(빠지면 필러에 계단 모양 구멍이 난다).
        val sheet = Sheet({ n, z ->
            val inside = greenhouse.at(n, 0.2, z) > 0.012
            (if (inside) glassShell.cast(Vec3(n, 0.2, z), Vec3(0.0, 1.0, 0.0)) else null) ?: Vec3(n, glassY(n, z), z)
        }, ::glassNormal)
        val vs = Verts(sheet)
        val nn = 150
        val nz = 40
        val n0 = 1.40; val n1 = 4.44; val z0 = 1.200; val z1 = 1.660
        val index = Array(nn + 1) { IntArray(nz + 1) { -1 } }
        for (i in 0..nn) for (j in 0..nz) {
            val n = n0 + (n1 - n0) * i / nn
            val z = z0 + (z1 - z0) * j / nz
            val p = sheet.point(n, z) ?: continue
            index[i][j] = vs.add(n, z, p)
        }
        val tris = IntList()
        for (i in 0 until nn) for (j in 0 until nz) {
            val a = index[i][j]; val b = index[i + 1][j]
            val c = index[i + 1][j + 1]; val d = index[i][j + 1]
            if (minOf(a, b, c, d) >= 0) { tris.add(a, b, c); tris.add(a, c, d) }
        }
        return Patch(vs, tris.toArray())
    }

    private fun gridPatch(sheet: Sheet, nu: Int, nv: Int, u0: Double, u1: Double, v0: Double, v1: Double): Patch {
        val vs = Verts(sheet)
        val index = Array(nu + 1) { IntArray(nv + 1) { -1 } }
        for (i in 0..nu) for (j in 0..nv) {
            val u = u0 + (u1 - u0) * i / nu
            val v = v0 + (v1 - v0) * j / nv
            val p = sheet.point(u, v) ?: continue
            index[i][j] = vs.add(u, v, p)
        }
        val tris = IntList()
        for (i in 0 until nu) for (j in 0 until nv) {
            val a = index[i][j]; val b = index[i + 1][j]
            val c = index[i + 1][j + 1]; val d = index[i][j + 1]
            if (minOf(a, b, c, d) >= 0) { tris.add(a, b, c); tris.add(a, c, d) }
        }
        return Patch(vs, tris.toArray())
    }

    const val CORNER_N = 4.55
    const val CORNER_Y = 0.60

    /** 뒤 모서리(옆면 → 뒤 얼굴로 도는 곳): 평면에서 부채꼴로 쏜 광선 격자. (각 0 = 뒤쪽, 90° = 옆쪽) */
    fun cornerCap(): Patch = gridPatch(
        Sheet({ a, z -> bodyShell.cast(Vec3(CORNER_N, CORNER_Y, z), Vec3(kotlin.math.cos(a), kotlin.math.sin(a), 0.0)) }, ::normal),
        72, 84, -0.05, Math.PI / 2 + 0.05, 0.33, 1.212,
    )

    /** 뒤쪽 벨트 턱(테일게이트 윗면): 위로 쏜 광선 격자. 온실 자리(지붕에 닿는 광선)는 뺀다. */
    fun ledgeCap(): Patch = gridPatch(
        Sheet({ n, y -> topPoint(n, y)?.takeIf { it.z < 1.26 } }, ::normal),
        70, 200, 4.50, 4.85, 0.0, 0.96,
    )

    /** 뒷유리 면(거의 선 면)을 뒤로 쏜 광선으로 다시 짠 격자. 벨트 이음에서 접힌 둘레 훑기 격자를 대신한다. */
    fun backCap(): Patch {
        val sheet = Sheet({ y, z -> glassShell.cast(Vec3(4.2, y, z), Vec3(1.0, 0.0, 0.0)) }, ::glassNormal)
        val vs = Verts(sheet)
        val ny = 70
        val nz = 44
        val index = Array(ny + 1) { IntArray(nz + 1) { -1 } }
        for (i in 0..ny) for (j in 0..nz) {
            val y = 0.86 * i / ny
            val z = 1.200 + (1.668 - 1.200) * j / nz
            val p = sheet.point(y, z) ?: continue
            index[i][j] = vs.add(y, z, p)
        }
        val tris = IntList()
        for (i in 0 until ny) for (j in 0 until nz) {
            val a = index[i][j]; val b = index[i + 1][j]
            val c = index[i + 1][j + 1]; val d = index[i][j + 1]
            if (minOf(a, b, c, d) >= 0) { tris.add(a, b, c); tris.add(a, c, d) }
        }
        return Patch(vs, tris.toArray())
    }

    fun glassRearPoint(y: Double, z: Double): Vec3? = glassShell.cast(Vec3(4.2, y, z), Vec3(1.0, 0.0, 0.0))

    /** 온실 면만의 법선(합집합 이음 근처에서도 유리 쪽 법선). */
    fun glassNormal(p: Vec3): Vec3 {
        val h = 1e-4
        val g = greenhouse
        return Vec3(
            -(g.at(p.x + h, p.y, p.z) - g.at(p.x - h, p.y, p.z)),
            -(g.at(p.x, p.y + h, p.z) - g.at(p.x, p.y - h, p.z)),
            -(g.at(p.x, p.y, p.z + h) - g.at(p.x, p.y, p.z - h)),
        ).normalized()
    }

    fun patches(detail: Double = 1.0): Pair<Patch, Patch> {
        val l0 = 0.034 / detail
        val bodyColumns = bodyShell.columns(doubleArrayOf(0.30, 0.65, 0.95, 1.6, 2.4), l0, 9.0)
        val shellPatch = bodyShell.grid(bodyColumns, (84 * detail).toInt(), l0, 11.0)
        val glassColumns = glassShell.columns(doubleArrayOf(0.2, 0.6, 1.0, 1.5, 2.4), l0, 9.0)
        val glassPatch = glassShell.grid(glassColumns, (56 * detail).toInt(), l0, 11.0)
        val lower = shellPatch.keep { body.at(it.x, it.y, it.z) - greenhouse.at(it.x, it.y, it.z) }
        val upper = glassPatch.keep { greenhouse.at(it.x, it.y, it.z) - body.at(it.x, it.y, it.z) }
        return lower to upper
    }
}
