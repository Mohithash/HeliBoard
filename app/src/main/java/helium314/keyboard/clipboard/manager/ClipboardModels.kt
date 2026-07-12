// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class ClipboardItemKind { CLIP, SNIPPET }

@Serializable
enum class ClipboardItemState { ACTIVE, ARCHIVED, TRASHED }

@Serializable
enum class TemplateSelectionMode { ASK, FIRST, RANDOM, SEQUENTIAL }

@Serializable
enum class SnippetFieldType { TEXT, MULTILINE, NUMBER, DATE, CHOICE, CHECKBOX }

/** A saved form definition. Runtime answers are deliberately never stored in clipboard items. */
@Serializable
data class SnippetFormField(
    val id: String,
    val label: String,
    val type: SnippetFieldType = SnippetFieldType.TEXT,
    val required: Boolean = false,
    val defaultValue: String? = null,
    val choices: List<String> = emptyList(),
    val minNumber: Double? = null,
    val maxNumber: Double? = null,
)

@Serializable
data class ClipboardFolder(
    val id: String,
    val name: String,
    val color: Long,
    val order: Int = 0,
)

@Serializable
data class ClipboardItem(
    val id: String,
    val kind: ClipboardItemKind,
    val title: String = "",
    val text: String,
    val templates: List<String> = listOf(text),
    val shortcut: String? = null,
    val shortcutCaseSensitive: Boolean = true,
    val shortcutWordBoundary: Boolean = true,
    val templateMode: TemplateSelectionMode = TemplateSelectionMode.FIRST,
    val formFields: List<SnippetFormField> = emptyList(),
    val categoryId: String? = null,
    val color: Long? = null,
    val tags: Set<String> = emptySet(),
    val pinned: Boolean = false,
    val favorite: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val lastUsedAt: Long? = null,
    val useCount: Long = 0,
    val sourcePackage: String? = null,
    val state: ClipboardItemState = ClipboardItemState.ACTIVE,
    /** Attachment reference owned by the keyboard's established clipboard store. */
    @Transient val legacyAttachment: LegacyClipboardAttachment? = null,
)

data class LegacyClipboardAttachment(
    val fileName: String,
    val mimeTypes: List<String>,
)

data class ClipboardQuery(
    val text: String = "",
    val kind: ClipboardItemKind? = null,
    val categoryId: String? = null,
    val favoriteOnly: Boolean = false,
    val state: ClipboardItemState = ClipboardItemState.ACTIVE,
    val tags: Set<String> = emptySet(),
    val sort: ClipboardSort = ClipboardSort.UPDATED_DESC,
    val limit: Int = 50,
    val offset: Int = 0,
)

enum class ClipboardSort { UPDATED_DESC, CREATED_DESC, TITLE_ASC, MOST_USED }

data class ClipboardPage(val items: List<ClipboardItem>, val total: Int, val hasMore: Boolean)

data class ClipboardStats(
    val itemCount: Long,
    val clipCount: Long,
    val snippetCount: Long,
    val trashedCount: Long,
    val encryptedContentBytes: Long,
    val databaseBytes: Long,
)

data class ClipboardLimits(
    /** Zero means that this application does not impose a count limit. */
    val maxItems: Int = 1_000,
    /** Zero means that this application does not impose an aggregate byte limit. */
    val maxBytes: Long = 8L * 1024 * 1024,
    /** Zero disables age eviction. */
    val retentionDays: Int = 30,
    val maxItemChars: Int = 100_000,
) {
    fun normalized() = copy(
        maxItems = maxItems.coerceIn(0, 1_000_000),
        maxBytes = maxBytes.coerceIn(0, 10L * 1024 * 1024 * 1024),
        retentionDays = retentionDays.coerceIn(0, 3650),
        maxItemChars = maxItemChars.coerceIn(32, 1_000_000),
    )
}

enum class ImportConflictPolicy { SKIP, REPLACE, RENAME }

data class ImportPreview(
    val categories: Int,
    val items: Int,
    val conflicts: Int,
    val warnings: List<String>,
)

data class ImportResult(val importedCategories: Int, val importedItems: Int, val skipped: Int)

