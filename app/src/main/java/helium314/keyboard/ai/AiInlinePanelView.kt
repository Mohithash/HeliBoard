// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import helium314.keyboard.latin.R

/** Compact keyboard-native AI surface hosted by SuggestionStripView. No prompt/result is retained
 * by this view after [clearSensitive] or detachment. */
class AiInlinePanelView(context: Context) : HorizontalScrollView(context) {
    interface Actions {
        fun stop()
        fun accept(value: String? = null)
        fun retry()
        fun cancel()
        fun undo()
        fun followUp(kind: AiFollowUp)
        fun runCommand(command: PromptCommand)
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), 0, dp(4), 0)
    }
    private var actions: Actions? = null

    init {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    fun bind(state: AiPanelState, actions: Actions) {
        this.actions = actions
        row.removeAllViews()
        when (state) {
            AiPanelState.Hidden -> Unit
            is AiPanelState.Loading -> {
                row.addView(ProgressBar(context).apply { contentDescription = context.getString(R.string.ai_inline_loading) }, square())
                badge(state.location)
                label(state.action)
                button(R.string.ai_stop, actions::stop)
                button(R.string.ai_cancel, actions::cancel)
            }
            is AiPanelState.Streaming -> {
                badge(state.location)
                label(state.partial.takeLast(MAX_VISIBLE_CHARS).ifBlank { state.action })
                button(R.string.ai_stop, actions::stop)
                button(R.string.ai_cancel, actions::cancel)
            }
            is AiPanelState.Preview -> {
                badge(state.location)
                if (state.candidates.isNotEmpty()) {
                    state.candidates.forEach { candidate -> chip(candidate) { actions.accept(candidate) } }
                } else {
                    diffLabel(state.original, state.result)
                    button(R.string.ai_accept) { actions.accept() }
                }
                button(R.string.ai_shorter) { actions.followUp(AiFollowUp.SHORTER) }
                button(R.string.ai_longer) { actions.followUp(AiFollowUp.LONGER) }
                button(R.string.ai_regenerate) { actions.followUp(AiFollowUp.REGENERATE) }
                button(R.string.ai_cancel, actions::cancel)
            }
            is AiPanelState.Error -> {
                label(state.message)
                if (state.canRetry) button(R.string.ai_retry, actions::retry)
                button(R.string.ai_cancel, actions::cancel)
            }
            AiPanelState.UndoAvailable -> {
                label(context.getString(R.string.ai_result_applied))
                button(R.string.ai_undo, actions::undo)
                button(R.string.ai_done, actions::cancel)
            }
        }
        contentDescription = state.accessibilityDescription(context)
    }

    fun showCommands(commands: List<PromptCommand>, actions: Actions) {
        this.actions = actions
        row.removeAllViews()
        label(context.getString(R.string.ai_inline_choose_action))
        commands.forEach { command -> chip(command.name) { actions.runCommand(command) } }
        button(R.string.ai_cancel, actions::cancel)
        contentDescription = context.getString(R.string.ai_inline_choose_action)
    }

    fun clearSensitive() {
        row.removeAllViews()
        actions = null
        contentDescription = null
    }

    override fun onDetachedFromWindow() {
        clearSensitive()
        super.onDetachedFromWindow()
    }

    private fun badge(location: AiExecutionLocation) {
        val text = when (location) {
            AiExecutionLocation.LOCAL -> R.string.ai_location_local
            AiExecutionLocation.LAN -> R.string.ai_location_lan
            AiExecutionLocation.CLOUD -> R.string.ai_location_cloud
        }
        row.addView(TextView(context).apply {
            setText(text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), dp(3), dp(6), dp(3))
            contentDescription = context.getString(R.string.ai_location_badge_description, context.getString(text))
        })
    }

    private fun label(value: CharSequence) {
        row.addView(TextView(context).apply {
            text = value
            maxLines = 2
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(dp(180), LayoutParams.WRAP_CONTENT))
    }

    private fun diffLabel(original: String, result: String) {
        val spans = AiTextDiff.calculate(original, result)
        val text = SpannableStringBuilder()
        spans.forEach { span ->
            val start = text.length
            text.append(span.text)
            when (span.kind) {
                AiDiffKind.DELETE -> {
                    text.setSpan(StrikethroughSpan(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text.setSpan(ForegroundColorSpan(Color.rgb(190, 55, 55)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                AiDiffKind.INSERT -> text.setSpan(ForegroundColorSpan(Color.rgb(35, 145, 70)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                AiDiffKind.SAME -> Unit
            }
        }
        label(text.take(MAX_VISIBLE_CHARS))
    }

    private fun chip(value: String, click: () -> Unit) {
        row.addView(Button(context).apply {
            text = value.take(80)
            isAllCaps = false
            maxLines = 1
            contentDescription = value
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private fun button(text: Int, click: () -> Unit) = chip(context.getString(text), click)
    private fun square() = LinearLayout.LayoutParams(dp(36), dp(36))
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun AiPanelState.accessibilityDescription(context: Context): String = when (this) {
        AiPanelState.Hidden -> ""
        is AiPanelState.Loading -> context.getString(R.string.ai_inline_loading_action, action)
        is AiPanelState.Streaming -> context.getString(R.string.ai_inline_streaming_action, action)
        is AiPanelState.Preview -> context.getString(R.string.ai_inline_preview_action, action)
        is AiPanelState.Error -> context.getString(R.string.ai_inline_error, message)
        AiPanelState.UndoAvailable -> context.getString(R.string.ai_undo_message)
    }

    companion object { private const val MAX_VISIBLE_CHARS = 280 }
}
