// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

enum class TriggerCleanupMode { KEEP, REMOVE_TRIGGER, REMOVE_SOURCE_AND_TRIGGER }

sealed interface AiPanelState {
    data object Hidden : AiPanelState
    data class Loading(val action: String) : AiPanelState
    data class Preview(val action: String, val original: String, val result: String) : AiPanelState
    data class Error(val message: String) : AiPanelState
    data object UndoAvailable : AiPanelState
}

sealed interface AiPanelEvent { data class Start(val action: String): AiPanelEvent; data class Success(val action: String, val original: String, val result: String): AiPanelEvent; data class Fail(val message: String): AiPanelEvent; data object Cancel: AiPanelEvent; data object Accepted: AiPanelEvent; data object SessionEnded: AiPanelEvent }
object AiPanelReducer {
    fun reduce(state: AiPanelState, event: AiPanelEvent): AiPanelState = when (event) {
        is AiPanelEvent.Start -> AiPanelState.Loading(event.action)
        is AiPanelEvent.Success -> if (state is AiPanelState.Loading) AiPanelState.Preview(event.action, event.original, event.result) else state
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
