// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import java.net.InetAddress
import java.net.URI
import kotlin.math.ceil

enum class AiProfile { FAST, CHEAP, PRIVATE, BEST }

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
