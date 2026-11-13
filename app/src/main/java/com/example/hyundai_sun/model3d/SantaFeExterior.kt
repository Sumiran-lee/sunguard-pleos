package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.RoofGlass
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.VehicleGeometries
import kotlin.math.abs
import kotlin.math.pow

/**
 * 싼타페 외관 마감: [SantaFeBody] 겉면을 잘라 유리·검은 필러·클래딩·H 램프를 만든다.
 * 좌표는 (n, y, z) 왼쪽 절반. 치수는 위키미디어 공용 크리미 화이트 펄 사진 24장을 눈으로 맞춘 값.
 *  - 앞: 위 검은 띠(헤드램프 + 위 끝 가로 DRL + 바깥 세로 DRL = H), 아래 범퍼의 가운데 검은 띠, 모서리 검은 ㄷ자, 아래 그릴.
 *  - 옆: 검은 필러로 이어진 창 띠, 차체색 D필러, 각진 아치 클래딩, 문 아래 검은 로커.
 *  - 뒤: 거의 선 뒷유리, H 후미등(가로 띠 + 바깥 세로), 범퍼 아래 램프, 검은 아랫단.
 */
internal object SantaFeExterior {
    private const val HEADLINER = 0xD9D6D0
    private const val LOWER = 0xCFCBC4

    private val BODY = Tag("body", Material(Kind.PAINT, 0xEDEBE6, inside = LOWER))
    private val BODY_TOP = Tag("body:top", Material(Kind.PAINT, 0xEDEBE6, inside = HEADLINER))
    private val UNDER = Tag("under", Material(Kind.MATTE, 0x0B0B0C))
    private val TRIM = Tag("trim", Material(Kind.GLOSS, 0x0E0E10, inside = LOWER))
    /** 무광 짙은 회색 클래딩(아치·로커·범퍼 아래). */
    private val CLAD = Tag("clad", Material(Kind.MATTE, 0x2A2B2D))
    private val PILLAR = Tag("pillar", Material(Kind.GLOSS, 0x09090A, inside = HEADLINER))
    private val CHROME = Tag("chrome", Material(Kind.METAL, 0xC4C8CC))
    private val GARNISH_TAG = Tag("garnish", Material(Kind.SATIN, 0xB9BCC0))
    private val EMBLEM = Tag("emblem", Material(Kind.METAL, 0xD6D9DC))
    private val MIRROR_GLASS = Tag("mirror:glass", Material(Kind.METAL, 0x5A6066))
    private val GRILLE = Tag("grille", Material(Kind.GLOSS, 0x060607))
    private val DRL = Tag("lamp:drl", Material(Kind.LIGHT, 0xFFFFFF))
    private val HEADLAMP = Tag("lamp:head", Material(Kind.GLOSS, 0x1A1D21))
    private val REAR_LAMP = Tag("lamp:rear", Material(Kind.LIGHT, 0xE5101C))
    private val REFLEX = Tag("lamp:reflex", Material(Kind.LIGHT, 0x9A0E16))
    private val PLATE = Tag("plate", Material(Kind.MATTE, 0xEFEFEC))
    private val GAP_TAG = Tag("gap", Material(Kind.MATTE, 0x050506))
    private val RAIL = Tag("rail", Material(Kind.SATIN, 0x26282B))
    /** 그릴 격자: 짙은 유광(실차는 검은 크롬에 가깝다). */
    private val LATTICE = Tag("lattice", Material(Kind.GLOSS, 0x1A1C1F))
    private val LED = Tag("lamp:led", Material(Kind.LIGHT, 0xF4F7FF))
    private val LENS = Tag("lamp:lens", Material(Kind.GLOSS, 0x0C0E11))
    private val TAIL_LENS = Tag("lamp:tail", Material(Kind.GLOSS, 0x6A0A12))
    private val SPOILER = Tag("spoiler", Material(Kind.PAINT, 0xEDEBE6))
    private val LAMP_RIM = Tag("lamp:rim", Material(Kind.METAL, 0x6C7076))

    /** 짙은 틴트(실차 사진처럼 거의 검게): 밝은 실내가 비쳐 뿌옇게 보이지 않게 그랜저보다 진하다. */
    private fun glass(name: String) = Tag("glass:$name", Material(Kind.GLASS, 0x05080B, alpha = 0.975f))
    private fun roof(zone: RoofZone) = Tag("roof:${zone.name}", Material(Kind.GLASS, 0x07090B, alpha = 0.95f, inside = HEADLINER))

