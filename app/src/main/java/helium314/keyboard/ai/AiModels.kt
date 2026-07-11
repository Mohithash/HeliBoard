// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

enum class AiProvider(
    val defaultModel: String,
    val defaultBaseUrl: String,
    val requiresApiKey: Boolean = true,
    val isCloud: Boolean = true,
) {
    LOCAL("builtin-safe-text-tools", "local://heliboard", requiresApiKey = false, isCloud = false),
    OPENAI("gpt-4.1-mini", "https://api.openai.com/v1"),
    DEEPSEEK("deepseek-chat", "https://api.deepseek.com"),
    GEMINI("gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta"),
    OPENAI_COMPATIBLE("", "https://example.invalid/v1"),
    OLLAMA("", "http://127.0.0.1:11434", requiresApiKey = false, isCloud = false),
}

data class AiConfig(
    val provider: AiProvider,
    val model: String,
    val baseUrl: String,
    val apiKey: String,
    val maxOutputTokens: Int = 512,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 45_000,
    /** Required before clear-text loopback/LAN Ollama traffic is allowed. */
    val allowLocalHttp: Boolean = false,
)

enum class AiActionKind {
    GRAMMAR, IMPROVE, TRANSLATE, SUMMARIZE, EXPLAIN, FORMAL, CASUAL,
    REPLY_SUGGESTIONS, BULLETS, CHECKLIST, EXTRACT_ENTITIES, EXTRACT_TASKS,
    EMOJI_REPLY, PROFESSIONAL_REPLY, TRANSLITERATE, EXPLAIN_WORD,
}

data class PromptCommand(
    val name: String,
    val trigger: String,
    val instruction: String,
    val kind: AiActionKind = AiActionKind.IMPROVE,
)

object DefaultPromptCommands {
    val all = listOf(
        PromptCommand("Correct grammar", "@@", "Correct grammar and spelling and preserve the original language. Return only the corrected text.", AiActionKind.GRAMMAR),
        PromptCommand("Improve writing", "@improve", "Improve clarity and style. Preserve meaning and return only the rewritten text.", AiActionKind.IMPROVE),
        PromptCommand("Translate", "@translate", "Translate to English unless the text is already English; then translate to the user's likely language. Return only the translation.", AiActionKind.TRANSLATE),
        PromptCommand("Summarize", "@summarize", "Summarize concisely. Return only the summary.", AiActionKind.SUMMARIZE),
        PromptCommand("Explain", "@explain", "Explain clearly and concisely.", AiActionKind.EXPLAIN),
        PromptCommand("Formal", "@formal", "Rewrite in a professional, formal tone. Return only the rewritten text.", AiActionKind.FORMAL),
        PromptCommand("Casual", "@casual", "Rewrite in a friendly, casual tone. Return only the rewritten text.", AiActionKind.CASUAL),
        PromptCommand("Reply suggestions", "@reply", "Suggest three short replies, one per line. Return only the replies.", AiActionKind.REPLY_SUGGESTIONS),
        PromptCommand("Bullet points", "@bullets", "Convert to concise bullet points.", AiActionKind.BULLETS),
        PromptCommand("Checklist", "@checklist", "Convert to a practical checklist.", AiActionKind.CHECKLIST),
        PromptCommand("Extract details", "@extract", "Extract dates, addresses, emails and tasks. Do not invent details.", AiActionKind.EXTRACT_ENTITIES),
        PromptCommand("Emoji reply", "@emoji", "Write a short appropriate reply using emoji.", AiActionKind.EMOJI_REPLY),
        PromptCommand("Professional reply", "@proreply", "Write a concise professional reply.", AiActionKind.PROFESSIONAL_REPLY),
        PromptCommand("Transliterate", "@latin", "Transliterate the text to Latin script. Return only the result.", AiActionKind.TRANSLITERATE),
        PromptCommand("Explain word", "@word", "Explain the selected word simply and concisely.", AiActionKind.EXPLAIN_WORD),
    )
}
