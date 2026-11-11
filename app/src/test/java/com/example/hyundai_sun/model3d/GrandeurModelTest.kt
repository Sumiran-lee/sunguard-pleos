package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.VehicleGeometries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** 3D 모델의 치수와 구성 검사. 미리보기 그림을 app/build/model-preview/ 에 남긴다. */
class GrandeurModelTest {

    private val model = GrandeurModel.model

    private fun bounds(filter: (Part) -> Boolean): Pair<Vec3, Vec3> {
        val lo = doubleArrayOf(1e9, 1e9, 1e9)
        val hi = doubleArrayOf(-1e9, -1e9, -1e9)
        for (part in model.parts.filter(filter)) for (i in 0 until part.vertexCount) for (k in 0..2) {
            val value = part.vertices[i * Part.STRIDE + k].toDouble()
            lo[k] = min(lo[k], value)
            hi[k] = max(hi[k], value)
        }
        return Vec3(lo[0], lo[1], lo[2]) to Vec3(hi[0], hi[1], hi[2])
    }

    @Test
    fun photoBasedBodyStaysWithinItsReferenceEnvelope() {
        val (lo, hi) = bounds { it.name == "body" || it.name == "body:top" || it.name.startsWith("glass:") || it.name.startsWith("roof:") }
        // Rounded bumper tips and panel recesses are photo approximations (within 4 cm).
        assertEquals(5.035, hi.x - lo.x, 0.04)
        assertEquals(1.460, hi.z, 0.01)
        // 폭은 사이드미러를 뺀 차체. 미러는 body 재질이라 따로 뺀다.
        val ys = model.part("body")!!.vertices
        var halfWidth = 0.0
        for (o in ys.indices step Part.STRIDE) {
            if (ys[o] in -1.0f..0.5f && ys[o + 2] < 0.8f) halfWidth = max(halfWidth, abs(ys[o + 1].toDouble()))
        }
        assertEquals(1.88, halfWidth * 2, 0.04)
        assertEquals(VehicleGeometries.GRANDEUR.frontBumperX, hi.x, 0.02)
    }

    @Test
    fun everyNormalIsUnitLength() {
        for (part in model.parts) for (i in 0 until part.vertexCount) {
            val o = i * Part.STRIDE
            for (k in 0 until Part.STRIDE) assertTrue("${part.name} non-finite vertex $i", part.vertices[o + k].isFinite())
            val l = part.vertices[o + 3].toDouble().pow(2) + part.vertices[o + 4].toDouble().pow(2) + part.vertices[o + 5].toDouble().pow(2)
            assertEquals("${part.name} 꼭짓점 $i", 1.0, l, 1e-3)
        }
    }

    @Test
    fun hasEveryPartTheScreensNeed() {
        for (zone in RoofZone.entries) assertNotNull(model.part("roof:${zone.name}"))
        for (curtain in Curtain.entries) assertNotNull(model.part("curtain:${curtain.name}"))
        for (seat in VehicleGeometries.GRANDEUR.seats) assertNotNull(model.part("seat:${seat.name}"))
        for (name in listOf("glass:WINDSHIELD", "glass:LEFT_ROW1", "glass:RIGHT_ROW2", "glass:REAR_GLASS", "screen", "lamp:drl", "lamp:rear")) {
            assertNotNull(name, model.part(name))
        }
        assertEquals(4, model.wheels.size)
        assertTrue("꼭짓점 ${model.vertexCount}", model.vertexCount in 30_000..1_000_000)
    }

    @Test
    fun rearDeckIsClosedAcrossTheTail() {
        val body = model.part("body")!!.vertices
        for (y in listOf(-0.43, -0.21, 0.0, 0.21, 0.43)) for (z in listOf(0.932, 0.957, 0.982)) {
            val expected = GrandeurModel.NOSE_X - GrandeurBody.rearPoint(kotlin.math.abs(y), z)!!.x
            var closest = Double.POSITIVE_INFINITY
            for (o in body.indices step Part.STRIDE * 3) {
                val b = o + Part.STRIDE; val c = b + Part.STRIDE
                val ay = body[o + 1].toDouble(); val az = body[o + 2].toDouble()
                val by = body[b + 1].toDouble(); val bz = body[b + 2].toDouble()
                val cy = body[c + 1].toDouble(); val cz = body[c + 2].toDouble()
                val area = (by-ay)*(cz-az)-(cy-ay)*(bz-az)
                if (kotlin.math.abs(area) < 1e-12) continue
                val u = ((y-ay)*(cz-az)-(cy-ay)*(z-az))/area
                val v = ((by-ay)*(z-az)-(y-ay)*(bz-az))/area
                if (u >= -1e-7 && v >= -1e-7 && u+v <= 1.0000001) {
                    val x = body[o]*(1-u-v)+body[b]*u+body[c]*v
                    closest = min(closest, x)
                }
            }
            assertEquals("rear surface y=$y z=$z", expected, closest, 0.015)
        }
    }

