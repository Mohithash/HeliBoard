// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

data class AiInvocationContext(
    val enabled: Boolean, val consent: Boolean, val password: Boolean, val noLearning: Boolean,
    val incognito: Boolean, val packageName: String?, val deniedPackages: Set<String>,
    val requiresRemoteConsent: Boolean = true,
    val appListMode: AiAppListMode = AiAppListMode.DENYLIST,
    val allowedPackages: Set<String> = emptySet(),
    val workProfile: Boolean = false,
    val highRiskApp: Boolean = false,
)

enum class AiAppListMode { DENYLIST, ALLOWLIST }

object AiInvocationPolicy {
    private val highRiskTokens = setOf("bank", "banking", "authenticator", "authy", "password", "keepass", "bitwarden", "wallet", "payment", "gpay", "phonepe", "paytm")

    fun allowed(context: AiInvocationContext) = context.enabled && (!context.requiresRemoteConsent || context.consent) && !context.password &&
        !context.noLearning && !context.incognito && !context.workProfile && !context.highRiskApp &&
        when (context.appListMode) {
            AiAppListMode.DENYLIST -> context.packageName !in context.deniedPackages
            AiAppListMode.ALLOWLIST -> context.packageName != null && context.packageName in context.allowedPackages
        }

    fun isHighRiskPackage(packageName: String?) = packageName?.lowercase()?.let { value -> highRiskTokens.any { it in value } } == true
}

enum class AiExecutionLocation { LOCAL, LAN, CLOUD }

data class AiTransmissionPreview(
    val location: AiExecutionLocation,
    val provider: String,
    val exactText: String,
    val retainedByKeyboard: Boolean = false,
)

/** The keyboard sends only the invoked span and never persists prompts or provider results. */
object AiContextMinimizer {
    fun text(invokedText: String, maxChars: Int): String = invokedText.replace("\u0000", "").trim().take(maxChars)
    fun instruction(template: String): String = template.replace("{{text}}", "").trim()
}

data class EditorSnapshot(val beforeCursor: String, val selectionStart: Int, val selectionEnd: Int)
object AiEditorTransaction {
    fun isCurrent(snapshot: EditorSnapshot, beforeCursor: String?, selectionStart: Int, selectionEnd: Int) =
        beforeCursor == snapshot.beforeCursor && selectionStart == snapshot.selectionStart && selectionEnd == snapshot.selectionEnd
}

data class AiUndoRecord(val original: String, val replacement: String, val selectionStartAfter: Int)
object AiUndoPolicy {
    fun valid(record: AiUndoRecord, textBeforeCursor: String?, selectionStart: Int, selectionEnd: Int) =
        textBeforeCursor?.endsWith(record.replacement) == true && selectionStart == record.selectionStartAfter && selectionEnd == selectionStart
}
