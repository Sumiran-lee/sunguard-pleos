package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.AmbientCue
import com.example.hyundai_sun.cabin.AmbientZone
import com.example.hyundai_sun.cabin.CabinSun
import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.SunCarePlan
import com.example.hyundai_sun.cabin.SunExposure
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.Visor
import com.example.hyundai_sun.vehicle.Seat

/** LOUNGE: 화면이 실내 거울(뒤를 비춤). WINDSHIELD: 보닛 위에서 앞유리 너머 실내를 본다. */
enum class Camera { EXTERIOR, CABIN, TOP, DRIVER, CHASE, NAVIGATION, LOUNGE, WINDSHIELD, REAR_SEAT }

/**
 * 파트 하나를 어떻게 그릴지. 색은 sRGB 0xRRGGBB.
 * @param cabinLight 0: 바깥 면(해가 바로 비춤), 1: 실내 면(창·루프를 지난 햇빛만), 2: 앞면은 바깥, 뒷면은 실내(차체 껍데기)
 * @param highlight 덧칠할 색(0x00RRGGBB)과 세기. 좌석 노출 표시용. 세기 0이면 없음.
 */
data class PartStyle(
    val visible: Boolean,
    val color: Int,
    val inside: Int,
    val alpha: Float,
    val kind: Kind,
    val cabinLight: Int,
    val highlight: Int = 0,
    val highlightAmount: Float = 0f,
    val reflect: Float = 1f,
)

