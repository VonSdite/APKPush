package dev.tvapkpush

import android.graphics.Color
import android.widget.CheckBox
import android.widget.LinearLayout
import dev.tvapkpush.core.AppProtection
import dev.tvapkpush.core.DeviceApp
import dev.tvapkpush.core.DeviceTasks
import dev.tvapkpush.core.DeviceTools
import dev.tvapkpush.core.DeviceTools.Action
import dev.tvapkpush.core.PushFailure

internal class TaskBrowser(private val ui: AppUi, private val link: DeviceConnection) {
    private var tasks: DeviceTasks? = null
    private val status = ui.label("")
    private val list = ToolList(ui)
    private var processes = false
    private val search = ui.field("搜索包名")
    private enum class Scope(val title: String) { USER("用户应用"), ALL("全部应用"), DISABLED("已禁用") }
    private var scope = Scope.USER

    fun show(processes: Boolean) = with(ui) {
        this@TaskBrowser.processes = processes
        val title = if (processes) "进程管理" else "应用管理"
        AppSheet.show(activity, title, expanded = true, scrollBody = false, grouped = true) { body, dialog ->
            val heading = row()
            heading.addView(label("${link.device.name} · ${link.device.address}").apply { maxLines = 2 }, weight())
            heading.addView(iconButton(UiIcon.Kind.RETRY, "刷新$title") { load() },
                LinearLayout.LayoutParams(dp(44), dp(44)))
            val options = column()
            options.addView(heading)
            search.hint = if (processes) "搜索进程、PID 或用户" else "搜索应用包名"
            search.contentDescription = search.hint
            options.addView(searchBox(search, "清除筛选").apply { background = rounded(Color.WHITE, 12) })
            if (!processes) options.addView(segments(*Scope.entries.map { it.title }.toTypedArray()) {
                scope = Scope.entries[it]
                filter()
            }, margin(12))
            options.addView(status, margin(12, 8).apply { marginStart = dp(10) })
            panel(body, options, list.view)
            watch(search, ::filter)
            dialog.setOnDismissListener { link.cancelTask() }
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
            val matches = if (query.isEmpty()) data.processes else data.processes.filter {
                "${it.name} ${it.pid} ${it.user}".contains(query, true)
            }
            matches.toolRows { process ->
                val app = data.owner(process)
                val detail = "PID ${process.pid} · ${process.user}"
                ToolItem(process.name, detail, UiIcon.Kind.PROCESS) { options(app, process.name, detail) }
            }
        } else {
            val matches = if (scope == Scope.ALL && query.isEmpty()) data.apps else data.apps.filter { app ->
                val visible = when (scope) {
                    Scope.USER -> app.thirdParty
                    Scope.ALL -> true
                    Scope.DISABLED -> app.disabled
                }
                visible && (query.isEmpty() || app.name.contains(query, true))
            }
            matches.toolRows { app ->
                val detail = (if (app.thirdParty) "用户应用" else "系统应用") + when {
                    app.disabled -> " · 已禁用"
                    app.name in data.running -> " · 运行中"
                    else -> ""
                }
                ToolItem(app.name, detail, if (app.disabled) UiIcon.Kind.DISABLE else UiIcon.Kind.APPS) {
                    options(app, app.name, detail)
                }
            }
        }
        status.text = when {
            processes && data.processes.isEmpty() -> "未能读取进程，请检查设备权限"
            entries.isEmpty() && scope == Scope.DISABLED && query.isEmpty() -> "没有已禁用的应用"
            entries.isEmpty() -> "暂无匹配项"
            processes -> "${entries.size} 个进程"
            else -> "${entries.size} 个应用"
        }
        list.replace(entries)
    }

