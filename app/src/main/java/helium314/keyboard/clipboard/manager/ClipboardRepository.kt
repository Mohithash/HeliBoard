// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

interface ClipboardRepository : AutoCloseable {
    fun page(query: ClipboardQuery = ClipboardQuery()): ClipboardPage
    fun get(id: String): ClipboardItem?
    fun findByShortcut(shortcut: String, caseSensitive: Boolean = true): ClipboardItem?
    fun upsert(item: ClipboardItem, rejectShortcutConflict: Boolean = true): ClipboardItem
    fun capture(text: String, sourcePackage: String?, limits: ClipboardLimits): CaptureResult
    fun updateState(ids: Set<String>, state: ClipboardItemState)
    fun setPinned(ids: Set<String>, pinned: Boolean)
    fun setFavorite(ids: Set<String>, favorite: Boolean)
    fun deletePermanently(ids: Set<String>)
    fun clearHistory(includePinned: Boolean = false, includeTrash: Boolean = false): Int
    fun categories(): List<ClipboardFolder>
    fun upsertCategory(category: ClipboardFolder): ClipboardFolder
    fun deleteCategory(id: String)
    fun stats(): ClipboardStats
    fun prune(limits: ClipboardLimits): Int
    fun importAtomic(
        categories: List<ClipboardFolder>,
        items: List<ClipboardItem>,
        conflictPolicy: ImportConflictPolicy,
    ): ImportResult
    override fun close() = Unit
}

enum class CaptureResult { INSERTED, UPDATED_DUPLICATE, REJECTED_EMPTY, REJECTED_TOO_LARGE }

object ShortcutValidator {
    private val allowed = Regex("^[^\\s\\p{Cc}]{1,64}$")

    fun error(shortcut: String?, ownId: String? = null, existing: (String) -> ClipboardItem?): String? {
        val value = shortcut?.trim().orEmpty()
        if (value.isEmpty()) return "Shortcut is required"
        if (!allowed.matches(value)) return "Use 1–64 non-space characters"
        val conflict = existing(value)
        if (conflict != null && conflict.id != ownId) return "Shortcut is already used"
        return null
    }
}
