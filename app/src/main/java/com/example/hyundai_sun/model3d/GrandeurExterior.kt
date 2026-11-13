package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.RoofGlass
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.VehicleGeometries
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min

/**
 * 외관 마감: [GrandeurBody] 의 매끈한 겉면을 잘라 유리·필러·몰딩·패널 틈·램프 자리를 만든다.
 *
 * 좌표는 (n, y, z) 왼쪽 절반(y ≥ 0). 자리마다 치수는 공식 사진을 보정한 카메라로 잰 값이다(옆모습은 n–z, 앞·뒤는 y–z).
 */
internal object GrandeurExterior {
    private const val HEADLINER = 0xD8D5CF
    private const val LOWER = 0xC6C3BD

    private val BODY = Tag("body", Material(Kind.PAINT, 0xA3A5A7, inside = LOWER))
    private val BODY_TOP = Tag("body:top", Material(Kind.PAINT, 0xA3A5A7, inside = HEADLINER))
    private val UNDER = Tag("under", Material(Kind.MATTE, 0x0B0B0C))
    private val TRIM = Tag("trim", Material(Kind.GLOSS, 0x0E0E10, inside = LOWER))
    /** 사이드미러의 검은 부분: 재질은 TRIM 과 같고 이름만 따로 (메인 '앞유리' 화면에서 거울만 숨길 수 있게). */
    private val MIRROR_TRIM = Tag("mirror:trim", TRIM.material)
    private val PILLAR = Tag("pillar", Material(Kind.GLOSS, 0x09090A, inside = HEADLINER))
    private val CHROME = Tag("chrome", Material(Kind.METAL, 0xC4C8CC))
    private val DLO = Tag("dlo", Material(Kind.METAL, 0xC4C8CC))
    /** 새틴 은색 몰딩(로커 띠, 스키드). */
    private val GARNISH_TAG = Tag("garnish", Material(Kind.SATIN, 0xB9BCC0))
    private val LATTICE = Tag("lattice", Material(Kind.SATIN, 0xD0D4D8))
    private val EMBLEM = Tag("emblem", Material(Kind.METAL, 0xD6D9DC))
    private val MIRROR_GLASS = Tag("mirror:glass", Material(Kind.METAL, 0x5A6066))

    private fun glass(name: String) = Tag("glass:$name", Material(Kind.GLASS, 0x070A0D, alpha = 0.93f))
    private fun roof(zone: RoofZone) = Tag("roof:${zone.name}", Material(Kind.GLASS, 0x07090B, alpha = 0.95f, inside = HEADLINER))

    // ---------- 옆 창(옆모습 n–z) ----------
    private val FRONT_GLASS = Convex(
        0.022,
        1.855, 1.040, 2.610, 1.040, 2.737, 1.380, 2.394, 1.383, 2.3135, 1.369, 2.209, 1.3195, 2.086, 1.2395, 1.964, 1.147,
    )
    private val REAR_GLASS = Convex(0.022, 2.748, 1.040, 3.7145, 1.040, 3.426, 1.343, 3.321, 1.351, 3.074, 1.369, 2.811, 1.379)
    private val B_PILLAR = Convex(0.0, 2.610, 1.030, 2.748, 1.030, 2.811, 1.390, 2.737, 1.390)
    private val OPERA = Convex(0.028, 3.5515, 1.338, 4.186, 1.030, 3.858, 1.0245)

    /** 옆 창 묶음(앞문 유리 + B필러 + 뒷문 유리)의 안쪽 거리. */
    private fun sideOpening(n: Double, z: Double) = max(FRONT_GLASS.at(n, z), max(REAR_GLASS.at(n, z), min(B_PILLAR.at(n, z), min(z - 1.040, 1.380 - z))))

    // ---------- 가운데 띠(앞유리 → 검은 지붕 → 뒷유리) ----------
    private const val WS_TOP_Z = 1.365
    private const val BL_TOP_Z = 1.372
    private const val BL_BOTTOM_Z = 1.111

