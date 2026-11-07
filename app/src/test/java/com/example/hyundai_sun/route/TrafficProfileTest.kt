package com.example.hyundai_sun.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TrafficProfileTest {

    /** 2km 직선, 정체 없으면 120초 (60km/h). */
    private val road = Route(
        id = "road", name = "road", direction = "", startName = "A", endName = "B",
        nodes = (0..20).map { i -> Route.Node(37.0 + i * 0.000899, 127.0, i * 100.0, i * 6.0) },
        tunnels = emptyList(),
    )
    private val stopsOnRoad = listOf(0.0, 1_000.0, 2_000.0)

    @Test
    fun legTimeIsTheDifferenceBetweenWaypoints() {
        // 차는 경로 밖 5km 지점. 출발점까지 300초, 중간점까지 480초(앞 1km에 180초), 도착점까지 540초(뒤 1km에 60초)
        val stops = listOf(
            TrafficProfile.Stop(5_000.0, 300.0),
            TrafficProfile.Stop(6_000.0, 480.0),
            TrafficProfile.Stop(7_000.0, 540.0),
        )
        val profile = TrafficProfile.fromWaypoints(road, 0L, stopsOnRoad, stops, emptyList())
        assertEquals(2, profile.measuredLegs)
        val timed = profile.applyTo(road)
        assertEquals(180.0, timed.positionAtDistance(1_000.0).elapsedS, 1e-6)
        assertEquals(240.0, timed.durationS, 1e-6)
    }

    @Test
    fun congestionDecidesWhereInsideTheLegItIsSlow() {
        // 앞 1km 중 앞쪽 500m만 정체(평균 10km/h)라고 내비가 알려줬다. 구간 전체는 240초.
        val stops = listOf(
            TrafficProfile.Stop(5_000.0, 300.0),
            TrafficProfile.Stop(6_000.0, 540.0),
            TrafficProfile.Stop(7_000.0, 600.0),
        )
        val congestion = listOf(TrafficProfile.Congestion(offsetM = 5_000.0, lengthM = 500.0, speedKmh = 10.0))
        val timed = TrafficProfile.fromWaypoints(road, 0L, stopsOnRoad, stops, congestion).applyTo(road)
        val slow = timed.positionAtDistance(500.0).elapsedS
        val fast = timed.positionAtDistance(1_000.0).elapsedS - slow
        assertEquals(240.0, timed.positionAtDistance(1_000.0).elapsedS, 1e-6)
        assertEquals(6.0, slow / fast, 1e-6) // 10km/h 구간 180초 : 60km/h 구간 30초 비율 그대로
    }

    @Test
    fun dropsLegsTheNavigationDroveDifferently() {
        // 뒤 구간은 내비가 5km를 돌아갔다 → 버리고 정체 없는 시간을 쓴다
        val stops = listOf(
            TrafficProfile.Stop(5_000.0, 300.0),
            TrafficProfile.Stop(6_000.0, 480.0),
            TrafficProfile.Stop(11_000.0, 900.0),
        )
        val profile = TrafficProfile.fromWaypoints(road, 0L, stopsOnRoad, stops, emptyList())
        assertEquals(1, profile.measuredLegs)
        assertEquals(240.0, profile.applyTo(road).durationS, 1e-6) // 180 + 정체 없는 60
    }

    @Test
    fun relayEncodingRoundTrips() {
        val profile = TrafficProfile("road", 1_761_800_000_000L, 2, 1, listOf(TrafficProfile.Segment(0.0, 1_360.0, 95.5)))
        val decoded = TrafficProfile.decode("road", profile.encode())
        assertNotNull(decoded)
        assertEquals(profile, decoded)
        assertEquals(TrafficProfile("road", 5L, 2, 0, emptyList()), TrafficProfile.decode("road", "5|2|0|"))
    }
}
