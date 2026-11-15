package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 20인치 캘리그래피 휠(245/40 R20)과 휠하우스.
 *
 * 휠은 날개 20장이 바람개비처럼 휜 터빈 모양이다. 바깥면은 다이아몬드 컷(밝은 평면), 그 옆은 어두운 경사면, 사이는 검은 포켓.
 * 파트 이름 `wheel:FL:tire|rim|dark|mid|disc` 는 축을 중심으로 굴러간다(축 중심은 돌려주는 맵).
 */
internal object GrandeurWheels {
    const val RADIUS = 0.355
    private const val RIM = 0.262          // 림 안쪽(날개 끝) 반지름
    private const val FACE = 0.098         // 날개 바깥면의 폭 방향 위치(바퀴 중심면에서)
    private const val BLADES = 20
    private const val SEGMENTS = 96

    private val TIRE = Material(Kind.RUBBER, 0x151517)
    private val BRIGHT = Material(Kind.SATIN, 0xD8DADD)
    private val MID = Material(Kind.GLOSS, 0x1B1C1E)
    private val DARK = Material(Kind.GLOSS, 0x0A0A0B)
    private val DISC = Material(Kind.METAL, 0x55585C)
    private val LINER = Tag("under", Material(Kind.MATTE, 0x0B0B0C))

    /** 타이어 단면 (반지름, 폭 방향). 트레드에 세로 홈 4줄. */
    private val TIRE_PROFILE: Array<DoubleArray> = run {
        val half = arrayListOf(
            doubleArrayOf(0.266, 0.106), doubleArrayOf(0.283, 0.119), doubleArrayOf(0.303, 0.1265), doubleArrayOf(0.321, 0.1265),
            doubleArrayOf(0.336, 0.120), doubleArrayOf(0.346, 0.109), doubleArrayOf(0.3520, 0.096), doubleArrayOf(0.3540, 0.080),
        )
        // 홈: 폭 9 mm, 깊이 7 mm
        for (g in doubleArrayOf(0.066, 0.026)) {
            val r = 0.3545 + 0.0005 * (1 - g / 0.08)
            half.add(doubleArrayOf(r, g + 0.0050)); half.add(doubleArrayOf(r - 0.007, g + 0.0040))
            half.add(doubleArrayOf(r - 0.007, g - 0.0040)); half.add(doubleArrayOf(r, g - 0.0050))
        }
        half.add(doubleArrayOf(0.3550, 0.008))
        val mirrored = half.reversed().map { doubleArrayOf(it[0], -it[1]) }
        (half + mirrored).toTypedArray()
    }

    /** @param straight 싼타페 21인치 캘리그래피 휠: 곧은 살이 V 자로 짝지은 모양(12쌍). 기본은 그랜저 터빈 날개. */
    fun build(b: MeshBuilder, straight: Boolean = false): Map<String, Vec3> {
        val centers = LinkedHashMap<String, Vec3>()
        for ((axleName, axle) in listOf("F" to GrandeurBody.FRONT_AXLE, "R" to GrandeurBody.REAR_AXLE)) for (side in intArrayOf(1, -1)) {
            val name = "wheel:$axleName${if (side > 0) "L" else "R"}"
            val c = Vec3(GrandeurModel.NOSE_X - axle, side * GrandeurBody.TRACK_Y, GrandeurBody.AXLE_Z)
            centers[name] = c
            wheel(b, name, c, side, straight)
            house(b, c, side)
        }
        return centers
    }

