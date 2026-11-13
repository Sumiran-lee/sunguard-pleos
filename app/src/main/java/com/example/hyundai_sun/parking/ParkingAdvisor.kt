package com.example.hyundai_sun.parking

import com.example.hyundai_sun.sun.SolarCalculator
import com.example.hyundai_sun.sun.SunPosition
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** 내리기 전 할 일 종류(화면 아이콘). */
enum class TipKind { NONE, ROOF, VISOR, SIDE, REAR }

data class CabinTip(val kind: TipKind, val title: String, val detail: String)

/** 주차 방식. 전면 주차는 차 앞이 칸 안쪽, 후진 주차는 차 앞이 통로 쪽. */
enum class ParkStyle(val label: String) { FORWARD("전면 주차"), REVERSE("후진 주차") }

/**
 * 머무는 동안 차가 받는 햇빛.
 * @param litMinutes 차 지붕·유리에 직사광이 닿는 시간(분, 가려진 비율 반영)
 * @param frontMinutes 그중 해가 앞유리 쪽(차 앞 ±60°, 고도 65° 아래)에 있어 대시보드·운전대가 달궈지는 시간
 * @param heat 실내가 데워지는 정도(직달 일사 × 유리 면 가중, 10분 단위 합). 비교용 상대값
 * @param timeline 10분 간격 직사광 비율(0 그늘 ~ 1 해). 해가 없으면 0
 * @param shadeBy 가장 오래 그늘을 만든 것의 이름(건물 이름, "나무", "옆 차"). 없으면 null
 */
data class Exposure(
    val litMinutes: Double,
    val frontMinutes: Double,
    val heat: Double,
    val timeline: List<Double>,
    val sunUpMinutes: Double,
    val shadeBy: String?,
)

data class Recommendation(
    val slot: Slot,
    val style: ParkStyle,
    val exposure: Exposure,
    /** 반대 방식으로 세웠을 때(앞유리 비교용). 그 방식으로 들어갈 수 없으면 null. */
    val other: Exposure?,
    val walkM: Double,
    val stayMinutes: Int,
) {
    val shadeMinutes: Double get() = max(0.0, exposure.sunUpMinutes - exposure.litMinutes)

    /** 카드 첫 줄: 그늘이 얼마나 가는지. */
    val headline: String get() = when {
        exposure.sunUpMinutes < 1 -> "해가 없는 시간 · ${doorDistance()}"
        exposure.litMinutes < 3 -> "출차까지 내내 그늘"
        exposure.litMinutes > exposure.sunUpMinutes - 3 -> "햇빛 ${minutes(exposure.litMinutes)}"
        else -> "그늘 ${minutes(shadeMinutes)} · 햇빛 ${minutes(exposure.litMinutes)}"
    }

    /** 카드 둘째 줄: 왜 이 방향으로 세우는지. */
    val styleReason: String get() {
        val o = other
        return when {
            o != null && o.frontMinutes - exposure.frontMinutes >= 5 -> "${style.label} · 앞유리가 해를 등져요"
            exposure.frontMinutes >= 5 -> "${style.label} · 앞유리 햇빛 ${minutes(exposure.frontMinutes)}"
            style == ParkStyle.REVERSE -> "${style.label} · 나갈 때 편해요"
            else -> "${style.label} · 후진 경로가 좁아요"
        }
    }

    /** 셋째 줄: 무엇이 그늘을 만드는지와 걷는 거리. */
    val detail: String get() = listOfNotNull(exposure.shadeBy?.let { "$it 그늘" }, doorDistance()).joinToString(" · ")

    private fun doorDistance() = "입구까지 ${walkM.toInt()} m"

    companion object {
        fun minutes(m: Double): String {
            val total = (m / 5.0).let { kotlin.math.round(it) * 5 }.toInt().coerceAtLeast(0)
            return when {
                total < 60 -> "${max(total, if (m > 0.5) 5 else 0)}분"
                total % 60 == 0 -> "${total / 60}시간"
                else -> "${total / 60}시간 ${total % 60}분"
            }
        }
    }
}

