package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofGlass
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** 더 뉴 그랜저 외장색. 색 값은 공식 360° 사진의 문짝 면에서 뽑았다. */
enum class Paint(val code: String, val label: String, val rgb: Int, val matte: Boolean = false) {
    ARTISANAL_BURGUNDY("WBP", "아티스널 버건디 펄", 0x451F1F),
    SERENITY_WHITE("W6H", "세레니티 화이트 펄", 0xDAD7D3),
    AERO_SILVER("T4A", "에어로 실버 메탈릭", 0x9A9999),
    TRANSMISSION_BLUE("NY9", "트랜스미션 블루 펄", 0x464C58),
    NOCTURNE_GRAY("T2G", "녹턴 그레이 메탈릭", 0x2C2D2E),
    BIOPHILIC_BLUE("XB9", "바이오필릭 블루 펄", 0x141826),
    ABYSS_BLACK("A2B", "어비스 블랙 펄", 0x141517),
    TRANSMISSION_BLUE_MATTE("M7D", "트랜스미션 블루 매트", 0x4A505C, true),
    NOCTURNE_GRAY_MATTE("T9M", "녹턴 그레이 매트", 0x2E2F30, true),
    ARTISANAL_BURGUNDY_MATTE("WBM", "아티스널 버건디 매트", 0x451F1E, true);

    companion object {
        val DEFAULT = ARTISANAL_BURGUNDY
        fun byCode(code: String?): Paint = entries.firstOrNull { it.code == code } ?: DEFAULT
    }
}

/**
 * 더 뉴 그랜저(GN11, 27FL)의 외관과 실내를 코드로 만든 3D 모델.
 *
 * 좌표는 [com.example.hyundai_sun.cabin.VehicleGeometry]와 같다: x 앞(+), y 왼쪽(+), z 위(+), m, x=0은 1열 눈 위치.
 * 옆모습 윤곽(지붕선, 벨트라인, 창 경계, 바퀴 위치)은 공식 360° 사진의 정측면 프레임에서 잰 값이다.
 * 아래 형상 함수의 n은 앞 범퍼 끝에서 뒤로 잰 거리(m)다.
 */
object GrandeurModel {

    const val LENGTH = 5.035
    const val NOSE_X = 2.45
    const val WHEEL_RADIUS = 0.35
    const val FRONT_AXLE_N = 0.93
    const val REAR_AXLE_N = 3.825
    private const val ARCH_R = 0.395
    private const val AXLE_Z = 0.35
    private const val TRACK_Y = 0.805

    /** 유리창 시작과 끝 (n). */
    private const val COWL = 1.39
    private const val DECK = 4.56
    private const val SIDE_GLASS_FRONT = 1.62
    private const val B_PILLAR_FRONT = 2.70
    private const val B_PILLAR_REAR = 2.81
    private const val REAR_DOOR_GLASS_END = 3.55
    private const val QUARTER_FRONT = 3.60
    private const val QUARTER_END = 4.22
    private const val WINDSHIELD_FRONT = 1.44
    private const val WINDSHIELD_REAR = 2.17
    private const val REAR_GLASS_FRONT = 3.78
    private const val REAR_GLASS_REAR = 4.52

    // ---------- 재질 ----------
    private const val LEATHER = 0x7A5238
    private const val LEATHER_DARK = 0x4A3226
    private const val DARK = 0x1E1B1A
    private const val WOOD = 0x8E6B4A
    private const val HEADLINER = 0xD2CBC0

    private val BODY = Tag("body", Material(Kind.PAINT, 0x451F1F, inside = LEATHER_DARK))
    private val BODY_TOP = Tag("body:top", Material(Kind.PAINT, 0x451F1F, inside = HEADLINER))
    private val UNDER = Tag("under", Material(Kind.MATTE, 0x0B0B0C))
    private val TRIM = Tag("trim", Material(Kind.GLOSS, 0x0E0E10, inside = LEATHER_DARK))
    private val PILLAR = Tag("pillar", Material(Kind.GLOSS, 0x09090A, inside = HEADLINER))
    private val CHROME = Tag("chrome", Material(Kind.METAL, 0xC4C8CC))
    private val GRILLE = Tag("grille", Material(Kind.GLOSS, 0x08080A))
    private val DRL = Tag("lamp:drl", Material(Kind.LIGHT, 0xFFFFFF))
    private val HEADLAMP = Tag("lamp:head", Material(Kind.LIGHT, 0xDDE9F5))
    private val REAR_LAMP = Tag("lamp:rear", Material(Kind.LIGHT, 0xE5101C))
    private val PLATE = Tag("plate", Material(Kind.MATTE, 0xEFEFEC))
    private val TIRE = Tag("tire", Material(Kind.MATTE, 0x121213))
    private val RIM_DARK = Tag("rim:dark", Material(Kind.GLOSS, 0x101012))
    private val RIM = Tag("rim", Material(Kind.METAL, 0xD0D3D6))

