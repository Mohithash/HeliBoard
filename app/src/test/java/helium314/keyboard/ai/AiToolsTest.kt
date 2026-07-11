package helium314.keyboard.ai

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.*

class AiToolsTest {
    @Test fun searchRequiresHttpsAndPlaceholder() {
        assertNull(AiToolValidator.searchError(WebSearchCommand("Search", "@s", "https://example.com?q={{query}}"), emptyList()))
        assertNotNull(AiToolValidator.searchError(WebSearchCommand("Search", "@s", "http://example.com?q={{query}}"), emptyList()))
        assertNotNull(AiToolValidator.searchError(WebSearchCommand("Search", "@s", "https://example.com"), emptyList()))
    }
    @Test fun searchIntentEncodesQuery() {
        val url = AiExternalActions.searchUrl(WebSearchCommand("S", "@s", "https://example.com?q={{query}}"), "a & b")
        assertEquals("https://example.com?q=a%20%26%20b", url)
    }
    @Test fun appPackageIsValidated() {
        assertNull(AiToolValidator.appError(AppLaunchCommand("Mail", "@mail", "com.example.mail"), emptyList()))
        assertNotNull(AiToolValidator.appError(AppLaunchCommand("Mail", "@mail", "not a package"), emptyList()))
    }
    @Test fun portableSchemaCannotContainApiKeysOrTypedText() {
        val config = PortableAiConfig(provider = "OPENAI", models = emptyMap(), baseUrls = emptyMap(), enabled = false,
            consent = false, deniedPackages = "", commands = emptyList(), searches = emptyList(), appLaunches = emptyList())
        val encoded = Json.encodeToString(config)
        assertFalse(encoded.contains("apiKey", true)); assertFalse(encoded.contains("typedText", true)); assertFalse(encoded.contains("history", true))
    }
    @Test fun portableConfigRoundTripPreservesSafeSettings() {
        val original = PortableAiConfig(
            provider = "GEMINI",
            models = mapOf("GEMINI" to "gemini-test"),
            baseUrls = mapOf("GEMINI" to "https://example.test/v1"),
            enabled = true,
            consent = true,
            deniedPackages = "com.example.private",
            commands = listOf(StoredPromptCommand("Grammar", "@@", "Fix {{text}}")),
            searches = emptyList(),
            appLaunches = emptyList(),
            triggerCleanup = TriggerCleanupMode.REMOVE_TRIGGER.name,
            maxInputChars = 2000,
            maxOutputTokens = 256,
            requestTimeoutSeconds = 30,
            dailyCap = 10,
        )

        assertEquals(original, AiConfigTransfer.parse(Json.encodeToString(original)))
    }
}
