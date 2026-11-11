package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class DriveAnnouncerTest {

    private val zone = ZoneId.of("Asia/Seoul")

    /** 경로를 일정 속도로 달리며 1초마다 안내를 받는다. (거리, 문장) 목록. */
    private fun drive(routeId: String, departure: ZonedDateTime, speed: Double, fromM: Double = 0.0, toM: Double? = null): List<Pair<Double, String>> {
        val route = Route.parse(File("src/main/assets/routes/$routeId.json").readText())
        val forecast = DriveForecast(route, VehicleGeometries.SONATA, setOf(Seat.DRIVER))
        val announcer = DriveAnnouncer()
        val said = mutableListOf<Pair<Double, String>>()
        var d = fromM
        var t = 0.0
        val end = toM ?: route.lengthM
        while (d < end) {
            val s = forecast.at(d, departure.plusSeconds(t.toLong()), speed)
            announcer.update(s, d, speed, t)?.let { said += d to it }
            d += speed
            t += 1.0
        }
        return said
    }

    @Test
    fun tunnelExitIsAnnouncedBeforeTheExitAndOnlyOnce() {
        val route = Route.parse(File("src/main/assets/routes/gangneung_incheon_yeongdong.json").readText())
        val departure = ZonedDateTime.of(2026, 11, 3, 15, 0, 0, 0, zone)
        val said = drive(route.id, departure, 25.0, toM = 60_000.0)
        said.forEach { println("${(it.first / 1000).format()}km  ${it.second}") }
        said.filter { it.second.startsWith("터널") }.forEach { (d, _) ->
            val tunnel = route.tunnels.first { d in it }
            val leadS = (tunnel.endInclusive - d) / 25.0
            assertTrue("출구 ${leadS}초 전", leadS in 0.0..DriveAnnouncer.TUNNEL_LEAD_S + 2)
        }
        assertEquals("같은 문장이 같은 곳에서 두 번 나오면 안 된다", said.size, said.map { it.second to (it.first / 300).toInt() }.toSet().size)
        said.zipWithNext().forEach { (a, b) -> assertTrue((b.first - a.first) / 25.0 >= DriveAnnouncer.MIN_GAP_S - 1) }
    }

    @Test
    fun standingStillSaysNothing() {
        val route = Route.parse(File("src/main/assets/routes/gangneung_incheon_yeongdong.json").readText())
        val forecast = DriveForecast(route, VehicleGeometries.SONATA, setOf(Seat.DRIVER))
        val announcer = DriveAnnouncer()
        val tunnel = route.tunnels.first()
        val d = tunnel.endInclusive - 50
        val s = forecast.at(d, ZonedDateTime.of(2026, 11, 3, 15, 0, 0, 0, zone), 0.0)
        assertEquals(null, announcer.update(s, d, 0.0, 0.0))
        assertEquals(null, announcer.update(s, d, null, 10.0))
    }

    @Test
    fun cityDriveDoesNotChatter() {
        val departure = ZonedDateTime.of(2026, 11, 10, 8, 0, 0, 0, zone)
        val said = drive("olympic_daero_eastbound", departure, 15.0)
        said.forEach { println("${(it.first / 1000).format()}km  ${it.second}") }
        // 16km 도심 길에서 1km에 한 번 넘게 말하면 시끄럽다
        assertTrue("${said.size}번", said.size <= 16)
    }

    @Test
    fun mountainShadeAndGlareDoNotRepeat() {
        // 산 그늘이 짧게 반복되는 국도 1호선 남쪽과, 눈부심 안내가 두 번 나오던 강변북로
        val departure = ZonedDateTime.of(2026, 11, 11, 15, 0, 0, 0, zone)
        for ((id, speed, from, to) in listOf(
            listOf("seoul_daejeon_national", 25.0, 125_000.0, 165_000.0),
            listOf("gangbyeon_eastbound", 14.0, 0.0, 10_000.0),
        )) {
            val said = drive(id as String, departure, speed as Double, from as Double, to as Double)
            said.forEach { println("$id ${(it.first / 1000).format()}km  ${it.second}") }
            said.groupBy { it.second }.values.forEach { same ->
                same.zipWithNext().forEach { (a, b) -> assertTrue("같은 말 반복: ${a.second}", (b.first - a.first) / speed >= DriveAnnouncer.REPEAT_S - 1) }
            }
            val shade = said.filter { it.second.contains("그늘을 벗어나요") }
            shade.zipWithNext().forEach { (a, b) -> assertTrue("그늘 안내가 잦다", (b.first - a.first) / speed >= DriveAnnouncer.SHADE_QUIET_S - 1) }
        }
    }

    private fun Double.format() = "%.2f".format(this)
}

