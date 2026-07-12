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
    @Test fun streamingTransitionsPreserveLocationAndPreviewCandidates() {
        val loading = AiPanelReducer.reduce(AiPanelState.Hidden, AiPanelEvent.Start("Reply", AiExecutionLocation.LAN))
        val streaming = AiPanelReducer.reduce(loading, AiPanelEvent.Delta("Reply", "typing", AiExecutionLocation.LAN))
        assertEquals(AiPanelState.Streaming("Reply", "typing", AiExecutionLocation.LAN), streaming)
        val preview = AiPanelReducer.reduce(streaming, AiPanelEvent.Success("Reply", "hi", "yes", AiExecutionLocation.LAN, listOf("yes")))
        assertEquals(AiPanelState.Preview("Reply", "hi", "yes", AiExecutionLocation.LAN, listOf("yes")), preview)
    }
    @Test fun textDiffMarksInsertionsAndDeletes() {
        val diff = AiTextDiff.calculate("bad text", "good text")
        assertTrue(diff.any { it.kind == AiDiffKind.DELETE && it.text.contains("bad") })
        assertTrue(diff.any { it.kind == AiDiffKind.INSERT && it.text.contains("good") })
        assertTrue(diff.any { it.kind == AiDiffKind.SAME && it.text.contains(" text") })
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
