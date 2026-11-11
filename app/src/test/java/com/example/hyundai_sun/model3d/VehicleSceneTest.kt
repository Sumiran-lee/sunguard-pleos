package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.*
import org.junit.Assert.*
import org.junit.Test

class VehicleSceneTest {
    @Test fun sunShadowAndCutawayDoNotCastHiddenRoof() {
        val studio = SceneLook(VehicleScene(), 0xFFF2F3F5.toInt())
        assertTrue(studio.groundShadow)
        assertTrue(SceneLook(VehicleScene(road = true), 0xFFF2F3F5.toInt()).groundShadow)
        val cut = SceneLook(VehicleScene(camera = Camera.CABIN), 0)
        assertFalse(cut.castsShadow(Part("body:top", Material(Kind.PAINT, 0), floatArrayOf())))
    }
    @Test fun defaultAndUnknownFinishUseSilver() {
        assertEquals(Paint.AERO_SILVER, Paint.DEFAULT)
        assertEquals(Paint.AERO_SILVER, Paint.byCode("invalid"))
        assertEquals(Paint.entries.size, Paint.entries.map { it.code }.distinct().size)
    }
    @Test fun navigationCarSkipsHiddenInteriorButKeepsSeats() {
        val nav = VehicleScene(camera = Camera.NAVIGATION)
        assertFalse(nav.visible("in:upper"))
        assertFalse(nav.visible("screen"))
        assertTrue(nav.visible("seat:DRIVER"))
        assertTrue(nav.visible("body"))
        assertTrue(VehicleScene(camera = Camera.CHASE).visible("in:upper"))
    }

    @Test fun framingKeepsCarInsideFreeArea() {
        // 여백을 주면 차 중심이 빈 영역 쪽으로 옮겨진다(왼쪽 300px 를 덮으면 중심이 오른쪽으로).
        val scene = VehicleScene(camera = Camera.CABIN)
        val plain = CameraRig.viewProjection(scene, 900, 600).second
        val framed = CameraRig.viewProjection(scene, 900, 600, Inset(left = 300f)).second
        fun ndcX(m: FloatArray): Double { val c = Mat4.transform(m, -0.1, 0.0, 0.6); return c[0] / c[3] }
        assertTrue(ndcX(framed) > ndcX(plain) + 0.2)
        // 좁은 탑뷰(폭 0.3)에서도 차 폭(±1.0 m)이 화면 안에 들어온다.
        val top = CameraRig.viewProjection(VehicleScene(camera = Camera.TOP), 180, 600).second
        for (y in listOf(-1.0, 1.0)) { val c = Mat4.transform(top, 0.0, y, 1.0); assertTrue(kotlin.math.abs(c[0] / c[3]) < 1.0) }
    }

    @Test fun cutawayRevealsSeatsWithoutRemovingDashboard() {
        val scene=VehicleScene(camera=Camera.CABIN)
        assertFalse(scene.visible("roof:FRONT_LEFT"))
        assertFalse(scene.visible("glass:WINDSHIELD"))
        assertFalse(scene.visible("body:top"))
        assertTrue(scene.visible("seat:DRIVER"))
        assertTrue(scene.visible("screen"))
        assertTrue(VehicleScene().visible("glass:WINDSHIELD"))
    }
    @Test fun recommendationsDoNotPretendToBeAppliedUntilPreviewSelected() {
        val plan=SunCarePlan(emptySet(),setOf(Curtain.REAR_GLASS),Visor.SIDE,Visor.NONE,emptyList())
        val actual=VehicleScene(plan=plan)
        assertFalse(actual.visible("curtain:REAR_GLASS"))
        assertFalse(actual.visible("visor:DRIVER:SIDE"))
        val preview=actual.copy(previewProtection=true)
        assertTrue(preview.visible("curtain:REAR_GLASS"))
        assertTrue(preview.visible("visor:DRIVER:SIDE"))
        assertFalse(preview.visible("visor:DRIVER:FRONT"))
        assertFalse(preview.visible("visor:PASSENGER:SIDE"))
    }
}
