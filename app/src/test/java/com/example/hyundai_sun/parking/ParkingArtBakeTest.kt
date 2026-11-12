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
import kotlin.math.cos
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
        asphalt("asphalt", 0x7E848B, 11, patches = true)
        asphalt("street", 0x666B72, 23, patches = false)
        grass()
        pavers("sidewalk", 0xE4E2DD, 0.30, 0.30, 31, stagger = false)
        pavers("plaza", 0xE9DFCF, 0.60, 0.40, 37, stagger = true)
        water()
        roof("roof", 0xE9EBEE, 53)
        roof("roof_warm", 0xE6D9C7, 59)
        glassRoof()
        tree("tree_zelkova", 101, leaves = listOf(0x4F7A36, 0x6D9640, 0x93A84C, 0xB59443, 0xC07A38), clumps = 230, ragged = 0.20)
        tree("tree_ginkgo", 202, leaves = listOf(0xC79A1E, 0xE2B52C, 0xF1CF4A, 0xF7E27A), clumps = 210, ragged = 0.16)
        tree("tree_pine", 303, leaves = listOf(0x2F5236, 0x3D6844, 0x52804F, 0x6E9A5C), clumps = 260, ragged = 0.28, needles = true)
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
            var k = big * 18 + mid * 10 + grain * 16
            if (patches) {
                val p = n.fbm(u + 0.7, v + 0.2, 4, 2)
                if (p > 0.66) k -= 9 * min(1.0, (p - 0.66) * 12)
            }
            rgb(br + k, bg + k, bb + k * 1.05)
        }
        val g = gfx(img)
        val r = java.util.Random(seed * 7L)
        // 골재: 작은 밝은 점과 어두운 점
        repeat(5200) {
            val x = r.nextDouble() * size; val y = r.nextDouble() * size
            val s = 0.6 + r.nextDouble() * 1.4
            val light = r.nextDouble() < 0.55
            g.color = if (light) Color(255, 255, 255, 30 + r.nextInt(50)) else Color(0, 0, 0, 30 + r.nextInt(45))
            wrapped(g, size) { dx, dy -> g.fill(Ellipse2D.Double(x + dx, y + dy, s, s)) }
        }
        // 가는 균열
        if (patches) {
            g.stroke = BasicStroke(0.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            repeat(5) {
                var x = r.nextDouble() * size; var y = r.nextDouble() * size
                var a = r.nextDouble() * 2 * PI
                g.color = Color(30, 32, 36, 70)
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
            val r = 110 + big * 30 + mid * 18 + dry * 60
            val gg = 146 + big * 34 + mid * 20 + dry * 14
            val b = 78 + big * 14 + mid * 8 - dry * 6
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
            g.color = if (light) Color(200, 220, 140, 40 + r.nextInt(50)) else Color(40, 70, 30, 40 + r.nextInt(45))
            wrapped(g, size) { dx, dy -> g.draw(Line2D.Double(x + dx, y + dy, x + dx + cos(a) * l, y + dy + sin(a) * l)) }
        }
        g.dispose()
        save(img, "grass")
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
            val k = (n.fbm(u, v, 3, 3) - 0.5) * 12 + (n.value(u, v, 128) - 0.5) * 10 + (n.value(u, v, 32) - 0.5) * 6
            rgb(br + k, bg + k, bb + k)
        }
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
     * 위에서 본 나무(높이맵 방식). 잎 덩어리마다 둥근 돔 높이를 두고 겹치면 높은 쪽(max)이 보인다.
     * 여기에 잎 크기 노이즈를 더해 표면 법선을 구하고, 그림 위쪽 하늘에서 오는 빛으로 음영(덩어리 사이 틈은 어둡다).
     * 색은 덩어리마다 팔레트에서 고르고 잎 노이즈로 섞는다. 가장자리는 높이가 0 이 되는 곳(들쭉날쭉).
     */
    private fun tree(name: String, seed: Int, leaves: List<Int>, clumps: Int, ragged: Double, needles: Boolean = false) {
        val size = 384
        val r = java.util.Random(seed.toLong())
        val noise = Noise(seed + 1)
        val c = size / 2.0
        val crown = size / 2.0 * 0.86
        class Clump(val x: Double, val y: Double, val rad: Double, val base: Double, val tone: Double)
        val lobes = DoubleArray(10) { 1 - ragged * r.nextDouble() }
        fun edge(a: Double): Double {
            val t = (a / (2 * PI) * 10).mod(10.0)
            val i = t.toInt(); val f = t - i; val sm = f * f * (3 - 2 * f)
            return lobes[i] + (lobes[(i + 1) % 10] - lobes[i]) * sm
        }
        val list = (0 until clumps).map {
            val a = r.nextDouble() * 2 * PI
            val d = sqrt(r.nextDouble()) * edge(a)
            val rad = crown * (if (needles) 0.10 + r.nextDouble() * 0.08 else 0.13 + r.nextDouble() * 0.12)
            val dist = d * (crown - rad * 0.7)
            Clump(c + cos(a) * dist, c + sin(a) * dist, rad, (1 - d * d) * crown * 0.55 + r.nextDouble() * crown * 0.06, r.nextDouble())
        }
        // 공간 격자로 덩어리 찾기 가속
        val cell = 24
        val grid = HashMap<Int, MutableList<Clump>>()
        for (k in list) {
            val x0 = ((k.x - k.rad) / cell).toInt(); val x1 = ((k.x + k.rad) / cell).toInt()
            val y0 = ((k.y - k.rad) / cell).toInt(); val y1 = ((k.y + k.rad) / cell).toInt()
            for (gx in x0..x1) for (gy in y0..y1) grid.getOrPut(gx * 1000 + gy) { ArrayList() } += k
        }
        val hgt = DoubleArray(size * size) { -1.0 }
        val col = DoubleArray(size * size)
        val leaf = if (needles) 96 else 64
        for (y in 0 until size) for (x in 0 until size) {
            var best = -1.0
            var bc = 0.0
            for (k in grid[(x / cell) * 1000 + y / cell] ?: continue) {
                val dx = x - k.x; val dy = y - k.y
                val q = 1 - (dx * dx + dy * dy) / (k.rad * k.rad)
                if (q <= 0) continue
                val h = k.base + sqrt(q) * k.rad * 0.8
                if (h > best) { best = h; bc = k.tone }
            }
            if (best < 0) continue
            val u = x.toDouble() / size; val v = y.toDouble() / size
            // 잎 크기 요철
            val bump = (noise.value(u, v, leaf) - 0.5) * 7 + (noise.value(u + 0.3, v, leaf * 2) - 0.5) * 4 +
                (if (needles) (noise.value(u * 1.0, v + 0.5, leaf * 3) - 0.5) * 5 else 0.0)
            hgt[y * size + x] = best + bump
            col[y * size + x] = bc
        }
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        // 빛: 그림 위쪽(북) 하늘에서 비스듬히
        val lx = 0.0; val ly = -0.55; val lz = 0.835
        for (y in 1 until size - 1) for (x in 1 until size - 1) {
            val i = y * size + x
            val h = hgt[i]
            if (h < 0) continue
            fun at(xx: Int, yy: Int) = hgt[yy * size + xx].let { if (it < 0) h - 12 else it }
            val gx = (at(x + 1, y) - at(x - 1, y)) / 2
            val gy = (at(x, y + 1) - at(x, y - 1)) / 2
            val nl = sqrt(gx * gx + gy * gy + 1)
            val nx = -gx / nl; val ny = -gy / nl; val nz = 1 / nl
            val lambert = max(0.0, nx * lx + ny * ly + nz * lz)
            // 틈새 그늘: 주변보다 낮으면 어둡게
            var around = 0.0; var cnt = 0
            for (dy in -6..6 step 3) for (dx in -6..6 step 3) {
                val xx = (x + dx).coerceIn(0, size - 1); val yy = (y + dy).coerceIn(0, size - 1)
                around += hgt[yy * size + xx].let { if (it < 0) h - 20 else it }; cnt++
            }
            val cavity = ((h - around / cnt) / 10).coerceIn(-1.0, 0.6)
            val height = (h / (crown * 0.75)).coerceIn(0.0, 1.0)
            val shade = (0.38 + 0.62 * lambert) * (0.82 + 0.25 * cavity) * (0.80 + 0.28 * height)
            val tint = (noise.value(x.toDouble() / size, y.toDouble() / size, 32) - 0.5) * 0.18
            // 팔레트 위치: 넓은 노이즈 70% + 덩어리 30% → 색이 덩어리 경계에서 끊기지 않고 번진다
            val pos = ((noise.fbm(x.toDouble() / size, y.toDouble() / size, 3, 3) - 0.5) * 1.8 + 0.5) * 0.7 + col[i] * 0.3
            val base = palette(leaves, pos.coerceIn(0.0, 1.0))
            val cr = (base shr 16 and 255) * (shade + tint)
            val cg = (base shr 8 and 255) * (shade + tint * 0.6)
            val cb = (base and 255) * (shade + tint * 0.3)
            // 가장자리: 높이가 낮은 바깥 1~2 px 은 반투명
            val edgeA = (h / 6).coerceIn(0.35, 1.0)
            img.setRGB(x, y, ((255 * edgeA).toInt() shl 24) or (cr.toInt().coerceIn(0, 255) shl 16) or (cg.toInt().coerceIn(0, 255) shl 8) or cb.toInt().coerceIn(0, 255))
        }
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