    /** 가운데 검은 띠의 반폭. 앞유리는 아래가 넓고(0.75), 지붕은 0.545, 뒷유리는 아래로 0.60 까지 넓어진다. */
    private fun bandHalf(n: Double, z: Double): Double =
        if (n < 3.0) max(0.545, 0.75 - 0.5754 * (z - 1.04)) else 0.545 + max(0.0, BL_TOP_Z - z) * 0.21

    private val roofGlass = VehicleGeometries.GRANDEUR.roofGlass!!
    private val roofFront = GrandeurModel.NOSE_X - roofGlass.frontX
    private val roofRear = GrandeurModel.NOSE_X - roofGlass.rearX

    fun build(b: MeshBuilder) {
        val (lower, upper) = GrandeurBody.patches()
        val capRegion = arrayOf<(Vec3) -> Double>({ it.x - 4.72 }, { 0.72 - it.y }, { it.z - 0.89 }, { 1.02 - it.z })
        val mainBody = lower.carve(*capRegion).keep
        val rearCap = GrandeurBody.rearCap().carve(*capRegion).drop
        for (side in intArrayOf(1, -1)) {
            val skin = Skin()
            body(skin, mainBody.copy(), side)
            body(skin, rearCap.copy(), side)
            greenhouse(skin, upper.copy(), side)
            skin.emit(b, GrandeurBody.xf(side))
            lattice(b, side)
            headlamp(b, side)
            mirror(b, side)
        }
        val x = GrandeurBody.xf(1)
        // 앞 번호판(그릴 앞에 뜬 판)
        facePlate(b, PLATE, -0.26, 0.26, 0.478, 0.596, 0.006, front = true)
        // 엠블럼: 보닛 앞 끝(보닛 면에 눕는다)과 트렁크(후미등 위 기운 면)
        emblem(b, 0.064, Vec3(0.3, 0.0, 1.0)) { sx, sy -> lift(GrandeurBody.topPoint(0.185 - sy, sx), 0.0015, x) }
        emblem(b, 0.070, Vec3(-1.0, 0.0, 0.3)) { sx, sy -> lift(GrandeurBody.rearPoint(-sx, 0.966 + sy), 0.0015, x) }
    }

    /** 겉면 점을 법선 쪽으로 살짝 띄워 차량 좌표로. */
    private fun lift(p: Vec3?, by: Double, x: Xf): Vec3 {
        val q = p ?: return Vec3(0.0, 0.0, 0.0)
        return x.point(q + GrandeurBody.normal(q) * by)
    }

    /** 앞·뒤 얼굴 위에 띄운 평평한 판. */
    private fun facePlate(b: MeshBuilder, tag: Tag, y0: Double, y1: Double, z0: Double, z1: Double, out: Double, front: Boolean) {
        val x = GrandeurBody.xf(1)
        val ny = 8
        val hint = Vec3(if (front) 1.0 else -1.0, 0.0, 0.0)
        b.grid(ny, 2, hint = { _, _, _ -> hint }, tag = { _, _ -> tag }) { i, j ->
            val y = y0 + (y1 - y0) * i / ny
            val z = z0 + (z1 - z0) * j / 2
            lift(if (front) GrandeurBody.frontPoint(y, z) else GrandeurBody.rearPoint(y, z), out, x)
        }
    }

