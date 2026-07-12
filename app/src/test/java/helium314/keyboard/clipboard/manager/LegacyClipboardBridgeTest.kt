// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import helium314.keyboard.clipboard.root.AesGcmBlobCipher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class LegacyClipboardBridgeTest {
    @Test fun textClipAdoptsExistingDigestAndRepeatedSyncIsIdempotent() {
        val repository = repository()
        repository.capture("same text", "com.example", ClipboardLimits(0, 0, 0))

        val record = LegacyClipboardRecord(7, 1234, true, "same text", null, null)
        val first = repository.syncLegacySnapshot(listOf(record))
        val second = repository.syncLegacySnapshot(listOf(record))

        assertEquals(0, first.inserted)
        assertEquals(1, first.updated)
        assertEquals(0, second.inserted)
        val page = repository.page(ClipboardQuery(kind = ClipboardItemKind.CLIP))
        assertEquals(1, page.total)
        assertTrue(page.items.single().pinned)

        val removal = repository.syncLegacySnapshot(emptyList())
        assertEquals(1, removal.removed)
        val survivingIndependentClip = repository.page(ClipboardQuery(kind = ClipboardItemKind.CLIP))
        assertEquals(1, survivingIndependentClip.total)
        assertEquals("same text", survivingIndependentClip.items.single().text)
        repository.close()
    }

    @Test fun pinnedFileAndImageMetadataRemainEncryptedAndExportExcluded() {
        val dir = Files.createTempDirectory("clipboard-legacy-file").toFile()
        val database = dir.resolve("clipboard.db")
        val repository = SqliteClipboardRepository(database, cipher())
        repository.syncLegacySnapshot(listOf(LegacyClipboardRecord(
            id = 42,
            timestamp = 2000,
            pinned = true,
            text = "Vacation photo",
            fileName = "private-photo.jpg",
            mimeTypes = listOf("image/jpeg"),
        )))

        val item = repository.get("legacy:42")!!
        assertTrue(item.pinned)
        assertEquals("private-photo.jpg", item.legacyAttachment?.fileName)
        assertEquals(listOf("image/jpeg"), item.legacyAttachment?.mimeTypes)
        assertFalse(ClipboardTransfer(repository).export().contains("private-photo.jpg"))
        repository.close()

        val rawDatabase = dir.walkTopDown().filter { it.isFile }
            .flatMap { it.readBytes().asSequence() }.toList().toByteArray().toString(Charsets.UTF_8)
        assertFalse(rawDatabase.contains("private-photo.jpg"))
        assertFalse(rawDatabase.contains("Vacation photo"))
    }

    @Test fun fullSnapshotRemovesDeletedLegacyRowsAndRetentionKeepsPinnedRows() {
        val now = 10L * DAY
        val repository = SqliteClipboardRepository(
            Files.createTempDirectory("clipboard-legacy-retention").resolve("db").toFile(), cipher(), { now },
        )
        val oldPinned = LegacyClipboardRecord(1, now - 3 * DAY, true, "keep", null, null)
        val oldRegular = LegacyClipboardRecord(2, now - 3 * DAY, false, "expire", null, null)
        repository.syncLegacySnapshot(listOf(oldPinned, oldRegular))

        assertEquals(1, repository.prune(ClipboardLimits(0, 0, retentionDays = 1)))
        assertNotNull(repository.get("legacy:1"))
        assertNull(repository.get("legacy:2"))

        val result = repository.syncLegacySnapshot(emptyList())
        assertEquals(1, result.removed)
        assertEquals(0, repository.page(ClipboardQuery(kind = ClipboardItemKind.CLIP)).total)
        repository.close()
    }

    private fun repository() = SqliteClipboardRepository(
        Files.createTempDirectory("clipboard-legacy").resolve("db").toFile(), cipher(), { 9999 },
    )

    private fun cipher() = AesGcmBlobCipher(
        SecretKeySpec(ByteArray(32) { (it + 11).toByte() }, "AES"),
    )

    private companion object { const val DAY = 86_400_000L }
}
