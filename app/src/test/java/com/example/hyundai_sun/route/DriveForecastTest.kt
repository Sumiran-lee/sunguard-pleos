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
    fun glareCountdownFollowsTheCarSpeedNotThePlan() {
        // 늦은 오후 서쪽으로 가는 길에서 정면 눈부심 직전 지점을 찾는다 (시계는 지점마다 계획 시각으로 맞춘다)
        val departure = ZonedDateTime.of(2026, 11, 3, 14, 0, 0, 0, zone)
        fun at(d: Double, speed: Double?) =
            forecast.at(d, departure.plusSeconds(route.positionAtDistance(d).elapsedS.toLong()), speed)
        val d = generateSequence(1000.0) { it + 100 }.takeWhile { it < route.lengthM }
            .first { at(it, 20.0).let { s -> s.advice.title.endsWith("뒤 정면 눈부심") && (s.glareStartM ?: 1e9) - it < 900 } }
        val ahead = at(d, 20.0).glareStartM!! - d

        // 서 있으면 초가 아니라 거리로
        assertTrue(at(d, 0.0).advice.title, at(d, 0.0).advice.title.endsWith("앞 정면 눈부심"))
        assertTrue(at(d, null).advice.title, at(d, null).advice.title.endsWith("앞 정면 눈부심"))
        // 같은 지점이라도 빠르면 더 짧게 센다
        val fast = 2 * ahead / 30   // 30초 걸리는 속도의 2배 → 15초 → "20초"
        assertEquals("${DriveForecast.duration(ahead / fast)} 뒤 정면 눈부심", at(d, fast).advice.title)
        val slow = ahead / 50       // 50초 걸리는 속도
        assertEquals("${DriveForecast.duration(50.0)} 뒤 정면 눈부심", at(d, slow).advice.title)
    }

    @Test
    fun durationsReadNaturally() {
        assertEquals("20초", DriveForecast.duration(14.0))
        assertEquals("50초", DriveForecast.duration(50.0))
        assertEquals("1분", DriveForecast.duration(60.0))
        assertEquals("4분", DriveForecast.duration(200.0))
    }
}
