package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class DriveForecastTest {

    private val route = Route.parse(File("src/main/assets/routes/gangneung_incheon_yeongdong.json").readText())
    private val zone = ZoneId.of("Asia/Seoul")
    private val forecast = DriveForecast(route, VehicleGeometries.SONATA, setOf(Seat.DRIVER))

    @Test
    fun spansCoverTheNextTwentyMinutesWithoutGaps() {
        val s = forecast.at(route.lengthM * 0.4, ZonedDateTime.of(2026, 11, 3, 15, 30, 0, 0, zone))
        assertEquals(0.0, s.spans.first().startS, 1e-9)
        assertEquals(DriveForecast.WINDOW_S, s.spans.last().endS, 1e-9)
        s.spans.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endS, b.startS, 1e-9)
            assertTrue("이웃 구간은 상황이 달라야 한다", a.kind != b.kind)
        }
        assertEquals(s.kind, s.spans.first().kind)
        assertTrue(s.events.size <= 2)
    }

    @Test
    fun insideATunnelTheCardTalksAboutTheExit() {
        val tunnel = route.tunnels.maxBy { it.endInclusive - it.start }
        val s = forecast.at((tunnel.start + tunnel.endInclusive) / 2, ZonedDateTime.of(2026, 11, 3, 15, 0, 0, 0, zone))
        assertEquals(DriveKind.TUNNEL, s.kind)
        assertNotNull(s.tunnelExitM)
        assertTrue(s.advice.detail, s.advice.detail.startsWith("출구까지"))
    }

    @Test
    fun afterSunsetThereIsNoSunAdvice() {
        val s = forecast.at(route.lengthM * 0.5, ZonedDateTime.of(2026, 11, 3, 21, 0, 0, 0, zone))
        assertTrue(s.kind == DriveKind.NIGHT || s.kind == DriveKind.TUNNEL)
        assertTrue(s.spans.none { it.kind == DriveKind.FRONT || it.kind == DriveKind.LEFT || it.kind == DriveKind.RIGHT })
    }

    @Test
    fun durationsReadNaturally() {
        assertEquals("20초", DriveForecast.duration(14.0))
        assertEquals("50초", DriveForecast.duration(50.0))
        assertEquals("1분", DriveForecast.duration(60.0))
        assertEquals("4분", DriveForecast.duration(200.0))
    }
}
