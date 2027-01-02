package dev.tvapkpush

import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.widget.ScrollView

internal class LogViewer(private val ui: AppUi, private val link: DeviceConnection) {
    private val buffer = StringBuilder()
    private val main = Handler(Looper.getMainLooper())
    private val filter = ui.field("筛选日志内容")
    private val status = ui.label("")
    private val output = ui.label("", 12, AppPalette.INK).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
    }
    private val scroll = ScrollView(ui.activity).apply { addView(output) }
    private val toggle = ui.button("暂停") { if (link.busy) stop() else start() }
    private var dirty = false
    @Volatile private var generation = 0

    private val refresh = object : Runnable {
        override fun run() {
            display()
            main.postDelayed(this, 350)
        }
    }

    fun show() = with(ui) {
        AppSheet.show(activity, "实时日志", expanded = true, scrollBody = false) { body, dialog ->
            val options = column()
            options.addView(label("${link.device.name} · ${link.device.address}").apply { maxLines = 2 }, margin(bottom = 10))
            options.addView(searchBox(filter, "清除日志筛选"))
            watch(filter) { display(force = true) }
            val actions = row()
            actions.addView(toggle, weight())
            actions.addView(button("清屏") {
                synchronized(buffer) { buffer.clear() }
                output.text = ""
            }, weight())
            actions.addView(button("复制") { if (output.text.isNotEmpty()) copy(output.text.toString()) }, weight())
            options.addView(actions)
            options.addView(status, margin(bottom = 10))
            panel(body, options, scroll)
            dialog.setOnDismissListener { stop() }
            start()
        }
    }

    private fun display(force: Boolean = false) {
        val value = synchronized(buffer) {
            if (!dirty && !force) return
            dirty = false
            buffer.toString()
        }
        val term = filter.text.toString()
        val follow = !scroll.canScrollVertically(1)
        output.text = if (term.isBlank()) value else value.lineSequence().filter { it.contains(term, true) }.joinToString("\n")
        if (follow) scroll.post { scroll.scrollTo(0, output.height) }
    }

    private fun start() {
        val active = ++generation
        toggle.text = "暂停"
        main.post(refresh)
        link.run("实时接收中 · 保留最近 32768 个字符", { status.text = it }, {
            stop()
            status.text = it
        }, { adb, _ ->
            adb.logs { text ->
                synchronized(buffer) {
                    if (active == generation) {
                        buffer.append(text)
                        if (buffer.length > 32768) buffer.delete(0, buffer.length - 32768)
                        dirty = true
                    }
                }
            }
        }, reconnect = true) {
            stop()
            status.text = "设备已结束日志输出"
        }
    }

    private fun stop() {
        generation++
        main.removeCallbacks(refresh)
        link.cancelTask(restore = true)
        display()
        toggle.text = "继续"
        status.text = "已暂停 · 继续时重新读取最近 100 条"
    }
}
