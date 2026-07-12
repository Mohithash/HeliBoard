// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import kotlinx.serialization.json.*
import helium314.keyboard.ai.local.LocalCompletionEngine
import helium314.keyboard.ai.local.LocalRuntimeProvider
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

class AiClient internal constructor(
    private val localEngine: LocalCompletionEngine = LocalRuntimeProvider,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val activeConnection = AtomicReference<HttpURLConnection?>()
    fun cancel() { activeConnection.getAndSet(null)?.disconnect(); localEngine.cancel() }
    fun complete(
        config: AiConfig,
        instruction: String,
        text: String,
        action: AiActionKind = AiActionKind.IMPROVE,
        onToken: (String) -> Unit = {},
    ): Result<String> = runCatching {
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
