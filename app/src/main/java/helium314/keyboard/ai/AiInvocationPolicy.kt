// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

data class AiInvocationContext(
    val enabled: Boolean, val consent: Boolean, val password: Boolean, val noLearning: Boolean,
    val incognito: Boolean, val packageName: String?, val deniedPackages: Set<String>,
)

object AiInvocationPolicy {
    fun allowed(context: AiInvocationContext) = context.enabled && context.consent && !context.password &&
        !context.noLearning && !context.incognito && context.packageName !in context.deniedPackages
}

data class EditorSnapshot(val beforeCursor: String, val selectionStart: Int, val selectionEnd: Int)
object AiEditorTransaction {
    fun isCurrent(snapshot: EditorSnapshot, beforeCursor: String?, selectionStart: Int, selectionEnd: Int) =
        beforeCursor == snapshot.beforeCursor && selectionStart == snapshot.selectionStart && selectionEnd == snapshot.selectionEnd
}