/**
 * 빈 칸마다 머무는 시간 동안의 햇빛을 계산해 그늘이 오래 가는 칸과 세우는 방향을 추천한다.
 * 해 위치는 [SolarCalculator], 가림은 건물(각기둥)·나무(구형 수관)·옆 차(상자)로 직접 광선을 쏴서 구한다.
 */
object ParkingAdvisor {
    const val STEP_MIN = 10
    private const val CAR_HEIGHT = 1.47
    private const val TREE_BLOCK = 0.85

    /** 차 위 표본점(차 기준 앞 m, 오른쪽 m, 높이 m): 앞유리·지붕·뒷유리 × 왼쪽·가운데·오른쪽. */
    private val SAMPLES = listOf(1.25, 0.0, -1.3).flatMap { f -> listOf(-0.62, 0.0, 0.62).map { r -> Triple(f, r, if (f == 0.0) 1.42 else 1.18) } }

    fun sun(lot: ParkingLot, at: Instant): SunPosition = SolarCalculator.position(at, lot.latitude, lot.longitude)

    /** 해를 향하는 단위 벡터(동, 북, 위). */
    fun toSun(sun: SunPosition): DoubleArray {
        val e = Math.toRadians(sun.elevationDeg)
        val d = P2.dir(sun.azimuthDeg)
        return doubleArrayOf(d.x * kotlin.math.cos(e), d.y * kotlin.math.cos(e), kotlin.math.sin(e))
    }

    /** 맑은 날 직달 일사(대기 질량, Meinel 근사). 고도 0~90° → 0~약 1. */
    fun directNormal(elevationDeg: Double): Double {
        if (elevationDeg <= 0.5) return 0.0
        val airMass = 1.0 / kotlin.math.sin(Math.toRadians(elevationDeg))
        return 1.353 * 0.7.pow(airMass.pow(0.678)) / 1.0
    }

    /**
     * 차 표본점 중 해가 닿는 비율과 가장 크게 가린 것.
     * @param ignore 이 칸의 차(평가 대상)는 가림에서 뺀다.
     */
    fun litFraction(lot: ParkingLot, center: P2, headingDeg: Double, sun: SunPosition, ignore: Slot? = null): Pair<Double, String?> {
        if (!sun.isUp) return 0.0 to null
        val d = toSun(sun)
        val fwd = P2.dir(headingDeg)
        val right = fwd.right
        var lit = 0.0
        val blockers = HashMap<String, Double>()
        for ((f, r, z) in SAMPLES) {
            val p = center + fwd * f + right * r
            val (block, by) = blocked(lot, p, z, d, ignore)
            lit += 1.0 - block
            if (by != null) blockers.merge(by, block, Double::plus)
        }
        return lit / SAMPLES.size to blockers.maxByOrNull { it.value }?.key
    }

    /** 점 (p, z) 에서 해 쪽으로 쏜 광선이 가려지는 정도(0~1)와 가린 것. */
    private fun blocked(lot: ParkingLot, p: P2, z: Double, d: DoubleArray, ignore: Slot?): Pair<Double, String?> {
        for (b in lot.buildings) if (prismHit(b.outline, b.heightM, p, z, d)) return 1.0 to b.name
        for (s in lot.slots) {
            val car = s.occupant ?: continue
            if (s === ignore || s.id == ignore?.id) continue
            if (s.center.distance(p) > 14) continue
            if (prismHit(carOutline(s.center, car.headingDeg), CAR_HEIGHT, p, z, d)) return 1.0 to "옆 차"
        }
        var best = 0.0
        for (t in lot.trees) {
            if (sphereHit(t, p, z, d)) best = TREE_BLOCK
        }
        return if (best > 0) best to "나무" else 0.0 to null
    }

