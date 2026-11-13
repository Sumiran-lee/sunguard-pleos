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

/**
 * 그랜저(GN11, 27FL)의 외관과 실내를 코드로 만든 3D 모델.
 *
 * 좌표는 [com.example.hyundai_sun.cabin.VehicleGeometry]와 같다: x 앞(+), y 왼쪽(+), z 위(+), m, x=0은 1열 눈 위치.
 * 옆모습 윤곽(지붕선, 벨트라인, 창 경계, 바퀴 위치)은 공식 360° 사진의 정측면 프레임에서 잰 값이다.
 * 아래 형상 함수의 n은 앞 범퍼 끝에서 뒤로 잰 거리(m)다.
 */
object GrandeurModel {

    const val LENGTH = 5.035
    const val NOSE_X = 2.45
    const val WHEEL_RADIUS = GrandeurWheels.RADIUS
    const val FRONT_AXLE_N = GrandeurBody.FRONT_AXLE
    const val REAR_AXLE_N = GrandeurBody.REAR_AXLE
    private const val ARCH_R = 0.395
    private const val AXLE_Z = GrandeurBody.AXLE_Z
    private const val TRACK_Y = GrandeurBody.TRACK_Y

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
    // 실내 색은 렌더러가 고른 내장(Interior)으로 다시 칠한다. 여기 값은 기본(블랙 / 라이트 그레이 투톤)이다.
    private const val HEADLINER = 0xD8D5CF
    /** 탑승자 실루엣: 살짝 푸른 흰색. */
    private const val OCCUPANT = 0xF3F5F8
    private const val SEAT = 0xCBC8C2
    private const val UPPER = 0x1E1E20
    private const val LOWER = 0xC6C3BD

    private val BODY = Tag("body", Material(Kind.PAINT, 0xA3A5A7, inside = LOWER))
    private val BODY_TOP = Tag("body:top", Material(Kind.PAINT, 0xA3A5A7, inside = HEADLINER))
    private val UNDER = Tag("under", Material(Kind.MATTE, 0x0B0B0C))
    private val TRIM = Tag("trim", Material(Kind.GLOSS, 0x0E0E10, inside = LOWER))
    private val PILLAR = Tag("pillar", Material(Kind.GLOSS, 0x09090A, inside = HEADLINER))
    private val CHROME = Tag("chrome", Material(Kind.METAL, 0xC4C8CC))
    /** 옆창 위 크롬 테두리. 지붕과 함께 컷어웨이에서 숨긴다. */
    private val DLO = Tag("dlo", Material(Kind.METAL, 0xC4C8CC))
    private val GRILLE = Tag("grille", Material(Kind.GLOSS, 0x08080A))
    private val LATTICE = Tag("lattice", Material(Kind.SATIN, 0xD0D4D8))
    private val EMBLEM = Tag("emblem", Material(Kind.METAL, 0xD6D9DC))
    private val DRL = Tag("lamp:drl", Material(Kind.LIGHT, 0xFFFFFF))
    private val HEADLAMP = Tag("lamp:head", Material(Kind.LIGHT, 0x4E555D))
    private val REAR_LAMP = Tag("lamp:rear", Material(Kind.LIGHT, 0xE5101C))
    private val PLATE = Tag("plate", Material(Kind.MATTE, 0xEFEFEC))
    private val TIRE = Tag("tire", Material(Kind.RUBBER, 0x161618))
    private val RIM_DARK = Tag("rim:dark", Material(Kind.GLOSS, 0x101012))
    private val RIM = Tag("rim", Material(Kind.SATIN, 0x8E9297))
    private val DISC = Tag("disc", Material(Kind.METAL, 0x6A6C6F))

    private fun glass(name: String) = Tag("glass:$name", Material(Kind.GLASS, 0x0B1014, alpha = 0.86f))
    private fun roof(zone: RoofZone) = Tag("roof:${zone.name}", Material(Kind.GLASS, 0x07090B, alpha = 0.95f, inside = HEADLINER))
    private fun interior(name: String, color: Int, kind: Kind) = Tag("in:$name", Material(kind, color))

    /**
     * 한 번만 만든다(메시 + AO). 처음 만들 때 수 초 걸리므로 [prepareAsync]로 미리 만들고,
     * [useCache]로 캐시 파일을 정해 두면 다음 실행부터는 파일에서 바로 읽는다.
     */
    private val modelLazy = lazy {
        val file = cacheFile
        file?.let { ModelCache.read(it) } ?: bundled?.invoke() ?: build().also { built -> file?.let { ModelCache.write(it, built) } }
    }
    val model: Model3D by modelLazy

    /** 모델이 이미 만들어져 있는지. UI 스레드는 이게 true 일 때만 [model] 을 읽는다(아니면 수 초 멈춘다). */
    val isReady: Boolean get() = modelLazy.isInitialized()

    @Volatile private var cacheFile: java.io.File? = null
    @Volatile private var bundled: (() -> Model3D?)? = null

    /** Register before prepareAsync. A missing/stale asset falls back to the source model. */
    fun useBundled(loader: () -> Model3D?) { if (!modelLazy.isInitialized()) bundled = loader }

    /** @param key 앱이 바뀌면 달라지는 값(설치·업데이트 시각). 모델 코드가 바뀐 새 APK 에서 예전 캐시를 쓰지 않게 한다. */
    fun useCache(dir: java.io.File, key: String) {
        if (cacheFile == null) cacheFile = ModelCache.file(dir, key)
    }

    @Volatile private var preparing = false