    @Test
    fun cabinGlazingHasOneSurfaceWithoutOverlappingLidStrips() {
        val glazing = model.parts.filter { it.name.startsWith("roof:") || it.name == "glass:WINDSHIELD" }
        // Samples stay inside the panes, away from the opaque windshield header.
        for (x in listOf(-0.127, 0.031, 0.071, 0.410, 0.560)) for (y in listOf(0.083, 0.193, 0.283)) {
            var hits = 0
            for (part in glazing) {
                val a = part.vertices
                for (o in a.indices step Part.STRIDE * 3) {
                    val b = o + Part.STRIDE; val c = b + Part.STRIDE
                    val ax = a[o].toDouble(); val ay = a[o + 1].toDouble()
                    val bx = a[b].toDouble(); val by = a[b + 1].toDouble()
                    val cx = a[c].toDouble(); val cy = a[c + 1].toDouble()
                    val area = (bx-ax)*(cy-ay)-(cx-ax)*(by-ay)
                    if (abs(area) < 1e-12) continue
                    val u = ((x-ax)*(cy-ay)-(cx-ax)*(y-ay))/area
                    val v = ((bx-ax)*(y-ay)-(x-ax)*(by-ay))/area
                    if (u > 1e-8 && v > 1e-8 && u+v < 1-1e-8) hits++
                }
            }
            assertEquals("one glass layer at x=$x y=$y", 1, hits)
        }
    }

    @Test
    fun seatsSitInsideTheCabin() {
        val (lo, hi) = bounds { it.name.startsWith("seat:") }
        assertTrue(lo.z > 0.30 && hi.z < 1.33)
        assertTrue(abs(lo.y) < 0.70 && abs(hi.y) < 0.70)
        assertTrue(hi.x < 0.60 && lo.x > -1.45)
    }

    /** 예전 직교 미리보기(느림). GRANDEUR_PREVIEW 가 있을 때만. 실사 미리보기는 GrandeurRenderPreviewTest. */
    @Test
    fun writesPreviewSheet() {
        org.junit.Assume.assumeTrue(System.getenv("GRANDEUR_PREVIEW") != null)
        val w = 760
        val h = 430
        val sheet = BufferedImage(w * 3, h * 2, BufferedImage.TYPE_INT_RGB)
        val views = listOf(
            Triple(90.0, 0.0, false), Triple(35.0, 12.0, false), Triple(145.0, 14.0, false),
            Triple(90.0, 89.0, false), Triple(60.0, 38.0, true), Triple(0.0, 4.0, false),
        )
        views.forEachIndexed { k, (az, el, cutaway) ->
            val image = SoftRender(w, h).render(model, az, el, Paint.DEFAULT, hide = { name ->
                name.startsWith("curtain:") || name.startsWith("visor:") ||
                    (cutaway && (name.startsWith("glass:") || name.startsWith("roof:") || name == "body:top" || name == "pillar" || name == "chrome"))
            })
            sheet.graphics.drawImage(image, (k % 3) * w, (k / 3) * h, null)
        }
        val out = File("build/model-preview/sheet.png")
        out.parentFile.mkdirs()
        ImageIO.write(sheet, "png", out)
        assertTrue(out.length() > 10_000)
    }
}

/** 확인용 소프트웨어 렌더러: 직교 투영, z버퍼, 간단한 조명. */
class SoftRender(private val w: Int, private val h: Int) {

    private val color = FloatArray(w * h * 3)
    private val depth = FloatArray(w * h) { Float.MAX_VALUE }

