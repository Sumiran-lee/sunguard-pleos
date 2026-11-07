package com.example.hyundai_sun.route

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedRoutePlaybackTest {
    private fun travel(speed: Float?, fresh: Boolean = true): Double {
        var distance = 0.0
        repeat(100) { distance = SpeedRoutePlayback.advance(distance, 1600.0, speed, 0.1, fresh) }
        return distance
    }

    @Test fun receivedSpeedDeterminesMetersWithoutPlaybackAcceleration() {
        assertEquals(100.0, travel(10f), 0.001) // 36 km/h, 10 seconds
        assertEquals(200.0, travel(20f), 0.001)
    }

    @Test fun stopsForZeroMissingStaleOrReverseSpeed() {
        listOf(0f, null, Float.NaN, -10f).forEach { assertEquals(0.0, travel(it), 0.0) }
        assertEquals(0.0, travel(20f, fresh = false), 0.0)
    }

    @Test fun doesNotJumpAfterAppStallOrPassDestination() {
        assertEquals(5.0, SpeedRoutePlayback.advance(0.0, 1600.0, 10f, 20.0, true), 0.0)
        assertEquals(1600.0, SpeedRoutePlayback.advance(1599.0, 1600.0, 10f, 0.5, true), 0.0)
    }
}
