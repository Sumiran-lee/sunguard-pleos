package com.example.hyundai_sun.parking

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tan

enum class Gear(val label: String) { P("P"), R("R"), N("N"), D("D") }

/**
 * 경로 위 한 점.
 * @param axle 뒷바퀴 축 가운데(차는 이 점을 기준으로 돈다)
 * @param headingDeg 차 앞이 향하는 방위
 * @param steerDeg 앞바퀴 조향각(오른쪽 +)
 * @param s 지나온 거리(m), @param t 시각(초), @param v 속도(m/s)
 */
data class PathPoint(val axle: P2, val headingDeg: Double, val gear: Gear, val steerDeg: Double, val s: Double, val t: Double, val v: Double) {
    /** 차 바닥 가운데(그림·충돌 판정 기준). */
    val center: P2 get() = axle + P2.dir(headingDeg) * AutoPark.AXLE_TO_CENTER
}

/** 화면 왼쪽 단계 목록. */
data class Phase(val label: String, val startT: Double)

data class ParkPlan(val slot: Slot, val style: ParkStyle, val points: List<PathPoint>, val phases: List<Phase>) {
    val duration: Double get() = points.last().t
    val final: PathPoint get() = points.last()

    /** t 초의 자세(선형 보간). */
    fun at(t: Double): PathPoint {
        if (t <= 0) return points.first()
        if (t >= duration) return points.last()
        var lo = 0
        var hi = points.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (points[mid].t <= t) lo = mid else hi = mid }
        val a = points[lo]
        val b = points[hi]
        val k = if (b.t > a.t) (t - a.t) / (b.t - a.t) else 0.0
        return PathPoint(
            a.axle + (b.axle - a.axle) * k,
            a.headingDeg + angleDiff(b.headingDeg, a.headingDeg) * k,
            if (k < 0.5) a.gear else b.gear,
            a.steerDeg + (b.steerDeg - a.steerDeg) * k,
            a.s + (b.s - a.s) * k, t, a.v + (b.v - a.v) * k,
        )
    }

    fun phaseIndex(t: Double): Int = phases.indexOfLast { it.startT <= t }.coerceAtLeast(0)

    /** 이 시각부터 차가 멈출 때(기어 변경 또는 끝)까지 남은 경로 — 화면의 예상 궤적선. */
    fun ahead(t: Double, maxM: Double = 7.0): List<PathPoint> {
        val now = at(t)
        val out = ArrayList<PathPoint>()
        out += now
        for (p in points) {
            if (p.t <= t) continue
            if (p.gear != now.gear || p.s - now.s > maxM) break
            out += p
        }
        return out
    }

    /** 남은 거리(m). */
    fun remaining(t: Double): Double = points.last().s - at(t).s
}

/**
 * 고른 칸까지의 자동 주차 경로. 실제 차량 제어가 아니라 화면 시뮬레이션이다.
 *
 * 순환 통로를 따라 들어와(코너는 반지름 [CORNER_R] 원호),
 * - 후진 주차: 칸을 지나 통로 반대쪽으로 붙어 멈춘 뒤(Q) 후진하며 90° 원호(반지름 [TURN_R])로 칸에 들어가 곧게 후진한다.
 * - 전면 주차: 칸 앞에서 90° 원호로 꺾어 들어가 곧게 전진한다.
 * 그랜저 최소 회전 반경 약 5.9 m(바깥 앞바퀴) → 뒷축 가운데 약 4.3 m. 여유를 두어 [TURN_R] = 4.6 m.
 */
object AutoPark {
    const val WHEELBASE = 2.895
    const val LENGTH = 5.035
    const val WIDTH = 1.88
    /** 뒷범퍼에서 뒷축까지 1.10 m → 차 가운데는 뒷축에서 앞으로 1.4175 m. */
    const val AXLE_TO_CENTER = LENGTH / 2 - 1.10
    const val TURN_R = 4.6
    const val CORNER_R = 5.5
    /** 후진 전에 통로 반대쪽으로 붙는 거리. */
    private const val MIN_RUN_UP = 4.0
    private const val RUN_UP = 9.0
    private const val DS = 0.05

