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
}
