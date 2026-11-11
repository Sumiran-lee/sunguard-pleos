package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 더 뉴 그랜저 외관 형상.
 *
 * 좌표는 (n, y, z): n 은 앞 범퍼 끝에서 뒤로 잰 거리, y 는 중심에서 옆으로, z 는 지면에서 위로(m).
 * 치수는 공식 360° 사진(실버, 60장)을 카메라 보정해서 잰 값이다. 보정: 거리 20.5 m(60장의 실루엣 선이 한 볼록 윤곽에
 * 0.5 px 안으로 접하는 값), 내려본 각 1.64°, 중심 높이 0.729 m, 차 길이 5.035 m = 789.5 px.
 * 사진 속 바퀴 간격은 2.83 m 로 잰다(제원 2.895 m 와 다르지만 사진과 맞추는 쪽을 택했다).
 *
 * 차체와 온실(유리·지붕)은 각각 암시적 솔리드다. 매끄러운 기본 면을 곡률 연속 필렛으로 교차시킨다.
 *  - 차체: 옆면 [sideY], 앞 얼굴 [frontN], 뒤 얼굴 [rearN], 윗면(보닛·어깨 선반·트렁크) [topZ], 바닥 [bottomZ]
 *  - 온실: 옆 유리면 [glassY], 윗면(앞유리·지붕·뒷유리가 한 곡면) [roofZ]
 */
internal object GrandeurBody {
    const val LENGTH = 5.035
    const val FRONT_AXLE = 1.008
    const val REAR_AXLE = 3.837
    const val AXLE_Z = 0.355
    const val ARCH_R = 0.380
    const val TRACK_Y = 0.800

    // ---------- 차체 기본 면 ----------
    //
    // 단면 구조(사진 60장의 실루엣으로 높이별 평면 윤곽을 복원해 맞춘 것):
    //  - 허리(적도) 아래는 거의 수직인 벽. 평면 윤곽은 옆면 [WIDTH], 앞 얼굴 [frontN], 뒤 얼굴 [rearN] 을 필렛으로 이은 것.
    //  - 허리 위는 윤곽에서 안쪽으로 잰 거리와 윗선까지 남은 높이를 3차 초타원으로 섞은 돔(보닛·펜더·트렁크가 한 면으로 흐른다).
    //  - 도어 구간은 벨트라인까지 24° 로 눕는 어깨면.

    /** 중심선 윗선: 보닛(앞 끝은 45°로 떨어지는 면) → 어깨 선반(온실 아래) → 트렁크 데크. */
    private val TOP_C = Spline(
        -0.06, 0.585, -0.02, 0.648, 0.016, 0.700, 0.041, 0.732, 0.073, 0.762, 0.118, 0.806, 0.195, 0.860,
        0.322, 0.911, 0.514, 0.962, 0.833, 1.013, 1.114, 1.039, 1.40, 1.052, 1.9, 1.060, 3.0, 1.066, 4.2, 1.066,
        4.60, 1.056, 4.72, 1.043, 4.82, 1.020, 4.90, 1.013, 4.96, 1.012, 5.06, 1.006,
    )

    /** 옆면 반폭(허리 높이). 앞은 축 앞에서, 뒤는 뒷바퀴 뒤에서 배 꼬리처럼 좁아진다. */
    private val WIDTH = Spline(
        -0.2, 0.780, 0.2, 0.830, 0.45, 0.880, 0.6, 0.910, 0.8, 0.922, 1.0, 0.935, 1.25, 0.942, 1.6, 0.942, 2.4, 0.940,
        3.4, 0.942, 3.84, 0.938, 4.2, 0.917, 4.4, 0.882, 4.6, 0.827, 4.8, 0.740, 5.1, 0.630,
    )

    /** 앞 얼굴 중심 단면: 높이 z → n. 그릴 면은 거의 수직. */
    private val FRONT_P = Spline(0.12, 0.070, 0.20, 0.040, 0.28, 0.026, 0.36, 0.036, 0.42, 0.044, 0.48, 0.022, 0.60, 0.016, 0.70, 0.018, 0.85, 0.024, 1.2, 0.04)

    /** 뒤 얼굴 중심 단면: 높이 z → n. 램프(0.89) 위는 앞으로 30° 눕고, 아래는 범퍼가 가장 뒤로 나온다. */
    private val REAR_P = Spline(0.15, 4.995, 0.36, 5.016, 0.45, 5.024, 0.60, 5.012, 0.75, 5.008, 0.86, 5.006, 0.90, 4.996, 0.95, 4.977, 1.013, 4.945, 1.10, 4.895)