    private fun wheel(b: MeshBuilder, name: String, c: Vec3, side: Int, straight: Boolean) {
        val tire = Tag("$name:tire", TIRE)
        val rim = Tag("$name:rim", BRIGHT)
        val mid = Tag("$name:mid", MID)
        val dark = Tag("$name:dark", DARK)
        val disc = Tag("$name:disc", DISC)
        // 바퀴 좌표: 반지름 r, 각 a(오른쪽 바퀴는 무늬가 거울상), 폭 방향 w(바깥이 +)
        fun at(r: Double, a: Double, w: Double) = Vec3(c.x + r * cos(a) * side, c.y + side * w, c.z + r * sin(a))
        val out = Vec3(0.0, side.toDouble(), 0.0)

        // 타이어
        b.grid(SEGMENTS, TIRE_PROFILE.size - 1, hint = { _, j, p ->
            val q = TIRE_PROFILE[j]
            p - at(0.30, 0.0, q[1] * 0.2).let { Vec3(c.x + (p.x - c.x) * 0.86, it.y, c.z + (p.z - c.z) * 0.86) }
        }, tag = { _, _ -> tire }) { i, j -> at(TIRE_PROFILE[j][0], 2 * PI * i / SEGMENTS, TIRE_PROFILE[j][1]) }

        // 림: 바깥 테(밝은 띠), 안쪽 통, 검은 바닥, 브레이크 디스크
        ring(b, rim, c, side, RIM, FACE + 0.004, RIM + 0.011, FACE + 0.010, out)
        ring(b, rim, c, side, RIM + 0.011, FACE + 0.010, 0.268, 0.106, out)
        b.grid(SEGMENTS, 1, hint = { _, _, p -> Vec3(c.x - p.x, 0.0, c.z - p.z) }, tag = { _, _ -> dark }) { i, j ->
            at(RIM, 2 * PI * i / SEGMENTS, if (j == 0) FACE + 0.004 else -0.09)
        }
        ring(b, dark, c, side, 0.05, FACE - 0.050, RIM, FACE - 0.050, out)
        ring(b, disc, c, side, 0.085, FACE - 0.046, 0.185, FACE - 0.046, out)

        // 날개
        val step = 2 * PI / BLADES
        fun deg(v: Double) = Math.toRadians(v)
        if (straight) for (k in 0 until 12) {
            val a0 = k * 2 * PI / 12
            for (m in intArrayOf(1, -1)) {
                fun poly(vararg p: Double) = Array(p.size / 2) { doubleArrayOf(p[2 * it] * RIM, a0 + m * deg(p[2 * it + 1])) }
                // 살 몸통(어두운 경사면)과 그 위 절삭면: 허브에서 붙어 나와 림에서 벌어진다
                prism(b, mid, dark, c, side, FACE - 0.012, 0.032, poly(0.26, 0.0, 0.26, 8.4, 0.992, 12.6, 0.992, 6.4))
                prism(b, rim, mid, c, side, FACE, 0.014, poly(0.26, 1.0, 0.26, 7.0, 0.997, 11.4, 0.997, 7.6))
            }
            // 살 사이 림 쪽 작은 쐐기(절삭면)
            fun wedge(vararg p: Double) = Array(p.size / 2) { doubleArrayOf(p[2 * it] * RIM, a0 + deg(p[2 * it + 1])) }
            prism(b, rim, mid, c, side, FACE - 0.004, 0.018, wedge(0.997, -2.2, 0.997, 2.2, 0.80, 0.0))
        } else for (k in 0 until BLADES) {
            val a0 = k * step
            fun poly(vararg p: Double) = Array(p.size / 2) { doubleArrayOf(p[2 * it] * RIM, a0 + deg(p[2 * it + 1])) }
            // 가운데 층: 어두운 경사면(날개 몸통)
            prism(b, mid, dark, c, side, FACE - 0.014, 0.030, poly(0.985, 4.6, 0.985, 7.6, 0.55, 26.5, 0.40, 27.0))
            // 바깥 다이아몬드 컷: 림에서 넓고 허브 쪽으로 휘며 뾰족해진다
            prism(b, rim, mid, c, side, FACE, 0.020, poly(0.995, -5.2, 0.995, 5.2, 0.72, 13.5, 0.40, 27.0, 0.70, 4.5))
            // 안쪽 다이아몬드 컷: 허브 둘레에서 반대로 휜 작은 쐐기
            prism(b, rim, mid, c, side, FACE - 0.005, 0.022, poly(0.27, 16.0, 0.27, 28.0, 0.58, 10.0))
        }

        // 허브 캡: 살짝 솟은 원뿔과 가운데 원판, 밝은 테
        b.grid(40, 3, hint = { _, _, _ -> out }, tag = { _, j -> if (j == 0) rim else dark }) { i, j ->
            val r = doubleArrayOf(0.072, 0.068, 0.034, 0.0)[j]
            val w = FACE + doubleArrayOf(0.000, 0.004, 0.012, 0.013)[j]
            at(r, 2 * PI * i / 40, w)
        }
        b.grid(40, 1, hint = { _, _, p -> Vec3(p.x - c.x, 0.0, p.z - c.z) }, tag = { _, _ -> dark }) { i, j ->
            at(0.072, 2 * PI * i / 40, if (j == 0) FACE else FACE - 0.05)
        }
    }

