package com.example.hyundai_sun.ui

import android.graphics.Bitmap
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.model3d.Rig
import com.example.hyundai_sun.model3d.VehicleScene
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * 지도 위 내 차: 우리가 만든 더 뉴 그랜저 모델을 지도 카메라 각도로 미리 그려 둔 그림.
 * 도장색이 바뀔 때만 다시 그린다(GL 문맥 하나, 한 번에 세 장).
 */
object CarSprite {
    enum class Kind(val elevationDeg: Double, val width: Int, val height: Int) {
        /** 주행 전 3D 확대 지도(차 뒤 1500 m, 위 950 m) */
        PLAN(Math.toDegrees(atan(950.0 / 1500.0)), 200, 300),
        /** 주행 중 3D 지도(차 뒤 500 m, 위 420 m) */
        DRIVE(Math.toDegrees(atan(420.0 / 500.0)), 200, 300),
        /** 2D 지도: 바로 위에서, 앞이 화면 위 */
        TOP(90.0, 120, 240),
    }

    /** 그림 한 장에 담긴 반폭·반높이(m). 그림 가운데 = 차 중심 [CENTRE]. */
    const val HALF_EXTENT_M = 2.75
    val CENTRE = Vec3(-0.05, 0.0, 0.62)

    private var key: Pair<Paint, Interior>? = null
    private var pending = false
    private val sprites = HashMap<Kind, Bitmap>()
    private val listeners = LinkedHashSet<() -> Unit>()

    fun get(kind: Kind): Bitmap? = sprites[kind]

    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    /** 메인 스레드에서 부른다. 같은 도장이면 다시 그리지 않는다. */
    fun prepare(paint: Paint, interior: Interior) {
        val next = paint to interior
        if (next == key && (sprites.isNotEmpty() || pending)) return
        key = next
        pending = true
        // 오른쪽 앞 위에서 비추는 해: 지도에서 차가 입체로 읽히게
        val scene = VehicleScene(paint = paint, interior = interior, sunElevationDeg = 52.0, sunRelativeDeg = 35.0, sunVisible = true)
        val shots = Kind.entries.map { GrandeurView.Shot(rig(it), it.width, it.height) }
        GrandeurView.snapshot(scene, shots) { bitmaps ->
            pending = false
            if (key != next || bitmaps.size != shots.size) return@snapshot
            Kind.entries.forEachIndexed { i, k -> sprites.put(k, bitmaps[i])?.recycle() }
            listeners.toList().forEach { it() }
        }
    }

    /** 거의 정사영(먼 망원). 그림 높이가 [HALF_EXTENT_M]×2 m 를 담는다. */
    fun rig(kind: Kind): Rig {
        val distance = 60.0
        val fov = Math.toDegrees(2 * atan(HALF_EXTENT_M / distance))
        val e = Math.toRadians(kind.elevationDeg)
        return if (kind == Kind.TOP) Rig(Vec3(CENTRE.x, 0.0, CENTRE.z + distance), CENTRE, Vec3(1.0, 0.0, 0.0), fov, near = 40.0, far = 90.0)
        else Rig(Vec3(CENTRE.x - distance * cos(e), 0.0, CENTRE.z + distance * sin(e)), CENTRE, Vec3(0.0, 0.0, 1.0), fov, near = 40.0, far = 90.0)
    }

    /** 그림에서 1 m 가 몇 px 인지. */
    fun pixelsPerMeter(kind: Kind): Float = (kind.height / (2 * HALF_EXTENT_M)).toFloat()
}
