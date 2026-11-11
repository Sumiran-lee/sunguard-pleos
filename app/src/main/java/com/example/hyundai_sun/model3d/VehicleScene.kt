package com.example.hyundai_sun.model3d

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

enum class Camera { EXTERIOR, CABIN, TOP, DRIVER, CHASE, NAVIGATION }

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
    val ambient: Int = AMBIENT_WHITE,
) {
    val cutaway get() = camera == Camera.CABIN || camera == Camera.TOP

    /** 블랙 잉크 트림이면 실내는 블랙 모노톤으로 고정. */
    val trim: Interior get() = Interior.resolve(paint, interior)

    /** 화면에 적용할 가리개 상태. 미리보기가 아니면 기본 상태(루프 불투명, 커튼 열림). */
    val shades: SunShades get() = if (previewProtection) plan.shades else SunShades.NONE
    val driverVisor: Visor get() = if (previewProtection) plan.driverVisor else Visor.NONE
    val passengerVisor: Visor get() = if (previewProtection) plan.passengerVisor else Visor.NONE

    /** 차량 좌표계(x 앞, y 왼쪽, z 위)의 해 방향 단위 벡터. */
    val sunDirection: Vec3 get() = CabinSunModel.directionInVehicle(sunElevationDeg, sunRelativeDeg)

    fun visible(name: String): Boolean = when {
        name.startsWith("curtain:") -> previewProtection && plan.curtains.any { name == "curtain:${it.name}" }
        name.startsWith("visor:") ->
            (driverVisor != Visor.NONE && name == "visor:DRIVER:${driverVisor.name}") ||
                (passengerVisor != Visor.NONE && name == "visor:PASSENGER:${passengerVisor.name}")
        cutaway && (name == "body:top" || name == "pillar" || name == "dlo" || name.startsWith("roof:") || name.startsWith("glass:")) -> false
        // 내비 위 작은 차(180x130dp)는 짙은 유리 너머 실내가 거의 안 보인다. 좌석 윤곽만 남기고 실내 꼭짓점(약 1/4)을 아낀다.
        camera == Camera.NAVIGATION && (name.startsWith("in:") || name == "screen" || name == "cluster") -> false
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
                inside = t.headliner
                val zone = RoofZone.entries.firstOrNull { name == "roof:${it.name}" }
                alpha = if (zone != null && zone in shades.clearRoof) 0.22f else 0.95f
            }
            name.startsWith("glass:") -> if (camera == Camera.DRIVER) { alpha = 0.05f; reflect = 0.25f }
            paint.blackInk && (name == "chrome" || name == "dlo" || name == "lattice" || name == "emblem" || name == "garnish" || name.endsWith(":rim")) -> color = 0x2A2C30
            name.startsWith("seat:") || name == "in:armrest" -> { color = t.seat; cabinLight = 1 }
            name == "in:upper" || name == "in:wheel" -> { color = t.upper; cabinLight = 1 }
            name == "in:lower" -> { color = t.lower; cabinLight = 1 }
            name == "in:garnish" -> {
                color = t.garnish
                kind = if (t.garnishKind == Garnish.WOOD) Kind.WOOD else Kind.SATIN
                cabinLight = 1
            }
            name == "in:floor" -> { color = t.carpet; cabinLight = 1 }
            name == "in:ambient" -> color = ambient
            name.startsWith("visor:") -> { color = t.headliner; cabinLight = 1 }
            name.startsWith("in:") || name.startsWith("curtain:") -> cabinLight = 1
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

    companion object {
        /** 지붕 구역이 투명한지 셰이더에 넘길 순서. */
        val ROOF_ORDER = RoofZone.entries
        val CURTAIN_ORDER = Curtain.entries
    }
}
