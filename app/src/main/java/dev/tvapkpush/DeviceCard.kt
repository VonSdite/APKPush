package dev.tvapkpush

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.LinearLayout

internal class DeviceCard(private val ui: AppUi, choose: () -> Unit) {
    val view = ui.row()
    private val selector = ui.row()
    private val name = ui.label("选择设备", 17, AppPalette.INK, true)
    private val subtitle = ui.label("", 13)
    private val detail = ui.label("", 13, AppPalette.WARNING)
    private val action = ui.button("连接") { link?.toggle() }
    private val connect = ui.ripple(AppPalette.BLUE, 22)
    private val secondary = ui.ripple(Color.WHITE, 22)
    private var link: DeviceConnection? = null

    init {
        with(ui) {
            view.background = rounded(AppPalette.SURFACE, 20)
            view.setPadding(0, 0, dp(14), 0)
            selector.background = ripple(radius = 20)
            selector.isFocusable = true
            selector.setOnClickListener { choose() }
            selector.setPadding(dp(16), dp(16), dp(8), dp(16))
            selector.addView(icon(UiIcon.Kind.DEVICES, AppPalette.BLUE).apply {
                setPadding(dp(9), dp(9), dp(9), dp(9))
                background = rounded(Color.WHITE, 13)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            val text = column()
            name.maxLines = 2
            name.ellipsize = TextUtils.TruncateAt.END
            val title = row()
            title.addView(name, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(5) })
            title.addView(icon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY), LinearLayout.LayoutParams(dp(13), dp(13)))
            text.addView(title)
            text.addView(subtitle, margin(5))
            text.addView(detail, margin(6))
            selector.addView(text, weight().apply { marginStart = dp(12) })
            view.addView(selector, weight())
            action.textSize = 14f
            action.setPadding(dp(15), dp(8), dp(15), dp(8))
            view.addView(action)
        }
    }

    fun bind(connection: DeviceConnection?, blocked: Boolean, pending: Boolean = false) {
        link = connection
        val device = link?.device
        name.text = device?.name ?: "选择设备"
        val phase = connection?.phase
        val color = when (phase) {
            ConnectionPhase.CONNECTED -> AppPalette.SUCCESS
            ConnectionPhase.FAILED, ConnectionPhase.LOST -> AppPalette.WARNING
            else -> AppPalette.SECONDARY
        }
        subtitle.text = if (device == null || phase == null) "扫描局域网或手动添加" else SpannableStringBuilder().apply {
            append(phase.label, ForegroundColorSpan(color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" · ${device.address}")
        }
        detail.text = when {
            phase == ConnectionPhase.FAILED || phase == ConnectionPhase.AUTHORIZING -> connection.status
            phase == ConnectionPhase.OFFLINE && connection.status != phase.label -> connection.status
            pending -> "有安装结果待核对"
            else -> ""
        }
        detail.visibility = if (detail.text.isEmpty()) View.GONE else View.VISIBLE
        selector.contentDescription = if (device == null) "选择设备" else "选择设备，${name.text}，${subtitle.text}，${detail.text}"
        selector.isEnabled = !blocked && connection?.working != true
        action.visibility = if (device != null && selector.isEnabled) View.VISIBLE else View.GONE
        val primary = connection != null && !connection.connected && !connection.busy
        action.background = if (primary) connect else secondary
        action.setTextColor(if (primary) Color.WHITE else AppPalette.BLUE)
        action.text = connection?.action
    }
}
