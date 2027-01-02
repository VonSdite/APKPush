package dev.tvapkpush.core

internal object AppProtection {
    private val reserved = setOf(
        "dev.tvapkpush", "com.google.android.gms", "com.google.android.gsf", "com.android.vending",
        "com.android.phone", "com.android.server.telecom", "com.android.shell", "com.android.inputdevices",
        "com.android.keychain", "com.android.externalstorage", "com.android.devicelockcontroller",
        "com.android.managedprovisioning", "com.google.android.gms.supervision",
    )
    private val components = setOf(
        "systemui", "settings", "packageinstaller", "permissioncontroller", "networkstack",
        "bluetooth", "inputmethod", "documentsui", "setupwizard", "devicepolicy", "telephony", "providers",
        "webview", "networkstackpermissionconfig", "credentialmanager",
        "tvremote", "remoteservice", "remotecontrol", "remote", "tvinput", "wifi", "keyguard",
    )

    private val component = Regex("[a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+")

    fun protectedName(name: String): Boolean {
        val lower = name.lowercase()
        return lower in reserved || lower.split('.').any { it in components || it.contains("launcher") }
    }

    fun check(app: DeviceApp, user: Int, confirmedPackage: String? = null, query: (String, String) -> String) {
        fun requireConfirmation(reason: String): Nothing = throw PushFailure("PROTECTED_APP", reason)
        fun unknown(): Nothing = throw PushFailure("APP_CHECK", "无法确认应用类型或系统角色，已取消禁用，请刷新后重试")
        if (confirmedPackage != null && confirmedPackage != app.name) unknown()
        if (confirmedPackage == null && protectedName(app.name)) requireConfirmation("包名匹配关键系统组件")

        // 重新核对包类型及多用户 UID，避免对已替换的应用沿用列表中的判断。
        val type = if (app.thirdParty) "-3" else "-s"
        val packages = query("pm list packages $type -U --user $user ${app.name}", "无法核对应用身份，已取消禁用")
        val prefix = "package:${app.name} uid:"
        val uid = packages.lineSequence().map(String::trim).singleOrNull { it.startsWith(prefix) }
            ?.removePrefix(prefix)?.toIntOrNull() ?: unknown()
        if (uid / 100_000 != user) unknown()
        // 高级确认只对当前包生效，应用类型、设备用户和 UID 仍需核对。
        if (confirmedPackage == app.name) return
        if (uid % 100_000 !in 10_000..19_999) requireConfirmation("此应用使用系统保留的 UID")

        fun checkComponents(lines: List<String>, role: String) {
            if (lines.isEmpty() || lines.any { !component.matches(it) }) unknown()
            if (lines.any { it.substringBefore('/') == app.name }) requireConfirmation("此应用提供${role}功能")
        }

        fun role(kind: String, intent: String, role: String) {
            val output = query("cmd package query-$kind --components --user $user $intent", "无法核对系统角色，已取消禁用")
            val lines = output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            if (kind == "services" && lines == listOf("No services found")) return
            checkComponents(lines, role)
        }
        role("activities", "-a android.intent.action.MAIN -c android.intent.category.HOME", "桌面")
        role("activities", "-a android.settings.SETTINGS", "系统设置")
        role("services", "-a android.view.InputMethod", "输入法")
        val services = query("settings --user $user get secure enabled_accessibility_services",
            "无法核对无障碍服务，已取消禁用").trim()
        if (services.isNotEmpty() && services != "null") checkComponents(services.split(':'), "无障碍")
    }
}
