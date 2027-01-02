package dev.tvapkpush.adb

import dev.tvapkpush.core.PushFailure
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class RemoteFile(val name: String, val directory: Boolean, val size: Long)

internal object RemoteFiles {
    const val ROOT = "/sdcard"
    const val LIMIT = 2L * 1024 * 1024 * 1024

    private fun validName(name: String) = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it.isISOControl() || it == '/' || it == '\\' } && name.toByteArray().size <= 255

    fun path(value: String): String {
        if (value == ROOT) return value
        if (!value.startsWith("$ROOT/") || value.toByteArray().size > 1000 ||
            !value.removePrefix("$ROOT/").split('/').all(::validName)) {
            throw PushFailure("FILE_PATH", "设备路径无效或过长")
        }
        return value
    }

    fun child(folder: String, name: String): String {
        if (!validName(name)) throw PushFailure("FILE_NAME", "文件名无效，请使用不含路径的文件名")
        return path("$folder/$name")
    }

    fun quote(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"

    private fun header(input: InputStream): Pair<String, Int> {
        val data = AdbPacket.readExactly(input, 8)
        val type = String(data, 0, 4, Charsets.US_ASCII)
        val value = ByteBuffer.wrap(data, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (type == "FAIL") {
            val reason = if (value in 1..8192) AdbPacket.readExactly(input, value).toString(Charsets.UTF_8).take(200) else ""
            throw PushFailure("FILE_REJECTED", "设备拒绝读取文件，请检查路径和权限\n$reason")
        }
        return type to value
    }

    private val commonFolders = listOf("Download", "Documents", "Pictures", "DCIM", "Movies", "Music")

    fun list(input: InputStream, atRoot: Boolean = false): List<RemoteFile> {
        val files = mutableListOf<RemoteFile>()
        while (true) {
            val (type, mode) = header(input)
            val fields = ByteBuffer.wrap(AdbPacket.readExactly(input, 12)).order(ByteOrder.LITTLE_ENDIAN)
            if (type == "DONE") break
            val length = fields.getInt(8)
            if (type != "DENT" || length !in 1..255 || files.size >= 20_000) {
                throw PushFailure("FILE_LIST", "目录过大或目录数据无效")
            }
            val name = AdbPacket.readExactly(input, length).toString(Charsets.UTF_8)
            val kind = mode and 0xf000
            if (validName(name) && (kind == 0x4000 || kind == 0x8000)) {
                files.add(RemoteFile(name, kind == 0x4000, fields.int.toLong() and 0xffffffffL))
            }
        }
        return files.sortedWith(compareByDescending<RemoteFile> { it.directory }.thenBy {
            if (!atRoot || !it.directory) 0
            else commonFolders.indexOf(it.name).takeIf { index -> index >= 0 } ?: commonFolders.size
        }.thenBy { it.name.startsWith('.') }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun receive(input: InputStream, output: OutputStream, expected: Long, progress: (Long) -> Unit) {
        if (expected !in 0..LIMIT) throw PushFailure("FILE_SIZE", "文件超过 2 GiB")
        var count = 0L
        while (true) {
            val (type, length) = header(input)
            if (type == "DONE" && count == expected) return
            if (type != "DATA" || length !in 1..65536 || count + length > expected) {
                throw PushFailure("FILE_CHANGED", "文件大小已变化或传输数据无效，请刷新目录")
            }
            output.write(AdbPacket.readExactly(input, length))
            count += length
            progress(count)
        }
    }
}