    // ---------- 옆 창(옆모습 n–z) ----------
    private const val BELT = 1.198
    private val OPENING = Convex(0.025, 1.52, BELT, 4.33, BELT, 4.33, 1.612, 2.14, 1.622, 1.92, 1.535, 1.64, 1.300)
    private val FRONT_GLASS = Convex(0.018, 1.56, BELT + 0.012, 2.53, BELT + 0.012, 2.53, 1.607, 2.15, 1.610, 1.93, 1.525, 1.67, 1.315)
    private val REAR_GLASS = Convex(0.018, 2.66, BELT + 0.012, 3.55, BELT + 0.012, 3.55, 1.607, 2.66, 1.607)
    private val QUARTER = Convex(0.018, 3.63, BELT + 0.012, 4.30, BELT + 0.012, 4.30, 1.600, 3.63, 1.606)

    // 지붕 유리(스마트 비전 루프 자리): 그랜저 모델의 실내 지붕 틀과 같은 차량 x 범위
    private val roofGlass = VehicleGeometries.GRANDEUR.roofGlass!!
    private val roofFront = SantaFeBody.NOSE_X - roofGlass.frontX
    private val roofRear = SantaFeBody.NOSE_X - roofGlass.rearX

    fun build(b: MeshBuilder) {
        val (whole, upper) = SantaFeBody.patches()
        // 뒤 얼굴은 뒤로 쏜 광선 격자로 바꾼다(접힘 조각 없음)
        // 뒤 얼굴 · 뒤 모서리 · 벨트 턱은 각자 알맞은 방향으로 쏜 광선 격자로 바꾼다(접힘 조각 없음)
        val seamZ = 1.203
        val capRegion = arrayOf<(Vec3) -> Double>({ it.x - 4.62 }, { SantaFeBody.CORNER_Y - abs(it.y) }, { it.z - 0.28 }, { seamZ - it.z })
        val cornerRegion = arrayOf<(Vec3) -> Double>({ it.x - SantaFeBody.CORNER_N }, { abs(it.y) - SantaFeBody.CORNER_Y }, { it.z - 0.345 }, { seamZ - it.z })
        val ledgeRegion = arrayOf<(Vec3) -> Double>({ it.x - SantaFeBody.CORNER_N }, { it.z - seamZ })
        val lower = whole.carve(*capRegion).keep.carve(*cornerRegion).keep.carve(*ledgeRegion).keep
        val rearCap = SantaFeBody.rearCap().carve(*capRegion).drop
        val cornerCap = SantaFeBody.cornerCap().carve(*cornerRegion).drop
        val ledgeCap = SantaFeBody.ledgeCap().carve(*ledgeRegion).drop
        // 옆 창 띠도 옆으로 쏜 광선 격자로(벨트에서 접힌 유리 삼각형이 겹치지 않게)
        val sideRegion = arrayOf<(Vec3) -> Double>({ it.x - 1.50 }, { 4.36 - it.x }, { it.z - 1.214 }, { 1.640 - it.z }, { SantaFeBody.sideFace(it) })
        val upperRest = upper.carve(*sideRegion).keep
        val sideCap = SantaFeBody.sideCap().carve(*sideRegion).drop
        // 뒷유리 면도 뒤로 쏜 광선 격자로
        val backRegion = arrayOf<(Vec3) -> Double>({ it.x - 4.60 }, { it.z - 1.218 }, { 1.660 - it.z }, { 0.84 - abs(it.y) }, { -SantaFeBody.sideFace(it) })
        val upperKeep = upperRest.carve(*backRegion).keep
        val backCap = SantaFeBody.backCap().carve(*backRegion).drop
        for (side in intArrayOf(1, -1)) {
            val skin = Skin()
            body(skin, lower.copy(), side)
            body(skin, rearCap.copy(), side)
            body(skin, cornerCap.copy(), side)
            body(skin, ledgeCap.copy(), side)
            greenhouse(skin, upperKeep.copy(), side)
            greenhouse(skin, sideCap.copy(), side)
            greenhouse(skin, backCap.copy(), side)
            skin.emit(b, SantaFeBody.xf(side))
            mirror(b, side)
            rail(b, side)
            headlamp(b, side)
            spoiler(b, side)
            // 마름모 격자: 위 그릴(촘촘), 아래 그릴(크게)
            lattice(b, side, 0.575, BAND_BOTTOM + 0.012, BAND_TOP - 0.022, 0.040, 0.030)
            lattice(b, side, 0.635, 0.270, 0.440, 0.046, 0.028)
        }
        val x = SantaFeBody.xf(1)
        // 앞 번호판: 범퍼 가운데 검은 띠 바로 아래
        plate(b, true, 0.415, 0.525)
        plate(b, false, 0.352, 0.458)
        lettering(b)
        // 엠블럼: 보닛 앞 끝 가운데, 테일게이트 위
        emblem(b, 0.070, Vec3(1.0, 0.0, 0.0)) { sx, sy -> lift(SantaFeBody.frontPoint(sx, 1.012 + sy), 0.002, x) }
        emblem(b, 0.075, Vec3(-1.0, 0.0, 0.0)) { sx, sy -> lift(SantaFeBody.rearPoint(-sx, 1.070 + sy), 0.002, x) }
    }

