package com.example.hyundai_sun.ui

import android.graphics.Bitmap
import com.example.hyundai_sun.model3d.Interior
import com.example.hyundai_sun.model3d.Paint
import com.example.hyundai_sun.model3d.VehicleScene

/**
 * 주차장 항공 화면의 차: 우리 그랜저 모델을 바로 위에서 도장색별로 미리 그린 그림(앞이 그림 위쪽).
 * 그림 높이가 [CarSprite.HALF_EXTENT_M]×2 m 를 담고, 가운데가 차 중심이다.
 */
object ParkSprites {
    const val WIDTH = 180
    const val HEIGHT = 360

    private val sprites = HashMap<Paint, Bitmap>()
    private val pending = HashSet<Paint>()
    private val listeners = LinkedHashSet<() -> Unit>()

    fun get(paint: Paint): Bitmap? = sprites[paint]?.takeIf { !it.isRecycled }

    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    /** 1 m 가 그림에서 몇 px 인지. */
    val pixelsPerMeter: Float get() = (HEIGHT / (2 * CarSprite.HALF_EXTENT_M)).toFloat()

    /** 메인 스레드에서 부른다. 아직 없는 도장만 GL 문맥 하나로 한 번에 그린다. */
    fun prepare(paints: Collection<Paint>, interior: Interior) {
        val missing = paints.distinct().filter { it !in sprites && it !in pending }
        if (missing.isEmpty()) return
        pending += missing
        val rig = CarSprite.rig(CarSprite.Kind.TOP)
        // 오른쪽 앞 위에서 비추는 해: 지붕·보닛 곡면이 입체로 읽히게. 세워 둔 차라 비전 루프는 불투명, 바닥 그림자는 지도가 따로 그린다
        // 싼타페 도장은 싼타페 모델로(GL 문맥 하나에 모델 하나라 차종별로 나눠 그린다)
        for ((_, group) in missing.groupBy { it.vehicle }) {
            val shots = group.map {
                GrandeurView.Shot(rig, WIDTH, HEIGHT, VehicleScene(paint = it, interior = Interior.resolve(it, interior), sunElevationDeg = 58.0, sunRelativeDeg = 35.0, sunVisible = true, groundShadow = false,
                    shadeOverride = com.example.hyundai_sun.cabin.SunShades.NONE, autoRoof = false))
            }
            GrandeurView.snapshot(shots.first().scene!!, shots) { bitmaps ->
                pending -= group.toSet()
                if (bitmaps.size != group.size) return@snapshot
                group.forEachIndexed { i, p -> sprites.put(p, bitmaps[i])?.recycle() }
                listeners.toList().forEach { it() }
            }
        }
    }
}
