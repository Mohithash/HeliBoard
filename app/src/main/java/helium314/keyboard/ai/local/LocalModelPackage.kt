// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai.local

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

const val EXECUTORCH_VERSION = "1.3.1"
const val LOCAL_MODEL_SCHEMA_VERSION = 1

@Serializable
enum class LocalModelFileRole { MODEL, TOKENIZER, DATA, SUPPLEMENTAL }

@Serializable
data class LocalModelFile(
    val role: LocalModelFileRole,
    val name: String,
    val sizeBytes: Long,
    val sha256: String,
)

@Serializable
data class LocalModelManifest(
    val schemaVersion: Int = LOCAL_MODEL_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val version: String,
    val family: String,
    val source: String,
    val licenseName: String,
    val licenseUrl: String,
    val licenseText: String,
    val capabilities: Set<String>,
    val languages: List<String>,
    val backend: String = "xnnpack",
    val minimumRamMb: Int,
    val contextLength: Int,
    val files: List<LocalModelFile>,
    val executorchVersion: String = EXECUTORCH_VERSION,
    val numBos: Int = 1,
    val numEos: Int = 1,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    val modelFile: LocalModelFile get() = files.single { it.role == LocalModelFileRole.MODEL }
    val tokenizerFile: LocalModelFile get() = files.single { it.role == LocalModelFileRole.TOKENIZER }
    val dataFile: LocalModelFile? get() = files.singleOrNull { it.role == LocalModelFileRole.DATA }
}

@Serializable
private data class LocalModelRegistry(
    val schemaVersion: Int = 1,
    val activeModelKey: String? = null,
    val acknowledgements: Map<String, Long> = emptyMap(),
)

data class LocalModelPackage(
    val key: String,
    val directory: File,
    val manifest: LocalModelManifest,
    val active: Boolean,
    val acknowledgedAt: Long?,
)

data class LocalModelImportInspection(
    val manifest: LocalModelManifest,
    val manifestUri: Uri,
    val filesByName: Map<String, Uri>,
)

object LocalModelManifestPolicy {
    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")
    private val SAFE_ID = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{1,79}$")
    private val SUPPORTED_FAMILIES = setOf("smollm2", "qwen2.5", "qwen3", "phi-3.5", "phi-4-mini")
    private val CAPABILITIES = setOf(
        "grammar", "rewrite", "summarize", "translate", "replies", "explain",
        "formal", "casual", "bullets", "checklist",
    )

    fun validate(manifest: LocalModelManifest) {
        require(manifest.schemaVersion == LOCAL_MODEL_SCHEMA_VERSION) { "Unsupported manifest schema ${manifest.schemaVersion}" }
        require(manifest.id.matches(SAFE_ID)) { "Model id must contain only letters, numbers, dots, dashes or underscores" }
        require(manifest.name.isNotBlank() && manifest.name.length <= 120) { "Invalid model name" }
        require(manifest.version.isNotBlank() && manifest.version.length <= 80) { "Invalid model version" }
        require(manifest.family.lowercase() in SUPPORTED_FAMILIES) { "Unsupported model family: ${manifest.family}" }
        require(manifest.source.isNotBlank() && manifest.source.length <= 500) { "Model source is required" }
        require(manifest.licenseName.isNotBlank() && manifest.licenseUrl.startsWith("https://")) { "License name and HTTPS URL are required" }
        require(manifest.licenseText.isNotBlank() && manifest.licenseText.length <= 100_000) { "License text is required" }
        require(manifest.capabilities.isNotEmpty() && manifest.capabilities.all { it in CAPABILITIES }) { "Invalid model capabilities" }
        require(manifest.languages.isNotEmpty() && manifest.languages.size <= 100 && manifest.languages.all { it.length in 2..35 }) { "Invalid language list" }
        require(manifest.backend == "xnnpack") { "This build contains only the XNNPACK backend" }
        require(manifest.executorchVersion == EXECUTORCH_VERSION) { "Model requires ExecuTorch ${manifest.executorchVersion}; this app uses $EXECUTORCH_VERSION" }
        require(manifest.minimumRamMb in 512..65_536) { "Invalid minimum RAM" }
        require(manifest.contextLength in 128..32_768) { "Invalid context length" }
        require(manifest.numBos in 0..8 && manifest.numEos in 0..8) { "Invalid BOS/EOS counts" }
        require(manifest.files.size in 2..24) { "A model package must contain 2 to 24 files" }
        require(manifest.files.count { it.role == LocalModelFileRole.MODEL } == 1) { "Exactly one model file is required" }
        require(manifest.files.count { it.role == LocalModelFileRole.TOKENIZER } == 1) { "Exactly one tokenizer file is required" }
        require(manifest.files.count { it.role == LocalModelFileRole.DATA } <= 1) { "At most one data file is supported" }
        require(manifest.files.map { it.name }.distinct().size == manifest.files.size) { "File names must be unique" }
        manifest.files.forEach {
            require(it.name == File(it.name).name && !it.name.contains("..") && it.name.length <= 180) { "Unsafe package file name" }
            require(it.sizeBytes in 1..20_000_000_000L) { "Invalid size for ${it.name}" }
            require(it.sha256.matches(SHA256)) { "Invalid SHA-256 for ${it.name}" }
        }
        require(manifest.modelFile.name.endsWith(".pte", ignoreCase = true)) { "The model file must end in .pte" }
    }

