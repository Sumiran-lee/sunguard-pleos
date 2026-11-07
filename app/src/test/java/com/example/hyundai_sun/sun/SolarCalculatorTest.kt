package com.example.hyundai_sun.sun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

class SolarCalculatorTest {

    private val seoul = ZoneId.of("Asia/Seoul")
    private val seoulLat = 37.5665
    private val seoulLon = 126.9780

    /**
     * NREL 태양 위치 알고리즘(SPA) 논문의 공식 검증 예제.
     * Reda & Andreas, "Solar Position Algorithm for Solar Radiation Applications", NREL/TP-560-34302 (2008), Table A5.1
     * 2003-10-17 12:30:30 (UTC-7), 위도 39.742476, 경도 -105.1786 → 천정각 50.11162°, 방위각 194.34024°
     */
    @Test
    fun matchesNrelReferenceExample() {
        val sun = SolarCalculator.position(Instant.parse("2003-10-17T19:30:30Z"), 39.742476, -105.1786)
        assertEquals(90.0 - 50.11162, sun.elevationDeg, 0.05)
        assertEquals(194.34024, sun.azimuthDeg, 0.05)
    }

    /** 하지 남중 고도 = 90 - 위도 + 자전축 기울기(23.44°). */
    @Test
    fun summerSolsticeNoonElevationInSeoul() {
        val noon = SolarCalculator.times(LocalDate.of(2026, 6, 21), seoul, seoulLat, seoulLon).solarNoon
        val sun = SolarCalculator.position(noon.toInstant(), seoulLat, seoulLon)
        assertEquals(90.0 - seoulLat + 23.44, sun.elevationDeg, 0.1)
        assertEquals(180.0, sun.azimuthDeg, 0.5)
    }

    /** 동지 남중 고도 = 90 - 위도 - 23.44°. */
    @Test
    fun winterSolsticeNoonElevationInSeoul() {
        val noon = SolarCalculator.times(LocalDate.of(2026, 12, 22), seoul, seoulLat, seoulLon).solarNoon
        val sun = SolarCalculator.position(noon.toInstant(), seoulLat, seoulLon)
        assertEquals(90.0 - seoulLat - 23.44, sun.elevationDeg, 0.1)
    }

    /**
     * 서울 하지·동지 일출몰 시각. 한국천문연구원 역서 기준으로 널리 공개된 값과 ±2분 이내.
     * (하지: 일출 05:11, 일몰 19:57 / 동지: 일출 07:43, 일몰 17:17)
     */
    @Test
    fun seoulSunriseSunsetOnSolstices() {
        val june = SolarCalculator.times(LocalDate.of(2026, 6, 21), seoul, seoulLat, seoulLon)
        assertNear(LocalTime.of(5, 11), june.sunrise!!.toLocalTime())
        assertNear(LocalTime.of(19, 57), june.sunset!!.toLocalTime())

        val december = SolarCalculator.times(LocalDate.of(2026, 12, 22), seoul, seoulLat, seoulLon)
        assertNear(LocalTime.of(7, 43), december.sunrise!!.toLocalTime())
        assertNear(LocalTime.of(17, 17), december.sunset!!.toLocalTime())
    }

    /** 일몰 시각에 계산한 고도는 지평선 근처여야 한다 (위치 계산과 일출몰 계산이 서로 맞는지). */
    @Test
    fun elevationAtSunsetIsNearHorizon() {
        val sunset = SolarCalculator.times(LocalDate.of(2026, 10, 29), seoul, seoulLat, seoulLon).sunset!!
        val sun = SolarCalculator.position(sunset.toInstant(), seoulLat, seoulLon)
        // 해 윗부분이 지평선에 닿는 순간이라 중심 고도는 0보다 약간 아래 (굴절 보정 방식에 따라 -0.3 ~ -0.5)
        assertTrue(sun.elevationDeg in -0.6..0.0)
    }

    @Test
    fun polarNightHasNoSunrise() {
        val times = SolarCalculator.times(LocalDate.of(2026, 12, 21), ZoneId.of("UTC"), 78.22, 15.65) // 스발바르
        assertNull(times.sunrise)
        assertNull(times.sunset)
    }

    @Test
    fun afternoonSunIsInTheWest() {
        val instant = LocalDate.of(2026, 10, 29).atTime(17, 0).atZone(seoul).toInstant()
        val sun = SolarCalculator.position(instant, seoulLat, seoulLon)
        assertTrue(sun.azimuthDeg in 225.0..270.0)
        assertTrue(sun.elevationDeg in 0.0..10.0)
    }

    private fun assertNear(expected: LocalTime, actual: LocalTime, toleranceMinutes: Long = 2) {
        val diff = abs(Duration.between(expected, actual).toMinutes())
        assertTrue("expected $expected but was $actual", diff <= toleranceMinutes)
    }
}
