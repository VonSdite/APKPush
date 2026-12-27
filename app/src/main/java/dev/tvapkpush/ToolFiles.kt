package dev.tvapkpush

import android.net.Uri
import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import dev.tvapkpush.adb.RemoteFile
import dev.tvapkpush.adb.RemoteFiles
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import dev.tvapkpush.core.TvDevice

internal class ToolFiles(private val ui: AppUi, private val link: ToolConnection) {
    private val storage = ToolStorage(ui.activity.applicationContext)
    private val device = link.device
    private val status = ui.label("")
    private val target get() = "${device.name} · ${device.address}"

    fun screenshot() = with(ui) {
        AppSheet.show(activity, "设备截屏", expanded = true, scrollBody = false) { body, dialog ->
            val options = if (wide) column() else body
            options.addView(label(target), margin(bottom = 12))
            val image = ImageView(activity).apply {
                contentDescription = "设备截图预览"
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = rounded()
            }
            if (!wide) body.addView(image, fill())
            options.addView(status, margin(12))
            var shot: ToolStorage.Screenshot? = null
            val save = button("保存到相册", true) {}
            val retry = button("重新截屏") {}
            fun enabled(ready: Boolean) {
                retry.isEnabled = ready
                save.isEnabled = ready && shot != null
                save.alpha = if (save.isEnabled) 1f else .4f
            }
            fun capture() {
                enabled(false)
                link.run("正在截屏…", { status.text = it }, { status.text = it; enabled(true) },
                    { adb, _ -> storage.preview(adb.screenshot()) }) {
                    shot = it
                    image.setImageBitmap(it.preview)
                    status.text = "${it.width} × ${it.height} · ${MainActivity.size(it.bytes.size.toLong())}"
                    enabled(true)
                }
            }
            retry.setOnClickListener { capture() }
            save.setOnClickListener {
                val current = shot ?: return@setOnClickListener
                enabled(false)
                link.run("正在保存…", { status.text = it }, { status.text = it; enabled(true) }, { _, token ->
                    storage.save("Screenshot-${System.currentTimeMillis()}.png", true, token) { it.write(current.bytes) }
                }) { path -> status.text = "已保存到 $path"; enabled(true) }
            }
            val actions = row()
            actions.addView(retry, weight())
            actions.addView(save, weight())
            options.addView(actions, margin(12))
            if (wide) panel(body, options, image)
            dialog.setOnDismissListener { if (link.busy) link.disconnect() }
            capture()
        }
    }

