// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

data class AiCommandMatch(val command: PromptCommand, val sourceText: String, val deleteLength: Int)

object AiCommandParser {
    fun find(textBeforeCursor: String, commands: List<PromptCommand> = DefaultPromptCommands.all): AiCommandMatch? {
        val command = commands.filter { it.trigger.isNotBlank() }
            .sortedByDescending { it.trigger.length }.firstOrNull { textBeforeCursor.endsWith(it.trigger) } ?: return null
        val withoutTrigger = textBeforeCursor.dropLast(command.trigger.length).trimEnd()
        if (withoutTrigger.isBlank()) return null
        val boundary = maxOf(withoutTrigger.lastIndexOf('\n'), withoutTrigger.lastIndexOf(". "),
            withoutTrigger.lastIndexOf("! "), withoutTrigger.lastIndexOf("? "))
        val start = if (boundary < 0) 0 else boundary + if (withoutTrigger[boundary] == '\n') 1 else 2
        val source = withoutTrigger.substring(start).trimStart()
        if (source.isBlank()) return null
        return AiCommandMatch(command, source, textBeforeCursor.length - start)
    }
}