    fun render(model: Model3D, azimuthDeg: Double, elevationDeg: Double, paint: Paint, hide: (String) -> Boolean): BufferedImage {
        val az = Math.toRadians(azimuthDeg)
        val el = Math.toRadians(elevationDeg)
        val toCamera = Vec3(cos(el) * cos(az), cos(el) * sin(az), sin(el))
        val f = toCamera * -1.0
        val right = f.cross(Vec3(0.0, 0.0, 1.0)).let { if (it.length() < 1e-6) Vec3(-1.0, 0.0, 0.0) else it.normalized() }
        val up = right.cross(f).normalized()
        val light = Vec3(0.35, 0.45, 0.82).normalized()
        val scale = w / 5.6
        val centre = Vec3(GrandeurModel.NOSE_X - GrandeurModel.LENGTH / 2, 0.0, 0.72)
        for (i in 0 until w * h) { color[i * 3] = 0.955f; color[i * 3 + 1] = 0.96f; color[i * 3 + 2] = 0.965f }
        val visible = model.parts.filter { !hide(it.name) }
        for (pass in 0..1) for (part in visible) {
            val translucent = part.material.alpha < 0.99f
            if (translucent != (pass == 1)) continue
            val base = if (part.material.kind == Kind.PAINT) paint.rgb else part.material.color
            val v = part.vertices
            for (t in 0 until part.vertexCount / 3) {
                val sx = FloatArray(3); val sy = FloatArray(3); val sz = FloatArray(3)
                val shade = Array(3) { FloatArray(3) }
                for (k in 0..2) {
                    val o = (t * 3 + k) * Part.STRIDE
                    val p = Vec3(v[o].toDouble(), v[o + 1].toDouble(), v[o + 2].toDouble()) - centre
                    var n = Vec3(v[o + 3].toDouble(), v[o + 4].toDouble(), v[o + 5].toDouble())
                    sx[k] = (w / 2 + scale * (p dot right)).toFloat()
                    sy[k] = (h / 2 - scale * (p dot up)).toFloat()
                    sz[k] = (p dot f).toFloat()
                    var rgb = base
                    if ((n dot toCamera) < 0) { n = n * -1.0; rgb = if (part.material.kind == Kind.PAINT || part.material.inside != part.material.color) part.material.inside else base }
                    val diffuse = max(0.0, n dot light)
                    val ambient = 0.42 + 0.22 * n.z
                    val glossy = part.material.kind in setOf(Kind.PAINT, Kind.GLOSS, Kind.GLASS, Kind.METAL)
                    val half = (light + toCamera).normalized()
                    val spec = if (glossy) max(0.0, n dot half).pow(48.0) * 0.55 else 0.0
                    val rim = if (glossy) (1 - abs(n dot toCamera)).pow(3.0) * 0.30 else 0.0
                    val lit = if (part.material.kind == Kind.LIGHT || part.material.kind == Kind.SCREEN) 1.0 else ambient + 0.62 * diffuse
                    shade[k][0] = ((rgb shr 16 and 255) / 255.0 * lit + spec + rim).toFloat()
                    shade[k][1] = ((rgb shr 8 and 255) / 255.0 * lit + spec + rim).toFloat()
                    shade[k][2] = ((rgb and 255) / 255.0 * lit + spec + rim).toFloat()
                }
                raster(sx, sy, sz, shade, part.material.alpha, !translucent)
            }
        }
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (i in 0 until w * h) {
            fun c(k: Int) = (color[i * 3 + k].coerceIn(0f, 1f) * 255).toInt()
            image.setRGB(i % w, i / w, (c(0) shl 16) or (c(1) shl 8) or c(2))
        }
        return image
    }

    private fun raster(x: FloatArray, y: FloatArray, z: FloatArray, c: Array<FloatArray>, alpha: Float, write: Boolean) {
        val area = (x[1] - x[0]) * (y[2] - y[0]) - (x[2] - x[0]) * (y[1] - y[0])
        if (abs(area) < 1e-6f) return
        val x0 = max(0, minOf(x[0], x[1], x[2]).toInt())
        val x1 = min(w - 1, maxOf(x[0], x[1], x[2]).toInt() + 1)
        val y0 = max(0, minOf(y[0], y[1], y[2]).toInt())
        val y1 = min(h - 1, maxOf(y[0], y[1], y[2]).toInt() + 1)
        for (py in y0..y1) for (px in x0..x1) {
            val fx = px + 0.5f
            val fy = py + 0.5f
            val a = ((x[1] - fx) * (y[2] - fy) - (x[2] - fx) * (y[1] - fy)) / area
            val b = ((x[2] - fx) * (y[0] - fy) - (x[0] - fx) * (y[2] - fy)) / area
            val g = 1 - a - b
            if (a < 0 || b < 0 || g < 0) continue
            val d = a * z[0] + b * z[1] + g * z[2]
            val i = py * w + px
            if (d >= depth[i]) continue
            if (write) depth[i] = d
            for (k in 0..2) {
                val value = a * c[0][k] + b * c[1][k] + g * c[2][k]
                color[i * 3 + k] = color[i * 3 + k] * (1 - alpha) + value * alpha
            }
        }
    }
}
