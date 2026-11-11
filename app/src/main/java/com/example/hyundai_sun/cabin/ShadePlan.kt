package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * 가림막 상태: 올린 뒷좌석 블라인드와 스마트 비전 루프(지붕 6칸 중 불투명으로 만든 칸).
 * 화면 표시와 차량 제어(ShadeController)가 같은 값을 쓴다.
 *
 * 그랜저 기준: 블라인드는 뒷좌석 양쪽 문에만 있고(1열·뒷유리 없음), 비전 루프는 앞뒤 6칸을 칸마다 투명/불투명으로 바꾼다.
 *
 * @property roofOpaque 불투명으로 만든 지붕 칸 번호. 0이 맨 앞, [ROOF_ZONES]-1이 맨 뒤.
 */
data class ShadePlan(val blinds: Set<Window>, val roofOpaque: Set<Int>) {
    val isEmpty get() = blinds.isEmpty() && roofOpaque.isEmpty()

    companion object {
        val NONE = ShadePlan(emptySet(), emptySet())

        /** 스마트 비전 루프 칸 수 (그랜저: 앞뒤 6칸). */
        const val ROOF_ZONES = 6

        /** 블라인드가 있는 창: 뒷좌석 양쪽 문. 운전석·동승석은 시야 때문에 블라인드가 없다(선바이저 안내만). */
        val BLIND_WINDOWS = setOf(Window.LEFT_ROW2, Window.RIGHT_ROW2)

        /** 이보다 낮은 해는 옆창·앞유리로 들어오고 지붕으로는 거의 안 들어와서 지붕은 투명으로 둔다. */
        const val ROOF_MIN_ELEVATION_DEG = 25.0

        /** 머리 크기만큼 앞뒤 여유 (m). 빛이 떨어지는 점 ±이 범위에 걸친 칸을 가린다. */
        private const val HEAD_MARGIN_M = 0.2

        /**
         * 지금 이 순간 가려야 할 것 (흔들림 방지 전의 "원하는" 상태). 실제로 올리고 내리는 시점은 [ShadeScheduler]가 정한다.
         * @param covered 터널·지하차도 안처럼 해가 가려졌는지.
         */
        fun of(
            geometry: VehicleGeometry,
            cabin: CabinSun,
            occupied: Set<Seat>,
            sunElevationDeg: Double,
            covered: Boolean,
        ): ShadePlan {
            if (covered || sunElevationDeg <= 0) return NONE
            val sunnyWindows = cabin.seats
                .filter { (seat, sun) -> seat in occupied && (sun.exposure == SunExposure.DIRECT || sun.exposure == SunExposure.GLARE) }
                .mapNotNull { it.value.window }
                .toSet()
            return ShadePlan(sunnyWindows intersect BLIND_WINDOWS, roofZones(geometry, cabin.relativeBearingDeg, sunElevationDeg, occupied))
        }

        /**
         * 지붕 유리를 지난 햇빛이 앉은 사람 머리에 떨어지는 칸.
         * 머리(눈 위치)에서 해 쪽으로 직선을 그어 지붕 높이에 닿는 앞뒤 위치를 구하고, 그 위치 ±머리 크기에 걸친 칸을 고른다.
         */
        fun roofZones(geometry: VehicleGeometry, relativeBearingDeg: Double, sunElevationDeg: Double, occupied: Set<Seat>): Set<Int> {
            if (sunElevationDeg < ROOF_MIN_ELEVATION_DEG) return emptySet()
            val front = geometry.windshieldTop.x
            val rear = geometry.rearGlassTop.x
            val length = front - rear
            if (length <= 0) return emptySet()
            val forward = cos(Math.toRadians(relativeBearingDeg)) // 해가 앞이면 +, 뒤면 -
            val zones = mutableSetOf<Int>()
            for ((seat, eye) in geometry.eyes) {
                if (seat !in occupied) continue
                val up = geometry.roofZ - eye.z
                val reach = up / tan(Math.toRadians(sunElevationDeg)) // 지붕에 닿을 때까지 수평으로 가는 거리
                val hitX = eye.x + reach * forward
                val a = ((front - (hitX + HEAD_MARGIN_M)) / length * ROOF_ZONES).toInt()
                val b = ((front - (hitX - HEAD_MARGIN_M)) / length * ROOF_ZONES).toInt()
                if (b < 0 || a >= ROOF_ZONES) continue // 지붕 유리 밖 (앞유리나 뒷유리 쪽)
                for (z in max(0, a)..min(ROOF_ZONES - 1, b)) zones += z
            }
            return zones
        }
    }
}
