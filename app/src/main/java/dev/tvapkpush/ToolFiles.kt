package dev.tvapkpush

import android.graphics.Color
import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import dev.tvapkpush.adb.RemoteFile
import dev.tvapkpush.adb.RemoteFiles
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import dev.tvapkpush.core.TvDevice

internal class ToolFiles(private val ui: AppUi, private val link: DeviceConnection) {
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
            dialog.setOnDismissListener { link.cancelTask() }
            capture()
        }
    }

    fun browse(pick: (TvDevice, String) -> Unit, start: String = RemoteFiles.ROOT) = with(ui) {
        AppSheet.show(activity, "文件传输", expanded = true, scrollBody = false, grouped = true) { body, dialog ->
            var folder = start
            val path = label(folder, 15, AppPalette.INK, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.START
            }
            val list = ToolList(ui)
            val search = field("搜索当前文件夹")
            val up = iconButton(UiIcon.Kind.CHEVRON, "上一级") {}.apply { rotation = 180f }
            val refresh = iconButton(UiIcon.Kind.RETRY, "刷新目录") {}
            val upload = button("从本机上传文件", true) {
                dialog.dismiss()
                pick(device, folder)
            }.apply {
                minimumHeight = dp(50)
                textSize = 16f
                setCompoundDrawablesRelative(UiIcon(UiIcon.Kind.UPLOAD, Color.WHITE).apply {
                    setBounds(0, 0, dp(22), dp(22))
                }, null, null, null)
                setPadding(dp(18), dp(12), dp(40), dp(12))
            }
            val controls = row()
            controls.addView(up, LinearLayout.LayoutParams(dp(44), dp(44)))
            val destination = column()
            destination.addView(label(device.name, 12).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            destination.addView(path, margin(3))
            controls.addView(destination, weight())
            controls.addView(refresh, LinearLayout.LayoutParams(dp(44), dp(44)))
            val options = column()
            options.addView(controls, margin(4, 10))
            options.addView(searchBox(search, "清除文件筛选").apply { background = rounded(Color.WHITE, 12) })
            options.addView(status, margin(10, 8).apply { marginStart = dp(10) })
            if (wide) options.addView(upload, margin(8))
            panel(body, options, list.view)
            if (!wide) body.addView(upload, margin(14))
            var files = emptyList<RemoteFile>()
            fun enabled(ready: Boolean) {
                up.isEnabled = ready && folder != RemoteFiles.ROOT
                up.visibility = if (folder == RemoteFiles.ROOT) View.GONE else View.VISIBLE
                refresh.isEnabled = ready
                upload.isEnabled = ready
                upload.alpha = if (ready) 1f else .45f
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
                AppSheet.confirm(activity, "下载到本机？", "$target\n$remotePath\n${MainActivity.size(file.size)} · 保存到 Download/APK Push", "确认下载") {
                    enabled(false)
                    link.run("正在下载…", { status.text = it }, { status.text = it; enabled(true) }, { adb, token ->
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
                val matches = if (query.isEmpty()) files else files.filter { it.name.contains(query, true) }
                list.replace(matches.toolRows { file ->
                    ToolItem(file.name, if (file.directory) "" else MainActivity.size(file.size),
                        if (file.directory) UiIcon.Kind.FOLDER else UiIcon.Kind.FILE) {
                        try {
                            val child = RemoteFiles.child(folder, file.name)
                            if (file.directory) load(child) else download(file, child)
                        } catch (error: PushFailure) { status.text = error.userMessage }
                    }
                })
                status.text = when {
                    matches.isEmpty() && query.isEmpty() -> "文件夹为空，可从本机上传"
                    matches.isEmpty() -> "没有匹配的文件"
                    else -> "设备文件 · ${matches.size} 项"
                }
            }
            up.setOnClickListener { load(folder.substringBeforeLast('/')) }
            refresh.setOnClickListener { load(folder) }
            dialog.setOnDismissListener { link.cancelTask() }
            load(folder)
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
