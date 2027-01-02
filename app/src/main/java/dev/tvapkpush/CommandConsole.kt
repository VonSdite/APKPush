package dev.tvapkpush

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ScrollView
import dev.tvapkpush.adb.ManualCommand
import dev.tvapkpush.core.PushFailure

internal class CommandConsole(private val ui: AppUi, private val connection: DeviceConnection) {
    private val history = mutableListOf<String>()

    fun show() = with(ui) {
        AppSheet.show(activity, "手动命令", expanded = true) { body, dialog ->
            val device = connection.device
            body.addView(label("${device.name} · ${device.address}", 14, AppPalette.INK, true))
            val status = label("单行 Shell 或 adb shell 指令，仅执行可信命令")
            body.addView(status, margin(8))
            val input = field("adb shell id").apply {
                contentDescription = "ADB 命令输入"
                typeface = Typeface.MONOSPACE
                inputType = inputType or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            }
            fun fillInput(value: String) {
                input.setText(value)
                input.setSelection(value.length)
                input.error = null
            }
            body.addView(input, margin(14))
            val examples = row()
            listOf("型号" to "getprop ro.product.model", "系统" to "getprop ro.build.version.release",
                "电量" to "dumpsys battery", "空间" to "df -h /data").forEach { (name, command) ->
                examples.addView(button(name) { fillInput(command) }.apply { contentDescription = "填入命令 $command" }, weight())
            }
            body.addView(examples, margin(4))
            val output = label("等待执行", 13, AppPalette.INK).apply {
                setTextIsSelectable(true)
                typeface = Typeface.MONOSPACE
                background = rounded()
                minHeight = dp(108)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            val copyOutput = button("复制输出") { copy(output.text.toString()) }.apply { visibility = View.GONE }
            val execute = button("执行", primary = true) {}
            val recent = button("历史") {
                AppSheet.show(activity, "命令历史") { list, sheet ->
                    AppSheet.message(list, "仅在当前设备页面保留最近 20 条。点击命令可填入输入框。")
                    if (history.isEmpty()) AppSheet.message(list, "暂无历史命令")
                    else {
                        AppSheet.action(list, "清空历史", destructive = true) { history.clear(); sheet.dismiss() }
                        history.forEach { entry ->
                            AppSheet.action(list, entry) { fillInput(entry); sheet.dismiss() }.apply {
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                typeface = Typeface.MONOSPACE
                                textSize = 14f
                            }
                        }
                    }
                }
            }
            val actions = row()
            actions.addView(recent)
            actions.addView(execute, weight().apply { marginStart = dp(8) })
            body.addView(actions, margin(6))
            fun running(active: Boolean) {
                execute.text = when {
                    active -> "停止等待"
                    connection.connected -> "执行"
                    else -> "连接并执行"
                }
                recent.isEnabled = !active
                input.isEnabled = !active
                for (index in 0 until examples.childCount) examples.getChildAt(index).isEnabled = !active
            }
            execute.setOnClickListener {
                if (!input.isEnabled) {
                    connection.cancelTask()
                    running(false)
                    status.text = "已断开"
                    output.text = "已停止等待，设备上的命令可能仍在运行"
                    return@setOnClickListener
                }
                val raw = input.text.toString()
                val command = try { ManualCommand.parse(raw) } catch (error: PushFailure) {
                    input.error = error.userMessage
                    return@setOnClickListener
                }
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                history.remove(raw)
                history.add(0, raw)
                if (history.size > 20) history.removeAt(history.lastIndex)
                running(true)
                copyOutput.visibility = View.GONE
                output.text = "正在执行…"
                connection.run("执行中 · 最长等待 30 秒", { status.text = it }, {
                    running(false)
                    status.text = "执行未完成"
                    output.text = it
                }, { adb, _ -> adb.shell(command, 30_000) }, reconnect = true) { response ->
                    running(false)
                    status.text = "退出码 ${response.exitCode}"
                    copyOutput.visibility = if (response.output.isEmpty()) View.GONE else View.VISIBLE
                    copyOutput.text = if (response.output.length > 32_768) "复制预览" else "复制输出"
                    output.text = response.output.take(32_768).ifEmpty { "命令没有输出" } +
                        if (response.output.length > 32_768) "\n… 仅显示前 32768 个字符，请缩小查询范围" else ""
                    (body.parent as? ScrollView)?.smoothScrollTo(0, actions.top)
                }
            }
            val results = row()
            results.addView(label("执行结果", 15, AppPalette.INK), weight())
            results.addView(copyOutput)
            body.addView(results, margin(10))
            body.addView(output, margin(2))
            dialog.setOnDismissListener { if (!input.isEnabled) connection.cancelTask() }
        }
    }
}
