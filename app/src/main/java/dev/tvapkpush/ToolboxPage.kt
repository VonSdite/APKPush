package dev.tvapkpush

import android.app.Activity
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.tvapkpush.core.DeviceSummary
import dev.tvapkpush.core.TvDevice

internal class ToolboxPage(
    activity: Activity,
    chooseDevice: () -> Unit,
    private val pickFile: (TvDevice, String) -> Unit,
) {
    private val ui = AppUi(activity)
    val view = FrameLayout(activity)
    private val deviceCard = DeviceCard(ui, chooseDevice)
    private val toolRows = mutableListOf<Pair<View, View>>()
    private var connection: DeviceConnection? = null
    private var console: CommandConsole? = null
    private var blocked = false

    init {
        with(ui) {
            val content = column().apply { setPadding(dp(24), dp(12), dp(24), dp(16)) }
            val scroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(content, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels, dp(if (wide) 760 else 560)), -2, Gravity.CENTER_HORIZONTAL))
            }
            view.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            content.addView(header("工具箱", "工具箱帮助", UiIcon.Kind.HELP) { help() }, margin(bottom = 12))

            val card = deviceCard.view
            val toolGroups = if (wide) column() else content
            if (wide) {
                val workspace = row().apply { gravity = Gravity.TOP }
                workspace.addView(card, weight().apply { marginEnd = dp(16) })
                workspace.addView(toolGroups, weight())
                content.addView(workspace)
            } else content.addView(card)

            fun group() = column().apply {
                background = rounded(AppPalette.SURFACE, 18)
                clipToOutline = true
                toolGroups.addView(this, margin(top = if (wide && toolGroups.childCount == 0) 0 else 12))
            }
            fun tool(group: LinearLayout, title: String, kind: UiIcon.Kind, tint: Int, hint: String = "",
                     open: (DeviceConnection) -> Unit) {
                separator(group, 58)
                val line = row().apply {
                    minimumHeight = dp(50)
                    setPadding(dp(14), dp(9), dp(14), dp(9))
                    background = ripple(radius = 0)
                    contentDescription = title
                    setOnClickListener { activeConnection()?.let(open) }
                }
                line.addView(tile(kind, tint))
                line.addView(label(title, 16, AppPalette.INK), weight().apply { marginStart = dp(14) })
                if (hint.isNotEmpty() && !wide && activity.resources.configuration.let {
                    it.screenWidthDp >= 360 && it.fontScale <= 1.2f
                }) line.addView(label(hint, 13), margin().apply { width = -2; marginEnd = dp(6) })
                val arrow = icon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY)
                line.addView(arrow, LinearLayout.LayoutParams(dp(14), dp(14)))
                toolRows.add(line to arrow)
                group.addView(line)
            }
            val common = group()
            tool(common, "遥控器", UiIcon.Kind.REMOTE, 0xFF343438.toInt()) { RemotePanel(ui, it).show() }
            tool(common, "设备截屏", UiIcon.Kind.CAMERA, 0xFF5856D6.toInt()) { ToolFiles(ui, it).screenshot() }
            tool(common, "文件传输", UiIcon.Kind.FOLDER, 0xFF1686EC.toInt(), "上传与下载") { ToolFiles(ui, it).browse(pickFile) }
            val management = group()
            tool(management, "应用管理", UiIcon.Kind.APPS, AppPalette.BLUE, "启用与禁用") { TaskBrowser(ui, it).show(false) }
            tool(management, "进程管理", UiIcon.Kind.PROCESS, 0xFF25A76A.toInt()) { TaskBrowser(ui, it).show(true) }
            val advanced = group()
            tool(advanced, "设备信息", UiIcon.Kind.INFO, 0xFF788391.toInt()) { deviceInfo(it) }
            tool(advanced, "实时日志", UiIcon.Kind.LOGS, 0xFFED8B16.toInt()) { LogViewer(ui, it).show() }
            tool(advanced, "手动命令", UiIcon.Kind.TERMINAL, 0xFF343438.toInt()) { console?.show() }
            tool(advanced, "重启设备", UiIcon.Kind.POWER, AppPalette.DANGER, open = ::reboot)
        }
        bind(null, false)
    }

    private fun activeConnection() = connection?.takeIf { !blocked && it.connected && !it.busy }

    private fun help() {
        AppSheet.show(ui.activity, "工具箱帮助") { body, _ ->
            AppSheet.message(body, "点击设备名称打开列表，点设备行直接连接。需要搜索时点“扫描设备”。首次使用时请在目标设备上允许调试授权。显示“已连接”后即可使用工具。")
            AppSheet.message(body, "遥控器可控制方向、音量和媒体播放。设备信息可查看系统版本、架构、分辨率和可用空间。")
            AppSheet.message(body, "截图可保存到手机相册。文件传输中，进入目标文件夹后点“从本机上传文件”，可多选。点设备上的文件可下载到本机 Download/APK Push。")
            AppSheet.message(body, "“全部应用”包含预装应用。高级禁用需要确认完整包名。禁用关键组件可能导致设备失去控制，只有仍能连接时才能通过“已禁用”恢复。")
            AppSheet.message(body, "实时日志可暂停、筛选和复制。手动命令支持单行 Shell 和 adb shell 指令，历史记录仅在当前设备页面保留。切换标签时保持连接。")
        }
    }

    fun bind(link: DeviceConnection?, pushing: Boolean) {
        blocked = pushing
        if (connection !== link) {
            connection = link
            console = link?.let { CommandConsole(ui, it) }
        }
        deviceCard.bind(link, blocked)
        val enabled = activeConnection() != null
        toolRows.forEach { (line, arrow) ->
            line.isEnabled = enabled
            line.isClickable = enabled
            line.isFocusable = enabled
            line.alpha = if (enabled) 1f else .5f
            arrow.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun deviceInfo(link: DeviceConnection) = with(ui) {
        AppSheet.show(activity, "设备信息") { body, dialog ->
            body.addView(label("${link.device.name} · ${link.device.address}"), margin(bottom = 12))
            val details = column()
            body.addView(details)
            val status = label("")
            body.addView(status)
            val actions = row()
            val refresh = button("刷新") {}
            val copyInfo = button("复制信息") {}.apply { isEnabled = false }
            actions.addView(refresh, weight())
            actions.addView(copyInfo, weight())
            body.addView(actions, margin(8))

            fun capacity(value: DeviceSummary.Capacity?) = value?.let {
                val total = MainActivity.size(it.total)
                it.available?.let { bytes -> "可用 ${MainActivity.size(bytes)} / $total" } ?: "总计 $total"
            }
            fun load() {
                refresh.isEnabled = false
                status.visibility = View.VISIBLE
                link.run("正在读取设备信息…", { status.text = it }, { status.text = it },
                    { adb, _ -> DeviceSummary.read(adb) }) { data ->
                    status.visibility = View.GONE
                    val system = listOfNotNull(data.release?.let { "Android $it" }, data.sdk?.let { "API $it" })
                    val rows = arrayOf(
                        "制造商" to (data.manufacturer ?: "未知"),
                        "型号" to (data.model ?: "未知"),
                        "系统版本" to system.joinToString(" · ").ifEmpty { "未知" },
                        "CPU 架构" to (data.abi?.replace(",", "、") ?: "未知"),
                        "分辨率" to (data.display?.replace("x", " × ") ?: "未知"),
                        "运行内存" to (capacity(data.memory) ?: "未知"),
                        "数据分区" to (capacity(data.storage) ?: "未知"),
                    )
                    details.removeAllViews()
                    AppSheet.details(details, *rows)
                    copyInfo.setOnClickListener { copy(rows.joinToString("\n") { "${it.first}　${it.second}" }) }
                    copyInfo.isEnabled = true
                    refresh.isEnabled = true
                }
            }
            refresh.setOnClickListener { load() }
            dialog.setOnDismissListener { link.cancelTask() }
            load()
        }
    }

    private fun reboot(link: DeviceConnection) {
        val target = link.device
        AppSheet.confirm(ui.activity, "重启设备？", "${target.name} · ${target.address}\n设备上的应用将关闭，未保存的内容可能丢失。", "确认重启", true) {
            if (activeConnection() !== link) return@confirm ui.toast("请重新连接目标设备")
            link.run("正在请求重启…", task = { adb, _ -> adb.reboot() }) {
                link.disconnect("已发送重启请求，请等待设备重新上线")
            }
        }
    }

    fun receiveSelection(files: List<Uri>, folder: String, deviceId: String, address: String) {
        val link = connection
        if (link == null || link.device.id != deviceId || link.device.address != address || blocked || link.working) {
            ui.toast("设备已变化或正忙，请重新选择文件")
            return
        }
        fun browse() {
            if (activeConnection() === link) ToolFiles(ui, link).browse(pickFile, folder)
        }
        if (files.isEmpty()) browse() else ToolUpload(ui, link).show(folder, files, ::browse)
    }
}
