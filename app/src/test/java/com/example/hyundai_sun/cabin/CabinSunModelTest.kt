package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Test

class CabinSunModelTest {

    private val car = VehicleGeometries.IONIQ_5

    /** 차는 북쪽(0°)으로 달린다고 두고, 태양 방위로 차 기준 방향을 만든다. 기본은 전 좌석 탑승. */
    private fun evaluate(elevation: Double, azimuth: Double, occupied: Set<Seat> = car.seats.toSet()) =
        CabinSunModel.evaluate(car, SunPosition(elevation, azimuth), headingDeg = 0.0, occupied = occupied).seats

    @Test
    fun lowSunStraightAheadIsGlareThroughWindshield() {
        val seats = evaluate(elevation = 6.0, azimuth = 0.0, occupied = setOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_CENTER))
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), seats[Seat.DRIVER])
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), seats[Seat.PASSENGER])
        // 뒷좌석 가운데는 앞좌석 두 사람 사이로 앞유리가 보인다.
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), seats[Seat.REAR_CENTER])
    }

    @Test
    fun frontOccupantDoesNotShieldRearSeat() {
        // 사람은 햇빛을 가리지 않는다고 본다: 운전자가 앉아 있어도 뒷좌석에 낮은 정면 해가 들어온다
        val withDriver = evaluate(elevation = 6.0, azimuth = 0.0, occupied = setOf(Seat.DRIVER, Seat.REAR_LEFT))
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), withDriver[Seat.REAR_LEFT])

        val emptyFront = evaluate(elevation = 6.0, azimuth = 0.0, occupied = setOf(Seat.REAR_LEFT))
        assertEquals(SeatSun(SunExposure.GLARE, Window.WINDSHIELD), emptyFront[Seat.REAR_LEFT])
    }

    @Test
    fun lowSunOnLeftHitsDriverButNotPassenger() {
        val seats = evaluate(elevation = 12.0, azimuth = 270.0) // 북쪽으로 달릴 때 서쪽 = 왼쪽
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW1), seats[Seat.DRIVER])
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW2), seats[Seat.REAR_LEFT])
        assertEquals(SunExposure.SHADE, seats[Seat.PASSENGER]!!.exposure)
        assertEquals(SunExposure.SHADE, seats[Seat.REAR_RIGHT]!!.exposure)
    }

    @Test
    fun veryLowSunReachesFarSideFaceEvenWithSomeoneBetween() {
        // 해가 왼쪽 4°로 아주 낮으면 반대편(왼쪽) 창 빛이 조수석 얼굴 높이까지 온다. 운전자가 앉아 있어도 같다.
        val withDriver = evaluate(elevation = 4.0, azimuth = 270.0)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW1), withDriver[Seat.PASSENGER])

        val withoutDriver = evaluate(elevation = 4.0, azimuth = 270.0, occupied = setOf(Seat.PASSENGER))
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW1), withoutDriver[Seat.PASSENGER])
    }

    @Test
    fun lowSunBehindHitsRearSeatsOnly() {
        val seats = evaluate(elevation = 10.0, azimuth = 180.0)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.REAR_GLASS), seats[Seat.REAR_LEFT])
        assertEquals(SeatSun(SunExposure.DIRECT, Window.REAR_GLASS), seats[Seat.REAR_CENTER])
        assertEquals(SunExposure.SHADE, seats[Seat.DRIVER]!!.exposure)
        assertEquals(SunExposure.SHADE, seats[Seat.PASSENGER]!!.exposure)
    }

    @Test
    fun highSunIsBlockedByRoof() {
        val seats = evaluate(elevation = 75.0, azimuth = 180.0)
        car.seats.forEach { assertEquals(SunExposure.SHADE, seats[it]!!.exposure) }
    }

    @Test
    fun glassRoofLetsHighSunIn() {
        val seats = CabinSunModel.evaluate(car.copy(glassRoof = true), SunPosition(75.0, 180.0), 0.0).seats
        assertEquals(SeatSun(SunExposure.DIRECT, Window.ROOF), seats[Seat.DRIVER])
    }

    @Test
    fun sunBelowHorizonIsNoSun() {
        val seats = evaluate(elevation = -3.0, azimuth = 0.0)
        car.seats.forEach { assertEquals(SeatSun(SunExposure.NO_SUN, null), seats[it]) }
    }

    @Test
    fun windshieldTopEdgeSeparatesFaceFromBody() {
        // 운전자 눈에서 앞유리 위 끝까지 올려다보는 각도는 약 19.8°.
        // 그보다 낮은 정면 해는 눈부심, 높으면 얼굴은 지붕에 가리지만 가슴·무릎에는 앞유리로 빛이 닿고, 더 높으면 그늘.
        assertEquals(SunExposure.GLARE, evaluate(elevation = 15.0, azimuth = 0.0)[Seat.DRIVER]!!.exposure)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.WINDSHIELD), evaluate(elevation = 40.0, azimuth = 0.0)[Seat.DRIVER])
        assertEquals(SunExposure.SHADE, evaluate(elevation = 60.0, azimuth = 0.0)[Seat.DRIVER]!!.exposure)
    }

    @Test
    fun relativeBearingWrapsAround() {
        assertEquals(0.0, CabinSunModel.relativeBearing(333.0, 333.0), 1e-9)
        assertEquals(-90.0, CabinSunModel.relativeBearing(243.0, 333.0), 1e-9)
        assertEquals(90.0, CabinSunModel.relativeBearing(63.0, 333.0), 1e-9)
        assertEquals(180.0, CabinSunModel.relativeBearing(153.0, 333.0), 1e-9)
    }

    private val carnival = VehicleGeometries.CARNIVAL

    private fun carnival(elevation: Double, azimuth: Double, occupied: Set<Seat> = carnival.seats.toSet()) =
        CabinSunModel.evaluate(carnival, SunPosition(elevation, azimuth), headingDeg = 0.0, occupied = occupied).seats

    @Test
    fun carnivalHasSevenSeatsWithoutSecondRowCenter() {
        assertEquals(7, carnival.seats.size)
        assertEquals(false, Seat.REAR_CENTER in carnival.seats)
    }

    @Test
    fun carnivalThirdRowGetsLowSunFromBehindAndSideQuarterGlass() {
        val behind = carnival(elevation = 10.0, azimuth = 180.0)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.REAR_GLASS), behind[Seat.THIRD_LEFT])
        assertEquals(SunExposure.SHADE, behind[Seat.REAR_LEFT]!!.exposure) // 3열 등받이가 가림
        assertEquals(SunExposure.SHADE, behind[Seat.DRIVER]!!.exposure)

        val left = carnival(elevation = 15.0, azimuth = 270.0)
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW3), left[Seat.THIRD_LEFT])
        assertEquals(SeatSun(SunExposure.DIRECT, Window.LEFT_ROW2), left[Seat.REAR_LEFT])
    }

    @Test
    fun carnivalThirdRowCenterSeesWindshieldBetweenCaptainSeats() {
        // 3열에서 앞유리 위 끝을 올려다보는 각도는 약 5.4°라, 그보다 낮은 해만 앞유리로 들어온다.
        val seats = carnival(elevation = 4.0, azimuth = 0.0)
        assertEquals(SunExposure.GLARE, seats[Seat.THIRD_CENTER]!!.exposure)
        assertEquals(SunExposure.GLARE, seats[Seat.THIRD_LEFT]!!.exposure) // 앞사람이 가린다고 보지 않는다
    }
}