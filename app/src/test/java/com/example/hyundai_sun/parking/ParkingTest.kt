package com.example.hyundai_sun.parking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

class ParkingTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, 12, h, m, 0, 0, seoul).toInstant()

    private fun overlaps(a: List<P2>, b: List<P2>): Boolean {
        for (poly in listOf(a, b)) for (i in poly.indices) {
            val e = poly[(i + 1) % poly.size] - poly[i]
            val axis = P2(-e.y, e.x)
            val pa = a.map { it dot axis }
            val pb = b.map { it dot axis }
            if (pa.max() < pb.min() || pb.max() < pa.min()) return false
        }
        return true
    }

    private fun inside(poly: List<P2>, p: P2): Boolean {
        val xs = poly.map { it.x }
        val ys = poly.map { it.y }
        return p.x >= xs.min() - 1e-6 && p.x <= xs.max() + 1e-6 && p.y >= ys.min() - 1e-6 && p.y <= ys.max() + 1e-6
    }

    private fun drivable(lot: ParkingLot, p: P2): Boolean {
        val top = lot.areas.lastOrNull { inside(it.outline, p) } ?: return false
        return top.kind == AreaKind.ASPHALT || top.kind == AreaKind.STREET || top.kind == AreaKind.CROSSWALK
    }

    @Test
    fun reachabilityReport() {
        for (lot in ParkingLot.ALL) {
            val line = lot.freeSlots.joinToString(" ") { s ->
                s.id + ":" + ParkStyle.entries.filter { AutoPark.feasible(lot, s, it) }.joinToString("") { it.name.take(1) }.ifEmpty { "-" }
            }
            println("${lot.id} $line")
            for (h in listOf(9, 12, 14, 16)) {
                val sun = ParkingAdvisor.sun(lot, at(h, 20))
                println("  ${h}:20 sun az=${"%.0f".format(sun.azimuthDeg)} el=${"%.0f".format(sun.elevationDeg)}")
                for (r in ParkingAdvisor.recommend(lot, at(h, 20), 120)) {
                    val plan = AutoPark.plan(lot, r.slot, r.style)
                    println("    ${r.slot.id} ${r.headline} | ${r.styleReason} | ${r.detail} | heat=${"%.2f".format(r.exposure.heat)} ${"%.0f".format(plan.duration)}s")
                }
            }
        }
    }

    @Test
    fun everyFreeSlotHasACleanPath() {
        var plans = 0
        for (lot in ParkingLot.ALL) {
            val reachable = lot.freeSlots.filter { s -> ParkStyle.entries.any { AutoPark.feasible(lot, s, it) } }
            assertTrue("${lot.id}: 대부분 칸에 들어갈 수 있어야", reachable.size >= lot.freeSlots.size - 3)
            for (slot in lot.freeSlots) for (style in ParkStyle.entries) {
                if (!AutoPark.feasible(lot, slot, style)) continue
                val plan = AutoPark.plan(lot, slot, style)
                plans++
                val end = plan.final
                assertEquals("${lot.id} ${slot.id} $style 위치", 0.0, end.center.distance(slot.center), 0.03)
                assertEquals("${lot.id} ${slot.id} $style 방향", 0.0, angleDiff(end.headingDeg, ParkingAdvisor.headingFor(slot, style)), 0.5)
                var gearChanges = 0
                for (k in 1 until plan.points.size) {
                    val p = plan.points[k]
                    if (p.gear != plan.points[k - 1].gear) gearChanges++
                    assertTrue("시간 증가", p.t >= plan.points[k - 1].t)
                    assertTrue("속도 9 km/h 이하", p.v <= 2.6)
                    val step = p.axle.distance(plan.points[k - 1].axle)
                    assertTrue("${slot.id} 경로 끊김 $step", step < 0.2)
                    val body = ParkingAdvisor.carOutline(p.center, p.headingDeg, AutoPark.LENGTH, AutoPark.WIDTH)
                    for (other in lot.slots) {
                        val car = other.occupant ?: continue
                        val them = ParkingAdvisor.carOutline(other.center, car.headingDeg, AutoPark.LENGTH + 0.1, AutoPark.WIDTH + 0.1)
                        assertTrue("${lot.id} ${slot.id} $style 가 ${other.id} 와 부딪힘 (t=${"%.1f".format(p.t)})", !overlaps(body, them))
                    }
                    for (b in lot.buildings) assertTrue("${slot.id} 건물 충돌", !overlaps(body, b.outline))
                    if (p.center.distance(slot.center) > 3.5) {
                        for (corner in body) assertTrue("${lot.id} ${slot.id} $style 차로 밖 $corner (t=${"%.1f".format(p.t)})", drivable(lot, corner))
                    }
                }
                assertEquals("${slot.id} 변속 횟수", if (style == ParkStyle.REVERSE) 2 else 1, gearChanges)
                assertTrue("${slot.id} 단계 순서", plan.phases.zipWithNext().all { (a, b) -> a.startT <= b.startT })
            }
        }
        assertTrue(plans > 60)
    }

    @Test
    fun martStoreShadowReachesTheFrontRowsWhenTheSunIsLow() {
        val lot = ParkingLot.byId("mart")
        val noon = ParkingAdvisor.sun(lot, at(12, 30))
        assertTrue(noon.elevationDeg in 28.0..36.0)
        val a = lot.slots.first { it.id == "A-02" }
        val d = lot.slots.first { it.id == "D-03" }
        val afternoon = ParkingAdvisor.sun(lot, at(14, 30))
        assertEquals(0.0, ParkingAdvisor.litFraction(lot, a.center, 0.0, afternoon, a).first, 1e-9)
        assertEquals(1.0, ParkingAdvisor.litFraction(lot, d.center, 0.0, afternoon, d).first, 0.15)
        // 정오에는 그림자가 짧아 앞줄도 일부만 가린다
        assertTrue(ParkingAdvisor.litFraction(lot, a.center, 0.0, noon, a).first > 0.2)
        val best = ParkingAdvisor.recommend(lot, at(14, 20), 60)
        assertEquals(3, best.size)
        assertTrue(best.all { it.exposure.litMinutes < 5 && it.exposure.shadeBy == "매장" })
    }

    @Test
    fun downtownOfficeShadeMovesWithTheSun() {
        val lot = ParkingLot.byId("downtown")
        val morning = ParkingAdvisor.recommend(lot, at(9, 30), 60)
        val afternoon = ParkingAdvisor.recommend(lot, at(14, 30), 60)
        assertTrue(morning.isNotEmpty() && afternoon.isNotEmpty())
        // 오후: 서쪽 42 m 오피스 그늘
        assertTrue(afternoon.first().exposure.shadeBy == "오피스 A")
        assertTrue(afternoon.first().exposure.litMinutes < 10)
    }

    @Test
    fun windshieldFacesAwayFromALowSun() {
        // 해가 낮게 남서쪽, 그늘 없는 칸: 앞유리가 해를 등지는 방향을 고른다
        val lot = ParkingLot.byId("downtown")
        val ranked = ParkingAdvisor.ranked(lot, at(15, 30), 60)
        val sunny = ranked.filter { it.exposure.litMinutes > 30 && it.other != null }
        assertTrue(sunny.isNotEmpty())
        for (r in sunny) assertTrue("${r.slot.id}", r.exposure.frontMinutes <= r.other!!.frontMinutes + 1e-6)
    }

    @Test
    fun nightFallsBackToTheNearestSlot() {
        val lot = ParkingLot.byId("park")
        val night = ParkingAdvisor.recommend(lot, at(21), 60)
        assertTrue(night.all { it.exposure.sunUpMinutes == 0.0 })
        val walks = ParkingAdvisor.ranked(lot, at(21), 60).map { it.walkM }
        assertEquals(walks.sorted(), walks)
        assertTrue(night.first().headline.startsWith("해가 없는 시간"))
    }

    @Test
    fun prismHitsOnlyBelowTheRoof() {
        val box = listOf(P2(0.0, 10.0), P2(10.0, 10.0), P2(10.0, 20.0), P2(0.0, 20.0))
        // 남쪽 5 m 떨어진 점에서 북쪽 45° 해: 높이 10 m 건물에 가려짐, 높이 3 m 면 지붕 위로
        val d = doubleArrayOf(0.0, Math.sqrt(0.5), Math.sqrt(0.5))
        assertTrue(ParkingAdvisor.prismHit(box, 10.0, P2(5.0, 5.0), 1.0, d))
        assertTrue(!ParkingAdvisor.prismHit(box, 3.0, P2(5.0, 5.0), 1.0, d))
        assertTrue(!ParkingAdvisor.prismHit(box, 10.0, P2(15.0, 5.0), 1.0, d))
        assertTrue(!ParkingAdvisor.prismHit(box, 10.0, P2(5.0, 25.0), 1.0, d))
    }

    @Test
    fun durationLabels() {
        assertEquals("1시간 50분", Recommendation.minutes(110.0))
        assertEquals("2시간", Recommendation.minutes(119.0))
        assertEquals("5분", Recommendation.minutes(1.0))
        assertTrue(abs(0.0) == 0.0)
    }
}
