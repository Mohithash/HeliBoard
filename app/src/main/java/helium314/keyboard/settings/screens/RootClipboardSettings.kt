// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import helium314.keyboard.clipboard.manager.ClipboardLimits
import helium314.keyboard.clipboard.manager.ClipboardManagerActivity
import helium314.keyboard.clipboard.manager.ClipboardRepositoryProvider
import helium314.keyboard.clipboard.manager.ExpansionDelimiter
import helium314.keyboard.clipboard.manager.TextExpansionCoordinator
import helium314.keyboard.clipboard.root.RootAccess
import helium314.keyboard.clipboard.root.RootClipboardPreferences
import helium314.keyboard.clipboard.root.RootClipboardService
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RootClipboardSettingsSection() {
    val context = LocalContext.current
    val prefs = context.prefs()
    val scope = rememberCoroutineScope()
    val initialLimits = remember { RootClipboardPreferences.limits(context) }
    var rootGranted by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ROOT_GRANTED, false)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ENABLED, false)) }
    var paused by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.PAUSED, false)) }
    var status by remember { mutableStateOf(prefs.getString(RootClipboardPreferences.STATUS, context.getString(R.string.root_clipboard_status_not_checked)).orEmpty()) }
    var retention by remember { mutableStateOf(initialLimits.retentionDays.toString()) }
    var maxItems by remember { mutableStateOf(initialLimits.maxItems.toString()) }
    var maxKiB by remember { mutableStateOf((initialLimits.maxBytes / 1024).toString()) }
    var expansionEnabled by remember { mutableStateOf(prefs.getBoolean(TextExpansionCoordinator.PREF_ENABLED, true)) }
    var explicitTrigger by remember { mutableStateOf(prefs.getString(TextExpansionCoordinator.PREF_EXPLICIT_TRIGGER, "::").orEmpty()) }
    var blockedApps by remember { mutableStateOf(prefs.getString(TextExpansionCoordinator.PREF_BLOCKED_APPS, "").orEmpty()) }
    var delimiters by remember {
        mutableStateOf(prefs.getStringSet(TextExpansionCoordinator.PREF_DELIMITERS, null)?.mapNotNull {
            runCatching { ExpansionDelimiter.valueOf(it) }.getOrNull()
        }?.toSet() ?: setOf(ExpansionDelimiter.SPACE, ExpansionDelimiter.TAB, ExpansionDelimiter.ENTER))
    }

    fun notificationAllowed() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun startMonitoring() {
        if (!notificationAllowed()) { status = context.getString(R.string.root_clipboard_notification_required); return }
        enabled = true; paused = false
        prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, true); putBoolean(RootClipboardPreferences.PAUSED, false) }
        RootClipboardService.start(context)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMonitoring() else status = context.getString(R.string.root_clipboard_notification_required)
    }

    HorizontalDivider()
    Text(stringResource(R.string.root_clipboard_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.root_clipboard_summary))
    Button(onClick = { context.startActivity(Intent(context, ClipboardManagerActivity::class.java)) }) {
        Text(stringResource(R.string.clipboard_open_manager))
    }
    Text(stringResource(R.string.clipboard_manager_summary), style = MaterialTheme.typography.bodySmall)
    Text(status, style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            status = context.getString(R.string.root_clipboard_checking)
            scope.launch {
                val result = withContext(Dispatchers.IO) { RootAccess().check() }
                rootGranted = result.available; status = result.detail
                prefs.edit { putBoolean(RootClipboardPreferences.ROOT_GRANTED, result.available); putString(RootClipboardPreferences.STATUS, result.detail) }
                if (!result.available && enabled) {
                    enabled = false; prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, false) }; RootClipboardService.stop(context)
                }
            }
        }) { Text(stringResource(R.string.root_clipboard_check_root)) }
        Button(enabled = rootGranted, onClick = {
            if (enabled) {
                enabled = false; prefs.edit { putBoolean(RootClipboardPreferences.ENABLED, false) }; RootClipboardService.stop(context)
            } else if (Build.VERSION.SDK_INT >= 33 && !notificationAllowed()) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else startMonitoring()
        }) { Text(stringResource(if (enabled) R.string.root_clipboard_stop else R.string.root_clipboard_start)) }
        OutlinedButton(enabled = enabled, onClick = {
            paused = !paused
            ContextCompat.startForegroundService(context, Intent(context, RootClipboardService::class.java).setAction(RootClipboardService.ACTION_TOGGLE_PAUSE))
        }) { Text(stringResource(if (paused) R.string.root_clipboard_resume else R.string.root_clipboard_pause)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(retention, { retention = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.clipboard_retention_days)) }, modifier = Modifier.weight(1f))
        OutlinedTextField(maxItems, { maxItems = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.clipboard_max_items_hint)) }, modifier = Modifier.weight(1f))
        OutlinedTextField(maxKiB, { maxKiB = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.clipboard_max_kib_hint)) }, modifier = Modifier.weight(1f))
    }
    if (maxItems == "0" || maxKiB == "0") Text(stringResource(R.string.clipboard_unlimited_warning), color = MaterialTheme.colorScheme.error)
    OutlinedButton(onClick = {
        val limits = ClipboardLimits(
            maxItems.toIntOrNull() ?: 1_000, (maxKiB.toLongOrNull() ?: 8_192) * 1024,
            retention.toIntOrNull() ?: 30,
        ).normalized()
        retention = limits.retentionDays.toString(); maxItems = limits.maxItems.toString(); maxKiB = (limits.maxBytes / 1024).toString()
        prefs.edit {
            putInt(RootClipboardPreferences.RETENTION_DAYS, limits.retentionDays)
            putInt(RootClipboardPreferences.MAX_ITEMS, limits.maxItems)
            putLong(RootClipboardPreferences.MAX_BYTES, limits.maxBytes)
        }
        scope.launch(Dispatchers.IO) { ClipboardRepositoryProvider.open(context).use { it.prune(limits) } }
        status = context.getString(R.string.root_clipboard_limits_saved)
    }) { Text(stringResource(R.string.ai_save)) }

    HorizontalDivider()
    Text(stringResource(R.string.clipboard_expander_title), style = MaterialTheme.typography.titleMedium)
    Row {
        Switch(expansionEnabled, { expansionEnabled = it; prefs.edit { putBoolean(TextExpansionCoordinator.PREF_ENABLED, it) } })
        Text(stringResource(R.string.clipboard_expander_enabled), Modifier.padding(start = 8.dp, top = 12.dp))
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ExpansionDelimiter.entries.forEach { delimiter ->
            FilterChip(delimiter in delimiters, {
                delimiters = if (delimiter in delimiters) delimiters - delimiter else delimiters + delimiter
                prefs.edit { putStringSet(TextExpansionCoordinator.PREF_DELIMITERS, delimiters.map { it.name }.toSet()) }
            }, label = { Text(delimiter.name.lowercase()) })
        }
    }
    OutlinedTextField(explicitTrigger, {
        explicitTrigger = it.filterNot(Char::isWhitespace).take(8)
        prefs.edit { putString(TextExpansionCoordinator.PREF_EXPLICIT_TRIGGER, explicitTrigger) }
    }, label = { Text(stringResource(R.string.clipboard_explicit_trigger)) }, enabled = ExpansionDelimiter.EXPLICIT in delimiters)
    OutlinedTextField(blockedApps, {
        blockedApps = it
        prefs.edit { putString(TextExpansionCoordinator.PREF_BLOCKED_APPS, blockedApps) }
    }, label = { Text(stringResource(R.string.clipboard_blocked_apps)) }, modifier = Modifier.fillMaxWidth())
    Text(stringResource(R.string.root_clipboard_security_note), style = MaterialTheme.typography.bodySmall)
}
