// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.clipboard

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.clipboard.manager.ClipboardItem
import helium314.keyboard.latin.R

class SnippetKeyboardAdapter(private val onInsert: (String) -> Unit) : RecyclerView.Adapter<SnippetKeyboardAdapter.Holder>() {
    var items: List<ClipboardItem> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.clipboard_entry_key, parent, false) as ViewGroup,
    )
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(private val root: ViewGroup) : RecyclerView.ViewHolder(root) {
        private val text = root.findViewById<TextView>(R.id.clipboard_entry_text_content)
        private val image = root.findViewById<ImageView>(R.id.clipboard_entry_image_content)
        private val pin = root.findViewById<ImageView>(R.id.clipboard_entry_pinned_icon)
        init { root.setOnClickListener { (root.tag as? String)?.let(onInsert) } }
        fun bind(item: ClipboardItem) {
            root.tag = item.id
            image.visibility = android.view.View.GONE
            pin.visibility = if (item.favorite || item.pinned) android.view.View.VISIBLE else android.view.View.GONE
            val heading = item.title.ifBlank { item.shortcut.orEmpty() }
            text.text = if (heading.isBlank()) item.text.take(220) else "$heading\n${item.text.take(180)}"
            root.contentDescription = root.context.getString(
                R.string.clipboard_browser_insert_description, heading.ifBlank { item.text.take(40) }, item.shortcut.orEmpty(),
            )
        }
    }
}
