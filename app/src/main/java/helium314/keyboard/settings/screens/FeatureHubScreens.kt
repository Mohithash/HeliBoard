// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.ai.*
import helium314.keyboard.clipboard.manager.*
import helium314.keyboard.clipboard.root.RootClipboardPreferences
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.SettingsDestination
import helium314.keyboard.settings.preferences.Preference
import helium314.keyboard.settings.preferences.PreferenceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

object FeatureSetupState {
    const val PREF_COMPLETE = "heliboard_plus_feature_setup_complete"
    const val PREF_DISMISSED = "heliboard_plus_feature_setup_dismissed"
    fun shouldShow(complete: Boolean, dismissed: Boolean) = !complete && !dismissed
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiOverviewScreen(
    onProvider: () -> Unit,
    onModels: () -> Unit,
    onCommands: () -> Unit,
    onPrivacy: () -> Unit,
    onAdvanced: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = context.prefs()
    val provider = runCatching { AiProvider.valueOf(prefs.getString("ai_provider", AiProvider.LOCAL.name)!!) }
        .getOrDefault(AiProvider.LOCAL)
    val enabled = prefs.getBoolean("ai_remote_enabled", false)
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.ai_assistant_title)) }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.ai_overview_intro),
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
            PreferenceCategory(stringResource(R.string.ai_get_started))
            Preference(
                name = stringResource(R.string.ai_provider_setup_title),
                description = if (!enabled) stringResource(R.string.ai_status_off) else provider.friendlyName(),
                onClick = onProvider,
                icon = R.drawable.ic_settings_correction,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.local_models_title),
                description = stringResource(R.string.local_models_route_summary),
                onClick = onModels,
                icon = R.drawable.ic_settings_advanced,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.ai_commands_route_title),
                description = stringResource(R.string.ai_commands_route_summary),
                onClick = onCommands,
                icon = R.drawable.ic_settings_toolbar,
            ) { NextScreenIcon() }
            PreferenceCategory(stringResource(R.string.ai_safety_section))
            Preference(
                name = stringResource(R.string.ai_privacy_route_title),
                description = stringResource(R.string.ai_privacy_route_summary),
                onClick = onPrivacy,
                icon = R.drawable.ic_settings_advanced,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.ai_advanced_route_title),
                description = stringResource(R.string.ai_advanced_route_summary),
                onClick = onAdvanced,
                icon = R.drawable.ic_settings_advanced,
            ) { NextScreenIcon() }
            Text(stringResource(R.string.ai_feature_honesty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardOverviewScreen(
    onOpenManager: () -> Unit,
    onExpansion: () -> Unit,
    onCapture: () -> Unit,
    onData: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = context.prefs()
    var stats by remember { mutableStateOf<ClipboardStats?>(null) }
    LaunchedEffect(Unit) {
        stats = withContext(Dispatchers.IO) { ClipboardRepositoryProvider.open(context).use { it.stats() } }
    }
    val capture = prefs.getBoolean(RootClipboardPreferences.ENABLED, false)
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.clipboard_hub_title)) }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.clipboard_hub_intro), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            Preference(
                name = stringResource(R.string.clipboard_open_manager),
                description = stats?.let { stringResource(R.string.clipboard_hub_count, it.clipCount, it.snippetCount) }
                    ?: stringResource(R.string.clipboard_loading),
                onClick = onOpenManager,
                icon = R.drawable.sym_keyboard_clipboard_rounded,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.clipboard_shortcuts_route_title),
                description = stringResource(R.string.clipboard_shortcuts_route_summary),
                onClick = onExpansion,
                icon = R.drawable.ic_settings_toolbar,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.root_clipboard_capture_title),
                description = stringResource(if (capture) R.string.root_clipboard_capture_on else R.string.root_clipboard_capture_off),
                onClick = onCapture,
                icon = R.drawable.ic_settings_advanced,
            ) { NextScreenIcon() }
            Preference(
                name = stringResource(R.string.clipboard_data_route_title),
                description = stringResource(R.string.clipboard_data_route_summary),
                onClick = onData,
                icon = R.drawable.ic_settings_advanced,
            ) { NextScreenIcon() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeatureSetupScreen(onAi: () -> Unit, onClipboard: () -> Unit, onDone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun finish() {
        prefs.edit { putBoolean(FeatureSetupState.PREF_COMPLETE, true); remove(FeatureSetupState.PREF_DISMISSED) }
        onDone()
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.feature_setup_title)) }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.feature_setup_intro), style = MaterialTheme.typography.bodyLarge)
            ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onClipboard)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.clipboard_hub_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.feature_setup_clipboard_summary))
                }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        ClipboardRepositoryProvider.open(context).use { repository ->
                            if (repository.findByShortcut(";email", false) != null) false else {
                                val now = System.currentTimeMillis()
                                repository.upsert(ClipboardItem(
                                    id = UUID.randomUUID().toString(), kind = ClipboardItemKind.SNIPPET,
                                    title = context.getString(R.string.feature_setup_sample_email_title),
                                    text = context.getString(R.string.feature_setup_sample_email_text),
                                    templates = listOf(context.getString(R.string.feature_setup_sample_email_text)),
                                    shortcut = ";email", createdAt = now,
                                ))
                                true
                            }
                        }
                    }
                    message = context.getString(if (result) R.string.feature_setup_sample_created else R.string.feature_setup_sample_exists)
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.feature_setup_create_sample)) }
            ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onAi)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.ai_assistant_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.feature_setup_ai_summary))
                }
            }
            Text(stringResource(R.string.feature_setup_safety), style = MaterialTheme.typography.bodySmall)
            Button(onClick = ::finish, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.feature_setup_finish)) }
            TextButton(onClick = {
                prefs.edit { putBoolean(FeatureSetupState.PREF_DISMISSED, true) }
                onDone()
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.feature_setup_skip)) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProviderSetupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    val keyStore = remember { AiKeyStore(context) }
    var provider by remember { mutableStateOf(runCatching { AiProvider.valueOf(prefs.getString("ai_provider", AiProvider.LOCAL.name)!!) }.getOrDefault(AiProvider.LOCAL)) }
    var key by remember(provider) { mutableStateOf(keyStore.get(provider).orEmpty()) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember(provider) { mutableStateOf(prefs.getString("ai_model_${provider.name}", provider.defaultModel).orEmpty()) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var enableProvider by remember { mutableStateOf(prefs.getBoolean("ai_remote_enabled", false)) }
    var baseUrl by remember(provider) { mutableStateOf(prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl).orEmpty()) }
    val scope = rememberCoroutineScope()
    val cloud = provider.isCloud
    fun selectProvider(value: AiProvider) {
        provider = value
        enableProvider = false
        status = null
        statusIsError = false
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.ai_provider_setup_title)) }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.ai_provider_setup_intro))
            AiProvider.entries.filter { it in listOf(AiProvider.LOCAL, AiProvider.OPENAI, AiProvider.GEMINI, AiProvider.DEEPSEEK, AiProvider.OPENAI_COMPATIBLE, AiProvider.OLLAMA) }.forEach { option ->
                ElevatedCard(Modifier.fillMaxWidth().clickable { selectProvider(option) }) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(provider == option, onClick = { selectProvider(option) })
                        Column {
                            Text(option.friendlyName(), style = MaterialTheme.typography.titleSmall)
                            Text(option.description(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (provider == AiProvider.LOCAL) {
                Text(stringResource(R.string.ai_local_honest_description), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { SettingsDestination.navigateTo(SettingsDestination.AiModels) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.local_models_manage))
                }
            } else {
                Text(stringResource(R.string.ai_cloud_privacy_notice), color = MaterialTheme.colorScheme.error)
                provider.keyUrl()?.let { url ->
                    OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
                        Text(stringResource(R.string.ai_create_key, provider.friendlyName()))
                    }
                }
                if (provider.requiresApiKey) {
                    OutlinedTextField(
                        key, { key = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.ai_api_key)) },
                        supportingText = { Text(stringResource(R.string.ai_key_storage_explanation)) },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(stringResource(if (showKey) R.string.ai_hide_key else R.string.ai_show_key)) } },
                    )
                }
                if (models.isNotEmpty()) {
                    Text(stringResource(R.string.ai_choose_model), style = MaterialTheme.typography.titleSmall)
                    models.take(8).forEach { value ->
                        Row(Modifier.fillMaxWidth().clickable { model = value }.padding(vertical = 4.dp)) {
                            RadioButton(model == value, { model = value }); Text(value, Modifier.padding(top = 12.dp))
                        }
                    }
                } else OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ai_model)) })
                TextButton(onClick = { advanced = !advanced }) { Text(stringResource(if (advanced) R.string.ai_hide_advanced else R.string.ai_show_advanced)) }
                if (advanced) OutlinedTextField(baseUrl, { baseUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ai_base_url)) })
                OutlinedButton(
                    enabled = !busy && (!provider.requiresApiKey || key.isNotBlank()),
                    onClick = {
                        busy = true; statusIsError = false; status = context.getString(R.string.ai_status_testing)
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                AiClient().discoverModels(AiConfig(provider, model, baseUrl, key)).fold(
                                    { Result.success(it) }, { Result.failure(it) },
                                )
                            }
                            busy = false
                            result.onSuccess {
                                statusIsError = false
                                models = it; status = context.getString(R.string.ai_zero_content_test_success, it.size)
                            }.onFailure {
                                statusIsError = true
                                status = context.getString(R.string.ai_actionable_test_error, it.message ?: context.getString(R.string.ai_status_connection_failed))
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.ai_test_no_content)) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ai_enable_selected_provider), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(if (cloud) R.string.ai_enable_cloud_provider_summary else R.string.ai_enable_local_provider_summary),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(enableProvider, { enableProvider = it })
            }
            Button(onClick = {
                keyStore.put(provider, key)
                prefs.edit {
                    putString("ai_provider", provider.name)
                    putString("ai_model_${provider.name}", model)
                    putString("ai_url_${provider.name}", baseUrl)
                    val ready = !provider.requiresApiKey || key.isNotBlank()
                    putBoolean("ai_remote_consent", cloud && enableProvider && ready)
                    putBoolean("ai_remote_enabled", enableProvider && ready)
                    putBoolean("ai_allow_cloud_fallback", false)
                    putBoolean("ai_confirm_transmission", true)
                }
                statusIsError = false
                status = context.getString(R.string.ai_status_saved)
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ai_save_provider)) }
            if (provider.requiresApiKey && keyStore.get(provider) != null) TextButton(onClick = { keyStore.remove(provider); key = "" }) { Text(stringResource(R.string.ai_remove_key)) }
            status?.let { Text(it, color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun AiProvider.friendlyName(): String = when (this) {
    AiProvider.LOCAL -> stringResource(R.string.ai_provider_local_recommended)
    AiProvider.OPENAI -> "OpenAI"
    AiProvider.GEMINI -> "Gemini"
    AiProvider.DEEPSEEK -> "DeepSeek"
    AiProvider.OPENAI_COMPATIBLE -> stringResource(R.string.ai_provider_compatible)
    AiProvider.OLLAMA -> "Ollama / LAN"
}

@Composable
private fun AiProvider.description(): String = when (this) {
    AiProvider.LOCAL -> stringResource(R.string.ai_provider_local_summary)
    AiProvider.OPENAI, AiProvider.GEMINI, AiProvider.DEEPSEEK -> stringResource(R.string.ai_provider_cloud_summary)
    AiProvider.OPENAI_COMPATIBLE -> stringResource(R.string.ai_provider_compatible_summary)
    AiProvider.OLLAMA -> stringResource(R.string.ai_provider_ollama_summary)
}

private fun AiProvider.keyUrl(): String? = when (this) {
    AiProvider.OPENAI -> "https://platform.openai.com/api-keys"
    AiProvider.GEMINI -> "https://aistudio.google.com/app/apikey"
    AiProvider.DEEPSEEK -> "https://platform.deepseek.com/api_keys"
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardExpansionSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    var enabled by remember { mutableStateOf(prefs.getBoolean(TextExpansionCoordinator.PREF_ENABLED, true)) }
    var explicitTrigger by remember {
        mutableStateOf(prefs.getString(TextExpansionCoordinator.PREF_EXPLICIT_TRIGGER, "::").orEmpty())
    }
    var blockedApps by remember {
        mutableStateOf(prefs.getString(TextExpansionCoordinator.PREF_BLOCKED_APPS, "").orEmpty())
    }
    var delimiters by remember {
        mutableStateOf(prefs.getStringSet(TextExpansionCoordinator.PREF_DELIMITERS, null)?.mapNotNull {
            runCatching { ExpansionDelimiter.valueOf(it) }.getOrNull()
        }?.toSet() ?: setOf(ExpansionDelimiter.SPACE, ExpansionDelimiter.TAB, ExpansionDelimiter.ENTER))
    }
    fun saveDelimiters(value: Set<ExpansionDelimiter>) {
        delimiters = value
        prefs.edit { putStringSet(TextExpansionCoordinator.PREF_DELIMITERS, value.map { it.name }.toSet()) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.clipboard_shortcuts_route_title)) },
            navigationIcon = { BackButton(onBack) },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.clipboard_expansion_intro), style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.clipboard_expander_enabled), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.clipboard_expander_enabled_summary), style = MaterialTheme.typography.bodySmall)
                }
                Switch(enabled, {
                    enabled = it
                    prefs.edit { putBoolean(TextExpansionCoordinator.PREF_ENABLED, it) }
                })
            }
            Text(stringResource(R.string.clipboard_expansion_delimiter_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.clipboard_expansion_delimiter_summary), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExpansionDelimiter.entries.forEach { delimiter ->
                    FilterChip(
                        selected = delimiter in delimiters,
                        onClick = { saveDelimiters(if (delimiter in delimiters) delimiters - delimiter else delimiters + delimiter) },
                        label = { Text(delimiter.label()) },
                    )
                }
            }
            OutlinedTextField(
                value = explicitTrigger,
                onValueChange = {
                    explicitTrigger = it.filterNot(Char::isWhitespace).take(8)
                    prefs.edit { putString(TextExpansionCoordinator.PREF_EXPLICIT_TRIGGER, explicitTrigger) }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = ExpansionDelimiter.EXPLICIT in delimiters,
                singleLine = true,
                label = { Text(stringResource(R.string.clipboard_explicit_trigger)) },
                supportingText = { Text(stringResource(R.string.clipboard_explicit_trigger_summary)) },
            )
            OutlinedTextField(
                value = blockedApps,
                onValueChange = {
                    blockedApps = it
                    prefs.edit { putString(TextExpansionCoordinator.PREF_BLOCKED_APPS, blockedApps) }
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.clipboard_blocked_apps)) },
                supportingText = { Text(stringResource(R.string.clipboard_blocked_apps_summary)) },
            )
            Text(stringResource(R.string.clipboard_expansion_privacy), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardCaptureSettingsScreen(onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.root_clipboard_capture_title)) },
            navigationIcon = { BackButton(onBack) },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RootClipboardSettingsSection()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardDataSettingsScreen(onOpenManager: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    val scope = rememberCoroutineScope()
    val initial = remember { RootClipboardPreferences.limits(context) }
    var retention by remember { mutableStateOf(initial.retentionDays.toString()) }
    var maxItems by remember { mutableStateOf(initial.maxItems.toString()) }
    var maxKiB by remember { mutableStateOf((initial.maxBytes / 1024).toString()) }
    var message by remember { mutableStateOf<String?>(null) }
    var stats by remember { mutableStateOf<ClipboardStats?>(null) }
    LaunchedEffect(Unit) {
        stats = runCatching {
            withContext(Dispatchers.IO) { ClipboardRepositoryProvider.open(context).use { it.stats() } }
        }.getOrNull()
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.clipboard_data_route_title)) },
            navigationIcon = { BackButton(onBack) },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.clipboard_data_intro), style = MaterialTheme.typography.bodyLarge)
            stats?.let {
                Text(
                    stringResource(R.string.clipboard_hub_count, it.clipCount, it.snippetCount),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            OutlinedTextField(
                retention, { retention = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.clipboard_retention_days)) },
            )
            OutlinedTextField(
                maxItems, { maxItems = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.clipboard_max_items_hint)) },
            )
            OutlinedTextField(
                maxKiB, { maxKiB = it.filter(Char::isDigit) },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.clipboard_max_kib_hint)) },
            )
            if (maxItems == "0" || maxKiB == "0" || retention == "0") {
                Text(stringResource(R.string.clipboard_unlimited_warning), color = MaterialTheme.colorScheme.error)
            }
            Button(onClick = {
                val limits = ClipboardLimits(
                    maxItems.toIntOrNull() ?: 1_000,
                    (maxKiB.toLongOrNull() ?: 8_192) * 1024,
                    retention.toIntOrNull() ?: 30,
                ).normalized()
                retention = limits.retentionDays.toString()
                maxItems = limits.maxItems.toString()
                maxKiB = (limits.maxBytes / 1024).toString()
                prefs.edit {
                    putInt(RootClipboardPreferences.RETENTION_DAYS, limits.retentionDays)
                    putInt(RootClipboardPreferences.MAX_ITEMS, limits.maxItems)
                    putLong(RootClipboardPreferences.MAX_BYTES, limits.maxBytes)
                }
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            ClipboardRepositoryProvider.open(context).use { it.prune(limits) }
                        }
                    }.onSuccess { message = context.getString(R.string.root_clipboard_limits_saved) }
                        .onFailure { message = context.getString(R.string.clipboard_manager_error, it.message.orEmpty()) }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clipboard_save_limits)) }
            HorizontalDivider()
            Text(stringResource(R.string.clipboard_json_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.clipboard_json_warning), color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.clipboard_json_help), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onOpenManager, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.clipboard_open_manager_import_export))
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ExpansionDelimiter.label() = stringResource(when (this) {
    ExpansionDelimiter.SPACE -> R.string.clipboard_delimiter_space
    ExpansionDelimiter.TAB -> R.string.clipboard_delimiter_tab
    ExpansionDelimiter.ENTER -> R.string.clipboard_delimiter_enter
    ExpansionDelimiter.EXPLICIT -> R.string.clipboard_delimiter_explicit
})

