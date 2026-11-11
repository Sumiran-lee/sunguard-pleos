package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunCareAdvisor
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * GL 셰이더를 JVM으로 옮긴 렌더러로 화면별 그림을 만든다. 에뮬레이터 없이 질감·조명을 확인하는 용도.
 * 느리므로 GRANDEUR_PREVIEW=1 일 때만 돈다:
 *   GRANDEUR_PREVIEW=1 sh ./gradlew :app:testDebugUnitTest --tests '*GrandeurRenderPreviewTest*'
 * 결과: app/build/model-preview/render-*.png
 */
class GrandeurRenderPreviewTest {

    private val out = File("build/model-preview").apply { mkdirs() }
    private val enabled = System.getenv("GRANDEUR_PREVIEW") != null
    private val only = System.getenv("GRANDEUR_PREVIEW_ONLY")

    private fun scene(
        camera: Camera, elevation: Double = 38.0, relative: Double = -35.0, paint: Paint = Paint.DEFAULT,
        interior: Interior = Interior.DEFAULT, preview: Boolean = false, road: Boolean = false, orbit: Float = 0f,
        occupied: Set<Seat> = setOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT),
    ): VehicleScene {
        val g = VehicleGeometries.GRANDEUR
        val sun = SunPosition(elevation, relative.mod(360.0))
        val cabin = CabinSunModel.evaluate(g, sun, 0.0, occupied)
        val plan = SunCareAdvisor.plan(g, sun, 0.0, occupied)
        return VehicleScene(
            paint = paint, interior = interior, camera = camera, orbit = orbit, distanceM = 3.3,
            sunRelativeDeg = relative, sunElevationDeg = elevation, sunVisible = true, plan = plan,
            previewProtection = preview, cabin = cabin, occupied = occupied, road = road,
        )
    }

    /** 17인치 화면에 띄울 가짜 앱 화면(흰 바탕, 지도 띠, 안내 카드). */
    private val fakeScreen: (Double, Double) -> V = { u, v ->
        when {
            u > 0.70 -> if (v < 0.30) V(0.98, 0.88, 0.78) else V(0.97, 0.97, 0.98)
            v > 0.55 && u in 0.30..0.42 -> V(0.55, 0.57, 0.60)
            v < 0.12 -> V(0.94, 0.95, 0.96)
            else -> V(0.93, 0.94, 0.95)
        }
    }

    private fun save(name: String, image: BufferedImage) = ImageIO.write(image, "png", File(out, "render-$name.png"))

    private fun want(name: String) = enabled && (only == null || only.split(',').contains(name))

    @Test fun exterior() {
        assumeTrue(want("exterior"))
        val r = PreviewRenderer(900, 520)
        save("front34", r.render(scene(Camera.EXTERIOR), 0xFFF2F3F5.toInt()))
        save("rear34", r.render(scene(Camera.EXTERIOR, orbit = 112f, relative = 150.0), 0xFFF2F3F5.toInt()))
        save("side", r.render(scene(Camera.EXTERIOR, orbit = 52f), 0xFFF2F3F5.toInt()))
    }

    @Test fun cabin() {
        assumeTrue(want("cabin"))
        val r = PreviewRenderer(900, 520)
        save("cabin", r.render(scene(Camera.CABIN, elevation = 28.0, relative = -70.0), 0xFFF2F3F5.toInt()))
        save("cabin-protect", r.render(scene(Camera.CABIN, elevation = 28.0, relative = -70.0, preview = true), 0xFFF2F3F5.toInt()))
        save("top", r.render(scene(Camera.TOP, elevation = 28.0, relative = -70.0), 0x00000000))
    }

    @Test fun driver() {
        assumeTrue(want("driver"))
        val r = PreviewRenderer(900, 520)
        val sc = scene(Camera.DRIVER, elevation = 14.0, relative = -12.0, road = true)
        save("driver", r.render(sc, 0xFFE9EEF4.toInt(), fakeScreen))
        val eye = CameraRig.rig(sc, 900.0 / 520).eye
        for ((x, y) in listOf(60 to 120, 120 to 200, 820 to 120, 450 to 40, 500 to 360, 520 to 330, 300 to 450, 860 to 400, 100 to 300)) println("OWNER $x,$y ${r.ownerAt(x, y, eye)}")
    }

    @Test fun seats() {
        assumeTrue(want("seats"))
        val r = PreviewRenderer(900, 520)
        // 뒷문 자리에서 앞좌석과 대시보드를 본다(지붕·유리는 그대로, 실내 햇빛 패치 확인)
        val sc = scene(Camera.DRIVER, elevation = 30.0, relative = -60.0)
        val rig = Rig(com.example.hyundai_sun.cabin.Vec3(-0.75, -0.55, 1.20), com.example.hyundai_sun.cabin.Vec3(0.35, 0.25, 0.70),
            com.example.hyundai_sun.cabin.Vec3(0.0, 0.0, 1.0), 62.0)
        save("seats", r.render(sc, 0xFFF2F3F5.toInt(), fakeScreen, rig))
        val brown = scene(Camera.DRIVER, elevation = 30.0, relative = -60.0, interior = Interior.BURGUNDY)
        save("seats-burgundy", r.render(brown, 0xFFF2F3F5.toInt(), fakeScreen, rig))
    }

    @Test fun chase() {
        assumeTrue(want("chase"))
        val r = PreviewRenderer(900, 520)
        save("chase", r.render(scene(Camera.CHASE, elevation = 30.0, relative = 60.0, road = true), 0xFFE9EEF4.toInt()))
        save("nav", PreviewRenderer(360, 260).render(scene(Camera.NAVIGATION, elevation = 30.0, relative = 60.0), 0x00000000))
    }

    @Test fun paints() {
        assumeTrue(want("paints"))
        val r = PreviewRenderer(320, 190)
        val cols = 4
        val sheet = BufferedImage(320 * cols, 190 * 3, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 12)
        Paint.entries.forEachIndexed { i, p ->
            val image = r.render(scene(Camera.EXTERIOR, paint = p), 0xFFF2F3F5.toInt())
            g.drawImage(image, (i % cols) * 320, (i / cols) * 190, null)
            g.color = Color(0x30, 0x34, 0x3A)
            g.drawString("${p.code} ${p.label}", (i % cols) * 320 + 8, (i / cols) * 190 + 16)
        }
        g.dispose()
        save("paints", sheet)
    }

    @Test fun interiors() {
        assumeTrue(want("interiors"))
        val r = PreviewRenderer(420, 250)
        val sheet = BufferedImage(420 * 3, 250 * 2, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 12)
        Interior.entries.forEachIndexed { i, interior ->
            val image = r.render(scene(Camera.CABIN, elevation = 28.0, relative = -70.0, interior = interior), 0xFFF2F3F5.toInt())
            g.drawImage(image, (i % 3) * 420, (i / 3) * 250, null)
            g.color = Color(0x30, 0x34, 0x3A)
            g.drawString(interior.label, (i % 3) * 420 + 8, (i / 3) * 250 + 16)
        }
        g.dispose()
        save("interiors", sheet)
    }
}