    /** 원뿔대 띠: (r0, w0) → (r1, w1). */
    private fun ring(b: MeshBuilder, tag: Tag, c: Vec3, side: Int, r0: Double, w0: Double, r1: Double, w1: Double, hint: Vec3) {
        b.grid(SEGMENTS, 1, hint = { _, _, _ -> hint }, tag = { _, _ -> tag }) { i, j ->
            val a = 2 * PI * i / SEGMENTS
            val r = if (j == 0) r0 else r1
            val w = if (j == 0) w0 else w1
            Vec3(c.x + r * cos(a) * side, c.y + side * w, c.z + r * sin(a))
        }
    }

    /** 바깥면이 평평한 기둥: 윗면(tag)과 옆벽(wall). 점은 (r, 각). */
    private fun prism(b: MeshBuilder, tag: Tag, wall: Tag, c: Vec3, side: Int, top: Double, depth: Double, pts: Array<DoubleArray>) {
        fun at(q: DoubleArray, w: Double) = Vec3(c.x + q[0] * cos(q[1]) * side, c.y + side * w, c.z + q[0] * sin(q[1]))
        val out = Vec3(0.0, side.toDouble(), 0.0)
        val n = pts.size
        val centre = doubleArrayOf(0.0, 0.0)
        var cx = 0.0
        var cz = 0.0
        for (q in pts) { cx += q[0] * cos(q[1]); cz += q[0] * sin(q[1]) }
        val mid = Vec3(c.x + cx / n * side, c.y + side * top, c.z + cz / n)
        centre[0] = 0.0
        for (i in 0 until n) {
            val p0 = at(pts[i], top)
            val p1 = at(pts[(i + 1) % n], top)
            b.tri(tag, mid, p0, p1, out, out, out)
            val q0 = at(pts[i], top - depth)
            val q1 = at(pts[(i + 1) % n], top - depth)
            // 옆벽 법선: 변에 수직이고 바깥(중심 반대)쪽
            val e = p1 - p0
            var nn = Vec3(e.z, 0.0, -e.x).normalized()
            if ((nn dot ((p0 + p1) * 0.5 - mid)) < 0) nn = nn * -1.0
            b.tri(wall, p0, p1, q1, nn, nn, nn)
            b.tri(wall, p0, q1, q0, nn, nn, nn)
        }
    }

    /** 휠하우스: 아치 안쪽의 검은 통과 안쪽 벽. */
    private fun house(b: MeshBuilder, c: Vec3, side: Int) {
        val r = GrandeurBody.ARCH_R + 0.012
        val outer = 0.925
        val inner = 0.56
        b.grid(40, 3, hint = { _, _, p -> Vec3(c.x - p.x, 0.0, c.z - p.z) }, tag = { _, _ -> LINER }) { i, j ->
            val a = PI * (-0.06 + 1.12 * i / 40)
            val y = inner + (outer - inner) * j / 3
            Vec3(c.x + r * cos(a), side * y, c.z + r * sin(a))
        }
        // 안쪽 벽(반원판)
        b.grid(40, 1, hint = { _, _, _ -> Vec3(0.0, side.toDouble(), 0.0) }, tag = { _, _ -> LINER }) { i, j ->
            val a = PI * (-0.06 + 1.12 * i / 40)
            val rr = if (j == 0) 0.0 else r
            Vec3(c.x + rr * cos(a), side * inner, c.z + rr * sin(a))
        }
    }
}
