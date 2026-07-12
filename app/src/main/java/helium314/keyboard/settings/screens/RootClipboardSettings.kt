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
    var rootGranted by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ROOT_GRANTED, false)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.ENABLED, false)) }
    var paused by remember { mutableStateOf(prefs.getBoolean(RootClipboardPreferences.PAUSED, false)) }
    var status by remember { mutableStateOf(prefs.getString(RootClipboardPreferences.STATUS, context.getString(R.string.root_clipboard_status_not_checked)).orEmpty()) }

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

    Text(stringResource(R.string.root_clipboard_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.root_clipboard_summary))
    Text(stringResource(R.string.root_clipboard_capture_steps), style = MaterialTheme.typography.bodySmall)
    Text(status, color = if (rootGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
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
    Text(stringResource(R.string.root_clipboard_security_note), style = MaterialTheme.typography.bodySmall)
}
