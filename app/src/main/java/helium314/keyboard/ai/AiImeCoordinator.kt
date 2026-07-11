// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputConnection
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class AiImeCoordinator(private val ime: LatinIME, private val connection: RichInputConnection) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    @Volatile private var activeClient: AiClient? = null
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
        val dialog = AlertDialog.Builder(ime).setTitle("AI action for selected text")
            .setItems(commands.map { it.name }.toTypedArray()) { _, index -> invokeSelected(commands[index].command(), selected) }
            .setNegativeButton("Cancel", null).create()
        attachedDialog(dialog).show()
    }

    fun cancel() { generation.incrementAndGet(); activeClient?.cancel(); activeClient = null; undo = null }
    fun onNewInputSession() { cancel() }

    private fun tryInvoke() {
        undo = null
        val values = Settings.getValues() ?: return
        val prefs = ime.prefs()
        val denied = prefs.getString("ai_denied_packages", "").orEmpty().split(',').filter(String::isNotBlank).toSet()
        val attributes = values.mInputAttributes
        val policy = AiInvocationContext(prefs.getBoolean("ai_remote_enabled", false), prefs.getBoolean("ai_remote_consent", false),
            attributes.mIsPasswordField, attributes.mNoLearning, values.mIncognitoModeEnabled,
            attributes.mTargetApplicationPackageName, denied)
        if (!AiInvocationPolicy.allowed(policy)) return
        val before = connection.getTextBeforeCursor(4096, 0)?.toString() ?: return
        val commands = AiCommandStore(ime).load().filter { it.enabled }.map { it.command() }
        val match = AiCommandParser.find(before, commands) ?: return
        val snapshot = EditorSnapshot(before, connection.expectedSelectionStart, connection.expectedSelectionEnd)
        val provider = runCatching { AiProvider.valueOf(prefs.getString("ai_provider", "OPENAI")!!) }.getOrDefault(AiProvider.OPENAI)
        val config = AiConfig(provider, prefs.getString("ai_model_${provider.name}", provider.defaultModel)!!,
            prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl)!!, AiKeyStore(ime).get(provider).orEmpty())
        if (config.apiKey.isBlank()) return
        val request = generation.incrementAndGet()
        val progress = attachedDialog(AlertDialog.Builder(ime).setTitle("AI is working…").setMessage("Text is being sent to ${provider.name.lowercase()}.")
            .setNegativeButton("Cancel") { _, _ -> cancel() }.setCancelable(false).create())
        progress.show()
        worker.execute {
            val client = AiClient(); activeClient = client
            val result = client.complete(config, match.command.instruction.replace("{{text}}", match.sourceText), match.sourceText)
            main.post {
                progress.dismiss(); activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                    if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return@onSuccess
                    showPreview(match, snapshot, replacement) { tryInvoke() }
                }
            }
        }
    }

    private fun tryExternalTool(): Boolean {
        if (!allowed()) return false
        val before = connection.getTextBeforeCursor(4096, 0)?.toString() ?: return false
        val store = AiToolStore(ime)
        store.searches().filter { it.enabled }.sortedByDescending { it.trigger.length }.firstOrNull { before.endsWith(it.trigger) }?.let { command ->
            val query = before.dropLast(command.trigger.length).substringAfterLast('\n').trim()
            if (query.isBlank()) return false
            val dialog = AlertDialog.Builder(ime).setTitle("Open ${command.name}?").setMessage("Search for:\n$query")
                .setPositiveButton("Open") { _, _ -> runCatching { ime.startActivity(AiExternalActions.searchIntent(command, query).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                .setNegativeButton("Cancel", null).create(); attachedDialog(dialog).show(); return true
        }
        store.apps().filter { it.enabled }.sortedByDescending { it.trigger.length }.firstOrNull { before.endsWith(it.trigger) }?.let { command ->
            val intent = AiExternalActions.appIntent(ime, command)
            val dialog = AlertDialog.Builder(ime).setTitle("Open ${command.name}?").setMessage(if (intent == null) "App is unavailable or hidden by Android." else command.packageName)
                .setPositiveButton(if (intent == null) "OK" else "Open") { _, _ -> intent?.let { ime.startActivity(it) } }.setNegativeButton("Cancel", null).create()
            attachedDialog(dialog).show(); return true
        }
        return false
    }

    private fun allowed(): Boolean {
        val values = Settings.getValues() ?: return false; val prefs = ime.prefs(); val a = values.mInputAttributes
        val denied = prefs.getString("ai_denied_packages", "").orEmpty().split(',').filter(String::isNotBlank).toSet()
        return AiInvocationPolicy.allowed(AiInvocationContext(prefs.getBoolean("ai_remote_enabled", false), prefs.getBoolean("ai_remote_consent", false),
            a.mIsPasswordField, a.mNoLearning, values.mIncognitoModeEnabled, a.mTargetApplicationPackageName, denied))
    }

    private fun invokeSelected(command: PromptCommand, selected: String) {
        if (!allowed()) return
        val start = connection.expectedSelectionStart; val end = connection.expectedSelectionEnd
        if (start == end) return
        val prefs = ime.prefs(); val provider = runCatching { AiProvider.valueOf(prefs.getString("ai_provider", "OPENAI")!!) }.getOrDefault(AiProvider.OPENAI)
        val config = AiConfig(provider, prefs.getString("ai_model_${provider.name}", provider.defaultModel)!!,
            prefs.getString("ai_url_${provider.name}", provider.defaultBaseUrl)!!, AiKeyStore(ime).get(provider).orEmpty())
        if (config.apiKey.isBlank()) return
        val request = generation.incrementAndGet(); val progress = attachedDialog(AlertDialog.Builder(ime).setTitle("AI is working…")
            .setMessage("Processing selected text.").setNegativeButton("Cancel") { _, _ -> cancel() }.setCancelable(false).create()); progress.show()
        worker.execute {
            val client = AiClient(); activeClient = client
            val result = client.complete(config, command.instruction.replace("{{text}}", selected), selected)
            main.post {
                progress.dismiss(); activeClient = null
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getSelectedText(0)?.toString()
                    if (current != selected || connection.expectedSelectionStart != start || connection.expectedSelectionEnd != end) return@onSuccess
                    val preview = AlertDialog.Builder(ime).setTitle(command.name).setMessage("Original:\n$selected\n\nAI result:\n$replacement")
                        .setPositiveButton("Accept") { _, _ ->
                            val now = connection.getSelectedText(0)?.toString()
                            if (now == selected && connection.expectedSelectionStart == start && connection.expectedSelectionEnd == end) {
                                connection.commitText(replacement, 1)
                                undo = AiUndoRecord(selected, replacement, connection.expectedSelectionStart); showUndo()
                            }
                        }.setNeutralButton("Retry") { _, _ -> invokeSelected(command, selected) }.setNegativeButton("Cancel", null).create()
                    attachedDialog(preview).show()
                }
            }
        }
    }

    private fun showPreview(match: AiCommandMatch, snapshot: EditorSnapshot, replacement: String, retry: () -> Unit) {
        val dialog = AlertDialog.Builder(ime).setTitle(match.command.name)
            .setMessage("Original:\n${match.sourceText}\n\nAI result:\n$replacement")
            .setPositiveButton("Accept") { _, _ ->
                val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return@setPositiveButton
                connection.beginBatchEdit(); connection.deleteTextBeforeCursor(match.deleteLength); connection.commitText(replacement, 1); connection.endBatchEdit()
                undo = AiUndoRecord(snapshot.beforeCursor.takeLast(match.deleteLength), replacement, connection.expectedSelectionStart)
                showUndo()
            }.setNeutralButton("Retry") { _, _ -> retry() }.setNegativeButton("Cancel", null).create()
        attachedDialog(dialog).show()
    }

    private fun showUndo() {
        val record = undo ?: return
        val dialog = AlertDialog.Builder(ime).setTitle("AI result applied").setMessage("You can undo this replacement once.")
            .setPositiveButton("Undo") { _, _ ->
                val before = connection.getTextBeforeCursor(record.replacement.length, 0)?.toString()
                if (AiUndoPolicy.valid(record, before, connection.expectedSelectionStart, connection.expectedSelectionEnd)) {
                    connection.beginBatchEdit(); connection.deleteTextBeforeCursor(record.replacement.length); connection.commitText(record.original, 1); connection.endBatchEdit()
                }
                undo = null
            }.setNegativeButton("Done") { _, _ -> undo = null }.create()
        attachedDialog(dialog).show()
    }

    private fun attachedDialog(dialog: AlertDialog): AlertDialog {
        val window = dialog.window; val params = window?.attributes
        params?.token = ime.window.window?.decorView?.windowToken
        params?.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
        window?.attributes = params; window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        return dialog
    }
}
