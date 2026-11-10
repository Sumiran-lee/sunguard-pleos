package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.vehicle.Seat

/** 차량 좌표계의 점. x 앞(+), y 왼쪽(+), z 위(+), 단위 m. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
}

/** 차량 옆에서 본 단면의 점. x 앞(+), z 위(+), 단위 m. */
data class SidePoint(val x: Double, val z: Double)

/**
 * 옆창 한 장의 앞뒤 범위. 창 사이 빈 곳은 필러(기둥)라 빛이 막힌다.
 * 맨 앞 창의 앞쪽 끝은 앞유리 경사(A필러)가 정하므로 frontX를 넉넉히 둔다.
 */
data class SideGlass(
    val rearX: Double,
    val frontX: Double,
    val row: Int,
    /** 문이 아니라 차체에 붙은 고정 유리(쿼터·오페라 글라스). 도어커튼이 가리지 못한다. */
    val quarter: Boolean = false,
)

/** 스마트 비전 루프의 한 구역. 앞에서 뒤로 3줄, 좌우 2칸. */
enum class RoofZone(val row: Int, val left: Boolean, val label: String) {
    FRONT_LEFT(0, true, "앞 왼쪽"),
    FRONT_RIGHT(0, false, "앞 오른쪽"),
    MID_LEFT(1, true, "가운데 왼쪽"),
    MID_RIGHT(1, false, "가운데 오른쪽"),
    REAR_LEFT(2, true, "뒤 왼쪽"),
    REAR_RIGHT(2, false, "뒤 오른쪽"),
}

/**
 * 구역별로 투명/불투명을 바꿀 수 있는 지붕 유리.
 * 구역 배치(3줄 x 2칸)는 공개 자료에 "6개 구역"이라고만 나와 있어 가정한 값이다.
 */
data class RoofGlass(val frontX: Double, val rearX: Double, val halfWidth: Double) {
    /** 지붕면의 (x, y)가 속한 구역. 유리 밖(지붕 테두리)이면 null. */
    fun zoneAt(x: Double, y: Double): RoofZone? {
        if (x > frontX || x < rearX || kotlin.math.abs(y) > halfWidth) return null
        val row = (((frontX - x) / (frontX - rearX)) * ROWS).toInt().coerceIn(0, ROWS - 1)
        return RoofZone.entries.first { it.row == row && it.left == (y >= 0) }
    }

    /** 구역의 앞뒤 범위 (rearX, frontX). */
    fun rowRange(row: Int): Pair<Double, Double> {
        val step = (frontX - rearX) / ROWS
        return (frontX - step * (row + 1)) to (frontX - step * row)
    }

    companion object {
        const val ROWS = 3
    }
}

/** 전동 커튼. */
enum class Curtain(val label: String) {
    REAR_LEFT_DOOR("2열 왼쪽 도어커튼"),
    REAR_RIGHT_DOOR("2열 오른쪽 도어커튼"),
    REAR_GLASS("뒷면 커튼"),
}

/**
 * 햇빛 가리개 상태. 기본값은 지붕 전체 불투명, 커튼 모두 열림.
 * (스마트 비전 루프는 시동을 끄면 불투명으로 돌아간다.)
 */
data class SunShades(
    /** 투명하게 둔 지붕 구역. */
    val clearRoof: Set<RoofZone> = emptySet(),
    /** 닫은(올린) 커튼. */
    val closedCurtains: Set<Curtain> = emptySet(),
) {
    companion object {
        val NONE = SunShades()
        val ROOF_CLEAR = SunShades(clearRoof = RoofZone.entries.toSet())
    }
}

/**
 * 햇빛 판정에 필요한 실내 형상.
 * 좌표 원점: x=0은 1열 탑승자 눈 위치, y=0은 차량 중심선, z=0은 지면.
 *
 * 실내를 "옆창 두 면 + 지붕 + 앞유리 + 뒷유리"로 둘러싸인 볼록한 상자로 보고,
 * 눈에서 태양 쪽으로 쏜 직선이 어느 면을 지나 나가는지로 직사광/그늘을 판정한다.
 */