    /**
     * 파라메트릭 그릴: 마름모 격자. 살마다 가운데가 솟은 두 면이라 각도에 따라 반짝인다.
     * 그릴 면에서 18 mm 들어간 자리에 앞 얼굴 곡면을 따라 놓는다.
     */
    private fun lattice(b: MeshBuilder, side: Int) {
        val x = GrandeurBody.xf(side)
        val pitch = 0.053
        val slope = 0.040 / 0.053
        val step = 0.022
        val half = 0.0042
        for (dir in intArrayOf(1, -1)) {
            var c = -0.5
            while (c < 1.4) {
                // 선: z = 0.316 + dir * slope * (y - c) (dir=-1 이면 위에서 내려온다)
                var prev: Array<Vec3>? = null
                var y = if (dir > 0) c else c - 0.342 / slope
                val end = if (dir > 0) c + 0.342 / slope else c
                while (y <= end + 1e-9) {
                    val z = if (dir > 0) 0.316 + slope * (y - c) else 0.658 - slope * (y - (c - 0.342 / slope))
                    val inside = y >= -0.012 && GRILLE_OPEN.at(y, z) > 0.006
                    val p = if (inside) GrandeurBody.frontPoint(y, z) else null
                    if (p == null) { prev = null; y += step; continue }
                    val n = GrandeurBody.normal(p)
                    val along = Vec3(0.0, 1.0, dir * slope).normalized()
                    val across = n.cross(along).normalized()
                    val base = p - n * 0.018
                    val ring = arrayOf(base - across * half, base + n * 0.005, base + across * half)
                    val last = prev
                    if (last != null) {
                        for (k in 0..1) {
                            val a = last[k]; val bq = last[k + 1]; val cq = ring[k + 1]; val d = ring[k]
                            val face = (n + across * (if (k == 0) -1.1 else 1.1)).normalized()
                            b.tri(LATTICE, x.point(a), x.point(bq), x.point(cq), x.normal(face), x.normal(face), x.normal(face))
                            b.tri(LATTICE, x.point(a), x.point(cq), x.point(d), x.normal(face), x.normal(face), x.normal(face))
                        }
                    }
                    prev = ring
                    y += step
                }
                c += pitch
            }
        }
    }

    /** 풀 LED 멀티셀 헤드램프: 그릴 위 바깥 모서리에 나란한 셀 6개와 안쪽으로 이어지는 작은 점. */
    private fun headlamp(b: MeshBuilder, side: Int) {
        val x = GrandeurBody.xf(side)
        fun cell(y0: Double, y1: Double, z0: Double, z1: Double) {
            b.grid(2, 1, hint = { _, _, _ -> Vec3(1.0, 0.0, 0.0) }, tag = { _, _ -> DRL }) { i, j ->
                lift(GrandeurBody.frontPoint(y0 + (y1 - y0) * i / 2, if (j == 0) z0 else z1), -0.010, x)
            }
        }
        for (k in 0 until 6) cell(0.800 - k * 0.039 - 0.031, 0.800 - k * 0.039, 0.632, 0.650)
        for (k in 0 until 4) cell(0.540 - k * 0.026 - 0.011, 0.540 - k * 0.026, 0.636, 0.646)
    }

    /**
     * 사이드미러: 문 위 벨트라인에서 뻗은 검은 받침과 차체색 하우징, 뒤쪽 거울면.
     * 하우징은 앞이 둥글고 뒤가 평평한 초타원체.
     */
    private fun mirror(b: MeshBuilder, side: Int) {
        val x = GrandeurBody.xf(side)
        val c = Vec3(1.842, 0.918, 1.096)
        val housing = Field { n, y, z ->
            val dn = n - c.x
            val dy = (y - c.y) / 0.104
            val dz = (z - c.z + 0.10 * dn) / (0.060 - 0.10 * dn.coerceIn(-0.1, 0.1))
            // 앞(작은 n)은 길고 둥글게, 뒤는 짧고 평평하게
            val un = if (dn < 0) -dn / 0.105 else dn / 0.088
            val pn = if (dn < 0) 2.3 else 6.0
            0.06 * (1 - (un.pow(pn) + abs(dy).pow(3.0) + abs(dz).pow(3.0)).pow(1 / 3.0))
        }
        Blob.emit(b, housing, c, 44, 26, x) { p, n ->
            when {
                n.x > 0.75 -> MIRROR_GLASS       // 뒤를 보는 면(n 이 커지는 쪽)
                p.z < c.z - 0.030 + 0.10 * (c.x - p.x) -> MIRROR_TRIM
                else -> Tag("mirror:paint", BODY.material)
            }
        }
        // 받침: 도어 어깨에서 하우징 아래로
        val foot = Vec3(1.80, 0.845, 1.040)
        val stalk = Field { n, y, z ->
            val t = ((y - foot.y) / (c.y - 0.03 - foot.y)).coerceIn(0.0, 1.0)
            val dn = (n - (foot.x + 0.03 * t)) / (0.060 - 0.012 * t)
            val dz = (z - (foot.z + 0.012 * t)) / 0.020
            val dy = (y - (foot.y + c.y - 0.03) / 2) / ((c.y - 0.03 - foot.y) / 2 + 0.02)
            0.02 * (1 - (abs(dn).pow(3.0) + abs(dz).pow(3.0) + abs(dy).pow(6.0)).pow(1 / 3.0))
        }
        Blob.emit(b, stalk, Vec3(foot.x + 0.015, (foot.y + c.y - 0.03) / 2, foot.z + 0.006), 24, 14, x) { _, _ -> MIRROR_TRIM }
    }

