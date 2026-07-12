// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.pow

data class FormValidationResult(val values: Map<String, String>, val errors: Map<String, String>) {
    val valid get() = errors.isEmpty()
}

object SnippetFormValidator {
    private val idPattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,39}")

    fun validateSchema(fields: List<SnippetFormField>): List<String> = buildList {
        if (fields.size > 40) add("A form can contain at most 40 fields")
        val ids = mutableSetOf<String>()
        fields.forEachIndexed { index, field ->
            if (!idPattern.matches(field.id)) add("Field ${index + 1} has an invalid ID")
            if (!ids.add(field.id.lowercase(Locale.ROOT))) add("Field IDs must be unique")
            if (field.label.isBlank() || field.label.length > 100) add("Field ${index + 1} needs a short label")
            if (field.type == SnippetFieldType.CHOICE && (field.choices.isEmpty() || field.choices.size > 50)) {
                add("Choice fields need 1 to 50 options")
            }
            if (field.choices.any { it.isBlank() || it.length > 200 }) add("Choice values must be 1 to 200 characters")
            if (field.minNumber != null && field.maxNumber != null && field.minNumber > field.maxNumber) {
                add("Minimum cannot be greater than maximum")
            }
            field.defaultValue?.let { default ->
                if (validateValue(field, default) != null) add("Default for ${field.label} is invalid")
            }
        }
    }

    fun fill(fields: List<SnippetFormField>, answers: Map<String, String>): FormValidationResult {
        val errors = linkedMapOf<String, String>()
        val values = linkedMapOf<String, String>()
        fields.forEach { field ->
            val value = answers[field.id] ?: field.defaultValue.orEmpty()
            validateValue(field, value)?.let { errors[field.id] = it }
            values[field.id] = value
        }
        return FormValidationResult(values, errors)
    }

    private fun validateValue(field: SnippetFormField, raw: String): String? {
        val value = raw.trim()
        if (field.required && value.isEmpty()) return "Required"
        if (value.length > 10_000) return "Too long"
        if (value.isEmpty()) return null
        return when (field.type) {
            SnippetFieldType.NUMBER -> {
                val number = value.toDoubleOrNull() ?: return "Enter a number"
                when {
                    field.minNumber != null && number < field.minNumber -> "Must be at least ${field.minNumber}"
                    field.maxNumber != null && number > field.maxNumber -> "Must be at most ${field.maxNumber}"
                    else -> null
                }
            }
            SnippetFieldType.DATE -> runCatching { LocalDate.parse(value) }.exceptionOrNull()?.let { "Use YYYY-MM-DD" }
            SnippetFieldType.CHOICE -> if (value !in field.choices) "Choose one of the listed values" else null
            SnippetFieldType.CHECKBOX -> if (value.lowercase() !in setOf("true", "false")) "Use true or false" else null
            else -> null
        }
    }
}

class SafeCalculator(
    private val locale: Locale = Locale.getDefault(),
    private val maxTokens: Int = 128,
    private val maxDepth: Int = 16,
) {
    fun evaluate(expression: String): String {
        require(expression.length <= 512) { "Expression is too long" }
        val parser = Parser(expression)
        val value = parser.parse()
        require(value.isFinite() && value.absoluteValue <= MAX_MAGNITUDE) { "Result is outside the supported range" }
        val decimal = BigDecimal(value, MathContext.DECIMAL64).stripTrailingZeros().toPlainString()
        val separator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        return if (separator == '.') decimal else decimal.replace('.', separator)
    }

    private inner class Parser(private val source: String) {
        private var index = 0
        private var tokens = 0
        private var depth = 0

        fun parse(): Double {
            val value = sum()
            whitespace()
            require(index == source.length) { "Unexpected character at ${index + 1}" }
            return value
        }

        private fun sum(): Double {
            var value = product()
            while (true) {
                whitespace()
                value = when {
                    take('+') -> value + product()
                    take('-') -> value - product()
                    else -> return value
                }
            }
        }

        private fun product(): Double {
            var value = power()
            while (true) {
                whitespace()
                value = when {
                    take('*') -> value * power()
                    take('/') -> {
                        val divisor = power(); require(divisor != 0.0) { "Division by zero" }; value / divisor
                    }
                    take('%') -> {
                        val divisor = power(); require(divisor != 0.0) { "Division by zero" }; value % divisor
                    }
                    else -> return value
                }
            }
        }

        private fun power(): Double {
            var value = unary()
            whitespace()
            if (take('^')) {
                val exponent = power()
                require(kotlin.math.abs(exponent) <= 100) { "Exponent is too large" }
                value = value.pow(exponent)
            }
            return value
        }

        private fun unary(): Double {
            whitespace()
            return when {
                take('+') -> unary()
                take('-') -> -unary()
                take('(') -> {
                    require(++depth <= maxDepth) { "Expression is nested too deeply" }
                    val result = sum(); whitespace(); require(take(')')) { "Missing closing parenthesis" }; depth--; result
                }
                else -> number()
            }
        }

        private fun number(): Double {
            require(++tokens <= maxTokens) { "Expression has too many values" }
            whitespace()
            val start = index
            val decimal = DecimalFormatSymbols.getInstance(locale).decimalSeparator
            while (index < source.length && (source[index].isDigit() || source[index] == '.' || source[index] == decimal)) index++
            require(index > start) { "Expected a number at ${index + 1}" }
            val normalized = source.substring(start, index).replace(decimal, '.')
            require(normalized.count { it == '.' } <= 1) { "Invalid number" }
            return normalized.toDoubleOrNull() ?: error("Invalid number")
        }

        private fun take(value: Char): Boolean = if (source.getOrNull(index) == value) { index++; true } else false
        private fun whitespace() { while (source.getOrNull(index)?.isWhitespace() == true) index++ }
    }

    companion object { private const val MAX_MAGNITUDE = 1e100 }
}

