package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class RouteTest {

    private val olympic = Route.parse(File("src/test/resources/routes/olympic_daero_westbound.json").readText())

    /** 북쪽으로 1km 갔다가 동쪽으로 1km 가는 직각 경로. */
    private val square = Route(
        id = "test", name = "test", direction = "", startName = "A", endName = "B",
        nodes = listOf(
            Route.Node(37.0, 127.0, 0.0, 0.0),
            Route.Node(37.008993, 127.0, 1000.0, 60.0),
            Route.Node(37.008993, 127.011256, 2000.0, 120.0),
        ),
        tunnels = listOf(1200.0..1400.0),
    )

    @Test
    fun interpolatesPositionHeadingAndTime() {
        val a = square.positionAtDistance(500.0)
        assertEquals(37.0045, a.latitude, 1e-4)
        assertEquals(0.0, a.headingDeg, 0.5)
        assertEquals(30.0, a.elapsedS, 1e-9)

        val b = square.positionAtDistance(1500.0)
        assertEquals(90.0, b.headingDeg, 0.5)
        assertEquals(90.0, b.elapsedS, 1e-9)
        assertTrue(square.positionAtDistance(1300.0).inTunnel)
        assertTrue(!b.inTunnel)
    }

    @Test
    fun clampsOutOfRange() {
        assertEquals(0.0, square.positionAtFraction(-1.0).distanceM, 1e-9)
        assertEquals(2000.0, square.positionAtFraction(2.0).distanceM, 1e-9)
    }

    @Test
    fun olympicDaeroGoesWestAlongTheHanRiver() {
        assertEquals(16.5, olympic.lengthM / 1000, 0.3) // 잠실 출발 ~ 여의도 도착 전 구간
        val start = olympic.positionAtFraction(0.0)
        val end = olympic.positionAtFraction(1.0)
        assertTrue("서쪽으로 간다", end.longitude < start.longitude - 0.1)
        // 진입·진출로를 뺀 본선은 대체로 서쪽(남서~북서)을 향한다
        (2..18).map { olympic.positionAtFraction(it / 20.0).headingDeg }.forEach {
            assertTrue("heading $it", it in 200.0..350.0)
        }
    }

    @Test
    fun winterEveningHasGlareOnOlympicDaero() {
        // 동지 16:30 출발: 해가 서남서 낮게 있어 서쪽으로 달리는 구간 어딘가에서 정면 눈부심이 생겨야 한다.
        val departure = LocalDate.of(2026, 12, 22).atTime(16, 30).atZone(ZoneId.of("Asia/Seoul"))
        val spans = RouteSunProfile.driverSpans(olympic, VehicleGeometries.IONIQ_5, departure, setOf(Seat.DRIVER))
        assertTrue(spans.any { it.exposure == SunExposure.GLARE })
        assertEquals(0.0, spans.first().startFraction, 1e-9)
        assertEquals(1.0, spans.last().endFraction, 1e-9)
    }

    @Test
    fun nightHasNoSunAnywhere() {
        val departure = LocalDate.of(2026, 10, 29).atTime(21, 0).atZone(ZoneId.of("Asia/Seoul"))
        val spans = RouteSunProfile.driverSpans(olympic, VehicleGeometries.IONIQ_5, departure, setOf(Seat.DRIVER))
        // 밤에는 터널(덮임)을 빼면 전 구간 해 없음
        assertTrue(spans.all { it.exposure == SunExposure.NO_SUN || it.exposure == SunExposure.COVERED })
        assertTrue(spans.any { it.exposure == SunExposure.NO_SUN })
    }

    private val seoulYangyang = Route.parse(File("src/test/resources/routes/yangyang_seoul_expressway.json").readText())

    @Test
    fun seoulYangyangHasLongTunnelsAndSunIsCoveredInside() {
        assertEquals(156.7, seoulYangyang.lengthM / 1000, 3.0) // 서울양양고속도로: 인제양양터널 등 산악 터널
        assertTrue("산악 터널", seoulYangyang.tunnels.size >= 5)
        val longest = seoulYangyang.tunnels.maxBy { it.endInclusive - it.start }
        assertTrue("인제양양터널(약 11km)", longest.endInclusive - longest.start in 10_000.0..11_500.0)

        val middle = (longest.start + longest.endInclusive) / 2 / seoulYangyang.lengthM
        val departure = LocalDate.of(2026, 10, 30).atTime(13, 0).atZone(ZoneId.of("Asia/Seoul"))
        val moment = RouteSunProfile.momentAt(seoulYangyang, VehicleGeometries.IONIQ_5, departure, middle, setOf(Seat.DRIVER))
        assertTrue(moment.position.inTunnel)
        assertEquals(SunExposure.COVERED, moment.cabin.seats.getValue(Seat.DRIVER).exposure)
    }
}