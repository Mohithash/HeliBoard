// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ClipboardExportSettings(
    val maxItems: Int = 1_000,
    val maxBytes: Long = 8L * 1024 * 1024,
    val retentionDays: Int = 30,
    val expansionDelimiters: Set<String> = setOf("SPACE", "TAB", "ENTER"),
)

@Serializable
data class ClipboardExportDocument(
    val schema: String = SCHEMA,
    val version: Int = VERSION,
    val exportedAt: Long,
    val categories: List<ClipboardFolder>,
    val items: List<ClipboardItem>,
    val settings: ClipboardExportSettings? = null,
) {
    companion object {
        const val SCHEMA = "https://heliboard.app/schemas/clipboard-v1"
        const val VERSION = 1
    }
}

class ClipboardTransfer(private val repository: ClipboardRepository) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; explicitNulls = false }

    fun export(settings: ClipboardExportSettings? = null, includeClips: Boolean = true): String {
        val items = ClipboardItemState.entries.flatMap { state -> all(state) }
            .filter { includeClips || it.kind == ClipboardItemKind.SNIPPET }
            // Source-app data and usage counters are intentionally not portable.
            .map { it.copy(sourcePackage = null, useCount = 0, lastUsedAt = null) }
        return json.encodeToString(ClipboardExportDocument(
            exportedAt = System.currentTimeMillis(), categories = repository.categories(), items = items, settings = settings,
        ))
    }

    fun parse(raw: String): ClipboardExportDocument {
        require(raw.toByteArray().size <= MAX_FILE_BYTES) { "Import is larger than 16 MiB" }
        require(maxJsonDepth(raw) <= MAX_JSON_DEPTH) { "Import nesting is too deep" }
        val document = json.decodeFromString<ClipboardExportDocument>(raw)
        require(document.schema == ClipboardExportDocument.SCHEMA && document.version == ClipboardExportDocument.VERSION) {
            "Unsupported clipboard schema"
        }
        require(document.categories.size <= MAX_CATEGORIES) { "Too many categories" }
        require(document.items.size <= MAX_ITEMS) { "Too many items" }
        require(document.categories.map { it.id }.distinct().size == document.categories.size) { "Duplicate category IDs" }
        require(document.items.map { it.id }.distinct().size == document.items.size) { "Duplicate item IDs" }
        val categoryIds = document.categories.map { it.id }.toSet() + repository.categories().map { it.id }
        document.categories.forEach {
            require(it.id.length in 1..100 && it.name.length in 1..100) { "Invalid category" }
        }
        document.items.forEach { item ->
            require(item.id.length in 1..100) { "Invalid item ID" }
            require(item.text.length <= MAX_ITEM_CHARS) { "Item is too large" }
            require(item.templates.size in 1..MAX_TEMPLATES && item.templates.all { it.length <= MAX_ITEM_CHARS }) {
                "Invalid templates"
            }
            require(item.tags.size <= MAX_TAGS && item.tags.all { it.length <= 50 }) { "Invalid tags" }
            require(SnippetFormValidator.validateSchema(item.formFields).isEmpty()) { "Invalid form schema" }
            item.categoryId?.let { require(it in categoryIds) { "Unknown category" } }
            if (item.kind == ClipboardItemKind.SNIPPET) {
                require(ShortcutValidator.error(item.shortcut) { null } == null) { "Invalid shortcut" }
            }
        }
        val shortcuts = document.items.filter { it.kind == ClipboardItemKind.SNIPPET }
            .mapNotNull { it.shortcut?.lowercase() }
        require(shortcuts.distinct().size == shortcuts.size) { "Duplicate shortcuts in import" }
        return document
    }

    fun preview(document: ClipboardExportDocument): ImportPreview {
        var conflicts = 0
        document.items.forEach { item ->
            if (repository.get(item.id) != null || item.shortcut?.let { repository.findByShortcut(it, false) } != null) conflicts++
        }
        val warnings = buildList {
            if (document.items.any { it.kind == ClipboardItemKind.CLIP }) add(WARNING_HISTORY)
            if (document.settings?.maxItems == 0 || document.settings?.maxBytes == 0L) add(WARNING_UNLIMITED)
        }
        return ImportPreview(document.categories.size, document.items.size, conflicts, warnings)
    }

    fun import(document: ClipboardExportDocument, policy: ImportConflictPolicy): ImportResult =
        repository.importAtomic(document.categories, document.items, policy)

    private fun all(state: ClipboardItemState): List<ClipboardItem> {
        val result = mutableListOf<ClipboardItem>()
        var offset = 0
        do {
            val page = repository.page(ClipboardQuery(state = state, limit = 200, offset = offset))
            result += page.items
            offset += page.items.size
        } while (page.hasMore && result.size <= MAX_ITEMS)
        return result
    }

    private fun maxJsonDepth(raw: String): Int {
        var depth = 0
        var max = 0
        var quoted = false
        var escaped = false
        raw.forEach { ch ->
            if (escaped) { escaped = false; return@forEach }
            if (quoted && ch == '\\') { escaped = true; return@forEach }
            if (ch == '"') { quoted = !quoted; return@forEach }
            if (!quoted && (ch == '{' || ch == '[')) { depth++; max = maxOf(max, depth) }
            if (!quoted && (ch == '}' || ch == ']')) { depth--; require(depth >= 0) { "Malformed JSON" } }
        }
        require(!quoted && depth == 0) { "Malformed JSON" }
        return max
    }

    companion object {
        const val MAX_FILE_BYTES = 16 * 1024 * 1024
        const val MAX_JSON_DEPTH = 24
        const val MAX_CATEGORIES = 1_000
        const val MAX_ITEMS = 20_000
        const val MAX_ITEM_CHARS = 1_000_000
        const val MAX_TEMPLATES = 100
        const val MAX_TAGS = 100
        const val WARNING_HISTORY = "history"
        const val WARNING_UNLIMITED = "unlimited"
    }
}
