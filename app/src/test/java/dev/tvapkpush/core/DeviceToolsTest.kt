package dev.tvapkpush.core

import dev.tvapkpush.adb.AdbSession
import dev.tvapkpush.adb.FakeAdbd
import dev.tvapkpush.adb.ShellResult
import dev.tvapkpush.adb.testSigner
import org.junit.Assert.*
import org.junit.Test

class DeviceToolsTest {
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