    private fun lift(p: Vec3?, by: Double, x: Xf): Vec3 {
        val q = p ?: return Vec3(0.0, 0.0, 0.0)
        return x.point(q + SantaFeBody.normal(q) * by)
    }

    private fun plate(b: MeshBuilder, front: Boolean, z0: Double, z1: Double) {
        val x = SantaFeBody.xf(1)
        b.grid(8, 2, hint = { _, _, _ -> Vec3(if (front) 1.0 else -1.0, 0.0, 0.0) }, tag = { _, _ -> PLATE }) { i, j ->
            val y = -0.26 + 0.52 * i / 8
            val z = z0 + (z1 - z0) * j / 2
            lift(if (front) SantaFeBody.frontPoint(y, z) else SantaFeBody.rearPoint(y, z), 0.006, x)
        }
    }

    /** 앞 얼굴 위에 띄운 작은 판(헤드램프 속 부품). lift 가 음수면 겉면보다 안쪽. */
    private fun frontRect(b: MeshBuilder, side: Int, tag: Tag, y0: Double, y1: Double, z0: Double, z1: Double, lift: Double) {
        val x = SantaFeBody.xf(side)
        b.grid(4, 1, hint = { _, _, _ -> Vec3(1.0, 0.0, 0.0) }, tag = { _, _ -> tag }) { i, j ->
            lift(SantaFeBody.frontPoint(y0 + (y1 - y0) * i / 4, if (j == 0) z0 else z1), lift, x)
        }
    }

    /** 헤드램프 속: 위·아래 가로 LED 줄, 크롬 테를 두른 프로젝터 칸 셋(가운데는 짙은 렌즈). */
    private fun headlamp(b: MeshBuilder, side: Int) {
        frontRect(b, side, LED, 0.600, 0.824, 0.926, 0.933, -0.004)
        frontRect(b, side, LED, 0.600, 0.824, 0.824, 0.829, -0.004)
        for (k in 0 until 3) {
            val y = 0.628 + k * 0.066
            frontRect(b, side, LAMP_RIM, y, y + 0.050, 0.846, 0.908, -0.0045)
            frontRect(b, side, LENS, y + 0.004, y + 0.046, 0.850, 0.904, -0.0040)
        }
    }

    /**
     * 그릴 격자: 두 방향 대각선 살(가운데가 솟은 두 면이라 보는 각도에 따라 반짝인다). 그릴 바닥에서 depth 만큼 들어간 곳부터
     * 겉면 쪽으로 1.4 cm 솟는다. 반쪽 y∈[0, yMax], z∈[z0, z1].
     */
    private fun lattice(b: MeshBuilder, side: Int, yMax: Double, z0: Double, z1: Double, pitch: Double, depth: Double) {
        val x = SantaFeBody.xf(side)
        val slope = 0.70
        val half = 0.0035
        val step = pitch / 3
        for (dir in intArrayOf(1, -1)) {
            var c = -(z1 - z0) / slope - pitch
            while (c < yMax + pitch) {
                var prev: Array<Vec3>? = null
                var y = c
                while (y <= c + (z1 - z0) / slope + 1e-9) {
                    val t = (y - c) * slope
                    val z = if (dir > 0) z0 + t else z1 - t
                    val p = if (y in 0.0..yMax && z in z0..z1) SantaFeBody.frontPoint(y, z) else null
                    if (p == null) { prev = null; y += step; continue }
                    val n = SantaFeBody.normal(p)
                    val along = Vec3(0.0, 1.0, dir * slope).normalized()
                    val across = n.cross(along).normalized()
                    val base = p - n * depth
                    val ring = arrayOf(base - across * half, base + n * 0.014, base + across * half)
                    val last = prev
                    if (last != null) for (k in 0..1) {
                        val face = (n + across * (if (k == 0) -1.1 else 1.1)).normalized()
                        b.tri(LATTICE, x.point(last[k]), x.point(last[k + 1]), x.point(ring[k + 1]), x.normal(face), x.normal(face), x.normal(face))
                        b.tri(LATTICE, x.point(last[k]), x.point(ring[k + 1]), x.point(ring[k]), x.normal(face), x.normal(face), x.normal(face))
                    }
                    prev = ring
                    y += step
                }
                c += pitch
            }
        }
    }

