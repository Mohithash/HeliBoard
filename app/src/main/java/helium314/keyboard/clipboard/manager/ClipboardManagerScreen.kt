// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ProductIdentity
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ClipboardManagerRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val repositoryResult = remember { runCatching { ClipboardRepositoryProvider.open(context) } }
    val repository = repositoryResult.getOrNull()
    if (repository == null) {
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.clipboard_manager_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.clipboard_manager_error, repositoryResult.exceptionOrNull()?.message.orEmpty()))
            }
        }
        return
    }
    DisposableEffect(repository) { onDispose { repository.close() } }
    val state = remember { ClipboardManagerState() }
    val scope = rememberCoroutineScope()
    var editItem by remember { mutableStateOf<ClipboardItem?>(null) }
    var editCategory by remember { mutableStateOf<ClipboardFolder?>(null) }
    var importDocument by remember { mutableStateOf<ClipboardExportDocument?>(null) }
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var showStats by remember { mutableStateOf(false) }
    var showExportChoice by remember { mutableStateOf(false) }
    var exportIncludeClips by remember { mutableStateOf(false) }

    fun reload(append: Boolean = false) {
        scope.launch {
            state.busy = true; state.error = null
            runCatching {
                withContext(Dispatchers.IO) {
                    val offset = if (append) state.page.items.size else 0
                    Triple(
                        if (state.tab == ClipboardManagerTab.CATEGORIES) ClipboardPage(emptyList(), 0, false)
                        else repository.page(state.query(offset)),
                        repository.categories(),
                        repository.stats(),
                    )
                }
            }.onSuccess { (loaded, categories, stats) ->
                state.page = if (append) loaded.copy(items = state.page.items + loaded.items) else loaded
                state.categories = categories; state.stats = stats; state.selected = emptySet()
            }.onFailure { state.error = it.message.orEmpty() }
            state.busy = false
        }
    }
    LaunchedEffect(state.tab, state.sort) { reload() }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val prefs = context.prefs()
                val settings = ClipboardExportSettings(
                    prefs.getInt("root_clipboard_max_items", 1_000),
                    runCatching { prefs.getLong("root_clipboard_max_bytes", 8L * 1024 * 1024) }.getOrDefault(8L * 1024 * 1024),
                    prefs.getInt("root_clipboard_retention_days", 30),
                    prefs.getStringSet(TextExpansionCoordinator.PREF_DELIMITERS, null) ?: setOf("SPACE", "TAB", "ENTER"),
                )
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                    it.write(ClipboardTransfer(repository).export(settings, includeClips = exportIncludeClips))
                } ?: error("Cannot open destination")
            }.onFailure { state.message = it.message }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            state.busy = true
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("Cannot read file")
                }
                ClipboardTransfer(repository).parse(raw)
            }.onSuccess {
                importDocument = it; importPreview = ClipboardTransfer(repository).preview(it)
            }.onFailure { state.message = it.message }
            state.busy = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.clipboard_manager_title)) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    TextButton(onClick = { showStats = true }) { Text(stringResource(R.string.clipboard_stats)) }
                    TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/json")) }) { Text(stringResource(R.string.clipboard_import)) }
                    TextButton(onClick = { exportIncludeClips = false; showExportChoice = true }) { Text(stringResource(R.string.clipboard_export)) }
                },
            )
        },
        floatingActionButton = {
            if (state.tab == ClipboardManagerTab.SNIPPETS) FloatingActionButton(onClick = {
                val now = System.currentTimeMillis()
                editItem = ClipboardItem(UUID.randomUUID().toString(), ClipboardItemKind.SNIPPET, text = "", templates = listOf(""), createdAt = now)
            }) { Text("+") }
            if (state.tab == ClipboardManagerTab.CATEGORIES) FloatingActionButton(onClick = {
                editCategory = ClipboardFolder(UUID.randomUUID().toString(), "", DEFAULT_COLORS.first())
            }) { Text("+") }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(state.tab.ordinal, edgePadding = 0.dp) {
                ClipboardManagerTab.entries.forEach { tab ->
                    Tab(state.tab == tab, onClick = { state.tab = tab }, text = { Text(tab.label()) })
                }
            }
            if (state.tab != ClipboardManagerTab.CATEGORIES) {
                OutlinedTextField(
                    state.query, { state.query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.clipboard_search)) },
                    trailingIcon = { TextButton(onClick = { reload() }) { Text(stringResource(R.string.root_clipboard_search)) } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ClipboardSort.entries.forEach { sort ->
                        FilterChip(state.sort == sort, { state.sort = sort }, label = { Text(sort.label()) })
                    }
                }
            }
            if (state.selected.isNotEmpty()) BulkBar(state, repository, ::reload)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { error ->
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.clipboard_manager_error, error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { reload() }) { Text(stringResource(R.string.clipboard_retry)) }
                }
            }
            if (state.tab == ClipboardManagerTab.CATEGORIES) {
                LazyColumn(Modifier.fillMaxSize()) {
                    if (!state.busy && state.error == null && state.categories.isEmpty()) item {
                        EmptyLibrary(R.string.clipboard_manager_empty_categories)
                    }
                    items(state.categories, key = { it.id }) { folder ->
                        ListItem(
                            leadingContent = { ColorDot(folder.color) },
                            headlineContent = { Text(folder.name) },
                            supportingContent = { Text(stringResource(R.string.clipboard_category_order, folder.order)) },
                            modifier = Modifier.combinedClickable(onClick = { editCategory = folder }, onLongClick = {
                                repository.deleteCategory(folder.id); reload()
                            }),
                        )
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    if (!state.busy && state.error == null && state.page.items.isEmpty()) item {
                        EmptyLibrary(if (state.query.isNotBlank()) R.string.clipboard_manager_empty_filtered else when (state.tab) {
                            ClipboardManagerTab.HISTORY -> R.string.clipboard_manager_empty_history
                            ClipboardManagerTab.SNIPPETS -> R.string.clipboard_manager_empty_snippets
                            else -> R.string.clipboard_manager_empty_filtered
                        })
                    }
                    items(state.page.items, key = { it.id }) { item ->
                        ClipboardItemRow(item, item.id in state.selected, state.categories,
                            onSelect = { state.selected = if (item.id in state.selected) state.selected - item.id else state.selected + item.id },
                            onEdit = { editItem = item }, onCopy = { copy(context, item.text) })
                    }
                    if (state.page.hasMore) item {
                        TextButton(onClick = { reload(true) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clipboard_load_more)) }
                    }
                }
            }
        }
    }

    editItem?.let { item -> ItemEditorDialog(item, state.categories, repository,
        onDismiss = { editItem = null }, onSaved = { editItem = null; reload() }) }
    editCategory?.let { category -> CategoryEditorDialog(category,
        onDismiss = { editCategory = null }, onSaved = { repository.upsertCategory(it); editCategory = null; reload() }) }
    if (showStats) StatsDialog(state.stats, onDismiss = { showStats = false })
    if (showExportChoice) AlertDialog(
        onDismissRequest = { showExportChoice = false },
        title = { Text(stringResource(R.string.clipboard_export_review_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.clipboard_json_warning), color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(!exportIncludeClips, { exportIncludeClips = false })
                    Column {
                        Text(stringResource(R.string.clipboard_export_snippets_only))
                        Text(stringResource(R.string.clipboard_export_snippets_only_summary), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(exportIncludeClips, { exportIncludeClips = true })
                    Column {
                        Text(stringResource(R.string.clipboard_export_full_history))
                        Text(stringResource(R.string.clipboard_export_full_history_summary), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                showExportChoice = false
                exportLauncher.launch(ProductIdentity.CLIPBOARD_EXPORT_FILENAME)
            }) { Text(stringResource(R.string.clipboard_export_continue)) }
        },
        dismissButton = {
            TextButton(onClick = { showExportChoice = false }) { Text(stringResource(R.string.ai_cancel)) }
        },
    )
    importPreview?.let { preview -> ImportPreviewDialog(preview, onDismiss = { importPreview = null; importDocument = null }) { policy ->
        val document = importDocument ?: return@ImportPreviewDialog
        runCatching { ClipboardTransfer(repository).import(document, policy) }
            .onSuccess { state.message = context.getString(R.string.clipboard_import_complete, it.importedItems) }
            .onFailure { state.message = it.message }
        importPreview = null; importDocument = null; reload()
    } }
    state.message?.let { message -> AlertDialog(onDismissRequest = { state.message = null }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { state.message = null }) { Text(stringResource(R.string.ai_ok)) } }) }
}

