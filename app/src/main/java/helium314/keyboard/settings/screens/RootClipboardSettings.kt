// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import helium314.keyboard.clipboard.root.*
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.filePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RootClipboardSettingsSection() {
    val context = LocalContext.current
    val prefs = context.prefs()
    val scope = rememberCoroutineScope()
    var rootGranted by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ROOT_GRANTED, false)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ENABLED, false)) }
    var paused by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.PAUSED, false)) }
    var status by remember { mutableStateOf(prefs.getString(RootClipboardPreferences.STATUS, context.getString(R.string.root_clipboard_status_not_checked)).orEmpty()) }
    var retention by remember { mutableStateOf(prefs.getInt(RootClipboardPreferences.RETENTION_HOURS, 24).toString()) }
    var maxItems by remember { mutableStateOf(prefs.getInt(RootClipboardPreferences.MAX_ITEMS, 100).toString()) }
    var maxKiB by remember { mutableStateOf((prefs.getInt(RootClipboardPreferences.MAX_BYTES, 256 * 1024) / 1024).toString()) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<ClipboardCategory?>(null) }
    var results by remember { mutableStateOf<List<SecureClipboardEntry>>(emptyList()) }
    var confirmClear by remember { mutableStateOf(false) }
    val store = remember { SecureClipboardStore(context) }

    fun notificationAllowed() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun startMonitoring() {
        if (!notificationAllowed()) { status = context.getString(R.string.root_clipboard_notification_required); return }
        enabled = true; paused = false
        prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, true); putBoolean(RootClipboardPreferences.PAUSED, false) }
        RootClipboardService.start(context)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMonitoring() else status = context.getString(R.string.root_clipboard_notification_required)
    }
    val exportPicker = filePicker { uri ->
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val plaintext = store.exportPlaintext(RootClipboardPreferences.limits(context))
                    context.contentResolver.openOutputStream(uri)?.use { it.write(plaintext.toByteArray()) } ?: error("No output stream")
                    context.getString(R.string.root_clipboard_exported)
                }.getOrElse { context.getString(R.string.root_clipboard_export_failed) }
            }
        }
    }
    fun refresh() { scope.launch { results = withContext(Dispatchers.IO) { store.search(query, category, RootClipboardPreferences.limits(context)) } } }

    HorizontalDivider()
    Text(stringResource(R.string.root_clipboard_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.root_clipboard_summary))
    Text(status, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            status = context.getString(R.string.root_clipboard_checking)
            scope.launch {
                val result = withContext(Dispatchers.IO) { RootAccess().check() }
                rootGranted = result.available; status = result.detail
                prefs.edit { putBoolean(RootClipboardPreferences.ROOT_GRANTED, result.available); putString(RootClipboardPreferences.STATUS, result.detail) }
                if (!result.available && enabled) { enabled = false; prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, false) }; RootClipboardService.stop(context) }
            }
        }) { Text(stringResource(R.string.root_clipboard_check_root)) }
        Button(enabled = rootGranted, onClick = {
            if (enabled) {
                enabled = false; prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, false) }; RootClipboardService.stop(context)
            } else if (Build.VERSION.SDK_INT >= 33 && !notificationAllowed()) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else startMonitoring()
        }) { Text(stringResource(if (enabled) R.string.root_clipboard_stop else R.string.root_clipboard_start)) }
        OutlinedButton(enabled = enabled, onClick = {
            paused = !paused
            ContextCompat.startForegroundService(context, Intent(context, RootClipboardService::class.java).setAction(RootClipboardService.ACTION_TOGGLE_PAUSE))
        }) { Text(stringResource(if (paused) R.string.root_clipboard_resume else R.string.root_clipboard_pause)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(retention, { retention = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.root_clipboard_retention)) }, modifier = Modifier.weight(1f))
        OutlinedTextField(maxItems, { maxItems = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.root_clipboard_max_items)) }, modifier = Modifier.weight(1f))
        OutlinedTextField(maxKiB, { maxKiB = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.root_clipboard_max_kib)) }, modifier = Modifier.weight(1f))
    }
    OutlinedButton(onClick = {
        val limits = ClipboardStoreLimits(retention.toIntOrNull() ?: 24, maxItems.toIntOrNull() ?: 100,
            (maxKiB.toIntOrNull() ?: 256) * 1024).normalized()
        retention = limits.retentionHours.toString(); maxItems = limits.maxItems.toString(); maxKiB = (limits.maxTotalBytes / 1024).toString()
        prefs.edit { putInt(RootClipboardPreferences.RETENTION_HOURS, limits.retentionHours); putInt(RootClipboardPreferences.MAX_ITEMS, limits.maxItems); putInt(RootClipboardPreferences.MAX_BYTES, limits.maxTotalBytes) }
        status = context.getString(R.string.root_clipboard_limits_saved); refresh()
    }) { Text(stringResource(R.string.ai_save)) }
    Text(stringResource(R.string.root_clipboard_search_title), style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.root_clipboard_search)) }, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(category == null, { category = null; refresh() }, label = { Text(stringResource(R.string.root_clipboard_all)) })
        ClipboardCategory.entries.forEach { item -> FilterChip(category == item, { category = item; refresh() }, label = { Text(item.name.lowercase()) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { refresh() }) { Text(stringResource(R.string.root_clipboard_search)) }
        OutlinedButton(onClick = {
            exportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "heliboard-secure-clipboard.json"))
        }) { Text(stringResource(R.string.root_clipboard_export_plaintext)) }
        TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.root_clipboard_clear)) }
    }
    results.take(20).forEach { entry ->
        ListItem(
            headlineContent = { Text(entry.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = { Text("${entry.category.name.lowercase()} · ${entry.sourcePackage.orEmpty()}") },
            trailingContent = { TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("HeliBoard secure clipboard", entry.text))
            }) { Text(stringResource(R.string.root_clipboard_copy)) } },
        )
    }
    Text(stringResource(R.string.root_clipboard_security_note), style = MaterialTheme.typography.bodySmall)

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false }, title = { Text(stringResource(R.string.root_clipboard_clear_confirm_title)) },
        text = { Text(stringResource(R.string.root_clipboard_clear_confirm_message)) },
        confirmButton = { TextButton(onClick = { store.clear(); results = emptyList(); confirmClear = false; status = context.getString(R.string.root_clipboard_status_cleared) }) { Text(stringResource(R.string.root_clipboard_clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.ai_cancel)) } },
    )
}