    private fun glass(name: String) = Tag("glass:$name", Material(Kind.GLASS, 0x0E1418, alpha = 0.72f))
    private fun roof(zone: RoofZone) = Tag("roof:${zone.name}", Material(Kind.GLASS, 0x0A0E11, alpha = 0.72f))
    private fun interior(name: String, color: Int, kind: Kind = Kind.MATTE) = Tag("in:$name", Material(kind, color))

    /** 한 번만 만든다. */
    val model: Model3D by lazy { build() }

    // ---------- 옆모습 곡선 ----------
    private class Curve(private vararg val p: Double) {
        private val count = p.size / 2
        private fun x(i: Int) = p[2 * i]
        private fun y(i: Int) = p[2 * i + 1]
        private fun slope(i: Int) = when (i) {
            0 -> (y(1) - y(0)) / (x(1) - x(0))
            count - 1 -> (y(i) - y(i - 1)) / (x(i) - x(i - 1))
            else -> (y(i + 1) - y(i - 1)) / (x(i + 1) - x(i - 1))
        }

        operator fun invoke(t: Double): Double {
            if (t <= x(0)) return y(0)
            if (t >= x(count - 1)) return y(count - 1)
            var i = 0
            while (x(i + 1) < t) i++
            val h = x(i + 1) - x(i)
            val s = (t - x(i)) / h
            val s2 = s * s
            val s3 = s2 * s
            return (2 * s3 - 3 * s2 + 1) * y(i) + (s3 - 2 * s2 + s) * h * slope(i) +
                (-2 * s3 + 3 * s2) * y(i + 1) + (s3 - s2) * h * slope(i + 1)
        }
    }

    /** 옆에서 본 윗선: 보닛, 앞유리, 지붕, 뒷유리, 트렁크. */
    private val TOP = Curve(
        0.0, 0.775, 0.045, 0.795, 0.126, 0.822, 0.252, 0.896, 0.378, 0.938, 0.504, 0.969, 0.629, 0.994, 0.755, 1.018,
        0.881, 1.030, 1.007, 1.043, 1.133, 1.055, 1.259, 1.061, 1.385, 1.055, 1.51, 1.098, 1.636, 1.159, 1.762, 1.221,
        1.888, 1.282, 2.014, 1.337, 2.14, 1.386, 2.266, 1.423, 2.392, 1.441, 2.518, 1.454, 2.643, 1.46, 2.895, 1.46,
        3.021, 1.454, 3.147, 1.448, 3.273, 1.441, 3.399, 1.435, 3.524, 1.417, 3.65, 1.399, 3.776, 1.374, 3.902, 1.331,
        4.028, 1.288, 4.154, 1.245, 4.28, 1.202, 4.406, 1.153, 4.532, 1.104, 4.657, 1.061, 4.783, 1.030, 4.909, 1.024,
        5.035, 0.995,
    )

    /** 어깨선: 옆면이 윗면으로 꺾이는 높이. 실내 구간에서는 벨트라인(옆창 아래 끝). */
    private val SHOULDER = Curve(
        0.0, 0.76, 0.126, 0.80, 0.5, 0.93, 1.0, 1.00, 1.39, 1.022, 1.7, 1.04, 2.7, 1.05, 3.6, 1.065, 4.2, 1.075,
        4.56, 1.07, 4.8, 1.01, 5.035, 0.965,
    )

    private fun superEllipse(u: Double, p: Double) = (1 - (1 - u).coerceIn(0.0, 1.0).pow(p)).pow(1 / p)

    /** 위에서 본 반폭. 앞뒤 끝은 둥글게 오므린다. */
    private fun halfWidth(n: Double): Double {
        val base = 0.94 - 0.03 * ((n - 2.7) / 2.7).pow(2)
        val front = if (n < 1.1) superEllipse(n / 1.1, 3.2) else 1.0
        val rear = if (LENGTH - n < 0.6) superEllipse((LENGTH - n) / 0.6, 4.5) else 1.0
        return base * front * rear
    }

    private fun bottomZ(n: Double): Double =
        0.22 + (if (n < 0.6) 0.06 * (1 - n / 0.6).pow(2) else 0.0) + (if (n > 4.2) 0.12 * ((n - 4.2) / 0.835).pow(2) else 0.0)

    /** 바퀴 자리(휠 아치)의 윗선. 아치 밖이면 null. */
    private fun archZ(n: Double): Double? {
        for (axle in doubleArrayOf(FRONT_AXLE_N, REAR_AXLE_N)) {
            val d = n - axle
            if (abs(d) <= ARCH_R) return AXLE_Z + sqrt(ARCH_R * ARCH_R - d * d)
        }
        return null
    }

