package dev.tvapkpush

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.discovery.Availability
import dev.tvapkpush.discovery.DeviceDiscovery
import dev.tvapkpush.discovery.DiscoveredDevice
import dev.tvapkpush.discovery.DiscoveryState

internal class DevicePicker(
    private val ui: AppUi,
    private val controller: PushController,
    private val manage: (TvDevice) -> Unit,
    private val saved: List<TvDevice> = controller.state.devices,
    private val add: () -> Unit,
) {
    private val search = ui.field("搜索名称或 IP")
    private var reachableOnly = false
    private lateinit var filters: LinearLayout
    private val scan = ui.button("扫描设备") { toggleScan() }
    private val spinner = ProgressBar(ui.activity).apply { visibility = View.GONE }
    private val summary = ui.label("", 12)
    private val adapter = DeviceAdapter()
    private lateinit var dialog: Dialog
    private var discovery: DeviceDiscovery? = null
    private var results: DiscoveryState? = null
    private var checking: DeviceDiscovery? = null
    private var availability = emptyMap<String, Availability>()
    private val main = Handler(Looper.getMainLooper())
    private val refresh = Runnable { refreshDevices() }

    fun show(onDismiss: () -> Unit) = with(ui) {
        dialog = AppSheet.show(activity, "选择设备", expanded = false, scrollBody = false, grouped = true) { body, _ ->
            if (saved.size >= 6) body.addView(searchBox(search, "清除设备搜索").apply {
                background = rounded(AppPalette.LINE, 12)
            }, margin(8))
            val list = ListView(activity).apply {
                divider = null
                selector = ColorDrawable(Color.TRANSPARENT)
                itemsCanFocus = true
                isVerticalScrollBarEnabled = false
            }
            filters = segments("全部设备", "只看可达") { index ->
                reachableOnly = index == 1
                render()
                list.setSelection(0)
            }
            body.addView(filters, margin(8, 2))
            // 弹窗首次测量时需要完整的本地列表，网络检测随后更新可达性。
            render()
            list.adapter = this@DevicePicker.adapter
            body.addView(list, margin().apply { weight = 1f })
            body.addView(actions(), margin())
            watch(search) { render(); list.setSelection(0) }
        }
        dialog.setOnDismissListener {
            main.removeCallbacks(refresh)
            checking?.close()
            discovery?.close()
            onDismiss()
        }
        refreshDevices()
        dialog
    }

    private fun actions() = with(ui) {
        val footer = column()
        val group = (if (wide) row() else column()).apply {
            background = rounded(Color.WHITE, 16)
            clipToOutline = true
        }
        fun action(button: Button, kind: UiIcon.Kind) {
            button.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                textSize = 16f
                background = ripple(radius = 0)
                compoundDrawablePadding = dp(14)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setCompoundDrawablesRelative(UiIcon(kind, AppPalette.BLUE).apply {
                    setBounds(0, 0, dp(22), dp(22))
                }, null, null, null)
            }
            val line = row()
            line.addView(button, weight())
            if (button == scan) line.addView(spinner, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(16) })
            group.addView(line, if (wide) weight() else margin())
        }
        action(scan, UiIcon.Kind.SCAN)
        if (!wide) group.addView(View(activity).apply { setBackgroundColor(AppPalette.LINE) },
            margin().apply { height = 1; marginStart = dp(52) })
        action(button("手动添加") { dismiss(); add() }, UiIcon.Kind.PLUS)
        footer.addView(summary, margin(10).apply { marginStart = dp(14); marginEnd = dp(14) })
        footer.addView(group, margin(if (wide) 8 else 16))
        footer
    }

    fun dismiss() = dialog.dismiss()

    private fun refreshDevices() {
        if (!dialog.isShowing || (saved.isEmpty() && results == null)) return
        val link = controller.connection
        val current = link?.takeIf { it.connected || it.busy }?.device?.address
        val targets = probeTargets(saved, results?.devices.orEmpty(), current)
        checking?.close()
        if (targets.isNotEmpty()) {
            checking = DeviceDiscovery(ui.activity, targets) { state ->
                val next = state.saved.mapValues { (address, value) ->
                    if (value == Availability.CHECKING) availability[address] ?: value else value
                }
                if (availability != next) {
                    availability = next
                    render()
                }
            }.also { it.start(onlySaved = true) }
        }
        main.postDelayed(refresh, 10_000)
    }

    private fun toggleScan() {
        if (results?.searching == true) {
            discovery?.stop()
            return
        }
        availability = availability.filterKeys { address -> saved.any { it.address == address } }
        discovery = DeviceDiscovery(ui.activity) {
            results = it
            render()
        }.also { it.start() }
        main.removeCallbacks(refresh)
        refreshDevices()
    }

    fun render() {
        val state = results
        val link = controller.connection
        val searching = state?.searching == true
        val caption = when {
            searching -> "停止扫描"
            state != null -> "重新扫描"
            else -> "扫描设备"
        }
        if (scan.text != caption) scan.text = caption
        spinner.visibility = if (searching) View.VISIBLE else View.GONE
        filters.visibility = if (reachableOnly || saved.size + state?.devices.orEmpty().size > 1) View.VISIBLE else View.GONE
        val entries = deviceEntries(saved, link?.device?.id, link?.phase, availability, state?.devices.orEmpty(),
            search.text.toString().trim(), reachableOnly)
        if (adapter.entries != entries) {
            adapter.entries = entries
            adapter.notifyDataSetChanged()
        }
        summary.text = when {
            state == null && saved.isEmpty() -> "请将设备接入同一局域网，并开启网络 ADB。"
            state != null && state.message.isNotEmpty() -> state.message
            searching -> ""
            entries.isEmpty() && (reachableOnly || search.text.isNotBlank()) -> "没有匹配的设备"
            state != null && state.devices.isEmpty() -> "未发现设备，请检查网络 ADB"
            else -> ""
        }
        summary.visibility = if (summary.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun choose(entry: DeviceEntry) {
        if (entry.availability == Availability.PAIRING && entry.phase != ConnectionPhase.CONNECTED) {
            AppSheet.show(ui.activity, "此设备需要配对") { body, notice ->
                AppSheet.message(body, "当前支持传统网络 ADB，暂不支持配对码和 TLS 连接。可在设备上开启传统网络调试后重试。")
                AppSheet.action(body, "知道了", primary = true) { notice.dismiss() }
            }
            return
        }
        dismiss()
        val device = entry.device
        when {
            device == null -> entry.nearby?.let { controller.saveDevice(it.name, it.host, it.port.toString(), connect = true) }
            entry.phase == ConnectionPhase.CONNECTED -> manage(device)
            else -> controller.select(device.id)
        }
    }

    private inner class DeviceAdapter : BaseAdapter() {
        var entries: List<DeviceEntry> = emptyList()
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = convertView?.tag as? DeviceLine ?: DeviceLine()
            val entry = entries[position]
            val device = entry.device
            val connected = entry.phase == ConnectionPhase.CONNECTED
            with(holder) {
                val first = entries.getOrNull(position - 1)?.group != entry.group
                val last = entries.getOrNull(position + 1)?.group != entry.group
                group.visibility = if (first) View.VISIBLE else View.GONE
                val top = if (first) ui.dp(16).toFloat() else 0f
                val bottom = if (last) ui.dp(16).toFloat() else 0f
                line.background = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                }
                divider.visibility = if (first) View.GONE else View.VISIBLE
                group.text = entry.group
                name.text = entry.name
                address.text = entry.address
                badge.text = entry.badge
                badge.setTextColor(when {
                    connected -> AppPalette.SUCCESS
                    entry.availability == Availability.PAIRING -> AppPalette.WARNING
                    else -> AppPalette.SECONDARY
                })
                symbol.setImageDrawable(UiIcon(if (connected) UiIcon.Kind.TICK else UiIcon.Kind.DEVICES,
                    if (connected) AppPalette.BLUE else AppPalette.SECONDARY))
                more.visibility = if (device != null) View.VISIBLE else View.GONE
                more.contentDescription = "管理 ${entry.name}"
                more.setOnClickListener { if (device != null) { dismiss(); manage(device) } }
                choice.contentDescription = listOf(entry.name, entry.address, entry.badge).filter { it.isNotEmpty() }.joinToString("，")
                choice.setOnClickListener { choose(entry) }
                return root
            }
        }
    }

    private inner class DeviceLine {
        val root = ui.column()
        val group = ui.label("", 13, AppPalette.SECONDARY, true)
        val name = ui.label("", 16, AppPalette.INK, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val address = ui.label("", 12).apply { fontFeatureSettings = "tnum" }
        val badge = ui.label("", 12, AppPalette.SECONDARY, true)
        val line = ui.row()
        val divider = View(ui.activity).apply { setBackgroundColor(AppPalette.LINE) }
        val symbol = ui.icon(UiIcon.Kind.DEVICES, AppPalette.SECONDARY)
        val more = ui.iconButton(UiIcon.Kind.INFO, "") {}.apply {
            setImageDrawable(UiIcon(UiIcon.Kind.INFO, AppPalette.BLUE))
        }
        val choice = ui.row()

        init {
            with(ui) {
                root.tag = this@DeviceLine
                root.addView(group, margin(18, 8).apply { marginStart = dp(14) })
                root.addView(divider, margin().apply { height = 1; marginStart = dp(52) })
                choice.background = ripple(radius = 12)
                choice.isFocusable = true
                choice.setPadding(dp(16), dp(14), dp(4), dp(14))
                line.setPadding(0, 0, dp(4), 0)
                val text = column()
                text.addView(name)
                text.addView(address, margin(4))
                choice.addView(symbol, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
                choice.addView(text, weight().apply { marginEnd = dp(8) })
                if (activity.resources.configuration.let { it.fontScale > 1.3f || it.screenWidthDp < 350 }) {
                    text.addView(badge, margin(4))
                } else choice.addView(badge)
                line.addView(choice, weight())
                line.addView(more, LinearLayout.LayoutParams(dp(44), dp(44)))
                root.addView(line)
            }
        }
    }
}

internal data class DeviceEntry(
    val name: String, val address: String, val availability: Availability?,
    val device: TvDevice? = null, val nearby: DiscoveredDevice? = null, val phase: ConnectionPhase? = null,
) {
    val group get() = when {
        phase == ConnectionPhase.CONNECTED -> "当前连接"
        device != null -> "已保存"
        else -> "附近设备"
    }
    val badge get() = when (phase) {
        null, ConnectionPhase.OFFLINE, ConnectionPhase.FAILED, ConnectionPhase.LOST -> availability?.label ?: phase?.label.orEmpty()
        else -> phase.label
    }
}

internal fun probeTargets(saved: List<TvDevice>, nearby: List<DiscoveredDevice>, current: String?): List<TvDevice> {
    val targets = saved.associateByTo(linkedMapOf()) { it.address }
    nearby.forEach {
        if (!it.requiresPairing) targets.putIfAbsent(it.address, TvDevice("", it.name, it.host, it.port))
    }
    if (current != null) targets.remove(current)
    return targets.values.toList()
}

internal fun deviceEntries(saved: List<TvDevice>, selectedId: String?, phase: ConnectionPhase?,
                           availability: Map<String, Availability>, nearby: List<DiscoveredDevice>,
                           query: String, reachableOnly: Boolean): List<DeviceEntry> {
    val entries = mutableListOf<DeviceEntry>()
    fun matches(name: String, address: String) = name.contains(query, true) || address.contains(query, true)
    saved.forEach { device ->
        val current = phase.takeIf { device.id == selectedId }
        val status = availability[device.address]
        if (reachableOnly && current != ConnectionPhase.CONNECTED && status != Availability.REACHABLE) return@forEach
        if (matches(device.name, device.address)) {
            val entry = DeviceEntry(device.name, device.address, status, device, phase = current)
            if (current == null) entries.add(entry) else entries.add(0, entry)
        }
    }
    nearby.forEach { device ->
        if (saved.any { it.address == device.address } || !matches(device.name, device.address)) return@forEach
        val status = if (device.requiresPairing) Availability.PAIRING
            else availability[device.address]?.takeUnless { it == Availability.CHECKING } ?: Availability.REACHABLE
        if (reachableOnly && status != Availability.REACHABLE) return@forEach
        entries.add(DeviceEntry(device.name, device.address, status, nearby = device))
    }
    return entries
}