    private const val CRUISE = 2.4
    private const val TURN_V = 1.3
    private const val CREEP = 0.75
    private const val ACCEL = 0.7
    private const val GEAR_PAUSE = 1.1

    private class Raw(val axle: P2, val heading: Double, val gear: Gear, val curvature: Double, val phase: Int = 0)

    private class Aisle(val from: P2, val dir: P2, val laneLat: Double, val slotAlong: Double, val straightStart: Double, val straightEnd: Double)

    /** 칸이 붙은 통로 구간의 정보. 통로 방향 기준 거리와 칸 입구에서 차로 중심까지 거리. */
    private fun aisle(lot: ParkingLot, slot: Slot): Aisle {
        val c = lot.circulation
        val i = slot.aisle
        val a = c[i]
        val b = c[i + 1]
        val len = (b - a).length
        val dir = (b - a) * (1 / len)
        val laneLat = abs((a - slot.mouth) cross dir)
        val slotAlong = (slot.center - a) dot dir
        val startTrim = if (i > 0) cornerTrim(c[i - 1], a, b) else 0.0
        val endTrim = if (i + 2 < c.size) cornerTrim(a, b, c[i + 2]) else 0.0
        return Aisle(a, dir, laneLat, slotAlong, startTrim, len - endTrim)
    }

    private fun cornerTrim(p0: P2, p1: P2, p2: P2): Double {
        val u1 = (p1 - p0).let { it * (1 / it.length) }
        val u2 = (p2 - p1).let { it * (1 / it.length) }
        val alpha = abs(Math.toDegrees(kotlin.math.atan2(u1 cross u2, u1 dot u2)))
        return CORNER_R * tan(Math.toRadians(alpha / 2))
    }

    /** 칸 안 마지막 뒷축 위치. */
    private fun finalAxle(slot: Slot, style: ParkStyle): P2 =
        slot.center - P2.dir(ParkingAdvisor.headingFor(slot, style)) * AXLE_TO_CENTER

    /** 기동 방법 하나: 통로 반대쪽으로 붙는 거리와 원호 반지름. */
    private data class Move(val swing: Double, val radius: Double)

    /** 시도해 볼 기동(앞의 것부터). 차 옆이 통로 반대편 칸 선을 넘지 않는 범위. */
    private fun moves(style: ParkStyle): List<Move> = if (style == ParkStyle.REVERSE)
        listOf(Move(0.9, TURN_R), Move(0.5, TURN_R), Move(1.4, TURN_R), Move(0.9, 5.2))
    else listOf(Move(1.8, TURN_R), Move(2.2, TURN_R), Move(1.2, TURN_R), Move(2.2, 4.4), Move(0.6, TURN_R))

    /** 통로 위 기동 시작점(통로 방향 거리), 옆 위치, 원호 반지름. 들어갈 수 없으면 null. */
    private fun start(slot: Slot, style: ParkStyle, a: Aisle, m: Move): Triple<Double, Double, Double>? {
        val lat = a.laneLat + m.swing
        if (lat + WIDTH / 2 > ParkingLot.AISLE_WIDTH - 0.15) return null
        val finalLat = (finalAxle(slot, style) - slot.mouth) dot slot.out
        // 전면: 원호가 칸 안 마지막 위치보다 깊이 끝나면 안 된다
        val r = if (style == ParkStyle.FORWARD) min(m.radius, lat - finalLat) else m.radius
        if (r < 4.3) return null
        val along = if (style == ParkStyle.REVERSE) a.slotAlong + r else a.slotAlong - r
        // 기동 시작점이 코너 원호 밖 직선 위, 옆으로 붙을 거리가 있어야 한다
        if (along - MIN_RUN_UP < a.straightStart - 1e-6 || along > a.straightEnd + 1e-6) return null
        return Triple(along, lat, r)
    }

    private val cache = HashMap<String, ParkPlan?>()

    fun feasible(lot: ParkingLot, slot: Slot, style: ParkStyle): Boolean = planOrNull(lot, slot, style) != null