    /** 높이 z에서 옆면의 반폭. 허리께가 가장 넓고 위아래로 살짝 오므라든다. */
    private fun sideY(n: Double, z: Double): Double {
        val zb = bottomZ(n)
        val q = ((z - zb) / (SHOULDER(n) - zb)).coerceIn(0.0, 1.0)
        return halfWidth(n) * (1 - 0.05 * ((q - 0.45) / 0.55).pow(2))
    }

    /** 차량 좌표로. 앞 얼굴은 아래로 갈수록 뒤로 물러나고(샤크 노즈), 뒤 범퍼 아랫단은 안으로 말려 들어간다. */
    private fun v(n: Double, y: Double, z: Double): Vec3 {
        var m = n
        if (n < 0.5 && z < 0.70) m += 0.09 * ((0.70 - z) / 0.42).coerceIn(0.0, 1.0).pow(1.4) * (1 - n / 0.5).pow(2)
        if (n > LENGTH - 0.5 && z < 0.88) m -= 0.07 * ((0.88 - z) / 0.6).coerceIn(0.0, 1.0).pow(1.4) * (1 - (LENGTH - n) / 0.5).pow(2)
        return Vec3(NOSE_X - m, y, z)
    }

    // ---------- 유리 온실(벨트라인 위) ----------
    private const val GH_POWER = 4.5
    private fun ghBase(n: Double) = sideY(n, SHOULDER(n) - 0.025) - 0.055
    private fun ghHeight(n: Double) = max(TOP(n) - SHOULDER(n), 0.004)
    private fun ghLean(n: Double) = 0.14 * min(1.0, ghHeight(n) / 0.38)
    private fun ghY(n: Double, t: Double) = (ghBase(n) - ghLean(n) * t) * (1 - t.pow(GH_POWER)).pow(1 / GH_POWER)
    private fun ghZ(n: Double, t: Double) = SHOULDER(n) + ghHeight(n) * t

