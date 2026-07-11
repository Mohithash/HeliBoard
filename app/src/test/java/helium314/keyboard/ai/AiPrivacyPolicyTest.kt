// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import kotlin.test.*
import org.junit.Test

class AiPrivacyPolicyTest {
    private fun context() = AiInvocationContext(true, true, false, false, false, "com.example.notes", emptySet())

    @Test fun strictAllowlistBlocksEverythingElse() {
        assertFalse(AiInvocationPolicy.allowed(context().copy(appListMode = AiAppListMode.ALLOWLIST)))
        assertTrue(AiInvocationPolicy.allowed(context().copy(appListMode = AiAppListMode.ALLOWLIST, allowedPackages = setOf("com.example.notes"))))
        assertFalse(AiInvocationPolicy.allowed(context().copy(highRiskApp = true)))
        assertFalse(AiInvocationPolicy.allowed(context().copy(workProfile = true)))
    }

    @Test fun contextMinimizerSendsInvokedTextOnlyOnce() {
        assertEquals("hello", AiContextMinimizer.text(" \u0000hello ", 100))
        assertEquals("Correct grammar:", AiContextMinimizer.instruction("Correct grammar:\n{{text}}"))
        val preview = AiTransmissionPreview(AiExecutionLocation.CLOUD, "OPENAI", "hello")
        assertFalse(preview.retainedByKeyboard)
        assertEquals("hello", preview.exactText)
    }
}
