package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** 열 우선(column-major) 4x4 행렬. android.opengl.Matrix 와 같은 배치라 GL에 그대로 넘긴다. */
object Mat4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (c in 0..3) for (r in 0..3) {
            var s = 0f
            for (k in 0..3) s += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = s
        }
        return out
    }

    fun lookAt(eye: Vec3, target: Vec3, up: Vec3): FloatArray {
        val f = (target - eye).normalized()
        val s = f.cross(up).normalized()
        val u = s.cross(f)
        val m = identity()
        m[0] = s.x.toFloat(); m[4] = s.y.toFloat(); m[8] = s.z.toFloat()
        m[1] = u.x.toFloat(); m[5] = u.y.toFloat(); m[9] = u.z.toFloat()
        m[2] = -f.x.toFloat(); m[6] = -f.y.toFloat(); m[10] = -f.z.toFloat()
        m[12] = -(s dot eye).toFloat()
        m[13] = -(u dot eye).toFloat()
        m[14] = (f dot eye).toFloat()
        return m
    }

    fun perspective(fovYDeg: Double, aspect: Double, near: Double, far: Double): FloatArray {
        val f = 1.0 / tan(Math.toRadians(fovYDeg) / 2)
        val m = FloatArray(16)
        m[0] = (f / aspect).toFloat()
        m[5] = f.toFloat()
        m[10] = ((far + near) / (near - far)).toFloat()
        m[11] = -1f
        m[14] = (2 * far * near / (near - far)).toFloat()
        return m
    }

    /** 점 c를 지나는 y축 둘레로 angle(라디안) 회전. 차가 +x로 굴러갈 때 바퀴 윗부분이 앞으로 가는 방향이 +. */
    fun rotateYAbout(c: Vec3, angle: Double): FloatArray {
        val m = identity()
        val co = cos(angle).toFloat()
        val si = sin(angle).toFloat()
        // x' = x cos + z sin, z' = -x sin + z cos
        m[0] = co; m[8] = si
        m[2] = -si; m[10] = co
        val cx = c.x.toFloat()
        val cz = c.z.toFloat()
        m[12] = cx - (co * cx + si * cz)
        m[14] = cz - (-si * cx + co * cz)
        return m
    }

    /** 행렬 m으로 점 p를 옮기고 동차 좌표 w로 나누기 전 값을 돌려준다. */
    fun transform(m: FloatArray, x: Double, y: Double, z: Double): DoubleArray = DoubleArray(4) { r ->
        m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r]
    }
}

/** 화면 하나를 찍는 카메라. */
/** @param mirror 좌우를 뒤집어 거울처럼 보여준다(실내 거울 시점). 컬링을 쓰지 않아 감기 방향은 상관없다. */
data class Rig(val eye: Vec3, val target: Vec3, val up: Vec3, val fovDeg: Double, val near: Double = 0.035, val far: Double = 280.0, val mirror: Boolean = false) {
    fun view(): FloatArray = Mat4.lookAt(eye, target, up)
    fun projection(aspect: Double): FloatArray = Mat4.perspective(fovDeg, aspect, near, far).also { if (mirror) it[0] = -it[0] }
    fun viewProjection(aspect: Double): FloatArray = Mat4.multiply(projection(aspect), view())
}

/** 3D 화면 위를 덮는 UI 영역(픽셀). 차는 이 여백을 뺀 빈 곳에 맞춰 그린다. */
data class Inset(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    companion object { val NONE = Inset() }
}

object CameraRig {

    /** 카메라별로 이 화면비보다 좁으면 물러서서 차 전체가 들어오게 한다. 운전석은 시점이 고정이라 없음. */
    private val FIT = mapOf(
        Camera.EXTERIOR to 1.75, Camera.CABIN to 1.8, Camera.CHASE to 1.45, Camera.NAVIGATION to 1.45,
        // 탑뷰: 차 폭 2.3 m 가 길이 5.2 m 화면 높이에 들어가는 비율
        Camera.TOP to 0.44,
    )

    /** NDC [-1,1] 을 여백을 뺀 영역으로 옮기는 클립 공간 행렬(열 우선). */
    fun frame(l: Double, t: Double, r: Double, b: Double): FloatArray = Mat4.identity().also {
        it[0] = (1 - l - r).toFloat(); it[5] = (1 - t - b).toFloat(); it[12] = (l - r).toFloat(); it[13] = (b - t).toFloat()
    }

