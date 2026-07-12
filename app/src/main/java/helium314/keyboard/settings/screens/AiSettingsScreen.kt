// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.ai.*
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ProductIdentity
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.filePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAdvancedSettingsScreen(section: AiSettingsSection, onClickBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    val secrets = remember { AiKeyStore(context) }
    var provider by remember { mutableStateOf(runCatching { AiProvider.valueOf(prefs.getString("ai_provider", "OPENAI")!!) }.getOrDefault(AiProvider.OPENAI)) }
    var model by remember(provider) { mutableStateOf(prefs.getString("ai_model_${provider.name}", provider.defaultModel)!!) }
    var baseUrl by remember(provider) { mutableStateOf(prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl)!!) }
    var apiKey by remember(provider) { mutableStateOf(secrets.get(provider).orEmpty()) }
    var consent by remember { mutableStateOf(prefs.getBoolean("ai_remote_consent", false)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("ai_remote_enabled", false)) }
    var allowLocalHttp by remember { mutableStateOf(prefs.getBoolean("ai_allow_local_http", false)) }
    var allowCloudFallback by remember { mutableStateOf(prefs.getBoolean("ai_allow_cloud_fallback", false)) }
    var profile by remember { mutableStateOf(runCatching { AiProfile.valueOf(prefs.getString("ai_profile", AiProfile.PRIVATE.name)!!) }.getOrDefault(AiProfile.PRIVATE)) }
    var deniedPackages by remember { mutableStateOf(prefs.getString("ai_denied_packages", "").orEmpty()) }
    var allowedPackages by remember { mutableStateOf(prefs.getString("ai_allowed_packages", "").orEmpty()) }
    var appListMode by remember { mutableStateOf(runCatching { AiAppListMode.valueOf(prefs.getString("ai_app_list_mode", "DENYLIST")!!) }.getOrDefault(AiAppListMode.DENYLIST)) }
    var confirmTransmission by remember { mutableStateOf(prefs.getBoolean("ai_confirm_transmission", true)) }
    var cleanupMode by remember { mutableStateOf(runCatching { TriggerCleanupMode.valueOf(prefs.getString("ai_trigger_cleanup", "KEEP")!!) }.getOrDefault(TriggerCleanupMode.KEEP)) }
    var maxInput by remember { mutableStateOf(prefs.getInt("ai_max_input_chars", 4000).toString()) }
    var maxOutput by remember { mutableStateOf(prefs.getInt("ai_max_output_tokens", 512).toString()) }
    var timeout by remember { mutableStateOf(prefs.getInt("ai_request_timeout_seconds", 45).toString()) }
    var dailyCap by remember { mutableStateOf(prefs.getInt("ai_daily_cap", 50).toString()) }
    var providerDailyCap by remember(provider) { mutableStateOf(prefs.getInt("ai_daily_cap_${provider.name}", prefs.getInt("ai_daily_cap", 50)).toString()) }
    var inputPrice by remember(provider) { mutableStateOf(prefs.getString("ai_price_input_${provider.name}", "").orEmpty()) }
    var outputPrice by remember(provider) { mutableStateOf(prefs.getString("ai_price_output_${provider.name}", "").orEmpty()) }
    var priceCurrency by remember(provider) { mutableStateOf(prefs.getString("ai_price_currency_${provider.name}", "USD").orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<PortableAiConfig?>(null) }
    val commandStore = remember { AiCommandStore(context) }
    var commands by remember { mutableStateOf(commandStore.load()) }
    var pinnedTriggers by remember { mutableStateOf(prefs.getString("ai_pinned_commands", "@@,@reply").orEmpty().split(',').map(String::trim).filter(String::isNotBlank).toSet()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showCommandDialog by remember { mutableStateOf(false) }
    val toolStore = remember { AiToolStore(context) }
    var searches by remember { mutableStateOf(toolStore.searches()) }
    var searchName by remember { mutableStateOf("") }; var searchTrigger by remember { mutableStateOf("") }; var searchUrl by remember { mutableStateOf("") }
    var appCommands by remember { mutableStateOf(toolStore.apps()) }
    var appName by remember { mutableStateOf("") }; var appTrigger by remember { mutableStateOf("") }; var appPackage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val exportSuccess = stringResource(R.string.ai_export_success)
    val exportFailed = stringResource(R.string.ai_export_failed)
    val importRejected = stringResource(R.string.ai_import_rejected)
    val importPicker = filePicker { uri -> runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { AiConfigTransfer.parse(it.readText()) } ?: error("Empty file") }
        .onSuccess { pendingImport = it }.onFailure { status = String.format(importRejected, it.message.orEmpty()) } }
    val exportPicker = filePicker { uri -> runCatching {
        context.contentResolver.openOutputStream(uri)?.use { it.write(AiConfigTransfer.export(context).toByteArray()) } ?: error("Empty file")
    }.onSuccess { status = exportSuccess }.onFailure { status = exportFailed } }

    val screenTitle = stringResource(when (section) {
        AiSettingsSection.COMMANDS -> R.string.ai_commands_route_title
        AiSettingsSection.PRIVACY -> R.string.ai_privacy_route_title
        AiSettingsSection.ADVANCED -> R.string.ai_advanced_route_title
    })
    Scaffold(topBar = { TopAppBar(title = { Text(screenTitle) }, navigationIcon = { BackButton(onClickBack) }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (section == AiSettingsSection.PRIVACY) {
            Text(stringResource(R.string.ai_byok_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_privacy_summary))
            Row { Checkbox(consent, { consent = it; prefs.edit { putBoolean("ai_remote_consent", it) } }); Text(stringResource(R.string.ai_consent_label), Modifier.padding(top = 12.dp)) }
            Row { Switch(enabled, { enabled = it; prefs.edit { putBoolean("ai_remote_enabled", it) } }, enabled = consent || provider == AiProvider.LOCAL); Text(stringResource(R.string.ai_enable_commands), Modifier.padding(start = 12.dp, top = 12.dp)) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { AiAppListMode.entries.forEach { mode ->
                FilterChip(appListMode == mode, { appListMode = mode; prefs.edit { putString("ai_app_list_mode", mode.name) } },
                    label = { Text(stringResource(if (mode == AiAppListMode.DENYLIST) R.string.ai_denylist_mode else R.string.ai_allowlist_mode)) })
            } }
            if (appListMode == AiAppListMode.DENYLIST) {
                OutlinedTextField(deniedPackages, { deniedPackages = it }, label = { Text(stringResource(R.string.ai_blocked_apps_label)) },
                    supportingText = { Text(stringResource(R.string.ai_blocked_apps_support)) }, modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedTextField(allowedPackages, { allowedPackages = it }, label = { Text(stringResource(R.string.ai_allowed_apps_label)) },
                    supportingText = { Text(stringResource(R.string.ai_allowed_apps_support)) }, modifier = Modifier.fillMaxWidth())
            }
            Row { Switch(confirmTransmission, { confirmTransmission = it; prefs.edit { putBoolean("ai_confirm_transmission", it) } });
                Text(stringResource(R.string.ai_confirm_each_request), Modifier.padding(start = 12.dp, top = 12.dp)) }
            Text(stringResource(R.string.ai_trigger_cleanup_title))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { TriggerCleanupMode.entries.forEach { mode -> FilterChip(cleanupMode == mode, {
                cleanupMode = mode; prefs.edit { putString("ai_trigger_cleanup", mode.name) } }, label = { Text(stringResource(mode.labelResource())) }) } }
            Text(stringResource(R.string.ai_usage_safeguards), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(maxInput, { maxInput = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.ai_max_input_chars)) }, modifier = Modifier.weight(1f))
                OutlinedTextField(maxOutput, { maxOutput = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.ai_max_output_tokens)) }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.ai_timeout_seconds)) }, modifier = Modifier.weight(1f))
                OutlinedTextField(dailyCap, { dailyCap = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.ai_daily_cap)) }, modifier = Modifier.weight(1f))
            }
            Button(onClick = {
                val safeLimits = AiUsageLimits(
                    maxInput.toIntOrNull() ?: 4000,
                    maxOutput.toIntOrNull() ?: 512,
                    timeout.toIntOrNull() ?: 45,
                    dailyCap.toIntOrNull() ?: 50,
                ).normalized()
                maxInput = safeLimits.maxInputChars.toString()
                maxOutput = safeLimits.maxOutputTokens.toString()
                timeout = safeLimits.timeoutSeconds.toString()
                dailyCap = safeLimits.dailyCap.toString()
                fun normalized(value: String) = value.split(',').map(String::trim).filter(String::isNotBlank).joinToString(",")
                prefs.edit {
                    putString("ai_denied_packages", normalized(deniedPackages))
                    putString("ai_allowed_packages", normalized(allowedPackages))
                    putString("ai_app_list_mode", appListMode.name)
                    putBoolean("ai_confirm_transmission", confirmTransmission)
                    putInt("ai_max_input_chars", safeLimits.maxInputChars)
                    putInt("ai_max_output_tokens", safeLimits.maxOutputTokens)
                    putInt("ai_request_timeout_seconds", safeLimits.timeoutSeconds)
                    putInt("ai_daily_cap", safeLimits.dailyCap)
                }
                status = context.getString(R.string.ai_status_saved)
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ai_save)) }
            status?.let { Text(it) }
            }
            if (section == AiSettingsSection.ADVANCED) {
            ProviderPicker(provider) { provider = it; model = prefs.getString("ai_model_${it.name}", it.defaultModel)!!; baseUrl = prefs.getString("ai_url_${it.name}", it.defaultBaseUrl)!!; apiKey = secrets.get(it).orEmpty() }
            Text(if (provider == AiProvider.LOCAL) stringResource(R.string.ai_local_capabilities) else stringResource(R.string.ai_provider_remote_notice))
            Text(stringResource(R.string.ai_profile_title), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { AiProfile.entries.forEach { item ->
                FilterChip(profile == item, { profile = item; prefs.edit { putString("ai_profile", item.name) } }, label = { Text(item.name.lowercase().replaceFirstChar(Char::uppercase)) })
            } }
            Row { Checkbox(allowCloudFallback, { allowCloudFallback = it; prefs.edit { putBoolean("ai_allow_cloud_fallback", it) } }); Text(stringResource(R.string.ai_cloud_fallback), Modifier.padding(top = 12.dp)) }
            OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.ai_model)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text(stringResource(R.string.ai_base_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (provider.requiresApiKey) OutlinedTextField(apiKey, { apiKey = it }, label = { Text(stringResource(R.string.ai_api_key)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            if (provider == AiProvider.OLLAMA) Row {
                Checkbox(allowLocalHttp, { allowLocalHttp = it; prefs.edit { putBoolean("ai_allow_local_http", it) } })
                Text(stringResource(R.string.ai_allow_local_http), Modifier.padding(top = 12.dp))
            }
            OutlinedTextField(providerDailyCap, { providerDailyCap = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.ai_provider_daily_cap)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(inputPrice, { inputPrice = it.filter { ch -> ch.isDigit() || ch == '.' } },
                label = { Text(stringResource(R.string.ai_price_input)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(outputPrice, { outputPrice = it.filter { ch -> ch.isDigit() || ch == '.' } },
                label = { Text(stringResource(R.string.ai_price_output)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(priceCurrency, { priceCurrency = it.filter(Char::isLetter).take(8).uppercase() },
                label = { Text(stringResource(R.string.ai_price_currency)) }, modifier = Modifier.fillMaxWidth())
            val todayCount = remember(provider, status) { AiUsageGuard(context).todayCounts(listOf(provider.name))[provider.name] ?: 0 }
            Text(stringResource(R.string.ai_usage_today, todayCount, provider.name.lowercase()))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val safeLimits = AiUsageLimits(maxInput.toIntOrNull() ?: 4000, maxOutput.toIntOrNull() ?: 512,
                        timeout.toIntOrNull() ?: 45, dailyCap.toIntOrNull() ?: 50).normalized()
                    maxInput = safeLimits.maxInputChars.toString(); maxOutput = safeLimits.maxOutputTokens.toString()
                    timeout = safeLimits.timeoutSeconds.toString(); dailyCap = safeLimits.dailyCap.toString()
                    prefs.edit {
                        putString("ai_provider", provider.name); putString("ai_model_${provider.name}", model); putString("ai_url_${provider.name}", baseUrl)
                        putInt("ai_daily_cap_${provider.name}", providerDailyCap.toIntOrNull()?.coerceIn(0, 1000) ?: safeLimits.dailyCap)
                        putString("ai_price_input_${provider.name}", inputPrice.toDoubleOrNull()?.takeIf { it >= 0.0 }?.toString().orEmpty())
                        putString("ai_price_output_${provider.name}", outputPrice.toDoubleOrNull()?.takeIf { it >= 0.0 }?.toString().orEmpty())
                        putString("ai_price_currency_${provider.name}", priceCurrency.ifBlank { "USD" })
                    }
                    fun normalized(value: String) = value.split(',').map(String::trim).filter(String::isNotBlank).joinToString(",")
                    prefs.edit { putString("ai_denied_packages", normalized(deniedPackages)); putString("ai_allowed_packages", normalized(allowedPackages));
                        putString("ai_app_list_mode", appListMode.name); putBoolean("ai_confirm_transmission", confirmTransmission) }
                    prefs.edit { putInt("ai_max_input_chars", safeLimits.maxInputChars); putInt("ai_max_output_tokens", safeLimits.maxOutputTokens); putInt("ai_request_timeout_seconds", safeLimits.timeoutSeconds); putInt("ai_daily_cap", safeLimits.dailyCap) }
                    secrets.put(provider, apiKey); status = context.getString(R.string.ai_status_saved)
                }) { Text(stringResource(R.string.ai_save)) }
                OutlinedButton(enabled = (provider == AiProvider.LOCAL || consent) && (!provider.requiresApiKey || apiKey.isNotBlank()), onClick = {
                    status = context.getString(R.string.ai_status_testing)
                    scope.launch { status = withContext(Dispatchers.IO) {
                        val safeLimits = AiUsageLimits(maxInput.toIntOrNull() ?: 4000, maxOutput.toIntOrNull() ?: 512,
                            timeout.toIntOrNull() ?: 45, dailyCap.toIntOrNull() ?: 50).normalized()
                        AiClient().discoverModels(AiConfig(provider, model, baseUrl, apiKey, safeLimits.maxOutputTokens,
                            minOf(15, safeLimits.timeoutSeconds) * 1000, safeLimits.timeoutSeconds * 1000, allowLocalHttp))
                            .fold({ models -> context.getString(R.string.ai_status_models, models.take(8).joinToString()) },
                            { it.message ?: context.getString(R.string.ai_status_connection_failed) })
                    } }
                }) { Text(stringResource(R.string.ai_test)) }
                TextButton(onClick = { secrets.remove(provider); apiKey = ""; status = context.getString(R.string.ai_status_key_removed) }) { Text(stringResource(R.string.ai_remove_key)) }
            }
            status?.let { Text(it) }
            }
            if (section == AiSettingsSection.COMMANDS) {
            HorizontalDivider()
            Text(stringResource(R.string.ai_builtin_commands), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_commands_explanation))
            DefaultPromptCommands.all.forEach { Text("${it.trigger} - ${it.name}") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.ai_manage_commands), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { editingIndex = null; showCommandDialog = true }) { Text(stringResource(R.string.ai_add)) }
            }
            commands.forEachIndexed { index, command ->
                ListItem(headlineContent = { Text(command.name) }, supportingContent = { Text("${command.trigger} · ${command.prompt}", maxLines = 2) },
                    leadingContent = { Switch(command.enabled, { value -> commands = commands.toMutableList().also { it[index] = command.copy(enabled = value) }; commandStore.save(commands) }) },
                    trailingContent = { Row {
                        Checkbox(command.trigger in pinnedTriggers, { checked ->
                            pinnedTriggers = if (checked) pinnedTriggers + command.trigger else pinnedTriggers - command.trigger
                            prefs.edit { putString("ai_pinned_commands", pinnedTriggers.joinToString(",")) }
                        }, modifier = Modifier.padding(top = 4.dp))
                        TextButton(onClick = { editingIndex = index; showCommandDialog = true }) { Text(stringResource(R.string.ai_edit)) }
                        TextButton(onClick = { commands = commands.toMutableList().also { it.removeAt(index) }; commandStore.save(commands) }) { Text(stringResource(R.string.ai_delete)) }
                    } })
            }
            OutlinedButton(onClick = { commands = AiCommandCrud.defaults(); commandStore.save(commands) }) { Text(stringResource(R.string.ai_reset_commands)) }
            }
            if (section == AiSettingsSection.ADVANCED) {
            HorizontalDivider()
            Text(stringResource(R.string.ai_tools_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_tools_summary))
            searches.forEachIndexed { index, item -> ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text("${item.trigger} · ${item.urlTemplate}") },
                leadingContent = { Switch(item.enabled, { value -> searches = searches.toMutableList().also { it[index] = item.copy(enabled = value) }; toolStore.saveSearches(searches) }) }) }
            OutlinedTextField(searchName, { searchName = it }, label = { Text(stringResource(R.string.ai_search_name)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(searchTrigger, { searchTrigger = it }, label = { Text(stringResource(R.string.ai_search_trigger)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(searchUrl, { searchUrl = it }, label = { Text(stringResource(R.string.ai_search_url)) }, modifier = Modifier.fillMaxWidth())
            val searchDraft = WebSearchCommand(searchName, searchTrigger, searchUrl)
            val searchError = AiToolValidator.searchError(searchDraft, searches)
            Button(enabled = searchError == null, onClick = { searches = searches + searchDraft; toolStore.saveSearches(searches); searchName = ""; searchTrigger = ""; searchUrl = "" }) { Text(stringResource(R.string.ai_add_search)) }
            if (searchName.isNotBlank() || searchTrigger.isNotBlank() || searchUrl.isNotBlank()) searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(stringResource(R.string.ai_app_commands), style = MaterialTheme.typography.titleSmall)
            appCommands.forEachIndexed { index, item -> ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text("${item.trigger} · ${item.packageName}") },
                trailingContent = { TextButton(onClick = { appCommands = appCommands.toMutableList().also { it.removeAt(index) }; toolStore.saveApps(appCommands) }) { Text(stringResource(R.string.ai_delete)) } }) }
            OutlinedTextField(appName, { appName = it }, label = { Text(stringResource(R.string.ai_app_name)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(appTrigger, { appTrigger = it }, label = { Text(stringResource(R.string.ai_app_trigger)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(appPackage, { appPackage = it }, label = { Text(stringResource(R.string.ai_app_package)) }, modifier = Modifier.fillMaxWidth())
            val appDraft = AppLaunchCommand(appName, appTrigger, appPackage)
            val appError = AiToolValidator.appError(appDraft, appCommands)
            Button(enabled = appError == null, onClick = { appCommands = appCommands + appDraft; toolStore.saveApps(appCommands); appName = ""; appTrigger = ""; appPackage = "" }) { Text(stringResource(R.string.ai_add_app)) }
            if (appName.isNotBlank() || appTrigger.isNotBlank() || appPackage.isNotBlank()) appError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Text(stringResource(R.string.ai_transfer_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_transfer_summary))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, ProductIdentity.AI_CONFIG_EXPORT_FILENAME)) }) { Text(stringResource(R.string.ai_export)) }
                OutlinedButton(onClick = { importPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")) }) { Text(stringResource(R.string.ai_import)) }
            }
            HorizontalDivider()
            Text(stringResource(R.string.ai_before_using_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_before_using_summary))
            }
        }
    }
    if (showCommandDialog) CommandEditorDialog(commands.getOrNull(editingIndex ?: -1), commands, onDismiss = { showCommandDialog = false }) { value ->
        val updated = commands.toMutableList()
        editingIndex?.let { updated[it] = value } ?: updated.add(value)
        commands = updated; commandStore.save(updated); showCommandDialog = false
    }
    pendingImport?.let { incoming ->
        val current = remember(incoming) { AiConfigTransfer.parse(AiConfigTransfer.export(context)) }
        val diff = remember(incoming) { AiConfigTransfer.diff(current, incoming) }
        AlertDialog(onDismissRequest = { pendingImport = null }, title = { Text(stringResource(R.string.ai_import_title)) },
            text = { Text(importDiffSummary(diff)) },
            confirmButton = { TextButton(enabled = diff.hasChanges, onClick = {
                runCatching { AiConfigTransfer.apply(context, incoming) }.onSuccess {
                    provider = AiProvider.valueOf(it.provider); model = it.models[provider.name] ?: provider.defaultModel
                    baseUrl = it.baseUrls[provider.name] ?: provider.defaultBaseUrl; apiKey = secrets.get(provider).orEmpty()
                    enabled = it.enabled; consent = it.consent; deniedPackages = it.deniedPackages; allowedPackages = it.allowedPackages
                    appListMode = AiAppListMode.valueOf(it.appListMode); confirmTransmission = it.confirmTransmission
                    cleanupMode = TriggerCleanupMode.valueOf(it.triggerCleanup); maxInput = it.maxInputChars.toString()
                    maxOutput = it.maxOutputTokens.toString(); timeout = it.requestTimeoutSeconds.toString(); dailyCap = it.dailyCap.toString()
                    commands = it.commands; searches = it.searches; appCommands = it.appLaunches
                    status = context.getString(R.string.ai_import_complete)
                }.onFailure { status = context.getString(R.string.ai_import_failed, it.message.orEmpty()) }
                pendingImport = null
            }) { Text(stringResource(R.string.ai_import)) } },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text(stringResource(R.string.ai_cancel)) } })
    }
}

enum class AiSettingsSection { COMMANDS, PRIVACY, ADVANCED }

@Composable private fun CommandEditorDialog(initial: StoredPromptCommand?, commands: List<StoredPromptCommand>, onDismiss: () -> Unit, onSave: (StoredPromptCommand) -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }; var trigger by remember { mutableStateOf(initial?.trigger.orEmpty()) }
    var prompt by remember { mutableStateOf(initial?.prompt ?: "Rewrite this text:\n{{text}}") }
    val draft = StoredPromptCommand(name, trigger, prompt, initial?.enabled ?: true, initial?.kind ?: AiActionKind.IMPROVE)
    val others = commands.filterIndexed { index, _ -> initial == null || commands[index] !== initial }
    val error = AiCommandValidator.error(draft, listOf(draft) + others)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(if (initial == null) R.string.ai_command_add_title else R.string.ai_command_edit_title)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.ai_name)) })
            OutlinedTextField(trigger, { trigger = it }, label = { Text(stringResource(R.string.ai_unique_trigger)) })
            OutlinedTextField(prompt, { prompt = it }, label = { Text(stringResource(R.string.ai_prompt_template)) }, minLines = 3,
                supportingText = { Text(stringResource(R.string.ai_prompt_template_support)) })
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = error == null, onClick = { onSave(draft) }) { Text(stringResource(R.string.ai_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } })
}

