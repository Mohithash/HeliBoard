// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import helium314.keyboard.ai.local.*
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.BackButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnDeviceModelsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { LocalModelStore(context) }
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<LocalModelPackage>>(emptyList()) }
    var pending by remember { mutableStateOf<LocalModelImportInspection?>(null) }
    var licenseAccepted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }

    fun reload() { models = store.installed() }
    fun work(block: () -> String) {
        busy = true; status = null; error = false
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess { status = it; reload() }
                .onFailure { error = true; status = it.message ?: context.getString(R.string.local_model_unknown_error) }
            busy = false
        }
    }

    LaunchedEffect(Unit) { reload() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { store.inspect(uris) } }
                .onSuccess { pending = it; licenseAccepted = false; error = false; status = null }
                .onFailure { error = true; status = it.message ?: context.getString(R.string.local_model_import_failed) }
            busy = false
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.local_models_title)) }, navigationIcon = { BackButton(onBack) })
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.local_models_intro), style = MaterialTheme.typography.bodyLarge)
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.local_models_runtime, EXECUTORCH_VERSION), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.local_models_backend))
                    Text(stringResource(R.string.local_models_abi, android.os.Build.SUPPORTED_ABIS.joinToString()))
                    Text(stringResource(R.string.local_models_ram, Formatter.formatFileSize(context, store.totalMemoryBytes())))
                    Text(stringResource(R.string.local_models_storage_warning), color = MaterialTheme.colorScheme.error)
                }
            }
            Button(
                onClick = { picker.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.local_models_import)) }
            Text(stringResource(R.string.local_models_import_help), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.local_models_catalog_empty), style = MaterialTheme.typography.bodySmall)

            if (models.isEmpty()) {
                Text(stringResource(R.string.local_models_none), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.local_models_none_summary))
            }
            models.forEach { model ->
                ModelCard(
                    model = model,
                    busy = busy,
                    onActivate = { work { store.activate(model.key); context.getString(R.string.local_model_activated, model.manifest.name) } },
                    onVerify = { work { store.verify(model.key); context.getString(R.string.local_model_verified) } },
                    onBenchmark = {
                        work {
                            val result = LocalRuntimeProvider.benchmark().getOrThrow()
                            context.getString(R.string.local_model_benchmark_result, result.elapsedMs, result.text.take(80))
                        }
                    },
                    onDelete = { work { store.delete(model.key); context.getString(R.string.local_model_deleted) } },
                )
            }
            status?.let { Text(it, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(24.dp))
        }
    }

    pending?.let { inspection ->
        AlertDialog(
            onDismissRequest = { if (!busy) pending = null },
            title = { Text(stringResource(R.string.local_model_license_title, inspection.manifest.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(inspection.manifest.licenseName, style = MaterialTheme.typography.titleSmall)
                    Text(inspection.manifest.licenseUrl, style = MaterialTheme.typography.bodySmall)
                    Text(inspection.manifest.licenseText)
                    Row {
                        Checkbox(licenseAccepted, { licenseAccepted = it })
                        Text(stringResource(R.string.local_model_license_ack), Modifier.padding(top = 12.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = licenseAccepted && !busy, onClick = {
                    pending = null
                    work {
                        store.install(inspection, true)
                        context.getString(R.string.local_model_imported, inspection.manifest.name)
                    }
                }) { Text(stringResource(R.string.local_model_import_confirm)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.ai_cancel)) } },
        )
    }
}

@Composable
private fun ModelCard(
    model: LocalModelPackage,
    busy: Boolean,
    onActivate: () -> Unit,
    onVerify: () -> Unit,
    onBenchmark: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val manifest = model.manifest
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${manifest.name} ${manifest.version}", style = MaterialTheme.typography.titleMedium)
                if (model.active) AssistChip(onClick = {}, label = { Text(stringResource(R.string.local_model_active)) })
            }
            Text(stringResource(R.string.local_model_source, manifest.source))
            Text(stringResource(R.string.local_model_license, manifest.licenseName))
            Text(stringResource(R.string.local_model_capabilities, manifest.capabilities.sorted().joinToString()))
            Text(stringResource(R.string.local_model_languages, manifest.languages.joinToString()))
            Text(stringResource(R.string.local_model_size, Formatter.formatFileSize(context, manifest.totalBytes)))
            Text(stringResource(R.string.local_model_checksum, manifest.modelFile.sha256), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.local_model_technical, manifest.backend, manifest.minimumRamMb, manifest.contextLength))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!model.active) Button(onClick = onActivate, enabled = !busy) { Text(stringResource(R.string.local_model_activate)) }
                OutlinedButton(onClick = onVerify, enabled = !busy) { Text(stringResource(R.string.local_model_verify)) }
                if (model.active) OutlinedButton(onClick = onBenchmark, enabled = !busy) { Text(stringResource(R.string.local_model_benchmark)) }
            }
            TextButton(onClick = onDelete, enabled = !busy) { Text(stringResource(R.string.local_model_delete), color = MaterialTheme.colorScheme.error) }
        }
    }
}
