package helium314.keyboard.ai

import kotlin.test.*

class LocalAiProviderTest {
    private val local = LocalAiEngine()

    @Test fun localCapabilitiesAreHonest() {
        val report = local.capabilities()
        assertTrue(LocalCapability.TRANSLITERATION in report.available)
        assertTrue(AiActionKind.GRAMMAR in report.unavailableGenerativeActions)
        assertTrue(local.complete(AiActionKind.GRAMMAR, "bad grammar").isFailure)
    }

    @Test fun offlineToolsProduceDeterministicResults() {
        assertEquals("Privet", local.transliterateToLatin("Привет"))
        assertEquals("ru", local.identifyLanguage("Привет мир"))
        assertEquals("• One\n• Two", local.complete(AiActionKind.BULLETS, "One. Two").getOrThrow())
        assertContains(local.complete(AiActionKind.EXTRACT_ENTITIES, "Email me@example.org on 2026-07-12").getOrThrow(), "me@example.org")
    }

    @Test fun replyParserProducesSafeChips() {
        assertEquals(listOf("Sure", "No thanks", "Maybe"), AiReplyParser.chips("1. Sure\n- No thanks\n• Maybe"))
    }

    @Test fun replyParserAcceptsJsonArraysWithoutNestedObjects() {
        assertEquals(listOf("Sure", "No thanks"), AiReplyParser.parse("""["Sure","No thanks",{"ignored":true}]"""))
    }

    @Test fun endpointPolicyRequiresExplicitPrivateNetworkOptIn() {
        fun ollama(url: String, allow: Boolean) = AiConfig(AiProvider.OLLAMA, "model", url, "", allowLocalHttp = allow)
        assertNotNull(AiEndpointPolicy.validate(ollama("http://127.0.0.1:11434", false)))
        assertNull(AiEndpointPolicy.validate(ollama("http://127.0.0.1:11434", true)))
        assertNotNull(AiEndpointPolicy.validate(ollama("http://example.com", true)))
        assertNull(AiEndpointPolicy.validate(AiConfig(AiProvider.OPENAI_COMPATIBLE, "m", "https://example.com/v1", "k")))
    }

    @Test fun onlyTheInProcessLocalProviderCanRunWithoutTransmissionConsent() {
        val base = AiInvocationContext(true, false, false, false, false, "app", emptySet())
        assertFalse(AiInvocationPolicy.allowed(base))
        assertTrue(AiInvocationPolicy.allowed(base.copy(requiresRemoteConsent = false)))
    }

    @Test fun localProviderBypassesOnlyTransmissionConsent() {
        val local = AiInvocationContext(true, false, false, false, false, "app", emptySet(), requiresRemoteConsent = false)
        assertTrue(AiInvocationPolicy.allowed(local))
        assertFalse(AiInvocationPolicy.allowed(local.copy(password = true)))
        assertFalse(AiInvocationPolicy.allowed(local.copy(noLearning = true)))
        assertFalse(AiInvocationPolicy.allowed(local.copy(incognito = true)))
        assertFalse(AiInvocationPolicy.allowed(local.copy(deniedPackages = setOf("app"))))
        assertFalse(AiInvocationPolicy.allowed(local.copy(workProfile = true)))
        assertFalse(AiInvocationPolicy.allowed(local.copy(highRiskApp = true)))
    }

    @Test fun modelDiscoveryParsesProviderShapes() {
        val client = AiClient()
        assertEquals(listOf("a", "b"), client.parseModels(AiProvider.OPENAI, "{\"data\":[{\"id\":\"b\"},{\"id\":\"a\"}]}"))
        assertEquals(listOf("gemini-x"), client.parseModels(AiProvider.GEMINI, "{\"models\":[{\"name\":\"models/gemini-x\"}]}"))
        assertEquals(listOf("llama:latest"), client.parseModels(AiProvider.OLLAMA, "{\"models\":[{\"name\":\"llama:latest\"}]}"))
    }

    @Test fun fallbackNeverAddsCloudWithoutOptIn() {
        val localTarget = AiProviderTarget(AiProvider.LOCAL, "builtin", "local://heliboard")
        val cloud = AiProviderTarget(AiProvider.OPENAI, "m", "https://api.openai.com/v1")
        assertEquals(listOf(localTarget), AiFallbackPlanner.candidates(AiRoutingPolicy(localTarget, listOf(cloud))))
        assertEquals(listOf(localTarget, cloud), AiFallbackPlanner.candidates(AiRoutingPolicy(localTarget, listOf(cloud), true)))
    }

    @Test fun pricesAreNeverInvented() {
        assertNull(AiUsageEstimator.estimate("hello", 100).estimatedCost)
        assertNotNull(AiUsageEstimator.estimate("hello", 100, AiPriceMetadata(1.0, 2.0)).estimatedCost)
    }

    @Test fun manifestRequiresLicenseAndChecksum() {
        val valid = LocalModelManifest(id = "demo", displayName = "Demo", runtime = "onnx", capabilities = setOf("grammar"),
            sha256 = "a".repeat(64), sizeBytes = 10, license = "Apache-2.0", licenseUrl = "https://example.com/license")
        assertNull(LocalModelManifestValidator.error(valid))
        assertNotNull(LocalModelManifestValidator.error(valid.copy(sha256 = "bad")))
    }
}
