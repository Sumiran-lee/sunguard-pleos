package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.CabinSunModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 촬영용 싼타페 모델(제원·부품 이름)과 도심 건물 그림자. */
class SantaFeModelTest {
    private val model by lazy { SantaFeModel.model }

    private fun bounds(names: (String) -> Boolean): DoubleArray {
        val b = doubleArrayOf(1e9, -1e9, 1e9, -1e9, 1e9, -1e9)
        for (p in model.parts.filter { names(it.name) }) {
            var i = 0
            while (i < p.vertices.size) {
                for (k in 0..2) { val v = p.vertices[i + k].toDouble(); b[2 * k] = minOf(b[2 * k], v); b[2 * k + 1] = maxOf(b[2 * k + 1], v) }
                i += Part.STRIDE
            }
        }
        return b
    }

    @Test fun dimensionsMatchTheSpec() {
        val b = bounds { it == "body" || it == "body:top" || it.startsWith("glass:") || it.startsWith("roof:") || it == "pillar" || it == "clad" }
        assertEquals("전장 4.830", 4.83, b[1] - b[0], 0.04)
        assertEquals("전폭(미러 제외) 1.900", 1.90, b[3] - b[2], 0.04)
        assertEquals("전고(루프랙 제외) 1.720", 1.72, b[5], 0.05)
        val rails = bounds { it == "rail" }
        assertTrue("루프랙은 지붕 위", rails[5] > b[5] && rails[5] < 1.78)
    }

    @Test fun keepsThePartNamesTheScenesUse() {
        for (name in listOf("glass:WINDSHIELD", "glass:LEFT_ROW1", "glass:RIGHT_ROW2", "glass:LEFT_QUARTER", "glass:REAR_GLASS", "roof:ROW_1", "roof:ROW_6",
            "lamp:drl", "lamp:rear", "occupant:DRIVER", "occupant:DRIVER:head", "seat:DRIVER", "visor:DRIVER:FRONT", "screen")) {
            assertNotNull(name, model.part(name))
        }
        assertEquals(4, model.wheels.size)
        for (c in model.wheels.values) assertEquals(SantaFeBody.AXLE_Z, c.z, 1e-9)
        // 실내는 그랜저보다 높다(SUV): 운전석 시트 아래 끝
        assertTrue(bounds { it == "seat:DRIVER" }[4] > bounds { it == "seat:DRIVER" }[4] - 1 && bounds { it == "seat:DRIVER" }[4] > 0.45)
    }

    @Test fun cityShadowsComeAndGo() {
        fun sun(el: Double, rel: Double) = CabinSunModel.directionInVehicle(el, rel)
        val noon = (0 until 264 step 3).map { CityScene.carLight(it.toDouble(), sun(85.0, 0.0)) }
        assertTrue("해가 거의 머리 위면 도로에 그늘이 없다", noon.all { it == 1f })
        for ((el, rel) in listOf(12.0 to 72.0, 5.0 to -105.0)) {
            val light = (0 until 264 step 2).map { CityScene.carLight(it.toDouble(), sun(el, rel)) }
            assertTrue("낮은 해: 그늘도 있고 ($el)", light.any { it == 0f })
            assertTrue("햇빛도 있다 ($el)", light.any { it == 1f })
        }
        assertEquals(0f, CityScene.carLight(0.0, sun(-5.0, 0.0)))
        assertTrue(abs(CityScene.offsets(10.0)[1] + 10.0) < 1e-9)
    }
}
