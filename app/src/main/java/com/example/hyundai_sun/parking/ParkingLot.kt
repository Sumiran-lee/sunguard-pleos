package com.example.hyundai_sun.parking

import com.example.hyundai_sun.model3d.Paint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 주차장 바닥 좌표(m). x 동쪽, y 북쪽. 방위는 태양 계산과 같이 북 0°, 동 90° (시계 방향). */
data class P2(val x: Double, val y: Double) {
    operator fun plus(o: P2) = P2(x + o.x, y + o.y)
    operator fun minus(o: P2) = P2(x - o.x, y - o.y)
    operator fun times(k: Double) = P2(x * k, y * k)
    operator fun unaryMinus() = P2(-x, -y)
    infix fun dot(o: P2) = x * o.x + y * o.y
    /** 이 벡터에서 o 로 시계 방향이면 음수(나침반 기준으로는 양의 회전). */
    infix fun cross(o: P2) = x * o.y - y * o.x
    val length get() = hypot(x, y)
    /** 시계 방향으로 90° 돌린 벡터(나침반으로 오른쪽). */
    val right get() = P2(y, -x)
    fun distance(o: P2) = hypot(x - o.x, y - o.y)

    companion object {
        /** 나침반 방위의 단위 벡터. */
        fun dir(deg: Double): P2 { val r = Math.toRadians(deg); return P2(sin(r), cos(r)) }
        fun compass(v: P2): Double = Math.toDegrees(atan2(v.x, v.y)).mod(360.0)
    }
}

/** 주차 칸 종류. 전기차 충전·장애인 칸은 추천하지 않는다. */
enum class SlotKind(val label: String) { NORMAL(""), EV("전기차 충전"), ACCESSIBLE("장애인") }

/** 먼저 서 있는 차. headingDeg 는 차 앞이 향하는 방위. */
data class Parked(val paint: Paint, val headingDeg: Double)

/**
 * 주차 칸 하나.
 * @param outDeg 칸 안쪽에서 통로로 나가는 방위. 후진 주차하면 차 앞이 이쪽을 본다.
 * @param aisle 이 칸이 붙은 통로(주차장 [ParkingLot.circulation] 의 몇 번째 구간인지).
 */
data class Slot(
    val id: String,
    val center: P2,
    val outDeg: Double,
    val aisle: Int,
    val kind: SlotKind = SlotKind.NORMAL,
    val occupant: Parked? = null,
    val width: Double = ParkingLot.SLOT_WIDTH,
    val depth: Double = ParkingLot.SLOT_DEPTH,
) {
    val out: P2 get() = P2.dir(outDeg)
    /** 칸 입구 가운데(통로와 만나는 선). */
    val mouth: P2 get() = center + out * (depth / 2)
    val free: Boolean get() = occupant == null
    val corners: List<P2> get() {
        val o = out * (depth / 2)
        val s = out.right * (width / 2)
        return listOf(center + o + s, center + o - s, center - o - s, center - o + s)
    }
}

enum class BuildingTone { WHITE, GLASS, WARM }

/** 건물: 볼록 다각형 바닥 + 높이(그림자를 만든다). */
data class Building(val name: String, val outline: List<P2>, val heightM: Double, val tone: BuildingTone = BuildingTone.WHITE) {
    val center: P2 get() = P2(outline.sumOf { it.x } / outline.size, outline.sumOf { it.y } / outline.size)
}

/** 나무 종류(그림). 11월이라 느티나무는 단풍이 들기 시작하고 은행나무는 노랗다. */
enum class TreeKind(val asset: String) { ZELKOVA("tree_zelkova"), GINKGO("tree_ginkgo"), PINE("tree_pine") }

/** 나무: 둥근 수관(가운데 높이 = heightM - crownRadius). 수관은 빛을 85% 가린다. */
data class Tree(val center: P2, val crownRadius: Double, val heightM: Double, val kind: TreeKind = TreeKind.ZELKOVA)

/** CROSSWALK 은 아스팔트 위에 그리는 횡단보도(차가 지나갈 수 있다). */
enum class AreaKind { ASPHALT, GRASS, SIDEWALK, WATER, PLAZA, STREET, CROSSWALK }

