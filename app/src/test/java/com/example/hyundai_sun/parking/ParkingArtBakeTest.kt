package com.example.hyundai_sun.parking

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.MultipleGradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 주차 모드 항공 지도의 질감과 나무 그림을 만든다(앱 에셋 → 웹 미리보기도 같은 파일).
 *   PARKING_ART=1 sh ./gradlew :app:testDebugUnitTest --tests '*ParkingArtBakeTest*'
 * 질감은 가장자리가 이어지는 반복 무늬(주기 노이즈). 크기(한 장이 몇 m 인지)는 [ParkingArt] 에 있다.
 * 나무는 위에서 본 수관: 잎 덩어리 수백 개를 아래(어두움)부터 위(밝음)로 쌓고, 빛은 그림 위쪽에서 온다
 * (지도에서는 그림 위쪽을 해 방위로 돌려 그린다).
 */
class ParkingArtBakeTest {
    private val out = File("src/main/assets/parking")

    // ---------- 주기 노이즈 (한 장 안에서 격자가 감긴다)
    private class Noise(seed: Int) {
        private val perm = IntArray(512).also { p ->
            val r = java.util.Random(seed.toLong())
            val base = (0 until 256).shuffled(r)
            for (i in 0 until 512) p[i] = base[i and 255]
        }
        private fun h(x: Int, y: Int) = perm[(perm[x and 255] + y) and 511] / 255.0
        /** 0~1, 주기 period 격자. u, v 는 0~1 (타일 좌표). */
        fun value(u: Double, v: Double, period: Int): Double {
            val x = u * period
            val y = v * period
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val fx = x - x0
            val fy = y - y0
            val sx = fx * fx * (3 - 2 * fx)
            val sy = fy * fy * (3 - 2 * fy)
            fun g(i: Int, j: Int) = h(Math.floorMod(i, period), Math.floorMod(j, period))
            val a = g(x0, y0) + (g(x0 + 1, y0) - g(x0, y0)) * sx
            val b = g(x0, y0 + 1) + (g(x0 + 1, y0 + 1) - g(x0, y0 + 1)) * sx
            return a + (b - a) * sy
        }
        fun fbm(u: Double, v: Double, base: Int, octaves: Int): Double {
            var sum = 0.0
            var amp = 0.5
            var norm = 0.0
            var p = base
            repeat(octaves) { sum += value(u, v, p) * amp; norm += amp; amp *= 0.5; p *= 2 }
            return sum / norm
        }
    }

    private fun rgb(r: Double, g: Double, b: Double) =
        (255 shl 24) or (r.coerceIn(0.0, 255.0).toInt() shl 16) or (g.coerceIn(0.0, 255.0).toInt() shl 8) or b.coerceIn(0.0, 255.0).toInt()

    private fun save(img: BufferedImage, name: String) {
        out.mkdirs()
        ImageIO.write(img, "png", File(out, "$name.png"))
    }