/** Search entries for the feature hubs and their beginner-facing sub-pages. */
fun createFeatureHubSettings(context: android.content.Context): List<Setting> = listOf(
    Setting(context, "screen_feature_setup", R.string.feature_setup_title, R.string.feature_setup_persistent_summary) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.FeatureSetup) }, description = it.description)
    },
    Setting(context, "screen_ai_assistant", R.string.ai_assistant_title, R.string.ai_overview_intro) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.Ai) }, description = it.description)
    },
    Setting(context, "screen_ai_provider", R.string.ai_provider_setup_title, R.string.ai_provider_setup_intro) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.AiProvider) }, description = it.description)
    },
    Setting(context, "screen_ai_commands", R.string.ai_commands_route_title, R.string.ai_commands_route_summary) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.AiCommands) }, description = it.description)
    },
    Setting(context, "screen_ai_privacy", R.string.ai_privacy_route_title, R.string.ai_privacy_route_summary) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.AiPrivacy) }, description = it.description)
    },
    Setting(context, "screen_clipboard_hub", R.string.clipboard_hub_title, R.string.clipboard_hub_intro) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.Clipboard) }, description = it.description)
    },
    Setting(context, "screen_clipboard_expansion", R.string.clipboard_shortcuts_route_title, R.string.clipboard_shortcuts_route_summary) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.ClipboardExpansion) }, description = it.description)
    },
    Setting(context, "screen_clipboard_capture", R.string.root_clipboard_capture_title, R.string.root_clipboard_capture_off) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.ClipboardCapture) }, description = it.description)
    },
    Setting(context, "screen_clipboard_data", R.string.clipboard_data_route_title, R.string.clipboard_data_route_summary) {
        Preference(it.title, { SettingsDestination.navigateTo(SettingsDestination.ClipboardData) }, description = it.description)
    },
)
