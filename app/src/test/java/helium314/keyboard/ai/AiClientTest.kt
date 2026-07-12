package helium314.keyboard.ai

import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiClientTest {
    private val client = AiClient()

    @Test
    fun openAiRequestAndResponseAreProviderCompatible() {
        val config = config(AiProvider.OPENAI)
        val (url, body) = client.request(config, "Correct grammar", "this are wrong")

        assertEquals("https://api.example.test/v1/chat/completions", url)
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals("test-model", json.getValue("model").jsonPrimitive.content)
        assertEquals("Corrected", client.parse(AiProvider.OPENAI, openAiResponse("Corrected")))
    }

    @Test
    fun deepSeekUsesOpenAiCompatibleRequestAndResponse() {
        val config = config(AiProvider.DEEPSEEK)
        val (url, body) = client.request(config, "Summarize", "Long text")

        assertEquals("https://api.example.test/v1/chat/completions", url)
        assertTrue(body.contains("\"max_tokens\":256"))
        assertEquals("Summary", client.parse(AiProvider.DEEPSEEK, openAiResponse("Summary")))
    }

    @Test
    fun geminiRequestAndResponseAreProviderCompatible() {
        val config = config(AiProvider.GEMINI)
        val (url, body) = client.request(config, "Translate", "Hello")

        assertEquals(
            "https://api.example.test/v1/models/test-model:generateContent?key=test-key",
            url,
        )
        assertTrue(body.contains("\"maxOutputTokens\":256"))
        assertEquals("Hola", client.parse(AiProvider.GEMINI, geminiResponse("Hola")))
    }

    @Test
    fun requestBodiesNeverContainAuthorizationHeadersOrUnrelatedText() {
        AiProvider.entries.filterNot { it == AiProvider.LOCAL }.forEach { provider ->
            val (_, body) = client.request(config(provider), "Instruction", "Source")
            assertFalse(body.contains("Authorization", ignoreCase = true))
            if (provider != AiProvider.GEMINI) assertFalse(body.contains("test-key"))
        }
    }

    @Test
    fun streamingRequestsUseProviderCompatibleShapes() {
        val (openAiUrl, openAiBody) = client.streamingRequest(config(AiProvider.OPENAI), "Instruction", "Source")
        assertEquals("https://api.example.test/v1/chat/completions", openAiUrl)
        assertTrue(openAiBody.contains("\"stream\":true"))

        val (geminiUrl, geminiBody) = client.streamingRequest(config(AiProvider.GEMINI), "Instruction", "Source")
        assertEquals("https://api.example.test/v1/models/test-model:streamGenerateContent?alt=sse&key=test-key", geminiUrl)
        assertFalse(geminiBody.contains("\"stream\""))
    }

    @Test
    fun streamParsersReadProviderDeltas() {
        assertEquals("Hi", AiStreamParser.parseLine(AiProvider.OPENAI, """data: {"choices":[{"delta":{"content":"Hi"}}]}"""))
        assertEquals("Hi", AiStreamParser.parseLine(AiProvider.DEEPSEEK, """data: {"choices":[{"delta":{"content":"Hi"}}]}"""))
        assertEquals("Hola", AiStreamParser.parseLine(AiProvider.GEMINI, """data: {"candidates":[{"content":{"parts":[{"text":"Ho"},{"text":"la"}]}}]}"""))
        assertEquals("Yo", AiStreamParser.parseLine(AiProvider.OLLAMA, """{"message":{"content":"Yo"}}"""))
        assertEquals(null, AiStreamParser.parseLine(AiProvider.OPENAI, "data: [DONE]"))
    }

    @Test
    fun localStreamingDoesNotOpenNetworkConnection() {
        val noNetworkClient = AiClient { error("network should not be opened for local provider") }
        val deltas = mutableListOf<String>()

        val result = noNetworkClient.completeStreaming(
            AiConfig(AiProvider.LOCAL, "builtin", "local://heliboard", ""),
            "Instruction",
            "One. Two",
            AiActionKind.BULLETS,
        ) { deltas += it }

        assertTrue(result.isSuccess)
        assertEquals(result.getOrThrow(), deltas.single())
    }

    @Test
    fun cancelDisconnectsAnActiveRequest() {
        val connection = BlockingConnection(URL("https://api.example.test/v1/chat/completions"))
        val cancellableClient = AiClient { connection }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit(Callable {
                cancellableClient.complete(config(AiProvider.OPENAI), "Instruction", "Source")
            })

            assertTrue(connection.responseStarted.await(2, TimeUnit.SECONDS))
            cancellableClient.cancel()

            assertTrue(result.get(2, TimeUnit.SECONDS).isFailure)
            assertTrue(connection.disconnected)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun config(provider: AiProvider) = AiConfig(
        provider = provider,
        model = "test-model",
        baseUrl = "https://api.example.test/v1/",
        apiKey = "test-key",
        maxOutputTokens = 256,
    )

    private fun openAiResponse(content: String) =
        """{"choices":[{"message":{"content":"$content"}}]}"""

    private fun geminiResponse(content: String) =
        """{"candidates":[{"content":{"parts":[{"text":"$content"}]}}]}"""

    private class BlockingConnection(url: URL) : HttpURLConnection(url) {
        val responseStarted = CountDownLatch(1)
        private val cancelled = CountDownLatch(1)
        @Volatile var disconnected = false
            private set

        override fun connect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getResponseCode(): Int {
            responseStarted.countDown()
            cancelled.await()
            error("Request cancelled")
        }
        override fun getInputStream(): InputStream = error("No response")
        override fun disconnect() {
            disconnected = true
            cancelled.countDown()
        }
    }
}
