package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 운전석 머리 숨김, 실내 거울(좌우 반전·확대=뒷좌석), 앞유리 시점. */
class CameraViewsTest {
    private val occupied = setOf(Seat.DRIVER, Seat.PASSENGER)

    @Test fun driverViewHidesOnlyTheDriversHead() {
        val driver = VehicleScene(camera = Camera.DRIVER, occupied = occupied)
        assertFalse(driver.visible("occupant:DRIVER:head"))
        assertTrue(driver.visible("occupant:DRIVER"))
        assertTrue(driver.visible("occupant:PASSENGER:head"))
        for (cam in listOf(Camera.LOUNGE, Camera.WINDSHIELD, Camera.CABIN)) assertTrue(VehicleScene(camera = cam, occupied = occupied).visible("occupant:DRIVER:head"))
        assertFalse(VehicleScene(camera = Camera.LOUNGE, occupied = occupied).visible("occupant:REAR_LEFT:head"))
    }

    @Test fun mirrorLooksBackwardAndZoomMovesToTheRearRow() {
        val front = CameraRig.rig(VehicleScene(camera = Camera.LOUNGE), 1.6)
        val rear = CameraRig.rig(VehicleScene(camera = Camera.LOUNGE, zoom = 1.9f), 1.6)
        assertTrue(front.mirror)
        assertTrue(front.target.x < front.eye.x)
        assertTrue("확대하면 뒤로 들어간다", rear.eye.x < front.eye.x - 0.5)
        assertTrue(rear.eye.x > -0.93 + 0.3) // 뒷좌석 머리보다 앞
        assertEquals(0.0, CameraRig.mirrorDolly(1f), 1e-9)
        assertEquals(1.0, CameraRig.mirrorDolly(1.9f), 1e-9)
        // 좌우 반전: 투영 행렬 x 축이 뒤집힌다
        assertTrue(front.projection(1.6)[0] < 0)
        assertFalse(CameraRig.rig(VehicleScene(camera = Camera.DRIVER), 1.6).mirror)
    }

    @Test fun windshieldViewSitsAboveTheHoodLookingIn() {
        val r = CameraRig.rig(VehicleScene(camera = Camera.WINDSHIELD), 1.6)
        assertTrue(r.eye.x > 2.4 && r.eye.z > 1.3)
        assertTrue(r.target.x < 0.5)
        val turned = CameraRig.rig(VehicleScene(camera = Camera.WINDSHIELD, orbit = 200f), 1.6)
        assertTrue("옆으로 너무 돌지 않는다", turned.eye.x > 1.5)
        val zoomed = CameraRig.rig(VehicleScene(camera = Camera.WINDSHIELD, zoom = 1.8f), 1.6)
        assertTrue(zoomed.fovDeg < r.fovDeg)
        val style = VehicleScene(camera = Camera.WINDSHIELD).style(Part("glass:front", Material(Kind.GLASS, 0x000000), FloatArray(0)))
        assertTrue(style.alpha < 0.2f)
    }
}