    /** 바닥 높이. 앞은 립, 뒤는 디퓨저처럼 올라간다. */
    private val BOTTOM = Spline(
        -0.2, 0.270, 0.0, 0.258, 0.16, 0.246, 0.29, 0.228, 0.41, 0.221, 0.54, 0.209, 0.8, 0.205, 4.1, 0.205,
        4.31, 0.234, 4.50, 0.259, 4.68, 0.283, 4.84, 0.320, 4.92, 0.370, 5.05, 0.450,
    )

    /** 돔의 높이(허리에서 돔 꼭대기까지). 스테이션별로 복원 윤곽에 맞춘 값. */
    private val DOME_H = Spline(0.0, 0.32, 0.6, 0.32, 1.0, 0.34, 1.5, 0.30, 2.0, 0.40, 2.5, 0.42, 3.5, 0.42, 3.84, 0.46, 4.2, 0.54, 4.4, 0.56, 4.6, 0.48, 4.75, 0.25, 4.85, 0.22, 5.1, 0.22)

    /** 돔 꼭대기가 중심선 윗선보다 얼마나 높은지: 온실 구간은 도어 어깨가 벨트라인(1.038)에서 유리와 만나도록 높다. */
    private val DOME_LIFT = Spline(0.0, 0.0, 1.40, 0.0, 1.60, 0.070, 1.85, 0.095, 3.3, 0.095, 3.5, 0.075, 3.84, 0.055, 4.2, 0.065, 4.4, 0.075, 4.6, 0.060, 4.75, 0.0, 5.1, 0.0)

    private const val DOME_P = 3.0
    private const val NOSE_N = 0.018
    private const val TAIL_N = 5.012
    const val BELT_Z = 1.038

    private fun sq(v: Double) = v * v

    /** 돔이 윤곽에서 안쪽으로 미치는 거리: 그 자리의 반폭 전체(단면이 초타원 하나가 된다). */
    private fun domeReach(n: Double) = max(0.5, WIDTH(n))

    /** 돔 단면: u(윤곽에서의 거리 비율 1→0)에서 떨어지는 높이 비율. */
    private fun domeDrop(u: Double) = 1 - (1 - u.coerceIn(0.0, 1.0).pow(DOME_P)).pow(1 / DOME_P)

    /**
     * 돔의 꼭대기 높이. 중심선에서 표면이 정확히 [TOP_C] 가 되도록 앞·뒤 끝의 돔 낙차를 미리 더한다.
     * 온실 구간의 돔 꼭대기는 온실 속에 묻힌다.
     */
    private fun domeTop(n: Double, y: Double): Double {
        val shifted = n + bowRear(y) * Blend.smooth(4.3, 4.8, n)
        return TOP_C(shifted) + DOME_H(n) * domeDrop(1 - (n - NOSE_N) / domeReach(n)) + max(0.0, DOME_LIFT(n))
    }

    /** 위에서 본 앞·뒤 얼굴의 휨: 중심에서 y 만큼 옆으로 가면 이만큼 물러난다. */
    private fun bowFront(y: Double) = 0.50 * abs(y).pow(2.5)
    private fun bowRear(y: Double) = 0.36 * abs(y).pow(2.6)

    /** 휠 아치 둘레의 넓은 띠(바깥으로 살짝 솟은 면). */
    private fun archFlare(n: Double, z: Double): Double {
        var out = 0.0
        for (axle in doubleArrayOf(FRONT_AXLE, REAR_AXLE)) {
            val d = hypot(n - axle, z - AXLE_Z)
            if (d < ARCH_R + 0.10) out = max(out, 0.004 * (1 - Blend.smooth(ARCH_R + 0.045, ARCH_R + 0.095, d)))
        }
        return out
    }

    /** 옆면(허리 아래 벽): 높이 z 에서 반폭. 아래는 로커로 말려 들어간다. 허리 위는 돔이 깎는다. */
    fun sideY(n: Double, z: Double): Double {
        val low = max(0.0, (0.55 - z) / 0.35)
        return WIDTH(n) - 0.028 * low * low + archFlare(n, z)
    }

    fun frontN(y: Double, z: Double) = FRONT_P(z) + bowFront(y)
    fun rearN(y: Double, z: Double) = REAR_P(z) - bowRear(y)
    fun bottomZ(n: Double) = BOTTOM(n)
    fun topZ(n: Double, y: Double): Double = TOP_C(n)

    val body = Field { n, yy, z ->
        val y = abs(yy)
        // 돔: 옆면·앞 얼굴에서 잰 거리와 윗선까지 남은 높이를 섞는다
        val wall = Blend.fillet(sideY(n, z) - y, n - frontN(y, z), 0.14)
        val reach = domeReach(n)
        val u = max(1 - wall / reach, 0.0)
        val v = max(1 - (domeTop(n, y) - z) / DOME_H(n), 0.0)
        var f = when {
            v == 0.0 -> reach * (1 - u)
            u == 0.0 -> reach * (1 - v)
            else -> reach * (1 - (u.pow(DOME_P) + v.pow(DOME_P)).pow(1 / DOME_P))
        }
        // 뒤 얼굴: 아래는 둥근 평면 모서리, 위(데크 끝)는 날 선 립
        f = Blend.fillet(f, rearN(y, z) - n, Blend.mix(0.14, 0.014, Blend.smooth(0.84, 0.98, z)))
        Blend.fillet(f, z - bottomZ(n), 0.035)
    }

