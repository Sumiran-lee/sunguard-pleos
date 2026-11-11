package com.example.hyundai_sun.route

import org.junit.Assert.*
import org.junit.Test

class VisualPlaybackTest {
    @Test fun absentTelemetryNeverMovesNormalDriving() {
        assertNull(VisualPlayback.speed(false,false,20f,null))
        assertEquals(0.0,SpeedRoutePlayback.advance(0.0,100.0,VisualPlayback.speed(false,false,20f,null),0.5,false),0.0)
    }
    @Test fun demoIsExplicitAndPauseDoesNotFallBackToTelemetry() {
        assertEquals(20f,VisualPlayback.speed(true,false,20f,30f))
        assertEquals(0f,VisualPlayback.speed(true,true,20f,30f))
        assertEquals(30f,VisualPlayback.speed(false,true,20f,30f))
        assertEquals(0f,VisualPlayback.speed(true,false,Float.NaN,null))
    }
    @Test fun longResumeGapDoesNotJumpOrOvershootDestination() {
        assertEquals(10.0,SpeedRoutePlayback.advance(0.0,100.0,20f,60.0,true),0.001)
        assertEquals(100.0,SpeedRoutePlayback.advance(99.0,100.0,20f,0.5,true),0.001)
    }
}
