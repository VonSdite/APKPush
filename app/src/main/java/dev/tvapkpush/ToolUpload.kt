package dev.tvapkpush

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.ProgressBar
import dev.tvapkpush.adb.RemoteFiles
import dev.tvapkpush.core.PushFailure

internal fun Intent.toolFileUris(): List<Uri> = buildSet {
    data?.let(::add)
    clipData?.let { clip ->
        for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
    }
}.toList()

internal class ToolUpload(private val ui: AppUi, private val link: DeviceConnection) {
    private val storage = ToolStorage(ui.activity.applicationContext)

    fun show(folder: String, uris: List<Uri>, browse: () -> Unit) = with(ui) {
        AppSheet.show(activity, "上传到设备", expanded = false, grouped = true) { body, dialog ->
            val destination = insetGroup().apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
            destination.addView(label("${link.device.name} · ${link.device.address}"))
            destination.addView(label(folder, 16, AppPalette.INK, true), margin(6))
            body.addView(destination, margin(8, 16))

            val single = uris.size == 1
            body.addView(label(if (single) "设备上的文件名" else "来自本机 · ${uris.size} 个文件"), margin(bottom = 8))
            val name = field("文件名").apply {
                background = rounded(Color.WHITE, 12)
                isEnabled = false
            }
            val preview = label("", 14, AppPalette.INK)
            body.addView(if (single) name else preview)
            val status = label("正在读取本机文件…")
            body.addView(status, margin(12))
            val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                visibility = View.GONE
            }
            body.addView(bar, margin(10))
            val send = button("确认上传", true) {}.apply { minimumHeight = dp(48) }
            body.addView(send, margin(16))
            val back = button("返回设备目录") {}
            body.addView(back, margin(4))
            fun ready(enabled: Boolean) {
                send.isEnabled = enabled
                send.alpha = if (enabled) 1f else .4f
                name.isEnabled = single && enabled
            }
            ready(false)
            var files = emptyList<ToolStorage.Selection>()
            val metadata = Thread({
                val result = runCatching {
                    uris.map { uri ->
                        if (Thread.currentThread().isInterrupted) return@Thread
                        storage.describe(uri).also {
                            if ((it.size ?: 0L) > RemoteFiles.LIMIT) throw PushFailure("FILE_SIZE", "${it.name} 超过 2 GiB")
                        }
                    }
                }
                activity.runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    files = result.getOrElse {
                        status.text = (it as? PushFailure)?.userMessage ?: "无法读取本机文件，请重新选择"
                        return@runOnUiThread
                    }
                    if (single) name.setText(files.first().name)
                    else preview.text = files.take(4).joinToString("\n") { it.name } +
                        if (files.size > 4) "\n… 另有 ${files.size - 4} 个文件" else ""
                    val size = if (files.all { it.size != null }) MainActivity.size(files.sumOf { it.size ?: 0 }) + " · " else ""
                    status.text = size + if (single) "不会覆盖同名文件" else "同名文件自动跳过"
                    if (!link.connected) send.text = "连接并上传"
                    ready(true)
                }
            }, "tool-file-info")
            metadata.start()
            back.setOnClickListener {
                metadata.interrupt()
                dialog.setOnDismissListener(null)
                dialog.dismiss()
                browse()
            }

            var next = 0
            val skipped = mutableListOf<String>()
            send.setOnClickListener {
                val names = if (single) listOf(name.text.toString().trim()) else files.map { it.name }
                try {
                    names.forEach { RemoteFiles.child(folder, it) }
                } catch (error: PushFailure) {
                    if (single) name.error = error.userMessage else status.text = error.userMessage
                    return@setOnClickListener
                }
                ready(false)
                back.visibility = View.GONE
                bar.visibility = View.VISIBLE
                send.text = "正在上传…"
                link.run("正在上传…", { status.text = it }, {
                    status.text = it
                    send.text = if (link.connected) "重试上传" else "连接并上传"
                    back.visibility = View.VISIBLE
                    bar.visibility = View.GONE
                    ready(true)
                }, { adb, token ->
                    while (next < files.size) {
                        token.check()
                        val index = next
                        val size = files[index].size
                        var last = 0L
                        try {
                            storage.read(uris[index], token) { input ->
                                adb.uploadFile(folder, names[index], input, size) { bytes ->
                                    token.check()
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - last >= 150) {
                                        last = now
                                        activity.runOnUiThread {
                                            if (token.cancelled || !link.working || !dialog.isShowing) return@runOnUiThread
                                            val fraction = if (size != null && size > 0) bytes.toDouble() / size else 0.0
                                            bar.progress = ((index + fraction) * 1000 / files.size).toInt()
                                            status.text = "${index + 1}/${files.size} · ${names[index]} · ${MainActivity.size(bytes)}"
                                        }
                                    }
                                }
                            }
                        } catch (error: PushFailure) {
                            if (single || error.code != "FILE_EXISTS") throw error
                            skipped.add(names[index])
                        }
                        next++
                    }
                }, reconnect = true) {
                    bar.progress = bar.max
                    status.text = if (single) "已上传到 ${RemoteFiles.child(folder, names.single())}"
                        else "已上传 ${files.size - skipped.size} 个文件" +
                            if (skipped.isEmpty()) "" else "\n跳过 ${skipped.size} 个同名文件：${skipped.joinToString("、")}"
                    send.visibility = View.GONE
                    back.visibility = View.VISIBLE
                }
            }
            dialog.setOnDismissListener { metadata.interrupt(); link.cancelTask() }
        }
    }
}