    /** 렌더러·오버레이·미리보기가 같이 쓰는 최종 행렬. 리그는 빈 영역의 화면비로 고른다. */
    fun viewProjection(scene: VehicleScene, width: Int, height: Int, inset: Inset = Inset.NONE): Pair<Rig, FloatArray> {
        val w = width.coerceAtLeast(1).toDouble()
        val h = height.coerceAtLeast(1).toDouble()
        val l = (inset.left / w).coerceIn(0.0, 0.6)
        val t = (inset.top / h).coerceIn(0.0, 0.6)
        val r = (inset.right / w).coerceIn(0.0, 0.6)
        val b = (inset.bottom / h).coerceIn(0.0, 0.6)
        val free = (w / h) * (1 - l - r) / (1 - t - b)
        val rig = rig(scene, free)
        return rig to Mat4.multiply(frame(l, t, r, b), rig.viewProjection(free))
    }

    fun rig(scene: VehicleScene, aspect: Double): Rig {
        var target = Vec3(-0.05, 0.0, 0.62)
        var up = Vec3(0.0, 0.0, 1.0)
        var fov = 32.0
        var eye: Vec3 = when (scene.camera) {
            Camera.EXTERIOR -> {
                // 차 사진처럼 망원으로 멀리서: 원근 왜곡(긴 보닛)을 줄인다.
                fov = 25.0
                orbit(34.0 + scene.orbit, 8.4, 1.95, target)
            }
            Camera.CHASE -> {
                // 차 뒤 위에서. 위아래로 끌면 바닥 가까이(낮은 각도)부터 위에서 내려다보는 각도까지 돈다.
                target = Vec3(0.9, 0.0, 0.70)
                val az = Math.toRadians(158.0 + scene.orbit)
                val el = Math.toRadians((CHASE_ELEVATION + scene.cameraPitch).coerceIn(1.5, 78.0))
                val p = target + Vec3(CHASE_RADIUS * cos(el) * cos(az), CHASE_RADIUS * cos(el) * sin(az), CHASE_RADIUS * sin(el))
                Vec3(p.x, p.y, p.z.coerceAtLeast(0.22))
            }
            Camera.CABIN -> {
                fov = 27.0
                target = Vec3(-0.15, 0.0, 0.55)
                val base = Vec3(-3.9, 5.3, 7.4) - target
                val radius = base.length()
                val az = atan2(base.y, base.x) + Math.toRadians(scene.orbit.toDouble())
                val el = (atan2(base.z, sqrt(base.x * base.x + base.y * base.y)) + Math.toRadians(scene.cameraPitch.toDouble())).coerceIn(Math.toRadians(12.0), Math.toRadians(82.0))
                target + Vec3(radius * cos(el) * cos(az), radius * cos(el) * sin(az), radius * sin(el))
            }
            Camera.TOP -> {
                up = Vec3(1.0, 0.0, 0.0)
                fov = 36.0
                target = Vec3(-0.10, 0.0, 0.6)
                Vec3(-0.10, 0.0, 8.6)
            }
            Camera.NAVIGATION -> {
                target = Vec3(0.2, 0.0, 0.55)
                Vec3(-7.0, 0.0, 3.6)
            }
            Camera.LOUNGE -> {
                // 화면이 실내 거울이 된다: 룸미러 바로 뒤에서 뒤쪽 좌석을 본다(좌우 반전).
                // 확대(두 손가락 벌리기)하면 앞좌석 사이로 들어가 뒷좌석을 비춘다. 축소하면 더 넓게.
                val s = mirrorDolly(scene.zoom)
                fov = if (scene.zoom < 1f) MIRROR_FOV / scene.zoom.coerceAtLeast(0.70f) else MIRROR_FOV + (MIRROR_REAR_FOV - MIRROR_FOV) * s
                target = MIRROR_FRONT_TARGET + (MIRROR_REAR_TARGET - MIRROR_FRONT_TARGET) * s
                MIRROR_FRONT_EYE + (MIRROR_REAR_EYE - MIRROR_FRONT_EYE) * s
            }
            Camera.WINDSHIELD -> {
                // 보닛 위에서 앞유리 너머로 실내를 들여다본다. 끌면 좌우·위아래로 조금 돌고, 두 손가락으로 확대.
                fov = WINDSHIELD_FOV
                target = Vec3(-0.35, 0.0, 0.92)
                val az = Math.toRadians(scene.orbit.toDouble().coerceIn(-55.0, 55.0))
                val el = Math.toRadians((17.0 + scene.cameraPitch).coerceIn(4.0, 40.0))
                target + Vec3(3.5 * cos(el) * cos(az), 3.5 * cos(el) * sin(az), 3.5 * sin(el))
            }
            Camera.REAR_SEAT -> {
                // 뒷좌석 가운데에 앉아 앞유리를 본다. 끌면 둘러보고, 두 손가락으로 확대.
                target = Vec3(1.2, 0.0, 1.10)
                fov = REAR_SEAT_FOV
                Vec3(-0.93, 0.0, 1.14)
            }
            Camera.DRIVER -> {
                target = Vec3(1.3, -0.10, 1.00)
                fov = 74.0
                Vec3(0.02, 0.37, 1.17)
            }
        }
        // 싼타페: 실내 카메라는 실내를 올린 만큼, 바깥 카메라는 차 높이 차이만큼 올린다
        val lift = when (scene.camera) {
            Camera.DRIVER, Camera.LOUNGE, Camera.WINDSHIELD, Camera.REAR_SEAT -> scene.vehicle.cabinLift
            Camera.TOP -> 0.0
            else -> scene.vehicle.cabinLift * 0.6
        }
        if (lift != 0.0) { eye = eye + Vec3(0.0, 0.0, lift); target = target + Vec3(0.0, 0.0, lift) }
        val mirror = scene.camera == Camera.LOUNGE
        if (scene.camera == Camera.DRIVER || scene.camera == Camera.LOUNGE || scene.camera == Camera.REAR_SEAT) {
            val look = target - eye
            // 거울은 좌우가 뒤집혀 보이므로 끄는 방향도 뒤집어야 손가락 밑 점이 따라온다.
            val yaw = scene.orbit.toDouble().coerceIn(-110.0, 110.0) * (if (mirror) -1 else 1)
            val az = atan2(look.y, look.x) + Math.toRadians(yaw)
            val el = (atan2(look.z, sqrt(look.x * look.x + look.y * look.y)) + Math.toRadians(scene.cameraPitch.toDouble())).coerceIn(Math.toRadians(-55.0), Math.toRadians(78.0))
            target = eye + Vec3(cos(el) * cos(az), cos(el) * sin(az), sin(el)) * look.length()
        }
        // 거울 시점은 확대가 화각 대신 앞뒤 이동이다(위에서 처리).
        if (!mirror) fov = (fov / scene.zoom.coerceIn(0.70f, 1.90f)).coerceIn(14.0, 100.0)
        // 싼타페는 그랜저보다 높고 커 보여서 바깥 시점에서 조금 물러선다
        if (scene.vehicle == Vehicle.SANTA_FE && (scene.camera == Camera.EXTERIOR || scene.camera == Camera.CABIN || scene.camera == Camera.TOP)) fov *= 1.12
        // 좁은 카드에서도 5 m 차체가 다 들어오게 물러선다.
        val fit = FIT[scene.camera] ?: 0.0
        val fitted = if (aspect < fit) target + (eye - target) * (fit / aspect) else eye
        val far = if (scene.road) 320.0 else 120.0
        return Rig(fitted, target, up, fov, far = far, mirror = mirror)
    }

