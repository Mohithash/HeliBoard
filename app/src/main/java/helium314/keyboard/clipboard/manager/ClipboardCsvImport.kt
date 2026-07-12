// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import java.util.UUID

data class CsvTable(val headers: List<String>, val rows: List<List<String>>)

data class CsvColumnMapping(
    val shortcut: Int,
    val text: Int,
    val title: Int? = null,
    val folder: Int? = null,
    val tags: Int? = null,
    val color: Int? = null,
    val alternatives: Int? = null,
)

data class CsvImportDraft(
    val categories: List<ClipboardFolder>,
    val items: List<ClipboardItem>,
    val rejectedRows: List<Int>,
    val warnings: List<String>,
)

object ClipboardCsvImporter {
    const val MAX_FILE_BYTES = 8 * 1024 * 1024
    const val MAX_ROWS = 20_000
    const val MAX_COLUMNS = 100
    const val MAX_CELL_CHARS = 1_000_000

    fun parse(raw: String): CsvTable {
        require(raw.toByteArray().size <= MAX_FILE_BYTES) { "CSV is larger than 8 MiB" }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        fun finishCell() {
            require(cell.length <= MAX_CELL_CHARS) { "CSV cell is too large" }
            row += cell.toString(); cell.clear()
            require(row.size <= MAX_COLUMNS) { "CSV has too many columns" }
        }
        fun finishRow() {
            finishCell()
            if (row.any(String::isNotEmpty)) rows += row
            row = mutableListOf()
            require(rows.size <= MAX_ROWS + 1) { "CSV has too many rows" }
        }
        while (index < raw.length) {
            val ch = raw[index]
            when {
                quoted && ch == '"' && raw.getOrNull(index + 1) == '"' -> { cell.append('"'); index++ }
                ch == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                !quoted && ch == ',' -> finishCell()
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && raw.getOrNull(index + 1) == '\n') index++
                    finishRow()
                }
                else -> cell.append(ch)
            }
            require(cell.length <= MAX_CELL_CHARS) { "CSV cell is too large" }
            index++
        }
        require(!quoted) { "CSV contains an unclosed quote" }
        if (cell.isNotEmpty() || row.isNotEmpty()) finishRow()
        require(rows.isNotEmpty()) { "CSV is empty" }
        val width = rows.maxOf(List<String>::size)
        val headers = rows.first().mapIndexed { column, value -> value.trim().ifBlank { "Column ${column + 1}" } } +
            List(width - rows.first().size) { "Column ${rows.first().size + it + 1}" }
        return CsvTable(headers, rows.drop(1).map { it + List(width - it.size) { "" } })
    }

    /** Guesses common names only. Users review and can map every column before import. */
    fun guess(table: CsvTable): CsvColumnMapping {
        fun find(vararg names: String) = table.headers.indexOfFirst { header ->
            names.any { header.trim().equals(it, true) }
        }.takeIf { it >= 0 }
        return CsvColumnMapping(
            shortcut = find("shortcut", "abbreviation", "trigger") ?: 0,
            text = find("text", "phrase", "expansion", "content") ?: minOf(1, table.headers.lastIndex),
            title = find("title", "name"), folder = find("folder", "category", "group"),
            tags = find("tags", "labels"), color = find("color", "colour"),
            alternatives = find("alternatives", "templates", "variants"),
        )
    }

    fun convert(table: CsvTable, mapping: CsvColumnMapping, now: Long = System.currentTimeMillis()): CsvImportDraft {
        val used = listOfNotNull(mapping.shortcut, mapping.text, mapping.title, mapping.folder, mapping.tags, mapping.color, mapping.alternatives)
        require(mapping.shortcut != mapping.text && used.all { it in table.headers.indices }) { "Review the CSV column mapping" }
        val rejected = mutableListOf<Int>()
        val warnings = mutableListOf<String>()
        val folderNames = linkedSetOf<String>()
        val provisional = table.rows.mapIndexedNotNull { rowIndex, row ->
            val shortcut = row[mapping.shortcut].trim()
            val text = row[mapping.text].replace("\u0000", "")
            if (ShortcutValidator.error(shortcut) { null } != null || text.isBlank()) {
                rejected += rowIndex + 2; return@mapIndexedNotNull null
            }
            val folder = mapping.folder?.let { row[it].trim().take(100) }?.takeIf(String::isNotBlank)
            folder?.let(folderNames::add)
            val alternatives = mapping.alternatives?.let { parseAlternatives(row[it]) }.orEmpty()
            val templates = (listOf(text) + alternatives).distinct().take(100)
            val color = mapping.color?.let { parseColor(row[it]) }
            if (mapping.color != null && row[mapping.color].isNotBlank() && color == null) warnings += "Row ${rowIndex + 2}: ignored invalid color"
            Triple(folder, color, ClipboardItem(
                id = UUID.randomUUID().toString(), kind = ClipboardItemKind.SNIPPET,
                title = mapping.title?.let { row[it].trim().take(200) }.orEmpty(), text = text,
                templates = templates, shortcut = shortcut, color = color,
                tags = mapping.tags?.let { parseTags(row[it]) }.orEmpty(), createdAt = now + rowIndex,
            ))
        }
        val duplicateShortcuts = provisional.groupBy { it.third.shortcut?.lowercase() }.filterValues { it.size > 1 }.keys
        if (duplicateShortcuts.isNotEmpty()) warnings += "Duplicate shortcuts in the CSV will follow the selected conflict policy"
        val categories = folderNames.mapIndexed { index, name ->
            ClipboardFolder("csv:${UUID.nameUUIDFromBytes(name.lowercase().toByteArray())}", name, DEFAULT_COLORS[index % DEFAULT_COLORS.size], index)
        }
        val byName = categories.associateBy { it.name }
        return CsvImportDraft(categories, provisional.map { (folder, _, item) -> item.copy(categoryId = folder?.let { byName[it]?.id }) }, rejected, warnings.distinct())
    }

    fun importAtomic(repository: ClipboardRepository, draft: CsvImportDraft, policy: ImportConflictPolicy): ImportResult =
        repository.importAtomic(draft.categories, draft.items, policy)

    private fun parseAlternatives(value: String) = value.split("|||", "\u001f").map(String::trim).filter(String::isNotBlank)
    private fun parseTags(value: String) = value.split(',', ';').map(String::trim).filter(String::isNotBlank).take(100).toSet()
    private fun parseColor(value: String): Long? {
        val normalized = value.trim().removePrefix("#")
        if (normalized.length !in setOf(6, 8) || normalized.any { it !in "0123456789abcdefABCDEF" }) return null
        val argb = if (normalized.length == 6) "FF$normalized" else normalized
        return argb.toULong(16).toLong()
    }

    private val DEFAULT_COLORS = listOf(0xFF3949AB, 0xFF00897B, 0xFF43A047, 0xFFF9A825, 0xFF8E24AA)
}