@Composable
private fun BulkBar(state: ClipboardManagerState, repository: ClipboardRepository, reload: () -> Unit) {
    val selected = state.page.items.filter { it.id in state.selected }
    val allPinned = selected.isNotEmpty() && selected.all { it.pinned }
    val allFavorite = selected.isNotEmpty() && selected.all { it.favorite }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AssistChip({ repository.setPinned(state.selected, !allPinned); reload() }, {
            Text(stringResource(if (allPinned) R.string.clipboard_unpin else R.string.clipboard_pin))
        })
        AssistChip({ repository.setFavorite(state.selected, !allFavorite); reload() }, {
            Text(stringResource(if (allFavorite) R.string.clipboard_unfavorite else R.string.clipboard_favorite))
        })
        if (state.tab == ClipboardManagerTab.TRASH) {
            AssistChip({ repository.updateState(state.selected, ClipboardItemState.ACTIVE); reload() }, { Text(stringResource(R.string.clipboard_restore)) })
            AssistChip({ repository.deletePermanently(state.selected); reload() }, { Text(stringResource(R.string.clipboard_delete_forever)) })
        } else {
            AssistChip({
                repository.updateState(state.selected, if (state.tab == ClipboardManagerTab.ARCHIVE) ClipboardItemState.ACTIVE else ClipboardItemState.ARCHIVED)
                reload()
            }, { Text(stringResource(if (state.tab == ClipboardManagerTab.ARCHIVE) R.string.clipboard_unarchive else R.string.clipboard_archive)) })
            AssistChip({ repository.updateState(state.selected, ClipboardItemState.TRASHED); reload() }, { Text(stringResource(R.string.clipboard_move_trash)) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipboardItemRow(
    item: ClipboardItem, selected: Boolean, categories: List<ClipboardFolder>,
    onSelect: () -> Unit, onEdit: () -> Unit, onCopy: () -> Unit,
) {
    val category = categories.firstOrNull { it.id == item.categoryId }
    ListItem(
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected, onCheckedChange = { onSelect() })
                item.color?.let { ColorDot(it) }
            }
        },
        headlineContent = {
            Text(
                item.title.ifBlank { item.text.ifBlank { item.legacyAttachment?.fileName.orEmpty() } },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Column {
                Text(listOfNotNull(
                    item.shortcut,
                    category?.name,
                    stringResource(R.string.clipboard_item_pinned).takeIf { item.pinned },
                    stringResource(R.string.clipboard_item_favorite).takeIf { item.favorite },
                    item.tags.takeIf { it.isNotEmpty() }?.joinToString(", "),
                ).joinToString(" · "), maxLines = 1)
                item.legacyAttachment?.let {
                    Text(stringResource(R.string.clipboard_attachment_summary, it.fileName, it.mimeTypes.joinToString(", ")), maxLines = 2)
                }
            }
        },
        trailingContent = {
            TextButton(onClick = onCopy, enabled = item.text.isNotBlank()) { Text(stringResource(R.string.root_clipboard_copy)) }
        },
        modifier = Modifier.combinedClickable(onClick = onEdit, onLongClick = onSelect)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier),
    )
}

@Composable
private fun ItemEditorDialog(
    original: ClipboardItem, categories: List<ClipboardFolder>, repository: ClipboardRepository,
    onDismiss: () -> Unit, onSaved: () -> Unit,
) {
    var title by remember(original.id) { mutableStateOf(original.title) }
    var shortcut by remember(original.id) { mutableStateOf(original.shortcut.orEmpty()) }
    var templates by remember(original.id) { mutableStateOf(original.templates.joinToString("\n---\n")) }
    var tags by remember(original.id) { mutableStateOf(original.tags.joinToString(", ")) }
    var categoryId by remember(original.id) { mutableStateOf(original.categoryId) }
    var color by remember(original.id) { mutableStateOf(original.color) }
    var mode by remember(original.id) { mutableStateOf(original.templateMode) }
    var caseSensitive by remember(original.id) { mutableStateOf(original.shortcutCaseSensitive) }
    var wordBoundary by remember(original.id) { mutableStateOf(original.shortcutWordBoundary) }
    var pinned by remember(original.id) { mutableStateOf(original.pinned) }
    var favorite by remember(original.id) { mutableStateOf(original.favorite) }
    var itemState by remember(original.id) { mutableStateOf(original.state) }
    var error by remember { mutableStateOf<String?>(null) }
    val parsedTemplates = templates.split("\n---\n")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (original.kind == ClipboardItemKind.SNIPPET) R.string.clipboard_edit_snippet else R.string.clipboard_edit_clip)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.clipboard_title_field)) })
                if (original.kind == ClipboardItemKind.SNIPPET) {
                    OutlinedTextField(shortcut, { shortcut = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.clipboard_shortcut)) })
                    OutlinedTextField(templates, { templates = it }, modifier = Modifier.fillMaxWidth(), minLines = 4,
                        label = { Text(stringResource(R.string.clipboard_templates_hint)) })
                    Row { Checkbox(caseSensitive, { caseSensitive = it }); Text(stringResource(R.string.clipboard_case_sensitive), Modifier.align(Alignment.CenterVertically)) }
                    Row { Checkbox(wordBoundary, { wordBoundary = it }); Text(stringResource(R.string.clipboard_word_boundary), Modifier.align(Alignment.CenterVertically)) }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TemplateSelectionMode.entries.forEach { value -> FilterChip(mode == value, { mode = value }, label = { Text(value.name.lowercase()) }) }
                    }
                } else OutlinedTextField(templates, { templates = it }, modifier = Modifier.fillMaxWidth(), minLines = 4, label = { Text(stringResource(R.string.clipboard_content)) })
                OutlinedTextField(tags, { tags = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.clipboard_tags)) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(categoryId == null, { categoryId = null }, label = { Text(stringResource(R.string.root_clipboard_all)) })
                    categories.forEach { folder -> FilterChip(categoryId == folder.id, { categoryId = folder.id }, label = { Text(folder.name) }) }
                }
                Palette(color) { color = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(pinned, { pinned = it }); Text(stringResource(R.string.clipboard_pin)) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(favorite, { favorite = it }); Text(stringResource(R.string.clipboard_favorite)) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ClipboardItemState.entries.forEach { value ->
                        FilterChip(itemState == value, { itemState = value }, label = { Text(value.label()) })
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = {
            error = if (original.kind == ClipboardItemKind.SNIPPET) ShortcutValidator.error(shortcut, original.id) { repository.findByShortcut(it, false) } else null
            if (error != null || parsedTemplates.all(String::isBlank)) return@TextButton
            val now = System.currentTimeMillis()
            runCatching { repository.upsert(original.copy(
                title = title.trim(), text = parsedTemplates.first(), templates = parsedTemplates,
                shortcut = shortcut.trim().takeIf { original.kind == ClipboardItemKind.SNIPPET },
                shortcutCaseSensitive = caseSensitive, shortcutWordBoundary = wordBoundary, templateMode = mode,
                categoryId = categoryId, color = color, tags = tags.split(',').map(String::trim).filter(String::isNotBlank).toSet(),
                pinned = pinned, favorite = favorite, state = itemState, updatedAt = now,
            )) }.onSuccess { onSaved() }.onFailure { error = it.message }
        }) { Text(stringResource(R.string.ai_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } },
    )
}

