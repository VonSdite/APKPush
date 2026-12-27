package dev.tvapkpush.discovery

import dev.tvapkpush.core.TvDevice
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedAvailabilityTest {
    private val device = TvDevice("a", "Fixture", "192.168.1.8", 5555)
    private val other = device.copy(id = "b", port = 5678)
    private val results = SavedAvailability(listOf(device, other))

    @Test fun distinguishesPendingMissesAndSkippedAddresses() {
        val key = device.address
        assertEquals(Availability.NO_NETWORK, results.snapshot(false, false)[key])
        results.begin(key)
        results.begin(key)
        results.complete(key)
        assertEquals(Availability.CHECKING, results.snapshot(true, true)[key])
        assertEquals(Availability.UNKNOWN, results.snapshot(false, true)[key])
        results.complete(key)
        assertEquals(Availability.UNRESPONSIVE, results.snapshot(true, true)[key])
        assertEquals(Availability.OUTSIDE, results.snapshot(false, true)[other.address])
    }

    @Test fun handshakeWinsOverMissAndTlsIsNotRegularAdb() {
        results.begin(device.address)
        results.found(device.address, false)
        results.complete(device.address)
        results.found(other.address, true)
        val state = results.snapshot(false, true)
        assertEquals(Availability.REACHABLE, state[device.address])
        assertEquals(Availability.PAIRING, state[other.address])
    }
}
