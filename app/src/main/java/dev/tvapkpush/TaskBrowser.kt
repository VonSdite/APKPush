package dev.tvapkpush

import android.widget.CheckBox
import dev.tvapkpush.core.DeviceApp
import dev.tvapkpush.core.DeviceTasks
import dev.tvapkpush.core.DeviceTools
import dev.tvapkpush.core.DeviceTools.Action

internal class TaskBrowser(private val ui: AppUi, private val link: ToolConnection) {
    private var tasks: DeviceTasks? = null
    private val status = ui.label("")
    private val list = ToolList(ui)
    private var processes = false
    private val search = ui.field("搜索包名")
    private val includeSystem = CheckBox(ui.activity).apply {
        text = "含系统应用"
        textSize = 13f
        setTextColor(AppPalette.INK)
    }

    fun show(processes: Boolean) = with(ui) {
        this@TaskBrowser.processes = processes
        val title = if (processes) "进程管理" else "应用管理"
        AppSheet.show(activity, title, expanded = true, scrollBody = false) { body, dialog ->
            val heading = row()
            heading.addView(label("${link.device.name} · ${link.device.address}").apply { maxLines = 2 }, weight())
            heading.addView(button("刷新") { load() })
            val options = column()
            options.addView(heading)
            search.hint = if (processes) "搜索进程、PID 或用户" else "搜索应用包名"
            search.contentDescription = search.hint
            options.addView(searchBox(search, "清除筛选"))
            val controls = row()
            controls.minimumHeight = dp(42)
            controls.addView(status, weight())
            if (!processes) controls.addView(includeSystem)
            options.addView(controls)
            panel(body, options, list.view)
            watch(search, ::filter)
            includeSystem.setOnCheckedChangeListener { _, _ -> filter() }
            dialog.setOnDismissListener { if (link.busy) link.disconnect() }
            load()
        }
    }

    private fun load() {
        if (link.busy) return
        tasks = null
        list.replace(emptyList())
        link.run("正在读取设备…", { status.text = it }, { status.text = it },
            { adb, _ -> DeviceTools(adb).tasks() }) {
            tasks = it
            filter()
        }
    }

    private fun filter() {
        val data = tasks ?: return
        if (link.busy) return
        val query = search.text.toString().trim()
        val entries = if (processes) {
            data.processes.filter { "${it.name} ${it.pid} ${it.user}".contains(query, true) }.map { process ->
                val app = data.owner(process)
                val detail = "PID ${process.pid} · ${process.user}"
                ToolItem(process.name, detail) { options(app, process.name, detail) }
            }
        } else {
            data.apps.filter { (it.thirdParty || includeSystem.isChecked) && it.name.contains(query, true) }.map { app ->
                val detail = (if (app.thirdParty) "用户应用" else "系统应用") + if (app.name in data.running) " · 运行中" else ""
                ToolItem(app.name, detail) { options(app, app.name, detail) }
            }
        }
        status.text = when {
            processes && data.processes.isEmpty() -> "未能读取进程，请检查设备权限"
            entries.isEmpty() -> "暂无匹配项"
            processes -> "${entries.size} 个进程"
            else -> "${entries.size} 个应用"
        }
        list.replace(entries)
    }

    private fun options(app: DeviceApp?, name: String, detail: String) = with(ui) {
        if (link.busy) return@with
        val user = tasks?.user ?: return@with
        AppSheet.show(activity, if (processes) "进程操作" else "应用操作") { body, dialog ->
            AppSheet.message(body, "$name\n$detail")
            if (app != null) {
                fun option(action: Action, warning: String? = null) {
                    AppSheet.action(body, action.title, destructive = warning != null) {
                        dialog.dismiss()
                        if (warning == null) perform(action, app, user)
                        else AppSheet.confirm(activity, "${action.title}？", "${link.device.name} · ${link.device.address}\n${app.name}\n$warning",
                            action.title, true) { perform(action, app, user) }
                    }
                }
                option(Action.LAUNCH)
                option(Action.SETTINGS)
                if (app.thirdParty) {
                    option(Action.RESTART, "将停止整个应用并重新打开，未保存的内容可能丢失。")
                    option(Action.STOP, "将停止整个应用及其后台进程，未保存的内容可能丢失。")
                    if (!processes) option(Action.UNINSTALL, "将为设备用户 $user 卸载此应用并删除其应用数据。")
                }
            } else AppSheet.message(body, "未匹配到当前用户的应用，可复制进程名。")
            AppSheet.action(body, if (processes) "复制进程名" else "复制包名") { copy(name); dialog.dismiss() }
        }
    }

    private fun perform(action: Action, app: DeviceApp, user: Int) {
        list.view.isEnabled = false
        link.run("正在${action.title}…", { status.text = it }, {
            list.view.isEnabled = true
            status.text = it
        }, { adb, _ -> DeviceTools(adb).perform(action, app, user) }) {
            list.view.isEnabled = true
            ui.toast("已请求${action.title}")
            load()
        }
    }
}