@Composable
private fun CategoryEditorDialog(original: ClipboardFolder, onDismiss: () -> Unit, onSaved: (ClipboardFolder) -> Unit) {
    var name by remember(original.id) { mutableStateOf(original.name) }
    var color by remember(original.id) { mutableStateOf(original.color) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.clipboard_edit_category)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text(stringResource(R.string.clipboard_category_name)) })
            Palette(color) { color = it ?: DEFAULT_COLORS.first() }
        }
    }, confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSaved(original.copy(name = name.trim(), color = color)) }) { Text(stringResource(R.string.ai_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } })
}

@Composable
private fun Palette(selected: Long?, onSelected: (Long?) -> Unit) {
    val noColor = stringResource(R.string.clipboard_color_none)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(28.dp).semantics { contentDescription = noColor }.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).combinedClickable(onClick = { onSelected(null) }, onLongClick = {}))
        DEFAULT_COLORS.forEachIndexed { index, value ->
            val label = stringResource(R.string.clipboard_color_choice, index + 1)
            Box(Modifier.size(if (selected == value) 34.dp else 28.dp).background(Color(value.toULong()), CircleShape)
                .semantics { contentDescription = label }
                .combinedClickable(onClick = { onSelected(value) }, onLongClick = {}))
        }
    }
}

