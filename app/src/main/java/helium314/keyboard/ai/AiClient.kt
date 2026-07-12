// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import kotlinx.serialization.json.*
import helium314.keyboard.ai.local.LocalCompletionEngine
import helium314.keyboard.ai.local.LocalRuntimeProvider
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean

class AiClient internal constructor(
    private val localEngine: LocalCompletionEngine = LocalRuntimeProvider,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val activeConnection = AtomicReference<HttpURLConnection?>()
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
        activeConnection.getAndSet(null)?.disconnect()
        localEngine.cancel()
    }

    fun complete(
        config: AiConfig,
        instruction: String,
        text: String,
        action: AiActionKind = AiActionKind.IMPROVE,
        onToken: (String) -> Unit = {},
    ): Result<String> = runCatching {
        cancelled.set(false)
        if (config.provider == AiProvider.LOCAL) return localEngine.complete(action, text, config.maxOutputTokens, onToken)
        require(!config.provider.requiresApiKey || config.apiKey.isNotBlank()) { "API key is missing" }
        require(config.model.isNotBlank()) { "Model is missing" }
        require(config.maxOutputTokens in 16..4096) { "Invalid output token limit" }
        require(config.connectTimeoutMs in 5_000..120_000 && config.readTimeoutMs in 5_000..120_000) { "Invalid timeout" }
        val (url, body) = request(config, instruction, text)
        AiEndpointPolicy.validate(config)?.let(::error)
        val connection = openConnection(URL(url)).apply {
            requestMethod = "POST"; connectTimeout = config.connectTimeoutMs; readTimeout = config.readTimeoutMs
            doOutput = true; setRequestProperty("Content-Type", "application/json")
            if (config.provider !in setOf(AiProvider.GEMINI, AiProvider.OLLAMA) && config.apiKey.isNotBlank())
                setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        activeConnection.set(connection)
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("Provider request failed (HTTP $code)")
            parse(config.provider, response).trim().ifBlank { error("Provider returned an empty response") }
        } finally {
            activeConnection.compareAndSet(connection, null)
            connection.disconnect()
        }
    }

    /** Streams provider deltas on the calling worker thread. [onDelta] is never invoked with
     * prompt data or provider metadata and must marshal UI work to the main thread. */
    fun completeStreaming(
        config: AiConfig,
        instruction: String,
        text: String,
        action: AiActionKind = AiActionKind.IMPROVE,
        onDelta: (String) -> Unit,
    ): Result<String> = runCatching {
        cancelled.set(false)
        if (config.provider == AiProvider.LOCAL) {
            return localEngine.complete(action, text, config.maxOutputTokens, onDelta)
        }
        validate(config)
        AiEndpointPolicy.validate(config)?.let(::error)
        val (url, body) = streamingRequest(config, instruction, text)
        val connection = openConnection(URL(url)).apply {
            requestMethod = "POST"
            connectTimeout = config.connectTimeoutMs
            readTimeout = config.readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", if (config.provider == AiProvider.OLLAMA) "application/x-ndjson" else "text/event-stream")
            if (config.provider == AiProvider.GEMINI) setRequestProperty("x-goog-api-key", config.apiKey)
            else if (config.provider != AiProvider.OLLAMA && config.apiKey.isNotBlank())
                setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        activeConnection.set(connection)
        val result = StringBuilder()
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                connection.errorStream?.close()
                error("Provider request failed (HTTP $code)")
            }
            connection.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (cancelled.get()) throw AiRequestCancelledException()
                    val delta = AiStreamParser.parseLine(config.provider, line)
                    if (!delta.isNullOrEmpty()) {
                        result.append(delta)
                        onDelta(delta)
                    }
                }
            }
            if (cancelled.get()) throw AiRequestCancelledException()
            result.toString().trim().ifBlank { error("Provider returned an empty response") }
        } finally {
            activeConnection.compareAndSet(connection, null)
            connection.disconnect()
        }
    }

    private fun validate(config: AiConfig) {
        require(!config.provider.requiresApiKey || config.apiKey.isNotBlank()) { "API key is missing" }
        require(config.model.isNotBlank()) { "Model is missing" }
        require(config.maxOutputTokens in 16..4096) { "Invalid output token limit" }
        require(config.connectTimeoutMs in 5_000..120_000 && config.readTimeoutMs in 5_000..120_000) { "Invalid timeout" }
    }

    internal fun streamingRequest(config: AiConfig, instruction: String, text: String): Pair<String, String> {
        val (url, rawBody) = request(config, instruction, text)
        val body = Json.parseToJsonElement(rawBody).jsonObject.toMutableMap()
        body["stream"] = JsonPrimitive(true)
        return when (config.provider) {
            AiProvider.GEMINI -> url.replace(":generateContent?", ":streamGenerateContent?alt=sse&") to JsonObject(body - "stream").toString()
            else -> url to JsonObject(body).toString()
        }
    }

    internal fun request(config: AiConfig, instruction: String, text: String): Pair<String, String> {
        val base = config.baseUrl.trimEnd('/')
        return when (config.provider) {
          AiProvider.GEMINI -> {
            val url = "$base/models/${config.model}:generateContent?key=${java.net.URLEncoder.encode(config.apiKey, "UTF-8")}" 
            url to buildJsonObject { putJsonArray("contents") { addJsonObject { putJsonArray("parts") {
                addJsonObject { put("text", "$instruction\n\n$text") }
            } } }; putJsonObject("generationConfig") { put("maxOutputTokens", config.maxOutputTokens) } }.toString()
          }
          AiProvider.OLLAMA -> "$base/api/chat" to buildJsonObject {
              put("model", config.model); put("stream", false)
              putJsonObject("options") { put("num_predict", config.maxOutputTokens); put("temperature", 0.2) }
              putJsonArray("messages") {
                  addJsonObject { put("role", "system"); put("content", instruction) }
                  addJsonObject { put("role", "user"); put("content", text) }
              }
          }.toString()
          AiProvider.LOCAL -> error("Local requests do not use HTTP")
          else -> {
            "$base/chat/completions" to buildJsonObject {
                put("model", config.model); put("temperature", 0.2)
                put("max_tokens", config.maxOutputTokens)
                putJsonArray("messages") {
                    addJsonObject { put("role", "system"); put("content", instruction) }
                    addJsonObject { put("role", "user"); put("content", text) }
                }
            }.toString()
          }
        }
    }

    internal fun parse(provider: AiProvider, response: String): String {
        val json = Json.parseToJsonElement(response).jsonObject
        return when (provider) {
            AiProvider.GEMINI -> json["candidates"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            AiProvider.OLLAMA -> json["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
            AiProvider.LOCAL -> error("Local response is not JSON")
            else -> json["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        }
    }

    /** Lists models without sending keyboard or synthetic prompt content. */
    fun discoverModels(config: AiConfig): Result<List<String>> = runCatching {
        if (config.provider == AiProvider.LOCAL) return Result.success(listOf(config.model))
        require(!config.provider.requiresApiKey || config.apiKey.isNotBlank()) { "API key is missing" }
        AiEndpointPolicy.validate(config)?.let(::error)
        val base = config.baseUrl.trimEnd('/')
        val url = when (config.provider) {
            AiProvider.GEMINI -> "$base/models?key=${java.net.URLEncoder.encode(config.apiKey, "UTF-8")}"
            AiProvider.OLLAMA -> "$base/api/tags"
            else -> "$base/models"
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = config.connectTimeoutMs; readTimeout = config.readTimeoutMs
            if (config.provider !in setOf(AiProvider.GEMINI, AiProvider.OLLAMA) && config.apiKey.isNotBlank())
                setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        activeConnection.set(connection)
        try {
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("Provider request failed (HTTP $code)")
            parseModels(config.provider, response).ifEmpty { error("Provider returned no models") }
        } finally {
            activeConnection.compareAndSet(connection, null); connection.disconnect()
        }
    }

    /** A zero-content test uses model discovery and never uploads text from the editor. */
    fun testConnection(config: AiConfig): Result<Unit> = discoverModels(config).map { }

    internal fun parseModels(provider: AiProvider, response: String): List<String> {
        val json = Json.parseToJsonElement(response).jsonObject
        val values = when (provider) {
            AiProvider.GEMINI -> json["models"]?.jsonArray?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") }
            AiProvider.OLLAMA -> json["models"]?.jsonArray?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
            AiProvider.LOCAL -> emptyList()
            else -> json["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        }.orEmpty()
        return values.filter(String::isNotBlank).distinct().sorted()
    }
}

class AiRequestCancelledException : java.io.IOException("Request cancelled")

/** Stateless incremental parsers for OpenAI-compatible SSE, Gemini SSE and Ollama NDJSON. */
object AiStreamParser {
    fun parseLine(provider: AiProvider, rawLine: String): String? {
        val line = rawLine.trim()
        if (line.isBlank() || line.startsWith(":")) return null
        val payload = if (line.startsWith("data:")) line.removePrefix("data:").trim() else line
        if (payload == "[DONE]") return null
        val json = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        json["error"]?.let { error("Provider stream failed") }
        return when (provider) {
            AiProvider.GEMINI -> json["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            AiProvider.OLLAMA -> json["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                ?: json["response"]?.jsonPrimitive?.contentOrNull
            AiProvider.LOCAL -> null
            else -> json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject
                ?.get("content")?.jsonPrimitive?.contentOrNull
        }?.takeIf(String::isNotEmpty)
    }
}
