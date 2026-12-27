package dev.tvapkpush

import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView

internal data class ToolItem(val title: String, val detail: String, val open: () -> Unit)

internal class ToolList(private val ui: AppUi) : BaseAdapter() {
    private var items = emptyList<ToolItem>()
    val view = ListView(ui.activity).apply {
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
        val view = ui.column().apply {
            tag = this@Holder
            setPadding(0, ui.dp(12), 0, ui.dp(12))
            addView(title)
            addView(detail, ui.margin(5))
        }
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder = convertView?.tag as? Holder ?: Holder(ui)
        val entry = items[position]
        holder.title.text = entry.title
        holder.detail.text = entry.detail
        return holder.view
    }
}