@Composable private fun ColorDot(color: Long) = Box(Modifier.size(24.dp).background(Color(color.toULong()), CircleShape))

@Composable
private fun StatsDialog(stats: ClipboardStats, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(stringResource(R.string.clipboard_stats)) },
    text = { Text(stringResource(R.string.clipboard_stats_summary, stats.itemCount, stats.clipCount, stats.snippetCount,
        stats.trashedCount, stats.encryptedContentBytes / 1024, stats.databaseBytes / 1024)) },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_ok)) } },
)

@Composable
private fun ImportPreviewDialog(preview: ImportPreview, onDismiss: () -> Unit, onImport: (ImportConflictPolicy) -> Unit) {
    var policy by remember { mutableStateOf(ImportConflictPolicy.SKIP) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.clipboard_import_preview)) }, text = {
        Column {
            Text(stringResource(R.string.clipboard_import_summary, preview.items, preview.categories, preview.conflicts))
            preview.warnings.forEach { warning -> Text(
                "• " + stringResource(when (warning) {
                    ClipboardTransfer.WARNING_HISTORY -> R.string.clipboard_import_warning_history
                    ClipboardTransfer.WARNING_UNLIMITED -> R.string.clipboard_import_warning_unlimited
                    else -> R.string.clipboard_json_warning
                }),
                color = MaterialTheme.colorScheme.error,
            ) }
            ImportConflictPolicy.entries.forEach { value ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(policy == value, { policy = value }); Text(value.label())
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { onImport(policy) }) { Text(stringResource(R.string.clipboard_import)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } })
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText("HeliBoard+ clipboard", text))
}