    /** 백그라운드 스레드에서 모델을 미리 만든다. 여러 번 불러도 한 번만 만든다. */
    @Synchronized fun prepareAsync() {
        if (preparing) return
        preparing = true
        Thread({ model }, "Grandeur-model").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** 도로 장면의 하늘 돔(반지름 230 m). 지평선 조금 아래까지 내려 틈이 없게 한다. */
    val sky: Part by lazy {
        MeshBuilder().apply {
            val r = 230.0
            grid(36, 10, hint = { _, _, p -> p * -1.0 }, tag = { _, _ -> Tag("sky", Material(Kind.MATTE, 0xFFFFFF)) }) { i, j ->
                val a = 2 * PI * i / 36
                val e = Math.toRadians(-6.0 + 96.0 * j / 10)
                Vec3(r * cos(a) * cos(e), r * sin(a) * cos(e), r * sin(e))
            }
        }.build(emptyMap()).parts.first()
    }

    /** A simple tunnel enclosure; the fragment shader clips its end to the real route exit. */
    val tunnel: Part by lazy {
        MeshBuilder().apply {
            grid(28, 48, hint = { _, _, p -> Vec3(0.0, -p.y, -p.z) }, tag = { _, _ -> Tag("tunnel", Material(Kind.MATTE, 0x6B7078)) }) { i, j ->
                val a = PI * j / 48
                Vec3(-140.0 + 280.0 * i / 28, 6.0 * cos(a), 6.0 * sin(a))
            }
        }.build(emptyMap()).parts.first()
    }

    /** 스튜디오 바닥(또는 도로). 셰이더가 무늬를 그린다. */
    val floor: Part by lazy {
        MeshBuilder().apply {
            grid(8, 8, hint = { _, _, _ -> Vec3(0.0, 0.0, 1.0) }, tag = { _, _ -> Tag("floor", Material(Kind.MATTE, 0xF2F3F5)) }) { i, j ->
                Vec3(-180.0 + 360.0 * i / 8, -180.0 + 360.0 * j / 8, -0.004)
            }
        }.build(emptyMap()).parts.first()
    }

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
        val front = if (n < 0.75) superEllipse(n / 0.75, 3.8) else 1.0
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
    /**
     * 단면 점 순서: 0..2 바닥, 3..5 아래 모서리(둥근), 6 검은 클래딩 위끝, 7..16 옆면, 17..19 어깨(둥근), 20..27 윗면(보닛·트렁크).
     * 실내 구간(cabin)에서는 윗면 대신 벨트라인 안쪽으로 짧게 접힌다.
     */
    private const val RING = 28
    private const val RING_TRIM_END = 6 // 이 행 아래(j < 6)는 검은 클래딩
    private val SIDE_F = doubleArrayOf(0.10, 0.22, 0.35, 0.48, 0.60, 0.71, 0.81, 0.89, 0.95, 1.0)

    private fun bodyRing(n: Double, cabin: Boolean): Array<DoubleArray> {
        val w = halfWidth(n)
        val zb = bottomZ(n)
        val arch = archZ(n)
        val zl = if (arch != null) max(zb, arch) else zb
        val zs = SHOULDER(n)
        val zt = TOP(n)
        val rr = min(0.05, w * 0.3)
        val sr = min(0.03, w * 0.2)
        val zTrim = if (arch != null) zl + rr + 0.015 else zl + 0.12
        val zSideTop = zs - sr
        val wl = sideY(n, zl + rr)
        val out = Array(RING) { DoubleArray(2) }
        fun set(i: Int, y: Double, z: Double) { out[i][0] = y; out[i][1] = z }
        set(0, 0.0, zl)
        set(1, (wl - rr) * 0.5, zl)
        set(2, wl - rr, zl)
        for ((k, deg) in doubleArrayOf(-60.0, -30.0).withIndex()) {
            val a = Math.toRadians(deg)
            set(3 + k, wl - rr + rr * cos(a), zl + rr + rr * sin(a))
        }
        set(5, wl, zl + rr)
        set(6, sideY(n, zTrim), zTrim)
        for (k in SIDE_F.indices) {
            val z = zTrim + (zSideTop - zTrim) * SIDE_F[k]
            set(7 + k, sideY(n, z), z)
        }
        val wt = sideY(n, zSideTop)
        for ((k, deg) in doubleArrayOf(30.0, 60.0).withIndex()) {
            val a = Math.toRadians(deg)
            set(17 + k, wt - sr + sr * cos(a), zs - sr + sr * sin(a))
        }
        val y1 = wt - sr
        set(19, y1, zs)
        for (k in 1..8) {
            val t = k / 8.0
            if (cabin) set(19 + k, y1 - 0.03 * t, zs)
            else {
                val y = y1 * (1 - t)
                set(19 + k, y, if (y1 < 1e-9) zt else zs + (zt - zs) * (1 - (y / y1).pow(2.4)))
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

    /** 마지막 생성에 걸린 시간(ms): 단계 이름 → 시간. 성능 확인용. */
    @Volatile var timings: Map<String, Long> = emptyMap()
        private set

    /** 실내(좌석·대시·문 안쪽·탑승자·커튼·선바이저)만. 싼타페 모델이 높이를 옮겨 쓴다. */
    internal fun buildInterior(b: MeshBuilder, santaFe: Boolean = false) {
        interior(b, santaFe)
        GrandeurCabinDetails.build(b)
    }

    private fun build(): Model3D {
        val times = LinkedHashMap<String, Long>()
        var t = System.nanoTime()
        fun lap(name: String) { val now = System.nanoTime(); times[name] = (now - t) / 1_000_000; t = now }
        val b = MeshBuilder()
        GrandeurExterior.build(b); lap("body")
        val wheels = GrandeurWheels.build(b); lap("wheels")
        interior(b)
        GrandeurCabinDetails.build(b); lap("interior")
        val model = b.build(wheels); lap("pack")
        Occlusion.bake(model); lap("ao")
        timings = times
        return model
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
        for (n in fill(keys, 0.04)) {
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
                    val mid = (stations[i].first + stations[i + 1].first) / 2
                    val inArch = archZ(mid) != null
                    // 검은 클래딩은 두 바퀴 사이 문 아래 띠에만. 앞뒤 범퍼 아래는 차체색.
                    val sill = mid > FRONT_AXLE_N + ARCH_R && mid < REAR_AXLE_N - ARCH_R
                    when {
                        j < 2 -> UNDER
                        j < RING_TRIM_END -> when {
                            inArch -> UNDER
                            sill && j == RING_TRIM_END - 1 -> TRIM
                            else -> BODY
                        }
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
                        // 옆창 위: 크롬 DLO 테두리, 그 위는 블랙 루프로 이어진다
                        j < 7 -> if (!inSide) BODY_TOP else if (j == 5) DLO else PILLAR
                        n > WINDSHIELD_FRONT && n < WINDSHIELD_REAR -> windshield
                        n > REAR_GLASS_FRONT && n < REAR_GLASS_REAR -> rearGlass
                        n < WINDSHIELD_REAR || n > REAR_GLASS_FRONT -> BODY_TOP
                        !inRoof || j < 9 -> PILLAR
                        else -> {
                            val row = roofRows.indexOfLast { it < n }.coerceIn(0, RoofGlass.ROWS - 1)
                            roof(RoofZone.entries[row])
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
                tag = { _, j -> if (abs(start + dir * 0.30 * (j + 0.5) / 8) < 0.77) LATTICE else null },
            ) { i, j ->
                val z = 0.345 + 0.30 * j / 8
                val y = start + dir * 0.30 * j / 8 + (if (i == 0) -0.0065 else 0.0065)
                v(faceN(abs(y), z, true) - 0.009, y, z)
            }
        }
        for (side in intArrayOf(1, -1)) {
            val a = side * 0.60
            val c = side * 0.79
            faceDecal(b, HEADLAMP, min(a, c), max(a, c), 0.555, 0.635, front = true, lift = 0.012)
        }
        faceDecal(b, PLATE, -0.26, 0.26, 0.43, 0.54, front = true, lift = 0.014)
        // 보닛 앞 끝의 H 엠블럼(보닛 면 위에 눕는다. 로고의 위쪽은 앞유리 쪽)
        emblem(b, 0.050, Vec3(0.3, 0.0, 1.0)) { sx, sy -> v(0.20 + sy, sx, TOP(0.20 + sy) + 0.004) }
        // 뒤: 전폭 슬림 리어 램프, 그 위 H 엠블럼, 검은 범퍼 아랫단, 번호판
        faceDecal(b, REAR_LAMP, -0.86, 0.86, 0.895, 0.925, front = false)
        emblem(b, 0.048, Vec3(-1.0, 0.0, 0.0)) { sx, sy -> v(faceN(abs(sx), 0.962 + sy, false) + 0.006, -sx, 0.962 + sy) }
        faceDecal(b, GRILLE, -0.74, 0.74, 0.345, 0.50, front = false)
        faceDecal(b, PLATE, -0.26, 0.26, 0.60, 0.71, front = false, lift = 0.008)
        // 옆: 문 선(앞문 앞, 문 사이, 뒷문 뒤)과 오토 플러시 도어 핸들
        for (side in intArrayOf(1, -1)) {
            sideDecal(b, TRIM, 1.640, 1.646, 0.36, 1.02, side)
            sideDecal(b, TRIM, 2.752, 2.758, 0.36, 1.03, side)
            sideDecal(b, TRIM, 3.560, 3.566, 0.66, 1.05, side)
            sideDecal(b, CHROME, 2.44, 2.62, 0.955, 0.975, side)
            sideDecal(b, CHROME, 3.36, 3.54, 0.970, 0.990, side)
        }
    }

    /**
     * 현대 H 엠블럼: 타원 테두리와 기울어진 H. [at]은 로고 좌표(보는 사람 기준 오른쪽 sx, 위쪽 sy, m)를 차체 위 점으로 바꾼다.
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
                val (x, y) = when (j * 2 + i) {
                    0 -> x0 to y0
                    1 -> x1 to y1
                    3 -> x2 to y2
                    else -> x3 to y3
                }
                at(x * size, y * size)
            }
        val h = 0.36
        bar(-0.46, -h, -0.32, -h, -0.16, h, -0.30, h)
        bar(0.16, -h, 0.30, -h, 0.46, h, 0.32, h)
        bar(-0.31, -0.06, 0.30, 0.0, 0.30, 0.09, -0.31, 0.03)
    }

    private fun wheels(b: MeshBuilder): Map<String, Vec3> {
        val centers = LinkedHashMap<String, Vec3>()
        // 타이어 단면(반지름, 폭 방향): 둥근 사이드월
        val profile = arrayOf(
            doubleArrayOf(0.262, -0.108), doubleArrayOf(0.284, -0.120), doubleArrayOf(0.306, -0.126), doubleArrayOf(0.326, -0.123),
            doubleArrayOf(0.339, -0.111), doubleArrayOf(0.347, -0.090), doubleArrayOf(0.350, -0.060), doubleArrayOf(0.350, 0.060),
            doubleArrayOf(0.347, 0.090), doubleArrayOf(0.339, 0.111), doubleArrayOf(0.326, 0.123), doubleArrayOf(0.306, 0.126),
            doubleArrayOf(0.284, 0.120), doubleArrayOf(0.262, 0.108),
        )
        val segments = 72
        for ((axleName, axle) in listOf("F" to FRONT_AXLE_N, "R" to REAR_AXLE_N)) for (side in intArrayOf(1, -1)) {
            val name = "wheel:$axleName${if (side > 0) "L" else "R"}"
            val c = v(axle, side * TRACK_Y, AXLE_Z)
            centers[name] = c
            val tire = Tag("$name:tire", TIRE.material)
            val dark = Tag("$name:dark", RIM_DARK.material)
            val rim = Tag("$name:rim", RIM.material)
            val disc = Tag("$name:disc", DISC.material)
            fun at(r: Double, a: Double, w: Double) = Vec3(c.x + r * cos(a), c.y + w, c.z + r * sin(a))
            b.grid(segments, profile.size - 1, hint = { _, _, p -> p - c }, tag = { _, _ -> tire }) { i, j ->
                at(profile[j][0], 2 * PI * i / segments, profile[j][1])
            }
            val out = Vec3(0.0, side.toDouble(), 0.0)
            val face = side * 0.100
            // 림 안쪽 통, 브레이크 디스크, 검은 바탕, 은색 테두리
            b.grid(segments, 1, hint = { _, _, p -> Vec3(c.x - p.x, 0.0, c.z - p.z) }, tag = { _, _ -> dark }) { i, j ->
                at(0.262, 2 * PI * i / segments, if (j == 0) side * 0.110 else side * 0.02)
            }
            b.grid(segments, 1, hint = { _, _, _ -> out }, tag = { _, _ -> disc }) { i, j -> at(if (j == 0) 0.07 else 0.175, 2 * PI * i / segments, side * 0.045) }
            b.grid(segments, 1, hint = { _, _, _ -> out }, tag = { _, _ -> dark }) { i, j -> at(if (j == 0) 0.175 else 0.262, 2 * PI * i / segments, side * 0.02) }
            b.grid(segments, 2, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j ->
                at(0.246 + 0.009 * j, 2 * PI * i / segments, side * (0.106 + 0.004 * (1 - abs(j - 1))))
            }
            // 터빈 멀티 스포크: 바깥으로 갈수록 넓어지고 한쪽으로 휜 날개. 가운데가 살짝 솟은 단면.
            val blades = 20
            for (k in 0 until blades) {
                val a0 = 2 * PI * k / blades
                b.grid(2, 8, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j ->
                    val t = j / 8.0
                    val r = 0.060 + 0.188 * t
                    val sweep = side * 0.30 * t * t
                    val half = 0.034 + 0.030 * t
                    val across = (i - 1).toDouble()
                    at(r, a0 + sweep + across * half, face + side * (0.012 - 0.008 * across * across) + side * 0.010 * (1 - t))
                }
            }
            b.grid(32, 2, hint = { _, _, _ -> out }, tag = { _, _ -> rim }) { i, j ->
                at(0.062 * j / 2, 2 * PI * i / 32, face + side * (0.026 - 0.004 * j))
            }
        }
        return centers
    }

    /** 모서리가 둥근 상자. xf로 기울이거나 옮긴다. */
    private fun rbox(b: MeshBuilder, tag: Tag, c: Vec3, hx: Double, hy: Double, hz: Double, e: Double = 0.4, maxNu: Int = 44, xf: (Vec3) -> Vec3 = { it }) {
        // 크기에 맞춘 분할: 좌석·콘솔처럼 큰 면은 촘촘하게(매끈한 윤곽), 작은 부품은 가볍게.
        val size = max(hx, max(hy, hz))
        val nu = (16 + size * 90).toInt().coerceIn(min(16, maxNu), maxNu)
        val nv = nu / 2
        fun sp(value: Double) = sign(value) * abs(value).pow(e)
        val centre = xf(c)
        b.grid(nu, nv, hint = { _, _, p -> p - centre }, tag = { _, _ -> tag }) { i, j ->
            val a = 2 * PI * i / nu
            val q = -PI / 2 + PI * j / nv
            xf(Vec3(c.x + hx * sp(cos(q)) * sp(cos(a)), c.y + hy * sp(cos(q)) * sp(sin(a)), c.z + hz * sp(sin(q))))
        }
    }

    /** 사이드미러: 문 위 검은 받침(줄기), 차체색 하우징, 뒤쪽 거울면. */
    private fun mirrors(b: MeshBuilder) {
        val glassTag = Tag("mirror:glass", Material(Kind.METAL, 0x5A6066))
        for (side in intArrayOf(1, -1)) {
            val n = 1.80
            val base = sideY(n, 1.03)
            // 받침: 벨트라인에서 바깥으로 뻗는 납작한 줄기
            rbox(b, Tag("mirror:base", TRIM.material), v(n, side * (base + 0.035), 1.035), 0.045, 0.045, 0.016, e = 0.5)
            // 하우징: 옆으로 넓고 뒤가 열린 모양(앞쪽이 둥글다)
            val head = v(n + 0.03, side * (base + 0.135), 1.085)
            rbox(b, BODY, head, 0.060, 0.105, 0.058, e = 0.55) { p ->
                // 뒤쪽(−x)을 평평하게 잘라 거울면 자리를 만든다
                if (p.x < head.x - 0.02) Vec3(head.x - 0.02 - (head.x - 0.02 - p.x) * 0.25, p.y, p.z) else p
            }
            rbox(b, glassTag, Vec3(head.x - 0.034, head.y, head.z), 0.003, 0.092, 0.047, e = 0.45)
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

    private fun smooth(e0: Double, e1: Double, x: Double): Double {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /**
     * 좌석 하나: 옆 날개(볼스터)가 솟은 방석, 허리 받침과 날개가 있는 등받이, 머리받침.
     * 가로 퀼팅과 타공은 셰이더가 그린다.
     */
    private fun seat(b: MeshBuilder, tag: Tag, eye: Vec3, half: Double, front: Boolean) {
        val hipX = eye.x + 0.10
        val bolster = if (front) 0.040 else 0.022
        // 방석
        val cushion = Vec3(hipX + 0.13, eye.y, 0.425)
        rbox(b, tag, cushion, 0.255, half, 0.075, e = 0.32) { p ->
            val u = abs(p.y - cushion.y) / half
            val w = (p.z - cushion.z) / 0.075
            val f = (p.x - cushion.x) / 0.255
            if (w <= 0) p else Vec3(
                p.x,
                p.y,
                p.z + w * (bolster * smooth(0.55, 0.92, u) - 0.010 * (1 - u * u) - 0.018 * smooth(0.55, 1.0, f)),
            )
        }
        // 등받이
        val backC = Vec3(hipX - 0.14, eye.y, 0.775)
        val lean = recline(hipX - 0.14, 0.47, if (front) 22.0 else 26.0)
        rbox(b, tag, backC, 0.065, half * 0.96, 0.315, e = 0.32) { p ->
            val u = abs(p.y - backC.y) / (half * 0.96)
            val w = (p.z - backC.z) / 0.315
            val d = (p.x - backC.x) / 0.065
            val taper = 1 - 0.10 * max(0.0, w)
            val forward = if (d <= 0) 0.0 else d * (bolster * 1.2 * smooth(0.55, 0.92, u) * (1 - 0.6 * max(0.0, w)) +
                0.016 * kotlin.math.exp(-((w + 0.35) / 0.30).pow(2)))
            lean(Vec3(p.x + forward, backC.y + (p.y - backC.y) * taper, p.z))
        }
        // 머리받침
        val head = Vec3(hipX - 0.125, eye.y, 1.175)
        rbox(b, tag, head, 0.050, half * (if (front) 0.50 else 0.46), 0.090, e = 0.45, xf = lean)
        if (front) {
            // 시트 레일과 받침
            rbox(b, interior("dark", UPPER, Kind.GLOSS), Vec3(hipX + 0.10, eye.y, 0.335), 0.22, half * 0.70, 0.025, e = 0.3)
        }
    }

    /**
     * 탑승자 실루엣(테슬라 화면처럼 흰 사람 모양). 탑승한 좌석에만 보인다([VehicleScene.visible]).
     * 머리·목·몸통(등받이 기울기를 따름)·골반·팔·허벅지·정강이·발. 운전자는 두 손을 운전대 9시·3시에 둔다.
     */
    private fun occupant(b: MeshBuilder, seat: Seat, eye: Vec3, front: Boolean) {
        val tag = Tag("occupant:${seat.name}", Material(Kind.MATTE, OCCUPANT))
        // 머리·목은 따로: 운전석 시점(눈이 머리 안)에서 숨긴다
        val headTag = Tag("occupant:${seat.name}:head", Material(Kind.MATTE, OCCUPANT))
        val hipX = eye.x + 0.10
        val y = eye.y
        val narrow = seat == Seat.REAR_CENTER
        val lean = recline(hipX - 0.14, 0.47, if (front) 18.0 else 22.0)
        val shoulderHalf = if (narrow) 0.165 else 0.185
        // 몸통: 가슴이 조금 넓고 허리가 좁은 둥근 상자, 등받이를 따라 눕는다
        rbox(b, tag, Vec3(hipX - 0.07, y, 0.84), 0.105, shoulderHalf, 0.235, e = 0.72, maxNu = 20) { p ->
            val w = ((p.z - 0.84) / 0.235).coerceIn(-1.0, 1.0)
            lean(Vec3(p.x, y + (p.y - y) * (0.86 + 0.14 * w), p.z))
        }
        // 골반
        rbox(b, tag, Vec3(hipX + 0.01, y, 0.565), 0.115, shoulderHalf * 0.86, 0.085, e = 0.75, maxNu = 18)
        // 목과 머리(눈 위치 기준)
        val neckBase = lean(Vec3(hipX - 0.07, y, 1.075))
        limb(b, headTag, neckBase, Vec3(eye.x - 0.085, y, eye.z - 0.09), 0.048)
        rbox(b, headTag, Vec3(eye.x - 0.075, y, eye.z + 0.025), 0.100, 0.078, 0.118, e = 0.95, maxNu = 20)
        for (side in intArrayOf(1, -1)) {
            val shoulder = lean(Vec3(hipX - 0.075, y + side * (shoulderHalf - 0.025), 1.035))
            val (elbow, hand) = if (seat == Seat.DRIVER) {
                // 운전대(가운데 0.40, 0.37, 0.90) 9시·3시
                Vec3(hipX + 0.13, y + side * 0.205, 0.77) to Vec3(0.37, 0.37 + side * 0.165, 0.915)
            } else {
                Vec3(hipX + 0.02, y + side * (shoulderHalf + 0.03), 0.70) to Vec3(hipX + 0.27, y + side * 0.12, 0.64)
            }
            limb(b, tag, shoulder, elbow, 0.050)
            limb(b, tag, elbow, hand, 0.042)
            rbox(b, tag, hand, 0.045, 0.030, 0.040, e = 0.85, maxNu = 10)
            // 다리: 엉덩이 → 무릎 → 발목, 발
            val legY = y + side * (if (narrow) 0.075 else 0.095)
            val hip = Vec3(hipX + 0.04, legY, 0.57)
            val knee = Vec3(hipX + 0.45, legY + side * 0.01, if (front) 0.62 else 0.66)
            val ankle = Vec3(hipX + (if (front) 0.60 else 0.52), legY + side * 0.015, 0.20)
            limb(b, tag, hip, knee, 0.078)
            limb(b, tag, knee, ankle, 0.056)
            rbox(b, tag, Vec3(ankle.x + 0.07, ankle.y, 0.15), 0.11, 0.045, 0.040, e = 0.8, maxNu = 12)
        }
    }

    /** a 에서 b 로 가는 둥근 막대(팔·다리 마디). */
    private fun limb(b: MeshBuilder, tag: Tag, a: Vec3, c: Vec3, r: Double) {
        val d = c - a
        val len = d.length()
        val u = d * (1 / len)
        val ref = if (abs(u.z) < 0.9) Vec3(0.0, 0.0, 1.0) else Vec3(1.0, 0.0, 0.0)
        val v = ref.cross(u).normalized()
        val w = u.cross(v)
        val mid = (a + c) * 0.5
        rbox(b, tag, Vec3(0.0, 0.0, 0.0), len / 2 + r * 0.55, r, r, e = 0.9, maxNu = 14) { p -> mid + u * p.x + v * p.y + w * p.z }
    }

    /** 도어 안쪽 판: 아래(lower), 앰비언트 띠, 은색 선, 위(upper). 팔걸이 높이에서 안쪽으로 볼록하다. */
    private fun doorPanel(b: MeshBuilder, side: Int, n0: Double, n1: Double) {
        fun inset(z: Double) = 0.050 + 0.055 * kotlin.math.exp(-((z - 0.66) / 0.07).pow(2)) + 0.020 * smooth(0.86, 1.02, z)
        fun at(n: Double, z: Double): Vec3 {
            // Follow the finished exterior instead of the superseded loft width.
            val shellY = GrandeurBody.sidePoint(n, z)?.y ?: sideY(n, z)
            return Vec3(NOSE_X - n, side * (shellY - inset(z)), z)
        }
        val hint = Vec3(0.0, -side.toDouble(), 0.0)
        val nn = max(4, ceil((n1 - n0) / 0.04).toInt())
        fun band(tag: Tag, z0: Double, z1: (Double) -> Double, rows: Int) =
            b.grid(nn, rows, hint = { _, _, _ -> hint }, tag = { _, _ -> tag }) { i, j ->
                val n = n0 + (n1 - n0) * i / nn
                at(n, z0 + (z1(n) - z0) * j / rows)
            }
        band(interior("lower", LOWER, Kind.LEATHER), 0.36, { 0.845 }, 16)
        band(interior("ambient:${if (side > 0) "LEFT" else "RIGHT"}", AMBIENT_WHITE, Kind.LIGHT), 0.845, { 0.851 }, 1)
        band(interior("line", 0xB9BCC0, Kind.SATIN), 0.851, { 0.860 }, 1)
        band(interior("upper", UPPER, Kind.LEATHER), 0.860, { n -> SHOULDER(n) - 0.012 }, 5)
        // 문 손잡이(문 당김 홈)
        val m = n0 + 0.22
        rbox(b, interior("line", 0xB9BCC0, Kind.SATIN), at(m, 0.80) + Vec3(0.0, -side * 0.012, 0.0), 0.045, 0.010, 0.012, e = 0.3)
    }

    private fun interior(b: MeshBuilder, santaFe: Boolean = false) {
        val g = VehicleGeometries.GRANDEUR
        val carpet = interior("floor", 0x2B2B2D, Kind.FABRIC)
        val dark = interior("dark", UPPER, Kind.GLOSS)
        val upper = interior("upper", UPPER, Kind.LEATHER)
        val lower = interior("lower", LOWER, Kind.LEATHER)
        val garnish = interior("garnish", 0x9A9DA0, Kind.WOOD)
        val line = interior("line", 0xB9BCC0, Kind.SATIN)
        val ambient = interior("ambient:FRONT", AMBIENT_WHITE, Kind.LIGHT)
        val up = Vec3(0.0, 0.0, 1.0)

        // 바닥, 격벽, 뒤 선반, 뒷좌석 뒤 벽
        b.grid(20, 8, hint = { _, _, _ -> up }, tag = { _, _ -> carpet }) { i, j ->
            Vec3(1.06 - 3.11 * i / 20, 0.86 - 1.72 * j / 8, 0.31)
        }
        b.quad(dark, Vec3(1.06, 0.70, 0.31), Vec3(1.06, -0.70, 0.31), Vec3(1.06, -0.70, 0.97), Vec3(1.06, 0.70, 0.97), Vec3(-1.0, 0.0, 0.0))
        // 뒤 선반: 실내 아래 판 색(밝은 투톤이면 밝게). 컷어웨이에서 검은 덩어리로 보이지 않게.
        b.grid(20, 8, hint = { _, _, _ -> up }, tag = { _, _ -> lower }) { i, j ->
            val x = -1.36 - 0.60 * i / 20
            val z = 1.015
            val half = min(0.70, (GrandeurBody.sidePoint(NOSE_X - x, z)?.y ?: 0.70) - 0.025)
            Vec3(x, half * (1 - 2.0 * j / 8), z)
        }
        b.quad(dark, Vec3(-1.36, 0.70, 0.31), Vec3(-1.36, -0.70, 0.31), Vec3(-1.36, -0.70, 1.015), Vec3(-1.36, 0.70, 1.015), Vec3(1.0, 0.0, 0.0))
        // 트렁크: 바닥 덮개와 양옆 벽(컷어웨이에서 차 밑바닥 대신 마감된 트렁크가 보인다)
        val trunk = interior("trunk", 0x8E8B86, Kind.FABRIC)
        b.grid(14, 8, hint = { _, _, _ -> up }, tag = { _, _ -> trunk }) { i, j ->
            val x = -1.96 - 0.50 * i / 14
            val z = 0.66
            val half = min(0.70, (GrandeurBody.sidePoint(NOSE_X - x, z)?.y ?: 0.70) - 0.04)
            Vec3(x, half * (1 - 2.0 * j / 8), z)
        }
        for (side in intArrayOf(1, -1)) b.grid(14, 3, hint = { _, _, _ -> Vec3(0.0, -side.toDouble(), 0.0) }, tag = { _, _ -> trunk }) { i, j ->
            val x = -1.96 - 0.50 * i / 14
            val z = 0.66 + 0.33 * j / 3
            Vec3(x, side * (min(0.72, (GrandeurBody.sidePoint(NOSE_X - x, z)?.y ?: 0.72) - 0.035)), z)
        }

        if (santaFe) santaFeDash(b, dark, upper, lower, line, ambient) else {
        // 대시보드: 옆 단면을 폭 방향으로 뽑는다. 윗면, 은색 선, 앰비언트 띠, 가니시, 아랫면 순서. 양 끝은 도어 쪽으로 감싼다.
        val dash = arrayOf(
            doubleArrayOf(1.06, 0.990), doubleArrayOf(0.72, 1.005), doubleArrayOf(0.640, 0.988), doubleArrayOf(0.618, 0.957),
            doubleArrayOf(0.614, 0.948), doubleArrayOf(0.612, 0.942), doubleArrayOf(0.615, 0.872), doubleArrayOf(0.640, 0.800),
            doubleArrayOf(0.700, 0.620), doubleArrayOf(0.860, 0.400),
        )
        val dashTags = arrayOf(upper, upper, upper, line, ambient, garnish, lower, lower, lower)
        b.grid(
            48, dash.size - 1,
            hint = { _, _, _ -> Vec3(-1.0, 0.0, 0.7) },
            tag = { _, j -> dashTags[j] },
        ) { i, j ->
            val y = 0.78 - 1.56 * i / 48
            Vec3(dash[j][0] + 0.05 * (abs(y) / 0.78).pow(4), y, dash[j][1])
        }
        // 송풍구(대시 양 끝 윗면의 둥근 홈)
        for (side in intArrayOf(1, -1)) {
            rbox(b, dark, Vec3(0.70, side * 0.72, 1.004), 0.040, 0.040, 0.004, e = 0.5)
        }

        // 플레오스 커넥트 17인치 디스플레이(가로 0.360 × 세로 0.236 m)와 그 테두리
        val sx = 0.585
        val sw = 0.180
        val sz0 = 0.735
        val sz1 = 0.971
        rbox(b, interior("bezel", 0x050506, Kind.GLOSS), Vec3(sx + 0.016, 0.0, (sz0 + sz1) / 2), 0.010, sw + 0.008, (sz1 - sz0) / 2 + 0.008, e = 0.22)
        b.quad(
            Tag("screen", Material(Kind.SCREEN, 0x0B0D10)),
            Vec3(sx, sw, sz1), Vec3(sx, -sw, sz1), Vec3(sx + 0.004, -sw, sz0), Vec3(sx + 0.004, sw, sz0), Vec3(-1.0, 0.0, 0.05),
        )
        // 화면 아래 공조 조작부(검은 유광 띠와 은색 다이얼 둘)
        rbox(b, dark, Vec3(0.612, 0.0, 0.705), 0.012, 0.150, 0.016, e = 0.3)
        for (side in intArrayOf(1, -1)) rbox(b, line, Vec3(0.600, side * 0.115, 0.705), 0.010, 0.012, 0.012, e = 0.6)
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
        val wheelTag = interior("wheel", UPPER, Kind.LEATHER)
        // 더블 D컷: 위아래가 평평하고 모서리는 둥근 슈퍼타원
        fun se(value: Double) = sign(value) * abs(value).pow(2 / 3.4)
        fun rimCentre(a: Double) = centre + e1 * (0.186 * se(cos(a))) + e2 * (0.158 * se(sin(a)) + 0.006)
        b.grid(
            72, 12,
            hint = { i, _, p -> p - rimCentre(2 * PI * i / 72) },
            tag = { _, _ -> wheelTag },
        ) { i, j ->
            val a = 2 * PI * i / 72
            val q = 2 * PI * j / 12
            val tangent = (rimCentre(a + 0.01) - rimCentre(a - 0.01)).normalized()
            val outward = tangent.cross(axis).normalized()
            rimCentre(a) + outward * (0.016 * cos(q)) + axis * (0.018 * sin(q))
        }
        val local: (Vec3) -> Vec3 = { p -> centre + axis * p.x + e1 * p.y + e2 * p.z }
        rbox(b, wheelTag, Vec3(-0.012, 0.0, 0.0), 0.030, 0.064, 0.052, e = 0.45, xf = local)
        rbox(b, line, Vec3(0.019, 0.0, 0.020), 0.002, 0.026, 0.002, e = 0.5, xf = local)
        rbox(b, dark, Vec3(0.0, 0.118, 0.0), 0.012, 0.070, 0.022, e = 0.4, xf = local)
        rbox(b, dark, Vec3(0.0, -0.118, 0.0), 0.012, 0.070, 0.022, e = 0.4, xf = local)
        rbox(b, dark, Vec3(-0.11, 0.0, 0.0), 0.11, 0.035, 0.035, e = 0.8, xf = local)

        // 센터 콘솔: 몸통, 앞쪽 무선충전 트레이, 가니시, 양문형 암레스트
        rbox(b, lower, Vec3(0.05, 0.0, 0.46), 0.58, 0.115, 0.15, e = 0.3)
        rbox(b, dark, Vec3(0.33, 0.0, 0.611), 0.20, 0.100, 0.006, e = 0.3)
        rbox(b, garnish, Vec3(0.05, 0.0, 0.612), 0.07, 0.098, 0.006, e = 0.3)
        rbox(b, interior("armrest", SEAT, Kind.LEATHER), Vec3(-0.28, 0.0, 0.640), 0.22, 0.108, 0.036, e = 0.35)

        }

        // 룸미러
        rbox(b, dark, Vec3(0.47, 0.0, 1.275), 0.022, 0.130, 0.034, e = 0.35)
        rbox(b, dark, Vec3(0.50, 0.0, 1.330), 0.012, 0.014, 0.030, e = 0.5)

        // 좌석
        for (seat in g.seats) {
            val front = seat == Seat.DRIVER || seat == Seat.PASSENGER
            val half = if (seat == Seat.REAR_CENTER) 0.150 else 0.245
            seat(b, Tag("seat:${seat.name}", Material(Kind.LEATHER, SEAT)), g.eyes.getValue(seat), half, front)
            occupant(b, seat, g.eyes.getValue(seat), front)
        }

        // 도어 안쪽(앞문, 뒷문)
        for (side in intArrayOf(1, -1)) {
            doorPanel(b, side, 1.62, 2.64)
            doorPanel(b, side, 2.79, 3.77)
        }

        // 2열 도어커튼과 뒷면 커튼 (닫았을 때만 그린다)
        val fabric = Material(Kind.FABRIC, 0x34312F, alpha = 0.94f)
        for (side in intArrayOf(1, -1)) {
            val tag = Tag("curtain:${(if (side > 0) Curtain.REAR_LEFT_DOOR else Curtain.REAR_RIGHT_DOOR).name}", fabric)
            b.grid(14, 6, hint = { _, _, _ -> Vec3(0.0, side.toDouble(), 0.0) }, tag = { _, _ -> tag }) { i, j ->
                val n = 2.82 + (3.69 - 2.82) * i / 14
                val z = 1.047 + (GrandeurCabinDetails.blindTop(n) - 0.008 - 1.047) * j / 6
                val y = (GrandeurBody.sidePoint(n, z)?.y ?: ghY(n, 0.5)) - 0.022
                Vec3(NOSE_X - n, side * y, z)
            }
        }
        val rearCurtain = Tag("curtain:${Curtain.REAR_GLASS.name}", fabric)
        b.grid(14, 12, hint = { _, _, _ -> Vec3(-0.5, 0.0, 1.0) }, tag = { _, _ -> rearCurtain }) { i, j ->
            val n = REAR_GLASS_FRONT + 0.01 + (REAR_GLASS_REAR - REAR_GLASS_FRONT - 0.02) * i / 14
            val y = 0.50 - 1.0 * j / 12
            val p = GrandeurBody.topPoint(n, y)!!
            Vec3(NOSE_X - n, y, p.z - 0.028)
        }

        // 선바이저: 내린 상태(FRONT)와 옆창으로 돌린 상태(SIDE). 권고가 있을 때만 그린다.
        val visor = Material(Kind.FABRIC, HEADLINER)
        for ((seat, side) in listOf(Seat.DRIVER to 1, Seat.PASSENGER to -1)) {
            val y = side * 0.37
            rbox(b, Tag("visor:${seat.name}:FRONT", visor), Vec3(0.385, y, 1.27), 0.008, 0.20, 0.065, e = 0.3) { p ->
                recline(0.385, 1.27, 21.0)(p)
            }
            rbox(b, Tag("visor:${seat.name}:SIDE", visor), Vec3(0.14, side * 0.605, 1.26), 0.20, 0.008, 0.065, e = 0.3) { p ->
                val dz = p.z - 1.26
                Vec3(p.x, p.y - side * 0.15 * dz, p.z)
            }
        }
    }

    /**
     * 싼타페(MX5) 대시보드 · 화면 · 운전대 · 콘솔. 실차 실내 사진을 보고 맞춘 근사:
     * 평평한 윗면 앞에 선 파노라믹 커브드 디스플레이(계기판 + 내비 한 장), 밝은 패드 · 가로 송풍구 띠 · 앰비언트 선이 층층이 쌓인 수평 대시,
     * 화면 아래 공조 패널(다이얼 둘), 조수석 열린 선반, 넓고 평평한 밝은 콘솔(듀얼 무선충전 · 컵홀더), 둥근 운전대와 칼럼식 변속 레버.
     */
    private fun santaFeDash(b: MeshBuilder, dark: Tag, upper: Tag, lower: Tag, line: Tag, ambient: Tag) {
        val bezel = interior("bezel", 0x050506, Kind.GLOSS)
        val dash = arrayOf(
            doubleArrayOf(1.06, 1.000), doubleArrayOf(0.74, 1.012), doubleArrayOf(0.690, 0.998), doubleArrayOf(0.668, 0.968),
            doubleArrayOf(0.655, 0.905), doubleArrayOf(0.664, 0.872), doubleArrayOf(0.650, 0.866), doubleArrayOf(0.648, 0.857),
            doubleArrayOf(0.655, 0.790), doubleArrayOf(0.710, 0.620), doubleArrayOf(0.860, 0.400),
        )
        val dashTags = arrayOf(upper, upper, upper, lower, dark, line, ambient, lower, lower, lower)
        b.grid(48, dash.size - 1, hint = { _, _, _ -> Vec3(-1.0, 0.0, 0.7) }, tag = { _, j -> dashTags[j] }) { i, j ->
            val y = 0.78 - 1.56 * i / 48
            Vec3(dash[j][0] + 0.05 * (abs(y) / 0.78).pow(4), y, dash[j][1])
        }
        // 대시 윗면 가운데 스피커 그릴, 조수석 패드의 송풍구 손잡이, 조수석 열린 선반
        rbox(b, interior("grille", 0x1C1C1E, Kind.FABRIC), Vec3(0.90, 0.0, 1.0065), 0.085, 0.19, 0.003, e = 0.3)
        rbox(b, line, Vec3(0.656, -0.235, 0.936), 0.004, 0.006, 0.022, e = 0.4)
        rbox(b, dark, Vec3(0.672, -0.44, 0.812), 0.024, 0.215, 0.026, e = 0.25)

        // 파노라믹 커브드 디스플레이: 운전대 왼쪽 끝부터 가운데 오른쪽까지 한 장의 검은 유리. 양 끝이 운전자 쪽으로 살짝 휜다.
        // 실차: 12.3인치 계기판 + 12.3인치 내비(각 292 × 110 mm, 1920 × 720 = 8:3)가 한 유리 아래 나란히. 계기판은 운전대 정면.
        val yc = 0.214
        val half = 0.340
        fun curve(y: Double) = 0.652 - 0.045 * ((y - yc) / half).pow(2)
        rbox(b, bezel, Vec3(0.013, yc, 1.065), 0.013, half, 0.075, e = 0.3, maxNu = 64) { p -> Vec3(curve(p.y) + p.x, p.y, p.z) }
        rbox(b, dark, Vec3(0.045, yc, 1.010), 0.030, 0.27, 0.040, e = 0.3) { p -> Vec3(curve(p.y) + p.x, p.y, p.z) } // 뒤 받침
        // 화면 판: 유리 면에 거의 붙이고(1.5 mm), 네 꼭짓점은 검은 조각으로 둥글게 덮는다(실차 화면처럼 둥근 모서리)
        fun panel(tag: Tag, y0: Double, y1: Double, z0: Double, z1: Double) {
            val out = Vec3(-1.0, 0.0, 0.0)
            b.quad(tag, Vec3(curve(y0) - 0.0015, y0, z1), Vec3(curve(y1) - 0.0015, y1, z1), Vec3(curve(y1) - 0.0015, y1, z0), Vec3(curve(y0) - 0.0015, y0, z0), out)
            val r = 0.009
            for ((cy, sy) in listOf(y0 to -1.0, y1 to 1.0)) for ((cz, sz) in listOf(z1 to -1.0, z0 to 1.0)) {
                fun at(y: Double, z: Double) = Vec3(curve(y) - 0.0022, y, z)
                val corner = at(cy - sy * 0.0008, cz - sz * 0.0008)
                val oy = cy + sy * r; val oz = cz + sz * r
                var prev = at(oy, cz - sz * 0.0008)
                for (k in 1..8) {
                    val a = PI / 2 * k / 8
                    val q = at(oy - sy * r * sin(a), oz - sz * r * cos(a)).let { if (k == 8) at(cy - sy * 0.0008, oz) else it }
                    b.tri(bezel, corner, prev, q, out, out, out)
                    prev = q
                }
            }
        }
        panel(Tag("cluster", Material(Kind.SCREEN, 0x0A0C10)), 0.516, 0.224, 1.010, 1.120)
        panel(Tag("screen", Material(Kind.SCREEN, 0x0B0D10)), 0.204, -0.088, 1.010, 1.120)

        // 화면 아래 공조 패널: 검은 유광, 다이얼 둘, 가운데 비상등
        rbox(b, bezel, Vec3(0.628, 0.0, 0.752), 0.012, 0.150, 0.052, e = 0.25) { p -> Vec3(p.x + (0.752 - p.z) * 0.35, p.y, p.z) }
        for (side in intArrayOf(1, -1)) rbox(b, line, Vec3(0.612, side * 0.108, 0.742), 0.012, 0.022, 0.022, e = 1.0)
        rbox(b, interior("hazard", 0xC8242B, Kind.GLOSS), Vec3(0.608, 0.0, 0.790), 0.004, 0.014, 0.007, e = 0.4)

        // 운전대: 둥근 림(아래가 살짝 평평), 밝은 가운데 패드와 점 넷, 가로 살 둘, 아래 쌍살(새틴)
        val tilt = Math.toRadians(24.0)
        val centre = Vec3(0.40, 0.37, 0.885) // 그랜저보다 1.5 cm 낮게: 림 위로 계기판이 다 보인다
        val axis = Vec3(-cos(tilt), 0.0, sin(tilt))
        val e1 = Vec3(0.0, 1.0, 0.0)
        val e2 = Vec3(sin(tilt), 0.0, cos(tilt))
        val wheelTag = interior("wheel", UPPER, Kind.LEATHER)
        fun se(value: Double) = sign(value) * abs(value).pow(2 / 2.5)
        fun rimCentre(a: Double) = centre + e1 * (0.186 * se(cos(a))) + e2 * (0.176 * se(sin(a)) + 0.004)
        b.grid(72, 12, hint = { i, _, p -> p - rimCentre(2 * PI * i / 72) }, tag = { _, _ -> wheelTag }) { i, j ->
            val a = 2 * PI * i / 72
            val q = 2 * PI * j / 12
            val tangent = (rimCentre(a + 0.01) - rimCentre(a - 0.01)).normalized()
            val outward = tangent.cross(axis).normalized()
            rimCentre(a) + outward * (0.016 * cos(q)) + axis * (0.018 * sin(q))
        }
        val local: (Vec3) -> Vec3 = { p -> centre + axis * p.x + e1 * p.y + e2 * p.z }
        rbox(b, lower, Vec3(-0.012, 0.0, 0.004), 0.030, 0.082, 0.056, e = 0.35, xf = local)
        for (k in 0 until 4) rbox(b, line, Vec3(0.019, (k - 1.5) * 0.014, 0.006), 0.002, 0.004, 0.004, e = 1.0, xf = local)
        for (side in intArrayOf(1, -1)) {
            rbox(b, lower, Vec3(0.0, side * 0.128, 0.006), 0.012, 0.050, 0.024, e = 0.4, xf = local)
            rbox(b, dark, Vec3(0.012, side * 0.118, 0.006), 0.003, 0.030, 0.014, e = 0.4, xf = local) // 버튼 판
            rbox(b, line, Vec3(0.0, side * 0.026, -0.108), 0.010, 0.010, 0.060, e = 0.5, xf = local)
        }
        rbox(b, dark, Vec3(-0.11, 0.0, 0.0), 0.11, 0.035, 0.035, e = 0.8, xf = local)
        // 칼럼식 변속 레버(운전대 오른쪽 뒤)
        rbox(b, dark, Vec3(-0.060, -0.165, 0.030), 0.016, 0.075, 0.014, e = 0.6, xf = local)
        rbox(b, line, Vec3(-0.060, -0.245, 0.030), 0.020, 0.016, 0.018, e = 0.7, xf = local)

        // 센터 콘솔: 넓고 평평한 밝은 다리형. 앞에 듀얼 무선충전 트레이, 컵홀더 둘, 넓은 암레스트
        rbox(b, lower, Vec3(0.08, 0.0, 0.500), 0.54, 0.140, 0.135, e = 0.28)
        rbox(b, dark, Vec3(0.37, 0.0, 0.634), 0.150, 0.110, 0.006, e = 0.3)
        rbox(b, line, Vec3(0.37, 0.0, 0.641), 0.135, 0.003, 0.002, e = 0.5)
        for (side in intArrayOf(1, -1)) rbox(b, dark, Vec3(0.125, side * 0.058, 0.634), 0.042, 0.042, 0.006, e = 1.0)
        rbox(b, interior("armrest", SEAT, Kind.LEATHER), Vec3(-0.28, 0.0, 0.662), 0.22, 0.128, 0.038, e = 0.35)
    }
}
