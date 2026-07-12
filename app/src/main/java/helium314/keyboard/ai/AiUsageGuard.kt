// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import androidx.core.content.edit
import java.util.Calendar

data class AiUsageLimits(val maxInputChars: Int = 4000, val maxOutputTokens: Int = 512, val timeoutSeconds: Int = 45, val dailyCap: Int = 50) {
    fun normalized() = AiUsageLimits(
        maxInputChars.coerceIn(100, 20_000),
        maxOutputTokens.coerceIn(16, 4096),
        timeoutSeconds.coerceIn(5, 120),
        dailyCap.coerceIn(0, 1000),
    )
}

class AiUsageGuard(context: Context) {
    private val prefs = context.getSharedPreferences("ai_usage_local", Context.MODE_PRIVATE)
    @Synchronized fun checkAndRecord(inputLength: Int, limits: AiUsageLimits): AiUsageRejection? {
        return checkAndRecord(inputLength, limits, "global")
    }
    @Synchronized fun checkAndRecord(inputLength: Int, limits: AiUsageLimits, providerId: String): AiUsageRejection? {
        val safe = limits.normalized()
        if (inputLength > safe.maxInputChars) return AiUsageRejection.INPUT_TOO_LONG
        val calendar = Calendar.getInstance()
        val today = "${calendar.get(Calendar.YEAR)}-${calendar.get(Calendar.DAY_OF_YEAR)}"
        val safeId = providerId.lowercase().replace(Regex("[^a-z0-9_.-]"), "_")
        val saved = prefs.getString("date_$safeId", "")
        val count = if (saved == today) prefs.getInt("count_$safeId", 0) else 0
        if (safe.dailyCap > 0 && count >= safe.dailyCap) return AiUsageRejection.DAILY_CAP_REACHED
        prefs.edit { putString("date_$safeId", today); putInt("count_$safeId", count + 1) }
        return null
    }

    /** Content-free counters for the local dashboard. */
    @Synchronized fun todayCounts(providerIds: Collection<String>): Map<String, Int> {
        val calendar = Calendar.getInstance()
        val today = "${calendar.get(Calendar.YEAR)}-${calendar.get(Calendar.DAY_OF_YEAR)}"
        return providerIds.associateWith { providerId ->
            val safeId = providerId.lowercase().replace(Regex("[^a-z0-9_.-]"), "_")
            if (prefs.getString("date_$safeId", "") == today) prefs.getInt("count_$safeId", 0) else 0
        }
    }
}

enum class AiUsageRejection { INPUT_TOO_LONG, DAILY_CAP_REACHED }
