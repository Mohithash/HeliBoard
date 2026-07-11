// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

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
    val scope = rememberCoroutineScope()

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
        }
    }
}

@Composable private fun ProviderPicker(value: AiProvider, onChange: (AiProvider) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { AiProvider.entries.forEach {
        FilterChip(selected = value == it, onClick = { onChange(it) }, label = { Text(it.name.lowercase().replaceFirstChar(Char::uppercase)) })
    } }
}