enum class ShortcutOwner { SNIPPET, AI, SEARCH, APP }
data class ShortcutCollision(val trigger: String, val owners: Set<ShortcutOwner>)

object ShortcutCollisionRegistry {
    fun collisions(entries: Map<ShortcutOwner, Collection<String>>): List<ShortcutCollision> = entries
        .flatMap { (owner, values) -> values.filter(String::isNotBlank).map { it.lowercase() to owner } }
        .groupBy({ it.first }, { it.second })
        .filterValues { it.distinct().size > 1 }
        .map { (trigger, owners) -> ShortcutCollision(trigger, owners.toSet()) }
        .sortedBy { it.trigger }

    fun error(trigger: String, owner: ShortcutOwner, entries: Map<ShortcutOwner, Collection<String>>): String? {
        val matches = entries.filterKeys { it != owner }.filterValues { values -> values.any { it.equals(trigger, true) } }.keys
        return matches.takeIf(Set<ShortcutOwner>::isNotEmpty)?.joinToString(prefix = "Also used by ") { it.name.lowercase() }
    }
}

data class SnippetBrowserFilter(
    val query: String = "",
    val categoryId: String? = null,
    val tags: Set<String> = emptySet(),
    val color: Long? = null,
    val favoritesOnly: Boolean = false,
    val recentOnly: Boolean = false,
)

object SnippetBrowser {
    fun load(repository: ClipboardRepository, filter: SnippetBrowserFilter, limit: Int = 100): List<ClipboardItem> {
        val page = repository.page(ClipboardQuery(
            text = filter.query, kind = ClipboardItemKind.SNIPPET, categoryId = filter.categoryId,
            favoriteOnly = filter.favoritesOnly, tags = filter.tags,
            sort = if (filter.recentOnly) ClipboardSort.UPDATED_DESC else ClipboardSort.MOST_USED, limit = limit,
        ))
        return page.items.filter { filter.color == null || it.color == filter.color }
    }

    fun shortcutSuggestions(items: List<ClipboardItem>, typed: String, limit: Int = 4): List<ClipboardItem> {
        val fragment = typed.takeLastWhile { !it.isWhitespace() }.lowercase()
        if (fragment.isBlank()) return emptyList()
        return items.filter { it.shortcut?.lowercase()?.startsWith(fragment) == true }
            .sortedWith(compareBy<ClipboardItem> { it.shortcut?.length }.thenByDescending { it.useCount }).take(limit)
    }
}
