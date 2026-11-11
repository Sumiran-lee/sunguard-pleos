package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.cabin.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** 셰이더 소스를 build/shaders 에 남기고(glslangValidator 로 검사), 실내 햇빛 판정이 분석 모델과 같은지 본다. */
class GrandeurShaderTest {

    @Test
    fun writesShaderSources() {
        val dir = File("build/shaders").apply { mkdirs() }
        File(dir, "grandeur.vert").writeText("#version 100\n" + GrandeurShader.VERTEX)
        File(dir, "grandeur.frag").writeText("#version 100\n" + GrandeurShader.FRAGMENT)
        assertTrue(GrandeurShader.FRAGMENT.contains("const float ROOF_Z"))
    }

    /** 셰이더의 cabinSun(ShaderPort 로 옮긴 것)이 CabinSunModel.exitWindow 와 같은 답을 내야 화면과 분석이 어긋나지 않는다. */
    @Test
    fun cabinSunMatchesTheAnalysisModel() {
        val g = VehicleGeometries.GRANDEUR
        val random = Random(7)
        val shadesList = listOf(SunShades.NONE, SunShades.ROOF_CLEAR)
        var compared = 0
        for (shades in shadesList) {
            val scene = VehicleScene(previewProtection = true, plan = com.example.hyundai_sun.cabin.SunCarePlan(
                roofBlock = com.example.hyundai_sun.cabin.RoofZone.entries.toSet() - shades.clearRoof,
                curtains = shades.closedCurtains, driverVisor = com.example.hyundai_sun.cabin.Visor.NONE,
                passengerVisor = com.example.hyundai_sun.cabin.Visor.NONE, actions = emptyList(),
            ))
            val port = ShaderPort(SceneLook(scene, 0), V(0.0, 0.0, 0.0), null)
            repeat(4000) {
                val p = Vec3(random.nextDouble(-1.2, 0.5), random.nextDouble(-0.6, 0.6), random.nextDouble(0.5, 1.3))
                val el = random.nextDouble(3.0, 88.0)
                val rel = random.nextDouble(-180.0, 180.0)
                val l = CabinSunModel.directionInVehicle(el, rel)
                val expected = CabinSunModel.exitWindow(g, p, l, shades) != null
                val actual = port.cabinSun(V(p.x, p.y, p.z), V(l.x, l.y, l.z)) > 0.5
                assertEquals("p=$p el=$el rel=$rel", expected, actual)
                compared++
            }
        }
        assertTrue(compared == 8000)
        assertEquals(Window.ROOF, Window.ROOF)
    }
}

class ModelCacheTest {
    @Test
    fun roundTripKeepsEveryVertex() {
        val dir = kotlin.io.path.createTempDirectory("grandeur").toFile()
        val file = ModelCache.file(dir, "123")
        val model = GrandeurModel.model
        ModelCache.write(file, model)
        val back = ModelCache.read(file)!!
        assertEquals(model.parts.size, back.parts.size)
        for ((a, b) in model.parts.zip(back.parts)) {
            assertEquals(a.name, b.name)
            assertEquals(a.material, b.material)
            assertTrue(a.vertices.contentEquals(b.vertices))
        }
        assertEquals(model.wheels, back.wheels)
        // 깨진 파일은 null(다시 만든다)
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(null, ModelCache.read(file))
        dir.deleteRecursively()
    }
}
