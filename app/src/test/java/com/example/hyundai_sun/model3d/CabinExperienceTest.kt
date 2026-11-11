package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class CabinExperienceTest {
    @Test fun cueLightsTheCorrectSideAndRampsSmoothly() {
        val early=AmbientCue(10.0,-90.0,25.0,100.0)
        val late=early.copy(secondsToLight=1.0)
        assertEquals(1f,early.weight(AmbientZone.LEFT),1e-5f)
        assertEquals(0f,early.weight(AmbientZone.RIGHT),1e-5f)
        assertTrue(late.strength>early.strength)
        val scene=VehicleScene(inTunnel=true,ambientCue=late)
        assertTrue(scene.ambientLevel(AmbientZone.LEFT)>scene.ambientLevel(AmbientZone.RIGHT))
        val light=ShaderPort(SceneLook(scene,0),V(0.0,0.0,1.0),null)
        val left=light.ambientLight(V(-0.4,0.70,0.84)); val right=light.ambientLight(V(-0.4,-0.70,0.84))
        assertTrue(left.x/left.z > right.x/right.z * 2)
    }
    @Test fun manualRoofAndBlindsReachLightingAndVisibilityTogether() {
        val s=VehicleScene(camera=Camera.LOUNGE,shadeOverride=SunShades(setOf(RoofZone.FRONT_LEFT),setOf(Curtain.REAR_LEFT_DOOR)))
        val look=SceneLook(s,0)
        assertEquals(1f,look.roofLeft[0],0f);assertEquals(0f,look.roofRight[0],0f)
        assertEquals(1f,look.curtains[0],0f)
        assertTrue(s.visible("curtain:REAR_LEFT_DOOR:bar"));assertFalse(s.visible("curtain:REAR_RIGHT_DOOR"))
        assertTrue(s.visible("roof:FRONT_LEFT"))
        assertTrue(s.style(Part("glass:LEFT_ROW1",Material(Kind.GLASS,0,0.93f),floatArrayOf())).alpha < 0.1f)
        assertFalse(s.copy(camera=Camera.CABIN).visible("roof:FRONT_LEFT"))
    }
    @Test fun shadowsFollowLowSunInsteadOfBeingClampedToTwelveDegrees() {
        val look=SceneLook(VehicleScene(sunElevationDeg=6.0,sunRelativeDeg=90.0),0)
        assertTrue(abs(look.shadowDirection[0])<1e-5)
        assertEquals(1.0/kotlin.math.tan(Math.toRadians(6.0)), -look.shadowDirection[1].toDouble()/look.shadowDirection[2],1e-4)
        assertFalse(SceneLook(VehicleScene(inTunnel=true,sunVisible=false),0).groundShadow)
    }
    @Test fun cockpitGesturesKeepTheEyeFixedAndZoomBounded() {
        val base=VehicleScene(camera=Camera.DRIVER)
        val pose=CameraMotion.drag(Camera.DRIVER,CameraMotion.Pose(),10000f,10000f)
        assertEquals(-110f,pose.yaw,0f);assertEquals(65f,pose.pitch,0f)
        val moved=base.copy(orbit=pose.yaw,cameraPitch=pose.pitch,zoom=CameraMotion.scale(pose,100f).zoom)
        val a=CameraRig.rig(base,1.8);val b=CameraRig.rig(moved,1.8)
        assertEquals(a.eye,b.eye);assertTrue(a.target!=b.target);assertTrue(b.fovDeg<a.fovDeg)
        assertEquals(1.90f,moved.zoom,0f)
        assertEquals(0.70f,CameraMotion.scale(pose,0.001f).zoom,0f)
        assertEquals(pose,CameraMotion.scale(pose,Float.NaN))
    }
}
