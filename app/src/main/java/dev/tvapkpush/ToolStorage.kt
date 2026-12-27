package dev.tvapkpush

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import dev.tvapkpush.adb.RemoteFiles
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import java.io.InputStream
import java.io.OutputStream

internal class ToolStorage(context: Context) {
    private val resolver = context.contentResolver

    data class Selection(val name: String, val size: Long?)
    data class Screenshot(val bytes: ByteArray, val preview: Bitmap, val width: Int, val height: Int)

    fun preview(bytes: ByteArray): Screenshot {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val width = options.outWidth
        val height = options.outHeight
        if (options.outMimeType != "image/png" || width !in 1..32768 || height !in 1..32768) {
            throw PushFailure("SCREENSHOT", "未收到有效截图，请检查设备截屏权限")
        }
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(width, height) / options.inSampleSize > 1600) options.inSampleSize *= 2
        val preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw PushFailure("SCREENSHOT", "截图数据无法解码")
        return Screenshot(bytes, preview, width, height)
    }

    fun describe(uri: Uri): Selection {
        if (uri.scheme != "content") throw PushFailure("FILE_URI", "请选择可读取的文件")
        val cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        try {
            if (cursor != null && cursor.moveToFirst()) {
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                return Selection(if (name >= 0) cursor.getString(name) ?: "file" else "file",
                    if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size).takeIf { it >= 0 } else null)
            }
        } finally { cursor?.close() }
        return Selection("file", null)
    }

    fun read(uri: Uri, control: JobControl, transfer: (InputStream) -> Unit) {
        val stream = resolver.openInputStream(uri) ?: throw PushFailure("FILE_READ", "无法读取所选文件")
        stream.use {
            control.attach(stream)
            try { transfer(stream) } finally { control.detach(stream) }
        }
    }

    fun save(name: String, picture: Boolean, control: JobControl, write: (OutputStream) -> Unit): String {
        RemoteFiles.child(RemoteFiles.ROOT, name)
        val folder = (if (picture) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/APK Push/"
        val collection = if (picture) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val mime = if (picture) "image/png" else MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        val uri = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw PushFailure("FILE_STORAGE", "本机无法创建文件，请检查存储空间")
        try {
            val stream = resolver.openOutputStream(uri, "wt") ?: throw PushFailure("FILE_STORAGE", "本机无法写入文件")
            stream.use {
                control.attach(stream)
                try { write(stream) } finally { control.detach(stream) }
            }
            control.check()
            val published = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            if (published != 1) throw PushFailure("FILE_STORAGE", "本机未能保存文件")
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        val actual = runCatching { describe(uri).name }.getOrDefault(name)
        return folder + actual
    }
}
