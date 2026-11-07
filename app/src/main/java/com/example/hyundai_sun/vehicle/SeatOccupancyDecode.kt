package com.example.hyundai_sun.vehicle

/**
 * Vehicle 2.3.2 compares the AVD's SEAT_OCCUPANCY enum to 1 (VACANT), not 2 (OCCUPIED).
 * Confine the compatibility correction to the tested Connect 2.1.0 x86_64 image.
 * The SDK collapses UNKNOWN to false too; its Boolean API cannot recover that third state.
 * Do not apply this workaround to real cars or unverified emulator releases.
 */
internal object SeatOccupancyDecode {
    private const val VERIFIED_AVD =
        "Pleos/crp_avd/crp_avd_x86_64:14/RELEASE.release_connect_v2.1.0/release_connect_v2.1.0:user/test-keys"

    fun decode(value: Boolean?, fingerprint: String): Boolean? =
        if (fingerprint == VERIFIED_AVD) value?.not() else value
}
