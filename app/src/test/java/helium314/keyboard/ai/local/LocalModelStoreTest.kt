package helium314.keyboard.ai.local

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalModelStoreTest {
    private lateinit var context: Context
    private lateinit var modelRoot: File
    private lateinit var inputRoot: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelRoot = File(context.noBackupFilesDir, "on_device_models")
        inputRoot = File(context.cacheDir, "local-model-test-inputs")
        modelRoot.deleteRecursively()
        inputRoot.deleteRecursively()
        modelRoot.mkdirs()
        inputRoot.mkdirs()
    }

    @After
    fun tearDown() {
        modelRoot.deleteRecursively()
        inputRoot.deleteRecursively()
        LocalRuntimeProvider.close()
    }

    @Test
    fun manifestPolicyRequiresSupportedExecuTorchPackageShape() {
        val manifest = fixture().inspection.manifest

        LocalModelManifestPolicy.validate(manifest)

        assertFailsWith<IllegalArgumentException> {
            LocalModelManifestPolicy.validate(manifest.copy(executorchVersion = "0.0.0"))
        }.also { assertContains(it.message.orEmpty(), "ExecuTorch") }
        assertFailsWith<IllegalArgumentException> {
            LocalModelManifestPolicy.validate(manifest.copy(licenseUrl = "http://example.test/license"))
        }.also { assertContains(it.message.orEmpty(), "License") }
        assertFailsWith<IllegalArgumentException> {
            LocalModelManifestPolicy.validate(manifest.copy(capabilities = setOf("unsupported")))
        }.also { assertContains(it.message.orEmpty(), "capabilities") }
        assertFailsWith<IllegalArgumentException> {
            LocalModelManifestPolicy.validate(
                manifest.copy(files = manifest.files.map {
                    if (it.role == LocalModelFileRole.MODEL) it.copy(name = "model.bin") else it
                }),
            )
        }.also { assertContains(it.message.orEmpty(), ".pte") }
    }

    @Test
    fun installRequiresLicenseStorageAndMatchingChecksums() {
        val store = store()
        val valid = fixture()

        assertFailsWith<IllegalArgumentException> {
            store.install(valid.inspection, licenseAcknowledged = false)
        }.also { assertContains(it.message.orEmpty(), "license") }

        val lowStorage = store(availableBytes = 1)
        assertFailsWith<IllegalArgumentException> {
            lowStorage.install(valid.inspection, licenseAcknowledged = true)
        }.also { assertContains(it.message.orEmpty(), "storage") }

        val badChecksum = fixture { manifest ->
            manifest.copy(files = manifest.files.map {
                if (it.role == LocalModelFileRole.MODEL) it.copy(sha256 = "b".repeat(64)) else it
            })
        }
        assertFailsWith<IllegalArgumentException> {
            store.install(badChecksum.inspection, licenseAcknowledged = true)
        }.also { assertContains(it.message.orEmpty(), "Checksum") }

        assertTrue(store.installed().isEmpty())
    }

    @Test
    fun installActivateAndDeleteRoundTripKeepsOnlyAcknowledgedModelsActive() {
        val store = store()
        val installed = store.install(fixture().inspection, licenseAcknowledged = true)

        assertFalse(installed.active)
        assertNotNull(installed.acknowledgedAt)
        assertTrue(File(modelRoot, installed.key).isDirectory)

        val active = store.activate(installed.key)
        assertTrue(active.active)
        assertEquals(installed.key, store.active()?.key)

        store.delete(installed.key)

        assertNull(store.active())
        assertTrue(store.installed().isEmpty())
    }

    @Test
    fun reviewedCatalogShipsNoModelWeightsOrDownloadList() {
        assertTrue(ReviewedLocalModelCatalog.entries.isEmpty())
    }

    private fun store(availableBytes: Long = 128L * 1024L * 1024L) = LocalModelStore(
        context = context,
        availableBytesProvider = { availableBytes },
        totalMemoryBytesProvider = { 4L * 1024L * 1024L * 1024L },
        runtimeCompatibility = { _, _ -> null },
    )

    private fun fixture(
        transform: (LocalModelManifest) -> LocalModelManifest = { it },
    ): Fixture {
        val directory = File(inputRoot, "package-${System.nanoTime()}").apply { mkdirs() }
        val model = File(directory, "demo-model.pte").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val tokenizer = File(directory, "tokenizer.model").apply { writeText("tokenizer") }
        val manifest = transform(
            LocalModelManifest(
                id = "demo.local",
                name = "Demo Local Model",
                version = "1.0",
                family = "smollm2",
                source = "unit-test fixture",
                licenseName = "Apache-2.0",
                licenseUrl = "https://example.test/license",
                licenseText = "Test license text.",
                capabilities = setOf("grammar", "rewrite"),
                languages = listOf("en"),
                minimumRamMb = 512,
                contextLength = 1024,
                files = listOf(
                    LocalModelFile(LocalModelFileRole.MODEL, model.name, model.length(), sha256(model.readBytes())),
                    LocalModelFile(LocalModelFileRole.TOKENIZER, tokenizer.name, tokenizer.length(), sha256(tokenizer.readBytes())),
                ),
            ),
        )
        return Fixture(
            LocalModelImportInspection(
                manifest = manifest,
                manifestUri = Uri.EMPTY,
                filesByName = manifest.files.associate { it.name to Uri.fromFile(File(directory, it.name)) },
            ),
        )
    }

    private data class Fixture(val inspection: LocalModelImportInspection)

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