@Composable private fun ClipboardManagerTab.label() = stringResource(when (this) {
    ClipboardManagerTab.HISTORY -> R.string.clipboard_tab_history
    ClipboardManagerTab.SNIPPETS -> R.string.clipboard_tab_snippets
    ClipboardManagerTab.CATEGORIES -> R.string.clipboard_tab_categories
    ClipboardManagerTab.FAVORITES -> R.string.clipboard_tab_favorites
    ClipboardManagerTab.ARCHIVE -> R.string.clipboard_tab_archive
    ClipboardManagerTab.TRASH -> R.string.clipboard_tab_trash
})

@Composable private fun ClipboardItemState.label() = stringResource(when (this) {
    ClipboardItemState.ACTIVE -> R.string.clipboard_restore
    ClipboardItemState.ARCHIVED -> R.string.clipboard_archive
    ClipboardItemState.TRASHED -> R.string.clipboard_tab_trash
})

@Composable private fun ImportConflictPolicy.label() = stringResource(when (this) {
    ImportConflictPolicy.SKIP -> R.string.clipboard_import_policy_skip
    ImportConflictPolicy.REPLACE -> R.string.clipboard_import_policy_replace
    ImportConflictPolicy.RENAME -> R.string.clipboard_import_policy_rename
})

@Composable
private fun EmptyLibrary(message: Int) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.clipboard_manager_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable private fun ClipboardSort.label() = stringResource(when (this) {
    ClipboardSort.UPDATED_DESC -> R.string.clipboard_sort_recent
    ClipboardSort.CREATED_DESC -> R.string.clipboard_sort_created
    ClipboardSort.TITLE_ASC -> R.string.clipboard_sort_title
    ClipboardSort.MOST_USED -> R.string.clipboard_sort_used
})

private val DEFAULT_COLORS = listOf(0xFFE53935, 0xFF8E24AA, 0xFF3949AB, 0xFF039BE5, 0xFF00897B, 0xFF43A047, 0xFFF9A825, 0xFFFB8C00, 0xFF6D4C41)
