// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import java.io.InputStream
import java.util.concurrent.TimeUnit

data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean = false)

enum class RootCommand(internal val value: String) {
    ID("id"),
    CURRENT_USER("am get-current-user"),
    FOREGROUND_APP("dumpsys activity activities | grep -m 1 -E 'topResumedActivity|mResumedActivity'"),
    CLIPBOARD_GET("cmd clipboard get"),
    CLIPBOARD_GET_PRIMARY("cmd clipboard get-primary-clip"),
}

/** Only this closed command set can cross the root boundary. */
fun interface RootShell { fun run(command: RootCommand, timeoutMs: Long): ShellResult }

class ProcessRootShell : RootShell {
    override fun run(command: RootCommand, timeoutMs: Long): ShellResult {
        val process = runCatching { ProcessBuilder("su", "-c", command.value).redirectErrorStream(false).start() }
            .getOrElse { return ShellResult(-1, "", it.javaClass.simpleName) }
        var out = ""; var err = ""
        val outThread = Thread { out = process.inputStream.readLimited() }
        val errThread = Thread { err = process.errorStream.readLimited() }
        outThread.start(); errThread.start()
        val finished = runCatching { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!finished) process.destroyForcibly()
        outThread.join(500); errThread.join(500)
        return ShellResult(if (finished) process.exitValue() else -1, out, err, !finished)
    }

    private fun InputStream.readLimited(): String {
        val bytes = ByteArray(65_536)
        var count = 0
        while (count < bytes.size) {
            val read = read(bytes, count, bytes.size - count)
            if (read <= 0) break
            count += read
        }
        return String(bytes, 0, count, Charsets.UTF_8)
    }
}

data class RootCapability(val available: Boolean, val detail: String)
data class RootClipboardRead(val supported: Boolean, val text: String? = null)

object RootOutputParser {
    private val rootId = Regex("(?:^|\\s)uid=0\\(root\\)(?:\\s|$)")
    private val resumed = Regex("\\bu(\\d+)\\s+([A-Za-z0-9_.]+)/(?:[A-Za-z0-9_.$]+)")

    fun isRootId(output: String) = rootId.containsMatchIn(output.trim())
    fun currentUser(output: String) = output.trim().lineSequence().firstOrNull()?.toIntOrNull()
    fun foreground(output: String): Pair<Int, String>? = resumed.find(output)?.let {
        it.groupValues[1].toInt() to it.groupValues[2]
    }

    fun clipboard(output: String): String? {
        val value = output.trim().removePrefix("Clipboard text:").trim()
        if (value.isBlank()) return null
        val lowered = value.lowercase()
        if (listOf("error", "exception", "unknown command", "not implemented", "no primary clip", "null").any { lowered == it || lowered.startsWith("$it:") }) return null
        Regex("(?s)text=\\\"(.*)\\\"(?:\\s*}|$)").find(value)?.groupValues?.get(1)?.let {
            return it.replace("\\n", "\n").replace("\\\"", "\"")
        }
        return value
    }

    fun isUnsupportedClipboard(output: String): Boolean {
        val lowered = output.lowercase()
        return listOf("unknown command", "not found", "can't find service", "no such service", "not implemented")
            .any { it in lowered }
    }
}

class RootAccess(private val shell: RootShell = ProcessRootShell()) {
    fun check(): RootCapability {
        val result = shell.run(RootCommand.ID, 5_000)
        return when {
            result.timedOut -> RootCapability(false, "Root request timed out")
            result.exitCode != 0 -> RootCapability(false, "Root was denied or su is unavailable")
            !RootOutputParser.isRootId(result.stdout) -> RootCapability(false, "su did not return uid 0")
            else -> RootCapability(true, "Root access granted")
        }
    }

    fun currentUser(): Int? = shell.run(RootCommand.CURRENT_USER, 3_000).takeIf { it.exitCode == 0 }
        ?.let { RootOutputParser.currentUser(it.stdout) }

    fun foregroundApp(): Pair<Int, String>? {
        return shell.run(RootCommand.FOREGROUND_APP, 3_000).takeIf { it.exitCode == 0 }
            ?.let { RootOutputParser.foreground(it.stdout) }
    }

    fun clipboard(): RootClipboardRead {
        // Commands are fixed constants: clipboard or AI text is never interpolated into a shell command.
        val commands = listOf(RootCommand.CLIPBOARD_GET, RootCommand.CLIPBOARD_GET_PRIMARY)
        var recognized = false
        for (command in commands) {
            val result = shell.run(command, 3_000)
            val output = result.stdout + "\n" + result.stderr
            if (!result.timedOut && !RootOutputParser.isUnsupportedClipboard(output)) {
                recognized = recognized || result.exitCode == 0
                if (result.exitCode == 0) RootOutputParser.clipboard(result.stdout)?.let {
                    return RootClipboardRead(supported = true, text = it)
                }
            }
        }
        return RootClipboardRead(supported = recognized)
    }

    fun clipboardText(): String? = clipboard().text
}
