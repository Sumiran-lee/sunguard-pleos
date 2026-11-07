package com.example.hyundai_sun.vehicle

/** 좌석. 한국 차량 기준 운전석은 1열 왼쪽. 차종마다 실제로 있는 좌석은 VehicleGeometry.eyes가 정한다. */
enum class Seat(val label: String) {
    DRIVER("운전자"),
    PASSENGER("동승자"),
    REAR_LEFT("2열 좌"),
    REAR_CENTER("2열 중앙"),
    REAR_RIGHT("2열 우"),
    THIRD_LEFT("3열 좌"),
    THIRD_CENTER("3열 중앙"),
    THIRD_RIGHT("3열 우"),
}

enum class Gear(val symbol: String) {
    PARK("P"), REVERSE("R"), NEUTRAL("N"), DRIVE("D"), UNKNOWN("-"),
}

/** 앱이 쓰는 차량 값 전체. 출처(실차 API / 에뮬레이터 중계 / 가상)와 무관하게 같은 형태. */
data class VehicleState(
    val occupied: Map<Seat, Boolean> = emptyMap(),
    val belted: Map<Seat, Boolean> = emptyMap(),
    /** 실내 현재 온도(℃). */
    val cabinTemperature: Float? = null,
    /** 설정 온도(℃). 공조가 운전석·조수석 영역으로 나뉘어 DRIVER, PASSENGER만 쓴다. */
    val setTemperature: Map<Seat, Float> = emptyMap(),
    val gear: Gear = Gear.UNKNOWN,
    /** 차대번호. 차종을 알아내는 데 쓴다 (Vehicle SDK는 차종 이름을 주지 않는다). */
    val vin: String? = null,
    /** AAOS PERF_VEHICLE_SPEED, m/s. 크루즈 목표 속도와 구분한다. */
    val speedMps: Float? = null,
    /** 수신 기기 자신의 elapsedRealtime. 다른 기기의 시계를 직접 비교하지 않는다. */
    val speedReceivedAtMs: Long = 0L,
) {
    fun isOccupied(seat: Seat) = occupied[seat] == true

    /** 에뮬레이터 → 태블릿 중계용 "키=값" 목록. */
    fun encode(): Map<String, String> = buildMap {
        occupied.forEach { (seat, v) -> put("$OCCUPIED.${seat.name}", v.toString()) }
        belted.forEach { (seat, v) -> put("$BELTED.${seat.name}", v.toString()) }
        cabinTemperature?.let { put(CABIN_TEMPERATURE, it.toString()) }
        setTemperature.forEach { (seat, v) -> put("$SET_TEMPERATURE.${seat.name}", v.toString()) }
        put(GEAR, gear.name)
        vin?.let { put(VIN, it) }
        if (speedReceivedAtMs > 0) put(SPEED_SAMPLE, "${speedMps ?: "unavailable"},$speedReceivedAtMs")
    }

    /** 중계로 받은 한 항목을 반영한 새 상태. 모르는 키나 잘못된 값은 무시한다. */
    fun with(key: String, value: String): VehicleState {
        val name = key.substringBefore('.')
        val seat = Seat.entries.firstOrNull { it.name == key.substringAfter('.', "") }
        return when {
            name == OCCUPIED && seat != null -> value.toBooleanStrictOrNull()?.let { copy(occupied = occupied + (seat to it)) }
            name == BELTED && seat != null -> value.toBooleanStrictOrNull()?.let { copy(belted = belted + (seat to it)) }
            name == SET_TEMPERATURE && seat != null -> value.toFloatOrNull()?.let { copy(setTemperature = setTemperature + (seat to it)) }
            key == CABIN_TEMPERATURE -> value.toFloatOrNull()?.let { copy(cabinTemperature = it) }
            key == GEAR -> Gear.entries.firstOrNull { it.name == value }?.let { copy(gear = it) }
            key == VIN -> copy(vin = value)
            key == SPEED_SAMPLE -> copy(
                speedMps = value.substringBefore(',').toFloatOrNull()?.takeIf { it.isFinite() },
                speedReceivedAtMs = android.os.SystemClock.elapsedRealtime(),
            )
            else -> null
        } ?: this
    }

    companion object {
        private const val OCCUPIED = "occupied"
        private const val BELTED = "belted"
        private const val SET_TEMPERATURE = "setTemperature"
        private const val CABIN_TEMPERATURE = "cabinTemperature"
        private const val GEAR = "gear"
        private const val VIN = "vin"
        private const val SPEED_SAMPLE = "speedSample"

        /** 태블릿 단독 실행 시 시작 값. 화면에서 좌석을 눌러 바꾼다. */
        val SIMULATED_DEFAULT = VehicleState(
            occupied = Seat.entries.associateWith { it == Seat.DRIVER || it == Seat.PASSENGER || it == Seat.REAR_LEFT },
            belted = mapOf(Seat.DRIVER to true, Seat.PASSENGER to true, Seat.REAR_LEFT to true),
            cabinTemperature = 24.0f,
            setTemperature = mapOf(Seat.DRIVER to 22.0f, Seat.PASSENGER to 22.0f),
            gear = Gear.PARK,
        )
    }
}
