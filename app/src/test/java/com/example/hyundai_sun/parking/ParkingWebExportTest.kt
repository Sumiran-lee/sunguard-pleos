package com.example.hyundai_sun.parking

import com.example.hyundai_sun.sun.SolarCalculator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * 웹 미리보기 주차 모드(tools/web-preview/parking.html)가 쓰는 데이터. 주차장·추천·경로·그림자 모양을 앱 코드로 계산해 그대로 내보낸다.
 *   GRANDEUR_WEB=1 sh ./gradlew :app:testDebugUnitTest --tests '*ParkingWebExportTest*'
 * 표본 시각: 2026-11-12 14:20(서울), 2시간 머묾. ParkingActivity 의 기본값(머무는 시간 2시간)과 같다.
 */
class ParkingWebExportTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    private fun pt(p: P2) = JSONArray().put(r(p.x)).put(r(p.y))
    private fun pts(list: List<P2>) = JSONArray().apply { list.forEach { put(pt(it)) } }
    private fun r(v: Double) = (v * 1000).roundToInt() / 1000.0
    private fun direction(deg: Double) = listOf("북", "북동", "동", "남동", "남", "남서", "서", "북서")[((deg + 22.5).mod(360.0) / 45).toInt() % 8]

    @Test fun export() {
        assumeTrue(System.getenv("GRANDEUR_WEB") != null)
        val arrivalZ = ZonedDateTime.of(2026, 11, 12, 14, 20, 0, 0, zone)
        val arrival = arrivalZ.toInstant()
        val stay = 120
        val lots = JSONArray()
        for (lot in ParkingLot.ALL) {
            val o = JSONObject()
            o.put("id", lot.id).put("name", lot.name).put("short", lot.short).put("place", lot.place)
            o.put("min", pt(lot.min)).put("max", pt(lot.max))
            o.put("areas", JSONArray().apply { lot.areas.forEach { put(JSONObject().put("kind", it.kind.name).put("pts", pts(it.outline))) } })
            o.put("buildings", JSONArray().apply { lot.buildings.forEach { put(JSONObject().put("name", it.name).put("pts", pts(it.outline)).put("h", it.heightM).put("tone", it.tone.name).put("center", pt(it.center))) } })
            o.put("trees", JSONArray().apply { lot.trees.forEach { put(JSONObject().put("c", pt(it.center)).put("r", it.crownRadius).put("h", it.heightM).put("kind", it.kind.asset)) } })
            o.put("slots", JSONArray().apply {
                lot.slots.forEach { s ->
                    put(JSONObject().put("id", s.id).put("c", pt(s.center)).put("out", s.outDeg).put("kind", s.kind.name)
                        .put("depth", s.depth).put("width", s.width).put("mouth", pt(s.mouth))
                        .put("occ", s.occupant?.let { JSONObject().put("paint", it.paint.code).put("heading", it.headingDeg) } ?: JSONObject.NULL))
                }
            })
            o.put("arrows", JSONArray().apply { lot.arrows.forEach { put(JSONObject().put("at", pt(it.at)).put("h", it.headingDeg)) } })
            o.put("circulation0", pts(lot.circulation.take(2))).put("circulation", pts(lot.circulation))
            o.put("door", pt(lot.door)).put("doorLabel", lot.doorLabel).put("entrance", pt(lot.entrance))
            o.put("free", lot.freeSlots.count { it.kind == SlotKind.NORMAL })

            // 표본 상황
            val sun = ParkingAdvisor.sun(lot, arrival)
            val times = SolarCalculator.times(arrivalZ.toLocalDate(), zone, lot.latitude, lot.longitude)
            val ranked = ParkingAdvisor.ranked(lot, arrival, stay)
            val sc = JSONObject()
            sc.put("clock", clock.format(arrivalZ)).put("leave", clock.format(arrivalZ.plusMinutes(stay.toLong())))
            sc.put("sunText", "해 ${direction(sun.azimuthDeg)}쪽 ${sun.elevationDeg.roundToInt()}° · 일몰 ${times.sunset?.let { clock.format(it) } ?: "-"}")
            sc.put("sun", JSONObject().put("az", sun.azimuthDeg).put("el", sun.elevationDeg).put("up", sun.isUp))
            sc.put("shadowAlpha", 0.16 + 0.20 * minOf(1.0, sun.elevationDeg / 25.0))
            val sh = JSONObject()
            sh.put("buildings", JSONArray().apply { lot.buildings.forEach { put(pts(Shadows.prism(it.outline, it.heightM, sun))) } })
            sh.put("trees", JSONArray().apply {
                lot.trees.forEach {
                    val e = Shadows.tree(it, sun)
                    put(JSONObject().put("c", pt(e.center)).put("minor", e.minor).put("major", e.major).put("axis", e.axisDeg))
                }
            })
            sh.put("trunks", JSONArray().apply {
                lot.trees.forEach { t -> put(pts(Shadows.prism(listOf(t.center + P2(-0.18, -0.18), t.center + P2(0.18, -0.18), t.center + P2(0.18, 0.18), t.center + P2(-0.18, 0.18)), t.heightM - t.crownRadius * 1.4, sun))) }
            })
            sh.put("cars", JSONArray().apply { lot.slots.forEach { s -> s.occupant?.let { c -> Shadows.car(s.center, c.headingDeg, sun).forEach { put(pts(it)) } } } })
            sc.put("shadows", sh)
            sc.put("lit", JSONObject().apply { ranked.forEach { put(it.slot.id, if (it.exposure.sunUpMinutes > 0) it.exposure.litMinutes / it.exposure.sunUpMinutes else 0.0) } })
            sc.put("picks", JSONArray().apply {
                ranked.take(3).forEachIndexed { i, rec ->
                    val cells = rec.exposure.timeline.mapIndexed { k, v ->
                        val at = arrival.plusSeconds(((k + 0.5) * stay / rec.exposure.timeline.size * 60).toLong())
                        if (ParkingAdvisor.sun(lot, at).isUp) v else null
                    }
                    put(JSONObject().put("id", rec.slot.id).put("rank", i + 1).put("style", rec.style.name).put("styleLabel", rec.style.label)
                        .put("headline", rec.headline).put("reason", rec.styleReason).put("detail", rec.detail)
                        .put("shade", rec.exposure.litMinutes < 3)
                        .put("cells", JSONArray().apply { cells.forEach { put(it ?: JSONObject.NULL) } }))
                }
            })
            ranked.firstOrNull()?.let { best ->
                val plan = AutoPark.plan(lot, best.slot, best.style)
                sc.put("plan", JSONObject()
                    .put("points", JSONArray().apply {
                        plan.points.forEachIndexed { k, p ->
                            if (k % 3 != 0 && k != plan.points.size - 1) return@forEachIndexed
                            val c = p.center
                            put(JSONArray().put(r(p.axle.x)).put(r(p.axle.y)).put(r(c.x)).put(r(c.y)).put(r(p.headingDeg)).put(p.gear.name).put(r(p.steerDeg)).put(r(p.s)).put(r(p.t)).put(r(p.v)))
                        }
                    })
                    .put("phases", JSONArray().apply { plan.phases.forEach { put(JSONObject().put("label", it.label).put("t", it.startT)) } })
                    .put("duration", plan.duration))
                sc.put("tips", JSONArray().apply { ParkingAdvisor.cabinTips(lot, best, arrival, zone).forEach { put(JSONObject().put("kind", it.kind.name).put("title", it.title).put("detail", it.detail)) } })
            }
            o.put("scenario", sc)
            lots.put(o)
        }
        val out = File("../tools/web-preview/data")
        out.mkdirs()
        // 질감·나무 그림: 앱 에셋을 그대로
        val art = File(out, "parking").apply { mkdirs() }
        File("src/main/assets/parking").listFiles()?.filter { it.extension == "png" }?.forEach { it.copyTo(File(art, it.name), overwrite = true) }
        File(out, "parking.json").writeText(JSONObject().put("lots", lots).put("car", JSONObject().put("length", AutoPark.LENGTH).put("width", AutoPark.WIDTH).put("rear", 1.10)).toString())
        println("WEB parking export: ${ParkingLot.ALL.size} lots")
    }
}
