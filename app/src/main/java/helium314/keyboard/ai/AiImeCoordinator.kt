// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.ai

import android.os.Handler
import android.os.Looper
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

    fun afterCharacter(codePoint: Int) {
        if (codePoint != '@'.code) return
        main.post { tryInvoke() }
    }

    fun cancel() { generation.incrementAndGet() }

    private fun tryInvoke() {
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
        worker.execute {
            val result = AiClient().complete(config, match.command.instruction.replace("{{text}}", match.sourceText), match.sourceText)
            main.post {
                if (generation.get() != request) return@post
                result.onSuccess { replacement ->
                    val current = connection.getTextBeforeCursor(snapshot.beforeCursor.length, 0)?.toString()
                    if (!AiEditorTransaction.isCurrent(snapshot, current, connection.expectedSelectionStart, connection.expectedSelectionEnd)) return@onSuccess
                    connection.beginBatchEdit()
                    connection.deleteTextBeforeCursor(match.deleteLength)
                    connection.commitText(replacement, 1)
                    connection.endBatchEdit()
                }
            }
        }
    }
}
