// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class LocalCapability { LANGUAGE_IDENTIFICATION, TRANSLITERATION, BULLETS, CHECKLIST, ENTITY_EXTRACTION, EXTRACTIVE_SUMMARY }

data class LocalCapabilityReport(
    val available: Set<LocalCapability>,
    val unavailableGenerativeActions: Set<AiActionKind>,
    val detail: String,
)

/**
 * Small, deterministic offline text tools. This is deliberately not branded as a local LLM:
 * no neural model or inference runtime is shipped in HeliBoard.
 */
class LocalAiEngine {
    fun capabilities() = LocalCapabilityReport(
        LocalCapability.entries.toSet(),
        setOf(AiActionKind.GRAMMAR, AiActionKind.IMPROVE, AiActionKind.TRANSLATE, AiActionKind.EXPLAIN,
            AiActionKind.FORMAL, AiActionKind.CASUAL, AiActionKind.REPLY_SUGGESTIONS, AiActionKind.EMOJI_REPLY,
            AiActionKind.PROFESSIONAL_REPLY, AiActionKind.EXPLAIN_WORD),
        "Deterministic offline tools are ready. Generative grammar, rewrite and translation require an installed compatible model runtime.",
    )

    fun complete(action: AiActionKind, text: String): Result<String> = runCatching {
        require(text.isNotBlank()) { "Input is empty" }
        when (action) {
            AiActionKind.TRANSLITERATE -> transliterateToLatin(text)
            AiActionKind.BULLETS -> listify(text, "• ")
            AiActionKind.CHECKLIST -> listify(text, "☐ ")
            AiActionKind.EXTRACT_ENTITIES, AiActionKind.EXTRACT_TASKS -> extractEntities(text)
            AiActionKind.SUMMARIZE -> extractiveSummary(text)
            else -> error("${action.name.lowercase().replace('_', ' ')} needs a local model runtime; none is installed")
        }.ifBlank { error("No local result could be produced") }
    }

    fun identifyLanguage(text: String): String {
        val letters = text.filter(Char::isLetter)
        if (letters.isEmpty()) return "und"
        val scripts = letters.groupingBy { Character.UnicodeScript.of(it.code) }.eachCount()
        return when (scripts.maxByOrNull { it.value }?.key) {
            Character.UnicodeScript.CYRILLIC -> "ru"
            Character.UnicodeScript.GREEK -> "el"
            Character.UnicodeScript.ARABIC -> "ar"
            Character.UnicodeScript.HEBREW -> "he"
            Character.UnicodeScript.DEVANAGARI -> "hi"
            Character.UnicodeScript.BENGALI -> "bn"
            Character.UnicodeScript.HANGUL -> "ko"
            Character.UnicodeScript.HAN -> "zh"
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "ja"
            Character.UnicodeScript.LATIN -> "latn-und"
            else -> "und"
        }
    }

    fun transliterateToLatin(text: String): String {
        val mapped = buildString(text.length) {
            text.forEach { append(TRANSLITERATION[it] ?: it) }
        }
        return Normalizer.normalize(mapped, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
    }

    private fun listify(text: String, prefix: String): String = text
        .split(Regex("(?:[.!?]+\\s+)|(?:\\r?\\n)+|(?:;\\s*)"))
        .map(String::trim).filter(String::isNotBlank).joinToString("\n") { "$prefix$it" }

    private fun extractiveSummary(text: String): String {
        val sentences = text.trim().split(Regex("(?<=[.!?])\\s+"))
        if (sentences.size <= 2) return text.trim()
        val target = minOf(3, maxOf(1, sentences.size / 3))
        return sentences.take(target).joinToString(" ")
    }

    private fun extractEntities(text: String): String {
        val values = linkedMapOf(
            "Emails" to Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE).findAll(text).map { it.value }.toList(),
            "URLs" to Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(text).map { it.value.trimEnd('.', ',') }.toList(),
            "Dates" to Regex("\\b(?:\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}|\\d{4}-\\d{2}-\\d{2})\\b").findAll(text).map { it.value }.toList(),
            "Phones" to Regex("(?<!\\w)\\+?[0-9][0-9 ()-]{6,}[0-9]").findAll(text).map { it.value.trim() }.toList(),
        )
        return values.filterValues { it.isNotEmpty() }.entries.joinToString("\n") { (label, items) -> "$label: ${items.distinct().joinToString()}" }
    }

