package com.example.hyundai_sun.model3d

/** Bounds keep cockpit gestures inside the cabin; zoom changes the lens, not the eye point. */
object CameraMotion {
    data class Pose(val yaw: Float = 0f, val pitch: Float = 0f, val zoom: Float = 1f)
    fun drag(camera: Camera, pose: Pose, dxDp: Float, dyDp: Float): Pose {
        val inside = camera == Camera.DRIVER || camera == Camera.LOUNGE
        val yaw = pose.yaw - dxDp * 0.25f
        return pose.copy(
            yaw = if (inside) yaw.coerceIn(-110f, 110f) else (yaw + 540f).mod(360f) - 180f,
            pitch = (pose.pitch + dyDp * 0.20f).coerceIn(if (inside) -45f else -28f, if (inside) 65f else 35f),
        )
    }
    fun scale(pose: Pose, factor: Float): Pose = if (!factor.isFinite() || factor <= 0f) pose else pose.copy(zoom = (pose.zoom * factor).coerceIn(0.70f, 1.90f))
}