    // ---------- 온실 기본 면 ----------

    /** 온실 중심선: 앞유리(25°) → 지붕(가장 높은 곳 n=2.8, 1.46) → 패스트백 뒷유리(20°). */
    private val ROOF_C = Spline(
        1.20, 0.950, 1.40, 1.034, 1.5, 1.077, 1.6, 1.134, 1.7, 1.179, 1.8, 1.230, 1.9, 1.281, 2.0, 1.326, 2.1, 1.364,
        2.2, 1.402, 2.3, 1.428, 2.4, 1.441, 2.5, 1.453, 2.7, 1.460, 2.9, 1.460, 3.1, 1.451, 3.3, 1.441, 3.5, 1.421,
        3.7, 1.396, 3.8, 1.370, 3.9, 1.338, 4.0, 1.306, 4.2, 1.230, 4.4, 1.160, 4.6, 1.083, 4.7, 1.045, 4.9, 0.970,
    )

    /** 온실 폭 비율(B필러가 가장 넓다). 뒤로 갈수록 C필러가 안으로 모인다. */
    private val GLASS_W = Spline(1.3, 0.900, 1.75, 0.945, 2.0, 0.969, 2.5, 1.000, 3.0, 0.997, 3.5, 0.962, 3.84, 0.925, 4.2, 0.890, 4.4, 0.820, 4.6, 0.720, 4.9, 0.580)

    /** 옆 유리와 윗면이 만나는 모서리: A필러, 루프 레일, C필러. */
    private val ROOF_EDGE = Spline(1.3, 0.040, 2.1, 0.042, 2.5, 0.050, 3.5, 0.052, 4.0, 0.050, 4.9, 0.050)

    private fun roofShift(n: Double, y: Double): Double {
        val q = sq(y / 0.75)
        return n - 0.13 * q * (1 - Blend.smooth(2.2, 2.9, n)) + 0.15 * q * Blend.smooth(3.0, 3.8, n)
    }

    /** 지붕은 가로로 살짝 볼록하다. 앞·뒷유리는 평면 휨만 있다. */
    fun roofZ(n: Double, y: Double) =
        ROOF_C(roofShift(n, y)) - 0.026 * sq(y / 0.6) * Blend.smooth(2.0, 2.5, n) * (1 - Blend.smooth(3.4, 4.0, n))

    /** 옆 유리면: 벨트라인에서 반폭 0.81, 위로 갈수록 더 눕는 통 모양. */
    fun glassY(n: Double, z: Double): Double {
        val dz = z - BELT_Z
        return GLASS_W(n) * (0.81 - 0.38 * dz - (if (dz > 0) 0.55 * dz * dz else 0.0))
    }

    /** 아래로는 차체 속까지 이어진 온실(뼈대 광선용). */
    private fun glassOpen(n: Double, y: Double, z: Double): Double {
        val side = (glassY(n, z) - y) * 0.94
        val slope = ROOF_C.slope(roofShift(n, y))
        val top = (roofZ(n, y) - z) / sqrt(1 + slope * slope)
        return Blend.fillet(side, top, ROOF_EDGE(n))
    }

    val greenhouse = Field { n, yy, z -> minOf(glassOpen(n, abs(yy), z), z - 0.93) }

    /** 온실이 차체로 흘러드는 용접 필렛의 크기: 도어·카울은 0(날 선 경계), 뒤 펜더·데크는 크다. */
    private fun weld(n: Double) = 0.09 * Blend.smooth(3.6, 4.1, n)

    /** 차체와 온실의 합집합. 뒤쪽은 C필러가 펜더로 매끄럽게 흘러든다. */
    val whole = Field { n, y, z ->
        val a = body.at(n, y, z)
        val b = greenhouse.at(n, y, z)
        val k = weld(n)
        if (k <= 1e-6) max(a, b) else {
            val h = max(k - abs(a - b), 0.0) / k
            max(a, b) + h * h * h * k / 6
        }
    }

    // ---------- 겉면 훑기 ----------

    private val bodyOutline = Shell.roundedRect(0.34, 4.78, 0.62, 0.26)
    val bodyShell = Shell(whole, { tau ->
        val g = bodyOutline(tau)
        val zb = bottomZ(g[0]) + 0.004
        Shell.Frame(
            Vec3(g[0], g[1], zb), Vec3(g[0], g[1], TOP_C(g[0]) - 0.30), g[2], g[3],
            g[0].coerceIn(0.75, 4.40), 0.0,
        )
    })

