package helium314.keyboard.ai

import helium314.keyboard.ai.local.LocalCompletionEngine
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiClientLocalRuntimeTest {
    @Test
    fun localProviderDelegatesToLocalEngineWithoutNetworkOrRemoteConsent() {
        val engine = FakeLocalEngine()
        val client = AiClient(openConnection = { error("Local generation must not open HTTP") }, localEngine = engine)
        val tokens = mutableListOf<String>()

        val result = client.complete(
            config = AiConfig(
                provider = AiProvider.LOCAL,
                model = "active-local",
                baseUrl = "local://heliboard",
                apiKey = "",
                maxOutputTokens = 1024,
            ),
            instruction = "ignored for local",
            text = "hello",
            action = AiActionKind.IMPROVE,
            onToken = { tokens += it },
        )

        assertEquals("rewritten hello", result.getOrThrow())
        assertEquals(listOf("rewritten ", "hello"), tokens)
        assertEquals(AiActionKind.IMPROVE, engine.action)
        assertEquals(1024, engine.maxTokens)

        client.cancel()
        assertTrue(engine.cancelled)
    }

    @Test
    fun noModelFallbackKeepsDeterministicLocalToolsAvailable() {
        val client = AiClient(openConnection = { error("Local fallback must not open HTTP") })
        val result = client.complete(
            config = AiConfig(provider = AiProvider.LOCAL, model = "builtin-safe-text-tools", baseUrl = "local://heliboard", apiKey = ""),
            instruction = "ignored for local",
            text = "One. Two.",
            action = AiActionKind.BULLETS,
        )

        assertTrue(result.isSuccess)
        assertContains(result.getOrThrow(), "One")
        assertContains(result.getOrThrow(), "Two")
    }

    private class FakeLocalEngine : LocalCompletionEngine {
        lateinit var action: AiActionKind
        var maxTokens: Int = -1
        var cancelled = false

        override fun complete(action: AiActionKind, text: String, maxTokens: Int, onToken: (String) -> Unit): Result<String> {
            this.action = action
            this.maxTokens = maxTokens
            onToken("rewritten ")
            onToken(text)
            return Result.success("rewritten $text")
        }

        override fun cancel() { cancelled = true }
    }
}