    fun plan(lot: ParkingLot, slot: Slot, style: ParkStyle): ParkPlan =
        requireNotNull(planOrNull(lot, slot, style)) { "${slot.id} ${style.label} 경로 없음" }

    /** 부딪히지 않고 차로 안으로만 가는 첫 기동의 경로. 없으면 null. */
    @Synchronized
    fun planOrNull(lot: ParkingLot, slot: Slot, style: ParkStyle): ParkPlan? {
        val key = "${lot.id}/${slot.id}/$style/${slot.occupant}"
        if (cache.containsKey(key)) return cache[key]
        val result = if (!slot.free || slot.aisle + 1 >= lot.circulation.size) null else {
            val a = aisle(lot, slot)
            moves(style).firstNotNullOfOrNull { m ->
                val (along, lat, r) = start(slot, style, a, m) ?: return@firstNotNullOfOrNull null
                build(lot, slot, style, a, along, lat, r).takeIf { clear(lot, slot, it) }
            }
        }
        cache[key] = result
        return result
    }

    private fun build(lot: ParkingLot, slot: Slot, style: ParkStyle, a: Aisle, along: Double, lat: Double, r: Double): ParkPlan {
        val c = lot.circulation
        val raw = ArrayList<Raw>()
        fun aislePoint(s: Double, l: Double): P2 = slot.mouth + slot.out * l + a.dir * (s - a.slotAlong)
        val runUp = min(RUN_UP, along - a.straightStart)
        // 1) 순환 통로를 따라 이 통로 구간까지(코너 원호 포함)
        drivePolyline(c.subList(0, slot.aisle + 1) + aislePoint(along - runUp, a.laneLat), raw)
        // 2) 통로 반대쪽으로 부드럽게 붙으며 기동 시작점까지
        val from = raw.last().axle
        val run = (aislePoint(along, lat) - from) dot a.dir
        val n = max(2, (run / DS).toInt())
        for (k in 1..n) {
            val u = k.toDouble() / n
            val p = from + a.dir * (run * u) + slot.out * ((lat - a.laneLat) * smooth(u))
            val slope = (lat - a.laneLat) * 6 * u * (1 - u) / run
            raw += Raw(p, P2.compass(a.dir + slot.out * slope), Gear.D, 0.0)
        }
        if (style == ParkStyle.REVERSE) {
            // 3) 후진 원호: 차 앞 방향 a → out
            val phi = angleDiff(slot.outDeg, P2.compass(a.dir))
            arc(raw, raw.last().axle, raw.last().heading, Gear.R, -sign(phi) / r, abs(Math.toRadians(phi)) * r, phase = 1)
            // 4) 곧게 후진해 칸 안으로
            straightTo(raw, finalAxle(slot, style), Gear.R, phase = 2)
        } else {
            val phi = angleDiff((slot.outDeg + 180).mod(360.0), P2.compass(a.dir))
            arc(raw, raw.last().axle, raw.last().heading, Gear.D, sign(phi) / r, abs(Math.toRadians(phi)) * r, phase = 1)
            straightTo(raw, finalAxle(slot, style), Gear.D, phase = 2)
        }
        return timed(slot, style, raw)
    }

    /** 경로 내내 다른 차(사방 5 cm 여유)·건물과 겹치지 않고, 칸 근처가 아니면 차로(아스팔트) 위에만 있는지. */
    fun clear(lot: ParkingLot, slot: Slot, plan: ParkPlan): Boolean {
        val cars = lot.slots.filter { it.occupant != null }.map { it.center to ParkingAdvisor.carOutline(it.center, it.occupant!!.headingDeg, LENGTH + 0.1, WIDTH + 0.1) }
        for (p in plan.points) {
            val center = p.center
            val body = ParkingAdvisor.carOutline(center, p.headingDeg, LENGTH, WIDTH)
            for ((c, car) in cars) if (c.distance(center) < 6.0 && overlaps(body, car)) return false
            for (b in lot.buildings) if (overlaps(body, b.outline)) return false
            if (center.distance(slot.center) > 3.5 && body.any { !drivable(lot, it) }) return false
        }
        return true
    }

