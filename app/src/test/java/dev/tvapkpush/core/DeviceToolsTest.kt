package dev.tvapkpush.core

import dev.tvapkpush.adb.AdbSession
import dev.tvapkpush.adb.FakeAdbd
import dev.tvapkpush.adb.ShellResult
import dev.tvapkpush.adb.testSigner
import org.junit.Assert.*
import org.junit.Test

class DeviceToolsTest {
    @Test fun summaryUsesOneShellStreamAndPrefersOverrideSize() {
        val output = """
            ro.product.manufacturer=Example
            ro.product.model=TV Box
            ro.build.version.release=13
            ro.build.version.sdk=33
            ro.product.cpu.abilist=arm64-v8a,armeabi-v7a
            Physical size: 3840x2160
            Override size: 1920x1080
            MemTotal:        2000000 kB
            MemAvailable:     432100 kB
            Filesystem 1024-blocks Used Available Capacity Mounted on
            /dev/block/dm-4 8192000 4096000 4096000 50% /data/user/0
        """.trimIndent()
        FakeAdbd(command = { ShellResult(0, output) }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val summary = DeviceSummary.read(adb)
                assertEquals("TV Box", summary.model)
                assertEquals(33, summary.sdk)
                assertEquals("arm64-v8a,armeabi-v7a", summary.abi)
                assertEquals("1920x1080", summary.display)
                assertEquals(DeviceSummary.Capacity(2048000000L, 442470400L), summary.memory)
                assertEquals(DeviceSummary.Capacity(8388608000L, 4194304000L), summary.storage)
                assertEquals(1, server.commands.size)
            }
        }
    }

    @Test fun summaryKeepsAvailableFieldsWhenOptionalCommandsFail() {
        var output = "ro.product.cpu.abilist=\r\nro.product.cpu.abi=x86\r\nMemTotal: 9223372036854775807 kB\r\ndf: Permission denied"
        FakeAdbd(shellV2 = false, command = { ShellResult(1, output) }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val summary = DeviceSummary.read(adb)
                assertEquals("x86", summary.abi)
                assertNull(summary.storage)
                assertNull(summary.memory)
                output = "Permission denied"
                assertEquals("DEVICE_INFO", assertThrows(PushFailure::class.java) { DeviceSummary.read(adb) }.code)
            }
        }
    }

    @Test fun remoteSendsFixedKeysAndReportsRejectedInput() {
        FakeAdbd(command = {
            when (it) {
                "input keyevent 3" -> ShellResult(0, "java.lang.SecurityException")
                "input keyevent 164" -> ShellResult(1, "")
                else -> ShellResult(0, "")
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                assertTrue(tools.press(DeviceTools.Key.UP))
                assertTrue(tools.press(DeviceTools.Key.OK))
                assertFalse(tools.press(DeviceTools.Key.HOME))
                assertFalse(tools.press(DeviceTools.Key.MUTE))
                assertTrue(tools.press(DeviceTools.Key.PLAY))
                assertEquals(listOf(19, 23, 3, 164, 85).map { "input keyevent $it" }, server.commands)
            }
        }
    }

    @Test fun appProcessesArePrioritizedOnlyForTheSelectedUser() {
        val work = DeviceProcess(12, "u10_a42", "dev.sample.app")
        val personal = DeviceProcess(55, "u0_a42", "dev.sample.app:worker")
        val app = DeviceApp("dev.sample.app", true)
        val tasks = DeviceTasks(0, listOf(app), listOf(work, personal))
        assertEquals(personal, tasks.processes.first())
        assertNull(tasks.owner(work))
        assertEquals(app, tasks.owner(personal))
        assertEquals(setOf(app.name), tasks.running)
    }

    @Test fun parsesPackagesAndProcessIdentifiers() {
        val names = DeviceTools.packages("package:dev.example.app\npackage:dev.app;bad\npackage:dev.example.app\nerror")
        assertEquals(setOf("dev.example.app"), names)
        val ps = " PID USER NAME\n  0 root skip\n 33 u0_a5 dev.example.app:worker\ninvalid\n"
        assertEquals(listOf(DeviceProcess(33, "u0_a5", "dev.example.app:worker")), DeviceTools.processes(ps))
    }

    @Test fun disableAndEnableVerifyTheExactPackageForTheSelectedUser() {
        val app = DeviceApp("dev.example.app", true)
        val installed = "package:dev.example.app\npackage:dev.example.app.plus\n"
        var disabled = false
        FakeAdbd(command = { command ->
            when (command) {
                "am get-current-user" -> ShellResult(0, "10")
                "pm list packages --user 10", "pm list packages -3 --user 10" -> ShellResult(0, installed)
                "pm disable-user --user 10 dev.example.app" -> ShellResult(0, "").also { disabled = true }
                "pm enable --user 10 dev.example.app" -> ShellResult(0, "").also { disabled = false }
                "pm list packages -d --user 10", "pm list packages -d --user 10 dev.example.app" ->
                    ShellResult(0, if (disabled) "package:dev.example.app\n" else "")
                "pm list packages -e --user 10 dev.example.app" -> ShellResult(0, if (disabled) "" else installed)
                else -> protectionResponse(command, app, 10)
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                tools.perform(DeviceTools.Action.DISABLE, app, 10)
                assertEquals("pm list packages -d --user 10 dev.example.app", server.commands.last())
                val apps = tools.tasks().apps
                assertEquals(listOf(app.copy(disabled = true), DeviceApp("dev.example.app.plus", true)), apps)
                tools.perform(DeviceTools.Action.ENABLE, apps.first(), 10)
                assertEquals("pm list packages -e --user 10 dev.example.app", server.commands.last())
                assertFalse(tools.tasks().apps.any { it.disabled })
            }
        }
    }

    private fun protectionResponse(command: String, app: DeviceApp, user: Int): ShellResult {
        val kind = if (app.thirdParty) "-3" else "-s"
        return when (command) {
            "pm list packages $kind -U --user $user ${app.name}" ->
                ShellResult(0, "package:${app.name} uid:${user * 100_000 + 10234}")
            "cmd package query-activities --components --user $user -a android.intent.action.MAIN -c android.intent.category.HOME" ->
                ShellResult(0, "vendor.desktop/.Main")
            "cmd package query-activities --components --user $user -a android.settings.SETTINGS" ->
                ShellResult(0, "vendor.preferences/.Settings")
            "cmd package query-services --components --user $user -a android.view.InputMethod" ->
                ShellResult(0, "vendor.ime/.Keyboard")
            "settings --user $user get secure enabled_accessibility_services" -> ShellResult(0, "vendor.reader/.Reader")
            else -> ShellResult(1, "SecurityException")
        }
    }

    @Test fun stateChangeRejectsSwitchedUsersProtectedAppsAndUnconfirmedResults() {
        FakeAdbd(command = { command ->
            when (command) {
                "am get-current-user" -> ShellResult(0, "0")
                "pm disable-user --user 0 dev.app" -> ShellResult(0, "Success")
                "pm list packages -d --user 0 dev.app" -> ShellResult(0, "package:dev.app.plus")
                else -> protectionResponse(command, DeviceApp("dev.app", true), 0)
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                val app = DeviceApp("dev.app", true)
                fun rejected(action: DeviceTools.Action, target: DeviceApp, user: Int) =
                    assertThrows(PushFailure::class.java) { tools.perform(action, target, user) }.code
                assertEquals("USER_CHANGED", rejected(DeviceTools.Action.DISABLE, app, 10))
                assertEquals("PROTECTED_APP", rejected(DeviceTools.Action.DISABLE, DeviceApp("com.android.systemui", false), 0))
                assertTrue(server.commands.all { it == "am get-current-user" })
                assertEquals("APP_STATE", rejected(DeviceTools.Action.DISABLE, app, 0))
                assertEquals("TOOL_REJECTED", rejected(DeviceTools.Action.ENABLE, app.copy(disabled = true), 0))
            }
        }
    }

    @Test fun preinstalledAppsCanBeDisabledAndRestoredButNotStoppedOrRemoved() {
        val app = DeviceApp("vendor.video", false)
        FakeAdbd(command = { command ->
            when (command) {
                "am get-current-user" -> ShellResult(0, "0")
                "pm disable-user --user 0 vendor.video", "pm enable --user 0 vendor.video" -> ShellResult(0, "")
                "pm list packages -d --user 0 vendor.video", "pm list packages -e --user 0 vendor.video" ->
                    ShellResult(0, "package:vendor.video")
                else -> protectionResponse(command, app, 0)
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                tools.perform(DeviceTools.Action.DISABLE, app, 0)
                tools.perform(DeviceTools.Action.ENABLE, app.copy(disabled = true), 0)
                listOf(DeviceTools.Action.STOP, DeviceTools.Action.RESTART, DeviceTools.Action.UNINSTALL).forEach { action ->
                    assertEquals("SYSTEM_APP", assertThrows(PushFailure::class.java) { tools.perform(action, app, 0) }.code)
                }
                assertFalse(server.commands.any { it.startsWith("pm uninstall") || it.startsWith("am force-stop") })
            }
        }
    }

    @Test fun protectionChecksRolesPrivilegedUidsAndMissingResults() {
        fun rejected(name: String, answer: (String) -> String? = { null }): String {
            val app = DeviceApp(name, false)
            return assertThrows(PushFailure::class.java) {
                AppProtection.check(app, 0) { command, _ -> answer(command) ?: protectionResponse(command, app, 0).output }
            }.code
        }
        for (name in listOf("vendor.desktop", "vendor.preferences", "vendor.ime", "vendor.reader",
            "com.android.settings", "com.google.android.tv.remote.service", "com.android.bluetooth", "dev.tvapkpush")) {
            assertEquals(name, "PROTECTED_APP", rejected(name))
        }
        assertEquals("PROTECTED_APP", rejected("vendor.core") { if (it.startsWith("pm ")) "package:vendor.core uid:1000" else null })
        assertEquals("APP_CHECK", rejected("vendor.video") { if (it.contains("HOME")) "Unknown command" else null })
        assertEquals("APP_CHECK", rejected("vendor.video") { if (it.startsWith("pm ")) "package:vendor.video.demo uid:10234" else null })
    }

    @Test fun advancedDisableRequiresExactPackageAndStillChecksUserIdentityAndDeviceResult() {
        val app = DeviceApp("vendor.remote.demo", false)
        var uid = 1000
        var deny = true
        val disable = "pm disable-user --user 0 ${app.name}"
        FakeAdbd(command = { command ->
            when (command) {
                "am get-current-user" -> ShellResult(0, "0")
                "pm list packages -s -U --user 0 ${app.name}" -> ShellResult(0, "package:${app.name} uid:$uid")
                disable -> if (deny) ShellResult(1, "SecurityException") else ShellResult(0, "")
                "pm list packages -d --user 0 ${app.name}" -> ShellResult(0, "package:${app.name}")
                else -> ShellResult(1, "")
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                fun reject(confirmation: String?, user: Int = 0) = assertThrows(PushFailure::class.java) {
                    tools.perform(DeviceTools.Action.DISABLE, app, user, confirmation)
                }.code
                assertEquals("PROTECTED_APP", reject(null))
                assertEquals("APP_CHECK", reject("vendor.remote"))
                assertEquals("USER_CHANGED", reject(app.name, 10))
                uid = 101000
                assertEquals("APP_CHECK", reject(app.name))
                assertFalse(disable in server.commands)
                uid = 1000
                assertEquals("TOOL_REJECTED", reject(app.name))
                deny = false
                tools.perform(DeviceTools.Action.DISABLE, app, 0, app.name)
                assertEquals("PROTECTED_APP", reject(null))
                assertEquals(2, server.commands.count { it == disable })
            }
        }
    }

    @Test fun restartResolvesLauncherAndChecksCurrentUser() {
        FakeAdbd(command = { command ->
            when {
                command == "am get-current-user" -> ShellResult(0, "10\n")
                command.startsWith("cmd package resolve-activity") -> ShellResult(0, "dev.example.app/.Main\n")
                else -> ShellResult(0, "")
            }
        }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                val tools = DeviceTools(adb)
                val app = DeviceApp("dev.example.app", true)
                assertThrows(PushFailure::class.java) { tools.perform(DeviceTools.Action.STOP, app, 0) }
                assertThrows(PushFailure::class.java) { tools.perform(DeviceTools.Action.UNINSTALL, app.copy(thirdParty = false), 10) }
                tools.perform(DeviceTools.Action.RESTART, app, 10)
                assertEquals("am start -S --user 10 -n 'dev.example.app/.Main'", server.commands.last())
                assertFalse(server.commands.any { it.startsWith("am force-stop") || it.startsWith("pm uninstall") })
            }
        }
    }

    @Test fun restartDoesNotStopAnAppWithoutLauncher() {
        FakeAdbd(command = { if (it.startsWith("am get")) ShellResult(0, "0") else ShellResult(0, "No activity found") }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                assertThrows(PushFailure::class.java) {
                    DeviceTools(adb).perform(DeviceTools.Action.RESTART, DeviceApp("dev.app", true), 0)
                }
                assertFalse(server.commands.any { it.startsWith("am start") || it.startsWith("am force-stop") })
            }
        }
    }
}
