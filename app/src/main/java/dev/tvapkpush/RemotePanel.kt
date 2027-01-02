package dev.tvapkpush

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import dev.tvapkpush.core.DeviceTools
import dev.tvapkpush.core.DeviceTools.Key
import dev.tvapkpush.core.DeviceTools.Key.*

internal class RemotePanel(private val ui: AppUi, private val link: DeviceConnection) {
    private val pending = ArrayDeque<Key>()
    private val keys = mutableListOf<View>()
    private val status = ui.label("")

    fun show() = with(ui) {
        AppSheet.show(activity, "遥控器") { body, dialog ->
            body.addView(label("${link.device.name} · ${link.device.address}"), margin(bottom = 16))
            val controls = if (wide) row() else column()
            body.addView(controls)
            val pad = column().apply {
                background = rounded(AppPalette.SURFACE, 104)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            controls.addView(pad, LinearLayout.LayoutParams(dp(184), dp(184)).apply { gravity = Gravity.CENTER_HORIZONTAL })

            fun direction(key: Key, angle: Float) = iconButton(UiIcon.Kind.CHEVRON, "向${key.label}") {
                enqueue(key)
            }.apply {
                rotation = angle
                background = ripple(radius = 28)
                setImageDrawable(UiIcon(UiIcon.Kind.CHEVRON, AppPalette.INK))
            }

            fun padRow(vararg buttons: View) {
                val line = row().apply { gravity = Gravity.CENTER }
                buttons.forEach {
                    keys.add(it)
                    line.addView(it, LinearLayout.LayoutParams(dp(56), dp(56)))
                }
                pad.addView(line, margin())
            }
            padRow(direction(UP, -90f))
            padRow(direction(LEFT, 180f), button(OK.label, true) { enqueue(OK) }.apply {
                background = ripple(AppPalette.BLUE, 28)
                setPadding(0, 0, 0, 0)
            }, direction(RIGHT, 0f))
            padRow(direction(DOWN, 90f))

            val actions = column()
            controls.addView(actions, if (wide) weight().apply { marginStart = dp(12) } else margin(12))
            fun keyRow(vararg items: Key) {
                val line = row()
                items.forEachIndexed { index, key ->
                    val control = button(key.label) { enqueue(key) }.apply {
                        textSize = 14f
                        setPadding(dp(2), dp(10), dp(2), dp(10))
                        minimumHeight = dp(48)
                        background = ripple(AppPalette.SURFACE)
                    }
                    keys.add(control)
                    line.addView(control, weight().apply { if (index > 0) marginStart = dp(6) })
                }
                actions.addView(line, margin(6))
            }
            keyRow(BACK, HOME, MENU)
            keyRow(QUIETER, MUTE, LOUDER)
            keyRow(PREVIOUS, PLAY, NEXT)
            body.addView(status, margin(12))
            dialog.setOnDismissListener { pending.clear() }
        }
    }

    private fun enqueue(key: Key) {
        if (!link.connected) return
        if (pending.size >= 6) {
            status.text = "按键发送中，请稍候"
            return
        }
        pending.addLast(key)
        sendNext()
    }

    private fun sendNext() {
        if (link.busy || pending.isEmpty()) return
        val key = pending.removeFirst()
        link.run("正在发送按键…", failed = {
            pending.clear()
            keys.forEach { button -> button.isEnabled = false }
            status.text = it
        }, task = { adb, _ -> DeviceTools(adb).press(key) }) { accepted ->
            if (accepted) {
                status.text = "已发送 · ${key.label}"
                sendNext()
            } else {
                pending.clear()
                status.text = "设备未接受按键，请检查输入控制权限"
            }
        }
    }
}
