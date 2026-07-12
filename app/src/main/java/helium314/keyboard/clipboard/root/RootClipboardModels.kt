// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import kotlinx.serialization.Serializable

@Serializable
enum class ClipboardCategory { TEXT, URL, EMAIL, PHONE, ADDRESS, CODE }

@Serializable
data class SecureClipboardEntry(
    val id: String,
    val createdAt: Long,
    val sourcePackage: String?,
    val category: ClipboardCategory,
    val text: String,
)

data class ClipboardStoreLimits(
    val retentionHours: Int = 24,
    val maxItems: Int = 100,
    val maxTotalBytes: Int = 256 * 1024,
    val maxItemChars: Int = 4_000,
) {
    fun normalized() = ClipboardStoreLimits(
        retentionHours.coerceIn(0, 24 * 30),
        if (maxItems == 0) 0 else maxItems.coerceIn(1, 500),
        if (maxTotalBytes == 0) 0 else maxTotalBytes.coerceIn(16 * 1024, 4 * 1024 * 1024),
        maxItemChars.coerceIn(32, 20_000),
    )
}

enum class StoreResult { INSERTED, UPDATED_DUPLICATE, REJECTED_EMPTY, REJECTED_TOO_LARGE }

object ClipboardCategorizer {
    private val url = Regex("(?i)^(https?://|www\\.)\\S+$")
    private val email = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val phone = Regex("^\\+?[0-9 ()-]{7,22}$")
    private val address = Regex("(?i)\\b(street|st\\.?|road|rd\\.?|avenue|ave\\.?|lane|ln\\.?|boulevard|blvd\\.?|drive|dr\\.?|pin|zip)\\b")
    private val code = Regex("[{};]|(=>)|(^|\\s)(class|fun|def|const|val|var|SELECT|INSERT)(\\s|$)")

    fun category(text: String) = when {
        url.matches(text.trim()) -> ClipboardCategory.URL
        email.matches(text.trim()) -> ClipboardCategory.EMAIL
        phone.matches(text.trim()) -> ClipboardCategory.PHONE
        address.containsMatchIn(text) -> ClipboardCategory.ADDRESS
        code.containsMatchIn(text) -> ClipboardCategory.CODE
        else -> ClipboardCategory.TEXT
    }
}