    /** 테일게이트 스포일러: 지붕 뒤 끝에서 뒷유리 위로 뻗은 차체색 판, 아래는 검정. */
    private fun spoiler(b: MeshBuilder, side: Int) {
        val x = SantaFeBody.xf(side)
        val n0 = 4.46; val n1 = 4.812; val yMax = 0.715
        val ny = 10; val nn = 6
        fun top(n: Double, y: Double) = SantaFeBody.roofZ(minOf(n, 4.50), y) + 0.004 - 0.010 * ((n - n0) / (n1 - n0))
        fun yy(i: Int, n: Double) = (yMax - 0.03 * ((n - n0) / (n1 - n0))) * i / ny
        fun nAt(j: Int, from: Double = n0) = from + (n1 - from) * j / nn
        fun thick(n: Double) = 0.052 - 0.030 * ((n - n0) / (n1 - n0))
        val up = Vec3(0.0, 0.0, 1.0)
        b.grid(ny, nn, hint = { _, _, _ -> up }, tag = { _, _ -> SPOILER }) { i, j -> val n = nAt(j); x.point(Vec3(n, yy(i, n), top(n, yy(i, n)))) }
        b.grid(ny, nn, hint = { _, _, _ -> up * -1.0 }, tag = { _, _ -> TRIM }) { i, j -> val n = nAt(j, 4.60); x.point(Vec3(n, yy(i, n), top(n, yy(i, n)) - thick(n))) }
        b.grid(ny, 1, hint = { _, _, _ -> Vec3(-1.0, 0.0, 0.0) }, tag = { _, _ -> SPOILER }) { i, j -> x.point(Vec3(n1, yy(i, n1), top(n1, yy(i, n1)) - thick(n1) * j)) }
        b.grid(nn, 1, hint = { _, _, _ -> Vec3(0.0, side.toDouble(), 0.0) }, tag = { _, _ -> SPOILER }) { i, j -> val n = nAt(i); x.point(Vec3(n, yy(ny, n), top(n, yy(ny, n)) - thick(n) * j)) }
    }

    /** 테일게이트의 SANTA FE 글자(크롬, 넓게 띄운 각진 글씨). */
    private fun lettering(b: MeshBuilder) {
        val x = SantaFeBody.xf(1)
        val glyphs = mapOf(
            'S' to listOf(listOf(1.0, 1.0, 0.0, 1.0, 0.0, 0.5, 1.0, 0.5, 1.0, 0.0, 0.0, 0.0)),
            'A' to listOf(listOf(0.0, 0.0, 0.5, 1.0, 1.0, 0.0), listOf(0.2, 0.36, 0.8, 0.36)),
            'N' to listOf(listOf(0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 1.0, 1.0)),
            'T' to listOf(listOf(0.0, 1.0, 1.0, 1.0), listOf(0.5, 1.0, 0.5, 0.0)),
            'F' to listOf(listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(0.0, 0.5, 0.8, 0.5)),
            'E' to listOf(listOf(1.0, 1.0, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0), listOf(0.0, 0.5, 0.8, 0.5)),
        )
        val w = 0.056; val h = 0.040; val t = 0.0075; val pitch = 0.150; val z0 = 0.868
        val out = Vec3(-1.0, 0.0, 0.0)
        fun at(u: Double, v: Double) = lift(SantaFeBody.rearPoint(-u, v), 0.003, x)
        "SANTA FE".forEachIndexed { k, ch ->
            val strokes = glyphs[ch] ?: return@forEachIndexed
            val u0 = (k - 3.5) * pitch - w / 2
            for (s in strokes) for (i in 0 until s.size / 2 - 1) {
                var ax = u0 + s[2 * i] * w; var az = z0 + s[2 * i + 1] * h
                var bx = u0 + s[2 * i + 2] * w; var bz = z0 + s[2 * i + 3] * h
                val len = kotlin.math.hypot(bx - ax, bz - az)
                val dx = (bx - ax) / len; val dz = (bz - az) / len
                ax -= dx * t / 2; az -= dz * t / 2; bx += dx * t / 2; bz += dz * t / 2
                val px = -dz * t / 2; val pz = dx * t / 2
                b.quad(CHROME, at(ax - px, az - pz), at(bx - px, bz - pz), at(bx + px, bz + pz), at(ax + px, az + pz), out)
            }
        }
    }

