// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

enum class AiProvider(val defaultModel: String, val defaultBaseUrl: String) {
    OPENAI("gpt-4.1-mini", "https://api.openai.com/v1"),
    DEEPSEEK("deepseek-chat", "https://api.deepseek.com"),
    GEMINI("gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta")
}

data class AiConfig(
    val provider: AiProvider,
    val model: String,
    val baseUrl: String,
    val apiKey: String,
    val maxOutputTokens: Int = 512,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 45_000,
)

data class PromptCommand(val name: String, val trigger: String, val instruction: String)

object DefaultPromptCommands {
    val all = listOf(
        PromptCommand("Correct grammar", "@@", "Correct grammar and spelling and preserve the original language. Return only the corrected text."),
        PromptCommand("Improve writing", "@improve", "Improve clarity and style. Preserve meaning and return only the rewritten text."),
        PromptCommand("Translate", "@translate", "Translate to English unless the text is already English; then translate to the user's likely language. Return only the translation."),
        PromptCommand("Summarize", "@summarize", "Summarize concisely. Return only the summary."),
        PromptCommand("Explain", "@explain", "Explain clearly and concisely."),
        PromptCommand("Formal", "@formal", "Rewrite in a professional, formal tone. Return only the rewritten text."),
        PromptCommand("Casual", "@casual", "Rewrite in a friendly, casual tone. Return only the rewritten text."),
    )
}
