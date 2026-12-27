package dev.tvapkpush.discovery

import dev.tvapkpush.core.TvDevice

enum class Availability(val label: String) {
    CHECKING("检测中"), REACHABLE("ADB 可达"), PAIRING("需配对"), UNRESPONSIVE("未响应"),
    OUTSIDE("非当前网段"), NO_NETWORK("无局域网"), UNKNOWN("未确认"),
}

internal class SavedAvailability(devices: List<TvDevice>) {
    private val addresses = devices.map { it.address }.toSet()
    private val pending = mutableMapOf<String, Int>()
    private val detected = mutableMapOf<String, Availability>()

    fun begin(address: String) {
        pending[address] = pending.getOrDefault(address, 0) + 1
    }

    fun found(address: String, pairing: Boolean) {
        if (address in addresses) detected[address] = if (pairing) Availability.PAIRING else Availability.REACHABLE
    }

    fun complete(address: String): Boolean {
        val remaining = pending.getValue(address) - 1
        pending[address] = remaining
        return remaining == 0 && address !in detected
    }

    fun snapshot(searching: Boolean, hasNetwork: Boolean) = addresses.associateWith { address ->
        detected[address] ?: when {
            !hasNetwork -> Availability.NO_NETWORK
            address !in pending -> Availability.OUTSIDE
            pending[address] == 0 -> Availability.UNRESPONSIVE
            searching -> Availability.CHECKING
            else -> Availability.UNKNOWN
        }
    }
}
