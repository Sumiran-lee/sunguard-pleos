package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 추정으로 만든 차종도 기본 판정이 상식에 맞는지 (차 하나라도 형상이 어긋나면 여기서 걸린다). */
class VehicleCatalogTest {

    @Test
    fun everyVehicleSeesLowSunAheadAsGlareAndNoonSunAsShade() {
        VehicleGeometries.ALL.forEach { g ->
            // 북쪽으로 달리는데 해가 정면 낮게
            val ahead = CabinSunModel.evaluate(g, SunPosition(elevationDeg = 8.0, azimuthDeg = 0.0), headingDeg = 0.0)
            assertEquals("${g.name} 정면 낮은 해", SunExposure.GLARE, ahead.seats.getValue(Seat.DRIVER).exposure)
            // 해가 머리 위: 철판 지붕은 가리고, 유리 지붕(그랜저 비전 루프)은 지붕으로 들어온다 → 비전 루프로 가린다
            val noon = CabinSunModel.evaluate(g, SunPosition(elevationDeg = 85.0, azimuthDeg = 180.0), headingDeg = 0.0)
            val driver = noon.seats.getValue(Seat.DRIVER)
            if (g.glassRoof) assertEquals("${g.name} 머리 위 해", Window.ROOF, driver.window)
            else assertEquals("${g.name} 머리 위 해", SunExposure.SHADE, driver.exposure)
            // 오른쪽 옆 낮은 해: 동승석은 옆창으로 받는다
            val right = CabinSunModel.evaluate(g, SunPosition(elevationDeg = 15.0, azimuthDeg = 90.0), headingDeg = 0.0)
            assertTrue("${g.name} 오른쪽 해", right.seats.getValue(Seat.PASSENGER).window?.isRightSide == true)
        }
    }

    @Test
    fun seatsMatchTheLayout() {
        assertEquals(5, VehicleGeometries.SONATA.eyes.size)
        assertEquals(7, VehicleGeometries.PALISADE.eyes.size)
        assertEquals(7, VehicleGeometries.EV9.eyes.size)
        assertTrue(VehicleGeometries.EV9.electric)
    }

    @Test
    fun exportNamesFromVinDecoderMapToOurModels() {
        assertEquals(VehicleGeometries.AVANTE, VehicleGeometries.byModelName("Elantra"))
        assertEquals(VehicleGeometries.IONIQ_5, VehicleGeometries.byModelName("Ioniq 5"))
        assertEquals(VehicleGeometries.CARNIVAL, VehicleGeometries.byModelName("Sedona"))
        assertEquals(null, VehicleGeometries.byModelName("Camry"))
    }
}
