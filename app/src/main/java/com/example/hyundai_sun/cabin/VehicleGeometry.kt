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
data class SideGlass(val rearX: Double, val frontX: Double, val row: Int)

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
    /** 그랜저 (2026 더 뉴 그랜저): 스마트 비전 루프(앞뒤 6칸 PDLC 유리 지붕), 뒷좌석 양쪽 전동 도어 커튼. 우리 앱 기본 차종. */
    val GRANDEUR = estimate("그랜저", Body.SEDAN, 5035, 1880, 1460, 2895).copy(glassRoof = true)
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
