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
    val kind: AiActionKind = AiActionKind.IMPROVE,
) {
    fun command() = PromptCommand(name, trigger, prompt, kind)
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

object AiCommandCrud {
    fun add(items: List<StoredPromptCommand>, item: StoredPromptCommand): List<StoredPromptCommand> =
        (items + item).also { require(AiCommandValidator.error(item, items) == null) }
    fun update(items: List<StoredPromptCommand>, index: Int, item: StoredPromptCommand): List<StoredPromptCommand> =
        items.toMutableList().also { it[index] = item }.also { require(AiCommandValidator.error(item, it.filterIndexed { i, _ -> i != index }) == null) }
    fun delete(items: List<StoredPromptCommand>, index: Int) = items.toMutableList().also { it.removeAt(index) }.toList()
    fun defaults() = DefaultPromptCommands.all.map { StoredPromptCommand(it.name, it.trigger, it.instruction, kind = it.kind) }
}

class AiCommandStore(context: Context) {
    private val prefs = context.prefs()
    private val json = Json { ignoreUnknownKeys = true }
    fun load(): List<StoredPromptCommand> = prefs.getString(KEY, null)?.let {
        runCatching { json.decodeFromString<List<StoredPromptCommand>>(it) }.getOrNull()
    } ?: AiCommandCrud.defaults()
    fun save(commands: List<StoredPromptCommand>) {
        require(commands.all { AiCommandValidator.error(it, commands) == null })
        prefs.edit { putString(KEY, json.encodeToString(commands)) }
    }
    companion object { private const val KEY = "ai_prompt_commands_v1" }
}