    /** 반폭 y가 되는 높이 비율 t. */
    private fun ghT(n: Double, y: Double): Double {
        var lo = 0.0
        var hi = 1.0
        repeat(40) {
            val mid = (lo + hi) / 2
            if (ghY(n, mid) > y) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    private val GH_SIDE_T = doubleArrayOf(0.0, 0.03, 0.22, 0.42, 0.62, 0.80, 0.85, 0.90, 0.94)
    private val GH_TOP_Y = doubleArrayOf(0.50, 0.40, 0.30, 0.20, 0.10, 0.0)

    private fun ghRing(n: Double): DoubleArray {
        val edge = ghY(n, 0.94)
        return DoubleArray(GH_SIDE_T.size + GH_TOP_Y.size) { k ->
            if (k < GH_SIDE_T.size) GH_SIDE_T[k] else ghT(n, min(GH_TOP_Y[k - GH_SIDE_T.size], edge * 0.985))
        }
    }

    // ---------- 차체 아래쪽 단면 ----------
    private const val RING = 18

    private fun bodyRing(n: Double, cabin: Boolean): Array<DoubleArray> {
        val w = halfWidth(n)
        val zb = bottomZ(n)
        val arch = archZ(n)
        val zl = if (arch != null) max(zb, arch) else zb
        val zs = SHOULDER(n)
        val zt = TOP(n)
        val rr = min(0.05, w * 0.3)
        val sr = min(0.025, w * 0.2)
        val zTrim = if (arch != null) zl + rr + 0.015 else zl + 0.12
        val zSideTop = zs - sr
        val wl = sideY(n, zl + rr)
        val out = Array(RING) { DoubleArray(2) }
        fun set(i: Int, y: Double, z: Double) { out[i][0] = y; out[i][1] = z }
        set(0, 0.0, zl)
        set(1, (wl - rr) * 0.5, zl)
        set(2, wl - rr, zl)
        set(3, wl - rr + rr * 0.7071, zl + rr - rr * 0.7071)
        set(4, wl, zl + rr)
        set(5, sideY(n, zTrim), zTrim)
        val f = doubleArrayOf(0.2, 0.45, 0.7, 0.88, 1.0)
        for (k in 0..4) {
            val z = zTrim + (zSideTop - zTrim) * f[k]
            set(6 + k, sideY(n, z), z)
        }
        val wt = sideY(n, zSideTop)
        set(11, wt - sr + sr * 0.7071, zs - sr + sr * 0.7071)
        val y1 = wt - sr
        set(12, y1, zs)
        for (k in 1..5) {
            val t = k / 5.0
            if (cabin) set(12 + k, y1 - 0.03 * t, zs)
            else {
                val y = y1 * (1 - t)
                set(12 + k, y, if (y1 < 1e-9) zt else zs + (zt - zs) * (1 - (y / y1).pow(2.4)))
            }
        }
        return out
    }

    /** 사이를 step 이하로 채운 정렬된 값 목록. */
    private fun fill(keys: List<Double>, step: Double): List<Double> {
        val sorted = keys.sorted().fold(ArrayList<Double>()) { acc, k -> if (acc.isEmpty() || k - acc.last() > 1e-6) acc.add(k); acc }
        val out = ArrayList<Double>()
        for (i in 0 until sorted.size - 1) {
            val a = sorted[i]
            val b = sorted[i + 1]
            val parts = max(1, ceil((b - a) / step - 1e-9).toInt())
            for (k in 0 until parts) out.add(a + (b - a) * k / parts)
        }
        out.add(sorted.last())
        return out
    }

    private fun build(): Model3D {
        val b = MeshBuilder()
        body(b)
        greenhouse(b)
        faces(b)
        val wheels = wheels(b)
        mirrors(b)
        interior(b)
        return b.build(wheels)
    }

    private fun bodyHint(p: Vec3) = Vec3(p.x - p.x.coerceIn(-1.9, 1.8), p.y, p.z - 0.62)

    private fun body(b: MeshBuilder) {
        val ends = listOf(0.0, 0.004, 0.012, 0.03, 0.06, 0.1, 0.16)
        val archKeys = listOf(FRONT_AXLE_N, REAR_AXLE_N).flatMap { a ->
            listOf(0.0, ARCH_R - 0.07, ARCH_R - 0.03, ARCH_R - 0.01, ARCH_R, ARCH_R + 0.012).flatMap { listOf(a - it, a + it) }
        }
        val keys = ends + ends.map { LENGTH - it } + archKeys + listOf(COWL, DECK)
        // 실내 구간은 위가 열린 통, 보닛·트렁크는 닫힌 단면. 경계에서는 같은 자리에 단면을 둘 둔다.
        val stations = ArrayList<Pair<Double, Boolean>>()
        for (n in fill(keys, 0.05)) {
            when {
                abs(n - COWL) < 1e-6 -> { stations.add(n to false); stations.add(n to true) }
                abs(n - DECK) < 1e-6 -> { stations.add(n to true); stations.add(n to false) }
                else -> stations.add(n to (n > COWL && n < DECK))
            }
        }
        val rings = stations.map { (n, cabin) -> bodyRing(n, cabin) }
        for (side in intArrayOf(1, -1)) {
            b.grid(
                stations.size - 1, RING - 1,
                hint = { _, _, p -> bodyHint(p) },
                tag = { i, j ->
                    val inArch = archZ((stations[i].first + stations[i + 1].first) / 2) != null
                    when {
                        j < 2 -> UNDER
                        j < 5 -> if (inArch) UNDER else TRIM
                        else -> BODY
                    }
                },
            ) { i, j -> v(stations[i].first, side * rings[i][j][0], rings[i][j][1]) }
            // 바퀴 뒤쪽 벽
            for (axle in doubleArrayOf(FRONT_AXLE_N, REAR_AXLE_N)) {
                val y = side * 0.60
                b.quad(UNDER, v(axle - ARCH_R, y, 0.22), v(axle + ARCH_R, y, 0.22), v(axle + ARCH_R, y, 0.78), v(axle - ARCH_R, y, 0.78), Vec3(0.0, side.toDouble(), 0.0))
            }
        }
    }

    private fun greenhouse(b: MeshBuilder) {
        val roofGlass = VehicleGeometries.GRANDEUR.roofGlass!!
        val roofFront = NOSE_X - roofGlass.frontX
        val roofRear = NOSE_X - roofGlass.rearX
        val roofRows = (0..RoofGlass.ROWS).map { roofFront + (roofRear - roofFront) * it / RoofGlass.ROWS }
        val keys = listOf(
            COWL, WINDSHIELD_FRONT, SIDE_GLASS_FRONT, WINDSHIELD_REAR, B_PILLAR_FRONT, B_PILLAR_REAR, REAR_DOOR_GLASS_END,
            QUARTER_FRONT, REAR_GLASS_FRONT, QUARTER_END, REAR_GLASS_REAR, DECK,
        ) + roofRows
        val stations = fill(keys, 0.045)
        val rings = stations.map { ghRing(it) }
        val rows = GH_SIDE_T.size + GH_TOP_Y.size - 1
        for (side in intArrayOf(1, -1)) {
            val left = side > 0
            val sideName = if (left) "LEFT" else "RIGHT"
            val row1 = glass("${sideName}_ROW1")
            val row2 = glass("${sideName}_ROW2")
            val quarter = glass("${sideName}_QUARTER")
            val windshield = glass("WINDSHIELD")
            val rearGlass = glass("REAR_GLASS")
            b.grid(
                stations.size - 1, rows,
                hint = { _, _, p -> Vec3(0.0, p.y, p.z - 0.9) },
                tag = { i, j ->
                    val n = (stations[i] + stations[i + 1]) / 2
                    val inSide = n > SIDE_GLASS_FRONT && n < QUARTER_END
                    val inRoof = n > roofFront && n < roofRear
                    when {
                        j == 0 -> if (inSide) CHROME else BODY_TOP
                        j < 5 -> when {
                            !inSide -> BODY_TOP
                            n < B_PILLAR_FRONT -> row1
                            n < B_PILLAR_REAR -> PILLAR
                            n < REAR_DOOR_GLASS_END -> row2
                            n < QUARTER_FRONT -> PILLAR
                            else -> quarter
                        }
                        j < 7 -> BODY_TOP
                        n > WINDSHIELD_FRONT && n < WINDSHIELD_REAR -> windshield
                        n > REAR_GLASS_FRONT && n < REAR_GLASS_REAR -> rearGlass
                        n < WINDSHIELD_REAR || n > REAR_GLASS_FRONT -> BODY_TOP
                        !inRoof || j < 9 -> PILLAR
                        else -> {
                            val row = roofRows.indexOfLast { it < n }.coerceIn(0, RoofGlass.ROWS - 1)
                            roof(RoofZone.entries.first { it.row == row && it.left == left })
                        }
                    }
                },
            ) { i, j -> v(stations[i], side * ghY(stations[i], rings[i][j]), ghZ(stations[i], rings[i][j])) }
        }
    }

    /** 앞·뒤 얼굴에서 반폭 y, 높이 z인 점의 n. */
    private fun faceN(y: Double, z: Double, front: Boolean): Double {
        var lo = if (front) 0.0 else LENGTH - 0.6
        var hi = if (front) 1.1 else LENGTH
        repeat(40) {
            val mid = (lo + hi) / 2
            val wide = sideY(mid, z) > y
            if (wide == front) hi = mid else lo = mid
        }
        return (lo + hi) / 2
    }

    /** 앞·뒤 얼굴 위에 붙이는 판(램프, 그릴, 번호판). */
    private fun faceDecal(b: MeshBuilder, tag: Tag, y0: Double, y1: Double, z0: Double, z1: Double, front: Boolean, lift: Double = 0.006) {
        val ny = max(2, ceil((y1 - y0) / 0.04).toInt())
        val nz = max(1, ceil((z1 - z0) / 0.04).toInt())
        val out = if (front) 1.0 else -1.0
        b.grid(ny, nz, hint = { _, _, _ -> Vec3(out, 0.0, 0.0) }, tag = { _, _ -> tag }) { i, j ->
            val y = y0 + (y1 - y0) * i / ny
            val z = z0 + (z1 - z0) * j / nz
            v(faceN(abs(y), z, front) - out * lift, y, z)
        }
    }

    /** 옆면 위에 붙이는 판(문 손잡이, 문 선). */
    private fun sideDecal(b: MeshBuilder, tag: Tag, n0: Double, n1: Double, z0: Double, z1: Double, side: Int) {
        val nn = max(1, ceil((n1 - n0) / 0.05).toInt())
        val nz = max(1, ceil((z1 - z0) / 0.05).toInt())
        b.grid(nn, nz, hint = { _, _, _ -> Vec3(0.0, side.toDouble(), 0.0) }, tag = { _, _ -> tag }) { i, j ->
            val n = n0 + (n1 - n0) * i / nn
            val z = z0 + (z1 - z0) * j / nz
            v(n, side * (sideY(n, z) + 0.004), z)
        }
    }

    private fun faces(b: MeshBuilder) {
        // 앞: 전폭 주간주행등(심리스 호라이즌 램프), 그 아래 그릴과 멀티셀 헤드램프
        faceDecal(b, DRL, -0.86, 0.86, 0.700, 0.726, front = true)
        faceDecal(b, GRILLE, -0.80, 0.80, 0.335, 0.655, front = true)
        // 파라메트릭 그릴: 은색 마름모 격자
        for (dir in intArrayOf(1, -1)) for (k in -22..22) {
            val start = k * 0.052
            b.grid(
                1, 8,
                hint = { _, _, _ -> Vec3(1.0, 0.0, 0.0) },
                tag = { _, j -> if (abs(start + dir * 0.30 * (j + 0.5) / 8) < 0.77) CHROME else null },
            ) { i, j ->
                val z = 0.345 + 0.30 * j / 8
                val y = start + dir * 0.30 * j / 8 + (if (i == 0) -0.0045 else 0.0045)
                v(faceN(abs(y), z, true) - 0.009, y, z)
            }
        }
        for (side in intArrayOf(1, -1)) {
            val a = side * 0.60
            val c = side * 0.79
            faceDecal(b, HEADLAMP, min(a, c), max(a, c), 0.555, 0.635, front = true, lift = 0.012)
        }
        faceDecal(b, PLATE, -0.26, 0.26, 0.43, 0.54, front = true, lift = 0.014)
        // 뒤: 전폭 슬림 리어 램프, 검은 범퍼 아랫단, 번호판
        faceDecal(b, REAR_LAMP, -0.86, 0.86, 0.895, 0.925, front = false)
        faceDecal(b, GRILLE, -0.74, 0.74, 0.345, 0.50, front = false)
        faceDecal(b, PLATE, -0.26, 0.26, 0.60, 0.71, front = false, lift = 0.008)
        // 옆: 문 선과 플러시 도어 핸들
        for (side in intArrayOf(1, -1)) {
            sideDecal(b, TRIM, 2.752, 2.758, 0.36, 1.03, side)
            sideDecal(b, TRIM, 1.640, 1.646, 0.36, 1.02, side)
            sideDecal(b, CHROME, 2.44, 2.62, 0.955, 0.975, side)
            sideDecal(b, CHROME, 3.36, 3.54, 0.970, 0.990, side)
        }
    }

    private fun wheels(b: MeshBuilder): Map<String, Vec3> {
        val centers = LinkedHashMap<String, Vec3>()
        val profile = arrayOf(
            doubleArrayOf(0.250, -0.110), doubleArrayOf(0.300, -0.124), doubleArrayOf(0.335, -0.118), doubleArrayOf(0.350, -0.075),
            doubleArrayOf(0.350, 0.075), doubleArrayOf(0.335, 0.118), doubleArrayOf(0.300, 0.124), doubleArrayOf(0.250, 0.110),
        )
        for ((axleName, axle) in listOf("F" to FRONT_AXLE_N, "R" to REAR_AXLE_N)) for (side in intArrayOf(1, -1)) {
            val name = "wheel:$axleName${if (side > 0) "L" else "R"}"
            val c = v(axle, side * TRACK_Y, AXLE_Z)
            centers[name] = c
            val tire = Tag("$name:tire", TIRE.material)
            val dark = Tag("$name:dark", RIM_DARK.material)
            val rim = Tag("$name:rim", RIM.material)
            fun at(r: Double, a: Double, w: Double) = Vec3(c.x + r * cos(a), c.y + w, c.z + r * sin(a))
            b.grid(44, profile.size - 1, hint = { _, _, p -> p - c }, tag = { _, _ -> tire }) { i, j ->
                at(profile[j][0], 2 * PI * i / 44, profile[j][1])
            }
            val out = Vec3(0.0, side.toDouble(), 0.0)
            val face = side * 0.100
            // 림 안쪽 통, 검은 바탕, 은색 테두리
            b.grid(44, 1, hint = { _, _, p -> Vec3(c.x - p.x, 0.0, c.z - p.z) }, tag = { _, _ -> dark }) { i, j ->
                at(0.250, 2 * PI * i / 44, if (j == 0) side * 0.110 else side * 0.02)
            }
            b.grid(44, 1, hint = { _, _, _ -> out }, tag = { _, _ -> dark }) { i, j -> at(if (j == 0) 0.0 else 0.250, 2 * PI * i / 44, side * 0.02) }
            b.grid(44, 1, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j -> at(if (j == 0) 0.232 else 0.252, 2 * PI * i / 44, side * 0.112) }
            // 터빈 멀티 스포크: 바깥으로 갈수록 넓어지고 한쪽으로 휜 날개
            val blades = 20
            for (k in 0 until blades) {
                val a0 = 2 * PI * k / blades
                b.grid(1, 6, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j ->
                    val t = j / 6.0
                    val r = 0.060 + 0.176 * t
                    val sweep = side * 0.30 * t * t
                    val half = 0.050 + 0.040 * t
                    at(r, a0 + sweep + (if (i == 0) -half else half), face + (if (i == 0) 0.0 else side * 0.012))
                }
            }
            b.grid(24, 1, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j -> at(if (j == 0) 0.0 else 0.062, 2 * PI * i / 24, face + side * 0.014) }
        }
        return centers
    }

    /** 모서리가 둥근 상자. xf로 기울이거나 옮긴다. */
    private fun rbox(b: MeshBuilder, tag: Tag, c: Vec3, hx: Double, hy: Double, hz: Double, e: Double = 0.4, xf: (Vec3) -> Vec3 = { it }) {
        val nu = 28
        val nv = 14
        fun sp(value: Double) = sign(value) * abs(value).pow(e)
        val centre = xf(c)
        b.grid(nu, nv, hint = { _, _, p -> p - centre }, tag = { _, _ -> tag }) { i, j ->
            val a = 2 * PI * i / nu
            val q = -PI / 2 + PI * j / nv
            xf(Vec3(c.x + hx * sp(cos(q)) * sp(cos(a)), c.y + hy * sp(cos(q)) * sp(sin(a)), c.z + hz * sp(sin(q))))
        }
    }

    private fun mirrors(b: MeshBuilder) {
        for (side in intArrayOf(1, -1)) {
            val y = side * (sideY(1.74, 1.06) + 0.085)
            rbox(b, BODY, v(1.74, y, 1.085), 0.085, 0.075, 0.055, e = 0.7)
            rbox(b, TRIM, v(1.72, side * (sideY(1.74, 1.04) + 0.01), 1.05), 0.03, 0.03, 0.02, e = 0.7)
        }
    }

    /** y축 둘레로 pivot을 중심으로 뒤로(−x 쪽으로) 눕힌다. */
    private fun recline(pivotX: Double, pivotZ: Double, deg: Double): (Vec3) -> Vec3 {
        val a = Math.toRadians(deg)
        val ca = cos(a)
        val sa = sin(a)
        return { p ->
            val dx = p.x - pivotX
            val dz = p.z - pivotZ
            Vec3(pivotX + dx * ca - dz * sa, p.y, pivotZ + dx * sa + dz * ca)
        }
    }

    private fun interior(b: MeshBuilder) {
        val g = VehicleGeometries.GRANDEUR
        val carpet = interior("floor", 0x24201E)
        val dark = interior("dark", DARK)
        val dashTop = interior("dash", 0x2A2321)
        val leather = interior("leather", LEATHER)
        val wood = interior("wood", WOOD, Kind.GLOSS)
        val up = Vec3(0.0, 0.0, 1.0)

        // 바닥, 격벽, 뒤 선반
        b.quad(carpet, Vec3(1.06, 0.86, 0.31), Vec3(1.06, -0.86, 0.31), Vec3(-2.05, -0.86, 0.31), Vec3(-2.05, 0.86, 0.31), up)
        b.quad(dark, Vec3(1.06, 0.84, 0.31), Vec3(1.06, -0.84, 0.31), Vec3(1.06, -0.84, 0.99), Vec3(1.06, 0.84, 0.99), Vec3(-1.0, 0.0, 0.0))
        b.quad(dark, Vec3(-1.36, 0.72, 1.03), Vec3(-1.36, -0.72, 1.03), Vec3(-2.04, -0.72, 1.05), Vec3(-2.04, 0.72, 1.05), up)
        b.quad(dark, Vec3(-1.36, 0.80, 0.31), Vec3(-1.36, -0.80, 0.31), Vec3(-1.36, -0.80, 1.03), Vec3(-1.36, 0.80, 1.03), Vec3(1.0, 0.0, 0.0))

        // 대시보드: 옆 단면을 폭 방향으로 뽑는다. 가운데 띠는 우드 그레인.
        val dash = arrayOf(
            doubleArrayOf(1.06, 0.990), doubleArrayOf(0.72, 1.005), doubleArrayOf(0.635, 0.985), doubleArrayOf(0.610, 0.940),
            doubleArrayOf(0.615, 0.870), doubleArrayOf(0.640, 0.800), doubleArrayOf(0.700, 0.620), doubleArrayOf(0.860, 0.400),
        )
        b.grid(
            24, dash.size - 1,
            hint = { _, _, _ -> Vec3(-1.0, 0.0, 0.7) },
            tag = { _, j -> when (j) { 0, 1, 2 -> dashTop; 3 -> wood; else -> leather } },
        ) { i, j -> Vec3(dash[j][0], 0.84 - 1.68 * i / 24, dash[j][1]) }

        // 플레오스 커넥트 17인치 디스플레이(가로 0.376 × 세로 0.212 m)와 그 테두리
        val sx = 0.585
        val sw = 0.188
        val sz0 = 0.760
        val sz1 = 0.972
        rbox(b, interior("bezel", 0x050506, Kind.GLOSS), Vec3(sx + 0.012, 0.0, (sz0 + sz1) / 2), 0.010, sw + 0.008, (sz1 - sz0) / 2 + 0.008, e = 0.25)
        b.quad(
            Tag("screen", Material(Kind.SCREEN, 0xF4F5F7)),
            Vec3(sx, sw, sz1), Vec3(sx, -sw, sz1), Vec3(sx + 0.004, -sw, sz0), Vec3(sx + 0.004, sw, sz0), Vec3(-1.0, 0.0, 0.05),
        )
        // 9.9인치 슬림 디스플레이: 운전석 앞 대시보드 위
        rbox(b, interior("bezel", 0x050506, Kind.GLOSS), Vec3(0.722, 0.37, 1.030), 0.008, 0.130, 0.030, e = 0.25)
        b.quad(
            Tag("cluster", Material(Kind.SCREEN, 0x0A0C10)),
            Vec3(0.712, 0.495, 1.056), Vec3(0.712, 0.245, 1.056), Vec3(0.714, 0.245, 1.006), Vec3(0.714, 0.495, 1.006), Vec3(-1.0, 0.0, 0.05),
        )

        // 더블 D컷 스티어링 휠 (2스포크)
        val tilt = Math.toRadians(24.0)
        val centre = Vec3(0.40, 0.37, 0.90)
        val axis = Vec3(-cos(tilt), 0.0, sin(tilt))
        val e1 = Vec3(0.0, 1.0, 0.0)
        val e2 = Vec3(sin(tilt), 0.0, cos(tilt))
        val wheelTag = interior("wheel", 0x141212)
        fun rimCentre(a: Double) = centre + e1 * (0.190 * cos(a)) + e2 * (0.190 * sin(a)).coerceIn(-0.150, 0.165)
        b.grid(
            48, 10,
            hint = { i, _, p -> p - rimCentre(2 * PI * i / 48) },
            tag = { _, _ -> wheelTag },
        ) { i, j ->
            val a = 2 * PI * i / 48
            val q = 2 * PI * j / 10
            rimCentre(a) + (e1 * cos(a) + e2 * sin(a)) * (0.017 * cos(q)) + axis * (0.017 * sin(q))
        }
        val local: (Vec3) -> Vec3 = { p -> centre + axis * p.x + e1 * p.y + e2 * p.z }
        rbox(b, wheelTag, Vec3(-0.01, 0.0, 0.0), 0.028, 0.060, 0.048, xf = local)
        rbox(b, wheelTag, Vec3(0.0, 0.115, 0.0), 0.012, 0.070, 0.020, xf = local)
        rbox(b, wheelTag, Vec3(0.0, -0.115, 0.0), 0.012, 0.070, 0.020, xf = local)
        rbox(b, dark, Vec3(-0.11, 0.0, 0.0), 0.11, 0.035, 0.035, e = 0.8, xf = local)

        // 센터 콘솔과 암레스트
        rbox(b, dark, Vec3(0.05, 0.0, 0.46), 0.58, 0.115, 0.15, e = 0.3)
        rbox(b, leather, Vec3(-0.28, 0.0, 0.635), 0.22, 0.105, 0.035, e = 0.35)

        // 좌석: 방석, 등받이, 머리받침. 눈 위치에서 엉덩이 위치를 잡는다.
        for (seat in g.seats) {
            val eye = g.eyes.getValue(seat)
            val tag = Tag("seat:${seat.name}", Material(Kind.MATTE, LEATHER))
            val half = if (seat == Seat.REAR_CENTER) 0.150 else 0.245
            val hipX = eye.x + 0.10
            rbox(b, tag, Vec3(hipX + 0.13, eye.y, 0.425), 0.255, half, 0.075, e = 0.35)
            val lean = recline(hipX - 0.14, 0.47, 22.0)
            rbox(b, tag, Vec3(hipX - 0.14, eye.y, 0.775), 0.060, half * 0.96, 0.315, e = 0.35, xf = lean)
            rbox(b, tag, Vec3(hipX - 0.125, eye.y, 1.165), 0.045, half * 0.52, 0.085, e = 0.5, xf = lean)
        }

        // 2열 도어커튼과 뒷면 커튼 (닫았을 때만 그린다)
        val fabric = Material(Kind.MATTE, 0x34312F, alpha = 0.94f)
        for (side in intArrayOf(1, -1)) {
            val tag = Tag("curtain:${(if (side > 0) Curtain.REAR_LEFT_DOOR else Curtain.REAR_RIGHT_DOOR).name}", fabric)
            b.grid(14, 6, hint = { _, _, _ -> Vec3(0.0, side.toDouble(), 0.0) }, tag = { _, _ -> tag }) { i, j ->
                val n = B_PILLAR_REAR + 0.01 + (REAR_DOOR_GLASS_END - B_PILLAR_REAR - 0.02) * i / 14
                val t = 0.03 + 0.77 * j / 6
                v(n, side * (ghY(n, t) - 0.022), ghZ(n, t))
            }
        }
        val rearCurtain = Tag("curtain:${Curtain.REAR_GLASS.name}", fabric)
        b.grid(14, 12, hint = { _, _, _ -> Vec3(-0.5, 0.0, 1.0) }, tag = { _, _ -> rearCurtain }) { i, j ->
            val n = REAR_GLASS_FRONT + 0.01 + (REAR_GLASS_REAR - REAR_GLASS_FRONT - 0.02) * i / 14
            val y = 0.50 - 1.0 * j / 12
            v(n, y, ghZ(n, ghT(n, abs(y))) - 0.028)
        }

        // 선바이저: 내린 상태(FRONT)와 옆창으로 돌린 상태(SIDE). 권고가 있을 때만 그린다.
        val visor = Material(Kind.MATTE, 0xC9C2B7)
        for ((seat, side) in listOf(Seat.DRIVER to 1, Seat.PASSENGER to -1)) {
            val y = side * 0.37
            b.quad(
                Tag("visor:${seat.name}:FRONT", visor),
                Vec3(0.36, y + 0.20, 1.335), Vec3(0.36, y - 0.20, 1.335), Vec3(0.41, y - 0.20, 1.205), Vec3(0.41, y + 0.20, 1.205), Vec3(-1.0, 0.0, 0.3),
            )
            val ys = side * 0.585
            b.quad(
                Tag("visor:${seat.name}:SIDE", visor),
                Vec3(0.34, ys, 1.325), Vec3(-0.06, ys, 1.325), Vec3(-0.06, side * 0.625, 1.195), Vec3(0.34, side * 0.625, 1.195), Vec3(0.0, -side.toDouble(), 0.2),
            )
        }
    }
}