    fun runtimeCompatibilityError(manifest: LocalModelManifest, totalMemoryBytes: Long): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M)
            return "On-device ExecuTorch models require Android 6.0 or newer"
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" || it == "x86_64" })
            return "ExecuTorch supports only arm64-v8a and x86_64 in this build; device ABIs: ${Build.SUPPORTED_ABIS.joinToString()}"
        if (totalMemoryBytes < manifest.minimumRamMb * 1024L * 1024L)
            return "This model requires at least ${manifest.minimumRamMb} MB RAM"
        return null
    }
}

/** Owns user-imported model packages in no-backup storage. No weights are shipped by the app. */
class LocalModelStore(
    context: Context,
    private val availableBytesProvider: (File) -> Long = { StatFs(it.absolutePath).availableBytes },
    private val totalMemoryBytesProvider: ((Context) -> Long)? = null,
    private val runtimeCompatibility: (LocalModelManifest, Long) -> String? = { manifest, totalMemoryBytes ->
        LocalModelManifestPolicy.runtimeCompatibilityError(manifest, totalMemoryBytes)
    },
) {
    private val app = context.applicationContext
    private val json = Json { ignoreUnknownKeys = false; prettyPrint = true }
    private val root = File(app.noBackupFilesDir, "on_device_models")
    private val registryFile = File(root, "registry.json")

    init { root.mkdirs() }

    fun inspect(uris: List<Uri>): LocalModelImportInspection {
        require(uris.size in 3..25) { "Select the manifest, .pte model, tokenizer, and any supplemental files together" }
        val byName = uris.associateBy { displayName(it) }
        require(byName.size == uris.size) { "Selected files have duplicate names" }
        val manifests = byName.filterKeys { it.endsWith(".json", ignoreCase = true) }
        require(manifests.size == 1) { "Select exactly one JSON manifest" }
        val (manifestName, manifestUri) = manifests.entries.single()
        val text = app.contentResolver.openInputStream(manifestUri)?.bufferedReader()?.use { it.readTextLimited(1_000_000) }
            ?: error("Could not read $manifestName")
        val manifest = json.decodeFromString<LocalModelManifest>(text)
        LocalModelManifestPolicy.validate(manifest)
        val expected = manifest.files.map { it.name }.toSet()
        require(byName.keys - manifestName == expected) { "Selected files do not exactly match the manifest" }
        return LocalModelImportInspection(manifest, manifestUri, byName - manifestName)
    }

    @Synchronized
    fun install(inspection: LocalModelImportInspection, licenseAcknowledged: Boolean): LocalModelPackage {
        require(licenseAcknowledged) { "You must acknowledge the model license before import" }
        val manifest = inspection.manifest
        LocalModelManifestPolicy.validate(manifest)
        val key = key(manifest)
        val destination = File(root, key)
        require(!destination.exists()) { "This model version is already installed" }
        val available = availableBytesProvider(root)
        require(available >= manifest.totalBytes + 64L * 1024 * 1024) { "Not enough free storage for an atomic import" }
        val stage = File(root, ".import-${UUID.randomUUID()}")
        require(stage.mkdir()) { "Could not create import staging directory" }
        try {
            manifest.files.forEach { spec ->
                val uri = inspection.filesByName[spec.name] ?: error("Missing ${spec.name}")
                val out = File(stage, spec.name)
                copyChecked(uri, out, spec)
            }
            File(stage, MANIFEST_FILE).writeText(json.encodeToString(manifest))
            require(stage.renameTo(destination)) { "Could not atomically finish model import" }
            val registry = registry()
            saveRegistry(registry.copy(acknowledgements = registry.acknowledgements + (key to System.currentTimeMillis())))
            return installed().first { it.key == key }
        } catch (t: Throwable) {
            stage.deleteRecursively()
            throw t
        }
    }

    @Synchronized
    fun installed(): List<LocalModelPackage> {
        val registry = registry()
        return root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.mapNotNull { dir ->
            runCatching {
                val manifest = json.decodeFromString<LocalModelManifest>(File(dir, MANIFEST_FILE).readText())
                LocalModelManifestPolicy.validate(manifest)
                LocalModelPackage(dir.name, dir, manifest, registry.activeModelKey == dir.name, registry.acknowledgements[dir.name])
            }.getOrNull()
        }.sortedBy { it.manifest.name.lowercase() }
    }

    fun active(): LocalModelPackage? = installed().firstOrNull { it.active }

    @Synchronized
    fun activate(key: String): LocalModelPackage {
        val model = installed().firstOrNull { it.key == key } ?: error("Model is not installed")
        require(model.acknowledgedAt != null) { "Model license has not been acknowledged" }
        runtimeCompatibility(model.manifest, totalMemoryBytes())?.let(::error)
        model.manifest.files.forEach { spec -> verifyFile(File(model.directory, spec.name), spec) }
        saveRegistry(registry().copy(activeModelKey = key))
        LocalRuntimeProvider.modelChanged()
        return model.copy(active = true)
    }

    @Synchronized
    fun deactivate() {
        saveRegistry(registry().copy(activeModelKey = null))
        LocalRuntimeProvider.modelChanged()
    }

    @Synchronized
    fun delete(key: String) {
        val model = installed().firstOrNull { it.key == key } ?: return
        if (model.active) deactivate()
        require(model.directory.deleteRecursively()) { "Could not delete model files" }
        val registry = registry()
        saveRegistry(registry.copy(acknowledgements = registry.acknowledgements - key))
    }

    fun verify(key: String) {
        val model = installed().firstOrNull { it.key == key } ?: error("Model is not installed")
        model.manifest.files.forEach { verifyFile(File(model.directory, it.name), it) }
    }

    fun totalMemoryBytes(): Long = totalMemoryBytesProvider?.invoke(app) ?: ActivityManager.MemoryInfo().also {
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
    }.totalMem

    private fun registry(): LocalModelRegistry = runCatching {
        json.decodeFromString<LocalModelRegistry>(registryFile.readText())
    }.getOrDefault(LocalModelRegistry())

    private fun saveRegistry(value: LocalModelRegistry) {
        val temporary = File(root, ".registry-${UUID.randomUUID()}")
        temporary.writeText(json.encodeToString(value))
        FileOutputStream(temporary, true).fd.sync()
        if (registryFile.exists() && !registryFile.delete()) error("Could not replace model registry")
        require(temporary.renameTo(registryFile)) { "Could not save model registry" }
    }

    private fun copyChecked(uri: Uri, output: File, spec: LocalModelFile) {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        app.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(output).use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    bytes += read
                    require(bytes <= spec.sizeBytes) { "${spec.name} is larger than declared" }
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
                out.fd.sync()
            }
        } ?: error("Could not open ${spec.name}")
        require(bytes == spec.sizeBytes) { "Size mismatch for ${spec.name}" }
        require(digest.hex().equals(spec.sha256, ignoreCase = true)) { "Checksum mismatch for ${spec.name}" }
    }

    private fun verifyFile(file: File, spec: LocalModelFile) {
        require(file.isFile && file.length() == spec.sizeBytes) { "Missing or damaged ${spec.name}" }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        require(digest.hex().equals(spec.sha256, ignoreCase = true)) { "Checksum mismatch for ${spec.name}" }
    }

    private fun displayName(uri: Uri): String {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: error("Selected file has no name")
    }

    private fun java.io.BufferedReader.readTextLimited(max: Int): String {
        val result = StringBuilder()
        val buffer = CharArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            result.append(buffer, 0, count)
            require(result.length <= max) { "Manifest is too large" }
        }
        return result.toString()
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }
    private fun key(manifest: LocalModelManifest) = "${manifest.id}-${manifest.version}".replace(Regex("[^a-zA-Z0-9._-]"), "_")

    companion object { private const val MANIFEST_FILE = "heliboard-model.json" }
}

/** Deliberately empty until maintainers review model URL, license, checksum and manifest. */
object ReviewedLocalModelCatalog {
    val entries: List<Nothing> = emptyList()
}