    fun carOutline(center: P2, headingDeg: Double, length: Double = 4.95, width: Double = 1.86): List<P2> {
        val f = P2.dir(headingDeg) * (length / 2)
        val r = P2.dir(headingDeg).right * (width / 2)
        return listOf(center + f + r, center + f - r, center - f - r, center - f + r)
    }

    /** 볼록 다각형 각기둥과 광선(위로 올라가는)의 교차. */
    internal fun prismHit(outline: List<P2>, height: Double, p: P2, z: Double, d: DoubleArray): Boolean {
        if (z >= height) return false
        val horizontal = sqrt(d[0] * d[0] + d[1] * d[1])
        if (horizontal < 1e-6) return false
        // 2D 선분 p → p + dir * tMax 를 볼록 다각형으로 자른다(Cyrus–Beck). t 는 수평 거리.
        val tMax = (height - z) / d[2] * horizontal
        val dx = d[0] / horizontal
        val dy = d[1] / horizontal
        var t0 = 0.0
        var t1 = tMax
        val n = outline.size
        // 다각형 감는 방향에 상관없이 안쪽을 판정
        val area = (0 until n).sumOf { outline[it] cross outline[(it + 1) % n] }
        val sign = if (area >= 0) 1.0 else -1.0
        for (i in 0 until n) {
            val a = outline[i]
            val b = outline[(i + 1) % n]
            val e = b - a
            // 안쪽: sign * cross(e, q - a) >= 0
            val num = sign * (e cross (p - a))
            val den = sign * (e.x * dy - e.y * dx)
            if (abs(den) < 1e-12) {
                if (num < 0) return false
            } else {
                val t = -num / den
                if (den > 0) t0 = max(t0, t) else t1 = minOf(t1, t)
            }
            if (t0 > t1) return false
        }
        return t0 <= t1 && t1 > 1e-6
    }

    private fun sphereHit(t: Tree, p: P2, z: Double, d: DoubleArray): Boolean {
        val cz = t.heightM - t.crownRadius
        val ox = p.x - t.center.x
        val oy = p.y - t.center.y
        val oz = z - cz
        val b = ox * d[0] + oy * d[1] + oz * d[2]
        val c = ox * ox + oy * oy + oz * oz - t.crownRadius * t.crownRadius
        val disc = b * b - c
        return disc >= 0 && (-b + sqrt(disc)) > 0
    }

    /** 이 칸에 이 방식으로 세우고 머무는 동안의 햇빛. */
    fun evaluate(lot: ParkingLot, slot: Slot, style: ParkStyle, start: Instant, stayMinutes: Int): Exposure {
        val heading = headingFor(slot, style)
        val steps = max(1, stayMinutes / STEP_MIN)
        val stepMin = stayMinutes.toDouble() / steps
        var lit = 0.0
        var front = 0.0
        var heat = 0.0
        var up = 0.0
        val timeline = ArrayList<Double>(steps)
        val shadeBy = HashMap<String, Double>()
        for (i in 0 until steps) {
            val at = start.plusSeconds(((i + 0.5) * stepMin * 60).toLong())
            val sun = sun(lot, at)
            if (!sun.isUp) { timeline += 0.0; continue }
            up += stepMin
            val (fraction, by) = litFraction(lot, slot.center, heading, sun, slot)
            timeline += fraction
            if (by != null) shadeBy.merge(by, 1.0 - fraction, Double::plus)
            lit += fraction * stepMin
            val rel = angleDiff(sun.azimuthDeg, heading)
            val el = sun.elevationDeg
            val horizontal = cosDeg(el)
            val windshield = max(0.0, cosDeg(rel)) * horizontal * 1.25
            val rear = max(0.0, -cosDeg(rel)) * horizontal * 0.55
            val side = abs(sinDeg(rel)) * horizontal * 0.45
            val roof = sinDeg(el) * 0.6
            heat += fraction * directNormal(el) * (roof + windshield + rear + side) * stepMin / STEP_MIN
            if (cosDeg(rel) > 0.5 && el < 65) front += fraction * stepMin
        }
        return Exposure(lit, front, heat, timeline, up, shadeBy.maxByOrNull { it.value }?.key)
    }

