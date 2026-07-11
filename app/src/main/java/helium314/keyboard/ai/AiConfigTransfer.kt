// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class PortableAiConfig(
    val version: Int = 1, val provider: String, val models: Map<String, String>, val baseUrls: Map<String, String>,
    val enabled: Boolean, val consent: Boolean, val deniedPackages: String,
    val commands: List<StoredPromptCommand>, val searches: List<WebSearchCommand>, val appLaunches: List<AppLaunchCommand>,
)

object AiConfigTransfer {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    fun export(context: Context, searches: List<WebSearchCommand> = AiToolStore(context).searches(), apps: List<AppLaunchCommand> = AiToolStore(context).apps()): String {
        val p = context.prefs()
        val value = PortableAiConfig(provider = p.getString("ai_provider", "OPENAI")!!,
            models = AiProvider.entries.associate { it.name to p.getString("ai_model_${it.name}", it.defaultModel)!! },
            baseUrls = AiProvider.entries.associate { it.name to p.getString("ai_url_${it.name}", it.defaultBaseUrl)!! },
            enabled = p.getBoolean("ai_remote_enabled", false), consent = p.getBoolean("ai_remote_consent", false),
            deniedPackages = p.getString("ai_denied_packages", "")!!, commands = AiCommandStore(context).load(), searches = searches, appLaunches = apps)
        return json.encodeToString(value)
    }
    fun import(context: Context, text: String): PortableAiConfig {
        val value = json.decodeFromString<PortableAiConfig>(text)
        require(value.version == 1) { "Unsupported AI configuration version" }
        require(value.provider in AiProvider.entries.map { it.name }) { "Unknown provider" }
        value.commands.forEach { require(AiCommandValidator.error(it, value.commands.filter { other -> other !== it }) == null) }
        value.searches.forEach { require(AiToolValidator.searchError(it, value.searches.filter { other -> other !== it }) == null) }
        value.appLaunches.forEach { require(AiToolValidator.appError(it, value.appLaunches.filter { other -> other !== it }) == null) }
        context.prefs().edit {
            putString("ai_provider", value.provider); putBoolean("ai_remote_enabled", value.enabled); putBoolean("ai_remote_consent", value.consent)
            putString("ai_denied_packages", value.deniedPackages)
            value.models.forEach { (k, v) -> putString("ai_model_$k", v) }; value.baseUrls.forEach { (k, v) -> putString("ai_url_$k", v) }
        }
        AiCommandStore(context).save(value.commands)
        AiToolStore(context).apply { saveSearches(value.searches); saveApps(value.appLaunches) }
        return value
    }
}
