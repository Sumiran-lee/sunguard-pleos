package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadePlanTest {
    private val car = VehicleGeometries.GRANDEUR
    private fun cabin(bearing: Double, vararg sun: Pair<Seat, Window>) = CabinSun(
        bearing,
        Seat.entries.associateWith { s -> sun.firstOrNull { it.first == s }?.let { SeatSun(SunExposure.DIRECT, it.second) } ?: SeatSun(SunExposure.SHADE, null) },
    )
    private val everyone = setOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_RIGHT)

    @Test fun onlyRearDoorsHaveBlinds() {
        val p = ShadePlan.of(car, cabin(90.0, Seat.PASSENGER to Window.RIGHT_ROW1, Seat.REAR_RIGHT to Window.RIGHT_ROW2, Seat.DRIVER to Window.LEFT_ROW1), everyone, 15.0, false)
        assertEquals(setOf(Window.RIGHT_ROW2), p.blinds)
        assertEquals(emptySet<Int>(), p.roofOpaque) // 해가 낮으면 지붕은 투명
    }

    @Test fun emptySeatsDoNotNeedBlinds() {
        val p = ShadePlan.of(car, cabin(90.0, Seat.REAR_RIGHT to Window.RIGHT_ROW2), setOf(Seat.DRIVER), 15.0, false)
        assertEquals(emptySet<Window>(), p.blinds)
    }

    @Test fun roofZonesFollowTheSun() {
        // 해가 머리 바로 위에 가까우면 앉은 자리 위 칸, 앞쪽 낮은 해면 더 앞 칸
        val overhead = ShadePlan.roofZones(car, 0.0, 85.0, setOf(Seat.DRIVER))
        val ahead = ShadePlan.roofZones(car, 0.0, 40.0, setOf(Seat.DRIVER))
        val behind = ShadePlan.roofZones(car, 180.0, 40.0, setOf(Seat.REAR_LEFT))
        assertTrue("$overhead", overhead.isNotEmpty())
        assertTrue("$ahead vs $overhead", ahead.isEmpty() || ahead.max() <= overhead.max())
        assertTrue("$behind", behind.isEmpty() || behind.min() >= 3)
        assertEquals(emptySet<Int>(), ShadePlan.roofZones(car, 0.0, 20.0, everyone))
    }

    @Test fun nothingInsideATunnel() {
        assertEquals(ShadePlan.NONE, ShadePlan.of(car, cabin(90.0, Seat.REAR_RIGHT to Window.RIGHT_ROW2), everyone, 50.0, true))
    }
}