    /** 세운 뒤 차 앞이 향하는 방위. */
    fun headingFor(slot: Slot, style: ParkStyle): Double =
        if (style == ParkStyle.REVERSE) slot.outDeg else (slot.outDeg + 180.0).mod(360.0)

    /**
     * 빈 일반 칸을 그늘·앞유리·걷는 거리 순으로 고른다. 자동 주차로 들어갈 수 없는 방식은 뺀다.
     * 같은 열기면 후진 주차(나갈 때 편함), 그다음 입구에 가까운 칸.
     */
    fun recommend(lot: ParkingLot, start: Instant, stayMinutes: Int, count: Int = 3): List<Recommendation> =
        ranked(lot, start, stayMinutes).take(count)

    fun ranked(lot: ParkingLot, start: Instant, stayMinutes: Int): List<Recommendation> {
        val options = lot.freeSlots.filter { it.kind == SlotKind.NORMAL }.mapNotNull { slot ->
            val styles = ParkStyle.entries.filter { AutoPark.feasible(lot, slot, it) }
            if (styles.isEmpty()) return@mapNotNull null
            val results = styles.associateWith { evaluate(lot, slot, it, start, stayMinutes) }
            val best = results.minWith(compareBy<Map.Entry<ParkStyle, Exposure>> { it.value.heat - if (it.key == ParkStyle.REVERSE) 0.02 else 0.0 }).key
            val walk = slot.mouth.distance(lot.door)
            Recommendation(slot, best, results.getValue(best), results.entries.firstOrNull { it.key != best }?.value, walk, stayMinutes)
        }
        return options.sortedBy { it.exposure.heat + it.walkM * 0.004 }
    }

    /**
     * 내리기 전에 할 일: 머무는 동안 햇빛이 가장 센 때의 해 방향으로 어느 유리에 해가 드는지 본다.
     * 해 방향은 차 앞 기준(오른쪽 +). 그랜저의 전동 커튼은 2열 좌우 도어와 후면.
     */
    fun cabinTips(lot: ParkingLot, r: Recommendation, arrival: Instant, zone: java.time.ZoneId): List<CabinTip> {
        val e = r.exposure
        if (e.sunUpMinutes < 1) return listOf(CabinTip(TipKind.NONE, "가릴 곳이 없어요", "해가 없는 시간이에요"))
        if (e.litMinutes < 3) return listOf(CabinTip(TipKind.NONE, "가릴 곳이 없어요", "출차까지 그늘이에요"))
        val peak = e.timeline.indices.maxByOrNull { e.timeline[it] } ?: 0
        val at = arrival.plusSeconds(((peak + 0.5) * r.stayMinutes / e.timeline.size * 60).toLong())
        val sun = sun(lot, at)
        val rel = angleDiff(sun.azimuthDeg, headingFor(r.slot, r.style))
        val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(at.atZone(zone))
        val out = ArrayList<CabinTip>()
        out += CabinTip(TipKind.ROOF, "스마트 비전 루프 불투명 유지", "$time 무렵 햇빛이 가장 세요")
        if (e.frontMinutes >= 5) out += CabinTip(TipKind.VISOR, "앞유리 햇빛가리개 펼치기", "운전대·대시보드가 달궈져요")
        when {
            rel in 30.0..150.0 -> out += CabinTip(TipKind.SIDE, "오른쪽 도어 커튼 닫기", "2열 오른쪽 창으로 해가 들어요")
            rel in -150.0..-30.0 -> out += CabinTip(TipKind.SIDE, "왼쪽 도어 커튼 닫기", "2열 왼쪽 창으로 해가 들어요")
        }
        if (abs(rel) > 110) out += CabinTip(TipKind.REAR, "후면 커튼 닫기", "뒷유리로 해가 들어요")
        return out
    }
}
