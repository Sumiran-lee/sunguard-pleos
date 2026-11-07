package com.example.hyundai_sun.vehicle

import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleStateTest {

    @Test
    fun relayRoundTrip() {
        val original = VehicleState.SIMULATED_DEFAULT
        val decoded = original.encode().entries.fold(VehicleState()) { state, (k, v) -> state.with(k, v) }
        assertEquals(original, decoded)
    }

    @Test
    fun unknownOrBrokenValuesAreIgnored() {
        val state = VehicleState.SIMULATED_DEFAULT
        assertEquals(state, state.with("occupied.NOBODY", "true"))
        assertEquals(state, state.with("occupied.DRIVER", "maybe"))
        assertEquals(state, state.with("cabinTemperature", "hot"))
        assertEquals(state, state.with("hello", "1"))
    }
}
