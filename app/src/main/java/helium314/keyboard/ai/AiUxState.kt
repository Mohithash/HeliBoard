// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

enum class TriggerCleanupMode { KEEP, REMOVE_TRIGGER, REMOVE_SOURCE_AND_TRIGGER }

sealed interface AiPanelState {
    data object Hidden : AiPanelState
    data class Loading(val action: String, val location: AiExecutionLocation = AiExecutionLocation.CLOUD) : AiPanelState
    data class Streaming(val action: String, val partial: String, val location: AiExecutionLocation) : AiPanelState
    data class Preview(
        val action: String,
        val original: String,
        val result: String,
        val location: AiExecutionLocation = AiExecutionLocation.CLOUD,
        val candidates: List<String> = emptyList(),
    ) : AiPanelState
    data class Error(val message: String, val canRetry: Boolean = true) : AiPanelState
    data object UndoAvailable : AiPanelState
}

sealed interface AiPanelEvent {
    data class Start(val action: String, val location: AiExecutionLocation = AiExecutionLocation.CLOUD): AiPanelEvent
    data class Delta(val action: String, val partial: String, val location: AiExecutionLocation): AiPanelEvent
    data class Success(
        val action: String,
        val original: String,
        val result: String,
        val location: AiExecutionLocation = AiExecutionLocation.CLOUD,
        val candidates: List<String> = emptyList(),
    ): AiPanelEvent
    data class Fail(val message: String): AiPanelEvent
    data object Cancel: AiPanelEvent
    data object Accepted: AiPanelEvent
    data object SessionEnded: AiPanelEvent
}
object AiPanelReducer {
    fun reduce(state: AiPanelState, event: AiPanelEvent): AiPanelState = when (event) {
        is AiPanelEvent.Start -> AiPanelState.Loading(event.action, event.location)
        is AiPanelEvent.Delta -> if (state is AiPanelState.Loading || state is AiPanelState.Streaming)
            AiPanelState.Streaming(event.action, event.partial, event.location) else state
        is AiPanelEvent.Success -> if (state is AiPanelState.Loading || state is AiPanelState.Streaming)
            AiPanelState.Preview(event.action, event.original, event.result, event.location, event.candidates) else state
        is AiPanelEvent.Fail -> AiPanelState.Error(event.message)
        AiPanelEvent.Accepted -> if (state is AiPanelState.Preview) AiPanelState.UndoAvailable else state
        AiPanelEvent.Cancel, AiPanelEvent.SessionEnded -> AiPanelState.Hidden
    }
}

object AiCleanupPlanner {
    fun deleteLength(mode: TriggerCleanupMode, triggerLength: Int, sourceAndTriggerLength: Int) = when (mode) {
        TriggerCleanupMode.KEEP -> 0
        TriggerCleanupMode.REMOVE_TRIGGER -> triggerLength
        TriggerCleanupMode.REMOVE_SOURCE_AND_TRIGGER -> sourceAndTriggerLength
    }
}