    /** 루프랙: 지붕 가장자리를 따라 짙은 회색 레일, 앞뒤 다리. */
    private fun rail(b: MeshBuilder, side: Int) {
        val x = SantaFeBody.xf(side)
        val y = 0.63
        val n0 = 2.18; val n1 = 4.46
        val nu = 40
        fun top(n: Double) = (SantaFeBody.topPoint(n, y)?.z ?: 1.68)
        // 단면: 아래 폭 0.05, 위 둥근 0.032 높이 0.045, 지붕에서 0.02 띄운다(다리 구간은 붙는다)
        val ring = listOf(-0.025 to 0.0, -0.022 to 0.030, -0.012 to 0.045, 0.012 to 0.045, 0.022 to 0.030, 0.025 to 0.0)
        b.grid(nu, ring.size - 1, hint = { _, j, _ -> Vec3(0.0, (if (j < 2) -1.0 else if (j > 3) 1.0 else 0.0) * side, 1.0) }, tag = { _, _ -> RAIL }) { i, j ->
            val n = n0 + (n1 - n0) * i / nu
            val t = (n - n0) / (n1 - n0)
            val lift = 0.022 * Blend.smooth(0.0, 0.08, t) * (1 - Blend.smooth(0.92, 1.0, t))
            val (dy, dz) = ring[j]
            x.point(Vec3(n, y + dy, top(n) + lift + dz - 0.004))
        }
    }

    /** 사이드미러: 각진 하우징(차체색), 검은 받침, 뒤쪽 거울면. 앞문 유리 앞 아래 모서리. */
    private fun mirror(b: MeshBuilder, side: Int) {
        val x = SantaFeBody.xf(side)
        val c = Vec3(1.700, 1.010, 1.300)
        val housing = Field { n, y, z ->
            val dn = n - c.x
            val dy = (y - c.y) / 0.115
            val dz = (z - c.z) / 0.068
            val un = if (dn < 0) -dn / 0.100 else dn / 0.075
            0.06 * (1 - (un.pow(if (dn < 0) 2.6 else 6.0) + abs(dy).pow(4.0) + abs(dz).pow(4.0)).pow(1 / 4.0))
        }
        Blob.emit(b, housing, c, 44, 26, x) { p, n ->
            when {
                n.x > 0.75 -> MIRROR_GLASS
                p.z < c.z - 0.040 -> TRIM
                else -> Tag("mirror:paint", BODY.material)
            }
        }
        val foot = Vec3(1.66, 0.875, 1.235)
        val stalk = Field { n, y, z ->
            val t = ((y - foot.y) / (c.y - 0.04 - foot.y)).coerceIn(0.0, 1.0)
            val dn = (n - (foot.x + 0.02 * t)) / 0.055
            val dz = (z - (foot.z + 0.03 * t)) / 0.022
            val dy = (y - (foot.y + c.y - 0.04) / 2) / ((c.y - 0.04 - foot.y) / 2 + 0.02)
            0.02 * (1 - (abs(dn).pow(3.0) + abs(dz).pow(3.0) + abs(dy).pow(6.0)).pow(1 / 3.0))
        }
        Blob.emit(b, stalk, Vec3(foot.x + 0.01, (foot.y + c.y - 0.04) / 2, foot.z + 0.015), 24, 14, x) { _, _ -> TRIM }
    }

    /** 현대 H 엠블럼(그랜저와 같은 모양). */
    private fun emblem(b: MeshBuilder, size: Double, out: Vec3, at: (Double, Double) -> Vec3) {
        val ry = size * 0.56
        b.grid(48, 1, hint = { _, _, _ -> out }, tag = { _, _ -> EMBLEM }) { i, j ->
            val a = 2 * Math.PI * i / 48
            val k = if (j == 0) 0.84 else 1.0
            at(size * k * kotlin.math.cos(a), ry * (if (j == 0) 0.74 else 1.0) * kotlin.math.sin(a))
        }
        fun bar(x0: Double, y0: Double, x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) =
            b.grid(1, 1, hint = { _, _, _ -> out }, tag = { _, _ -> EMBLEM }) { i, j ->
                val (px, py) = when (j * 2 + i) { 0 -> x0 to y0; 1 -> x1 to y1; 3 -> x2 to y2; else -> x3 to y3 }
                at(px * size, py * size)
            }
        val h = 0.36
        bar(-0.46, -h, -0.32, -h, -0.16, h, -0.30, h)
        bar(0.16, -h, 0.30, -h, 0.46, h, 0.32, h)
        bar(-0.31, -0.06, 0.30, 0.0, 0.30, 0.09, -0.31, 0.03)
    }