    fun browse(pick: (TvDevice, String) -> Unit) = with(ui) {
        AppSheet.show(activity, "文件传输", expanded = true, scrollBody = false) { body, dialog ->
            var folder = RemoteFiles.ROOT
            val path = label(folder, 14, AppPalette.INK, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.START
            }
            val list = ToolList(ui)
            val search = field("按文件名筛选")
            val up = button("上一级") {}
            val refresh = button("刷新") {}
            val upload = button("发送文件", true) {
                dialog.dismiss()
                pick(device, folder)
            }
            if (wide || activity.resources.configuration.fontScale > 1.3f) {
                listOf(up, refresh, upload).forEach { it.textSize = 13f; it.setPadding(dp(6), dp(8), dp(6), dp(8)) }
            }
            val controls = row()
            controls.addView(up)
            controls.addView(refresh)
            controls.addView(upload, weight().apply { marginStart = dp(8) })
            val options = column()
            options.addView(label(target).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            options.addView(path, margin(8))
            options.addView(controls, margin(8, 10))
            options.addView(searchBox(search, "清除文件筛选"))
            options.addView(status, margin(10, 6))
            panel(body, options, list.view)
            var files = emptyList<RemoteFile>()
            fun enabled(ready: Boolean) {
                up.isEnabled = ready && folder != RemoteFiles.ROOT
                up.alpha = if (up.isEnabled) 1f else .45f
                refresh.isEnabled = ready
                upload.isEnabled = ready
                list.view.isEnabled = ready
                search.isEnabled = ready
            }
            fun load(folderToRead: String) {
                enabled(false)
                link.run("正在读取目录…", { status.text = it }, { status.text = it; enabled(true) },
                    { adb, _ -> adb.listFiles(folderToRead) }) { result ->
                    folder = folderToRead
                    path.text = folder
                    files = result
                    enabled(true)
                    search.setText("")
                }
            }
            fun download(file: RemoteFile, remotePath: String) {
                if (file.size > RemoteFiles.LIMIT) { toast("文件超过 2 GiB"); return }
                AppSheet.confirm(activity, "接收到本机？", "$target\n$remotePath\n${MainActivity.size(file.size)} · 保存到 Download/APK Push", "接收文件") {
                    enabled(false)
                    link.run("正在接收…", { status.text = it }, { status.text = it; enabled(true) }, { adb, token ->
                        storage.save(file.name, false, token) { output ->
                            adb.pullFile(remotePath, output, file.size, progress(token, file.size))
                        }
                    }) { saved ->
                        enabled(true)
                        status.text = "已保存到 $saved"
                    }
                }
            }
            watch(search) {
                val query = search.text.toString().trim()
                val matches = files.filter { it.name.contains(query, true) }
                list.replace(matches.map { file ->
                    ToolItem(file.name, if (file.directory) "文件夹  ›" else MainActivity.size(file.size)) {
                        try {
                            val child = RemoteFiles.child(folder, file.name)
                            if (file.directory) load(child) else download(file, child)
                        } catch (error: PushFailure) { status.text = error.userMessage }
                    }
                })
                status.text = if (matches.isEmpty()) "未找到可读取的文件" else "${matches.size} 项 · 点击文件接收到本机"
            }
            up.setOnClickListener { load(folder.substringBeforeLast('/')) }
            refresh.setOnClickListener { load(folder) }
            dialog.setOnDismissListener { if (link.busy) link.disconnect() }
            load(folder)
        }
    }

    fun confirmUpload(folder: String, uri: Uri) = with(ui) {
        AppSheet.show(activity, "发送到设备") { body, dialog ->
            AppSheet.message(body, "$target\n$folder")
            val name = field("文件名")
            body.addView(name)
            body.addView(status, margin(10))
            var selection: ToolStorage.Selection? = null
            val send = AppSheet.action(body, "确认发送", primary = true) {}.apply { isEnabled = false }
            status.text = "正在读取文件信息…"
            Thread({
                val result = runCatching { storage.describe(uri) }
                activity.runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    val file = result.getOrNull()
                    if (file == null) status.text = "无法读取文件，请重新选择"
                    else if ((file.size ?: 0L) > RemoteFiles.LIMIT) status.text = "文件超过 2 GiB"
                    else {
                        selection = file
                        name.setText(file.name)
                        status.text = (file.size?.let { MainActivity.size(it) + " · " } ?: "") + "保留设备已有的同名文件"
                        send.isEnabled = true
                    }
                }
            }, "tool-file-info").start()
            send.setOnClickListener {
                val file = selection ?: return@setOnClickListener
                val value = name.text.toString().trim()
                val remote = try { RemoteFiles.child(folder, value) } catch (error: PushFailure) {
                    name.error = error.userMessage
                    return@setOnClickListener
                }
                name.isEnabled = false
                send.isEnabled = false
                link.run("正在发送…", { status.text = it }, {
                    status.text = it
                    send.isEnabled = true
                    name.isEnabled = true
                }, { adb, token ->
                    storage.read(uri, token) { input ->
                        adb.uploadFile(folder, value, input, file.size, progress(token, file.size))
                    }
                }) {
                    status.text = "已发送到 $remote"
                    send.visibility = View.GONE
                }
            }
            AppSheet.action(body, "关闭") { dialog.dismiss() }
            dialog.setOnDismissListener { if (link.busy) link.disconnect() }
        }
    }

    private fun progress(token: JobControl, total: Long?): (Long) -> Unit {
        var last = 0L
        return { bytes ->
            token.check()
            val now = SystemClock.elapsedRealtime()
            if (now - last >= 150) {
                last = now
                val message = MainActivity.size(bytes) + if (total != null && total > 0) " · ${bytes * 100 / total}%" else ""
                ui.activity.runOnUiThread { if (!token.cancelled && link.busy) status.text = message }
            }
        }
    }
}
