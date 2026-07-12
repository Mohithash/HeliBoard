// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.UserManager
import android.view.WindowManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputConnection
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.utils.prefs
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import helium314.keyboard.ai.local.LocalRuntimeProvider

class AiImeCoordinator(private val ime: LatinIME, private val connection: RichInputConnection) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    @Volatile private var activeClient: AiClient? = null
    private var activeDialog: AlertDialog? = null
    private var undo: AiUndoRecord? = null
    private var panel: AiInlinePanelView? = null
    private var panelState: AiPanelState = AiPanelState.Hidden
    private var actionContext: ActionContext? = null

    private sealed interface EditTarget {
        data class Trigger(val match: AiCommandMatch, val snapshot: EditorSnapshot) : EditTarget
        data class Selection(val original: String, val start: Int, val end: Int) : EditTarget
    }
    private data class ActionContext(
        val command: PromptCommand,
        val transmitted: String,
        val target: EditTarget,
        val config: AiConfig,
        val result: String = "",
    )

    fun afterCharacter(codePoint: Int) {
        undo = null
        main.post { if (!tryExternalTool()) tryInvoke() }
    }

    fun showSelectedTextActions() {
        undo = null
        if (!allowed()) return
        val selected = connection.getSelectedText(0)?.toString()?.takeIf(String::isNotBlank) ?: return
        val commands = AiCommandStore(ime).load().filter { it.enabled }
        val pinned = pinnedCommands(commands)
        val view = panel ?: AiInlinePanelView(ime).also { panel = it }
        view.showCommands((pinned + commands.map { it.command() }).distinctBy { it.trigger }, panelActions(selected))
        ime.showAiInlinePanel(view)
    }

    fun cancel() {
        generation.incrementAndGet()
        activeClient?.cancel()
        activeClient = null
        activeDialog?.dismiss()
        activeDialog = null
        undo = null
        actionContext = null
        panelState = AiPanelReducer.reduce(panelState, AiPanelEvent.Cancel)
        panel?.clearSensitive()
        panel = null
        main.post { ime.hideAiInlinePanel() }
    }

    fun onNewInputSession() {
        cancel()
        LocalRuntimeProvider.resetSession()
    }

    private fun tryInvoke() {
        undo = null
        val values = Settings.getValues() ?: return
        val policy = invocationContext(values)
        if (!AiInvocationPolicy.allowed(policy)) return
        val limits = usageLimits()
        val before = connection.getTextBeforeCursor(limits.maxInputChars + 128, 0)?.toString() ?: return
        val match = AiCommandParser.find(before, AiCommandStore(ime).load().filter { it.enabled }.map { it.command() }) ?: return
        val config = config() ?: return
        val snapshot = EditorSnapshot(before, connection.expectedSelectionStart, connection.expectedSelectionEnd)
        val transmitted = AiContextMinimizer.text(match.sourceText, limits.maxInputChars)
        confirmTransmission(config, transmitted, {
            val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
            AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)
        }) {
            AiUsageGuard(ime).checkAndRecord(transmitted.length, usageLimits(config.provider), config.provider.name)?.let { showUsageError(it); return@confirmTransmission }
            invokeCommand(match, snapshot, config, transmitted)
        }
    }

    private fun invokeCommand(match: AiCommandMatch, snapshot: EditorSnapshot, config: AiConfig, transmitted: String) {
        val request = generation.incrementAndGet()
        val context = ActionContext(match.command, transmitted, EditTarget.Trigger(match, snapshot), config)
        actionContext = context
        render(AiPanelEvent.Start(match.command.name, AiLocationClassifier.classify(config)))
        worker.execute {
            val client = AiClient()
            activeClient = client
            val aggregate = StringBuilder()
            val result = client.completeStreaming(config, AiContextMinimizer.instruction(match.command.instruction), transmitted, match.command.kind) { delta ->
                aggregate.append(delta)
                if (aggregate.length == delta.length || aggregate.length % 24 < delta.length) {
                    val visible = aggregate.toString()
                    main.post { if (generation.get() == request) render(AiPanelEvent.Delta(match.command.name, visible, AiLocationClassifier.classify(config))) }
                }
            }
            main.post {
                if (activeClient === client) activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                    if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) {
                        showError(ime.getString(R.string.ai_editor_changed)); return@onSuccess
                    }
                    actionContext = context.copy(result = replacement)
                    render(AiPanelEvent.Success(match.command.name, match.sourceText, replacement,
                        AiLocationClassifier.classify(config), candidates(match.command, replacement)))
                }.onFailure { if (it !is AiRequestCancelledException) showError(it.message ?: ime.getString(R.string.ai_status_connection_failed)) }
            }
        }
    }

    private fun tryExternalTool(): Boolean {
        if (!allowed()) return false
        val before = connection.getTextBeforeCursor(4096, 0)?.toString() ?: return false
        val store = AiToolStore(ime)
        store.searches().filter { it.enabled }.sortedByDescending { it.trigger.length }
            .firstOrNull { before.endsWith(it.trigger) }?.let { command ->
                val sourceStart = before.lastIndexOf('\n') + 1
                val query = before.dropLast(command.trigger.length).substring(sourceStart).trim()
                if (query.isBlank()) return false
                val snapshot = editorSnapshot(before)
                val dialog = AlertDialog.Builder(ime)
                    .setTitle(ime.getString(R.string.ai_open_title, command.name))
                    .setMessage(ime.getString(R.string.ai_search_message, query))
                    .setPositiveButton(R.string.ai_open) { _, _ ->
                        runCatching {
                            ime.startActivity(AiExternalActions.searchIntent(command, query).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            cleanupExternal(snapshot, command.trigger.length, before.length - sourceStart)
                        }
                    }.setNegativeButton(R.string.ai_cancel, null).create()
                attachedDialog(dialog).show()
                return true
            }
        store.apps().filter { it.enabled }.sortedByDescending { it.trigger.length }
            .firstOrNull { before.endsWith(it.trigger) }?.let { command ->
                val intent = AiExternalActions.appIntent(ime, command)
                val snapshot = editorSnapshot(before)
                val dialog = AlertDialog.Builder(ime)
                    .setTitle(ime.getString(R.string.ai_open_title, command.name))
                    .setMessage(if (intent == null) ime.getString(R.string.ai_app_unavailable) else command.packageName)
                    .setPositiveButton(if (intent == null) ime.getString(R.string.ai_ok) else ime.getString(R.string.ai_open)) { _, _ ->
                        intent?.let { runCatching { ime.startActivity(it); cleanupExternal(snapshot, command.trigger.length, command.trigger.length) } }
                    }.setNegativeButton(R.string.ai_cancel, null).create()
                attachedDialog(dialog).show()
                return true
            }
        return false
    }

    private fun allowed(): Boolean {
        val values = Settings.getValues() ?: return false
        return AiInvocationPolicy.allowed(invocationContext(values))
    }

    private fun invokeSelected(command: PromptCommand, selected: String) {
        if (!allowed()) return
        val start = connection.expectedSelectionStart
        val end = connection.expectedSelectionEnd
        if (start == end) return
        val config = config() ?: return
        val limits = usageLimits()
        val transmitted = AiContextMinimizer.text(selected, limits.maxInputChars)
        confirmTransmission(config, transmitted, {
            connection.getSelectedText(0)?.toString() == selected && connection.expectedSelectionStart == start && connection.expectedSelectionEnd == end
        }) {
            AiUsageGuard(ime).checkAndRecord(transmitted.length, usageLimits(config.provider), config.provider.name)?.let { showUsageError(it); return@confirmTransmission }
            invokeSelectedConfirmed(command, selected, transmitted, start, end, config)
        }
    }

    private fun invokeSelectedConfirmed(command: PromptCommand, selected: String, transmitted: String, start: Int, end: Int, config: AiConfig) {
        val request = generation.incrementAndGet()
        val context = ActionContext(command, transmitted, EditTarget.Selection(selected, start, end), config)
        actionContext = context
        render(AiPanelEvent.Start(command.name, AiLocationClassifier.classify(config)))
        worker.execute {
            val client = AiClient()
            activeClient = client
            val aggregate = StringBuilder()
            val result = client.completeStreaming(config, AiContextMinimizer.instruction(command.instruction), transmitted, command.kind) { delta ->
                aggregate.append(delta)
                if (aggregate.length == delta.length || aggregate.length % 24 < delta.length) {
                    val visible = aggregate.toString()
                    main.post { if (generation.get() == request) render(AiPanelEvent.Delta(command.name, visible, AiLocationClassifier.classify(config))) }
                }
            }
            main.post {
                if (activeClient === client) activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getSelectedText(0)?.toString()
                    if (current != selected || connection.expectedSelectionStart != start || connection.expectedSelectionEnd != end) {
                        showError(ime.getString(R.string.ai_editor_changed)); return@onSuccess
                    }
                    actionContext = context.copy(result = replacement)
                    render(AiPanelEvent.Success(command.name, selected, replacement, AiLocationClassifier.classify(config), candidates(command, replacement)))
                }.onFailure { if (it !is AiRequestCancelledException) showError(it.message ?: ime.getString(R.string.ai_status_connection_failed)) }
            }
        }
    }

    private fun acceptResult(candidate: String? = null) {
        val context = actionContext ?: return
        val replacement = candidate ?: context.result
        if (replacement.isBlank()) return
        when (val target = context.target) {
            is EditTarget.Trigger -> {
                val current = connection.getTextBeforeCursor(target.snapshot.beforeCursor.length, 0)?.toString()
                if (!AiEditorTransaction.isCurrent(target.snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) {
                    showError(ime.getString(R.string.ai_editor_changed)); return
                }
                connection.beginBatchEdit()
                connection.deleteTextBeforeCursor(target.match.deleteLength)
                connection.commitText(replacement, 1)
                connection.endBatchEdit()
                undo = AiUndoRecord(target.snapshot.beforeCursor.takeLast(target.match.deleteLength), replacement, connection.expectedSelectionStart)
            }
            is EditTarget.Selection -> {
                val current = connection.getSelectedText(0)?.toString()
                if (current != target.original || connection.expectedSelectionStart != target.start || connection.expectedSelectionEnd != target.end) {
                    showError(ime.getString(R.string.ai_editor_changed)); return
                }
                connection.commitText(replacement, 1)
                undo = AiUndoRecord(target.original, replacement, connection.expectedSelectionStart)
            }
        }
        actionContext = null
        render(AiPanelEvent.Accepted)
    }

    private fun applyUndo() {
        val record = undo ?: return
        val before = connection.getTextBeforeCursor(record.replacement.length, 0)?.toString()
        if (AiUndoPolicy.valid(record, before, connection.expectedSelectionStart, connection.expectedSelectionEnd)) {
            connection.beginBatchEdit()
            connection.deleteTextBeforeCursor(record.replacement.length)
            connection.commitText(record.original, 1)
            connection.endBatchEdit()
        } else showError(ime.getString(R.string.ai_editor_changed))
        undo = null
        closePanel()
    }

    private fun panelActions(selected: String? = null) = object : AiInlinePanelView.Actions {
        override fun stop() {
            generation.incrementAndGet()
            activeClient?.cancel()
            activeClient = null
            render(AiPanelEvent.Fail(ime.getString(R.string.ai_request_stopped)))
        }
        override fun accept(value: String?) = acceptResult(value)
        override fun retry() = retryCurrent()
        override fun cancel() = this@AiImeCoordinator.cancel()
        override fun undo() = applyUndo()
        override fun followUp(kind: AiFollowUp) = runFollowUp(kind)
        override fun runCommand(command: PromptCommand) {
            val value = selected ?: connection.getSelectedText(0)?.toString()
            if (!value.isNullOrBlank()) invokeSelected(command, value)
        }
    }

    private fun render(event: AiPanelEvent) {
        panelState = AiPanelReducer.reduce(panelState, event)
        val view = panel ?: AiInlinePanelView(ime).also { panel = it }
        view.bind(panelState, panelActions())
        ime.showAiInlinePanel(view)
    }

    private fun closePanel() {
        panelState = AiPanelState.Hidden
        actionContext = null
        panel?.clearSensitive()
        panel = null
        ime.hideAiInlinePanel()
    }

    private fun retryCurrent() {
        val current = actionContext ?: return
        runContext(current, current.command, current.transmitted)
    }

    private fun runFollowUp(kind: AiFollowUp) {
        val current = actionContext ?: return
        val (name, instruction, text) = when (kind) {
            AiFollowUp.SHORTER -> Triple(ime.getString(R.string.ai_shorter), "Make this shorter while preserving meaning. Return only the rewritten text.", current.result)
            AiFollowUp.LONGER -> Triple(ime.getString(R.string.ai_longer), "Expand this with useful detail while preserving meaning. Return only the rewritten text.", current.result)
            AiFollowUp.REGENERATE -> Triple(ime.getString(R.string.ai_regenerate), current.command.instruction, current.transmitted)
        }
        val command = PromptCommand(name, current.command.trigger, instruction, current.command.kind)
        confirmTransmission(current.config, text, { targetCurrent(current.target) }) {
            val limits = usageLimits(current.config.provider)
            AiUsageGuard(ime).checkAndRecord(text.length, limits, current.config.provider.name)?.let { showUsageError(it); return@confirmTransmission }
            runContext(current, command, text)
        }
    }

    private fun runContext(current: ActionContext, command: PromptCommand, text: String) {
        when (val target = current.target) {
            is EditTarget.Trigger -> invokeCommand(target.match.copy(command = command), target.snapshot, current.config, text)
            is EditTarget.Selection -> invokeSelectedConfirmed(command, target.original, text, target.start, target.end, current.config)
        }
    }

    private fun targetCurrent(target: EditTarget): Boolean = when (target) {
        is EditTarget.Trigger -> AiEditorTransaction.isCurrent(
            target.snapshot,
            connection.getTextBeforeCursor(target.snapshot.beforeCursor.length, 0)?.toString(),
            connection.expectedSelectionStart,
            connection.expectedSelectionEnd,
        )
        is EditTarget.Selection -> connection.getSelectedText(0)?.toString() == target.original &&
            connection.expectedSelectionStart == target.start && connection.expectedSelectionEnd == target.end
    }

    private fun candidates(command: PromptCommand, value: String) =
        if (command.kind == AiActionKind.REPLY_SUGGESTIONS) AiReplyParser.parse(value) else emptyList()

    private fun pinnedCommands(commands: List<StoredPromptCommand>): List<PromptCommand> {
        val pins = ime.prefs().getString("ai_pinned_commands", "@@,@reply").orEmpty()
            .split(',').map(String::trim).filter(String::isNotBlank)
            .mapIndexed { index, trigger -> PinnedAiCommand(trigger, index) }
        return AiCommandPins.normalize(pins, commands).mapNotNull { pin ->
            commands.firstOrNull { it.trigger == pin.trigger }?.command()
        }
    }

    private fun invocationContext(values: SettingsValues): AiInvocationContext {
        val prefs = ime.prefs()
        fun packages(key: String) = prefs.getString(key, "").orEmpty().split(',').map(String::trim).filter(String::isNotBlank).toSet()
        val packageName = values.mInputAttributes.mTargetApplicationPackageName
        val mode = runCatching { AiAppListMode.valueOf(prefs.getString("ai_app_list_mode", AiAppListMode.DENYLIST.name)!!) }
            .getOrDefault(AiAppListMode.DENYLIST)
        return AiInvocationContext(
            enabled = prefs.getBoolean("ai_remote_enabled", false),
            consent = prefs.getBoolean("ai_remote_consent", false),
            password = values.mInputAttributes.mIsPasswordField,
            noLearning = values.mInputAttributes.mNoLearning,
            incognito = values.mIncognitoModeEnabled,
            packageName = packageName,
            deniedPackages = packages("ai_denied_packages"),
            requiresRemoteConsent = effectiveProvider() != AiProvider.LOCAL,
            appListMode = mode,
            allowedPackages = packages("ai_allowed_packages"),
            workProfile = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                ime.getSystemService(UserManager::class.java).isManagedProfile,
            highRiskApp = AiInvocationPolicy.isHighRiskPackage(packageName),
        )
    }

    private fun confirmTransmission(config: AiConfig, exactText: String, stillCurrent: () -> Boolean, onConfirmed: () -> Unit) {
        fun proceed() {
            if (!stillCurrent()) {
                showError(ime.getString(R.string.ai_editor_changed))
                return
            }
            onConfirmed()
        }
        val location = AiLocationClassifier.classify(config)
        if (location == AiExecutionLocation.LOCAL || !ime.prefs().getBoolean("ai_confirm_transmission", true)) {
            proceed()
            return
        }
        val preview = AiTransmissionPreview(location, config.provider.name, exactText)
        val price = userPrice(config.provider)
        val estimate = AiUsageEstimator.estimate(exactText, config.maxOutputTokens, price)
        val estimateText = buildString {
            append(ime.getString(R.string.ai_estimated_tokens, estimate.inputTokens, estimate.maxOutputTokens))
            estimate.estimatedCost?.let { append("\n"); append(ime.getString(R.string.ai_estimated_cost, it, estimate.currency.orEmpty())) }
        }
        val dialog = AlertDialog.Builder(ime)
            .setTitle(ime.getString(R.string.ai_cloud_confirmation_title, preview.provider.lowercase()))
            .setMessage(ime.getString(R.string.ai_cloud_confirmation_message, preview.exactText) + "\n\n" + estimateText)
            .setPositiveButton(R.string.ai_send) { _, _ -> proceed() }
            .setNegativeButton(R.string.ai_cancel, null).create()
        attachedDialog(dialog).show()
    }

    private fun config(): AiConfig? {
        val prefs = ime.prefs()
        val provider = effectiveProvider()
        val limits = usageLimits(provider)
        return AiConfig(
            provider,
            prefs.getString("ai_model_${provider.name}", provider.defaultModel)!!,
            prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl)!!,
            AiKeyStore(ime).get(provider).orEmpty(),
            limits.maxOutputTokens,
            minOf(15, limits.timeoutSeconds) * 1000,
            limits.timeoutSeconds * 1000,
            prefs.getBoolean("ai_allow_local_http", false),
        ).takeIf { !provider.requiresApiKey || it.apiKey.isNotBlank() }
    }

    private fun userPrice(provider: AiProvider): AiPriceMetadata? {
        val prefs = ime.prefs()
        val input = prefs.getString("ai_price_input_${provider.name}", null)?.toDoubleOrNull() ?: return null
        val output = prefs.getString("ai_price_output_${provider.name}", null)?.toDoubleOrNull() ?: return null
        if (input < 0.0 || output < 0.0) return null
        return AiPriceMetadata(input, output, prefs.getString("ai_price_currency_${provider.name}", "USD").orEmpty().take(8))
    }

    private fun selectedProvider(): AiProvider = runCatching {
        AiProvider.valueOf(ime.prefs().getString("ai_provider", AiProvider.OPENAI.name)!!)
    }.getOrDefault(AiProvider.OPENAI)

    private fun effectiveProvider(): AiProvider {
        val selected = selectedProvider()
        val profile = runCatching { AiProfile.valueOf(ime.prefs().getString("ai_profile", AiProfile.PRIVATE.name)!!) }
            .getOrDefault(AiProfile.PRIVATE)
        return if (profile == AiProfile.PRIVATE && selected.isCloud) AiProvider.LOCAL else selected
    }

    private fun usageLimits(provider: AiProvider? = null): AiUsageLimits {
        val prefs = ime.prefs()
        return AiUsageLimits(
            prefs.getInt("ai_max_input_chars", 4000),
            prefs.getInt("ai_max_output_tokens", 512),
            prefs.getInt("ai_request_timeout_seconds", 45),
            provider?.let { prefs.getInt("ai_daily_cap_${it.name}", prefs.getInt("ai_daily_cap", 50)) }
                ?: prefs.getInt("ai_daily_cap", 50),
        ).normalized()
    }

    private fun editorSnapshot(before: String) =
        EditorSnapshot(before, connection.expectedSelectionStart, connection.expectedSelectionEnd)

    private fun cleanupExternal(snapshot: EditorSnapshot, triggerLength: Int, sourceAndTriggerLength: Int) {
        val mode = runCatching {
            TriggerCleanupMode.valueOf(ime.prefs().getString("ai_trigger_cleanup", TriggerCleanupMode.KEEP.name)!!)
        }.getOrDefault(TriggerCleanupMode.KEEP)
        val length = AiCleanupPlanner.deleteLength(mode, triggerLength, sourceAndTriggerLength)
        if (length <= 0) return
        val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
        if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return
        connection.beginBatchEdit()
        connection.deleteTextBeforeCursor(length)
        connection.endBatchEdit()
    }

    private fun attachedDialog(dialog: AlertDialog): AlertDialog {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        val window = dialog.window
        val params = window?.attributes
        params?.token = ime.window.window?.decorView?.windowToken
        params?.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
        window?.attributes = params
        window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        return dialog
    }

    private fun showUsageError(rejection: AiUsageRejection) = showError(
        ime.getString(
            when (rejection) {
                AiUsageRejection.INPUT_TOO_LONG -> R.string.ai_input_too_long
                AiUsageRejection.DAILY_CAP_REACHED -> R.string.ai_daily_cap_reached
            },
        ),
    )

    private fun showError(message: String) {
        render(AiPanelEvent.Fail(message))
    }
}