/** UI 스레드에서 렌더 스레드로 넘기는 불변 장면 상태. */
data class VehicleScene(
    val paint: Paint = Paint.DEFAULT,
    val interior: Interior = Interior.DEFAULT,
    val camera: Camera = Camera.EXTERIOR,
    val orbit: Float = 0f,
    val distanceM: Double = 0.0,
    /** 차 진행 방향 기준 해 방위(도, 시계 방향). */
    val sunRelativeDeg: Double = -45.0,
    val sunElevationDeg: Double = 35.0,
    /** 해가 떠 있고 터널·산·건물에 가려지지 않았는지. */
    val sunVisible: Boolean = true,
    val plan: SunCarePlan = SunCarePlan.IDLE,
    /** 권고한 가리개 상태를 화면에 적용해 미리 보여줄지. 실제 차량 제어가 아니다. */
    val previewProtection: Boolean = false,
    val cabin: CabinSun? = null,
    val occupied: Set<Seat> = setOf(Seat.DRIVER),
    /** 바닥 대신 움직이는 도로를 그린다(차량 시각 모드). */
    val road: Boolean = false,
    val ambient: Int = AMBIENT_SUN,
    val ambientCue: AmbientCue? = null,
    /** 앰비언트 기본 밝기(0..1)를 직접 정한다(촬영용: 터널에서 또렷이 켜지는 연출). null 이면 평소 값. */
    val ambientPower: Float? = null,
    val inTunnel: Boolean = false,
    val tunnelExitDistanceM: Double = 120.0,
    val cameraPitch: Float = 0f,
    val zoom: Float = 1f,
    /** Local cabin inspection only; never a vehicle command. */
    val shadeOverride: SunShades? = null,
    val showRoof: Boolean = false,
    /**
     * 스마트 비전 루프 자동: 햇빛이 실내로 들어오는 구역만 불투명, 나머지는 투명.
     * 터널·밤·해가 가려졌을 때는 전부 투명. 수동 설정(shadeOverride)이 있으면 그쪽 루프 값을 쓴다.
     */
    val autoRoof: Boolean = true,
    /** 바닥 그림자를 그릴지. 주차장 항공 그림처럼 그림자를 따로 그리는 곳에서는 끈다. */
    val groundShadow: Boolean = true,
    /** 촬영용 도심: 도로 양옆 건물과 그 그림자([CityScene]). */
    val city: Boolean = false,
    /** 차가 받는 햇빛(0 = 건물 그림자 속). 도심 장면만 쓴다. */
    val carLight: Float = 1f,
) {
    val cutaway get() = camera == Camera.CABIN || camera == Camera.TOP

    /** 그릴 차: 외장색이 차종을 정한다(싼타페 색이면 싼타페). */
    val vehicle: Vehicle get() = paint.vehicle

    /** 블랙 잉크 트림이면 실내는 블랙 모노톤으로 고정. */
    val trim: Interior get() = Interior.resolve(paint, interior)

    /** 화면에 적용할 가리개 상태. 미리보기가 아니면 기본 상태(루프 불투명, 커튼 열림). */
    val shades: SunShades get() {
        shadeOverride?.let { return it }
        val base = if (previewProtection) plan.shades else SunShades.NONE
        return if (autoRoof) base.copy(clearRoof = autoClearRoof) else base
    }

    /** 자동 루프에서 투명으로 둘 구역. */
    val autoClearRoof: Set<RoofZone> get() =
        if (!sunVisible || inTunnel || sunElevationDeg <= 0.0) RoofZone.entries.toSet() else RoofZone.entries.toSet() - plan.roofBlock
    val driverVisor: Visor get() = if (previewProtection) plan.driverVisor else Visor.NONE
    val passengerVisor: Visor get() = if (previewProtection) plan.passengerVisor else Visor.NONE

    /** 차량 좌표계(x 앞, y 왼쪽, z 위)의 해 방향 단위 벡터. */
    val sunDirection: Vec3 get() = CabinSunModel.directionInVehicle(sunElevationDeg, sunRelativeDeg)

    fun visible(name: String): Boolean = when {
        name.startsWith("curtain:") -> shades.closedCurtains.any { name == "curtain:${it.name}" || name.startsWith("curtain:${it.name}:") }
        name.startsWith("visor:") ->
            (driverVisor != Visor.NONE && name == "visor:DRIVER:${driverVisor.name}") ||
                (passengerVisor != Visor.NONE && name == "visor:PASSENGER:${passengerVisor.name}")
        cutaway && (name.startsWith("roof:") || name == "in:ambient:ROOF") -> showRoof
        cutaway && (name == "body:top" || name == "pillar" || name == "dlo" || name == "rail" || name == "spoiler" || name.startsWith("glass:") || name == "in:roofFrame") -> false
        // 내비 위 작은 차(180x130dp)는 짙은 유리 너머 실내가 거의 안 보인다. 좌석 윤곽만 남기고 실내 꼭짓점(약 1/4)을 아낀다.
        camera == Camera.NAVIGATION && (name.startsWith("in:") || name.startsWith("occupant:") || name == "screen" || name == "cluster") -> false
        // 운전석 시점의 눈은 운전자 머리 안이다: 머리·목은 숨긴다
        camera == Camera.DRIVER && name == "occupant:${Seat.DRIVER.name}:head" -> false
        // 뒷자리 시점의 눈은 뒷좌석 가운데 탑승자 자리다: 그 사람은 통째로 숨긴다
        camera == Camera.REAR_SEAT && name.startsWith("occupant:${Seat.REAR_CENTER.name}") -> false
        // 싼타페는 패스트백 뒷유리가 없어 그랜저 뒷유리 커튼을 쓰지 않는다
        vehicle == Vehicle.SANTA_FE && name == "curtain:REAR_GLASS" -> false
        // 탑승자 실루엣: 탑승한 좌석만
        name.startsWith("occupant:") -> occupied.any { name == "occupant:${it.name}" || name == "occupant:${it.name}:head" }
        else -> true
    }

    fun style(part: Part): PartStyle {
        val name = part.name
        val m = part.material
        val t = trim
        var kind = m.kind
        var color = m.color
        var inside = m.inside
        var alpha = m.alpha
        var cabinLight = 0
        var highlight = 0
        var highlightAmount = 0f
        var reflect = 1f
        when {
            m.kind == Kind.PAINT -> {
                color = paint.rgb
                inside = if (name == "body:top") t.headliner else t.lower
                cabinLight = 2
            }
            name == "trim" -> { inside = t.lower; cabinLight = 2 }
            name == "pillar" -> { inside = t.headliner; cabinLight = 2 }
            name.startsWith("roof:") -> {
                val zone = RoofZone.entries.firstOrNull { name == "roof:${it.name}" }
                val clear = zone != null && zone in shades.clearRoof
                inside = if (clear) 0xB6CAD4 else t.headliner
                cabinLight = 2
                alpha = if (cutaway) { if (clear) 0.10f else 0.34f } else if (clear) 0.16f else 0.97f
            }
            name.startsWith("glass:") -> when (camera) {
                Camera.DRIVER, Camera.LOUNGE, Camera.REAR_SEAT -> { alpha = 0.05f; reflect = 0.25f }
                // 앞유리 시점: 실내가 들여다보이게 옅게, 하늘 반사는 조금 남긴다
                Camera.WINDSHIELD -> { alpha = 0.08f; reflect = 0.35f }
                else -> {}
            }
            paint.blackInk && (name == "chrome" || name == "dlo" || name == "lattice" || name == "emblem" || name == "garnish" || name.endsWith(":rim")) -> color = 0x2A2C30
            name.startsWith("seat:") || name == "in:armrest" -> { color = t.seat; cabinLight = 1 }
            name == "in:upper" || name == "in:wheel" -> { color = t.upper; cabinLight = 1 }
            name == "in:lower" -> { color = t.lower; cabinLight = 1 }
            name == "in:trunk" -> { color = t.carpet; cabinLight = 1 }
            name == "in:garnish" -> {
                color = t.garnish
                kind = if (t.garnishKind == Garnish.WOOD) Kind.WOOD else Kind.SATIN
                cabinLight = 1
            }
            name == "in:floor" -> { color = t.carpet; cabinLight = 1 }
            name.startsWith("in:ambient:") -> {
                color = ambientColor(AmbientZone.valueOf(name.substringAfterLast(':')))
                cabinLight = 1
            }
            name.startsWith("visor:") -> { color = t.headliner; cabinLight = 1 }
            name.startsWith("in:") || name.startsWith("curtain:") -> cabinLight = 1
        }
        if (name.startsWith("occupant:")) {
            // 테슬라 화면처럼 깨끗한 흰 실루엣: 햇빛 색에 물들지 않게 흰색을 섞는다
            highlight = 0xFFFFFF
            highlightAmount = 0.45f
        }
        if (camera == Camera.TOP && name.startsWith("seat:")) {
            val seat = Seat.entries.firstOrNull { name == "seat:${it.name}" }
            if (seat != null) {
                highlightAmount = 0.62f
                highlight = if (seat !in occupied) 0xE4E5E4 else when (cabin?.seats?.get(seat)?.exposure) {
                    SunExposure.GLARE -> 0xEC9A5C
                    SunExposure.DIRECT -> 0xEBC173
                    else -> 0xA9C3B8
                }
            }
        }
        return PartStyle(visible(name), color, inside, alpha, kind, cabinLight, highlight, highlightAmount, reflect)
    }

    fun ambientLevel(zone: AmbientZone): Float =
        ((ambientPower ?: if (inTunnel) 0.06f else 0.18f) + (ambientCue?.let { it.weight(zone) * it.strength * 0.94f } ?: 0f)).coerceIn(0f, 1f)

    fun ambientColor(zone: AmbientZone): Int {
        val amount = ambientCue?.let { it.weight(zone) * it.strength } ?: 0f
        val warning = 0xFEA912
        fun channel(shift: Int): Int {
            val a = ambient shr shift and 255; val b = warning shr shift and 255
            return (a + (b - a) * amount).toInt().coerceIn(0, 255)
        }
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    companion object {
        /** 지붕 구역이 투명한지 셰이더에 넘길 순서. */
        val ROOF_ORDER = RoofZone.entries
        val CURTAIN_ORDER = Curtain.entries
    }
}
