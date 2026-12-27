package dev.tvapkpush

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.tvapkpush.core.TvDevice

internal class ToolboxPage(
    activity: Activity,
    private val chooseDevice: () -> Unit,
    private val pickFile: (TvDevice, String) -> Unit,
) {
    private val ui = AppUi(activity)
    val view = FrameLayout(activity)
    private val name = ui.label("", 18, AppPalette.INK, true)
    private val address = ui.label("")
    private val state = ui.label("")
    private val selector = ui.row()
    private val toolRows = mutableListOf<View>()
    private val toggle = ui.button("连接", primary = true) { toggleConnection() }
    private var connection: ToolConnection? = null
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

            val card = column().apply {
                background = rounded(AppPalette.SURFACE, 22)
                setPadding(dp(16), dp(10), dp(16), dp(8))
            }
            selector.apply {
                background = ripple()
                isFocusable = true
                setOnClickListener { chooseDevice() }
                minimumHeight = dp(60)
            }
            selector.addView(icon(UiIcon.Kind.DEVICES, AppPalette.INK).apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = rounded(Color.WHITE, 14)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            val info = column()
            name.maxLines = 2
            name.ellipsize = TextUtils.TruncateAt.END
            info.addView(name)
            info.addView(address, margin(5))
            selector.addView(info, weight().apply { marginStart = dp(14); marginEnd = dp(10) })
            selector.addView(icon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY), LinearLayout.LayoutParams(dp(16), dp(16)))
            card.addView(selector)
            card.addView(View(activity).apply { setBackgroundColor(AppPalette.LINE) }, margin(6, 6).apply { height = 1 })
            val controls = row()
            controls.addView(state, weight().apply { marginEnd = dp(10) })
            controls.addView(toggle)
            card.addView(controls)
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
                toolGroups.addView(this, margin(top = if (wide && toolGroups.childCount == 0) 0 else 16))
            }
            fun tool(group: LinearLayout, title: String, kind: UiIcon.Kind, open: (ToolConnection) -> Unit) {
                if (group.childCount > 0) group.addView(View(activity).apply {
                    setBackgroundColor(AppPalette.LINE)
                }, margin().apply { height = 1; marginStart = dp(52) })
                val line = row().apply {
                    minimumHeight = dp(54)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    background = ripple(radius = 0)
                    isFocusable = true
                    contentDescription = title
                    setOnClickListener { connection?.let(open) ?: chooseDevice() }
                }
                line.addView(icon(kind, AppPalette.BLUE), LinearLayout.LayoutParams(dp(22), dp(22)))
                line.addView(label(title, 16, AppPalette.INK), weight().apply { marginStart = dp(14) })
                line.addView(icon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY), LinearLayout.LayoutParams(dp(14), dp(14)))
                toolRows.add(line)
                group.addView(line)
            }
            val common = group()
            tool(common, "设备截屏", UiIcon.Kind.CAMERA) { ToolFiles(ui, it).screenshot() }
            tool(common, "文件传输", UiIcon.Kind.FOLDER) { ToolFiles(ui, it).browse(pickFile) }
            tool(common, "应用管理", UiIcon.Kind.APPS) { TaskBrowser(ui, it).show(false) }
            tool(common, "进程管理", UiIcon.Kind.PROCESS) { TaskBrowser(ui, it).show(true) }
            val advanced = group()
            tool(advanced, "实时日志", UiIcon.Kind.LOGS) { LogViewer(ui, it).show() }
            tool(advanced, "手动命令", UiIcon.Kind.TERMINAL) { console?.show() }
            val power = button("重启设备") { connection?.let(::reboot) ?: chooseDevice() }.apply {
                setTextColor(AppPalette.DANGER)
                compoundDrawablePadding = dp(8)
                setCompoundDrawablesRelative(UiIcon(UiIcon.Kind.POWER, AppPalette.DANGER).apply {
                    setBounds(0, 0, dp(18), dp(18))
                }, null, null, null)
            }
            toolRows.add(power)
            toolGroups.addView(power, margin(14).apply { width = -2; gravity = Gravity.CENTER_HORIZONTAL })
        }
    }

    private fun help() {
        AppSheet.show(ui.activity, "工具箱帮助") { body, _ ->
            AppSheet.message(body, "选择局域网设备后，点击工具即可连接。首次使用时请在目标设备上确认调试授权。")
            AppSheet.message(body, "截图可保存到手机相册。打开文件夹后可以发送文件，点击文件可接收到手机的 Download/APK Push 目录。")
            AppSheet.message(body, "按包名搜索应用，或按名称、PID 筛选进程。重启和停止操作作用于整个应用。")
            AppSheet.message(body, "实时日志可暂停、筛选和复制。手动命令支持单行 Shell 和 adb shell 指令，历史记录仅在当前设备页面保留。离开工具箱会断开连接。")
        }
    }

    fun bind(screen: ScreenState) {
        blocked = screen.busy
        val target = screen.device
        if (connection?.device != target) {
            connection?.close()
            connection = target?.let { ToolConnection(it, ::render) }
            console = connection?.let { CommandConsole(ui, it) }
        }
        render()
    }

    private fun render() {
        val link = connection
        val device = link?.device
        val busy = link?.busy == true
        name.text = device?.name ?: "选择设备"
        address.text = device?.address ?: "搜索局域网或手动添加"
        selector.contentDescription = "选择设备，${name.text}，${address.text}"
        selector.isEnabled = !blocked && !busy
        val enabled = !blocked && !busy
        toolRows.forEach { it.isEnabled = enabled; it.alpha = if (enabled) 1f else .5f }
        toggle.isEnabled = !blocked
        val primary = !busy && link?.connected != true
        toggle.background = ui.ripple(if (primary) AppPalette.BLUE else Color.TRANSPARENT)
        toggle.setTextColor(if (primary) Color.WHITE else AppPalette.BLUE)
        toggle.text = when {
            busy -> "停止"
            device == null -> "选择"
            link.connected -> "断开"
            else -> "连接"
        }
        state.text = when {
            blocked -> "请先完成推送任务"
            link == null -> "请先选择目标设备"
            else -> link.status
        }
        state.setTextColor(if (link?.connected == true && !busy) AppPalette.SUCCESS else AppPalette.SECONDARY)
    }

    private fun toggleConnection() {
        val link = connection ?: return chooseDevice()
        when {
            link.busy -> link.disconnect("已停止等待")
            link.connected -> link.disconnect()
            else -> link.run("正在连接…", task = { _, _ -> Unit }) {}
        }
    }

    private fun reboot(link: ToolConnection) {
        val target = link.device
        AppSheet.confirm(ui.activity, "重启设备？", "${target.name} · ${target.address}\n设备上的应用将关闭，未保存的内容可能丢失。", "确认重启", true) {
            link.run("正在请求重启…", task = { adb, _ -> adb.reboot() }) {
                link.disconnect("已发送重启请求，请等待设备重新上线")
            }
        }
    }

    fun receiveSelection(uri: Uri, folder: String, deviceId: String, address: String) {
        val link = connection
        if (link == null || link.device.id != deviceId || link.device.address != address || blocked || link.busy) {
            ui.toast("设备已变化或正忙，请重新选择文件")
            return
        }
        ToolFiles(ui, link).confirmUpload(folder, uri)
    }

    fun stop() { connection?.disconnect() }
    fun destroy() { connection?.close() }
}
