// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class WebSearchCommand(val name: String, val trigger: String, val urlTemplate: String, val enabled: Boolean = true)
@Serializable data class AppLaunchCommand(val name: String, val trigger: String, val packageName: String, val enabled: Boolean = true)

object AiToolDefaults {
    val searches = listOf(
        WebSearchCommand("DuckDuckGo", "@ddg", "https://duckduckgo.com/?q={{query}}"),
        WebSearchCommand("Brave Search", "@brave", "https://search.brave.com/search?q={{query}}"),
        WebSearchCommand("Startpage", "@startpage", "https://www.startpage.com/sp/search?query={{query}}"),
        WebSearchCommand("Perplexity", "@perplexity", "https://www.perplexity.ai/search?q={{query}}", false),
    )
}

object AiToolValidator {
    fun searchError(item: WebSearchCommand, others: List<WebSearchCommand>) = when {
        item.name.isBlank() -> "Name is required"
        item.trigger.isBlank() || item.trigger.any(Char::isWhitespace) -> "A trigger without spaces is required"
        others.any { it.trigger == item.trigger } -> "Trigger must be unique"
        !item.urlTemplate.startsWith("https://") || !item.urlTemplate.contains("{{query}}") -> "Use an HTTPS URL containing {{query}}"
        else -> null
    }
    fun appError(item: AppLaunchCommand, others: List<AppLaunchCommand>) = when {
        item.name.isBlank() -> "Name is required"
        item.trigger.isBlank() || item.trigger.any(Char::isWhitespace) -> "A trigger without spaces is required"
        others.any { it.trigger == item.trigger } -> "Trigger must be unique"
        !item.packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) -> "Enter a valid package name"
        else -> null
    }
}

object AiExternalActions {
    fun searchUrl(command: WebSearchCommand, query: String) = command.urlTemplate.replace("{{query}}",
        java.net.URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20"))
    fun searchIntent(command: WebSearchCommand, query: String) = Intent(Intent.ACTION_VIEW,
        Uri.parse(searchUrl(command, query))).addCategory(Intent.CATEGORY_BROWSABLE)
    fun appIntent(context: Context, command: AppLaunchCommand): Intent? =
        context.packageManager.getLaunchIntentForPackage(command.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

class AiToolStore(context: Context) {
    private val prefs = context.prefs(); private val json = Json { ignoreUnknownKeys = true }
    fun searches() = prefs.getString("ai_search_commands_v1", null)?.let { runCatching { json.decodeFromString<List<WebSearchCommand>>(it) }.getOrNull() } ?: AiToolDefaults.searches
    fun apps() = prefs.getString("ai_app_commands_v1", null)?.let { runCatching { json.decodeFromString<List<AppLaunchCommand>>(it) }.getOrNull() } ?: emptyList()
    fun saveSearches(items: List<WebSearchCommand>) { items.forEach { require(AiToolValidator.searchError(it, items.filter { o -> o !== it }) == null) }; prefs.edit { putString("ai_search_commands_v1", json.encodeToString(items)) } }
    fun saveApps(items: List<AppLaunchCommand>) { items.forEach { require(AiToolValidator.appError(it, items.filter { o -> o !== it }) == null) }; prefs.edit { putString("ai_app_commands_v1", json.encodeToString(items)) } }
}