data class Area(val kind: AreaKind, val outline: List<P2>)

/** 통로 바닥의 진행 방향 화살표. */
data class Arrow(val at: P2, val headingDeg: Double)

/**
 * 야외 주차장 하나. 통로는 한 방향 순환([circulation]: 입구 → … → 출구)이다.
 * @param door 사람이 걸어갈 목적지(매장 입구 등). 같은 그늘이면 가까운 칸을 고른다.
 */
data class ParkingLot(
    val id: String,
    val name: String,
    val short: String,
    val place: String,
    val latitude: Double,
    val longitude: Double,
    val min: P2,
    val max: P2,
    val areas: List<Area>,
    val buildings: List<Building>,
    val trees: List<Tree>,
    val slots: List<Slot>,
    val circulation: List<P2>,
    val arrows: List<Arrow>,
    val door: P2,
    val doorLabel: String,
) {
    val freeSlots: List<Slot> get() = slots.filter { it.free }
    val entrance: P2 get() = circulation.first()

    companion object {
        /** 확장형 주차 칸(2.6 × 5.2 m), 양방향 통로 7 m. */
        const val SLOT_WIDTH = 2.6
        const val SLOT_DEPTH = 5.2
        const val AISLE_WIDTH = 7.0

        val ALL: List<ParkingLot> by lazy { listOf(mart(), park(), downtown()) }

        fun byId(id: String?): ParkingLot = ALL.firstOrNull { it.id == id } ?: ALL.first()

        private fun rect(x0: Double, y0: Double, x1: Double, y1: Double) = listOf(P2(x0, y0), P2(x1, y0), P2(x1, y1), P2(x0, y1))

        /**
         * 한 줄의 칸. pattern 한 글자가 칸 하나:
         * '.' 빈 칸, 'e' 전기차 충전(빈), 'a' 장애인(빈),
         * 소문자 도장 기호는 전면 주차한 차, 대문자는 후진 주차한 차
         * (s 실버, w 화이트, b 블랙, g 그레이, u 블루, r 버건디, n 녹턴 매트, k 블랙 잉크).
         * 'E'·'A' 는 그 칸 종류에 화이트 차가 서 있는 것.
         */
        private fun row(prefix: String, first: P2, alongDeg: Double, outDeg: Double, aisle: Int, pattern: String): List<Slot> {
            val along = P2.dir(alongDeg)
            return pattern.mapIndexed { i, c ->
                val center = first + along * (i * SLOT_WIDTH)
                val kind = when (c) { 'e', 'E' -> SlotKind.EV; 'a', 'A' -> SlotKind.ACCESSIBLE; else -> SlotKind.NORMAL }
                val paint = when (c.lowercaseChar()) {
                    's' -> Paint.AERO_SILVER; 'w' -> Paint.SERENITY_WHITE; 'b' -> Paint.ABYSS_BLACK; 'g' -> Paint.NOCTURNE_GRAY
                    'u' -> Paint.TRANSMISSION_BLUE; 'r' -> Paint.ARTISANAL_BURGUNDY; 'n' -> Paint.NOCTURNE_GRAY_MATTE; 'k' -> Paint.BLACK_INK_BLACK
                    else -> null
                } ?: if (c == 'E' || c == 'A') Paint.SERENITY_WHITE else null
                val reverse = c.isUpperCase()
                val occupant = paint?.let { Parked(it, if (reverse) outDeg else (outDeg + 180.0).mod(360.0)) }
                Slot("$prefix-%02d".format(i + 1), center, outDeg, aisle, kind, occupant)
            }
        }

        /**
         * 대형마트 옥외 주차장. 남쪽 매장 건물(12 m)이 해가 낮을 때 앞쪽 칸 위로 그림자를 드리운다.
         * 통로 두 개(동쪽으로 들어가 서쪽으로 나온다).
         */
        private fun mart(): ParkingLot {
            val x0 = 9.0
            val slots = row("A", P2(x0, 2.6), 90.0, 0.0, 0, "s.wB..g.Ss.e.e") +
                row("B", P2(x0, 14.8), 90.0, 180.0, 0, "Wb.u..sG..w.bs") +
                row("C", P2(x0, 20.0), 90.0, 0.0, 2, ".sW..b.g.Sw..u") +
                row("D", P2(x0, 32.2), 90.0, 180.0, 2, "aA.s.Wr..b.gS.")
            val trees = listOf(
                Tree(P2(5.2, 17.4), 2.3, 7.5, TreeKind.PINE), Tree(P2(48.0, 17.4), 2.3, 7.5, TreeKind.PINE),
            ) + (0..7).map { Tree(P2(4.0 + it * 6.4, 38.6), 2.6, 9.0) }
            return ParkingLot(
                id = "mart", name = "대형마트 옥외 주차장", short = "대형마트", place = "남쪽 매장 건물 · 12 m",
                latitude = 37.548, longitude = 127.224,
                min = P2(-12.0, -30.0), max = P2(62.0, 44.0),
                areas = listOf(
                    Area(AreaKind.STREET, rect(-12.0, -30.0, 62.0, 44.0)),
                    Area(AreaKind.SIDEWALK, rect(-3.0, -13.0, 62.0, -8.0)),
                    Area(AreaKind.ASPHALT, rect(-12.0, -8.0, 62.0, 35.0)),
                    Area(AreaKind.GRASS, rect(-12.0, 35.0, 62.0, 44.0)),
                    Area(AreaKind.GRASS, rect(3.2, 12.2, 7.4, 22.6)),
                    Area(AreaKind.GRASS, rect(46.0, 12.2, 50.0, 22.6)),
                    Area(AreaKind.PLAZA, rect(24.0, -13.0, 34.0, -8.0)),
                    Area(AreaKind.CROSSWALK, rect(26.0, -8.0, 32.0, -0.6)),
                ),
                buildings = listOf(Building("매장", rect(-3.0, -30.0, 62.0, -13.0), 12.0, BuildingTone.WHITE)),
                trees = trees,
                slots = slots,
                circulation = listOf(P2(-7.0, 8.7), P2(55.0, 8.7), P2(55.0, 26.1), P2(-12.0, 26.1)),
                arrows = listOf(Arrow(P2(2.0, 8.7), 90.0), Arrow(P2(55.0, 17.4), 0.0), Arrow(P2(2.0, 26.1), 270.0)),
                door = P2(29.0, -10.5), doorLabel = "매장 입구",
            )
        }

        /**
         * 강변 공원 주차장. 칸 줄 사이 화단과 남쪽 가로수(느티나무)가 칸마다 다른 그늘을 만든다. 북쪽은 강.
         */
        private fun park(): ParkingLot {
            val x0 = 8.0
            val slots = row("A", P2(x0, 2.6), 90.0, 0.0, 0, ".sB.w..gS.b..u.") +
                row("B", P2(x0, 14.8), 90.0, 180.0, 0, "s..W.r.b..sG.w.") +
                row("C", P2(x0, 23.0), 90.0, 0.0, 2, ".Wb..s.U.g..Sw.") +
                row("D", P2(x0, 35.2), 90.0, 180.0, 2, "w.S.bg..Ws.r.ee")
            val strip = (0..6).map { Tree(P2(9.3 + it * 5.85, 18.9), 2.9, 9.5) }
            val south = (0..6).map { Tree(P2(6.0 + it * 6.5, -4.2), 3.6, 12.0) }
            val east = listOf(Tree(P2(62.5, 6.0), 3.2, 11.0, TreeKind.GINKGO), Tree(P2(62.5, 30.0), 3.2, 11.0, TreeKind.GINKGO))
            return ParkingLot(
                id = "park", name = "강변 공원 주차장", short = "강변 공원", place = "느티나무 화단 · 북쪽 강",
                latitude = 37.528, longitude = 126.934,
                min = P2(-12.0, -10.0), max = P2(68.0, 52.0),
                areas = listOf(
                    Area(AreaKind.GRASS, rect(-12.0, -10.0, 68.0, 52.0)),
                    Area(AreaKind.ASPHALT, rect(-12.0, 0.0, 59.0, 38.0)),
                    Area(AreaKind.GRASS, rect(x0 - 1.3, 17.4, x0 + 14 * 2.6 + 1.3, 20.4)),
                    Area(AreaKind.SIDEWALK, rect(-12.0, 40.0, 68.0, 43.0)),
                    Area(AreaKind.WATER, rect(-12.0, 45.5, 68.0, 52.0)),
                ),
                buildings = listOf(
                    Building("관리동", rect(-10.0, -9.0, -1.0, -2.0), 6.0, BuildingTone.WARM),
                ),
                trees = strip + south + east,
                slots = slots,
                circulation = listOf(P2(-7.0, 8.7), P2(55.0, 8.7), P2(55.0, 29.1), P2(-12.0, 29.1)),
                arrows = listOf(Arrow(P2(2.0, 8.7), 90.0), Arrow(P2(55.0, 18.9), 0.0), Arrow(P2(2.0, 29.1), 270.0)),
                door = P2(24.0, 41.5), doorLabel = "강변 산책로",
            )
        }

        /**
         * 도심 빌딩 사이 주차장. 칸이 동·서를 보고, 서쪽 오피스(42 m)는 오후에, 동쪽 오피스(24 m)는 오전에 그늘을 만든다.
         * 남쪽으로 들어가 북쪽에서 돌아 나온다.
         */
        private fun downtown(): ParkingLot {
            val y0 = 6.0
            val slots = row("A", P2(2.6, y0), 0.0, 90.0, 0, "Sa.w.B.gs..Wb..") +
                row("B", P2(14.8, y0), 0.0, 270.0, 0, ".s.Bw..gU.s.Wb.") +
                row("C", P2(20.0, y0), 0.0, 90.0, 2, "b.Ws..g.Sw.r..s") +
                row("D", P2(32.2, y0), 0.0, 270.0, 2, "W.s..bG.ws.e.Ek")
            return ParkingLot(
                id = "downtown", name = "도심 빌딩 사이 주차장", short = "도심 빌딩", place = "서쪽 42 m · 동쪽 24 m 오피스",
                latitude = 37.566, longitude = 126.978,
                min = P2(-22.0, -10.0), max = P2(56.0, 54.0),
                areas = listOf(
                    Area(AreaKind.STREET, rect(-22.0, -10.0, 56.0, 54.0)),
                    Area(AreaKind.SIDEWALK, rect(-6.0, -10.0, 0.0, 54.0)),
                    Area(AreaKind.SIDEWALK, rect(34.8, -10.0, 40.0, 54.0)),
                    Area(AreaKind.ASPHALT, rect(0.0, -2.0, 34.8, 51.0)),
                    Area(AreaKind.PLAZA, rect(-6.0, 20.0, 0.0, 28.0)),
                ),
                buildings = listOf(
                    Building("오피스 A", rect(-22.0, -10.0, -6.0, 54.0), 42.0, BuildingTone.GLASS),
                    Building("오피스 B", rect(40.0, 2.0, 56.0, 44.0), 24.0, BuildingTone.GLASS),
                ),
                trees = (0..4).map { Tree(P2(37.4, 4.0 + it * 11.0), 2.0, 7.0, TreeKind.GINKGO) },
                slots = slots,
                circulation = listOf(P2(8.7, -6.0), P2(8.7, 47.5), P2(26.1, 47.5), P2(26.1, -10.0)),
                arrows = listOf(Arrow(P2(8.7, 0.5), 0.0), Arrow(P2(17.4, 47.5), 90.0), Arrow(P2(26.1, 1.5), 180.0)),
                door = P2(-3.0, 24.0), doorLabel = "오피스 A 로비",
            )
        }
    }
}

/** 각도 차이 (-180, 180]. */
internal fun angleDiff(toDeg: Double, fromDeg: Double): Double {
    val r = (toDeg - fromDeg).mod(360.0)
    return if (r > 180.0) r - 360.0 else r
}

internal fun cosDeg(d: Double) = cos(Math.toRadians(d))
internal fun sinDeg(d: Double) = sin(Math.toRadians(d))
