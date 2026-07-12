// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import helium314.keyboard.clipboard.root.AesGcmBlobCipher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class ClipboardManagerCoreTest {
    @Test fun zeroLimitsMeanUnlimited() {
        val limits = ClipboardLimits(maxItems = 0, maxBytes = 0, retentionDays = 0).normalized()
        assertEquals(0, limits.maxItems)
        assertEquals(0, limits.maxBytes)
        assertEquals(0, limits.retentionDays)
    }

    @Test fun shortcutValidationRejectsWhitespaceAndDuplicates() {
        val existing = snippet("one", "brb", "Be right back")
        assertNotNull(ShortcutValidator.error("two words") { null })
        assertNotNull(ShortcutValidator.error("BRB") { if (it.equals("brb", true)) existing else null })
        assertNull(ShortcutValidator.error("brb", ownId = "one") { existing })
    }

    @Test fun matcherHonorsCaseBoundaryAndExplicitDelimiter() {
        val item = snippet("one", "brb", "Be right back")
        val lookup = { value: String, sensitive: Boolean ->
            if ((sensitive && value == "brb") || (!sensitive && value.equals("brb", true))) item else null
        }
        assertNotNull(TextExpansionMatcher.find("brb ", ExpansionSettings(), lookup))
        assertNull(TextExpansionMatcher.find("xbrb ", ExpansionSettings(), lookup))
        assertNull(TextExpansionMatcher.find("BRB ", ExpansionSettings(), lookup))
        assertNotNull(TextExpansionMatcher.find("brb::", ExpansionSettings(delimiters = setOf(ExpansionDelimiter.EXPLICIT)), lookup))
    }

    @Test fun resolverHandlesVariablesReferencesCursorAndOffsets() {
        val nested = snippet("sign", "sig", "Regards, ${'$'}{cursor}Sam")
        val resolver = TemplateResolver(
            snippetLookup = { if (it == "sig") nested else null },
            date = { LocalDate.of(2026, 7, 12) }, time = { LocalTime.of(9, 5) },
        )
        val result = resolver.resolve("${'$'}{date:+2d} ${'$'}{time}\n${'$'}{snippet:sig}")
        assertEquals("2026-07-14 09:05\nRegards, Sam", result.text)
        assertEquals(result.text.indexOf("Sam"), result.cursor)
    }

    @Test fun resolverRejectsReferenceCycles() {
        val a = snippet("a", "a", "${'$'}{snippet:b}")
        val b = snippet("b", "b", "${'$'}{snippet:a}")
        val resolver = TemplateResolver(snippetLookup = { if (it == "a") a else b })
        assertThrows(IllegalArgumentException::class.java) { resolver.resolve("${'$'}{snippet:a}") }
    }

    @Test fun privacyGateRejectsSensitiveAndBlockedEditors() {
        val safe = ExpansionGateContext(true, false, false, false, "com.chat", emptySet())
        assertTrue(ExpansionPrivacyGate.allowed(safe))
        assertFalse(ExpansionPrivacyGate.allowed(safe.copy(password = true)))
        assertFalse(ExpansionPrivacyGate.allowed(safe.copy(incognito = true)))
        assertFalse(ExpansionPrivacyGate.allowed(safe.copy(noLearning = true)))
        assertFalse(ExpansionPrivacyGate.allowed(safe.copy(blockedPackages = setOf("com.chat"))))
    }

    @Test fun encryptedRepositorySupportsUnlimitedPagingSearchAndProtectedEviction() {
        val dir = Files.createTempDirectory("clipboard-manager").toFile()
        val file = dir.resolve("clipboard.db")
        val repository = SqliteClipboardRepository(file, cipher())
        repeat(65) { repository.capture("clip secret $it", "com.chat", ClipboardLimits(0, 0, 0)) }
        val first = repository.page(ClipboardQuery(kind = ClipboardItemKind.CLIP, limit = 50))
        assertEquals(50, first.items.size)
        assertTrue(first.hasMore)
        val pinned = first.items.first().copy(pinned = true)
        repository.upsert(pinned)
        repository.upsert(snippet("snippet", "addr", "42 Example Street"))
        assertEquals(1, repository.page(ClipboardQuery(text = "secret 64", kind = ClipboardItemKind.CLIP)).items.size)
        repository.prune(ClipboardLimits(maxItems = 1, maxBytes = 0, retentionDays = 0))
        assertNotNull(repository.get(pinned.id))
        assertNotNull(repository.get("snippet"))
        repository.close()
        val databaseBytes = dir.walkTopDown().filter { it.isFile }.flatMap { it.readBytes().asSequence() }.toList().toByteArray()
        assertFalse(databaseBytes.toString(Charsets.UTF_8).contains("42 Example Street"))
        assertFalse(databaseBytes.toString(Charsets.UTF_8).contains("clip secret 64"))
    }

    @Test fun importRollsBackWhenAnyItemIsInvalid() {
        val repository = SqliteClipboardRepository(Files.createTempDirectory("clipboard-atomic").resolve("db").toFile(), cipher())
        val category = ClipboardFolder("new", "New", 0xff000000)
        val invalid = snippet("bad", "bad", "x").copy(templates = List(101) { "x" })
        assertThrows(IllegalArgumentException::class.java) {
            repository.importAtomic(listOf(category), listOf(invalid), ImportConflictPolicy.REPLACE)
        }
        assertTrue(repository.categories().isEmpty())
        repository.close()
    }

    @Test fun jsonRoundTripOmitsPrivateSourceAndRejectsMaliciousDepth() {
        val repository = SqliteClipboardRepository(Files.createTempDirectory("clipboard-json").resolve("db").toFile(), cipher())
        repository.upsertCategory(ClipboardFolder("personal", "Personal", 0xff336699))
        repository.upsert(snippet("hello", ";hi", "Hello!").copy(categoryId = "personal", sourcePackage = "com.private", useCount = 99))
        val transfer = ClipboardTransfer(repository)
        val raw = transfer.export(ClipboardExportSettings(maxItems = 0, maxBytes = 0))
        assertFalse(raw.contains("com.private"))
        val document = transfer.parse(raw)
        assertEquals(";hi", document.items.single().shortcut)
        assertEquals(0, document.items.single().useCount)
        assertThrows(IllegalArgumentException::class.java) {
            transfer.parse("[".repeat(30) + "]".repeat(30))
        }
        repository.close()
    }

    private fun snippet(id: String, shortcut: String, text: String) = ClipboardItem(
        id = id, kind = ClipboardItemKind.SNIPPET, title = shortcut, text = text,
        templates = listOf(text), shortcut = shortcut, createdAt = 1,
    )

    private fun cipher() = AesGcmBlobCipher(SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES"))
}
