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

    fun afterCharacter(codePoint: Int) {
        undo = null
        main.post { if (!tryExternalTool()) tryInvoke() }
    }

    fun showSelectedTextActions() {
        undo = null
        if (!allowed()) return
        val selected = connection.getSelectedText(0)?.toString()?.takeIf(String::isNotBlank) ?: return
        val commands = AiCommandStore(ime).load().filter { it.enabled }
        val dialog = AlertDialog.Builder(ime).setTitle(R.string.ai_selected_action_title)
            .setItems(commands.map { it.name }.toTypedArray()) { _, index -> invokeSelected(commands[index].command(), selected) }
            .setNegativeButton(R.string.ai_cancel, null).create()
        attachedDialog(dialog).show()
    }

    fun cancel() {
        generation.incrementAndGet()
        activeClient?.cancel()
        activeClient = null
        activeDialog?.dismiss()
        activeDialog = null
        undo = null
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
            AiUsageGuard(ime).checkAndRecord(transmitted.length, limits, config.provider.name)?.let { showUsageError(it); return@confirmTransmission }
            invokeCommand(match, snapshot, config, transmitted)
        }
    }

    private fun invokeCommand(match: AiCommandMatch, snapshot: EditorSnapshot, config: AiConfig, transmitted: String) {
        val request = generation.incrementAndGet()
        val progress = attachedDialog(
            AlertDialog.Builder(ime).setTitle(R.string.ai_cloud_working_title)
                .setMessage(ime.getString(R.string.ai_sending_provider, config.provider.name.lowercase()))
                .setNegativeButton(R.string.ai_cancel) { _, _ -> cancel() }.setCancelable(false).create(),
        )
        progress.show()
        worker.execute {
            val client = AiClient()
            activeClient = client
            val result = client.complete(config, AiContextMinimizer.instruction(match.command.instruction), transmitted, match.command.kind)
            main.post {
                progress.dismiss()
                if (activeClient === client) activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                    if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return@onSuccess
                    showPreview(match, snapshot, replacement) { tryInvoke() }
                }.onFailure { showError(it.message ?: ime.getString(R.string.ai_status_connection_failed)) }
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
            AiUsageGuard(ime).checkAndRecord(transmitted.length, limits, config.provider.name)?.let { showUsageError(it); return@confirmTransmission }
            invokeSelectedConfirmed(command, selected, transmitted, start, end, config)
        }
    }

    private fun invokeSelectedConfirmed(command: PromptCommand, selected: String, transmitted: String, start: Int, end: Int, config: AiConfig) {
        val request = generation.incrementAndGet()
        val progress = attachedDialog(
            AlertDialog.Builder(ime).setTitle(R.string.ai_cloud_working_title).setMessage(R.string.ai_processing_selection)
                .setNegativeButton(R.string.ai_cancel) { _, _ -> cancel() }.setCancelable(false).create(),
        )
        progress.show()
        worker.execute {
            val client = AiClient()
            activeClient = client
            val result = client.complete(config, AiContextMinimizer.instruction(command.instruction), transmitted, command.kind)
            main.post {
                progress.dismiss()
                if (activeClient === client) activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getSelectedText(0)?.toString()
                    if (current != selected || connection.expectedSelectionStart != start || connection.expectedSelectionEnd != end) return@onSuccess
                    val preview = AlertDialog.Builder(ime).setTitle(command.name)
                        .setMessage(ime.getString(R.string.ai_preview_message, selected, replacement))
                        .setPositiveButton(R.string.ai_accept) { _, _ ->
                            val now = connection.getSelectedText(0)?.toString()
                            if (now == selected && connection.expectedSelectionStart == start && connection.expectedSelectionEnd == end) {
                                connection.commitText(replacement, 1)
                                undo = AiUndoRecord(selected, replacement, connection.expectedSelectionStart)
                                showUndo()
                            }
                        }.setNeutralButton(R.string.ai_retry) { _, _ -> invokeSelected(command, selected) }
                        .setNegativeButton(R.string.ai_cancel, null).create()
                    attachedDialog(preview).show()
                }.onFailure { showError(it.message ?: ime.getString(R.string.ai_status_connection_failed)) }
            }
        }
    }

    private fun showPreview(match: AiCommandMatch, snapshot: EditorSnapshot, replacement: String, retry: () -> Unit) {
        val dialog = AlertDialog.Builder(ime).setTitle(match.command.name)
            .setMessage(ime.getString(R.string.ai_preview_message, match.sourceText, replacement))
            .setPositiveButton(R.string.ai_accept) { _, _ ->
                val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return@setPositiveButton
                connection.beginBatchEdit()
                connection.deleteTextBeforeCursor(match.deleteLength)
                connection.commitText(replacement, 1)
                connection.endBatchEdit()
                undo = AiUndoRecord(snapshot.beforeCursor.takeLast(match.deleteLength), replacement, connection.expectedSelectionStart)
                showUndo()
            }.setNeutralButton(R.string.ai_retry) { _, _ -> retry() }
            .setNegativeButton(R.string.ai_cancel, null).create()
        attachedDialog(dialog).show()
    }

    private fun showUndo() {
        val record = undo ?: return
        val dialog = AlertDialog.Builder(ime).setTitle(R.string.ai_result_applied).setMessage(R.string.ai_undo_message)
            .setPositiveButton(R.string.ai_undo) { _, _ ->
                val before = connection.getTextBeforeCursor(record.replacement.length, 0)?.toString()
                if (AiUndoPolicy.valid(record, before, connection.expectedSelectionStart, connection.expectedSelectionEnd)) {
                    connection.beginBatchEdit()
                    connection.deleteTextBeforeCursor(record.replacement.length)
                    connection.commitText(record.original, 1)
                    connection.endBatchEdit()
                }
                undo = null
            }.setNegativeButton(R.string.ai_done) { _, _ -> undo = null }.create()
        attachedDialog(dialog).show()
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
            requiresRemoteConsent = selectedProvider() != AiProvider.LOCAL,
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
        if (config.provider == AiProvider.LOCAL || !ime.prefs().getBoolean("ai_confirm_transmission", true)) {
            proceed()
            return
        }
        val preview = AiTransmissionPreview(AiExecutionLocation.CLOUD, config.provider.name, exactText)
        val dialog = AlertDialog.Builder(ime)
            .setTitle(ime.getString(R.string.ai_cloud_confirmation_title, preview.provider.lowercase()))
            .setMessage(ime.getString(R.string.ai_cloud_confirmation_message, preview.exactText))
            .setPositiveButton(R.string.ai_send) { _, _ -> proceed() }
            .setNegativeButton(R.string.ai_cancel, null).create()
        attachedDialog(dialog).show()
    }

    private fun config(): AiConfig? {
        val prefs = ime.prefs()
        val provider = selectedProvider()
        val limits = usageLimits()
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

    private fun selectedProvider(): AiProvider = runCatching {
        AiProvider.valueOf(ime.prefs().getString("ai_provider", AiProvider.OPENAI.name)!!)
    }.getOrDefault(AiProvider.OPENAI)

    private fun usageLimits(): AiUsageLimits {
        val prefs = ime.prefs()
        return AiUsageLimits(
            prefs.getInt("ai_max_input_chars", 4000),
            prefs.getInt("ai_max_output_tokens", 512),
            prefs.getInt("ai_request_timeout_seconds", 45),
            prefs.getInt("ai_daily_cap", 50),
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
        attachedDialog(
            AlertDialog.Builder(ime).setTitle(R.string.ai_unavailable).setMessage(message)
                .setPositiveButton(R.string.ai_ok, null).create(),
        ).show()
    }
}
