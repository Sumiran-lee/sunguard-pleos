package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 더 뉴 그랜저의 창 경계, 스마트 비전 루프, 커튼, 가리개 권고. 차는 북쪽(0°)으로 달린다고 둔다. */
class GrandeurSunCareTest {

    private val car = VehicleGeometries.GRANDEUR
    private val all = car.seats.toSet()

    private fun evaluate(elevation: Double, azimuth: Double, shades: SunShades = SunShades.NONE) =
        CabinSunModel.evaluate(car, SunPosition(elevation, azimuth), headingDeg = 0.0, occupied = all, shades = shades).seats

    private fun plan(elevation: Double, azimuth: Double, occupied: Set<Seat> = all) =
        SunCareAdvisor.plan(car, SunPosition(elevation, azimuth), 0.0, occupied)

    @Test
    fun grandeurIsTheDefaultFiveSeatSedan() {
        assertEquals(VehicleGeometries.GRANDEUR, VehicleGeometries.DEFAULT)
        assertEquals("더 뉴 그랜저", car.name)
        assertEquals(5, car.seats.size)
        assertFalse(car.electric)
        assertEquals(VehicleGeometries.GRANDEUR, VehicleGeometries.byModelName("GRANDEUR"))
        assertEquals(VehicleGeometries.GRANDEUR, VehicleGeometries.byName("더 뉴 그랜저"))
    }

    @Test
    fun lowSunAheadGlaresAndSideSunUsesTheRightWindows() {
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), evaluate(8.0, 0.0)[Seat.DRIVER])
        val left = evaluate(15.0, 270.0)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW1), left[Seat.DRIVER])
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW2), left[Seat.REAR_LEFT])
        assertEquals(SunExposure.SHADE, left[Seat.REAR_RIGHT]!!.exposure)
    }

    @Test
    fun roofZonesAreSixAndCoverTheGlass() {
        val roof = car.roofGlass!!
        assertEquals(6, RoofZone.entries.size)
        // 실차처럼 앞에서 뒤로 가로 띠 6줄, 줄마다 좌우 전체
        assertEquals(RoofZone.ROW_1, roof.zoneAt(roof.frontX - 0.01, 0.2))
        assertEquals(RoofZone.ROW_1, roof.zoneAt(roof.frontX - 0.01, -0.2))
        assertEquals(RoofZone.ROW_6, roof.zoneAt(roof.rearX + 0.01, 0.2))
        assertEquals(RoofZone.ROW_4, roof.zoneAt((roof.frontX + roof.rearX) / 2 - 0.01, -0.3))
        assertNull(roof.zoneAt(roof.frontX + 0.05, 0.0))
        assertNull(roof.zoneAt(0.0, roof.halfWidth + 0.05))
    }

    @Test
    fun opaqueRoofBlocksHighSunAndClearRoofLetsItIn() {
        // 해가 머리 위(고도 80°)에 있을 때: 불투명이면 그늘, 투명이면 지붕 유리로 직사광.
        assertEquals(SunExposure.SHADE, evaluate(80.0, 180.0)[Seat.DRIVER]!!.exposure)
        val clear = evaluate(80.0, 180.0, SunShades.ROOF_CLEAR)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.ROOF), clear[Seat.DRIVER])
        assertEquals(SeatSun(SunExposure.DIRECT, Window.ROOF), clear[Seat.REAR_RIGHT])
    }

    @Test
    fun onlyTheZoneAboveTheOccupantNeedsToBeOpaque() {
        // 운전자만 탔을 때 머리 위 해: 운전석 위(앞 왼쪽) 구역만 막으면 된다.
        val p = plan(80.0, 180.0, setOf(Seat.DRIVER))
        // 6줄 중 운전석 머리 위의 한두 줄만 막는다
        assertTrue(p.roofBlock.size in 1..2 && p.roofBlock.all { it.row <= 2 })
        val after = CabinSunModel.evaluate(car, SunPosition(80.0, 180.0), 0.0, setOf(Seat.DRIVER), shades = p.shades).seats
        assertEquals(SunExposure.SHADE, after[Seat.DRIVER]!!.exposure)
        // 막지 않은 구역은 투명하게 남는다.
        assertEquals(RoofZone.entries.toSet() - p.roofBlock, p.shades.clearRoof)
    }

    @Test
    fun lowSunNeedsNoRoofShade() {
        // 해가 아주 낮으면(고도 8°) 지붕으로는 탑승자에게 빛이 닿지 않는다.
        val p = plan(8.0, 270.0)
        assertTrue(p.roofBlock.isEmpty())
        assertTrue(p.actions.any { it.kind == SunCareAction.Kind.CLEAR })
        // 고도 20°면 반대쪽에 앉은 사람 얼굴로 지붕 유리를 지난 빛이 닿는다. 그 구역만 막는다.
        val higher = plan(20.0, 270.0, setOf(Seat.PASSENGER))
        assertTrue(higher.roofBlock.size in 1..2 && higher.roofBlock.all { it.row <= 2 })
    }

    @Test
    fun doorCurtainBlocksRearSideSunButNotTheFrontRow() {
        val p = plan(15.0, 270.0)
        assertTrue(Curtain.REAR_LEFT_DOOR in p.curtains)
        assertFalse(Curtain.REAR_RIGHT_DOOR in p.curtains)
        assertEquals(Visor.SIDE, p.driverVisor)
        val after = evaluate(15.0, 270.0, p.shades)
        assertEquals(SunExposure.SHADE, after[Seat.REAR_LEFT]!!.exposure)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW1), after[Seat.DRIVER]) // 커튼은 1열 창을 가리지 못한다
    }

    @Test
    fun rearCurtainBlocksLowSunFromBehind() {
        assertEquals(SeatSun(SunExposure.DIRECT, Window.REAR_GLASS), evaluate(10.0, 180.0)[Seat.REAR_LEFT])
        val p = plan(10.0, 180.0)
        assertTrue(Curtain.REAR_GLASS in p.curtains)
        assertEquals(SunExposure.SHADE, evaluate(10.0, 180.0, p.shades)[Seat.REAR_LEFT]!!.exposure)
    }

    @Test
    fun frontGlareAsksForTheVisorAndEmptySeatsAskForNothing() {
        val p = plan(8.0, 0.0, setOf(Seat.DRIVER))
        assertEquals(Visor.FRONT, p.driverVisor)
        assertEquals(Visor.NONE, p.passengerVisor)
        assertTrue(p.curtains.isEmpty())
    }

    @Test
    fun noPlanWhenSunIsHiddenOrDown() {
        assertTrue(SunCareAdvisor.plan(car, SunPosition(30.0, 90.0), 0.0, all, sunVisible = false).isIdle)
        assertTrue(plan(-2.0, 90.0).isIdle)
    }
}
