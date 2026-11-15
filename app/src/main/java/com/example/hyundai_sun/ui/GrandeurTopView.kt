package com.example.hyundai_sun.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import com.example.hyundai_sun.cabin.CabinSun
import com.example.hyundai_sun.model3d.*
import com.example.hyundai_sun.vehicle.Seat

class GrandeurTopView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    val renderer = GrandeurView(context)
    private var scene = VehicleScene(camera = Camera.TOP)
    init {
        renderer.backdrop = 0 // 카드 배경이 비치게
        addView(renderer, LayoutParams(-1, -1))
    }
    /** 주행 중 차광 일정(ShadeScheduler → ShadePlan). 시각 모드에서 수동으로 고른 값이 없으면 이 상태를 그린다. */
    private var driving: com.example.hyundai_sun.cabin.SunShades? = null

    fun bindScene(value: VehicleScene) {
        scene = value.copy(camera = Camera.TOP, road = false, orbit = 0f, cameraPitch = 0f, zoom = 1f, shadeOverride = value.shadeOverride ?: driving)
        renderer.bind(scene)
    }
    fun appearance(paint: Paint, interior: Interior) { scene = scene.copy(paint = paint, interior = interior) }
    fun bind(seats: Set<Seat>, cabin: CabinSun, occupied: Set<Seat>, sunVisible: Boolean, sunElevationDeg: Double = scene.sunElevationDeg,
             shade: com.example.hyundai_sun.cabin.ShadePlan? = null) {
        if (shade != null) {
            val previous = driving
            driving = toShades(shade)
            if (scene.shadeOverride == null || scene.shadeOverride == previous) scene = scene.copy(shadeOverride = driving)
        }
        scene = scene.copy(camera = Camera.TOP, orbit = 0f, cameraPitch = 0f, zoom = 1f, cabin = cabin, occupied = occupied, sunVisible = sunVisible, sunRelativeDeg = cabin.relativeBearingDeg, sunElevationDeg = sunElevationDeg)
        renderer.bind(scene)
        contentDescription = seats.joinToString(", ") { "${it.label}: ${if(it in occupied) cabin.seats[it]?.exposure else "빈 좌석"}" }
    }

    companion object {
        /** ShadePlan(루프 0..5 불투명 칸, 뒷좌석 문 블라인드) → 3D 장면의 SunShades. */
        fun toShades(p: com.example.hyundai_sun.cabin.ShadePlan): com.example.hyundai_sun.cabin.SunShades {
            val roof = com.example.hyundai_sun.cabin.RoofZone.entries
            val curtains = p.blinds.mapNotNull {
                when (it) {
                    com.example.hyundai_sun.cabin.Window.LEFT_ROW2 -> com.example.hyundai_sun.cabin.Curtain.REAR_LEFT_DOOR
                    com.example.hyundai_sun.cabin.Window.RIGHT_ROW2 -> com.example.hyundai_sun.cabin.Curtain.REAR_RIGHT_DOOR
                    else -> null
                }
            }.toSet()
            return com.example.hyundai_sun.cabin.SunShades(clearRoof = roof.filter { it.row !in p.roofOpaque }.toSet(), closedCurtains = curtains)
        }
    }
}