    // 실내 거울 시점: 앞(룸미러 뒤)과 뒤(앞좌석 사이) 두 자리. 확대 1 → 1.9 사이를 부드럽게 오간다.
    private val MIRROR_FRONT_EYE = Vec3(0.40, 0.0, 1.25)
    private val MIRROR_FRONT_TARGET = Vec3(-0.80, 0.0, 0.82)
    private val MIRROR_REAR_EYE = Vec3(-0.25, 0.0, 1.16)
    private val MIRROR_REAR_TARGET = Vec3(-1.60, 0.0, 0.98)
    const val MIRROR_FOV = 80.0
    private const val MIRROR_REAR_FOV = 62.0
    const val WINDSHIELD_FOV = 34.0
    const val REAR_SEAT_FOV = 70.0
    /** 추적 시점: 기본 고도 15.5°(높이 3.3 m, 수평 거리 9.4 m 와 같은 자리), 반지름 9.75 m. */
    const val CHASE_ELEVATION = 15.46
    private const val CHASE_RADIUS = 9.753

    /** 확대값 → 0(앞좌석) ~ 1(뒷좌석). 양 끝에서 멈칫하지 않게 smoothstep. */
    fun mirrorDolly(zoom: Float): Double {
        val t = ((zoom - 1.0) / 0.9).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun orbit(azimuthDeg: Double, radius: Double, height: Double, target: Vec3): Vec3 {
        val a = Math.toRadians(azimuthDeg)
        return Vec3(target.x + radius * cos(a), target.y + radius * sin(a), height)
    }
}
