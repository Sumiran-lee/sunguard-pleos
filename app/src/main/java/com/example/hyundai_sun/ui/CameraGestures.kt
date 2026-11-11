package com.example.hyundai_sun.ui

import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.model3d.CameraMotion

/** One gesture implementation for the main cabin and the immersive vehicle view. */
class CameraGestures(
    private val view: View,
    private val camera: () -> Camera,
    private val pose: () -> CameraMotion.Pose,
    private val apply: (CameraMotion.Pose) -> Unit,
) : View.OnTouchListener {
    private var x = 0f; private var y = 0f
    private var scaled = false
    private val scale = ScaleGestureDetector(view.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean { scaled = true; apply(CameraMotion.scale(pose(), detector.scaleFactor)); return true }
    })
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        scale.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x = event.x; y = event.y; scaled = false; view.parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                if (!scale.isInProgress && event.pointerCount == 1 && !scaled && camera() != Camera.TOP) {
                    val density = view.resources.displayMetrics.density
                    apply(CameraMotion.drag(camera(), pose(), (event.x - x) / density, (event.y - y) / density, view.height / density))
                }
                x = event.x; y = event.y
            }
            MotionEvent.ACTION_POINTER_UP -> { x = event.getX(if (event.actionIndex == 0) 1 else 0); y = event.getY(if (event.actionIndex == 0) 1 else 0) }
            MotionEvent.ACTION_UP -> { view.performClick(); view.parent?.requestDisallowInterceptTouchEvent(false) }
            MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
