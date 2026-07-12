// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import helium314.keyboard.clipboard.root.AndroidClipboardBlobCipher
import helium314.keyboard.clipboard.root.BlobCipher
import helium314.keyboard.clipboard.root.ClipboardStoreLimits
import helium314.keyboard.clipboard.root.SecureClipboardStore
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.database.ClipboardDao
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@Serializable
private data class EncryptedItemContent(
    val text: String,
    val templates: List<String>,
    val formFields: List<SnippetFormField> = emptyList(),
    val legacyAttachment: EncryptedLegacyAttachment? = null,
)

@Serializable
private data class EncryptedLegacyAttachment(val fileName: String, val mimeTypes: List<String>)

data class LegacyClipboardRecord(
    val id: Long,
    val timestamp: Long,
    val pinned: Boolean,
    val text: String?,
    val fileName: String?,
    val mimeTypes: List<String>?,
)

data class LegacyClipboardSyncResult(val inserted: Int, val updated: Int, val removed: Int)

class SqliteClipboardRepository(
    private val databaseFile: File,
    private val cipher: BlobCipher,
    private val now: () -> Long = System::currentTimeMillis,
) : ClipboardRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val db: SQLiteDatabase

    init {
        databaseFile.parentFile?.mkdirs()
        db = SQLiteDatabase.openOrCreateDatabase(databaseFile, null)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL(CREATE_CATEGORIES)
        db.execSQL(CREATE_ITEMS)
        db.execSQL(CREATE_LEGACY_MAP)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_clip_items_page ON clip_items(state, kind, updated_at DESC)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_clip_items_shortcut ON clip_items(shortcut COLLATE NOCASE) WHERE shortcut IS NOT NULL AND kind='SNIPPET'")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_clip_items_category ON clip_items(category_id)")
        db.version = 1
    }

    @Synchronized
    override fun page(query: ClipboardQuery): ClipboardPage {
        val safeLimit = query.limit.coerceIn(1, 200)
        val safeOffset = query.offset.coerceAtLeast(0)
        if (query.text.isNotBlank()) return searchPage(query, safeLimit, safeOffset)
        val candidates = selectMetadata(query, safeLimit, safeOffset)
        val page = candidates
        val total = countMetadata(query)
        return ClipboardPage(page, total, safeOffset + page.size < total)
    }

    @Synchronized
    override fun get(id: String): ClipboardItem? = db.query(
        "clip_items", null, "id=?", arrayOf(id), null, null, null, "1",
    ).use { if (it.moveToFirst()) readItem(it) else null }

    @Synchronized
    override fun findByShortcut(shortcut: String, caseSensitive: Boolean): ClipboardItem? {
        val clause = if (caseSensitive) "shortcut=?" else "shortcut=? COLLATE NOCASE"
        return db.query("clip_items", null, "$clause AND kind=? AND state=?",
            arrayOf(shortcut, ClipboardItemKind.SNIPPET.name, ClipboardItemState.ACTIVE.name), null, null, null, "1")
            .use { if (it.moveToFirst()) readItem(it) else null }
    }

    @Synchronized
    override fun upsert(item: ClipboardItem, rejectShortcutConflict: Boolean): ClipboardItem {
        validateItem(item, rejectShortcutConflict)
        writeItem(item)
        return item
    }

    @Synchronized
    override fun capture(text: String, sourcePackage: String?, limits: ClipboardLimits): CaptureResult {
        val clean = text.replace("\u0000", "").trim()
        val safe = limits.normalized()
        if (clean.isEmpty()) return CaptureResult.REJECTED_EMPTY
        if (clean.length > safe.maxItemChars || (safe.maxBytes != 0L && clean.toByteArray().size > safe.maxBytes)) {
            return CaptureResult.REJECTED_TOO_LARGE
        }
        val digest = digest(clean)
        val existing = db.query("clip_items", arrayOf("id"), "content_digest=? AND kind=?",
            arrayOf(digest, ClipboardItemKind.CLIP.name), null, null, null, "1")
            .use { if (it.moveToFirst()) it.getString(0) else null }
        val timestamp = now()
        if (existing != null) {
            val old = get(existing) ?: return CaptureResult.REJECTED_EMPTY
            writeItem(old.copy(updatedAt = timestamp, lastUsedAt = timestamp, sourcePackage = sourcePackage,
                state = ClipboardItemState.ACTIVE, useCount = old.useCount + 1))
            return CaptureResult.UPDATED_DUPLICATE
        }
        val item = ClipboardItem(
            id = UUID.randomUUID().toString(), kind = ClipboardItemKind.CLIP, text = clean,
            createdAt = timestamp, updatedAt = timestamp, sourcePackage = sourcePackage,
        )
        writeItem(item)
        prune(safe)
        return CaptureResult.INSERTED
    }

    @Synchronized
    override fun updateState(ids: Set<String>, state: ClipboardItemState) = bulkUpdate(ids) {
        put("state", state.name); put("updated_at", now())
    }

    @Synchronized
    override fun setPinned(ids: Set<String>, pinned: Boolean) = bulkUpdate(ids) {
        put("pinned", pinned.asInt()); put("updated_at", now())
    }

    @Synchronized
    override fun setFavorite(ids: Set<String>, favorite: Boolean) = bulkUpdate(ids) {
        put("favorite", favorite.asInt()); put("updated_at", now())
    }

    @Synchronized
    override fun deletePermanently(ids: Set<String>) {
        if (ids.isEmpty()) return
        db.delete("clip_items", "id IN (${placeholders(ids.size)})", ids.toTypedArray())
    }

    @Synchronized
    override fun clearHistory(includePinned: Boolean, includeTrash: Boolean): Int {
        val clauses = mutableListOf("kind=?")
        val args = mutableListOf(ClipboardItemKind.CLIP.name)
        if (!includePinned) clauses += "pinned=0"
        if (!includeTrash) { clauses += "state=?"; args += ClipboardItemState.ACTIVE.name }
        return db.delete("clip_items", clauses.joinToString(" AND "), args.toTypedArray())
    }

    @Synchronized
    override fun categories(): List<ClipboardFolder> = db.query(
        "clip_categories", null, null, null, null, null, "sort_order ASC, name COLLATE NOCASE ASC",
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(readCategory(cursor)) } }

    @Synchronized
    override fun upsertCategory(category: ClipboardFolder): ClipboardFolder {
        require(category.name.trim().isNotEmpty() && category.name.length <= 100)
        val value = category.copy(id = category.id.ifBlank { UUID.randomUUID().toString() }, name = category.name.trim())
        val cv = ContentValues().apply {
            put("id", value.id); put("name", value.name); put("color", value.color); put("sort_order", value.order)
        }
        db.insertWithOnConflict("clip_categories", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return value
    }

    @Synchronized
    override fun deleteCategory(id: String) { db.delete("clip_categories", "id=?", arrayOf(id)) }

    @Synchronized
    override fun stats(): ClipboardStats {
        fun count(where: String? = null, args: Array<String>? = null) = db.rawQuery(
            "SELECT COUNT(*) FROM clip_items" + if (where == null) "" else " WHERE $where", args,
        ).use { it.moveToFirst(); it.getLong(0) }
        val encryptedBytes = db.rawQuery("SELECT COALESCE(SUM(LENGTH(content)),0) FROM clip_items", null)
            .use { it.moveToFirst(); it.getLong(0) }
        return ClipboardStats(
            count(), count("kind=?", arrayOf(ClipboardItemKind.CLIP.name)),
            count("kind=?", arrayOf(ClipboardItemKind.SNIPPET.name)),
            count("state=?", arrayOf(ClipboardItemState.TRASHED.name)), encryptedBytes,
            databaseFile.length() + File(databaseFile.path + "-wal").length(),
        )
    }

    @Synchronized
    override fun prune(limits: ClipboardLimits): Int {
        val safe = limits.normalized()
        val evictable = selectAllEvictable()
        val cutoff = if (safe.retentionDays == 0) Long.MIN_VALUE else now() - safe.retentionDays * DAY_MS
        var remainingBytes = stats().encryptedContentBytes
        val remove = mutableSetOf<String>()
        evictable.sortedBy { it.createdAt }.forEach { item ->
            val size = encryptedSize(item.id)
            val ageExpired = item.createdAt < cutoff
            val countExceeded = safe.maxItems != 0 && activeClipCount() - remove.size > safe.maxItems
            val bytesExceeded = safe.maxBytes != 0L && remainingBytes > safe.maxBytes
            if (ageExpired || countExceeded || bytesExceeded) {
                remove += item.id; remainingBytes -= size
            }
        }
        deletePermanently(remove)
        return remove.size
    }

    @Synchronized
    override fun importAtomic(
        categories: List<ClipboardFolder>, items: List<ClipboardItem>, conflictPolicy: ImportConflictPolicy,
    ): ImportResult {
        categories.forEach { require(it.name.trim().isNotEmpty() && it.name.length <= 100) }
        items.forEach { validateItem(it, false) }
        return transaction {
        var importedCategories = 0
        var importedItems = 0
        var skipped = 0
        categories.forEach { category ->
            val exists = db.rawQuery("SELECT 1 FROM clip_categories WHERE id=?", arrayOf(category.id)).use { it.moveToFirst() }
            when {
                exists && conflictPolicy == ImportConflictPolicy.SKIP -> skipped++
                else -> { upsertCategory(category); importedCategories++ }
            }
        }
        items.forEach { source ->
            val idConflict = get(source.id) != null
            val shortcutConflict = source.shortcut?.let { findByShortcut(it, false) }
            when {
                (idConflict || shortcutConflict != null) && conflictPolicy == ImportConflictPolicy.SKIP -> skipped++
                else -> {
                    if (conflictPolicy == ImportConflictPolicy.REPLACE && shortcutConflict != null && shortcutConflict.id != source.id) {
                        deletePermanently(setOf(shortcutConflict.id))
                    }
                    val item = if (conflictPolicy == ImportConflictPolicy.RENAME && (idConflict || shortcutConflict != null)) {
                        val suffix = shortId()
                        source.copy(id = UUID.randomUUID().toString(), title = "${source.title} (imported)",
                            shortcut = source.shortcut?.let { "$it-$suffix" })
                    } else source
                    writeItem(item); importedItems++
                }
            }
        }
            ImportResult(importedCategories, importedItems, skipped)
        }
    }

    /**
     * Atomically mirrors the complete clipboard used by the keyboard UI into this repository.
     * Stable mapping rows and content-digest adoption make this safe to run whenever a consumer
     * opens the manager; repeated runs do not create duplicate clips.
     */
    @Synchronized
    fun syncLegacySnapshot(records: List<LegacyClipboardRecord>): LegacyClipboardSyncResult = transaction {
        val seen = records.mapTo(mutableSetOf()) { it.id }
        var inserted = 0
        var updated = 0
        records.sortedBy { it.timestamp }.forEach { record ->
            if (upsertLegacyRecord(record)) inserted++ else updated++
        }

        val staleMappings = db.query("legacy_clip_map", arrayOf("legacy_id", "item_id"), null, null, null, null, null)
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        if (cursor.getLong(0) !in seen) add(cursor.getLong(0) to cursor.getString(1))
                    }
                }
            }
        staleMappings.forEach { (legacyId, itemId) ->
            db.delete("legacy_clip_map", "legacy_id=?", arrayOf(legacyId.toString()))
            // A digest match may have adopted a manager/root-captured item. Only bridge-owned
            // rows are deleted when the legacy keyboard history no longer contains the entry.
            if (itemId.startsWith(LEGACY_ID_PREFIX)) db.delete("clip_items", "id=?", arrayOf(itemId))
        }
        LegacyClipboardSyncResult(inserted, updated, staleMappings.size)
    }

    /** Mirrors one write without interpreting other legacy mappings as deleted. */
    @Synchronized
    fun mirrorLegacyRecord(record: LegacyClipboardRecord) = transaction { upsertLegacyRecord(record) }

    @Synchronized
    fun removeLegacyRecords(ids: Set<Long>) = transaction {
        ids.forEach { legacyId ->
            val itemId = mappedItemId(legacyId) ?: return@forEach
            db.delete("legacy_clip_map", "legacy_id=?", arrayOf(legacyId.toString()))
            if (itemId.startsWith(LEGACY_ID_PREFIX)) db.delete("clip_items", "id=?", arrayOf(itemId))
        }
    }

    override fun close() { db.close() }

    private fun upsertLegacyRecord(record: LegacyClipboardRecord): Boolean {
        val mappedId = mappedItemId(record.id)
        val digestMatch = record.text?.takeIf { it.isNotBlank() }?.let { text ->
            db.query(
                "clip_items", arrayOf("id"), "content_digest=? AND kind=?",
                arrayOf(digest(text), ClipboardItemKind.CLIP.name), null, null, null, "1",
            ).use { if (it.moveToFirst()) it.getString(0) else null }
        }
        val itemId = mappedId ?: digestMatch ?: legacyItemId(record.id)
        val old = get(itemId)
        val attachment = record.fileName?.let {
            LegacyClipboardAttachment(it, record.mimeTypes.orEmpty().ifEmpty { listOf("*/*") })
        }
        val displayText = record.text.orEmpty()
        val item = (old ?: ClipboardItem(
            id = itemId,
            kind = ClipboardItemKind.CLIP,
            text = displayText,
            createdAt = record.timestamp,
        )).copy(
            // Attachment names and clipboard labels stay inside the encrypted content blob.
            // The manager derives a display label only after decryption.
            title = if (attachment == null) old?.title.orEmpty() else "",
            text = displayText,
            templates = listOf(displayText),
            pinned = record.pinned,
            createdAt = minOf(old?.createdAt ?: record.timestamp, record.timestamp),
            updatedAt = record.timestamp,
            state = ClipboardItemState.ACTIVE,
            legacyAttachment = attachment,
        )
        writeItem(item)
        putLegacyMapping(record.id, itemId)
        return old == null
    }

    private fun mappedItemId(legacyId: Long): String? = db.query(
        "legacy_clip_map", arrayOf("item_id"), "legacy_id=?", arrayOf(legacyId.toString()),
        null, null, null, "1",
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun putLegacyMapping(legacyId: Long, itemId: String) {
        val cv = ContentValues().apply { put("legacy_id", legacyId); put("item_id", itemId) }
        db.insertWithOnConflict("legacy_clip_map", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun selectMetadata(query: ClipboardQuery, limit: Int, offset: Int): List<ClipboardItem> {
        val (where, args) = where(query)
        val order = when (query.sort) {
            ClipboardSort.UPDATED_DESC -> "pinned DESC, updated_at DESC"
            ClipboardSort.CREATED_DESC -> "pinned DESC, created_at DESC"
            ClipboardSort.TITLE_ASC -> "title COLLATE NOCASE ASC"
            ClipboardSort.MOST_USED -> "use_count DESC, updated_at DESC"
        }
        return db.query("clip_items", null, where, args, null, null, order, "$offset,$limit").use { cursor ->
            buildList { while (cursor.moveToNext()) runCatching { readItem(cursor) }.getOrNull()?.let(::add) }
        }
    }

    private fun searchPage(query: ClipboardQuery, limit: Int, offset: Int): ClipboardPage {
        val (where, args) = where(query)
        val order = when (query.sort) {
            ClipboardSort.UPDATED_DESC -> "pinned DESC, updated_at DESC"
            ClipboardSort.CREATED_DESC -> "pinned DESC, created_at DESC"
            ClipboardSort.TITLE_ASC -> "title COLLATE NOCASE ASC"
            ClipboardSort.MOST_USED -> "use_count DESC, updated_at DESC"
        }
        var matches = 0
        val result = mutableListOf<ClipboardItem>()
        db.query("clip_items", null, where, args, null, null, order).use { cursor ->
            while (cursor.moveToNext()) {
                val item = runCatching { readItem(cursor) }.getOrNull() ?: continue
                val hit = item.title.contains(query.text, true) || item.text.contains(query.text, true) ||
                    item.tags.any { it.contains(query.text, true) } || item.shortcut?.contains(query.text, true) == true
                if (!hit) continue
                if (matches in offset until offset + limit) result += item
                matches++
            }
        }
        return ClipboardPage(result, matches, offset + result.size < matches)
    }

    private fun countMetadata(query: ClipboardQuery): Int {
        val (where, args) = where(query)
        return db.rawQuery("SELECT COUNT(*) FROM clip_items WHERE $where", args).use { it.moveToFirst(); it.getInt(0) }
    }

    private fun where(query: ClipboardQuery): Pair<String, Array<String>> {
        val clauses = mutableListOf("state=?")
        val args = mutableListOf(query.state.name)
        query.kind?.let { clauses += "kind=?"; args += it.name }
        query.categoryId?.let { clauses += "category_id=?"; args += it }
        if (query.favoriteOnly) clauses += "favorite=1"
        query.tags.forEach { clauses += "(',' || tags || ',') LIKE ?"; args += "%,${escapeTag(it)},%" }
        return clauses.joinToString(" AND ") to args.toTypedArray()
    }

    private fun readItem(c: Cursor): ClipboardItem {
        fun idx(name: String) = c.getColumnIndexOrThrow(name)
        val content = json.decodeFromString<EncryptedItemContent>(cipher.decrypt(c.getBlob(idx("content"))).toString(Charsets.UTF_8))
        return ClipboardItem(
            id = c.getString(idx("id")), kind = ClipboardItemKind.valueOf(c.getString(idx("kind"))),
            title = c.getString(idx("title")), text = content.text, templates = content.templates,
            shortcut = c.getString(idx("shortcut")), shortcutCaseSensitive = c.getInt(idx("case_sensitive")) != 0,
            shortcutWordBoundary = c.getInt(idx("word_boundary")) != 0,
            templateMode = TemplateSelectionMode.valueOf(c.getString(idx("template_mode"))),
            formFields = content.formFields,
            categoryId = c.getString(idx("category_id")), color = if (c.isNull(idx("color"))) null else c.getLong(idx("color")),
            tags = decodeTags(c.getString(idx("tags"))), pinned = c.getInt(idx("pinned")) != 0,
            favorite = c.getInt(idx("favorite")) != 0, createdAt = c.getLong(idx("created_at")),
            updatedAt = c.getLong(idx("updated_at")), lastUsedAt = if (c.isNull(idx("last_used_at"))) null else c.getLong(idx("last_used_at")),
            useCount = c.getLong(idx("use_count")), sourcePackage = c.getString(idx("source_package")),
            state = ClipboardItemState.valueOf(c.getString(idx("state"))),
            legacyAttachment = content.legacyAttachment?.let { LegacyClipboardAttachment(it.fileName, it.mimeTypes) },
        )
    }

    private fun writeItem(item: ClipboardItem) {
        val content = EncryptedItemContent(
            item.text,
            item.templates.ifEmpty { listOf(item.text) },
            item.formFields,
            item.legacyAttachment?.let { EncryptedLegacyAttachment(it.fileName, it.mimeTypes) },
        )
        val cv = ContentValues().apply {
            put("id", item.id); put("kind", item.kind.name); put("title", item.title.take(200))
            put("content", cipher.encrypt(json.encodeToString(content).toByteArray()))
            put("content_digest", digest(item.text)); put("shortcut", item.shortcut?.trim())
            put("case_sensitive", item.shortcutCaseSensitive.asInt()); put("word_boundary", item.shortcutWordBoundary.asInt())
            put("template_mode", item.templateMode.name); put("category_id", item.categoryId); put("color", item.color)
            put("tags", encodeTags(item.tags)); put("pinned", item.pinned.asInt()); put("favorite", item.favorite.asInt())
            put("created_at", item.createdAt); put("updated_at", item.updatedAt); put("last_used_at", item.lastUsedAt)
            put("use_count", item.useCount); put("source_package", item.sourcePackage); put("state", item.state.name)
        }
        val result = db.insertWithOnConflict("clip_items", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        if (result < 0) throw SQLiteException("Could not store clipboard item")
    }

    private fun validateItem(item: ClipboardItem, rejectShortcutConflict: Boolean) {
        require(item.text.length <= 1_000_000 && item.templates.size <= 100)
        require(item.templates.all { it.length <= 1_000_000 })
        require(SnippetFormValidator.validateSchema(item.formFields).isEmpty()) {
            SnippetFormValidator.validateSchema(item.formFields).joinToString("; ")
        }
        if (item.kind == ClipboardItemKind.SNIPPET) {
            val error = ShortcutValidator.error(item.shortcut, item.id) { findByShortcut(it, false) }
            if (rejectShortcutConflict) require(error == null) { error.orEmpty() }
        }
    }

    private fun bulkUpdate(ids: Set<String>, values: ContentValues.() -> Unit) {
        if (ids.isEmpty()) return
        db.update("clip_items", ContentValues().apply(values), "id IN (${placeholders(ids.size)})", ids.toTypedArray())
    }

    private fun selectAllEvictable(): List<ClipboardItem> = db.query(
        "clip_items", null, "kind=? AND pinned=0 AND state=?",
        arrayOf(ClipboardItemKind.CLIP.name, ClipboardItemState.ACTIVE.name), null, null, "created_at ASC",
    ).use { cursor -> buildList { while (cursor.moveToNext()) runCatching { readItem(cursor) }.getOrNull()?.let(::add) } }

    private fun encryptedSize(id: String): Long = db.rawQuery("SELECT LENGTH(content) FROM clip_items WHERE id=?", arrayOf(id))
        .use { if (it.moveToFirst()) it.getLong(0) else 0L }
    private fun activeClipCount(): Int = db.rawQuery("SELECT COUNT(*) FROM clip_items WHERE state=? AND kind=?",
        arrayOf(ClipboardItemState.ACTIVE.name, ClipboardItemKind.CLIP.name))
        .use { it.moveToFirst(); it.getInt(0) }

    private inline fun <T> transaction(block: () -> T): T {
        db.beginTransaction()
        return try { block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    private fun readCategory(c: Cursor) = ClipboardFolder(c.getString(0), c.getString(1), c.getLong(2), c.getInt(3))
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun encodeTags(tags: Set<String>) = tags.map(::escapeTag).filter(String::isNotBlank).distinct().joinToString(",")
    private fun decodeTags(value: String?) = value.orEmpty().split(',').map(String::trim).filter(String::isNotBlank).toSet()
    private fun escapeTag(value: String) = value.trim().replace(",", "").take(50)
    private fun placeholders(count: Int) = List(count) { "?" }.joinToString(",")
    private fun Boolean.asInt() = if (this) 1 else 0
    private fun shortId() = UUID.randomUUID().toString().take(6)
    private fun legacyItemId(id: Long) = "$LEGACY_ID_PREFIX$id"

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val LEGACY_ID_PREFIX = "legacy:"
        private const val CREATE_CATEGORIES = """
            CREATE TABLE IF NOT EXISTS clip_categories(
                id TEXT PRIMARY KEY, name TEXT NOT NULL, color INTEGER NOT NULL, sort_order INTEGER NOT NULL DEFAULT 0
            )
        """
        private const val CREATE_ITEMS = """
            CREATE TABLE IF NOT EXISTS clip_items(
                id TEXT PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL DEFAULT '', content BLOB NOT NULL,
                content_digest TEXT NOT NULL, shortcut TEXT, case_sensitive INTEGER NOT NULL DEFAULT 1,
                word_boundary INTEGER NOT NULL DEFAULT 1, template_mode TEXT NOT NULL DEFAULT 'FIRST',
                category_id TEXT REFERENCES clip_categories(id) ON DELETE SET NULL, color INTEGER, tags TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0, favorite INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL, last_used_at INTEGER, use_count INTEGER NOT NULL DEFAULT 0,
                source_package TEXT, state TEXT NOT NULL DEFAULT 'ACTIVE'
            )
        """
        private const val CREATE_LEGACY_MAP = """
            CREATE TABLE IF NOT EXISTS legacy_clip_map(
                legacy_id INTEGER PRIMARY KEY, item_id TEXT NOT NULL UNIQUE
                    REFERENCES clip_items(id) ON DELETE CASCADE
            )
        """
    }
}

object ClipboardRepositoryProvider {
    fun open(context: Context): SqliteClipboardRepository {
        val repository = openRaw(context)
        migrateLegacy(context, repository)
        ClipboardDao.getInstance(context)?.getAll()?.let { repository.syncLegacySnapshot(it.map(::legacyRecord)) }
        return repository
    }

    /** One-way compatibility write used by the established keyboard clipboard. */
    fun mirrorLegacyWrite(context: Context, entry: ClipboardHistoryEntry) {
        runCatching { openRaw(context).use { it.mirrorLegacyRecord(legacyRecord(entry)) } }
    }

    /** Removes only entries previously mapped from the established keyboard clipboard. */
    fun mirrorLegacyDelete(context: Context, entries: Collection<ClipboardHistoryEntry>) {
        if (entries.isEmpty()) return
        runCatching { openRaw(context).use { it.removeLegacyRecords(entries.mapTo(mutableSetOf()) { entry -> entry.id }) } }
    }

    private fun openRaw(context: Context) = SqliteClipboardRepository(
        File(context.noBackupFilesDir, "clipboard_manager/clipboard.db"), AndroidClipboardBlobCipher(),
    )

    private fun legacyRecord(entry: ClipboardHistoryEntry) = LegacyClipboardRecord(
        id = entry.id,
        timestamp = entry.timeStamp,
        pinned = entry.isPinned,
        text = entry.text,
        fileName = entry.filename,
        mimeTypes = entry.mimeTypes,
    )

    private fun migrateLegacy(context: Context, repository: ClipboardRepository) {
        val marker = File(context.noBackupFilesDir, "clipboard_manager/legacy_v1_migrated")
        if (marker.exists()) return
        val legacyFile = File(context.noBackupFilesDir, "root_clipboard.enc")
        if (!legacyFile.exists()) { marker.parentFile?.mkdirs(); marker.writeText("none"); return }
        runCatching {
            val legacy = SecureClipboardStore(legacyFile, AndroidClipboardBlobCipher()).entries(
                ClipboardStoreLimits(retentionHours = 24 * 30, maxItems = 500, maxTotalBytes = 4 * 1024 * 1024),
            )
            legacy.sortedBy { it.createdAt }.forEach {
                repository.capture(it.text, it.sourcePackage, ClipboardLimits(maxItems = 0, maxBytes = 0, retentionDays = 0))
            }
            legacyFile.renameTo(File(legacyFile.path + ".migrated"))
            marker.parentFile?.mkdirs(); marker.writeText("ok:${legacy.size}")
        }
    }
}
