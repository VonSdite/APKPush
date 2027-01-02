package dev.tvapkpush.core

import dev.tvapkpush.adb.AdbSession

internal data class DeviceApp(val name: String, val thirdParty: Boolean, val disabled: Boolean = false)
internal data class DeviceProcess(val pid: Int, val user: String, val name: String)
internal class DeviceTasks(val user: Int, val apps: List<DeviceApp>, processes: List<DeviceProcess>) {
    private val installed = apps.associateBy { it.name }
    fun owner(process: DeviceProcess): DeviceApp? {
        if (!process.user.startsWith("u${user}_")) return null
        return installed[process.name.substringBefore(':')]
    }
    val running = processes.mapNotNull { owner(it)?.name }.toSet()
    val processes = processes.sortedBy { process ->
        when (owner(process)?.thirdParty) { true -> 0; false -> 1; null -> 2 }
    }
}

internal class DeviceTools(private val adb: AdbSession) {
    enum class Key(val label: String, val code: Int) {
        UP("上", 19), DOWN("下", 20), LEFT("左", 21), RIGHT("右", 22), OK("确定", 23),
        BACK("返回", 4), HOME("主页", 3), MENU("菜单", 82),
        QUIETER("音量 −", 25), MUTE("静音", 164), LOUDER("音量 +", 24),
        PREVIOUS("上一曲", 88), PLAY("播放/暂停", 85), NEXT("下一曲", 87)
    }

    fun press(key: Key): Boolean {
        val result = adb.shell("input keyevent ${key.code}", 5_000)
        return result.exitCode == 0 && !result.output.contains("Exception") && !result.output.contains("Error:")
    }

    private fun query(command: String, message: String): String {
        val result = adb.shell(command)
        if (result.exitCode != 0 || result.output.startsWith("Error:") || result.output.contains("SecurityException")) {
            throw PushFailure("TOOL_REJECTED", message)
        }
        return result.output
    }

    private fun user() = query("am get-current-user", "无法读取设备用户").trim().toIntOrNull()?.takeIf { it >= 0 }
        ?: throw PushFailure("TOOL_USER", "无法确定设备用户")

    fun tasks(): DeviceTasks {
        val id = user()
        val installed = packages(query("pm list packages --user $id", "无法读取应用列表"))
        val thirdParty = packages(query("pm list packages -3 --user $id", "无法读取用户应用"))
        val disabled = packages(query("pm list packages -d --user $id", "无法读取已禁用应用"))
        val running = adb.shell("ps -A -o PID,USER,NAME")
        return DeviceTasks(id, installed.sorted().map { DeviceApp(it, it in thirdParty, it in disabled) },
            if (running.exitCode == 0) processes(running.output) else emptyList())
    }

    enum class Action(val title: String) {
        LAUNCH("打开应用"), SETTINGS("应用信息"), RESTART("重启应用"), STOP("强行停止"),
        DISABLE("禁用应用"), ENABLE("启用应用"), UNINSTALL("卸载应用")
    }

    fun perform(action: Action, app: DeviceApp, selectedUser: Int, confirmedPackage: String? = null) {
        val name = InputRules.packageName(app.name)
        val id = user()
        if (id != selectedUser) throw PushFailure("USER_CHANGED", "设备用户已切换，请刷新列表")
        if (!app.thirdParty && action in listOf(Action.RESTART, Action.STOP, Action.UNINSTALL)) {
            throw PushFailure("SYSTEM_APP", "此操作仅适用于用户应用")
        }
        when (action) {
            Action.LAUNCH, Action.RESTART -> TvRemote(adb).launch(name, id, restart = action == Action.RESTART)
            Action.SETTINGS -> query("am start --user $id -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$name",
                "设备无法打开应用信息")
            Action.STOP -> query("am force-stop --user $id $name", "设备拒绝停止应用")
            Action.DISABLE, Action.ENABLE -> {
                val disable = action == Action.DISABLE
                if (disable) {
                    AppProtection.check(app, id, confirmedPackage, ::query)
                    if (user() != id) throw PushFailure("USER_CHANGED", "设备用户已切换，请刷新列表")
                }
                val command = if (disable) "disable-user" else "enable"
                query("pm $command --user $id $name", "目标系统拒绝${action.title}，当前 ADB 权限或设备策略不允许此操作")
                val flag = if (disable) "-d" else "-e"
                val result = query("pm list packages $flag --user $id $name", "无法核对应用状态，请刷新列表")
                if (name !in packages(result)) throw PushFailure("APP_STATE", "设备未确认${action.title}成功，请刷新列表")
            }
            Action.UNINSTALL -> {
                val result = query("pm uninstall --user $id $name", "设备拒绝卸载应用")
                if (result.lineSequence().none { it.trim() == "Success" }) throw PushFailure("UNINSTALL_FAILED", "设备未确认卸载成功")
            }
        }
    }

    companion object {
        internal fun packages(text: String) = text.lineSequence().filter { it.startsWith("package:") }.mapNotNull {
            runCatching { InputRules.packageName(it.substringAfter(':').trim()) }.getOrNull()
        }.toSet()

        internal fun processes(text: String) = text.lineSequence().mapNotNull {
            val parts = it.trim().split(whitespace, limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val pid = parts[0].toIntOrNull()?.takeIf { value -> value > 0 } ?: return@mapNotNull null
            DeviceProcess(pid, parts[1], parts[2])
        }.toList()

        private val whitespace = Regex("\\s+")
    }
}