    /** 볼록 다각형 두 개가 겹치는지(분리축). */
    fun overlaps(a: List<P2>, b: List<P2>): Boolean {
        for (poly in listOf(a, b)) for (i in poly.indices) {
            val e = poly[(i + 1) % poly.size] - poly[i]
            val axis = P2(-e.y, e.x)
            var amin = Double.MAX_VALUE; var amax = -Double.MAX_VALUE
            for (q in a) { val d = q dot axis; amin = min(amin, d); amax = max(amax, d) }
            var bmin = Double.MAX_VALUE; var bmax = -Double.MAX_VALUE
            for (q in b) { val d = q dot axis; bmin = min(bmin, d); bmax = max(bmax, d) }
            if (amax < bmin || bmax < amin) return false
        }
        return true
    }

    /** 맨 위에 그려지는 바닥이 아스팔트나 도로인지. 바닥 영역은 축 정렬 사각형이다. */
    fun drivable(lot: ParkingLot, p: P2): Boolean {
        val top = lot.areas.lastOrNull { area ->
            val xs = area.outline.map { it.x }
            val ys = area.outline.map { it.y }
            p.x >= xs.min() - 1e-6 && p.x <= xs.max() + 1e-6 && p.y >= ys.min() - 1e-6 && p.y <= ys.max() + 1e-6
        } ?: return false
        return top.kind == AreaKind.ASPHALT || top.kind == AreaKind.STREET || top.kind == AreaKind.CROSSWALK
    }

    private fun smooth(u: Double) = u * u * (3 - 2 * u)

    /** 꼭짓점마다 반지름 [CORNER_R] 원호로 둥글린 꺾은선을 따라 전진. */
    private fun drivePolyline(points: List<P2>, out: MutableList<Raw>) {
        var pos = points[0]
        var heading = P2.compass(points[1] - points[0])
        out += Raw(pos, heading, Gear.D, 0.0)
        for (i in 1 until points.size) {
            val p1 = points[i]
            if (i == points.size - 1) { straightTo(out, p1, Gear.D); break }
            val p0 = points[i - 1]
            val p2 = points[i + 1]
            val u1 = (p1 - p0).let { it * (1 / it.length) }
            val u2 = (p2 - p1).let { it * (1 / it.length) }
            val turn = angleDiff(P2.compass(u2), P2.compass(u1))
            val d = CORNER_R * tan(Math.toRadians(abs(turn) / 2))
            straightTo(out, p1 - u1 * d, Gear.D)
            pos = out.last().axle
            heading = out.last().heading
            arc(out, pos, heading, Gear.D, sign(turn) / CORNER_R, Math.toRadians(abs(turn)) * CORNER_R)
        }
    }

    private fun straightTo(out: MutableList<Raw>, target: P2, gear: Gear, phase: Int = 0) {
        val from = out.last()
        val d = target - from.axle
        val len = d.length
        if (len < 1e-4) return
        // 진행 방향(전진/후진)과 차 방향이 맞는지 확인: 곧은 구간은 차 방향 그대로
        val heading = if (gear == Gear.R) P2.compass(-d) else P2.compass(d)
        check(abs(angleDiff(heading, from.heading)) < 3.0) { "곧은 구간 방향 불일치" }
        val n = max(1, (len / DS).toInt())
        for (k in 1..n) out += Raw(from.axle + d * (k.toDouble() / n), heading, gear, 0.0, phase)
    }

    /**
     * 원호. curvature > 0 이면 앞바퀴를 오른쪽으로(전진 시 시계 방향 회전).
     * 후진하면 같은 조향에서 차 방향이 반대로 돈다.
     */
    private fun arc(out: MutableList<Raw>, start: P2, startHeading: Double, gear: Gear, curvature: Double, length: Double, phase: Int = 0) {
        val n = max(2, (length / DS).toInt())
        val ds = length / n
        val sgn = if (gear == Gear.R) -1.0 else 1.0
        var p = start
        var h = startHeading
        for (k in 1..n) {
            val dTheta = Math.toDegrees(curvature * ds) * sgn
            // 정확한 현(chord): 반지름 1/k 원 위를 ds 만큼
            val chord = 2 / abs(curvature) * kotlin.math.sin(abs(curvature) * ds / 2)
            val mid = h + dTheta / 2
            p = p + P2.dir(mid) * (chord * sgn)
            h = (h + dTheta).mod(360.0)
            out += Raw(p, h, gear, curvature, phase)
        }
    }