    private fun options(app: DeviceApp?, name: String, detail: String) = with(ui) {
        if (link.busy) return@with
        val user = tasks?.user ?: return@with
        AppSheet.show(activity, if (processes) "进程操作" else "应用操作", expanded = false, grouped = true) { body, dialog ->
            val info = row()
            info.addView(tile(if (processes) UiIcon.Kind.PROCESS else UiIcon.Kind.APPS, AppPalette.BLUE))
            val labels = column()
            labels.addView(label(name, 16, AppPalette.INK, true))
            labels.addView(label(detail), margin(4))
            info.addView(labels, weight().apply { marginStart = dp(12) })
            body.addView(info, margin(12, 16))

            val common = insetGroup()
            val changes = insetGroup()
            body.addView(common)
            if (app != null) {
                fun option(action: Action, icon: UiIcon.Kind, warning: String? = null) {
                    val destructive = action == Action.DISABLE || action == Action.UNINSTALL || action == Action.STOP
                    menuAction(if (destructive) changes else common, action.title, icon, destructive) {
                        dialog.dismiss()
                        if (warning == null) perform(action, app, user)
                        else AppSheet.confirm(activity, "${action.title}？", "${link.device.name} · ${link.device.address}\n${app.name}\n$warning",
                            action.title, destructive) { perform(action, app, user) }
                    }
                }
                if (!app.disabled) option(Action.LAUNCH, UiIcon.Kind.PLAY)
                option(Action.SETTINGS, UiIcon.Kind.INFO)
                if (app.thirdParty && !app.disabled) {
                    option(Action.RESTART, UiIcon.Kind.RETRY, "将停止整个应用并重新打开，未保存的内容可能丢失。")
                    option(Action.STOP, UiIcon.Kind.STOP, "将停止整个应用及其后台进程，未保存的内容可能丢失。")
                }
                if (!processes) {
                    val sensitive = AppProtection.protectedName(app.name)
                    when {
                        app.disabled -> option(Action.ENABLE, UiIcon.Kind.CHECK, if (app.thirdParty) null else
                            "将为设备用户 $user 启用此预装应用。部分预装应用由系统默认禁用，请确认需要此功能。")
                        sensitive || !app.thirdParty -> menuAction(changes, if (sensitive) "高级禁用" else "禁用应用",
                            UiIcon.Kind.DISABLE, true) {
                            dialog.dismiss()
                            confirmDisable(app, user, if (sensitive) "包名匹配关键系统组件" else null)
                        }
                        else -> option(Action.DISABLE, UiIcon.Kind.DISABLE, "设备用户 $user 将无法打开此应用。应用数据会保留，可在“已禁用”中重新启用。")
                    }
                    if (app.thirdParty) option(Action.UNINSTALL, UiIcon.Kind.DELETE, "将为设备用户 $user 卸载此应用并删除其应用数据。")
                }
            }
            menuAction(common, if (processes) "复制进程名" else "复制包名", UiIcon.Kind.COPY) { copy(name); dialog.dismiss() }
            if (changes.childCount > 0) body.addView(changes, margin(16))
        }
    }

    private fun confirmDisable(app: DeviceApp, user: Int, risk: String?) = with(ui) {
        val title = if (risk == null) "禁用预装应用？" else "高级禁用"
        AppSheet.show(activity, title, expanded = false, grouped = true) { body, dialog ->
            val info = insetGroup().apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
            info.addView(label("${link.device.name} · ${link.device.address} · 用户 $user"))
            info.addView(label(app.name, 16, AppPalette.INK, true).apply { setTextIsSelectable(true) }, margin(6))
            body.addView(info, margin(8, 14))
            val warning = if (risk == null) "禁用可能导致依赖它的系统功能异常。应用数据会保留，设备仍可连接时可在“已禁用”中恢复。"
                else "$risk。禁用可能导致桌面、遥控、网络或 ADB 失效，甚至需要恢复出厂设置。请先确认有其他恢复途径。"
            body.addView(label(warning, 14, AppPalette.WARNING).apply { setLineSpacing(dp(3).toFloat(), 1f) })
            val input = if (risk == null) null else field("输入完整包名以确认").apply {
                background = rounded(Color.WHITE, 12)
                body.addView(this, margin(14))
            }
            val accept = CheckBox(activity).apply {
                text = "我了解风险，确认禁用此应用"
                setTextColor(AppPalette.INK)
                minimumHeight = dp(48)
            }
            body.addView(accept, margin(8))
            fun accepted() = accept.isChecked && (input == null || input.text.toString() == app.name)
            val confirm = button("确认禁用", true) {
                if (accepted()) {
                    dialog.dismiss()
                    perform(Action.DISABLE, app, user, input?.text?.toString())
                }
            }.apply { background = ripple(AppPalette.DANGER) }
            body.addView(confirm, margin(10))
            fun update() {
                confirm.isEnabled = accepted()
                confirm.alpha = if (confirm.isEnabled) 1f else .4f
            }
            accept.setOnCheckedChangeListener { _, _ -> update() }
            if (input != null) watch(input, ::update)
            update()
        }
    }

    private fun perform(action: Action, app: DeviceApp, user: Int, confirmedPackage: String? = null) {
        list.view.isEnabled = false
        link.run("正在${action.title}…", { status.text = it }, {
            list.view.isEnabled = true
            status.text = it
        }, { adb, _ ->
            try {
                DeviceTools(adb).perform(action, app, user, confirmedPackage)
                null
            } catch (error: PushFailure) {
                if (error.code != "PROTECTED_APP" || action != Action.DISABLE) throw error
                error.userMessage
            }
        }) { risk ->
            list.view.isEnabled = true
            if (risk != null) {
                filter()
                confirmDisable(app, user, risk)
                return@run
            }
            ui.toast(when (action) {
                Action.DISABLE -> "已禁用应用"
                Action.ENABLE -> "已启用应用"
                else -> "已请求${action.title}"
            })
            load()
        }
    }
}
