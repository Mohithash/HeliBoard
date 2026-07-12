// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import java.net.InetAddress
import java.net.URI
import kotlin.math.ceil

enum class AiProfile { FAST, CHEAP, PRIVATE, BEST }

object AiLocationClassifier {
    fun classify(config: AiConfig): AiExecutionLocation {
        if (config.provider == AiProvider.LOCAL) return AiExecutionLocation.LOCAL
        val host = runCatching { URI(config.baseUrl).host }.getOrNull()
        return if (!config.provider.isCloud && AiEndpointPolicy.isLocalHost(host)) AiExecutionLocation.LAN else AiExecutionLocation.CLOUD
    }
}

data class AiProviderTarget(val provider: AiProvider, val model: String, val baseUrl: String)

object AiProfilePlanner {
    fun order(profile: AiProfile, configured: List<AiProviderTarget>): List<AiProviderTarget> {
        val local = configured.filter { !it.provider.isCloud }
        val cloud = configured.filter { it.provider.isCloud }
        return when (profile) {
            AiProfile.PRIVATE -> local
            AiProfile.FAST -> local + cloud
            AiProfile.CHEAP -> cloud + local // actual price ordering requires user-supplied price metadata
            AiProfile.BEST -> cloud + local // order is user-controlled; quality is not guessed
        }
    }
}

data class AiRoutingPolicy(
    val primary: AiProviderTarget,
    val fallbacks: List<AiProviderTarget> = emptyList(),
    val allowCloudFallback: Boolean = false,
)

object AiFallbackPlanner {
    fun candidates(policy: AiRoutingPolicy): List<AiProviderTarget> = buildList {
        add(policy.primary)
        policy.fallbacks.filterTo(this) { policy.allowCloudFallback || !it.provider.isCloud }
    }.distinctBy { it.provider to it.baseUrl }
}

object AiRuntimeRouting {
    /** Applies a profile without guessing price, quality or speed. Those orders are supplied by
     * the user. Local-to-cloud escalation is omitted until separately confirmed for this action. */
    fun route(
        profile: AiProfile,
        configured: List<AiProviderTarget>,
        preferredOrder: List<AiProvider>,
        fallbackEnabled: Boolean,
        cloudEscalationConfirmed: Boolean,
    ): List<AiProviderTarget> {
        if (configured.isEmpty()) return emptyList()
        val ranked = configured.sortedBy { target -> preferredOrder.indexOf(target.provider).let { if (it < 0) Int.MAX_VALUE else it } }
        val profiled = when (profile) {
            AiProfile.PRIVATE -> ranked.filter { !it.provider.isCloud }
            AiProfile.FAST, AiProfile.CHEAP, AiProfile.BEST -> ranked
        }
        val first = profiled.firstOrNull() ?: return emptyList()
        if (!fallbackEnabled) return listOf(first)
        return profiled.filter { candidate ->
            cloudEscalationConfirmed || first.provider.isCloud || !candidate.provider.isCloud
        }.distinctBy { it.provider to it.baseUrl }
    }
}

data class AiProviderCap(val dailyRequests: Int = 0) {
    fun normalized() = copy(dailyRequests = dailyRequests.coerceIn(0, 1000))
}

data class AiTokenEstimate(val inputTokens: Int, val maxOutputTokens: Int, val estimatedCost: Double?, val currency: String?)
data class AiPriceMetadata(val inputPerMillion: Double, val outputPerMillion: Double, val currency: String = "USD")

object AiUsageEstimator {
    /** Conservative display estimate; providers perform authoritative tokenization/billing. */
    fun estimate(text: String, maxOutputTokens: Int, price: AiPriceMetadata? = null): AiTokenEstimate {
        val input = ceil(text.length / 3.5).toInt().coerceAtLeast(1)
        val cost = price?.let { input / 1_000_000.0 * it.inputPerMillion + maxOutputTokens / 1_000_000.0 * it.outputPerMillion }
        return AiTokenEstimate(input, maxOutputTokens, cost, price?.currency)
    }
}

enum class AiDiffKind { SAME, INSERT, DELETE }
data class AiDiffSpan(val text: String, val kind: AiDiffKind)

object AiTextDiff {
    const val DEFAULT_LARGE_TEXT_LIMIT = 4_000

    /** Word/line LCS diff. Large inputs deliberately fall back to whole-text spans to bound
     * memory and keep the IME main process responsive. */
    fun calculate(original: String, result: String, limit: Int = DEFAULT_LARGE_TEXT_LIMIT): List<AiDiffSpan> {
        if (original == result) return listOf(AiDiffSpan(original, AiDiffKind.SAME))
        if (original.length + result.length > limit) return listOf(
            AiDiffSpan(original, AiDiffKind.DELETE), AiDiffSpan(result, AiDiffKind.INSERT),
        )
        val byLine = original.contains('\n') || result.contains('\n')
        val a = tokenize(original, byLine)
        val b = tokenize(result, byLine)
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        val output = mutableListOf<AiDiffSpan>()
        fun add(text: String, kind: AiDiffKind) {
            if (text.isEmpty()) return
            val last = output.lastOrNull()
            if (last?.kind == kind) output[output.lastIndex] = last.copy(text = last.text + text)
            else output += AiDiffSpan(text, kind)
        }
        var i = 0; var j = 0
        while (i < a.size || j < b.size) when {
            i < a.size && j < b.size && a[i] == b[j] -> { add(a[i++], AiDiffKind.SAME); j++ }
            j < b.size && (i == a.size || dp[i][j + 1] >= dp[i + 1][j]) -> add(b[j++], AiDiffKind.INSERT)
            else -> add(a[i++], AiDiffKind.DELETE)
        }
        return output
    }

    private fun tokenize(value: String, byLine: Boolean): List<String> =
        if (byLine) Regex(".*(?:\\n|$)").findAll(value).map { it.value }.filter(String::isNotEmpty).toList()
        else Regex("\\s+|[^\\s]+").findAll(value).map { it.value }.toList()
}

object AiEndpointPolicy {
    fun validate(config: AiConfig): String? {
        if (config.provider == AiProvider.LOCAL) return null
        val uri = runCatching { URI(config.baseUrl) }.getOrNull() ?: return "Invalid provider URL"
        if (uri.scheme == "https") return null
        if (config.provider != AiProvider.OLLAMA || uri.scheme != "http") return "Only HTTPS provider URLs are allowed"
        if (!config.allowLocalHttp) return "Enable local HTTP explicitly before connecting to Ollama"
        if (!isLocalHost(uri.host)) return "Ollama HTTP is limited to loopback or private-network addresses"
        return null
    }

    internal fun isLocalHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        if (host.equals("localhost", true) || host.endsWith(".local", true)) return true
        return runCatching {
            InetAddress.getAllByName(host).all { address ->
                address.isAnyLocalAddress || address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress
            }
        }.getOrDefault(false)
    }
}

data class PinnedAiCommand(val trigger: String, val position: Int)

object AiCommandPins {
    fun normalize(pins: List<PinnedAiCommand>, commands: List<StoredPromptCommand>, max: Int = 6): List<PinnedAiCommand> {
        val enabled = commands.filter { it.enabled }.map { it.trigger }.toSet()
        return pins.filter { it.trigger in enabled }.distinctBy { it.trigger }.sortedBy { it.position }
            .take(max.coerceIn(1, 12)).mapIndexed { index, pin -> pin.copy(position = index) }
    }
}
