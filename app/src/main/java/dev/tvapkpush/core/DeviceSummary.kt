package dev.tvapkpush.core

import dev.tvapkpush.adb.AdbSession

internal data class DeviceSummary(
    val manufacturer: String?,
    val model: String?,
    val release: String?,
    val sdk: Int?,
    val abi: String?,
    val display: String?,
    val memory: Capacity?,
    val storage: Capacity?,
) {
    data class Capacity(val total: Long, val available: Long?)

    companion object {
        private val properties = listOf("ro.product.manufacturer", "ro.product.model", "ro.build.version.release",
            "ro.build.version.sdk", "ro.product.cpu.abilist", "ro.product.cpu.abi")
        private val command = properties.joinToString("; ") { "echo \"$it=$(getprop $it 2>/dev/null)\"" } +
            "; wm size; grep -E '^(MemTotal|MemAvailable):' /proc/meminfo; df -Pk /data"

        fun read(adb: AdbSession): DeviceSummary {
            // 各项独立解析，部分设备会拒绝读取内存或存储信息。
            val lines = adb.shell(command).output.lines().map(String::trim)
            fun field(prefix: String) = lines.firstOrNull { it.startsWith(prefix) }
                ?.removePrefix(prefix)?.trim()?.takeIf { it.isNotBlank() && it != "unknown" }
            fun bytes(kib: String?) = kib?.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1024 }?.times(1024)
            fun capacity(total: String?, free: String?): Capacity? {
                val size = bytes(total)?.takeIf { it > 0 } ?: return null
                return Capacity(size, bytes(free)?.takeIf { it <= size })
            }
            val disk = lines.lastOrNull { it.contains('%') }?.split(Regex("\\s+"))
            val memory = capacity(field("MemTotal:")?.substringBefore(' '), field("MemAvailable:")?.substringBefore(' '))
            val storage = disk?.takeLast(5)?.takeIf { it.size == 5 && it[3].endsWith('%') }?.let { capacity(it[0], it[2]) }
            val display = (field("Override size:") ?: field("Physical size:"))?.takeIf { it.matches(Regex("[0-9]+x[0-9]+")) }
            val summary = DeviceSummary(field("ro.product.manufacturer="), field("ro.product.model="),
                field("ro.build.version.release="), field("ro.build.version.sdk=")?.toIntOrNull(),
                field("ro.product.cpu.abilist=") ?: field("ro.product.cpu.abi="), display, memory, storage)
            if (summary.model == null && summary.sdk == null && summary.abi == null && display == null &&
                memory == null && storage == null && summary.manufacturer == null && summary.release == null) {
                throw PushFailure("DEVICE_INFO", "无法读取设备信息，请检查调试权限")
            }
            return summary
        }
    }
}
