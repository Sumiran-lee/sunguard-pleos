package com.example.hyundai_sun.vehicle

import org.junit.Assert.*
import org.junit.Test

class SeatOccupancyDecodeTest {
    private val avd = "Pleos/crp_avd/crp_avd_x86_64:14/RELEASE.release_connect_v2.1.0/release_connect_v2.1.0:user/test-keys"

    @Test fun verifiedAvdDecodesVacantAndOccupied() {
        assertEquals(false, SeatOccupancyDecode.decode(true, avd))
        assertEquals(true, SeatOccupancyDecode.decode(false, avd))
        assertNull(SeatOccupancyDecode.decode(null, avd))
    }

    @Test fun realCarsAndOtherImagesKeepSdkMeaning() {
        listOf("real-car", avd.replace("v2.1.0", "v2.2.0")).forEach { fingerprint ->
            assertEquals(true, SeatOccupancyDecode.decode(true, fingerprint))
            assertEquals(false, SeatOccupancyDecode.decode(false, fingerprint))
            assertNull(SeatOccupancyDecode.decode(null, fingerprint))
        }
    }
}
