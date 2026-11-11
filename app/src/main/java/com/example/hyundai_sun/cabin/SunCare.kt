package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat

/** 선바이저를 어디에 둘지. */
enum class Visor { NONE, FRONT, SIDE }

/** 가리개 권고 한 줄. */
data class SunCareAction(val kind: Kind, val text: String) {
    enum class Kind { ROOF, CURTAIN, VISOR, CLEAR }
}

/**
 * 지금 해 위치에서 더 뉴 그랜저의 가리개(스마트 비전 루프, 2열 도어커튼, 뒷면 커튼, 선바이저)를
 * 어떻게 두면 탑승자에게 직사광이 닿지 않는지.
 */
data class SunCarePlan(
    /** 불투명하게 둘 지붕 구역. 나머지는 투명하게 둬도 탑승자에게 직사광이 닿지 않는다. */
    val roofBlock: Set<RoofZone>,
    /** 닫을 커튼. */
    val curtains: Set<Curtain>,
    val driverVisor: Visor,
    val passengerVisor: Visor,
    val actions: List<SunCareAction>,
) {
    /** 권고대로 했을 때의 가리개 상태: 막아야 하는 구역만 불투명, 나머지 지붕은 투명. */
    val shades: SunShades
        get() = SunShades(clearRoof = RoofZone.entries.toSet() - roofBlock, closedCurtains = curtains)

    val isIdle: Boolean get() = roofBlock.isEmpty() && curtains.isEmpty() && driverVisor == Visor.NONE && passengerVisor == Visor.NONE

    companion object {
        val IDLE = SunCarePlan(emptySet(), emptySet(), Visor.NONE, Visor.NONE, emptyList())
    }
}

object SunCareAdvisor {

    /** 눈 위치 기준으로 몸에 햇빛이 닿는지 볼 점들: 얼굴, 가슴, 무릎. (앞, 아래) 오프셋 m. */
    private val BODY_POINTS = listOf(0.0 to 0.0, 0.0 to -0.30, 0.25 to -0.55)

    /**
     * @param sunVisible 해가 떠 있고 터널·산·건물에 가려지지 않았는지. 아니면 할 일이 없다.
     */
    fun plan(
        geometry: VehicleGeometry,
        sun: SunPosition,
        headingDeg: Double,
        occupied: Set<Seat>,
        sunVisible: Boolean = true,
    ): SunCarePlan {
        if (!sunVisible || !sun.isUp) return SunCarePlan.IDLE
        val relative = CabinSunModel.relativeBearing(sun.azimuthDeg, headingDeg)
        val toSun = CabinSunModel.directionInVehicle(sun.elevationDeg, relative)
        val seats = geometry.seats.filter { it in occupied }

        // 지붕: 탑승자 몸으로 빛이 지나가는 구역만 막는다.
        val roofBlock = buildSet {
            if (geometry.roofGlass != null) {
                for (seat in seats) {
                    val eye = geometry.eyes.getValue(seat)
                    for ((dx, dz) in BODY_POINTS) {
                        CabinSunModel.roofZoneToward(geometry, Vec3(eye.x + dx, eye.y, eye.z + dz), toSun)?.let { add(it) }
                    }
                }
            }
        }

        // 커튼·선바이저: 지붕을 막은 상태에서 남는 햇빛으로 판단한다.
        val base = CabinSunModel.evaluate(geometry, sun, headingDeg, occupied, shades = SunShades(clearRoof = RoofZone.entries.toSet() - roofBlock))
        val curtains = buildSet {
            for (seat in seats) {
                if (seat == Seat.DRIVER || seat == Seat.PASSENGER) continue
                when (base.seats[seat]?.window) {
                    Window.LEFT_ROW2 -> if (geometry.rearDoorCurtains) add(Curtain.REAR_LEFT_DOOR)
                    Window.RIGHT_ROW2 -> if (geometry.rearDoorCurtains) add(Curtain.REAR_RIGHT_DOOR)
                    Window.REAR_GLASS -> if (geometry.rearCurtain) add(Curtain.REAR_GLASS)
                    else -> {}
                }
            }
        }
        fun visor(seat: Seat): Visor {
            if (seat !in seats) return Visor.NONE
            val s = base.seats[seat] ?: return Visor.NONE
            return when {
                s.window == Window.WINDSHIELD && sun.elevationDeg <= VISOR_MAX_ELEVATION_DEG -> Visor.FRONT
                s.window == Window.LEFT_ROW1 && seat == Seat.DRIVER -> Visor.SIDE
                s.window == Window.RIGHT_ROW1 && seat == Seat.PASSENGER -> Visor.SIDE
                else -> Visor.NONE
            }
        }
        val driverVisor = visor(Seat.DRIVER)
        val passengerVisor = visor(Seat.PASSENGER)

        val actions = buildList {
            when (driverVisor) {
                Visor.FRONT -> add(SunCareAction(SunCareAction.Kind.VISOR, "운전석 선바이저 내리기"))
                Visor.SIDE -> add(SunCareAction(SunCareAction.Kind.VISOR, "운전석 선바이저 왼쪽 창으로 돌리기"))
                Visor.NONE -> {}
            }
            when (passengerVisor) {
                Visor.FRONT -> add(SunCareAction(SunCareAction.Kind.VISOR, "동승석 선바이저 내리기"))
                Visor.SIDE -> add(SunCareAction(SunCareAction.Kind.VISOR, "동승석 선바이저 오른쪽 창으로 돌리기"))
                Visor.NONE -> {}
            }
            if (roofBlock.isNotEmpty()) {
                val text = if (roofBlock.size == RoofZone.entries.size) "스마트 비전 루프 전체 불투명"
                else "스마트 비전 루프 ${roofBlock.sortedBy { it.ordinal }.joinToString(" · ") { it.label }} 불투명"
                add(SunCareAction(SunCareAction.Kind.ROOF, text))
            } else if (geometry.roofGlass != null) {
                add(SunCareAction(SunCareAction.Kind.CLEAR, "루프는 투명하게 둬도 직사광이 닿지 않아요"))
            }
            curtains.sortedBy { it.ordinal }.forEach { add(SunCareAction(SunCareAction.Kind.CURTAIN, "${it.label} 올리기")) }
        }
        return SunCarePlan(roofBlock, curtains, driverVisor, passengerVisor, actions)
    }

    /** 선바이저로 가릴 수 있는 해 높이. 이보다 높으면 지붕 앞 끝이 이미 가린다. */
    const val VISOR_MAX_ELEVATION_DEG = 35.0
}
