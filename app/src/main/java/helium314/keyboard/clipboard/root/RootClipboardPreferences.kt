// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import android.content.Context
import helium314.keyboard.latin.utils.prefs

object RootClipboardPreferences {
    const val ENABLED = "root_clipboard_enabled"
    const val ROOT_GRANTED = "root_clipboard_root_granted"
    const val PAUSED = "root_clipboard_paused"
    const val STATUS = "root_clipboard_status"
    const val RETENTION_HOURS = "root_clipboard_retention_hours"
    const val MAX_ITEMS = "root_clipboard_max_items"
    const val MAX_BYTES = "root_clipboard_max_bytes"
    const val MAX_ITEM_CHARS = "root_clipboard_max_item_chars"

    fun limits(context: Context) = context.prefs().run {
        ClipboardStoreLimits(
            getInt(RETENTION_HOURS, 24), getInt(MAX_ITEMS, 100),
            getInt(MAX_BYTES, 256 * 1024), getInt(MAX_ITEM_CHARS, 4_000),
        ).normalized()
    }
}
