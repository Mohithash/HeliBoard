// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*
import org.junit.Test

class SecureClipboardStoreTest {
    private fun cipher() = AesGcmBlobCipher(SecretKeySpec(ByteArray(32) { it.toByte() }, "AES"))

    @Test fun cryptoRoundTripAndAuthentication() {
        val cipher = cipher()
        val plain = "private clipboard".toByteArray()
        val encrypted = cipher.encrypt(plain)
        assertFalse(encrypted.toString(Charsets.UTF_8).contains("private clipboard"))
        assertContentEquals(plain, cipher.decrypt(encrypted))
        encrypted[encrypted.lastIndex] = (encrypted.last() + 1).toByte()
        assertFails { cipher.decrypt(encrypted) }
    }

    @Test fun storageIsEncryptedSearchableAndDeduplicated() {
        val file = Files.createTempDirectory("clipboard-test").resolve("store.enc").toFile()
        var time = 10_000L
        val store = SecureClipboardStore(file, cipher()) { time }
        val limits = ClipboardStoreLimits(retentionHours = 1, maxItems = 10, maxTotalBytes = 10_000)
        assertEquals(StoreResult.INSERTED, store.add("https://example.com", "com.example", limits))
        assertFalse(file.readText().contains("example.com"))
        time += 1
        assertEquals(StoreResult.UPDATED_DUPLICATE, store.add("https://example.com", "com.browser", limits))
        assertEquals(1, store.entries(limits).size)
        assertEquals("com.browser", store.search("EXAMPLE", ClipboardCategory.URL, limits).single().sourcePackage)
    }

    @Test fun retentionItemAndByteLimitsAreEnforced() {
        val file = Files.createTempDirectory("clipboard-limits").resolve("store.enc").toFile()
        var time = 0L
        val store = SecureClipboardStore(file, cipher()) { time }
        val limits = ClipboardStoreLimits(retentionHours = 1, maxItems = 2, maxTotalBytes = 10, maxItemChars = 20)
        store.add("one", null, limits); time += 1; store.add("two", null, limits); time += 1; store.add("three", null, limits)
        assertEquals(listOf("three", "two"), store.entries(limits).map { it.text })
        time = 3_600_003L
        assertTrue(store.entries(limits).isEmpty())
        assertEquals(StoreResult.REJECTED_TOO_LARGE, store.add("x".repeat(33), null, limits))
    }

    @Test fun normalizedTotalByteLimitEvictsOlderEntries() {
        val file = Files.createTempDirectory("clipboard-bytes").resolve("store.enc").toFile()
        var time = 0L
        val store = SecureClipboardStore(file, cipher()) { time }
        val limits = ClipboardStoreLimits(maxItems = 10, maxTotalBytes = 16 * 1024, maxItemChars = 20_000)
        assertEquals(StoreResult.INSERTED, store.add("a".repeat(9_000), null, limits))
        time++
        assertEquals(StoreResult.INSERTED, store.add("b".repeat(9_000), null, limits))
        assertEquals(listOf("b".repeat(9_000)), store.entries(limits).map { it.text })
        assertEquals(StoreResult.REJECTED_TOO_LARGE, store.add("c".repeat(17_000), null, limits))
    }

    @Test fun categorizationRecognizesCommonTypes() {
        assertEquals(ClipboardCategory.EMAIL, ClipboardCategorizer.category("me@example.com"))
        assertEquals(ClipboardCategory.PHONE, ClipboardCategorizer.category("+1 555 123 4567"))
        assertEquals(ClipboardCategory.CODE, ClipboardCategorizer.category("val answer = 42"))
    }
}
