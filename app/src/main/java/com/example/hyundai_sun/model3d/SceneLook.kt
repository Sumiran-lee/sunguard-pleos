package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.AmbientZone
import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.cabin.Visor
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * 장면 하나를 셰이더 입력 값으로 바꾼다. GL 렌더러와 JVM 미리보기(테스트)가 같은 값을 쓰도록 순수 코틀린으로 둔다.
 * @param backdrop 배경 0xAARRGGBB. 알파 0이면 투명(바닥 없음).
 */
class SceneLook(val scene: VehicleScene, backdrop: Int) {

    /** 파트 하나의 셰이더 재질 값. 색은 선형 RGB. */
    class Mat(
        val color: FloatArray,
        val inside: FloatArray,
        val insideKind: Float,
        val kind: Float,
        val coat: Float,
        val highlight: FloatArray,
        val emit: Float,
        val texture: Float,
        val quilt: Float,
    )

    val transparent: Boolean = (backdrop ushr 24) == 0
    val backdropRgb: FloatArray = srgb(backdrop)
    /** 톤매핑을 거치면 정확히 배경색이 되는 바닥 선형 값. */
    val floorLinear: FloatArray = FloatArray(3) { inverseTonemap(backdropRgb[it].toDouble()).toFloat() }

    val sunIntensity: Float = if (scene.sunVisible && !scene.inTunnel && scene.sunElevationDeg > 0) 1f else 0f

    /** 탑뷰(좌석 도식)는 바닥 그림자를 그리지 않는다. 긴 그림자가 카드 밖으로 뻗어 도식을 어지럽힌다. */
    val groundShadow: Boolean = scene.groundShadow && sunIntensity > 0f && scene.camera != Camera.TOP

    /** 투명 배경이면 그림자가 이 반지름(m) 밖에서 사라진다. 0이면 흐리지 않는다. */
    val shadowFade: Float = if (transparent) 2.9f else 0f

    /** 조명용 해 방향. 해가 없으면 위쪽 기본 방향(세기 0). */
    val sun: FloatArray = direction(if (scene.sunElevationDeg > 0) scene.sunElevationDeg else 50.0, scene.sunRelativeDeg)

    /** 그림자 방향. 낮은 해도 실제 고도를 쓴다. 수치적으로 지평선에 붙는 경우만 0.2도로 제한한다. */
    val shadowDirection: FloatArray = direction(max(scene.sunElevationDeg, 0.2), scene.sunRelativeDeg)

    /** 도심(촬영용)은 그림자를 짙게: 건물 그림자가 또렷해야 한다. */
    val shadowOpacity: Float = if (scene.city) 0.52f else if (scene.road) 0.30f else 0.14f

    /**
     * 해 색: 해가 낮을수록 붉다(아침·석양). 20° 위는 흰 햇빛 그대로. 셰이더 uSunTint(해 빛, 하늘 원반, 건물 그늘색에 곱한다).
     */
    val sunTint: FloatArray = run {
        val e = scene.sunElevationDeg
        val k = (((e - 2.0) / 22.0).coerceIn(0.0, 1.0)).let { it * it * (3 - 2 * it) }.toFloat()
        floatArrayOf(1f, 0.60f + 0.40f * k, 0.34f + 0.66f * k)
    }
    val carLit: Float = scene.carLight.coerceIn(0f, 1f)
    val cabinLift: Float = scene.vehicle.cabinLift.toFloat()
    val cabinDim: Float = if (scene.inTunnel) 1f else if (!scene.sunVisible) 0.35f else 0f
    /**
     * 앰비언트 띠가 실내에 번지는 빛(rgb, 세기). 촬영용 연출(ambientPower)에서는 띠 자체가 꺼짐 → 켜짐으로 보이도록
     * 번지는 빛은 줄이고(실내 전체가 물들지 않게) 띠의 밝기([material] 의 emit)만 크게 한다.
     */
    fun ambient(zone: AmbientZone): FloatArray = linear(scene.ambientColor(zone)).let {
        val level = scene.ambientLevel(zone)
        floatArrayOf(it[0], it[1], it[2], if (scene.ambientPower != null) level * 0.10f else level)
    }

    private val clear = scene.shades.clearRoof
    /** 루프 1~3줄, 4~6줄의 투명(1)/불투명(0). 셰이더 uRoofA/uRoofB. */
    val roofFront = floatArrayOf(roof(RoofZone.ROW_1), roof(RoofZone.ROW_2), roof(RoofZone.ROW_3))
    val roofRear = floatArrayOf(roof(RoofZone.ROW_4), roof(RoofZone.ROW_5), roof(RoofZone.ROW_6))
    val curtains = floatArrayOf(
        closed(Curtain.REAR_LEFT_DOOR), closed(Curtain.REAR_RIGHT_DOOR), closed(Curtain.REAR_GLASS),
    )
    val visors = floatArrayOf(
        if (scene.driverVisor == Visor.FRONT) 1f else 0f,
        if (scene.driverVisor == Visor.SIDE) 1f else 0f,
        if (scene.passengerVisor == Visor.FRONT) 1f else 0f,
        if (scene.passengerVisor == Visor.SIDE) 1f else 0f,
    )

