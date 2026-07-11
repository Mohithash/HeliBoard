package helium314.keyboard.ai

import kotlin.test.*

class AiUxStateTest {
    @Test fun panelLifecycle() {
        val loading = AiPanelReducer.reduce(AiPanelState.Hidden, AiPanelEvent.Start("Grammar"))
        assertIs<AiPanelState.Loading>(loading)
        val preview = AiPanelReducer.reduce(loading, AiPanelEvent.Success("Grammar", "bad", "good"))
        assertIs<AiPanelState.Preview>(preview)
        assertEquals(AiPanelState.UndoAvailable, AiPanelReducer.reduce(preview, AiPanelEvent.Accepted))
        assertEquals(AiPanelState.Hidden, AiPanelReducer.reduce(preview, AiPanelEvent.SessionEnded))
    }
    @Test fun cancellationAlwaysHidesThePanel() {
        assertEquals(AiPanelState.Hidden, AiPanelReducer.reduce(AiPanelState.Loading("Grammar"), AiPanelEvent.Cancel))
        assertEquals(
            AiPanelState.Hidden,
            AiPanelReducer.reduce(AiPanelState.Preview("Grammar", "bad", "good"), AiPanelEvent.Cancel),
        )
    }
    @Test fun cleanupPlansAreExplicit() {
        assertEquals(0, AiCleanupPlanner.deleteLength(TriggerCleanupMode.KEEP, 2, 12))
        assertEquals(2, AiCleanupPlanner.deleteLength(TriggerCleanupMode.REMOVE_TRIGGER, 2, 12))
        assertEquals(12, AiCleanupPlanner.deleteLength(TriggerCleanupMode.REMOVE_SOURCE_AND_TRIGGER, 2, 12))
    }
    @Test fun requestCarriesOutputCap() {
        val config = AiConfig(AiProvider.OPENAI, "model", "https://example.com", "key", maxOutputTokens = 123)
        assertTrue(AiClient().request(config, "instruction", "text").second.contains("\"max_tokens\":123"))
        val gemini = config.copy(provider = AiProvider.GEMINI)
        assertTrue(AiClient().request(gemini, "instruction", "text").second.contains("\"maxOutputTokens\":123"))
    }
    @Test fun configDiffCountsChanges() {
        fun config(provider: String) = PortableAiConfig(provider = provider, models = mapOf("OPENAI" to "m"), baseUrls = emptyMap(), enabled = false, consent = false, deniedPackages = "", commands = emptyList(), searches = emptyList(), appLaunches = emptyList())
        val diff = AiConfigTransfer.diff(config("OPENAI"), config("GEMINI").copy(models = mapOf("OPENAI" to "new"), enabled = true))
        assertTrue(diff.providerChanged)
        assertEquals(listOf("OPENAI"), diff.modelProvidersChanged)
        assertEquals(listOf("enabled"), diff.settingsChanged)
    }
    @Test fun configDiffReportsCollectionChanges() {
        fun command(trigger: String, prompt: String) = StoredPromptCommand(trigger, trigger, prompt)
        val base = PortableAiConfig(provider = "OPENAI", models = emptyMap(), baseUrls = emptyMap(), enabled = false,
            consent = false, deniedPackages = "", commands = listOf(command("@a", "old"), command("@gone", "x")),
            searches = emptyList(), appLaunches = emptyList())
        val diff = AiConfigTransfer.diff(base, base.copy(commands = listOf(command("@a", "new"), command("@new", "x"))))
        assertEquals(AiConfigTransfer.CollectionDiff(1, 1, 1), diff.commands)
    }
}