data class VehicleGeometry(
    val name: String,
    /** 공식 제원(m). 화면의 차 크기와 바닥 그림자 길이에 쓴다. */
    val overallHeight: Double,
    val overallLength: Double,
    val overallWidth: Double,
    /** 1열 눈 위치에서 앞범퍼까지 거리. */
    val frontBumperX: Double,
    /** 좌석별 눈 위치. 이 차에 있는 좌석만 들어 있다. */
    val eyes: Map<Seat, Vec3>,
    /** 중심선에서 옆유리까지 거리. */
    val glassHalfWidth: Double,
    /** 옆창 아래 끝(도어 벨트라인) 높이. */
    val beltlineZ: Double,
    /** 지붕 안쪽(유리 위 끝) 높이. */
    val roofZ: Double,
    /** 앞유리 아래 끝(카울)과 위 끝(헤더). */
    val windshieldBottom: SidePoint,
    val windshieldTop: SidePoint,
    /** 뒷유리 위 끝과 아래 끝. */
    val rearGlassTop: SidePoint,
    val rearGlassBottom: SidePoint,
    /** A필러: 앞유리 좌우 가장자리 폭, 옆창 앞쪽 가장자리 폭. */
    val aPillarWidthOnWindshield: Double,
    val aPillarWidthOnSide: Double,
    /** 옆창들 (앞에서부터). */
    val sideGlass: List<SideGlass>,
    /** 뒷유리 좌우 가장자리 필러 폭. */
    val rearPillarWidthOnRearGlass: Double,
    /** 파노라마 글라스 지붕 여부. true면 지붕으로도 햇빛이 들어온다. */
    val glassRoof: Boolean = false,
    /** 전기차면 고속도로 통행료 감면 대상. */
    val electric: Boolean = false,
    /** 구역별 투명도 조절 지붕 유리(스마트 비전 루프). 없으면 null. */
    val roofGlass: RoofGlass? = null,
    /** 2열 전동식 도어커튼, 뒷면 전동식 커튼 유무. */
    val rearDoorCurtains: Boolean = false,
    val rearCurtain: Boolean = false,
) {
    val seats: List<Seat> get() = Seat.entries.filter { it in eyes }

    /** 같은 줄 판정 기준: 눈 위치 x 차이가 이보다 작으면 같은 열. */
    fun sameRow(a: Seat, b: Seat) = kotlin.math.abs(eyes.getValue(a).x - eyes.getValue(b).x) < SAME_ROW_M

    val firstRowX: Double get() = eyes.values.maxOf { it.x }
    val lastRowX: Double get() = eyes.values.minOf { it.x }

    companion object {
        const val SAME_ROW_M = 0.3
    }
}

object VehicleGeometries {
    /**
     * 현대 아이오닉 5 (2열 5인승, 준중형 CUV).
     * 공식 제원: 전장 4,635 / 전폭 1,890 / 전고 1,605 / 축거 3,000 mm.
     * 실내 치수(눈 위치, 유리 경계)는 공개 자료가 없어 제원과 일반적인 SUV 실내 비율로 추정한 값이다.
     */
    val IONIQ_5 = VehicleGeometry(
        name = "아이오닉 5",
        electric = true,
        overallHeight = 1.605,
        overallLength = 4.635,
        overallWidth = 1.890,
        frontBumperX = 1.95,
        eyes = mapOf(
            Seat.DRIVER to Vec3(0.0, 0.37, 1.30),
            Seat.PASSENGER to Vec3(0.0, -0.37, 1.30),
            Seat.REAR_LEFT to Vec3(-0.95, 0.40, 1.29),
            Seat.REAR_CENTER to Vec3(-0.95, 0.0, 1.27),
            Seat.REAR_RIGHT to Vec3(-0.95, -0.40, 1.29),
        ),
        glassHalfWidth = 0.74,
        beltlineZ = 1.03,
        roofZ = 1.48,
        windshieldBottom = SidePoint(1.20, 1.00),
        windshieldTop = SidePoint(0.50, 1.48),
        rearGlassTop = SidePoint(-1.55, 1.45),
        rearGlassBottom = SidePoint(-1.85, 1.05),
        aPillarWidthOnWindshield = 0.08,
        aPillarWidthOnSide = 0.10,
        sideGlass = listOf(
            SideGlass(rearX = -0.41, frontX = 9.0, row = 1), // 앞문 유리 (B필러 -0.41 ~ -0.55)
            SideGlass(rearX = -1.30, frontX = -0.55, row = 2), // 뒷문 유리, 뒤는 C필러
        ),
        rearPillarWidthOnRearGlass = 0.12,
    )