@Composable
private fun importDiffSummary(diff: AiConfigTransfer.Diff): String {
    val lines = mutableListOf<String>()
    if (!diff.hasChanges) lines += stringResource(R.string.ai_import_no_changes)
    if (diff.providerChanged) lines += stringResource(R.string.ai_import_provider_changed)
    if (diff.modelProvidersChanged.isNotEmpty()) lines += stringResource(R.string.ai_import_models_changed, diff.modelProvidersChanged.joinToString())
    if (diff.baseUrlProvidersChanged.isNotEmpty()) lines += stringResource(R.string.ai_import_urls_changed, diff.baseUrlProvidersChanged.joinToString())
    if (diff.settingsChanged.isNotEmpty()) lines += stringResource(R.string.ai_import_settings_changed, diff.settingsChanged.joinToString())
    if (diff.commands.hasChanges) lines += stringResource(R.string.ai_import_collection_diff, stringResource(R.string.ai_commands_label), diff.commands.added, diff.commands.changed, diff.commands.removed)
    if (diff.searches.hasChanges) lines += stringResource(R.string.ai_import_collection_diff, stringResource(R.string.ai_search_tools_label), diff.searches.added, diff.searches.changed, diff.searches.removed)
    if (diff.apps.hasChanges) lines += stringResource(R.string.ai_import_collection_diff, stringResource(R.string.ai_app_tools_label), diff.apps.added, diff.apps.changed, diff.apps.removed)
    lines += ""
    lines += stringResource(R.string.ai_import_keys_unchanged)
    return lines.joinToString("\n")
}

private fun TriggerCleanupMode.labelResource() = when (this) {
    TriggerCleanupMode.KEEP -> R.string.ai_cleanup_keep
    TriggerCleanupMode.REMOVE_TRIGGER -> R.string.ai_cleanup_trigger
    TriggerCleanupMode.REMOVE_SOURCE_AND_TRIGGER -> R.string.ai_cleanup_all
}

@Composable private fun ProviderPicker(value: AiProvider, onChange: (AiProvider) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AiProvider.entries.chunked(3).forEach { providers ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { providers.forEach {
                FilterChip(selected = value == it, onClick = { onChange(it) }, label = {
                    Text(it.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase))
                })
            } }
        }
    }
}