    private val glassOutline = Shell.roundedRect(1.80, 4.30, 0.62, 0.25)
    val glassShell = Shell(whole, { tau ->
        val g = glassOutline(tau)
        val k = abs(g[2]).pow(1.5)
        // Keep the horizontal skeleton convex. A deeper front inset folds the
        // lid strips over their neighbours and double-blends transparent glass.
        val inset = 0.19
        Shell.Frame(
            Vec3(g[0], g[1], 0.80 - 0.30 * k), Vec3(g[0] - g[2] * inset, g[1] - g[3] * inset, 1.28 - 0.12 * k), g[2], g[3],
            g[0].coerceIn(2.75, 3.35), 0.0,
        )
    })

    /** 모델링 좌표 → 차량 좌표. side 가 −1 이면 오른쪽(거울상). */
    fun xf(side: Int) = Xf(
        { p -> Vec3(GrandeurModel.NOSE_X - p.x, side * p.y, p.z) },
        { n -> Vec3(-n.x, side * n.y, n.z) },
    )

    /** 온실 겉면의 점이 옆 유리면 쪽인지(양수) 윗면(앞유리·지붕·뒷유리) 쪽인지(음수). */
    fun sideFace(p: Vec3): Double {
        val y = abs(p.y)
        val side = (glassY(p.x, p.z) - y) * 0.94
        val slope = ROOF_C.slope(roofShift(p.x, y))
        val top = (roofZ(p.x, y) - p.z) / sqrt(1 + slope * slope)
        return top - side
    }

    /** 앞 얼굴에서 (y, z) 인 겉면 점. */
    fun frontPoint(y: Double, z: Double): Vec3? = bodyShell.cast(Vec3(1.2, y, z), Vec3(-1.0, 0.0, 0.0))

    /** 뒤 얼굴에서 (y, z) 인 겉면 점. */
    fun rearPoint(y: Double, z: Double): Vec3? = bodyShell.cast(Vec3(4.3, y, z), Vec3(1.0, 0.0, 0.0))

    /** 윗면(보닛·데크)에서 (n, y) 인 겉면 점. */
    fun topPoint(n: Double, y: Double): Vec3? = bodyShell.cast(Vec3(n, y, 0.6), Vec3(0.0, 0.0, 1.0))

    /** 옆면에서 (n, z) 인 겉면 점. */
    fun sidePoint(n: Double, z: Double): Vec3? = bodyShell.cast(Vec3(n, 0.3, z), Vec3(0.0, 1.0, 0.0))

    fun normal(p: Vec3): Vec3 = bodyShell.normal(p)

    /** 휠 아치 밖이면 양수. */
    fun arch(p: Vec3): Double {
        if (abs(p.y) < 0.55) return 1.0
        val f = hypot(p.x - FRONT_AXLE, p.z - AXLE_Z) - ARCH_R
        val r = hypot(p.x - REAR_AXLE, p.z - AXLE_Z) - ARCH_R
        return minOf(f, r)
    }

    /**
     * The rear fan can fold where the deck meets the upright tail. Retessellate that
     * small region from rear-facing rays on the same field; the design surface is unchanged.
     */
    fun rearCap(): Patch {
        val sheet = Sheet({ y, z -> rearPoint(y, z) }, ::normal)
        val vs = Verts(sheet)
        val ny = 48
        val nz = 20
        val index = Array(ny + 1) { IntArray(nz + 1) { -1 } }
        for (i in 0..ny) for (j in 0..nz) {
            val y = 0.74 * i / ny
            val z = 0.875 + 0.160 * j / nz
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

    /** 차체 쪽 격자와 온실 쪽 격자(왼쪽 절반, y ≥ 0). 합집합의 겉면을 둘로 나눈 것. */
    fun patches(detail: Double = 1.0): Pair<Patch, Patch> {
        val l0 = 0.034 / detail
        val bodyColumns = bodyShell.columns(doubleArrayOf(0.25, 0.6, 0.9, 1.5, 2.4), l0, 9.0)
        val shellPatch = bodyShell.grid(bodyColumns, (84 * detail).toInt(), l0, 11.0)
        val glassColumns = glassShell.columns(doubleArrayOf(0.2, 0.6, 1.0, 1.5, 2.4), l0, 9.0)
        val glassPatch = glassShell.grid(glassColumns, (56 * detail).toInt(), l0, 11.0)
        val lower = shellPatch.keep { body.at(it.x, it.y, it.z) - greenhouse.at(it.x, it.y, it.z) }
        val upper = glassPatch.keep { greenhouse.at(it.x, it.y, it.z) - body.at(it.x, it.y, it.z) }
        return lower to upper
    }
}
