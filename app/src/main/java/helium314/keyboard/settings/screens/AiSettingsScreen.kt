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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.ai.*
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.filePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsScreen(onClickBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.prefs()
    val secrets = remember { AiKeyStore(context) }
    var provider by remember { mutableStateOf(runCatching { AiProvider.valueOf(prefs.getString("ai_provider", "OPENAI")!!) }.getOrDefault(AiProvider.OPENAI)) }
    var model by remember(provider) { mutableStateOf(prefs.getString("ai_model_${provider.name}", provider.defaultModel)!!) }
    var baseUrl by remember(provider) { mutableStateOf(prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl)!!) }
    var apiKey by remember(provider) { mutableStateOf(secrets.get(provider).orEmpty()) }
    var consent by remember { mutableStateOf(prefs.getBoolean("ai_remote_consent", false)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("ai_remote_enabled", false)) }
    var deniedPackages by remember { mutableStateOf(prefs.getString("ai_denied_packages", "").orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    val commandStore = remember { AiCommandStore(context) }
    var commands by remember { mutableStateOf(commandStore.load()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showCommandDialog by remember { mutableStateOf(false) }
    val toolStore = remember { AiToolStore(context) }
    var searches by remember { mutableStateOf(toolStore.searches()) }
    var searchName by remember { mutableStateOf("") }; var searchTrigger by remember { mutableStateOf("") }; var searchUrl by remember { mutableStateOf("") }
    var appCommands by remember { mutableStateOf(toolStore.apps()) }
    var appName by remember { mutableStateOf("") }; var appTrigger by remember { mutableStateOf("") }; var appPackage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val exportPicker = filePicker { uri -> runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(AiConfigTransfer.export(context).toByteArray()) } }
        .onSuccess { status = "AI configuration exported without API keys" }.onFailure { status = "Export failed" } }
    val importPicker = filePicker { uri -> runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { AiConfigTransfer.import(context, it.readText()) } ?: error("Empty file") }
        .onSuccess { imported -> commands = imported.commands; status = "Imported ${imported.commands.size} commands; API keys were unchanged" }.onFailure { status = "Import rejected: ${it.message}" } }

    Scaffold(topBar = { TopAppBar(title = { Text("AI & prompt shortcuts") }, navigationIcon = { BackButton(onClickBack) }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Bring your own API key", style = MaterialTheme.typography.titleMedium)
            Text("AI is off by default. When enabled, only text you explicitly invoke is sent to your selected provider. Never use AI in passwords, payment fields, private/incognito mode, or for confidential text.")
            Row { Checkbox(consent, { consent = it; prefs.edit { putBoolean("ai_remote_consent", it) } }); Text("I understand text will leave this device", Modifier.padding(top = 12.dp)) }
            Row { Switch(enabled, { enabled = it; prefs.edit { putBoolean("ai_remote_enabled", it) } }, enabled = consent); Text("Enable typed AI commands", Modifier.padding(start = 12.dp, top = 12.dp)) }
            OutlinedTextField(deniedPackages, { deniedPackages = it }, label = { Text("Blocked apps (package names, comma-separated)") },
                supportingText = { Text("AI never runs in these apps") }, modifier = Modifier.fillMaxWidth())
            ProviderPicker(provider) { provider = it; model = prefs.getString("ai_model_${it.name}", it.defaultModel)!!; baseUrl = prefs.getString("ai_url_${it.name}", it.defaultBaseUrl)!!; apiKey = secrets.get(it).orEmpty() }
            OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API key (encrypted on device)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    prefs.edit { putString("ai_provider", provider.name); putString("ai_model_${provider.name}", model); putString("ai_url_${provider.name}", baseUrl) }
                    prefs.edit { putString("ai_denied_packages", deniedPackages.split(',').map(String::trim).filter(String::isNotBlank).joinToString(",")) }
                    secrets.put(provider, apiKey); status = "Saved"
                }) { Text("Save") }
                OutlinedButton(enabled = consent && apiKey.isNotBlank(), onClick = {
                    status = "Testing…"
                    scope.launch { status = withContext(Dispatchers.IO) {
                        AiClient().complete(AiConfig(provider, model, baseUrl, apiKey), "Reply with only OK", "Connection test").fold({ "Connected" }, { it.message ?: "Connection failed" })
                    } }
                }) { Text("Test") }
                TextButton(onClick = { secrets.remove(provider); apiKey = ""; status = "Key removed" }) { Text("Remove key") }
            }
            status?.let { Text(it) }
            HorizontalDivider()
            Text("Built-in commands", style = MaterialTheme.typography.titleMedium)
            Text("Type a trigger after text. The original text must remain untouched if the request fails or is cancelled.")
            DefaultPromptCommands.all.forEach { Text("${it.trigger}  —  ${it.name}") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Manage commands", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { editingIndex = null; showCommandDialog = true }) { Text("Add") }
            }
            commands.forEachIndexed { index, command ->
                ListItem(headlineContent = { Text(command.name) }, supportingContent = { Text("${command.trigger} · ${command.prompt}", maxLines = 2) },
                    leadingContent = { Switch(command.enabled, { value -> commands = commands.toMutableList().also { it[index] = command.copy(enabled = value) }; commandStore.save(commands) }) },
                    trailingContent = { Row {
                        TextButton(onClick = { editingIndex = index; showCommandDialog = true }) { Text("Edit") }
                        TextButton(onClick = { commands = commands.toMutableList().also { it.removeAt(index) }; commandStore.save(commands) }) { Text("Delete") }
                    } })
            }
            OutlinedButton(onClick = { commands = DefaultPromptCommands.all.map { StoredPromptCommand(it.name, it.trigger, it.instruction) }; commandStore.save(commands) }) { Text("Reset default commands") }
            HorizontalDivider()
            Text("Search and app tools", style = MaterialTheme.typography.titleMedium)
            Text("Privacy-conscious presets use DuckDuckGo, Brave Search, and Startpage. URLs open only after explicit action. App commands use explicit package names and remain subject to Android app-visibility limits.")
            searches.forEachIndexed { index, item -> ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text("${item.trigger} · ${item.urlTemplate}") },
                leadingContent = { Switch(item.enabled, { value -> searches = searches.toMutableList().also { it[index] = item.copy(enabled = value) }; toolStore.saveSearches(searches) }) }) }
            OutlinedTextField(searchName, { searchName = it }, label = { Text("Search name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(searchTrigger, { searchTrigger = it }, label = { Text("Search trigger") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(searchUrl, { searchUrl = it }, label = { Text("HTTPS URL with {{query}}") }, modifier = Modifier.fillMaxWidth())
            val searchDraft = WebSearchCommand(searchName, searchTrigger, searchUrl)
            val searchError = AiToolValidator.searchError(searchDraft, searches)
            Button(enabled = searchError == null, onClick = { searches = searches + searchDraft; toolStore.saveSearches(searches); searchName = ""; searchTrigger = ""; searchUrl = "" }) { Text("Add search command") }
            if (searchName.isNotBlank() || searchTrigger.isNotBlank() || searchUrl.isNotBlank()) searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("App-launch commands", style = MaterialTheme.typography.titleSmall)
            appCommands.forEachIndexed { index, item -> ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text("${item.trigger} · ${item.packageName}") },
                trailingContent = { TextButton(onClick = { appCommands = appCommands.toMutableList().also { it.removeAt(index) }; toolStore.saveApps(appCommands) }) { Text("Delete") } }) }
            OutlinedTextField(appName, { appName = it }, label = { Text("App name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(appTrigger, { appTrigger = it }, label = { Text("App trigger") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(appPackage, { appPackage = it }, label = { Text("Explicit package, e.g. com.example.app") }, modifier = Modifier.fillMaxWidth())
            val appDraft = AppLaunchCommand(appName, appTrigger, appPackage)
            val appError = AiToolValidator.appError(appDraft, appCommands)
            Button(enabled = appError == null, onClick = { appCommands = appCommands + appDraft; toolStore.saveApps(appCommands); appName = ""; appTrigger = ""; appPackage = "" }) { Text("Add app command") }
            if (appName.isNotBlank() || appTrigger.isNotBlank() || appPackage.isNotBlank()) appError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Text("Configuration transfer", style = MaterialTheme.typography.titleMedium)
            Text("Exports include provider names, models, URLs, commands, toggles, and denylist. API keys and typed text are never exported.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "heliboard-ai-config.json")) }) { Text("Export") }
                OutlinedButton(onClick = { importPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")) }) { Text("Import") }
            }
            HorizontalDivider()
            Text("Before using remote AI", style = MaterialTheme.typography.titleMedium)
            Text("Add your provider key and review its pricing and data policy. Test it, enable remote commands, and add the AI key in Toolbar settings for selections. Use the app denylist for private apps and preview every result. Provider usage may cost money.")
        }
    }
    if (showCommandDialog) CommandEditorDialog(commands.getOrNull(editingIndex ?: -1), commands, onDismiss = { showCommandDialog = false }) { value ->
        val updated = commands.toMutableList()
        editingIndex?.let { updated[it] = value } ?: updated.add(value)
        commands = updated; commandStore.save(updated); showCommandDialog = false
    }
}

@Composable private fun CommandEditorDialog(initial: StoredPromptCommand?, commands: List<StoredPromptCommand>, onDismiss: () -> Unit, onSave: (StoredPromptCommand) -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }; var trigger by remember { mutableStateOf(initial?.trigger.orEmpty()) }
    var prompt by remember { mutableStateOf(initial?.prompt ?: "Rewrite this text:\n{{text}}") }
    val draft = StoredPromptCommand(name, trigger, prompt, initial?.enabled ?: true)
    val others = commands.filterIndexed { index, _ -> initial == null || commands[index] !== initial }
    val error = AiCommandValidator.error(draft, listOf(draft) + others)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "Add AI command" else "Edit AI command") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") })
            OutlinedTextField(trigger, { trigger = it }, label = { Text("Unique trigger") })
            OutlinedTextField(prompt, { prompt = it }, label = { Text("Prompt template") }, minLines = 3,
                supportingText = { Text("Use {{text}} where selected or typed text should appear. Without it, text is appended automatically.") })
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = error == null, onClick = { onSave(draft) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable private fun ProviderPicker(value: AiProvider, onChange: (AiProvider) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { AiProvider.entries.forEach {
        FilterChip(selected = value == it, onClick = { onChange(it) }, label = { Text(it.name.lowercase().replaceFirstChar(Char::uppercase)) })
    } }
}