    /**
     * 기아 카니발 (3열 7인승, 대형 MPV). 2열 독립 시트 2석, 3열 3석.
     * 공식 제원: 전장 5,155 / 전폭 1,995 / 전고 1,775 / 축거 3,090 mm.
     * 실내 치수는 아이오닉 5와 같은 방식으로 추정했다. 전고가 높고 앞유리가 커서 앞유리 위 끝 각도가 더 크다.
     */
    val CARNIVAL = VehicleGeometry(
        name = "카니발",
        overallHeight = 1.775,
        overallLength = 5.155,
        overallWidth = 1.995,
        frontBumperX = 2.25,
        eyes = mapOf(
            Seat.DRIVER to Vec3(0.0, 0.40, 1.43),
            Seat.PASSENGER to Vec3(0.0, -0.40, 1.43),
            Seat.REAR_LEFT to Vec3(-0.95, 0.42, 1.44),
            Seat.REAR_RIGHT to Vec3(-0.95, -0.42, 1.44),
            Seat.THIRD_LEFT to Vec3(-1.90, 0.45, 1.45),
            Seat.THIRD_CENTER to Vec3(-1.90, 0.0, 1.43),
            Seat.THIRD_RIGHT to Vec3(-1.90, -0.45, 1.45),
        ),
        glassHalfWidth = 0.80,
        beltlineZ = 1.10,
        roofZ = 1.66,
        windshieldBottom = SidePoint(1.35, 1.08),
        windshieldTop = SidePoint(0.55, 1.66),
        rearGlassTop = SidePoint(-2.55, 1.62),
        rearGlassBottom = SidePoint(-2.85, 1.12),
        aPillarWidthOnWindshield = 0.09,
        aPillarWidthOnSide = 0.10,
        sideGlass = listOf(
            SideGlass(rearX = -0.43, frontX = 9.0, row = 1), // 앞문 유리
            SideGlass(rearX = -1.30, frontX = -0.57, row = 2), // 슬라이딩 도어 유리
            SideGlass(rearX = -2.35, frontX = -1.42, row = 3), // 3열 쿼터 유리, 뒤는 D필러
        ),
        rearPillarWidthOnRearGlass = 0.12,
    )


    // ---------------------------------------------------------------- 추정으로 만든 차종

    /** 차체 형태. 실내 비율(눈 높이, 벨트라인, 앞유리 경사 등)을 정한다. */
    enum class Body(val label: String) { SEDAN("세단"), SUV("SUV"), MPV("MPV") }