    /**
     * 현대 H 엠블럼: 타원 테두리와 기울어진 H. [at]은 로고 좌표(보는 사람 기준 오른쪽 sx, 위쪽 sy, m)를 차량 좌표 점으로 바꾼다.
     * @param size 타원 반폭(m)
     */
    private fun emblem(b: MeshBuilder, size: Double, out: Vec3, at: (Double, Double) -> Vec3) {
        val ry = size * 0.56
        b.grid(48, 1, hint = { _, _, _ -> out }, tag = { _, _ -> EMBLEM }) { i, j ->
            val a = 2 * PI * i / 48
            val k = if (j == 0) 0.84 else 1.0
            at(size * k * cos(a), ry * (if (j == 0) 0.74 else 1.0) * sin(a))
        }
        fun bar(x0: Double, y0: Double, x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) =
            b.grid(1, 1, hint = { _, _, _ -> out }, tag = { _, _ -> EMBLEM }) { i, j ->
                val (px, py) = when (j * 2 + i) {
                    0 -> x0 to y0
                    1 -> x1 to y1
                    3 -> x2 to y2
                    else -> x3 to y3
                }
                at(px * size, py * size)
            }
        val h = 0.36
        bar(-0.46, -h, -0.32, -h, -0.16, h, -0.30, h)
        bar(0.16, -h, 0.30, -h, 0.46, h, 0.32, h)
        bar(-0.31, -0.06, 0.30, 0.0, 0.30, 0.09, -0.31, 0.03)
    }

    private fun greenhouse(skin: Skin, patch: Patch, side: Int) {
        val left = side > 0
        val name = if (left) "LEFT" else "RIGHT"
        var rest = patch
        val onSide = { p: Vec3 -> GrandeurBody.sideFace(p) }

        // 옆 창: 크롬 테두리 안에 앞문 유리, B필러, 뒷문 유리
        val framed = rest.carve(onSide, { sideOpening(it.x, it.z) + 0.012 })
        rest = framed.keep
        var window = framed.drop
        window = skin.inset(window, glass("${name}_ROW1"), 0.003, PILLAR, { FRONT_GLASS.at(it.x, it.z) })
        window = skin.inset(window, glass("${name}_ROW2"), 0.003, PILLAR, { REAR_GLASS.at(it.x, it.z) })
        window = skin.paint(window, PILLAR, { sideOpening(it.x, it.z) })
        skin.add(window, DLO)

        // 오페라 글라스(C필러의 세모 창)와 크롬 테두리
        val operaFrame = rest.carve(onSide, { OPERA.at(it.x, it.z) + 0.010 })
        rest = operaFrame.keep
        skin.add(skin.inset(operaFrame.drop, glass("${name}_QUARTER"), 0.003, PILLAR, { OPERA.at(it.x, it.z) }), DLO)

        // 가운데 띠: 앞유리, 검은 지붕(스마트 비전 루프 6구역), 뒷유리
        val centre = rest.carve({ -onSide(it) }, { p ->
            val edge = bandHalf(p.x, p.z) - abs(p.y)
            val bottom = if (p.x > 3.3) (p.z - BL_BOTTOM_Z) * 2.6 else 1.0
            Blend.fillet(edge, bottom, 0.035)
        })
        rest = centre.keep
        centre.bevel(25.0)
        skin.wall(centre, PILLAR, 0.003)
        var black = centre.drop
        black = skin.paint(black, glass("WINDSHIELD"), { 2.6 - it.x }, { WS_TOP_Z - it.z })
        black = skin.paint(black, glass("REAR_GLASS"), { it.x - 3.3 }, { BL_TOP_Z - it.z })
        for (row in 0 until RoofGlass.ROWS) {
            val n0 = roofFront + (roofRear - roofFront) * row / RoofGlass.ROWS
            val n1 = roofFront + (roofRear - roofFront) * (row + 1) / RoofGlass.ROWS
            val zone = RoofZone.entries[row]
            black = skin.paint(black, roof(zone), { it.x - n0 }, { n1 - it.x }, { roofGlass.halfWidth - abs(it.y) })
        }
        // 띠 전체가 3 mm 들어간 유리 한 장처럼 보이게 같은 깊이로 둔다
        skin.add(black, PILLAR)
        skin.add(rest, BODY_TOP)
    }

