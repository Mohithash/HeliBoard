// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

class AiClient internal constructor(
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val activeConnection = AtomicReference<HttpURLConnection?>()
    fun cancel() { activeConnection.getAndSet(null)?.disconnect() }
    fun complete(config: AiConfig, instruction: String, text: String): Result<String> = runCatching {
        require(config.apiKey.isNotBlank()) { "API key is missing" }
        require(config.model.isNotBlank()) { "Model is missing" }
        require(config.maxOutputTokens in 16..4096) { "Invalid output token limit" }
        require(config.connectTimeoutMs in 5_000..120_000 && config.readTimeoutMs in 5_000..120_000) { "Invalid timeout" }
        val (url, body) = request(config, instruction, text)
        require(URL(url).protocol == "https") { "Only HTTPS provider URLs are allowed" }
        val connection = openConnection(URL(url)).apply {
            requestMethod = "POST"; connectTimeout = config.connectTimeoutMs; readTimeout = config.readTimeoutMs
            doOutput = true; setRequestProperty("Content-Type", "application/json")
            if (config.provider != AiProvider.GEMINI) setRequestProperty("Authorization", "Bearer ${config.apiKey}")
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
        return if (config.provider == AiProvider.GEMINI) {
            val url = "$base/models/${config.model}:generateContent?key=${java.net.URLEncoder.encode(config.apiKey, "UTF-8")}" 
            url to buildJsonObject { putJsonArray("contents") { addJsonObject { putJsonArray("parts") {
                addJsonObject { put("text", "$instruction\n\n$text") }
            } } }; putJsonObject("generationConfig") { put("maxOutputTokens", config.maxOutputTokens) } }.toString()
        } else {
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

    internal fun parse(provider: AiProvider, response: String): String {
        val json = Json.parseToJsonElement(response).jsonObject
        return if (provider == AiProvider.GEMINI)
            json["candidates"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        else json["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
    }
}
