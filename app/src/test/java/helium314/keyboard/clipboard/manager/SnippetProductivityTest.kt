// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import helium314.keyboard.clipboard.root.AesGcmBlobCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class SnippetProductivityTest {
    @Test fun formSchemaAndFillApplyDefaultsAndValidationWithoutPersistingAnswers() {
        val fields = listOf(
            SnippetFormField("name", "Name", required = true, defaultValue = "Sam"),
            SnippetFormField("qty", "Quantity", SnippetFieldType.NUMBER, minNumber = 1.0, maxNumber = 5.0),
            SnippetFormField("tier", "Tier", SnippetFieldType.CHOICE, choices = listOf("Free", "Pro"), defaultValue = "Free"),
            SnippetFormField("ok", "Approved", SnippetFieldType.CHECKBOX, defaultValue = "false"),
        )

        assertTrue(SnippetFormValidator.validateSchema(fields).isEmpty())

        val valid = SnippetFormValidator.fill(fields, mapOf("qty" to "3", "ok" to "true"))
        assertTrue(valid.valid)
        assertEquals(mapOf("name" to "Sam", "qty" to "3", "tier" to "Free", "ok" to "true"), valid.values)

        val invalid = SnippetFormValidator.fill(fields, mapOf("name" to "", "qty" to "6", "tier" to "Other"))
        assertFalse(invalid.valid)
        assertEquals("Required", invalid.errors["name"])
        assertEquals("Must be at most 5.0", invalid.errors["qty"])
        assertEquals("Choose one of the listed values", invalid.errors["tier"])
    }

    @Test fun formSchemaRejectsDuplicateIdsInvalidDefaultsAndOversizedChoiceLists() {
        val duplicate = listOf(
            SnippetFormField("Name", "Name"),
            SnippetFormField("name", "Duplicate"),
            SnippetFormField("choice", "Choice", SnippetFieldType.CHOICE, choices = List(51) { "v$it" }),
            SnippetFormField("date", "Date", SnippetFieldType.DATE, defaultValue = "tomorrow"),
        )

        val errors = SnippetFormValidator.validateSchema(duplicate).joinToString("\n")
        assertTrue(errors.contains("unique"))
        assertTrue(errors.contains("Choice fields"))
        assertTrue(errors.contains("Default"))
    }

    @Test fun safeCalculatorEvaluatesDeterministicallyAndRejectsUnsafeInputs() {
        val calculator = SafeCalculator()

        assertEquals("15.5", calculator.evaluate("(2 + 3) * 4 - 9 / 2"))
        assertEquals("512", calculator.evaluate("2^3^2"))

        assertThrows(IllegalArgumentException::class.java) { calculator.evaluate("1 / 0") }
        assertThrows(IllegalArgumentException::class.java) { calculator.evaluate("2^101") }
        assertThrows(IllegalArgumentException::class.java) { calculator.evaluate("sqrt(4)") }
        assertThrows(IllegalArgumentException::class.java) { calculator.evaluate(List(129) { "1" }.joinToString("+")) }
    }

    @Test fun richTemplateVariablesResolveDatesCalculatorFieldsAndExplicitPrivateValuesOnly() {
        val context = TemplateResolutionContext(
            fields = mapOf("first" to "Ada"),
            explicitClipboardText = "approved clip",
            explicitContactText = "Grace <grace@example.test>",
        )

        assertEquals("Ada", RichTemplateVariables.resolve("field:first", context, DATE, TIME))
        assertEquals("4", RichTemplateVariables.resolve("calc:2+2", context, DATE, TIME))
        assertEquals("2026/07/12", RichTemplateVariables.resolve("datefmt:yyyy/MM/dd", context, DATE, TIME))
        assertEquals("09:05", RichTemplateVariables.resolve("timefmt:HH:mm", context, DATE, TIME))
        assertEquals("2026-07-12 09:05", RichTemplateVariables.resolve("datetime:yyyy-MM-dd HH:mm", context, DATE, TIME))
        assertEquals("2026-07-11 – 2026-07-13", RichTemplateVariables.resolve("daterange:-1d..+1d", context, DATE, TIME))
        assertEquals("approved clip", RichTemplateVariables.resolve("clipboard", context, DATE, TIME))
        assertEquals("Grace <grace@example.test>", RichTemplateVariables.resolve("contact", context, DATE, TIME))

        assertThrows(IllegalStateException::class.java) {
            RichTemplateVariables.resolve("clipboard", TemplateResolutionContext(), DATE, TIME)
        }
        assertThrows(IllegalStateException::class.java) {
            RichTemplateVariables.resolve("contact", TemplateResolutionContext(), DATE, TIME)
        }
        assertFalse(ContactPrivacyBoundary.mayResolve(userInitiated = true, permissionGranted = false, previewAccepted = true))
        assertTrue(ContactPrivacyBoundary.mayResolve(userInitiated = true, permissionGranted = true, previewAccepted = true))
    }

    @Test fun resolverPassesContextThroughNestedSnippets() {
        val nested = snippet("nested", "sig", "Regards, ${'$'}{field:name}${'$'}{cursor}")
        val resolver = TemplateResolver(snippetLookup = { if (it == "sig") nested else null }, date = { DATE }, time = { TIME })

        val result = resolver.resolve(
            "Hello ${'$'}{field:name}\n${'$'}{snippet:sig}",
            TemplateResolutionContext(fields = mapOf("name" to "Ada")),
        )

        assertEquals("Hello Ada\nRegards, Ada", result.text)
        assertEquals(result.text.length, result.cursor)
    }

    @Test fun csvParserHandlesEscapesMappingPreviewLimitsAndDuplicateWarnings() {
        val raw = """
            shortcut,text,title,folder,tags,color,alternatives
            ;addr,"Line ""one"", apt",Address,Personal,"mail;work",#336699,"Line two|||Line three"
            bad shortcut,Skipped,Invalid,Personal,,,
            ;addr2,Second,Second,Work,work,not-a-color,
        """.trimIndent()

        val table = ClipboardCsvImporter.parse(raw)
        val mapping = ClipboardCsvImporter.guess(table)
        val draft = ClipboardCsvImporter.convert(table, mapping, now = 100)

        assertEquals(2, draft.items.size)
        assertEquals(listOf(3), draft.rejectedRows)
        assertEquals(setOf("Personal", "Work"), draft.categories.mapTo(mutableSetOf()) { it.name })
        assertEquals("Line \"one\", apt", draft.items.first().text)
        assertEquals(listOf("Line \"one\", apt", "Line two", "Line three"), draft.items.first().templates)
        assertEquals(setOf("mail", "work"), draft.items.first().tags)
        assertTrue(draft.warnings.any { it.contains("ignored invalid color") })
        assertThrows(IllegalArgumentException::class.java) {
            ClipboardCsvImporter.parse("a,b\n" + "x".repeat(ClipboardCsvImporter.MAX_CELL_CHARS + 1))
        }
    }

    @Test fun csvImportUsesRepositoryAtomicPreflightAndDoesNotLeavePartialRows() {
        val repository = repository()
        val category = ClipboardFolder("folder", "Folder", 0xff000000)
        val valid = snippet("one", ";one", "One").copy(categoryId = "folder")
        val invalid = snippet("two", ";two", "Two").copy(formFields = listOf(SnippetFormField("bad id", "Bad")))
        val draft = CsvImportDraft(listOf(category), listOf(valid, invalid), rejectedRows = emptyList(), warnings = emptyList())

        assertThrows(IllegalArgumentException::class.java) {
            ClipboardCsvImporter.importAtomic(repository, draft, ImportConflictPolicy.REPLACE)
        }

        assertTrue(repository.categories().isEmpty())
        assertNull(repository.get("one"))
        repository.close()
    }

    @Test fun browserFiltersByFolderTagColorFavoriteRecentAndSuggestsShortcutChips() {
        val repository = repository()
        repository.upsertCategory(ClipboardFolder("work", "Work", 0xff336699))
        repository.upsert(snippet("work", ";work", "Work email").copy(
            categoryId = "work", tags = setOf("mail", "team"), color = 0xff336699, favorite = true, useCount = 2, updatedAt = 20,
        ))
        repository.upsert(snippet("home", ";home", "Home address").copy(
            tags = setOf("home"), color = 0xff112233, useCount = 9, updatedAt = 10,
        ))
        repository.upsert(snippet("other", ";other", "Other").copy(state = ClipboardItemState.ARCHIVED, updatedAt = 30))

        assertEquals(listOf("work"), SnippetBrowser.load(repository, SnippetBrowserFilter(categoryId = "work")).map { it.id })
        assertEquals(listOf("work"), SnippetBrowser.load(repository, SnippetBrowserFilter(tags = setOf("mail"))).map { it.id })
        assertEquals(listOf("work"), SnippetBrowser.load(repository, SnippetBrowserFilter(color = 0xff336699)).map { it.id })
        assertEquals(listOf("work"), SnippetBrowser.load(repository, SnippetBrowserFilter(favoritesOnly = true)).map { it.id })
        assertEquals(listOf("work"), SnippetBrowser.shortcutSuggestions(
            SnippetBrowser.load(repository, SnippetBrowserFilter(query = ";w")),
            "please ;w",
        ).map { it.id })

        val recent = SnippetBrowser.load(repository, SnippetBrowserFilter(recentOnly = true)).map { it.id }
        assertEquals(listOf("work", "home"), recent)
        repository.close()
    }

    @Test fun shortcutCollisionRegistryReportsCrossFeatureConflicts() {
        val entries = mapOf(
            ShortcutOwner.SNIPPET to listOf(";mail", ";date"),
            ShortcutOwner.AI to listOf(";summarize"),
            ShortcutOwner.SEARCH to listOf(";MAIL"),
            ShortcutOwner.APP to listOf(";open"),
        )

        val collisions = ShortcutCollisionRegistry.collisions(entries)
        assertEquals(listOf(ShortcutCollision(";mail", setOf(ShortcutOwner.SNIPPET, ShortcutOwner.SEARCH))), collisions)
        assertNotNull(ShortcutCollisionRegistry.error(";mail", ShortcutOwner.SNIPPET, entries))
        assertNull(ShortcutCollisionRegistry.error(";date", ShortcutOwner.SNIPPET, entries))
    }

    private fun repository() = SqliteClipboardRepository(
        Files.createTempDirectory("snippet-productivity").resolve("clipboard.db").toFile(),
        AesGcmBlobCipher(SecretKeySpec(ByteArray(32) { (it + 19).toByte() }, "AES")),
    )

    private fun snippet(id: String, shortcut: String, text: String) = ClipboardItem(
        id = id,
        kind = ClipboardItemKind.SNIPPET,
        title = shortcut,
        text = text,
        templates = listOf(text),
        shortcut = shortcut,
        createdAt = 1,
        updatedAt = 1,
    )

    private companion object {
        val DATE: LocalDate = LocalDate.of(2026, 7, 12)
        val TIME: LocalTime = LocalTime.of(9, 5)
    }
}