    companion object {
        private val TRANSLITERATION = mapOf(
            'А' to "A", 'Б' to "B", 'В' to "V", 'Г' to "G", 'Д' to "D", 'Е' to "E", 'Ё' to "Yo", 'Ж' to "Zh", 'З' to "Z", 'И' to "I", 'Й' to "Y", 'К' to "K", 'Л' to "L", 'М' to "M", 'Н' to "N", 'О' to "O", 'П' to "P", 'Р' to "R", 'С' to "S", 'Т' to "T", 'У' to "U", 'Ф' to "F", 'Х' to "Kh", 'Ц' to "Ts", 'Ч' to "Ch", 'Ш' to "Sh", 'Щ' to "Shch", 'Ы' to "Y", 'Э' to "E", 'Ю' to "Yu", 'Я' to "Ya",
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo", 'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch", 'ы' to "y", 'э' to "e", 'ю' to "yu", 'я' to "ya",
            'Α' to "A", 'Β' to "V", 'Γ' to "G", 'Δ' to "D", 'Ε' to "E", 'Ζ' to "Z", 'Η' to "I", 'Θ' to "Th", 'Ι' to "I", 'Κ' to "K", 'Λ' to "L", 'Μ' to "M", 'Ν' to "N", 'Ξ' to "X", 'Ο' to "O", 'Π' to "P", 'Ρ' to "R", 'Σ' to "S", 'Τ' to "T", 'Υ' to "Y", 'Φ' to "F", 'Χ' to "Ch", 'Ψ' to "Ps", 'Ω' to "O",
            'α' to "a", 'β' to "v", 'γ' to "g", 'δ' to "d", 'ε' to "e", 'ζ' to "z", 'η' to "i", 'θ' to "th", 'ι' to "i", 'κ' to "k", 'λ' to "l", 'μ' to "m", 'ν' to "n", 'ξ' to "x", 'ο' to "o", 'π' to "p", 'ρ' to "r", 'σ' to "s", 'ς' to "s", 'τ' to "t", 'υ' to "y", 'φ' to "f", 'χ' to "ch", 'ψ' to "ps", 'ω' to "o",
        )
    }
}

object AiReplyParser {
    fun chips(response: String, max: Int = 4): List<String> = response.lineSequence()
        .map { it.trim().removePrefix("-").removePrefix("•").replace(Regex("^\\d+[.)]\\s*"), "").trim() }
        .filter(String::isNotBlank).distinct().take(max.coerceIn(1, 8)).toList()

    /** Parses numbered, bulleted, JSON-array and newline reply formats without accepting nested objects. */
    fun parse(value: String, max: Int = 5): List<String> {
        val jsonItems = runCatching {
            val element = Json.parseToJsonElement(value)
            if (element is JsonArray) element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } else emptyList()
        }.getOrDefault(emptyList())
        val source = if (jsonItems.isNotEmpty()) jsonItems.asSequence() else value.lineSequence()
        return source.map { line ->
            line.trim().replace(Regex("^(?:[-*â€¢]|\\d+[.)])\\s*"), "").trim().trim('"')
        }.filter(String::isNotBlank).distinct().take(max.coerceIn(1, 8)).toList()
    }
}

enum class AiFollowUp(val instruction: String) {
    SHORTER("Make the result shorter. Return only the revised text."),
    LONGER("Expand the result with useful detail. Return only the revised text."),
    REGENERATE("Generate a different result while preserving the request."),
}
