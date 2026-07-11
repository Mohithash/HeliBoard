package helium314.keyboard.ai

import kotlin.test.*

class AiSafetyTest {
    private fun context() = AiInvocationContext(true, true, false, false, false, "app", emptySet())
    @Test fun normalFieldAllowed() = assertTrue(AiInvocationPolicy.allowed(context()))
    @Test fun passwordBlocked() = assertFalse(AiInvocationPolicy.allowed(context().copy(password = true)))
    @Test fun incognitoBlocked() = assertFalse(AiInvocationPolicy.allowed(context().copy(incognito = true)))
    @Test fun noLearningBlocked() = assertFalse(AiInvocationPolicy.allowed(context().copy(noLearning = true)))
    @Test fun deniedPackageBlocked() = assertFalse(AiInvocationPolicy.allowed(context().copy(deniedPackages = setOf("app"))))
    @Test fun staleEditorRejected() {
        val snapshot = EditorSnapshot("hello@@", 7, 7)
        assertTrue(AiEditorTransaction.isCurrent(snapshot, "hello@@", 7, 7))
        assertFalse(AiEditorTransaction.isCurrent(snapshot, "changed", 7, 7))
        assertFalse(AiEditorTransaction.isCurrent(snapshot, "hello@@", 6, 6))
    }
    @Test fun duplicateTriggerRejected() {
        val first = StoredPromptCommand("One", "@@", "Prompt")
        val duplicate = StoredPromptCommand("Two", "@@", "Prompt")
        assertEquals("Trigger must be unique", AiCommandValidator.error(first, listOf(first, duplicate)))
    }
    @Test fun commandCrud() {
        val one = StoredPromptCommand("One", "@one", "{{text}}")
        val added = AiCommandCrud.add(emptyList(), one)
        assertEquals(one, added.single())
        val updated = AiCommandCrud.update(added, 0, one.copy(name = "Updated"))
        assertEquals("Updated", updated.single().name)
        assertTrue(AiCommandCrud.delete(updated, 0).isEmpty())
        assertTrue(AiCommandCrud.defaults().any { it.trigger == "@@" })
    }
    @Test fun undoRequiresUnchangedReplacementAndCursor() {
        val undo = AiUndoRecord("bad@@", "good", 10)
        assertTrue(AiUndoPolicy.valid(undo, "prefixgood", 10, 10))
        assertFalse(AiUndoPolicy.valid(undo, "prefixchanged", 10, 10))
        assertFalse(AiUndoPolicy.valid(undo, "prefixgood", 9, 9))
    }
}
