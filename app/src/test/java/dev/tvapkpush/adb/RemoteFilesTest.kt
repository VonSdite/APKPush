package dev.tvapkpush.adb

import dev.tvapkpush.core.PushFailure
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RemoteFilesTest {
    @Test fun onlySinglePathComponentsAreAllowed() {
        for (invalid in listOf("..", ".", "a/b", "x\\y", "", "a\u0000", "a\nb", "a".repeat(256))) {
            assertThrows(PushFailure::class.java) { RemoteFiles.child("/sdcard", invalid) }
        }
        assertThrows(PushFailure::class.java) { RemoteFiles.path("/sdcard/../data") }
        assertThrows(PushFailure::class.java) { RemoteFiles.path("/data/local/tmp") }
        assertEquals("/sdcard/Download/文件 1.txt", RemoteFiles.child("/sdcard/Download", "文件 1.txt"))
        assertEquals("'a'\"'\"'b'", RemoteFiles.quote("a'b"))
    }

    @Test fun listingSortsDirectoriesAndExcludesLinksAndParents() {
        fun entry(mode: Int, size: Int, name: String): ByteArray {
            val data = name.toByteArray()
            return AdbSession.syncHeader("DENT", mode) + ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(size).putInt(0).putInt(data.size).array() + data
        }
        val data = entry(0x81b6, -1, "大文件") + entry(0x4000, 0, "..") +
            entry(0xa000, 0, "link") + entry(0x41ff, 0, "Download") + AdbSession.syncHeader("DONE", 0) + ByteArray(12)
        assertEquals(listOf(RemoteFile("Download", true, 0), RemoteFile("大文件", false, 4294967295L)),
            RemoteFiles.list(data.inputStream()))
        val folders = entry(0x4000, 0, ".hidden") + entry(0x4000, 0, "Android") +
            entry(0x4000, 0, "Documents") + data
        assertEquals(listOf("Download", "Documents", "Android", ".hidden", "大文件"),
            RemoteFiles.list(folders.inputStream(), atRoot = true).map { it.name })
        assertEquals("Android", RemoteFiles.list(folders.inputStream()).first().name)
    }

    @Test fun receiveChecksChunkBoundariesAndFinalLength() {
        val raw = byteArrayOf(0, 13, 10, -1)
        val data = AdbSession.syncHeader("DATA", raw.size) + raw + AdbSession.syncHeader("DONE", 0)
        val out = ByteArrayOutputStream()
        RemoteFiles.receive(data.inputStream(), out, 4) { assertEquals(4L, it) }
        assertArrayEquals(raw, out.toByteArray())
        for (size in listOf(3L, 5L, RemoteFiles.LIMIT + 1)) {
            assertThrows(PushFailure::class.java) { RemoteFiles.receive(data.inputStream(), out, size) {} }
        }
        assertThrows(PushFailure::class.java) {
            RemoteFiles.receive(AdbSession.syncHeader("DATA", 65537).inputStream(), out, 65537) {}
        }
        assertThrows(PushFailure::class.java) {
            RemoteFiles.receive((AdbSession.syncHeader("FAIL", 6) + "denied".toByteArray()).inputStream(), out, 0) {}
        }
    }

    @Test fun screenshotLogsAndRebootUseSeparateAdbServices() {
        FakeAdbd().use { server ->
            server.screenshot = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, -1)
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                assertArrayEquals(server.screenshot, adb.screenshot())
                val logs = StringBuilder()
                adb.logs { logs.append(it) }
                assertEquals("sample log\n", logs.toString())
                adb.reboot()
            }
            assertEquals(listOf("exec:screencap -p", "exec:logcat -v threadtime -T 100", "reboot:"), server.services)
        }
    }

    @Test fun uploadUsesTemporaryFileAndDoesNotOverwrite() {
        val data = ByteArray(4098) { it.toByte() }
        FakeAdbd().use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                adb.uploadFile("/sdcard/Download", "photo.png", data.inputStream(), null) {}
            }
            assertArrayEquals(data, server.uploaded.toByteArray())
            assertTrue(server.paths.single().contains(".part,"))
            assertTrue(server.commands.last().startsWith("mv -n "))
        }
        FakeAdbd(command = { ShellResult(1, "") }).use { server ->
            AdbSession(testSigner()).use { adb ->
                adb.connect("127.0.0.1", server.port) {}
                assertThrows(PushFailure::class.java) {
                    adb.uploadFile("/sdcard", "existing", data.inputStream(), 4098L) {}
                }
                assertTrue(server.paths.isEmpty())
            }
        }
    }
}