    // ---------- 차체 마감 ----------
    private const val GAP = 0.0017
    private const val DEEP = 0.007
    private const val ROCKER_Z = 0.3626
    private const val DRL_Z = 0.806

    private val GRILLE = Tag("grille", Material(Kind.GLOSS, 0x060607))
    private val DRL = Tag("lamp:drl", Material(Kind.LIGHT, 0xFFFFFF))
    private val REAR_LAMP = Tag("lamp:rear", Material(Kind.LIGHT, 0xE5101C))
    private val REFLEX = Tag("lamp:reflex", Material(Kind.LIGHT, 0x9A0E16))
    private val PLATE = Tag("plate", Material(Kind.MATTE, 0xEFEFEC))
    private val GAP_TAG = Tag("gap", Material(Kind.MATTE, 0x050506))

    /** 앞 그릴 개구(앞모습 y–z, 반쪽). 위는 전폭, 아래 모서리는 비스듬히 깎였다. */
    private val GRILLE_OPEN = Convex(0.030, -0.05, 0.658, 0.82, 0.658, 0.85, 0.63, 0.85, 0.47, 0.64, 0.316, -0.05, 0.316)

    // 옆모습(n–z) 패널 선
    private val FRONT_DOOR_LINE = Path2.smooth(false, 6, 1.495, 1.045, 1.525, 1.010, 1.542, 0.930, 1.542, 0.500, 1.555, 0.410, 1.600, ROCKER_Z)
    private val DOOR_SPLIT = Path2.smooth(false, 6, 2.668, 1.045, 2.655, 0.950, 2.632, 0.600, 2.627, ROCKER_Z)
    private val REAR_DOOR_LINE: Path2 = run {
        val pts = arrayListOf(3.775, 1.045, 3.760, 0.920, 3.737, 0.800)
        // 아래는 휠 아치 둘레를 따라 돈다
        var deg = 107.0
        while (deg <= 179.0) {
            val a = Math.toRadians(deg)
            pts.add(GrandeurBody.REAR_AXLE + 0.396 * kotlin.math.cos(a)); pts.add(GrandeurBody.AXLE_Z + 0.396 * kotlin.math.sin(a))
            deg += 9.0
        }
        Path2.smooth(false, 4, *pts.toDoubleArray())
    }
    private val FENDER_LINE = Path2.smooth(false, 6, 0.510, 0.800, 0.580, 0.755, 0.660, 0.690, 0.745, 0.622)
    private val QUARTER_LINE = Path2.smooth(false, 6, 4.470, 0.852, 4.400, 0.805, 4.300, 0.730, 4.200, 0.655, 4.130, 0.600)
    private val FUEL_DOOR = Convex(0.035, 4.103, 0.825, 4.310, 0.825, 4.310, 0.972, 4.103, 0.972)
    private val FRONT_HANDLE = Convex(0.009, 2.341, 0.822, 2.566, 0.822, 2.566, 0.842, 2.341, 0.842)
    private val REAR_HANDLE = Convex(0.009, 3.390, 0.827, 3.622, 0.827, 3.622, 0.847, 3.390, 0.847)
    private val GARNISH = Convex(0.004, 1.267, 0.804, 1.300, 0.796, 1.511, 0.795, 1.511, 0.813, 1.300, 0.812)

