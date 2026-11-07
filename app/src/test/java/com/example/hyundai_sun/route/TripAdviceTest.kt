package com.example.hyundai_sun.route

import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TripAdviceTest {

    private val road = Route(
        id = "road", name = "road", direction = "", startName = "A", endName = "B",
        nodes = (0..20).map { i -> Route.Node(37.0 + i * 0.000899, 127.0, i * 100.0, i * 6.0) },
        tunnels = emptyList(),
    )
    private val departure = LocalDate.of(2026, 10, 31).atTime(9, 0).atZone(ZoneId.of("Asia/Seoul"))

    private fun summary(right: Double, left: Double, glare: Double = 0.0) = RouteSummary(
        route = road, samples = emptyList(), durationS = 3600.0, glareS = glare, unlitS = 0.0, hasDaylight = true,
        seatSunS = mapOf(Seat.REAR_LEFT to 60.0, Seat.REAR_RIGHT to 1200.0), rightSunS = right, leftSunS = left,
    )

    @Test
    fun driverAloneWithSunOnTheRightIsToldToSwingThePassengerVisor() {
        val advice = TripAdvisor.advise(summary(right = 1200.0, left = 0.0), departure, setOf(Seat.DRIVER))
        assertTrue(advice.action, "동승석 선바이저를 오른쪽 창으로" in advice.action)
        assertTrue(advice.headline, "오른쪽 햇빛 20분" in advice.headline)
    }

    @Test
    fun recommendsTheShadierRearSide() {
        val advice = TripAdvisor.advise(summary(right = 1200.0, left = 0.0), departure, setOf(Seat.DRIVER))
        assertTrue(advice.notes.toString(), advice.notes.any { "뒷좌석은 왼쪽" in it })
    }

    @Test
    fun rearPassengerGetsTheShadierSide() {
        val advice = TripAdvisor.advise(summary(right = 1200.0, left = 0.0), departure, setOf(Seat.DRIVER, Seat.REAR_RIGHT))
        assertTrue(advice.action, "뒷좌석은 왼쪽" in advice.action)
    }

    @Test
    fun driverVisorOnlyWhenGlareRightAtTheStart() {
        val later = TripAdvisor.advise(summary(right = 0.0, left = 0.0, glare = 900.0), departure, setOf(Seat.DRIVER))
        assertTrue(later.action, "운전석 선바이저" !in later.action)
    }

    @Test
    fun strongGlareAheadComesFirst() {
        val advice = TripAdvisor.advise(summary(right = 300.0, left = 0.0, glare = 900.0), departure, setOf(Seat.DRIVER))
        assertTrue(advice.action, "정면" in advice.action)
    }
}
