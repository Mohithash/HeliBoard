// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LocalModelManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val displayName: String,
    val runtime: String,
    val capabilities: Set<String>,
    val sha256: String,
    val sizeBytes: Long,
    val license: String,
    val licenseUrl: String,
    val downloadUrl: String? = null,
)

object LocalModelManifestValidator {
    private val id = Regex("[a-zA-Z0-9._-]{1,80}")
    private val hash = Regex("[a-fA-F0-9]{64}")
    fun error(value: LocalModelManifest): String? = when {
        value.schemaVersion != 1 -> "Unsupported manifest schema"
        !id.matches(value.id) -> "Invalid model id"
        value.displayName.isBlank() -> "Model name is required"
        value.runtime !in setOf("onnx", "tflite", "mediapipe-llm") -> "Unsupported runtime"
        value.capabilities.isEmpty() -> "At least one capability is required"
        !hash.matches(value.sha256) -> "A SHA-256 checksum is required"
        value.sizeBytes !in 1..4_000_000_000L -> "Invalid model size"
        value.license.isBlank() || !isHttps(value.licenseUrl) -> "License name and HTTPS URL are required"
        value.downloadUrl != null && !isHttps(value.downloadUrl) -> "Model downloads must use HTTPS"
        else -> null
    }
    private fun isHttps(url: String) = runCatching { java.net.URL(url).protocol == "https" }.getOrDefault(false)
}

/** Stores reviewed metadata only. Model bytes must be selected/downloaded separately and checksum verified. */
class LocalModelRegistry(context: Context) {
    private val prefs = context.getSharedPreferences("ai_local_models", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    fun manifests(): List<LocalModelManifest> = prefs.getString(KEY, null)?.let {
        runCatching { json.decodeFromString<List<LocalModelManifest>>(it) }.getOrNull()
    }.orEmpty()
    fun importManifest(encoded: String): LocalModelManifest {
        val value = json.decodeFromString<LocalModelManifest>(encoded)
        LocalModelManifestValidator.error(value)?.let(::error)
        val updated = manifests().filterNot { it.id == value.id } + value
        prefs.edit { putString(KEY, json.encodeToString(updated)) }
        return value
    }
    fun remove(id: String) = prefs.edit { putString(KEY, json.encodeToString(manifests().filterNot { it.id == id })) }
    companion object { private const val KEY = "manifests_v1" }
}
