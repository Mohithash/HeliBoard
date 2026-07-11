// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class StoredPromptCommand(
    val name: String, val trigger: String, val prompt: String, val enabled: Boolean = true,
) {
    fun command() = PromptCommand(name, trigger, prompt)
}

object AiCommandValidator {
    fun error(command: StoredPromptCommand, others: List<StoredPromptCommand>): String? = when {
        command.name.isBlank() -> "Name is required"
        command.trigger.isBlank() -> "Trigger is required"
        command.trigger.any(Char::isWhitespace) -> "Trigger cannot contain spaces"
        command.trigger.length > 24 -> "Trigger is too long"
        command.prompt.isBlank() -> "Prompt is required"
        others.any { it !== command && it.trigger == command.trigger } -> "Trigger must be unique"
        else -> null
    }
}

class AiCommandStore(context: Context) {
    private val prefs = context.prefs()
    private val json = Json { ignoreUnknownKeys = true }
    fun load(): List<StoredPromptCommand> = prefs.getString(KEY, null)?.let {
        runCatching { json.decodeFromString<List<StoredPromptCommand>>(it) }.getOrNull()
    } ?: DefaultPromptCommands.all.map { StoredPromptCommand(it.name, it.trigger, it.instruction) }
    fun save(commands: List<StoredPromptCommand>) {
        require(commands.all { AiCommandValidator.error(it, commands) == null })
        prefs.edit { putString(KEY, json.encodeToString(commands)) }
    }
    companion object { private const val KEY = "ai_prompt_commands_v1" }
}