    /** 보닛 옆 끝선(평면 n–y): 주간주행등 위에서 카울 모서리까지. */
    private val HOOD_SIDE = Path2.smooth(false, 6, 0.270, 0.612, 0.450, 0.636, 0.800, 0.672, 1.150, 0.703, 1.460, 0.728)

    /** 트렁크 리드 윤곽(뒤모습 y–z, 반쪽). 옆은 데크 위로 곧게 올라가 뒷유리 아래 모서리로 간다. */
    private val TRUNK_LINE = Path2.smooth(false, 5, 0.600, 1.300, 0.600, 0.760, 0.592, 0.728, 0.560, 0.709, 0.300, 0.708, -0.050, 0.708)

    /** 후미등 높이: 가운데 0.884 에서 옆으로 돌아가며 낮아진다. */
    private fun rearLampZ(n: Double) = min(0.884, 0.856 + (n - 4.586) * 0.058)

    /** 뒤 범퍼를 가로지르는 검은 띠의 높이. */
    private fun bandZ(n: Double) = min(0.592, 0.536 + (n - 4.19) * 0.062)

    private fun body(skin: Skin, patch: Patch, side: Int) {
        var rest = patch
        val onSide = { p: Vec3 -> abs(p.y) - 0.55 }

        // 휠 아치: 안으로 접힌 턱
        val arches = rest.split { GrandeurBody.arch(it) }
        skin.wall(arches, UNDER, 0.03)
        rest = arches.keep

        // 카울: 앞유리 아래 검은 띠
        rest = skin.paint(rest, TRIM, { 1.75 - it.x }, { it.z - 0.98 }, { 0.80 - abs(it.y) }, { 0.035 + GrandeurBody.greenhouse.at(it.x, it.y, it.z) })

        // 앞 그릴 개구: 뒤로 물러난 검은 판과 둘레 턱
        val grille = rest.carve({ 0.75 - it.x }, { GRILLE_OPEN.at(abs(it.y), it.z) })
        grille.bevel(35.0)
        skin.wall(grille, TRIM, 0.040)
        skin.add(grille.drop, GRILLE, 0.040)
        rest = grille.keep

        // 앞 아랫단: 검은 립, 그릴 아래 새틴 스키드
        rest = skin.paint(rest, TRIM, { 0.66 - it.x }, { 0.262 - it.z })
        rest = skin.paint(rest, GARNISH_TAG, { 0.5 - it.x }, { it.z - 0.268 }, { 0.312 - it.z }, { 0.62 - abs(it.y) })

        // 로커: 도어 아래 검은 클래딩과 그 가운데 새틴 띠
        val low = rest.carve(onSide, { it.x - GrandeurBody.FRONT_AXLE }, { GrandeurBody.REAR_AXLE - it.x }, { ROCKER_Z - it.z })
        rest = low.keep
        skin.add(skin.paint(low.drop, GARNISH_TAG, { it.z - 0.268 }, { 0.332 - it.z }), TRIM)

        // 뒤: 범퍼를 가로지르는 검은 띠, 아래 검은 밸런스와 반사판, 가운데 새틴 스키드
        rest = skin.paint(rest, TRIM, { it.x - 4.19 }, { GrandeurBody.arch(it) - 0.004 }, { it.z - (bandZ(it.x) - 0.012) }, { (bandZ(it.x) + 0.012) - it.z })
        val valance = rest.carve({ it.x - 4.55 }, { Blend.fillet(0.445 - it.z, 0.745 - abs(it.y), 0.05) })
        rest = valance.keep
        var lowRear = valance.drop
        lowRear = skin.paint(lowRear, REFLEX, { it.z - 0.418 }, { 0.441 - it.z }, { abs(it.y) - 0.35 }, { 0.72 - abs(it.y) })
        lowRear = skin.paint(lowRear, GARNISH_TAG, { 0.315 - it.z }, { 0.60 - abs(it.y) })
        skin.add(lowRear, TRIM)

        // 주간주행등(심리스 호라이즌 램프): 앞을 가로질러 옆으로 돌아가 뾰족하게 끝난다
        val drlHalf = { p: Vec3 -> 0.0075 * min(1.0, (0.52 - p.x) / 0.12) }
        rest = skin.inset(rest, DRL, 0.002, TRIM, { 0.52 - it.x }, { it.z - (DRL_Z - drlHalf(it)) }, { (DRL_Z + drlHalf(it)) - it.z })

        // 후미등: 전폭 빨간 띠와 그 아래 크롬 선
        val lampHalf = { p: Vec3 -> 0.0075 * min(1.0, (p.x - 4.47) / 0.12) }
        rest = skin.inset(rest, REAR_LAMP, 0.002, TRIM, { it.x - 4.47 }, { it.z - (rearLampZ(it.x) - lampHalf(it)) }, { (rearLampZ(it.x) + lampHalf(it)) - it.z })
        val chromeHalf = { p: Vec3 -> 0.005 * min(1.0, (p.x - 4.52) / 0.10) }
        rest = skin.paint(rest, CHROME, { it.x - 4.52 }, { it.z - (rearLampZ(it.x) - 0.0165 - chromeHalf(it)) }, { (rearLampZ(it.x) - 0.0165 + chromeHalf(it)) - it.z })

        // 번호판(뒤)
        rest = skin.paint(rest, PLATE, { it.x - 4.8 }, { it.z - 0.461 }, { 0.573 - it.z }, { 0.26 - abs(it.y) })

        // 펜더 가니시, 도어 핸들
        rest = skin.inset(rest, TRIM, 0.0015, GAP_TAG, onSide, { GARNISH.at(it.x, it.z) })
        rest = skin.inset(rest, CHROME, 0.0015, GAP_TAG, onSide, { FRONT_HANDLE.at(it.x, it.z) })
        rest = skin.inset(rest, CHROME, 0.0015, GAP_TAG, onSide, { REAR_HANDLE.at(it.x, it.z) })

        // 패널 틈. 옆면 선은 옆모습(n–z), 보닛은 평면(n–y), 트렁크는 뒤모습(y–z)에서 정의한다.
        fun groove(vararg zone: (Vec3) -> Double, signed: (Vec3) -> Double) {
            rest = skin.groove(rest, GAP_TAG, GAP, 0.0035, DEEP, arrayOf(*zone), signed)
        }
        // 옆을 보는 면: 벽에서 16 cm 안쪽까지(도어 어깨 포함), 벨트라인 아래
        val sideZone = { p: Vec3 -> abs(p.y) - (GrandeurBody.sideY(p.x, p.z) - 0.16) }
        fun sideLine(path: Path2, n0: Double, n1: Double) =
            groove(sideZone, { 1.07 - it.z }, { it.x - n0 }, { n1 - it.x }) { path.signed(it.x, it.z) }
        sideLine(FRONT_DOOR_LINE, 1.40, 1.70)
        sideLine(DOOR_SPLIT, 2.50, 2.80)
        sideLine(REAR_DOOR_LINE, 3.35, 3.90)
        sideLine(FENDER_LINE, 0.40, 0.85)
        sideLine(QUARTER_LINE, 4.02, 4.58)
        if (side > 0) groove(sideZone, { it.x - 3.95 }, { 4.45 - it.x }) { FUEL_DOOR.at(it.x, it.z) }
        // 도어 아랫변은 로커 클래딩과 만나는 선이라 따로 파지 않는다(재질 경계가 선이 된다)
        // 보닛: 옆 끝선과 앞 끝선(주간주행등 바로 위)
        groove({ 1.5 - it.x }, { it.z - (DRL_Z + 0.012) }, { abs(it.y) - 0.45 }) { HOOD_SIDE.signed(it.x, abs(it.y)) }
        groove({ 0.40 - it.x }, { 0.612 - abs(it.y) }) { (it.z - (DRL_Z + 0.016)) * 0.8 }
        // 트렁크 리드
        groove({ it.x - 4.50 }, { 0.70 - abs(it.y) }) { TRUNK_LINE.signed(abs(it.y), it.z) }

        skin.add(rest, BODY)
    }
}