    /** 거리·시간·속도. 기어가 바뀌면 멈춰 [GEAR_PAUSE] 초 쉰다. 곡선에서는 느리게, 후진 직선은 기어가듯. */
    private fun timed(slot: Slot, style: ParkStyle, raw: List<Raw>): ParkPlan {
        // 같은 기어끼리 묶는다
        val legs = ArrayList<List<Raw>>()
        var cur = ArrayList<Raw>()
        for (r in raw) {
            if (cur.isNotEmpty() && cur.last().gear != r.gear) { legs += cur; cur = arrayListOf(cur.last().let { Raw(it.axle, it.heading, r.gear, r.curvature, r.phase) }) }
            cur += r
        }
        legs += cur
        val points = ArrayList<PathPoint>()
        val phaseOf = ArrayList<Int>()
        val phases = ArrayList<Phase>()
        var s = 0.0
        var t = 0.0
        for ((li, leg) in legs.withIndex()) {
            if (li > 0) t += GEAR_PAUSE
            val dist = DoubleArray(leg.size)
            for (k in 1 until leg.size) dist[k] = dist[k - 1] + (leg[k].axle - leg[k - 1].axle).length
            val total = dist.last()
            val limit = DoubleArray(leg.size) { k ->
                val turning = abs(leg[k].curvature) > 1e-6
                when {
                    leg[k].gear == Gear.R -> if (turning) TURN_V * 0.8 else CREEP
                    turning -> TURN_V
                    else -> CRUISE
                }
            }
            // 곡선 앞에서 미리 줄이도록 앞뒤로 가속 제한
            val v = DoubleArray(leg.size) { k -> min(limit[k], min(sqrt(2 * ACCEL * dist[k]) + 0.15, sqrt(2 * ACCEL * (total - dist[k])))) }
            for (k in leg.size - 2 downTo 0) v[k] = min(v[k], sqrt(v[k + 1] * v[k + 1] + 2 * ACCEL * (dist[k + 1] - dist[k])))
            for (k in 1 until leg.size) v[k] = min(v[k], sqrt(v[k - 1] * v[k - 1] + 2 * ACCEL * (dist[k] - dist[k - 1])) + 1e-3)
            v[leg.size - 1] = 0.0
            for (k in leg.indices) {
                if (k > 0) {
                    val ds = dist[k] - dist[k - 1]
                    val avg = max(0.12, (v[k] + v[k - 1]) / 2)
                    t += ds / avg
                    s += ds
                }
                val r = leg[k]
                val steer = Math.toDegrees(atan(WHEELBASE * r.curvature))
                points += PathPoint(r.axle, r.heading, r.gear, steer, s, t, v[k])
                phaseOf += r.phase
            }
        }
        // 단계: 진입(D) → (후진이면) 자리 지나 정지·변속 → 칸으로 회전 → 정렬 → 완료
        phases += Phase("주차장 진입 · 자리로 이동", 0.0)
        val turn = phaseOf.indexOfFirst { it == 1 }
        val align = phaseOf.indexOfFirst { it == 2 }.let { if (it < 0) points.size - 1 else it }
        if (style == ParkStyle.REVERSE) {
            phases += Phase("자리 지나 정지 · R 변속", points[turn].t - GEAR_PAUSE)
            phases += Phase("후진 · 칸으로 회전", points[turn].t)
        } else {
            phases += Phase("전진 · 칸으로 회전", points[turn].t)
        }
        phases += Phase("정렬 · 곧게 들어가기", points[align].t)
        val end = points.last()
        t = end.t + 0.8
        points += PathPoint(end.axle, end.headingDeg, Gear.P, 0.0, end.s, t, 0.0)
        phases += Phase("주차 완료 · P", end.t + 0.4)
        return ParkPlan(slot, style, points, phases)
    }
}
