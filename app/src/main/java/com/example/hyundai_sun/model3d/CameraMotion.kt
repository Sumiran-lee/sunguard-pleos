package com.example.hyundai_sun.model3d

/**
 * 터치는 "장면을 잡아 끈다". 손가락 밑의 점이 손가락을 따라오게 한다.
 * - 실내(운전석·LOUNGE): 눈은 고정, 시선이 돈다. 오른쪽으로 끌면 장면이 오른쪽으로 오도록 시선은 왼쪽으로.
 *   회전량은 렌즈 화각/화면 높이라서 손가락 밑 점이 그대로 붙어 다닌다.
 * - 외관 궤도: 차를 잡고 돌리듯 오른쪽으로 끌면 차의 가까운 면이 오른쪽으로 간다.
 */
object CameraMotion {
    data class Pose(val yaw: Float = 0f, val pitch: Float = 0f, val zoom: Float = 1f)

    /** CameraRig 의 실내 기본 화각과 같아야 한다. */
    fun baseFov(camera: Camera): Float = when (camera) { Camera.LOUNGE -> CameraRig.MIRROR_FOV.toFloat(); Camera.DRIVER -> 74f; Camera.REAR_SEAT -> CameraRig.REAR_SEAT_FOV.toFloat(); else -> 30f }

    fun drag(camera: Camera, pose: Pose, dxDp: Float, dyDp: Float, viewHeightDp: Float = 0f): Pose {
        val inside = camera == Camera.DRIVER || camera == Camera.LOUNGE || camera == Camera.REAR_SEAT
        if (inside) {
            // 거울 시점은 확대가 화각을 줄이지 않는다(앞뒤 이동), 그래도 앞으로 갈수록 장면이 커지니 비슷하게 줄인다.
            val k = if (viewHeightDp > 1f) (baseFov(camera) / pose.zoom.coerceIn(0.70f, 1.90f)) / viewHeightDp else 0.15f
            return pose.copy(
                yaw = (pose.yaw + dxDp * k).coerceIn(-110f, 110f),
                pitch = (pose.pitch + dyDp * k).coerceIn(-45f, 65f),
            )
        }
        if (camera == Camera.WINDSHIELD) {
            // 앞유리 시점: 차를 잡고 돌리듯, 앞유리가 보이는 범위 안에서만
            return pose.copy(yaw = (pose.yaw - dxDp * 0.20f).coerceIn(-55f, 55f), pitch = (pose.pitch + dyDp * 0.15f).coerceIn(-13f, 23f))
        }
        val yaw = pose.yaw - dxDp * 0.25f
        // 주행(추적) 시점: 바닥 가까운 낮은 각도(-14°)부터 위에서 내려다보는 각도(+60°)까지
        if (camera == Camera.CHASE) return pose.copy(yaw = (yaw + 540f).mod(360f) - 180f, pitch = (pose.pitch + dyDp * 0.20f).coerceIn(-14f, 60f))
        return pose.copy(
            yaw = (yaw + 540f).mod(360f) - 180f,
            pitch = (pose.pitch + dyDp * 0.20f).coerceIn(-28f, 35f),
        )
    }
    fun scale(pose: Pose, factor: Float): Pose = if (!factor.isFinite() || factor <= 0f) pose else pose.copy(zoom = (pose.zoom * factor).coerceIn(0.70f, 1.90f))
}
