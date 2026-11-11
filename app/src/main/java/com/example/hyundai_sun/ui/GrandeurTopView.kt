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
    fun bindScene(value: VehicleScene) {
        scene = value.copy(camera = Camera.TOP, road = false)
        renderer.bind(scene)
    }
    fun appearance(paint: Paint, interior: Interior) { scene = scene.copy(paint = paint, interior = interior) }
    fun bind(seats: Set<Seat>, cabin: CabinSun, occupied: Set<Seat>, sunVisible: Boolean, sunElevationDeg: Double = scene.sunElevationDeg) {
        scene = scene.copy(cabin = cabin, occupied = occupied, sunVisible = sunVisible, sunRelativeDeg = cabin.relativeBearingDeg, sunElevationDeg = sunElevationDeg)
        renderer.bind(scene)
        contentDescription = seats.joinToString(", ") { "${it.label}: ${if(it in occupied) cabin.seats[it]?.exposure else "빈 좌석"}" }
    }
}
