package dev.tvapkpush.adb

import dev.tvapkpush.core.PushFailure
import org.junit.Assert.*
import org.junit.Test

class ManualCommandTest {
    @Test fun preservesShellSyntaxAndRecognizesAdbPrefixes() {
        val shell = "echo 'two words' | wc -c"
        assertEquals(shell, ManualCommand.parse(shell))
        assertEquals(shell, ManualCommand.parse(" adb shell  $shell "))
        assertEquals(shell, ManualCommand.parse("adb.exe\tshell $shell"))
        assertEquals("logcat -d -t 10", ManualCommand.parse("adb logcat -d -t 10"))
        assertEquals("logcat -d -t 100", ManualCommand.parse("adb logcat"))
    }

    @Test fun rejectsHostOperationsEmptyMultilineAndOversizedCommands() {
        for (invalid in listOf("", "adb", "adb shell", "adb connect 127.0.0.1", "adb -s other shell id",
            "adb install x.apk", "adb shell echo a\necho b", "echo\u0000", "测".repeat(1301))) {
            assertThrows(PushFailure::class.java) { ManualCommand.parse(invalid) }
        }
    }

    @Test fun twoCommandsShareAuthorizedTransportAndKeepExitCodes() {
        FakeAdbd(authorize = true, command = { if (it == "false") ShellResult(1, "") else ShellResult(0, "fixture\n") }).use { server ->
            AdbSession(testSigner()).use { session ->
                session.connect("127.0.0.1", server.port) {}
                assertEquals(1, session.shell(ManualCommand.parse("adb shell false")).exitCode)
                assertEquals("fixture\n", session.shell(ManualCommand.parse("getprop ro.product.model")).output)
                assertEquals(listOf("false", "getprop ro.product.model"), server.commands)
            }
        }
    }
}
