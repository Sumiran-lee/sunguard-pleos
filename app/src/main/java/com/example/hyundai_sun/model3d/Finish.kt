package com.example.hyundai_sun.model3d

/** 도장 종류. 메탈릭·펄은 알갱이(플레이크) 반짝임, 매트는 거친 반사. */
enum class Coat { METALLIC, PEARL, MATTE }

/**
 * 그랜저 외장색(현대자동차 공식 사이트·가격표 기준 10색 + 캘리그래피 블랙 잉크 2종).
 * 색 값은 공식 360° 사진의 문짝 면에서 뽑아 조명 영향을 덜어낸 근사값이다. 공식 도료 값이 아니다.
 *
 * @param blackInk 캘리그래피 블랙 잉크: 크롬·휠을 검게, 실내는 블랙 모노톤만.
 */
enum class Paint(val code: String, val label: String, val rgb: Int, val coat: Coat, val blackInk: Boolean = false, val vehicle: Vehicle = Vehicle.GRANDEUR) {
    AERO_SILVER("T4A", "에어로 실버 메탈릭", 0x9C9EA1, Coat.METALLIC),
    SERENITY_WHITE("W6H", "세레니티 화이트 펄", 0xE4E2DE, Coat.PEARL),
    ABYSS_BLACK("A2B", "어비스 블랙 펄", 0x111214, Coat.PEARL),
    NOCTURNE_GRAY("T2G", "녹턴 그레이 메탈릭", 0x2C2E31, Coat.METALLIC),
    TRANSMISSION_BLUE("NY9", "트랜스미션 블루 펄", 0x3A4252, Coat.PEARL),
    BIOPHILIC_BLUE("XB9", "바이오필릭 블루 펄", 0x10152A, Coat.PEARL),
    ARTISANAL_BURGUNDY("WBP", "아티스널 버건디 펄", 0x37181A, Coat.PEARL),
    TRANSMISSION_BLUE_MATTE("M7D", "트랜스미션 블루 매트", 0x394050, Coat.MATTE),
    NOCTURNE_GRAY_MATTE("T9M", "녹턴 그레이 매트", 0x2E2F31, Coat.MATTE),
    ARTISANAL_BURGUNDY_MATTE("WBM", "아티스널 버건디 매트", 0x341A1C, Coat.MATTE),
    BLACK_INK_BLACK("A2B-K", "어비스 블랙 펄 · 블랙 잉크", 0x111214, Coat.PEARL, blackInk = true),
    BLACK_INK_WHITE("W6H-K", "세레니티 화이트 펄 · 블랙 잉크", 0xE4E2DE, Coat.PEARL, blackInk = true),
    // ---- 디 올 뉴 싼타페 외장색(공개 판매 정보의 색 이름 8가지). 색 값은 사진을 보고 잡은 근사값이고 코드는 앱 안에서만 쓴다.
    SANTA_FE_CREAMY_WHITE("SF-WHT", "크리미 화이트 펄", 0xE6E4DE, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_CREAMY_WHITE_MATTE("SF-WHM", "크리미 화이트 매트", 0xDCDAD3, Coat.MATTE, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_ABYSS_BLACK("SF-BLK", "어비스 블랙 펄", 0x121315, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_ECOTRONIC_GRAY("SF-GRY", "에코트로닉 그레이 펄", 0x575B5F, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_PEBBLE_BLUE("SF-BLU", "페블 블루 펄", 0x5C6C80, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_CYBER_SAGE("SF-SAG", "사이버 세이지 펄", 0x8A9384, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_OKADO_GREEN("SF-GRN", "오카도 그린 펄", 0x3C4639, Coat.PEARL, vehicle = Vehicle.SANTA_FE),
    SANTA_FE_EARTHY_BRASS("SF-BRS", "얼씨 브래스 메탈릭 매트", 0x77705B, Coat.MATTE, vehicle = Vehicle.SANTA_FE);

    val matte: Boolean get() = coat == Coat.MATTE

    companion object {
        /** 기본 외장: 에어로 실버 메탈릭. */
        val DEFAULT = AERO_SILVER
        fun byCode(code: String?): Paint = entries.firstOrNull { it.code == code } ?: DEFAULT

        /** 그랜저 공식 외장색(10 + 블랙 잉크 2). */
        val GRANDEUR: List<Paint> get() = entries.filter { it.vehicle == Vehicle.GRANDEUR }

        /** 차종별 외장색 목록. */
        fun lineup(vehicle: Vehicle): List<Paint> = entries.filter { it.vehicle == vehicle }

        /** 차종을 바꿀 때의 기본 색: 그랜저는 에어로 실버, 싼타페는 크리미 화이트 펄. */
        fun defaultFor(vehicle: Vehicle): Paint = if (vehicle == Vehicle.SANTA_FE) SANTA_FE_CREAMY_WHITE else DEFAULT
    }
}

/** 실내 가니시: 우드(결 있는 무광 클리어) 또는 금속(헤어라인 알루미늄). */
enum class Garnish { WOOD, METAL }

/**
 * 그랜저 내장색(공식 가격표의 6종). 색 값은 공식 실내 사진과 일반적인 현대차 내장 톤으로 잡은 근사값이다.
 *
 * @param seat 시트 가죽
 * @param upper 대시보드 윗면, 도어 윗부분, 스티어링 휠
 * @param lower 대시보드 아래, 도어 아래, 콘솔 옆
 * @param garnish 가로로 이어지는 가니시 띠
 * @param headliner 천장과 필러 안쪽
 */
enum class Interior(
    val label: String,
    val seat: Int,
    val upper: Int,
    val lower: Int,
    val garnish: Int,
    val garnishKind: Garnish,
    val headliner: Int,
    val carpet: Int,
) {
    BLACK_LIGHT_GRAY("블랙 / 라이트 그레이 투톤", 0xCBC8C2, 0x1E1E20, 0xC6C3BD, 0x9A9DA0, Garnish.METAL, 0xD8D5CF, 0x2B2B2D),
    BROWN_LIGHT_GRAY("브라운 / 라이트 그레이 투톤", 0xCBC8C2, 0x4A3226, 0xC6C3BD, 0x6E5441, Garnish.WOOD, 0xD8D5CF, 0x3A2C24),
    INDIGO_BROWN("인디고 / 브라운 투톤", 0x76513A, 0x262D3F, 0x704C37, 0x5C5148, Garnish.WOOD, 0xCFCBC4, 0x22262F),
    BURGUNDY("버건디 원톤", 0x6B2F2B, 0x55282A, 0x642D2A, 0x55463F, Garnish.WOOD, 0x633331, 0x3E2020),
    BROWN("브라운 원톤", 0x7E553B, 0x553828, 0x734D37, 0x7A5B42, Garnish.WOOD, 0xCFC6BA, 0x3A2A22),
    BLACK("블랙 모노톤", 0x2A2A2C, 0x1B1B1D, 0x242426, 0x6A6D70, Garnish.METAL, 0x2D2D2F, 0x1C1C1E),
    /** 싼타페(촬영용) 그레이 투톤: 밝은 그레이지 시트·대시, 짙은 회색 윗선, 은회색 가로 가니시. 실내 사진 근사값. 그랜저 목록 밖. */
    SANTA_FE_GRAY("그레이 투톤", 0xD8D4CD, 0x5B5C5F, 0xCDC9C2, 0xB7B4AE, Garnish.METAL, 0xDCD9D3, 0x3A3A3C),
    /** 싼타페 피칸 브라운 투톤: 브라운 시트·아래, 검은 윗선, 우드 가니시. 근사값. */
    SANTA_FE_PECAN("피칸 브라운 투톤", 0x7B5439, 0x232325, 0x6F4B34, 0x6E5441, Garnish.WOOD, 0xCFC8BE, 0x2A2522);

    companion object {
        /** 기본 실내: 화이트 톤에 가장 가까운 실제 사양인 블랙 / 라이트 그레이 투톤. */
        val DEFAULT = BLACK_LIGHT_GRAY

        /** 예전 저장값("LIGHT" 등)은 기본값으로 읽는다. */
        fun byName(name: String?): Interior = entries.firstOrNull { it.name == name } ?: DEFAULT

        /** 블랙 잉크 트림은 블랙 모노톤만 고를 수 있다. */
        fun allowed(paint: Paint): List<Interior> = when {
            // 싼타페: 그레이 투톤(촬영 차) · 피칸 브라운 투톤 · 블랙
            paint.vehicle == Vehicle.SANTA_FE -> listOf(SANTA_FE_GRAY, SANTA_FE_PECAN, BLACK)
            paint.blackInk -> listOf(BLACK)
            else -> entries.filter { it != SANTA_FE_GRAY && it != SANTA_FE_PECAN }
        }

        fun resolve(paint: Paint, wanted: Interior): Interior = if (wanted in allowed(paint)) wanted else allowed(paint).first()
    }
}

/** 앰비언트 무드 램프 색(공식 10색 중 기본 화이트). */
const val AMBIENT_WHITE = 0xE5F2FA
/** 앰비언트 색(고정): 해가 오는 것을 알리는 따뜻한 햇빛색. 사용자가 고르지 않는다. */
const val AMBIENT_SUN = 0xFFB454