    private fun greenhouse(skin: Skin, patch: Patch, side: Int) {
        val name = if (side > 0) "LEFT" else "RIGHT"
        var rest = patch
        val onSide = { p: Vec3 -> SantaFeBody.sideFace(p) }

        // 옆 창 띠: 검은 필러 바탕에 앞문·뒷문·쿼터 유리
        val framed = rest.carve(onSide, { OPENING.at(it.x, it.z) })
        rest = framed.keep
        var window = framed.drop
        window = skin.inset(window, glass("${name}_ROW1"), 0.004, PILLAR, { FRONT_GLASS.at(it.x, it.z) })
        window = skin.inset(window, glass("${name}_ROW2"), 0.004, PILLAR, { REAR_GLASS.at(it.x, it.z) })
        window = skin.inset(window, glass("${name}_QUARTER"), 0.004, PILLAR, { QUARTER.at(it.x, it.z) })
        skin.add(window, PILLAR)

        // 윗면: 앞유리(검은 A필러 사이), 지붕(차체색 + 유리 지붕), 뒷유리
        val top = { p: Vec3 -> -onSide(p) }
        // A필러: 앞유리 양옆 검은 띠
        rest = skin.paint(rest, PILLAR, top, { 2.17 - it.x }, { abs(it.y) - wsHalf(it.z) })
        val ws = rest.carve(top, { 2.17 - it.x }, { wsHalf(it.z) - abs(it.y) })
        rest = ws.keep
        ws.bevel(25.0)
        skin.wall(ws, PILLAR, 0.004)
        skin.add(ws.drop, glass("WINDSHIELD"), 0.004)
        // 뒷유리: 거의 선 면, 위·옆은 차체색 테두리
        val back = rest.carve(top, { it.x - 4.60 }, { 0.775 - (it.z - 1.2) * 0.20 - abs(it.y) }, { it.z - 1.205 }, { 1.612 - it.z })
        rest = back.keep
        back.bevel(25.0)
        skin.wall(back, PILLAR, 0.004)
        skin.add(back.drop, glass("REAR_GLASS"), 0.004)
        // 유리 지붕 6구역(검은 판 한 장처럼, 앞뒤 끝에 차체색 지붕)
        var roofBand = rest
        for (row in 0 until RoofGlass.ROWS) {
            val n0 = roofFront + (roofRear - roofFront) * row / RoofGlass.ROWS
            val n1 = roofFront + (roofRear - roofFront) * (row + 1) / RoofGlass.ROWS
            roofBand = skin.paint(roofBand, roof(RoofZone.entries[row]), top, { it.x - n0 }, { n1 - it.x }, { roofGlass.halfWidth - abs(it.y) })
        }
        skin.add(roofBand, BODY_TOP)
    }

    /** 앞유리 반폭: 아래 0.79 → 위 0.70. */
    private fun wsHalf(z: Double) = 0.79 - (z - 1.17) / (1.66 - 1.17) * 0.09

    // ---------- 차체 마감 ----------
    private const val GAP = 0.0017
    private const val DEEP = 0.007

    // 앞모습(y–z, 반쪽)
    private const val BAND_BOTTOM = 0.800
    private const val BAND_TOP = 0.965

    // 옆모습 패널 선
    private val FRONT_DOOR_LINE = Path2.smooth(false, 4, 1.520, 1.215, 1.525, 0.900, 1.540, 0.420)
    private val DOOR_SPLIT = Path2.smooth(false, 4, 2.595, 1.215, 2.600, 0.900, 2.605, 0.420)
    private val REAR_DOOR_LINE = Path2.smooth(false, 4, 3.590, 1.215, 3.588, 1.000, 3.585, 0.830)
    private val FRONT_HANDLE = Convex(0.008, 2.30, 1.075, 2.48, 1.075, 2.48, 1.097, 2.30, 1.097)
    private val REAR_HANDLE = Convex(0.008, 3.36, 1.080, 3.53, 1.080, 3.53, 1.102, 3.36, 1.102)
    private val FUEL_DOOR = Convex(0.03, 4.02, 1.020, 4.20, 1.020, 4.20, 1.150, 4.02, 1.150)
    private val HOOD_SIDE = Path2.smooth(false, 4, 0.10, 0.880, 0.70, 0.890, 1.30, 0.895)

