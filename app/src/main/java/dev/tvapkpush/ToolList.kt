package dev.tvapkpush

import android.graphics.Color
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView

internal data class ToolItem(val title: String, val detail: String, val kind: UiIcon.Kind = UiIcon.Kind.APPS,
                             val open: () -> Unit)

// 列表仅为当前需要显示或点击的条目生成文案和操作。
internal fun <T> List<T>.toolRows(item: (T) -> ToolItem): List<ToolItem> = object : AbstractList<ToolItem>() {
    override val size get() = this@toolRows.size
    override fun get(index: Int) = item(this@toolRows[index])
}

internal class ToolList(private val ui: AppUi) : BaseAdapter() {
    private var items = emptyList<ToolItem>()
    val view = ListView(ui.activity).apply {
        background = ui.rounded(Color.WHITE, 16)
        clipToOutline = true
        divider = null
        adapter = this@ToolList
        setOnItemClickListener { _, _, position, _ -> items.getOrNull(position)?.open?.invoke() }
    }

    fun replace(entries: List<ToolItem>) {
        items = entries
        notifyDataSetChanged()
        view.setSelection(0)
    }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    private class Holder(ui: AppUi) {
        val title = ui.label("", 15, AppPalette.INK, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val detail = ui.label("", 12)
        private val symbol = ui.icon(UiIcon.Kind.APPS, AppPalette.BLUE)
        private val arrow = ui.icon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY)
        private val divider = View(ui.activity).apply { setBackgroundColor(AppPalette.LINE) }
        private var kind: UiIcon.Kind? = null
        val view = ui.column().apply {
            tag = this@Holder
            addView(divider, ui.margin().apply { height = 1; marginStart = ui.dp(56) })
            val line = ui.row().apply {
                minimumHeight = ui.dp(54)
                setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            }
            line.addView(symbol, LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)))
            val text = ui.column()
            text.addView(title)
            text.addView(detail, ui.margin(4))
            line.addView(text, ui.weight().apply { marginStart = ui.dp(14); marginEnd = ui.dp(8) })
            line.addView(arrow, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)))
            addView(line)
        }

        fun bind(entry: ToolItem, first: Boolean) {
            title.text = entry.title
            detail.text = entry.detail
            detail.visibility = if (entry.detail.isBlank()) View.GONE else View.VISIBLE
            divider.visibility = if (first) View.INVISIBLE else View.VISIBLE
            if (kind != entry.kind) {
                kind = entry.kind
                symbol.setImageDrawable(UiIcon(entry.kind, if (kind == UiIcon.Kind.DISABLE) AppPalette.WARNING else AppPalette.BLUE))
                arrow.setImageDrawable(if (kind == UiIcon.Kind.FILE) UiIcon(UiIcon.Kind.DOWNLOAD, AppPalette.BLUE)
                    else UiIcon(UiIcon.Kind.CHEVRON, AppPalette.SECONDARY))
            }
        }
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder = convertView?.tag as? Holder ?: Holder(ui)
        holder.bind(items[position], position == 0)
        return holder.view
    }
}
