package dev.tvapkpush

import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.discovery.Availability
import dev.tvapkpush.discovery.DiscoveredDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DevicePickerTest {
    private val saved = listOf(
        TvDevice("1", "客厅", "192.168.1.8", 5555),
        TvDevice("2", "书房", "192.168.1.9", 5555),
    )

    @Test fun selectedAddressDoesNotProveAConnection() {
        val entries = deviceEntries(saved, "2", ConnectionPhase.OFFLINE,
            mapOf(saved.last().address to Availability.REACHABLE), emptyList(), "", false)
        assertEquals(listOf("书房", "客厅"), entries.map { it.name })
        assertEquals("ADB 可达", entries.first().badge)
        assertFalse(entries.any { it.phase == ConnectionPhase.CONNECTED })
    }

    @Test fun connectedSessionWinsOverProbeAndSurvivesReachableFilter() {
        val nearby = listOf(DiscoveredDevice("Duplicate", saved.last().host, 5555),
            DiscoveredDevice("TV", saved.last().host, 6789), DiscoveredDevice("TLS", "192.168.1.7", 37000, true))
        val entries = deviceEntries(saved, "2", ConnectionPhase.CONNECTED,
            mapOf(saved.last().address to Availability.UNRESPONSIVE), nearby, "", true)
        assertEquals(listOf("书房", "TV"), entries.map { it.name })
        assertEquals("已连接", entries.first().badge)
        assertEquals("附近设备", entries.last().group)
    }

    @Test fun connectingAndAuthorizationAreNotConnected() {
        for (phase in listOf(ConnectionPhase.CONNECTING, ConnectionPhase.AUTHORIZING, ConnectionPhase.RETRYING)) {
            val entries = deviceEntries(saved, "1", phase, mapOf(saved.first().address to Availability.REACHABLE),
                emptyList(), "客厅", false)
            assertEquals(phase.label, entries.single().badge)
        }
    }

    @Test fun periodicChecksIncludeNearbyDevicesAndSkipConnectedAndPairingEndpoints() {
        val nearby = listOf(DiscoveredDevice("Duplicate", saved.first().host, 5555),
            DiscoveredDevice("TV", "192.168.1.99", 6789), DiscoveredDevice("TLS", "192.168.1.7", 37000, true))
        val targets = probeTargets(saved, nearby, saved.last().address)
        assertEquals(listOf(saved.first().address, nearby[1].address), targets.map { it.address })
        val status = mapOf(nearby[1].address to Availability.UNRESPONSIVE)
        val entries = deviceEntries(saved, null, null, status, nearby, "TV", false)
        assertEquals("未响应", entries.single().badge)
        assertEquals(emptyList<DeviceEntry>(), deviceEntries(saved, null, null, status, nearby, "TV", true))
    }
}
