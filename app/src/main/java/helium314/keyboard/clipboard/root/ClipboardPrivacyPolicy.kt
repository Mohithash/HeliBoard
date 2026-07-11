// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

data class ForegroundAppContext(
    val packageName: String?,
    val userId: Int?,
    val currentUserId: Int?,
    val passwordField: Boolean = false,
    val incognito: Boolean = false,
    val noLearning: Boolean = false,
)

enum class CaptureRejection { UNKNOWN_APP, UNKNOWN_USER, WORK_PROFILE, SENSITIVE_FIELD, HIGH_RISK_APP, SENSITIVE_CONTENT }

object ClipboardPrivacyPolicy {
    private val highRiskPackageTokens = setOf(
        "bank", "banking", "authenticator", "authy", "keepass", "bitwarden", "onepassword",
        "lastpass", "password", "wallet", "payment", "payments", "gpay", "phonepe", "paytm",
    )
    private val sensitivePatterns = listOf(
        Regex("-----BEGIN (RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----"),
        Regex("(?i)\\b(password|passwd|passcode|secret|api[_ -]?key|access[_ -]?token|refresh[_ -]?token)\\s*[:=]\\s*\\S+"),
        Regex("\\b(?:\\d[ -]*?){13,19}\\b"),
        Regex("(?i)\\b(?:otp|verification code|security code)\\D{0,12}\\d{4,8}\\b"),
        Regex("\\b\\d{3}-\\d{2}-\\d{4}\\b"),
    )

    fun rejection(context: ForegroundAppContext, text: String): CaptureRejection? {
        val pkg = context.packageName?.lowercase()?.takeIf(String::isNotBlank) ?: return CaptureRejection.UNKNOWN_APP
        if (context.userId == null || context.currentUserId == null) return CaptureRejection.UNKNOWN_USER
        if (context.userId != context.currentUserId)
            return CaptureRejection.WORK_PROFILE
        if (context.passwordField || context.incognito || context.noLearning) return CaptureRejection.SENSITIVE_FIELD
        if (highRiskPackageTokens.any { it in pkg }) return CaptureRejection.HIGH_RISK_APP
        if (sensitivePatterns.any { it.containsMatchIn(text) }) return CaptureRejection.SENSITIVE_CONTENT
        return null
    }
}
