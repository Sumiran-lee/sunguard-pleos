package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3


/**
 * 디 올 뉴 싼타페 3D 모델(촬영용). 외관은 [SantaFeExterior], 바퀴는 그랜저 휠을 21인치(지름 0.763 m)로 키워 옮기고,
 * 실내는 그랜저 실내를 [INTERIOR_DZ] 만큼 올려 쓴다(SUV 라 앉는 높이가 높다). 색은 싼타페 그레이 투톤([Interior.SANTA_FE_GRAY]).
 */
object SantaFeModel {
    /** 실내(좌석·눈 높이)를 그랜저보다 올리는 높이(m). 카메라도 같이 올린다. */
    const val INTERIOR_DZ = 0.15

    private const val WHEEL_K = SantaFeBody.AXLE_Z / GrandeurWheels.RADIUS

    private val modelLazy = lazy { bundled?.invoke() ?: build() }
    val model: Model3D by modelLazy
    val isReady: Boolean get() = modelLazy.isInitialized()
    @Volatile private var bundled: (() -> Model3D?)? = null
    fun useBundled(loader: () -> Model3D?) { if (!modelLazy.isInitialized()) bundled = loader }
    @Volatile private var preparing = false
    @Synchronized fun prepareAsync() {
        if (preparing) return
        preparing = true
        Thread({ model }, "SantaFe-model").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** 그랜저 바퀴 자리 → 싼타페 바퀴 자리(같은 x, 더 넓고 높게, 크게). */
    private fun wheelCentre(p: Vec3): Pair<Vec3, Vec3> {
        val axleX = if (p.x > 0) GrandeurModel.NOSE_X - GrandeurBody.FRONT_AXLE else GrandeurModel.NOSE_X - GrandeurBody.REAR_AXLE
        val side = if (p.y > 0) 1.0 else -1.0
        val from = Vec3(axleX, side * GrandeurBody.TRACK_Y, GrandeurBody.AXLE_Z)
        val to = Vec3(SantaFeBody.NOSE_X - (if (p.x > 0) SantaFeBody.FRONT_AXLE else SantaFeBody.REAR_AXLE), side * SantaFeBody.TRACK_Y, SantaFeBody.AXLE_Z)
        return from to to
    }

    private fun moveWheel(p: Vec3): Vec3 {
        val (from, to) = wheelCentre(p)
        return to + (p - from) * WHEEL_K
    }

    internal fun build(): Model3D {
        val b = MeshBuilder()
        SantaFeExterior.build(b)
        b.warp = ::moveWheel
        val wheels = GrandeurWheels.build(b, straight = true).mapValues { (_, c) -> wheelCentre(c).second }
        // 실내를 올리고, 트렁크(뒷좌석 뒤)는 싼타페 테일게이트 안으로 조금 당긴다(그랜저 트렁크 끝이 뒤 얼굴 밖으로 나오지 않게)
        b.warp = { p -> Vec3(if (p.x < -1.9) -1.9 + (p.x + 1.9) * 0.86 else p.x, p.y, p.z + INTERIOR_DZ) }
        GrandeurModel.buildInterior(b, santaFe = true)
        b.warp = null
        val built = b.build(wheels)
        // 싼타페 21인치 휠: 절삭 가공 면은 밝은 금속, 홈은 짙게(실차 캘리그래피 휠처럼 대비가 크다)
        val model = Model3D(built.parts.map { p ->
            when {
                p.name.startsWith("wheel:") && p.name.endsWith(":rim") -> Part(p.name, Material(Kind.METAL, 0xC9CCD0), p.vertices)
                p.name.startsWith("wheel:") && p.name.endsWith(":dark") -> Part(p.name, Material(Kind.GLOSS, 0x0E0F11), p.vertices)
                else -> p
            }
        }, built.wheels)
        Occlusion.bake(model)
        return model
    }

}
