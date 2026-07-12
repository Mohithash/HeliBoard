// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

enum class ExpansionDelimiter { SPACE, TAB, ENTER, EXPLICIT }

data class ExpansionSettings(
    val enabled: Boolean = true,
    val delimiters: Set<ExpansionDelimiter> = setOf(ExpansionDelimiter.SPACE, ExpansionDelimiter.TAB, ExpansionDelimiter.ENTER),
    val explicitTrigger: String = "::",
)

data class ExpansionCandidate(
    val item: ClipboardItem,
    val deleteLength: Int,
    val trailingDelimiter: String,
)

data class ResolvedTemplate(val text: String, val cursor: Int)

object TextExpansionMatcher {
    fun find(
        beforeCursor: String,
        settings: ExpansionSettings,
        lookup: (String, Boolean) -> ClipboardItem?,
    ): ExpansionCandidate? {
        if (!settings.enabled || beforeCursor.isEmpty()) return null
        val (body, trailing) = delimiter(beforeCursor, settings) ?: return null
        val shortcut = body.takeLastWhile { !it.isWhitespace() }.takeLast(64)
        if (shortcut.isEmpty()) return null
        val item = lookup(shortcut, true) ?: lookup(shortcut, false) ?: return null
        if (item.kind != ClipboardItemKind.SNIPPET || item.state != ClipboardItemState.ACTIVE) return null
        if (item.shortcutCaseSensitive && item.shortcut != shortcut) return null
        val start = body.length - shortcut.length
        if (item.shortcutWordBoundary && start > 0 && body[start - 1].let { it.isLetterOrDigit() || it == '_' }) return null
        return ExpansionCandidate(item, shortcut.length + (beforeCursor.length - body.length), trailing)
    }

    private fun delimiter(before: String, settings: ExpansionSettings): Pair<String, String>? {
        if (ExpansionDelimiter.EXPLICIT in settings.delimiters && settings.explicitTrigger.isNotEmpty() &&
            before.endsWith(settings.explicitTrigger)) {
            return before.dropLast(settings.explicitTrigger.length) to ""
        }
        return when (before.last()) {
            ' ' -> if (ExpansionDelimiter.SPACE in settings.delimiters) before.dropLast(1) to " " else null
            '\t' -> if (ExpansionDelimiter.TAB in settings.delimiters) before.dropLast(1) to "\t" else null
            '\n' -> if (ExpansionDelimiter.ENTER in settings.delimiters) before.dropLast(1) to "\n" else null
            else -> null
        }
    }
}

class TemplateResolver(
    private val snippetLookup: (String) -> ClipboardItem?,
    private val date: () -> LocalDate = LocalDate::now,
    private val time: () -> LocalTime = LocalTime::now,
) {
    fun resolve(template: String, context: TemplateResolutionContext = TemplateResolutionContext()): ResolvedTemplate =
        resolve(template, emptySet(), 0, context)

    private fun resolve(template: String, visited: Set<String>, depth: Int, context: TemplateResolutionContext): ResolvedTemplate {
        require(depth <= MAX_REFERENCE_DEPTH) { "Snippet reference depth exceeded" }
        val output = StringBuilder()
        var cursor: Int? = null
        var position = 0
        TOKEN.findAll(template).forEach { match ->
            output.append(template, position, match.range.first)
            when (val token = match.groupValues[1]) {
                "cursor" -> if (cursor == null) cursor = output.length
                "date" -> output.append(date().format(DateTimeFormatter.ISO_LOCAL_DATE))
                "time" -> output.append(time().format(DateTimeFormatter.ofPattern("HH:mm")))
                else -> when {
                    token.startsWith("date:") -> output.append(resolveDateOffset(token.removePrefix("date:")))
                    token.startsWith("snippet:") -> {
                        val key = token.removePrefix("snippet:").trim()
                        require(key.isNotEmpty() && key !in visited) { "Snippet reference cycle" }
                        val item = snippetLookup(key) ?: error("Unknown snippet reference: $key")
                        val nestedTemplate = chooseTemplate(item)
                        val nested = resolve(nestedTemplate, visited + key, depth + 1, context)
                        val base = output.length
                        output.append(nested.text)
                        if (cursor == null && nested.cursor < nested.text.length) cursor = base + nested.cursor
                    }
                    else -> output.append(RichTemplateVariables.resolve(token, context, date(), time()) ?: match.value)
                }
            }
            position = match.range.last + 1
        }
        output.append(template, position, template.length)
        return ResolvedTemplate(output.toString(), cursor ?: output.length)
    }

    private fun resolveDateOffset(value: String): String {
        val match = OFFSET.matchEntire(value.trim()) ?: error("Invalid date offset")
        val amount = match.groupValues[1].toLong()
        val adjusted = when (match.groupValues[2].lowercase()) {
            "d" -> date().plusDays(amount)
            "w" -> date().plusWeeks(amount)
            "m" -> date().plusMonths(amount)
            "y" -> date().plusYears(amount)
            else -> error("Invalid date offset")
        }
        return adjusted.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    companion object {
        private val TOKEN = Regex("\\$\\{([^{}]+)}")
        private val OFFSET = Regex("([+-]?\\d+)([dwmy])", RegexOption.IGNORE_CASE)
        const val MAX_REFERENCE_DEPTH = 8

        fun chooseTemplate(item: ClipboardItem, random: Random = Random.Default): String {
            val templates = item.templates.ifEmpty { listOf(item.text) }
            return when (item.templateMode) {
                TemplateSelectionMode.ASK, TemplateSelectionMode.FIRST -> templates.first()
                TemplateSelectionMode.RANDOM -> templates[random.nextInt(templates.size)]
                TemplateSelectionMode.SEQUENTIAL -> templates[(item.useCount % templates.size).toInt()]
            }
        }
    }
}

data class ExpansionGateContext(
    val enabled: Boolean,
    val password: Boolean,
    val incognito: Boolean,
    val noLearning: Boolean,
    val packageName: String?,
    val blockedPackages: Set<String>,
)

object ExpansionPrivacyGate {
    fun allowed(context: ExpansionGateContext) = context.enabled && !context.password && !context.incognito &&
        !context.noLearning && context.packageName != null && context.packageName !in context.blockedPackages
}