    private fun body(skin: Skin, patch: Patch, side: Int) {
        var rest = patch
        val onSide = { p: Vec3 -> abs(p.y) - 0.60 }
        val front = { p: Vec3 -> 0.12 - p.x }
        val rear = { p: Vec3 -> p.x - 4.70 }

        // 휠 아치: 안으로 접힌 턱, 둘레 클래딩(각진 띠 7 cm)
        val arches = rest.split { SantaFeBody.arch(it) }
        skin.wall(arches, UNDER, 0.04)
        rest = arches.keep
        rest = skin.paint(rest, CLAD, onSide, { 0.122 - SantaFeBody.arch(it) }, { it.z - 0.22 })

        // 로커: 문 아래 검은 띠(앞뒤 아치 사이) + 앞뒤 범퍼 아랫단
        // 문 아래 클래딩 속 새틴 장식 띠
        rest = skin.paint(rest, GARNISH_TAG, onSide, { it.x - 1.57 }, { 3.12 - it.x }, { it.z - 0.452 }, { 0.484 - it.z })
        rest = skin.paint(rest, CLAD, onSide, { 0.505 - it.z })
        rest = skin.paint(rest, CLAD, { 0.30 - it.x }, { 0.250 - it.z })
        // 뒤 범퍼 검은 아랫단 속: 가는 램프(반사판), 번호판 자리, 새틴 스키드
        rest = skin.inset(rest, REFLEX, 0.002, TRIM, rear, { abs(it.y) - 0.42 }, { 0.86 - abs(it.y) }, { it.z - 0.462 }, { 0.505 - it.z })
        rest = skin.paint(rest, GARNISH_TAG, rear, { 0.56 - abs(it.y) }, { it.z - 0.300 }, { 0.336 - it.z })
        rest = skin.paint(rest, CLAD, { it.x - 4.45 }, { 0.522 - it.z })
        // 뒷유리 아래 턱(검정)
        rest = skin.paint(rest, TRIM, { it.x - 4.72 }, { it.z - 1.192 }, { 0.83 - abs(it.y) })

        // 벨트 몰딩: 창 아래 검은 띠(차체와 온실이 만나는 이음을 덮는다)
        rest = skin.paint(rest, TRIM, onSide, { it.x - 1.48 }, { 4.36 - it.x }, { it.z - 1.188 })

        // 카울: 앞유리 아래 검은 띠
        rest = skin.paint(rest, TRIM, { 1.40 - it.x }, { it.x - 1.18 }, { 0.82 - abs(it.y) }, { 0.03 + SantaFeBody.greenhouse.at(it.x, it.y, it.z) })

        // 앞(실차 정면 사진 기준, 반쪽 y–z):
        //  위 검은 띠 0.855–1.000: 가운데 마름모 격자 그릴(|y|<0.58), 바깥 헤드램프(0.58–0.835).
        //  H 주간주행등: 띠 위 끝을 가로지르는 선(0.990–1.000) + 바깥 끝 세로 막대(0.838–0.856).
        //  범퍼: 가운데 검은 가로 막대(0.655–0.700), 번호판(0.535–0.645), 모서리 검은 [ 자, 아래 큰 격자 그릴(0.335–0.520), 새틴 스키드.
        rest = skin.inset(rest, DRL, 0.002, TRIM, front, { it.z - (BAND_TOP - 0.010) }, { BAND_TOP - it.z }, { 0.838 - abs(it.y) })
        rest = skin.inset(rest, DRL, 0.002, TRIM, { 0.30 - it.x }, { abs(it.y) - 0.840 }, { 0.856 - abs(it.y) }, { it.z - (BAND_BOTTOM + 0.008) }, { BAND_TOP - it.z })
        rest = skin.paint(rest, TRIM, { 0.32 - it.x }, { 0.866 - abs(it.y) }, { it.z - (BAND_BOTTOM - 0.004) }, { BAND_TOP + 0.008 - it.z }, { abs(it.y) - 0.835 })
        // 헤드램프: 짙은 렌즈 안에 가로 LED 줄 두 개와 프로젝터 칸 셋(크롬 테)
        rest = skin.inset(rest, HEADLAMP, 0.006, TRIM, front, { abs(it.y) - 0.588 }, { 0.832 - abs(it.y) }, { it.z - (BAND_BOTTOM + 0.006) }, { BAND_TOP - 0.016 - it.z })
        val grille = rest.carve(front, { 0.580 - abs(it.y) }, { it.z - (BAND_BOTTOM + 0.006) }, { BAND_TOP - 0.016 - it.z })
        grille.bevel(35.0)
        skin.wall(grille, TRIM, 0.030)
        skin.add(grille.drop, GRILLE, 0.030)
        rest = grille.keep
        rest = skin.paint(rest, TRIM, front, { 0.866 - abs(it.y) }, { it.z - (BAND_BOTTOM - 0.004) }, { BAND_TOP - 0.012 - it.z })

        // 범퍼: 넓은 검은 가로 막대(0.545–0.675), 모서리 검은 [ 자(바깥 세로 + 위아래 턱)
        rest = skin.paint(rest, TRIM, front, { 0.660 - abs(it.y) }, { it.z - 0.545 }, { 0.675 - it.z })
        rest = skin.paint(rest, TRIM, { 0.20 - it.x }, { abs(it.y) - 0.775 }, { 0.822 - abs(it.y) }, { it.z - 0.335 }, { 0.620 - it.z })
        rest = skin.paint(rest, TRIM, front, { abs(it.y) - 0.715 }, { 0.822 - abs(it.y) }, { it.z - 0.585 }, { 0.620 - it.z })
        rest = skin.paint(rest, TRIM, front, { abs(it.y) - 0.715 }, { 0.822 - abs(it.y) }, { it.z - 0.335 }, { 0.370 - it.z })
        // 아래 그릴(넓은 격자), 검은 테, 새틴 스키드
        val low = rest.carve(front, { 0.640 - abs(it.y) }, { it.z - 0.265 }, { 0.445 - it.z })
        low.bevel(35.0)
        skin.wall(low, TRIM, 0.028)
        skin.add(low.drop, GRILLE, 0.028)
        rest = low.keep
        rest = skin.paint(rest, GARNISH_TAG, front, { 0.60 - abs(it.y) }, { it.z - 0.222 }, { 0.256 - it.z })
        rest = skin.paint(rest, TRIM, front, { 0.675 - abs(it.y) }, { it.z - 0.250 }, { 0.462 - it.z })

        // 뒤: 낮게 달린 H 후미등(0.645–0.780): 짙은 붉은 렌즈 안에 양 끝 세로 + 가로 줄이 켜진다. 가운데는 검은 띠
        rest = skin.paint(rest, REAR_LAMP, rear, { abs(it.y) - 0.378 }, { 0.440 - abs(it.y) }, { it.z - 0.662 }, { 0.763 - it.z })
        rest = skin.paint(rest, REAR_LAMP, rear, { abs(it.y) - 0.795 }, { 0.862 - abs(it.y) }, { it.z - 0.662 }, { 0.763 - it.z })
        rest = skin.paint(rest, REAR_LAMP, rear, { abs(it.y) - 0.440 }, { 0.795 - abs(it.y) }, { it.z - 0.704 }, { 0.721 - it.z })
        rest = skin.inset(rest, TAIL_LENS, 0.002, TRIM, rear, { abs(it.y) - 0.360 }, { it.z - 0.645 }, { 0.780 - it.z })
        rest = skin.inset(rest, TAIL_LENS, 0.002, TRIM, { it.x - 4.58 }, { abs(it.y) - 0.86 }, { it.z - 0.645 }, { 0.780 - it.z })
        rest = skin.paint(rest, TRIM, rear, { 0.360 - abs(it.y) }, { it.z - 0.650 }, { 0.775 - it.z })

        // 도어 핸들, 주유구, 패널 틈
        rest = skin.inset(rest, CHROME, 0.0015, GAP_TAG, onSide, { FRONT_HANDLE.at(it.x, it.z) })
        rest = skin.inset(rest, CHROME, 0.0015, GAP_TAG, onSide, { REAR_HANDLE.at(it.x, it.z) })
        fun groove(vararg zone: (Vec3) -> Double, signed: (Vec3) -> Double) {
            rest = skin.groove(rest, GAP_TAG, GAP, 0.0035, DEEP, arrayOf(*zone), signed)
        }
        val sideZone = { p: Vec3 -> abs(p.y) - (SantaFeBody.sideY(p.x, p.z) - 0.10) }
        fun sideLine(path: Path2, n0: Double, n1: Double) =
            groove(sideZone, { 1.20 - it.z }, { it.z - 0.42 }, { it.x - n0 }, { n1 - it.x }) { path.signed(it.x, it.z) }
        sideLine(FRONT_DOOR_LINE, 1.45, 1.60)
        sideLine(DOOR_SPLIT, 2.52, 2.68)
        sideLine(REAR_DOOR_LINE, 3.20, 3.66)
        if (side > 0) groove(sideZone, { it.x - 3.95 }, { 4.27 - it.x }) { FUEL_DOOR.at(it.x, it.z) }
        // 보닛 옆 끝선(평면), 테일게이트 아래 끝
        groove({ 1.30 - it.x }, { it.x - 0.05 }, { it.z - 1.0 }, { abs(it.y) - 0.80 }) { HOOD_SIDE.signed(it.x, abs(it.y)) }
        groove(rear, { 0.88 - abs(it.y) }) { (0.618 - it.z) * 0.8 }

        skin.add(rest, BODY)
    }

}
