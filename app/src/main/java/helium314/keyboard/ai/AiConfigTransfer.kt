// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PortableAiConfig(
    val version: Int = 4,
    val provider: String,
    val models: Map<String, String>,
    val baseUrls: Map<String, String>,
    val enabled: Boolean,
    val consent: Boolean,
    val deniedPackages: String,
    val commands: List<StoredPromptCommand>,
    val searches: List<WebSearchCommand>,
    val appLaunches: List<AppLaunchCommand>,
    val triggerCleanup: String = TriggerCleanupMode.KEEP.name,
    val maxInputChars: Int = 4000,
    val maxOutputTokens: Int = 512,
    val requestTimeoutSeconds: Int = 45,
    val dailyCap: Int = 50,
    val profile: String = AiProfile.PRIVATE.name,
    val allowCloudFallback: Boolean = false,
    val allowLocalHttp: Boolean = false,
    val appListMode: String = AiAppListMode.DENYLIST.name,
    val allowedPackages: String = "",
    val confirmTransmission: Boolean = true,
)

object AiConfigTransfer {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val providerNames = AiProvider.entries.mapTo(mutableSetOf()) { it.name }

    fun export(
        context: Context,
        searches: List<WebSearchCommand> = AiToolStore(context).searches(),
        apps: List<AppLaunchCommand> = AiToolStore(context).apps(),
    ): String {
        val prefs = context.prefs()
        val value = PortableAiConfig(
            provider = prefs.getString("ai_provider", AiProvider.OPENAI.name)!!,
            models = AiProvider.entries.associate { it.name to prefs.getString("ai_model_${it.name}", it.defaultModel)!! },
            baseUrls = AiProvider.entries.associate { it.name to prefs.getString("ai_url_${it.name}", it.defaultBaseUrl)!! },
            enabled = prefs.getBoolean("ai_remote_enabled", false),
            consent = prefs.getBoolean("ai_remote_consent", false),
            deniedPackages = prefs.getString("ai_denied_packages", "")!!,
            commands = AiCommandStore(context).load(),
            searches = searches,
            appLaunches = apps,
            triggerCleanup = prefs.getString("ai_trigger_cleanup", TriggerCleanupMode.KEEP.name)!!,
            maxInputChars = prefs.getInt("ai_max_input_chars", 4000),
            maxOutputTokens = prefs.getInt("ai_max_output_tokens", 512),
            requestTimeoutSeconds = prefs.getInt("ai_request_timeout_seconds", 45),
            dailyCap = prefs.getInt("ai_daily_cap", 50),
            profile = prefs.getString("ai_profile", AiProfile.PRIVATE.name)!!,
            allowCloudFallback = prefs.getBoolean("ai_allow_cloud_fallback", false),
            allowLocalHttp = prefs.getBoolean("ai_allow_local_http", false),
            appListMode = prefs.getString("ai_app_list_mode", AiAppListMode.DENYLIST.name)!!,
            allowedPackages = prefs.getString("ai_allowed_packages", "")!!,
            confirmTransmission = prefs.getBoolean("ai_confirm_transmission", true),
        )
        return json.encodeToString(value)
    }

    fun parse(text: String): PortableAiConfig {
        require(text.length <= 1_000_000) { "AI configuration file is too large" }
        val value = json.decodeFromString<PortableAiConfig>(text)
        require(value.version in 1..4) { "Unsupported AI configuration version" }
        require(value.provider in providerNames) { "Unknown provider" }
        require(value.models.keys.all { it in providerNames } && value.baseUrls.keys.all { it in providerNames }) { "Unknown provider settings" }
        require(value.models.all { (provider, model) -> model.length <= 200 && (model.isNotBlank() || provider in setOf(AiProvider.OLLAMA.name, AiProvider.OPENAI_COMPATIBLE.name)) }) { "Invalid model" }
        require(value.baseUrls.all { (provider, url) ->
            url.length <= 2048 && when (provider) {
                AiProvider.LOCAL.name -> url == AiProvider.LOCAL.defaultBaseUrl
                AiProvider.OLLAMA.name -> url.startsWith("https://") || url.startsWith("http://")
                else -> url.startsWith("https://")
            }
        }) { "Invalid provider URL" }
        require(value.profile in AiProfile.entries.map { it.name }) { "Unknown provider profile" }
        require(value.deniedPackages.length <= 20_000) { "App denylist is too large" }
        require(value.allowedPackages.length <= 20_000) { "App allowlist is too large" }
        require(value.appListMode in AiAppListMode.entries.map { it.name }) { "Unknown app-list mode" }
        require(value.triggerCleanup in TriggerCleanupMode.entries.map { it.name }) { "Unknown trigger cleanup mode" }
        require(value.maxInputChars in 100..20_000) { "Invalid input limit" }
        require(value.maxOutputTokens in 16..4096) { "Invalid output limit" }
        require(value.requestTimeoutSeconds in 5..120) { "Invalid request timeout" }
        require(value.dailyCap in 0..1000) { "Invalid daily cap" }
        require(value.commands.size <= 100 && value.searches.size <= 100 && value.appLaunches.size <= 100) { "Too many commands" }
        value.commands.forEachIndexed { index, item ->
            require(AiCommandValidator.error(item, value.commands.filterIndexed { other, _ -> other != index }) == null) { "Invalid AI command" }
        }
        value.searches.forEachIndexed { index, item ->
            require(AiToolValidator.searchError(item, value.searches.filterIndexed { other, _ -> other != index }) == null) { "Invalid search command" }
        }
        value.appLaunches.forEachIndexed { index, item ->
            require(AiToolValidator.appError(item, value.appLaunches.filterIndexed { other, _ -> other != index }) == null) { "Invalid app command" }
        }
        return value
    }