    private fun roof(zone: RoofZone) = if (zone in clear) 1f else 0f
    private fun closed(curtain: Curtain) = if (curtain in scene.shades.closedCurtains) 1f else 0f

    /** 바닥 그림자를 드리우는 파트: 바깥에서 보이는 불투명 파트만(실내는 차체 그림자 안에 들어간다). */
    fun castsShadow(p: Part): Boolean {
        val n = p.name
        if (!scene.visible(n)) return false
        if (n.startsWith("in:") || n.startsWith("seat:") || n == "screen" || n == "cluster" ||
            n.startsWith("curtain:") || n.startsWith("visor:") || n.startsWith("glass:") || n.startsWith("roof:")) return false
        return p.material.alpha >= 0.99f
    }

    fun material(p: Part, st: PartStyle, hasScreen: Boolean, hasCluster: Boolean = false): Mat {
        val n = p.name
        val emit = when {
            n == "lamp:drl" -> 1f
            n == "lamp:rear" -> 0.35f
            n.startsWith("in:ambient:") -> scene.ambientLevel(AmbientZone.valueOf(n.substringAfterLast(':'))).let { (if (scene.ambientPower != null) 0.60f + 1.40f * it else 0.80f + 1.60f * it) * (it / 0.05f).coerceIn(0f, 1f) } // 꺼져 있으면 띠도 빛나지 않는다
            else -> 0f
        }
        val insideKind = when {
            n.startsWith("roof:") -> {
                val zone = RoofZone.entries.first { n == "roof:${it.name}" }
                if (zone in scene.shades.clearRoof) Kind.GLASS.ordinal else Kind.FABRIC.ordinal
            }
            n == "body:top" || n == "pillar" -> Kind.FABRIC.ordinal
            st.cabinLight == 2 -> Kind.LEATHER.ordinal
            else -> st.kind.ordinal
        }
        val quilt = when {
            n.startsWith("curtain:") && st.kind == Kind.FABRIC -> 3f
            n == "seat:REAR_CENTER" -> 2f
            n.startsWith("seat:") -> 1f
            else -> 0f
        }
        return Mat(
            color = linear(st.color),
            inside = linear(st.inside),
            insideKind = insideKind.toFloat(),
            kind = st.kind.ordinal.toFloat(),
            coat = scene.paint.coat.ordinal.toFloat(),
            highlight = linear(st.highlight),
            emit = emit,
            texture = if ((n == "screen" && hasScreen) || (n == "cluster" && hasCluster)) 1f else 0f,
            quilt = quilt,
        )
    }

    companion object {
        fun direction(elevationDeg: Double, relativeDeg: Double): FloatArray {
            val el = Math.toRadians(elevationDeg)
            val r = Math.toRadians(relativeDeg)
            return floatArrayOf((cos(el) * cos(r)).toFloat(), (-cos(el) * sin(r)).toFloat(), sin(el).toFloat())
        }

        fun srgb(argb: Int) = floatArrayOf((argb shr 16 and 255) / 255f, (argb shr 8 and 255) / 255f, (argb and 255) / 255f)

        fun linear(rgb: Int) = FloatArray(3) { k ->
            val c = (rgb shr (16 - 8 * k) and 255) / 255.0
            c.pow(2.2).toFloat()
        }

        /** 셰이더 tonemap 과 같은 식. */
        fun tonemap(x: Double): Double {
            val v = x * 0.62
            val m = (v * (2.51 * v + 0.03)) / (v * (2.43 * v + 0.59) + 0.14)
            return m.coerceIn(0.0, 1.0).pow(1 / 2.2)
        }

        fun inverseTonemap(target: Double): Double {
            val t = target.coerceIn(0.0, 0.995)
            var lo = 0.0
            var hi = 60.0
            repeat(60) {
                val mid = (lo + hi) / 2
                if (tonemap(mid) < t) lo = mid else hi = mid
            }
            return (lo + hi) / 2
        }

        fun centroid(part: Part): Vec3 {
            val a = part.vertices
            var x = 0.0
            var y = 0.0
            var z = 0.0
            for (i in 0 until part.vertexCount) {
                val o = i * Part.STRIDE
                x += a[o]; y += a[o + 1]; z += a[o + 2]
            }
            val k = max(1, part.vertexCount).toDouble()
            return Vec3(x / k, y / k, z / k)
        }

        /** 바퀴 파트면 이동 거리만큼 굴린 변환, 아니면 null. */
        fun wheelTransform(model: Model3D, part: Part, distanceM: Double): FloatArray? {
            if (!part.name.startsWith("wheel:")) return null
            val centre = model.wheels[part.name.substringBeforeLast(':')] ?: return null
            val turns = distanceM / centre.z.coerceAtLeast(0.2) // 축 높이 = 바퀴 반지름
            return Mat4.rotateYAbout(centre, turns % (2 * Math.PI))
        }
    }
}
