package com.example.hyundai_sun.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RouteCatalogTest {

    private val routes = File("src/main/assets/routes").listFiles { f -> f.name.endsWith(".json") }!!.map { Route.parse(it.readText()) }

    @Test
    fun everyTripOffersAlternatives() {
        val trips = routes.groupBy { it.trip }
        assertEquals(setOf("cheongdam_jamsil", "bokjeong_suji", "yeouido_jamsil", "gangneung_incheon", "gangneung_hoenggye", "daegwallyeong_hoenggye", "seoul_gangneung", "seoul_daejeon"), trips.keys)
        trips.forEach { (trip, list) -> if (trip != "bokjeong_suji") assertTrue("$trip 대안 경로", list.size >= 2) }  // 시연 경로는 하나뿐
    }

    @Test
    fun eastboundOlympicIsTheWestboundRoadReversed() {
        // 서쪽 방향은 앱에서 뺐고 테스트 자료로만 남아 있다
        val west = Route.parse(File("src/test/resources/routes/olympic_daero_westbound.json").readText())
        val east = routes.first { it.id == "olympic_daero_eastbound" }
        assertEquals(west.lengthM, east.lengthM, 1.0)
        assertTrue("동쪽으로 간다", east.positionAtFraction(1.0).longitude > east.positionAtFraction(0.0).longitude + 0.1)
        // 본선은 대체로 동쪽(북동~남동)을 향한다
        (4..16).map { east.positionAtFraction(it / 20.0).headingDeg }.forEach { assertTrue("heading $it", it in 20.0..170.0) }
        assertEquals(west.tunnels.size, east.tunnels.size)
    }
}