data class TemplateResolutionContext(
    val fields: Map<String, String> = emptyMap(),
    /** Set only after a foreground user action chose clipboard insertion. */
    val explicitClipboardText: String? = null,
    /** Set only from a per-use contact picker preview. No contact index is retained. */
    val explicitContactText: String? = null,
    val locale: Locale = Locale.getDefault(),
)

object RichTemplateVariables {
    fun resolve(
        token: String,
        context: TemplateResolutionContext,
        date: LocalDate = LocalDate.now(),
        time: LocalTime = LocalTime.now(),
    ): String? = when {
        token.startsWith("field:") -> context.fields[token.removePrefix("field:").trim()]
            ?: error("Missing form value: ${token.removePrefix("field:").trim()}")
        token.startsWith("calc:") -> SafeCalculator(context.locale).evaluate(token.removePrefix("calc:"))
        token == "clipboard" -> context.explicitClipboardText ?: error("Clipboard value requires an explicit action")
        token == "contact" -> context.explicitContactText ?: error("Contact value requires a per-use picker")
        token.startsWith("datefmt:") -> date.format(safeFormatter(token.removePrefix("datefmt:")))
        token.startsWith("timefmt:") -> time.format(safeFormatter(token.removePrefix("timefmt:")))
        token.startsWith("datetime:") -> LocalDateTime.of(date, time).format(safeFormatter(token.removePrefix("datetime:")))
        token.startsWith("daterange:") -> dateRange(token.removePrefix("daterange:"), date)
        else -> null
    }

    private fun dateRange(raw: String, date: LocalDate): String {
        val parts = raw.split("..", limit = 2)
        require(parts.size == 2) { "Date range must use start..end" }
        return "${offset(date, parts[0])} – ${offset(date, parts[1])}"
    }

    private fun offset(date: LocalDate, raw: String): LocalDate {
        val match = Regex("([+-]?\\d+)([dwmy])", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
            ?: error("Invalid date offset")
        val amount = match.groupValues[1].toLong()
        require(kotlin.math.abs(amount) <= 100_000) { "Date offset is too large" }
        return when (match.groupValues[2].lowercase()) {
            "d" -> date.plusDays(amount); "w" -> date.plusWeeks(amount)
            "m" -> date.plusMonths(amount); else -> date.plusYears(amount)
        }
    }

    private fun safeFormatter(pattern: String): DateTimeFormatter {
        require(pattern.length in 1..40 && pattern.all { it.isLetterOrDigit() || it in " -_/:.," }) { "Unsafe date format" }
        return DateTimeFormatter.ofPattern(pattern)
    }
}

/** Privacy seam for an Android contact picker. Implementations must return only the one previewed value. */
fun interface ContactValuePicker { fun pickOnce(): String? }

object ContactPrivacyBoundary {
    fun mayResolve(userInitiated: Boolean, permissionGranted: Boolean, previewAccepted: Boolean) =
        userInitiated && permissionGranted && previewAccepted
}
