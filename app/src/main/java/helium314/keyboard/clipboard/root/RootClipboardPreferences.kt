// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import android.content.Context
import helium314.keyboard.clipboard.manager.ClipboardLimits
import helium314.keyboard.latin.utils.prefs

object RootClipboardPreferences {
    const val ENABLED = "root_clipboard_enabled"
    const val ROOT_GRANTED = "root_clipboard_root_granted"
    const val PAUSED = "root_clipboard_paused"
    const val STATUS = "root_clipboard_status"
    const val RETENTION_HOURS = "root_clipboard_retention_hours"
    const val RETENTION_DAYS = "root_clipboard_retention_days"
    const val MAX_ITEMS = "root_clipboard_max_items"
    const val MAX_BYTES = "root_clipboard_max_bytes"
    const val MAX_ITEM_CHARS = "root_clipboard_max_item_chars"

    fun limits(context: Context) = context.prefs().run {
        ClipboardLimits(
            maxItems = getInt(MAX_ITEMS, 1_000),
            maxBytes = getLongCompat(MAX_BYTES, 8L * 1024 * 1024),
            retentionDays = if (contains(RETENTION_DAYS)) getInt(RETENTION_DAYS, 30)
                else (getInt(RETENTION_HOURS, 24) / 24).coerceAtLeast(1),
            maxItemChars = getInt(MAX_ITEM_CHARS, 100_000),
        ).normalized()
    }

    private fun android.content.SharedPreferences.getLongCompat(key: String, default: Long): Long =
        runCatching { getLong(key, default) }.getOrElse { getInt(key, default.toInt()).toLong() }
}