    fun import(context: Context, text: String): PortableAiConfig = apply(context, parse(text))

    /**
     * All imported values live in the same SharedPreferences file. A single synchronous commit
     * makes the import atomic: either the complete validated configuration is visible, or none is.
     * API keys and the local usage counter are deliberately not part of this transaction.
     */
    fun apply(context: Context, value: PortableAiConfig): PortableAiConfig {
        validate(value)
        val editor = context.prefs().edit()
            .putString("ai_provider", value.provider)
            .putBoolean("ai_remote_enabled", value.enabled)
            .putBoolean("ai_remote_consent", value.consent)
            .putString("ai_denied_packages", value.deniedPackages)
            .putString("ai_trigger_cleanup", value.triggerCleanup)
            .putInt("ai_max_input_chars", value.maxInputChars)
            .putInt("ai_max_output_tokens", value.maxOutputTokens)
            .putInt("ai_request_timeout_seconds", value.requestTimeoutSeconds)
            .putInt("ai_daily_cap", value.dailyCap)
            .putString("ai_profile", value.profile)
            .putBoolean("ai_allow_cloud_fallback", value.allowCloudFallback)
            .putBoolean("ai_allow_local_http", value.allowLocalHttp)
            .putString("ai_app_list_mode", value.appListMode)
            .putString("ai_allowed_packages", value.allowedPackages)
            .putBoolean("ai_confirm_transmission", value.confirmTransmission)
            .putString("ai_prompt_commands_v1", json.encodeToString(value.commands))
            .putString("ai_search_commands_v1", json.encodeToString(value.searches))
            .putString("ai_app_commands_v1", json.encodeToString(value.appLaunches))
        value.models.forEach { (provider, model) -> editor.putString("ai_model_$provider", model) }
        value.baseUrls.forEach { (provider, url) -> editor.putString("ai_url_$provider", url) }
        check(editor.commit()) { "Could not atomically save imported configuration" }
        return value
    }

    private fun validate(value: PortableAiConfig) {
        // Round-trip through the public parser so programmatic callers get the same validation.
        parse(json.encodeToString(value))
    }

    data class CollectionDiff(val added: Int, val removed: Int, val changed: Int) {
        val hasChanges get() = added != 0 || removed != 0 || changed != 0
    }

    data class Diff(
        val providerChanged: Boolean,
        val modelProvidersChanged: List<String>,
        val baseUrlProvidersChanged: List<String>,
        val settingsChanged: List<String>,
        val commands: CollectionDiff,
        val searches: CollectionDiff,
        val apps: CollectionDiff,
    ) {
        val hasChanges get() = providerChanged || modelProvidersChanged.isNotEmpty() || baseUrlProvidersChanged.isNotEmpty() ||
            settingsChanged.isNotEmpty() || commands.hasChanges || searches.hasChanges || apps.hasChanges
    }

    fun diff(current: PortableAiConfig, incoming: PortableAiConfig) = Diff(
        providerChanged = current.provider != incoming.provider,
        modelProvidersChanged = providerNames.filter { current.models[it] != incoming.models[it] }.sorted(),
        baseUrlProvidersChanged = providerNames.filter { current.baseUrls[it] != incoming.baseUrls[it] }.sorted(),
        settingsChanged = buildList {
            if (current.enabled != incoming.enabled) add("enabled")
            if (current.consent != incoming.consent) add("consent")
            if (current.deniedPackages != incoming.deniedPackages) add("blocked apps")
            if (current.triggerCleanup != incoming.triggerCleanup) add("trigger cleanup")
            if (current.maxInputChars != incoming.maxInputChars) add("input limit")
            if (current.maxOutputTokens != incoming.maxOutputTokens) add("output limit")
            if (current.requestTimeoutSeconds != incoming.requestTimeoutSeconds) add("timeout")
            if (current.dailyCap != incoming.dailyCap) add("daily cap")
            if (current.profile != incoming.profile) add("provider profile")
            if (current.allowCloudFallback != incoming.allowCloudFallback) add("cloud fallback")
            if (current.allowLocalHttp != incoming.allowLocalHttp) add("local HTTP")
            if (current.appListMode != incoming.appListMode) add("app-list mode")
            if (current.allowedPackages != incoming.allowedPackages) add("allowed apps")
            if (current.confirmTransmission != incoming.confirmTransmission) add("transmission confirmation")
        },
        commands = collectionDiff(current.commands, incoming.commands) { it.trigger },
        searches = collectionDiff(current.searches, incoming.searches) { it.trigger },
        apps = collectionDiff(current.appLaunches, incoming.appLaunches) { it.trigger },
    )

    private fun <T> collectionDiff(current: List<T>, incoming: List<T>, key: (T) -> String): CollectionDiff {
        val old = current.associateBy(key)
        val new = incoming.associateBy(key)
        return CollectionDiff(
            added = new.keys.count { it !in old },
            removed = old.keys.count { it !in new },
            changed = new.keys.count { it in old && new[it] != old[it] },
        )
    }
}