    /**
     * 공식 제원(전장·전폭·전고·축거, mm)과 좌석 배치만으로 실내 형상을 추정한다.
     * 비율은 위의 아이오닉 5(SUV)·카니발(MPV)과 일반적인 세단 실내 비율에서 가져왔다.
     * 실제 창 경계와는 수 cm 차이가 날 수 있다.
     *
     * @param second 2열 좌석 (2인이면 [Seat.REAR_LEFT], [Seat.REAR_RIGHT])
     * @param third 3열 좌석. 없으면 비운다.
     */
    private fun estimate(
        name: String,
        body: Body,
        lengthMm: Int,
        widthMm: Int,
        heightMm: Int,
        wheelbaseMm: Int,
        second: List<Seat> = listOf(Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT),
        third: List<Seat> = emptyList(),
        electric: Boolean = false,
    ): VehicleGeometry {
        val l = lengthMm / 1000.0
        val w = widthMm / 1000.0
        val h = heightMm / 1000.0
        val wb = wheelbaseMm / 1000.0
        val eyeZ = h - when (body) { Body.SEDAN -> 0.31; Body.SUV -> 0.305; Body.MPV -> 0.345 }
        val roofZ = h - 0.12
        val beltZ = h * when (body) { Body.SEDAN -> 0.67; Body.SUV -> 0.64; Body.MPV -> 0.62 }
        // 1열 눈에서 앞범퍼까지: 앞 오버행 + 앞바퀴에서 눈까지 (세단은 보닛이 길다)
        val frontBumper = (l - wb) * 0.48 + wb * if (body == Body.SEDAN) 0.40 else 0.38
        val row2X = -(0.30 * wb + 0.05)
        val row3X = row2X - 0.95
        val frontY = w * 0.196
        val rearY = w * 0.21
        val row2Z = eyeZ + when (body) { Body.SEDAN -> -0.02; Body.SUV -> -0.01; Body.MPV -> 0.01 }
        val eyes = buildMap {
            put(Seat.DRIVER, Vec3(0.0, frontY, eyeZ))
            put(Seat.PASSENGER, Vec3(0.0, -frontY, eyeZ))
            second.forEach { put(it, Vec3(row2X, sideY(it, rearY), row2Z - if (isCenter(it)) 0.02 else 0.0)) }
            third.forEach { put(it, Vec3(row3X, sideY(it, rearY + 0.03), row2Z + 0.01 - if (isCenter(it)) 0.02 else 0.0)) }
        }
        val lastX = if (third.isEmpty()) row2X else row3X
        val rearTop = SidePoint(lastX - when (body) { Body.SEDAN -> 0.45; Body.SUV -> 0.60; Body.MPV -> 0.65 }, roofZ - 0.03)
        val rearBottom = SidePoint(rearTop.x - if (body == Body.SEDAN) 0.55 else 0.30, beltZ + if (body == Body.SEDAN) 0.0 else 0.02)
        val glass = buildList {
            add(SideGlass(rearX = -0.42, frontX = 9.0, row = 1))
            add(SideGlass(rearX = row2X - if (body == Body.SEDAN) 0.25 else 0.35, frontX = -0.56, row = 2))
            if (third.isNotEmpty()) add(SideGlass(rearX = row3X - 0.45, frontX = row2X - 0.47, row = 3))
        }
        return VehicleGeometry(
            name = name,
            electric = electric,
            overallHeight = h,
            overallLength = l,
            overallWidth = w,
            frontBumperX = frontBumper,
            eyes = eyes,
            glassHalfWidth = w / 2 - 0.205,
            beltlineZ = beltZ,
            roofZ = roofZ,
            windshieldBottom = SidePoint(frontBumper * if (body == Body.SEDAN) 0.62 else 0.61, beltZ - 0.03),
            windshieldTop = SidePoint(when (body) { Body.SEDAN -> 0.35; Body.SUV -> 0.50; Body.MPV -> 0.55 }, roofZ),
            rearGlassTop = rearTop,
            rearGlassBottom = rearBottom,
            aPillarWidthOnWindshield = 0.08,
            aPillarWidthOnSide = 0.10,
            sideGlass = glass,
            rearPillarWidthOnRearGlass = 0.12,
        )
    }

    private fun isCenter(seat: Seat) = seat == Seat.REAR_CENTER || seat == Seat.THIRD_CENTER
    private fun sideY(seat: Seat, y: Double) = when (seat) {
        Seat.REAR_LEFT, Seat.THIRD_LEFT -> y
        Seat.REAR_RIGHT, Seat.THIRD_RIGHT -> -y
        else -> 0.0
    }

    private val TWO_SEATS = listOf(Seat.REAR_LEFT, Seat.REAR_RIGHT)
    private val THREE_SEATS_3RD = listOf(Seat.THIRD_LEFT, Seat.THIRD_CENTER, Seat.THIRD_RIGHT)
    private val TWO_SEATS_3RD = listOf(Seat.THIRD_LEFT, Seat.THIRD_RIGHT)

    // 공식 제원 (국내 판매 2025~26년형 기준, mm)
    val AVANTE = estimate("아반떼", Body.SEDAN, 4710, 1825, 1420, 2720)
    val SONATA = estimate("쏘나타", Body.SEDAN, 4910, 1860, 1445, 2840)