    private fun tile(size: Int, f: (u: Double, v: Double, x: Int, y: Int) -> Int): BufferedImage {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until size) for (x in 0 until size) img.setRGB(x, y, f(x.toDouble() / size, y.toDouble() / size, x, y))
        return img
    }

    /** 반복 무늬 위에 점·선 등을 그릴 때 가장자리를 넘는 것은 반대편에도 그린다. */
    private fun wrapped(g: java.awt.Graphics2D, size: Int, draw: (dx: Int, dy: Int) -> Unit) {
        for (dx in intArrayOf(-size, 0, size)) for (dy in intArrayOf(-size, 0, size)) draw(dx, dy)
    }

    private fun gfx(img: BufferedImage) = img.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    }

    @Test fun bake() {
        assumeTrue(System.getenv("PARKING_ART") != null)
        asphalt("asphalt", 0x7D8083, 11, patches = true)
        asphalt("street", 0x65686C, 23, patches = false)
        grass()
        macro()
        pavers("sidewalk", 0xE4E2DD, 0.30, 0.30, 31, stagger = false)
        pavers("plaza", 0xE9DFCF, 0.60, 0.40, 37, stagger = true)
        water()
        roof("roof", 0xC9CDD1, 53)
        roof("roof_warm", 0xD3C6B4, 59)
        glassRoof()
        // 종마다 3가지(씨앗만 다름). ParkingArt.treeAsset 이 나무 위치로 고른다.
        for ((v, suffix) in listOf("", "_2", "_3").withIndex()) {
            tree("tree_zelkova$suffix", 101 + v * 17, leaves = listOf(0x435C36, 0x58723E, 0x748646, 0x958748, 0xA6763F), clumps = 95, ragged = 0.24)
            tree("tree_ginkgo$suffix", 202 + v * 17, leaves = listOf(0xB08A28, 0xC9A032, 0xD9B648, 0xE4C766), clumps = 85, ragged = 0.20)
            tree("tree_pine$suffix", 303 + v * 17, leaves = listOf(0x2C4430, 0x37523A, 0x456345, 0x587453), clumps = 150, ragged = 0.30, needles = true)
        }
    }

    /** 아스팔트: 고운 입자 + 골재 점(밝고 어두운) + 큰 얼룩(보수 자국) + 가는 균열. 한 장 4 m. */
    private fun asphalt(name: String, base: Int, seed: Int, patches: Boolean) {
        val size = 512
        val n = Noise(seed)
        val br = (base shr 16 and 255).toDouble(); val bg = (base shr 8 and 255).toDouble(); val bb = (base and 255).toDouble()
        val img = tile(size) { u, v, _, _ ->
            val big = n.fbm(u, v, 3, 3) - 0.5
            val mid = n.fbm(u + 0.37, v + 0.11, 24, 3) - 0.5
            val grain = n.value(u, v, 256) - 0.5
            // 4 m 마다 반복되는 큰 얼룩은 약하게(넓은 변화는 macro 가 맡는다), 고운 입자는 그대로
            var k = big * 6 + mid * 7 + grain * 15
            if (patches) {
                val p = n.fbm(u + 0.7, v + 0.2, 4, 2)
                if (p > 0.70) k -= 5 * min(1.0, (p - 0.70) * 12)
            }
            rgb(br + k, bg + k, bb + k)
        }
        val g = gfx(img)
        val r = java.util.Random(seed * 7L)
        // 골재: 작은 밝은 점과 어두운 점
        repeat(7000) {
            val x = r.nextDouble() * size; val y = r.nextDouble() * size
            val s = 0.5 + r.nextDouble() * 1.1
            val light = r.nextDouble() < 0.55
            g.color = if (light) Color(255, 255, 255, 22 + r.nextInt(40)) else Color(0, 0, 0, 22 + r.nextInt(36))
            wrapped(g, size) { dx, dy -> g.fill(Ellipse2D.Double(x + dx, y + dy, s, s)) }
        }
        // 가는 균열
        if (patches) {
            g.stroke = BasicStroke(0.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            repeat(3) {
                var x = r.nextDouble() * size; var y = r.nextDouble() * size
                var a = r.nextDouble() * 2 * PI
                g.color = Color(30, 32, 36, 55)
                repeat(40) {
                    a += (r.nextDouble() - 0.5) * 0.9
                    val nx = x + cos(a) * 4; val ny = y + sin(a) * 4
                    wrapped(g, size) { dx, dy -> g.draw(Line2D.Double(x + dx, y + dy, nx + dx, ny + dy)) }
                    x = nx; y = ny
                }
            }
        }
        g.dispose()
        save(img, name)
    }

    /** 잔디: 색 얼룩 + 잎 결(짧은 선 수천 개). 한 장 4 m. 11월이라 군데군데 누렇다. */
    private fun grass() {
        val size = 512
        val n = Noise(71)
        val img = tile(size) { u, v, _, _ ->
            val big = n.fbm(u, v, 4, 3)
            val mid = n.fbm(u + 0.3, v + 0.6, 32, 2)
            val dry = max(0.0, n.fbm(u + 0.5, v, 3, 2) - 0.56) * 1.4
            // 11월 잔디: 채도 낮은 올리브 초록, 군데군데 마른 황갈색
            val r = 96 + big * 22 + mid * 14 + dry * 70
            val gg = 122 + big * 26 + mid * 16 + dry * 30
            val b = 72 + big * 10 + mid * 6 + dry * 8
            rgb(r, gg, b)
        }
        val g = gfx(img)
        val r = java.util.Random(72)
        g.stroke = BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        repeat(16000) {
            val x = r.nextDouble() * size; val y = r.nextDouble() * size
            val a = r.nextDouble() * 2 * PI
            val l = 2.0 + r.nextDouble() * 4.0
            val light = r.nextDouble() < 0.5
            g.color = if (light) Color(196, 204, 150, 30 + r.nextInt(40)) else Color(36, 56, 30, 34 + r.nextInt(40))
            wrapped(g, size) { dx, dy -> g.draw(Line2D.Double(x + dx, y + dy, x + dx + cos(a) * l, y + dy + sin(a) * l)) }
        }
        g.dispose()
        save(img, "grass")
    }

    /**
     * 매크로 얼룩: 회색 바닥·잔디 위에 덧칠하는 넓은 밝음/어두움(검정·흰색 + 알파). 한 장 37 m 라 4 m 질감 반복과 박자가 안 맞는다.
     * 기름·물 자국 같은 어두운 얼룩이 조금 더 많다.
     */
    private fun macro() {
        val size = 256
        val n = Noise(81)
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until size) for (x in 0 until size) {
            val u = x.toDouble() / size; val v = y.toDouble() / size
            val k = (n.fbm(u, v, 4, 4) - 0.5) * 2.2 + (n.fbm(u + 0.4, v + 0.7, 12, 2) - 0.5) * 0.6
            val dark = k < 0
            val a = (abs(k) * (if (dark) 70 else 46)).coerceIn(0.0, 60.0).toInt()
            img.setRGB(x, y, (a shl 24) or (if (dark) 0x101418 else 0xFFFFFF))
        }
        save(img, "macro")
    }

    /** 보도블록·광장 석재: 블록마다 다른 톤, 줄눈, 표면 입자. 한 장 3 m(보도) / 4.8 m(광장). */
    private fun pavers(name: String, base: Int, wM: Double, hM: Double, seed: Int, stagger: Boolean) {
        val size = 512
        val tileM = if (stagger) 4.8 else 3.0
        val n = Noise(seed)
        val r = java.util.Random(seed * 3L)
        val cols = (tileM / wM).toInt()
        val rows = (tileM / hM).toInt()
        val tone = Array(rows) { DoubleArray(cols) { (r.nextDouble() - 0.5) * 16 } }
        val br = (base shr 16 and 255).toDouble(); val bg = (base shr 8 and 255).toDouble(); val bb = (base and 255).toDouble()
        val img = tile(size) { u, v, _, _ ->
            val row = min(rows - 1, (v * rows).toInt())
            val shift = if (stagger && row % 2 == 1) 0.5 / cols else 0.0
            val uu = (u + shift).mod(1.0)
            val col = min(cols - 1, (uu * cols).toInt())
            val fx = uu * cols - col
            val fy = v * rows - row
            val joint = min(min(fx, 1 - fx) * wM, min(fy, 1 - fy) * hM)
            val j = if (joint < 0.010) -22.0 else if (joint < 0.020) -8.0 * (0.020 - joint) / 0.01 else 0.0
            val k = tone[row][col] + (n.value(u, v, 128) - 0.5) * 14 + (n.fbm(u, v, 6, 2) - 0.5) * 10 + j
            rgb(br + k, bg + k, bb + k)
        }
        save(img, name)
    }

    /** 물: 짙은 청록 + 바람 물결(가로로 늘어난 노이즈) + 반짝임. 한 장 8 m. */
    private fun water() {
        val size = 512
        val n = Noise(91)
        val img = tile(size) { u, v, _, _ ->
            val swell = n.fbm(u, v, 2, 3)
            val ripple = n.value(u * 1.0, v, 64) * 0.6 + n.value(u, v, 128) * 0.4
            val streak = n.fbm(u, v * 1.0, 8, 2)
            val k = (swell - 0.5) * 22 + (ripple - 0.5) * 26 + (streak - 0.5) * 10
            rgb(118 + k * 0.7, 160 + k, 186 + k * 1.1)
        }
        val g = gfx(img)
        val r = java.util.Random(92)
        repeat(900) {
            val x = r.nextDouble() * size; val y = r.nextDouble() * size
            g.color = Color(255, 255, 255, 40 + r.nextInt(70))
            val l = 3 + r.nextDouble() * 9
            g.stroke = BasicStroke(0.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            wrapped(g, size) { dx, dy -> g.draw(Line2D.Double(x + dx, y + dy, x + dx + l, y + dy + (r.nextDouble() - 0.5))) }
        }
        g.dispose()
        save(img, "water")
    }

    /** 평지붕: 밝은 방수 도막 + 자갈 입자 + 얼룩. 한 장 6 m. */
    private fun roof(name: String, base: Int, seed: Int) {
        val size = 256
        val n = Noise(seed)
        val br = (base shr 16 and 255).toDouble(); val bg = (base shr 8 and 255).toDouble(); val bb = (base and 255).toDouble()
        val img = tile(size) { u, v, _, _ ->
            // 방수 시트 이음(1.5 m 간격, 살짝 밝은 띠 + 그늘 선) + 얼룩 + 고운 자갈
            val fy = (v * 4).mod(1.0)
            val seam = if (fy < 0.012) -16.0 else if (fy < 0.035) 6.0 else 0.0
            val k = (n.fbm(u, v, 3, 3) - 0.5) * 22 + (n.value(u, v, 128) - 0.5) * 14 + (n.value(u, v, 32) - 0.5) * 8 + seam
            rgb(br + k, bg + k, bb + k)
        }
        val g = gfx(img)
        val r = java.util.Random(seed * 5L)
        // 물 고였던 자국(옅은 어두운 얼룩)
        repeat(4) {
            val x = r.nextDouble() * size; val y = r.nextDouble() * size; val w = 20 + r.nextDouble() * 40; val h = 10 + r.nextDouble() * 24
            g.color = Color(40, 46, 52, 18)
            wrapped(g, size) { dx, dy -> g.fill(Ellipse2D.Double(x + dx, y + dy, w, h)) }
        }
        g.dispose()
        save(img, name)
    }

    /** 유리 커튼월 옥상(위에서 보이는 유리 지붕·천창): 4 m 판, 하늘 반사 그라데이션, 판마다 다른 반사. 한 장 12 m. */
    private fun glassRoof() {
        val size = 256
        val n = Noise(61)
        val r = java.util.Random(62)
        val panels = 3
        val tone = Array(panels) { DoubleArray(panels) { r.nextDouble() } }
        val img = tile(size) { u, v, _, _ ->
            val i = min(panels - 1, (u * panels).toInt()); val j = min(panels - 1, (v * panels).toInt())
            val fx = u * panels - i; val fy = v * panels - j
            val frame = min(min(fx, 1 - fx), min(fy, 1 - fy)) < 0.025
            if (frame) return@tile rgb(150.0, 160.0, 172.0)
            val t = tone[j][i]
            val sky = 0.5 + 0.5 * (fy - 0.5) * (if (t > 0.5) 1 else -1) + (n.fbm(u, v, 4, 2) - 0.5) * 0.3
            rgb(150 + sky * 50 + t * 16, 170 + sky * 46 + t * 12, 192 + sky * 40 + t * 10)
        }
        save(img, "roof_glass")
    }

    /**
     * 위에서 본 나무(잎 송이 방식, 게임 항공 뷰처럼).
     * 1) 큰 가지 덩어리(lump) 몇 개의 합집합이 수관 윤곽이 된다(들쭉날쭉).
     * 2) 그 안에 잎 송이 수천 개를 뿌리고 높이(덩어리 돔) 순으로 낮은 것부터 칠한다.
     *    송이 밝기 = 덩어리 법선 x 그림 위쪽(북) 하늘 빛 x 깊이(낮을수록 어둡다). 송이마다 빛 쪽에 밝은 잎 끝.
     * 3) 덩어리 안쪽 바닥은 짙은 그늘색: 송이 사이 틈이 어둡게 보인다. 가장자리는 틈이 그대로 비친다.
     * 소나무는 송이 대신 바늘잎 다발(짧은 선 여러 개)을 그린다.
     */
    private fun tree(name: String, seed: Int, leaves: List<Int>, clumps: Int, ragged: Double, needles: Boolean = false) {
        val size = 384
        val r = java.util.Random(seed.toLong())
        val noise = Noise(seed + 1)
        val c = size / 2.0
        val crown = size / 2.0 * 0.86
        class Lump(val x: Double, val y: Double, val rad: Double, val top: Double)
        val lumpCount = if (needles) 11 + r.nextInt(4) else 11 + r.nextInt(4)
        val lumps = ArrayList<Lump>()
        // 가운데 큰 덩어리 하나 + 둘레 덩어리
        lumps += Lump(c + (r.nextDouble() - 0.5) * 14, c + (r.nextDouble() - 0.5) * 14, crown * (if (needles) 0.42 else 0.46), crown * 0.58)
        repeat(lumpCount) {
            val a = it * 2 * PI / lumpCount + (r.nextDouble() - 0.5) * 0.7
            val rad = crown * (if (needles) 0.26 + r.nextDouble() * 0.12 else 0.24 + r.nextDouble() * 0.16) * (1 - ragged * 0.5 * r.nextDouble())
            // 활엽수는 덩어리를 두 겹(바깥·중간)으로: 꽃잎처럼 한 줄로 둘러싸인 모양을 피한다
            val ring = if (!needles && it % 3 == 1) 0.45 + r.nextDouble() * 0.2 else 1.0
            val d = (crown - rad - r.nextDouble() * crown * ragged * 0.6) * ring
            lumps += Lump(c + cos(a) * d, c + sin(a) * d, rad, crown * (if (needles) 0.30 + r.nextDouble() * 0.16 else 0.40 + r.nextDouble() * 0.14 + (1 - ring) * 0.2))
        }
        fun dome(x: Double, y: Double): Pair<Double, Lump>? {
            var best = -1.0; var bl: Lump? = null
            for (l in lumps) {
                val q = 1 - ((x - l.x).pow(2) + (y - l.y).pow(2)) / (l.rad * l.rad)
                if (q <= 0) continue
                val h = l.top + sqrt(q) * l.rad * (if (needles) 0.55 else 0.40)
                if (h > best) { best = h; bl = l }
            }
            return bl?.let { best to it }
        }
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics().apply { setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON) }
        val deep = palette(leaves, 0.0)
        // 안쪽 그늘(덩어리를 조금 줄여서): 송이 사이 틈
        for (l in lumps) {
            g.color = darker(deep, 0.42, 235)
            val rr = l.rad - 9
            if (rr > 0) g.fill(Ellipse2D.Double(l.x - rr, l.y - rr, rr * 2, rr * 2))
        }
        class Leaf(val x: Double, val y: Double, val h: Double, val lump: Lump)
        val count = if (needles) 2600 else 5200
        val list = ArrayList<Leaf>(count)
        var tries = 0
        while (list.size < count && tries < count * 20) {
            tries++
            val x = c + (r.nextDouble() * 2 - 1) * crown * 1.05
            val y = c + (r.nextDouble() * 2 - 1) * crown * 1.05
            val (h, l) = dome(x, y) ?: continue
            list += Leaf(x, y, h + (r.nextDouble() - 0.5) * 8, l)
        }
        list.sortBy { it.h }
        val maxH = list.maxOf { it.h }; val minH = list.minOf { it.h }
        val lx = 0.0; val ly = -0.62; val lz = 0.78
        for (leaf in list) {
            val l = leaf.lump
            val rx = (leaf.x - l.x) / l.rad; val ry = (leaf.y - l.y) / l.rad
            // 덩어리 법선은 약하게(+잎 결 노이즈): 덩어리 경계가 공처럼 도드라지지 않게
            val bn = (if (needles) 1.0 else 0.6)
            val nx0 = rx * bn + (noise.value(leaf.x / size, leaf.y / size, 48) - 0.5) * 0.5
            val ny0 = ry * bn + (noise.value(leaf.x / size + 0.5, leaf.y / size, 48) - 0.5) * 0.5
            val nz0 = sqrt(max(0.0, 1 - nx0 * nx0 - ny0 * ny0)) + 0.35
            val nl = sqrt(nx0 * nx0 + ny0 * ny0 + nz0 * nz0)
            val lambert = max(0.0, (nx0 * lx + ny0 * ly + nz0 * lz) / nl)
            val depth = (leaf.h - minH) / (maxH - minH)
            val u = leaf.x / size; val v = leaf.y / size
            val pos = ((noise.fbm(u, v, 3, 3) - 0.5) * 1.9 + 0.5) * 0.75 + r.nextDouble() * 0.25
            val base = palette(leaves, pos.coerceIn(0.0, 1.0))
            val k = (0.42 + 0.66 * lambert) * (0.62 + 0.42 * depth) * (0.92 + r.nextDouble() * 0.16)
            val col = darker(base, k, 255)
            if (needles) {
                // 바늘잎 다발: 가운데서 바깥(수관 바깥 방향 쪽으로 조금 치우침)으로 짧은 선
                val out = atan2(leaf.y - c, leaf.x - c)
                g.stroke = BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                val n = 6 + r.nextInt(4)
                repeat(n) { j ->
                    val a = out + (j - n / 2.0) * 0.42 + (r.nextDouble() - 0.5) * 0.3
                    val len = 5.0 + r.nextDouble() * 6.0
                    g.color = if (j % 3 == 0) lighter(col.rgb, 0.10 * lambert) else col
                    g.draw(Line2D.Double(leaf.x, leaf.y, leaf.x + cos(a) * len, leaf.y + sin(a) * len))
                }
            } else {
                // 잎 송이 = 작은 잎 3~5장. 위쪽(빛 쪽) 잎이 조금 밝다
                val n = 3 + r.nextInt(3)
                repeat(n) { j ->
                    val ox = (r.nextDouble() - 0.5) * 7; val oy = (r.nextDouble() - 0.5) * 7
                    val rad = 2.2 + r.nextDouble() * 2.6
                    val asp = 0.55 + r.nextDouble() * 0.35
                    val t = g.transform
                    g.translate(leaf.x + ox, leaf.y + oy); g.rotate(r.nextDouble() * PI)
                    val lit = if (oy < 0) 1.0 + 0.10 * lambert else 0.94
                    g.color = darker(base, k * lit, 255)
                    g.fill(Ellipse2D.Double(-rad, -rad * asp, rad * 2, rad * 2 * asp))
                    g.transform = t
                }
            }
        }
        g.dispose()
        save(softenAlpha(img), name)
    }

    private fun palette(colors: List<Int>, t: Double): Int {
        val f = t * (colors.size - 1)
        val i = f.toInt().coerceIn(0, colors.size - 2)
        val k = f - i
        fun ch(sh: Int) = ((colors[i] shr sh and 255) * (1 - k) + (colors[i + 1] shr sh and 255) * k).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun softenAlpha(img: BufferedImage): BufferedImage {
        val w = img.width; val h = img.height
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) {
            var a = 0; var cnt = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until w && yy in 0 until h) { a += img.getRGB(xx, yy) ushr 24; cnt++ }
            }
            val p = img.getRGB(x, y)
            val alpha = min(p ushr 24, a / cnt + 30).coerceAtMost(255)
            out.setRGB(x, y, (alpha shl 24) or (p and 0xFFFFFF))
        }
        return out
    }

    private fun darker(c: Int, k: Double, a: Int) = Color(((c shr 16 and 255) * k).toInt().coerceIn(0, 255), ((c shr 8 and 255) * k).toInt().coerceIn(0, 255), ((c and 255) * k).toInt().coerceIn(0, 255), a)
    private fun lighter(c: Int, k: Double): Color {
        fun ch(v: Int) = (v + (255 - v) * k).toInt().coerceIn(0, 255)
        return Color(ch(c shr 16 and 255), ch(c shr 8 and 255), ch(c and 255))
    }

}