    /**
     * 현대 더 뉴 그랜저 (GN11, 27FL). 이 앱의 기준 차량.
     * 제원: 전장 5,035 / 전폭 1,880 / 전고 1,460 / 축거 2,895 mm.
     * 창 경계는 공식 360도 외관 사진의 측면 프레임에서 잰 값이다
     * (앞범퍼 기준: 카울 1.40m, 앞유리 위 끝 2.18m, B필러 2.70~2.81m, 뒷문 유리 끝 3.55m,
     *  오페라 글라스 끝 4.17m, 뒷유리 3.75~4.55m). 눈 위치는 일반적인 대형 세단 비율로 잡았다.
     * 스마트 비전 루프(6구역), 2열 전동식 도어커튼, 뒷면 전동식 커튼이 있다.
     */
    val GRANDEUR = VehicleGeometry(
        name = "더 뉴 그랜저",
        overallHeight = 1.460,
        overallLength = 5.035,
        overallWidth = 1.880,
        frontBumperX = 2.45,
        eyes = mapOf(
            Seat.DRIVER to Vec3(0.0, 0.37, 1.15),
            Seat.PASSENGER to Vec3(0.0, -0.37, 1.15),
            Seat.REAR_LEFT to Vec3(-0.93, 0.39, 1.13),
            Seat.REAR_CENTER to Vec3(-0.93, 0.0, 1.11),
            Seat.REAR_RIGHT to Vec3(-0.93, -0.39, 1.13),
        ),
        glassHalfWidth = 0.735,
        beltlineZ = 1.04,
        roofZ = 1.37,
        windshieldBottom = SidePoint(1.05, 1.03),
        windshieldTop = SidePoint(0.27, 1.37),
        rearGlassTop = SidePoint(-1.30, 1.35),
        rearGlassBottom = SidePoint(-2.10, 1.08),
        aPillarWidthOnWindshield = 0.08,
        aPillarWidthOnSide = 0.10,
        sideGlass = listOf(
            SideGlass(rearX = -0.25, frontX = 9.0, row = 1), // 앞문 유리 (B필러 -0.25 ~ -0.36)
            SideGlass(rearX = -1.10, frontX = -0.36, row = 2), // 뒷문 유리
            SideGlass(rearX = -1.72, frontX = -1.14, row = 2, quarter = true), // 오페라 글라스
        ),
        rearPillarWidthOnRearGlass = 0.12,
        roofGlass = RoofGlass(frontX = 0.12, rearX = -1.14, halfWidth = 0.50),
        rearDoorCurtains = true,
        rearCurtain = true,
    )

    /** 사용자 차량. 이 앱은 더 뉴 그랜저 전용으로 동작한다. */
    val DEFAULT: VehicleGeometry get() = GRANDEUR
    val TUCSON = estimate("투싼", Body.SUV, 4630, 1865, 1665, 2755)
    val SANTA_FE = estimate("싼타페", Body.SUV, 4830, 1900, 1720, 2815)
    val PALISADE = estimate("팰리세이드", Body.SUV, 5060, 1980, 1805, 2970, second = TWO_SEATS, third = THREE_SEATS_3RD)
    val SPORTAGE = estimate("스포티지", Body.SUV, 4660, 1865, 1660, 2755)
    val SORENTO = estimate("쏘렌토", Body.SUV, 4815, 1900, 1700, 2815)
    val EV6 = estimate("EV6", Body.SUV, 4695, 1890, 1550, 2900, electric = true)
    val EV9 = estimate("EV9", Body.SUV, 5010, 1980, 1755, 3100, third = TWO_SEATS_3RD, electric = true)

    /** 화면 목록 순서: 현대 → 기아, 작은 차 → 큰 차. */
    val ALL = listOf(AVANTE, SONATA, GRANDEUR, IONIQ_5, TUCSON, SANTA_FE, PALISADE, SPORTAGE, SORENTO, EV6, EV9, CARNIVAL)

    /** 차대번호 해석 결과(영문 모델명)를 우리 차종으로. 수출명이 다른 차는 같이 적는다. */
    private val ENGLISH = mapOf(
        AVANTE to listOf("elantra", "avante"),
        SONATA to listOf("sonata"),
        GRANDEUR to listOf("grandeur", "azera"),
        IONIQ_5 to listOf("ioniq 5", "ioniq5"),
        TUCSON to listOf("tucson"),
        SANTA_FE to listOf("santa fe", "santafe"),
        PALISADE to listOf("palisade"),
        SPORTAGE to listOf("sportage"),
        SORENTO to listOf("sorento"),
        EV6 to listOf("ev6"),
        EV9 to listOf("ev9"),
        CARNIVAL to listOf("carnival", "sedona"),
    )

    fun byModelName(model: String): VehicleGeometry? {
        val m = model.lowercase()
        return ENGLISH.entries.firstOrNull { (_, names) -> names.any { it in m } }?.key
    }

    fun byName(name: String): VehicleGeometry? = ALL.firstOrNull { it.name == name }
}
