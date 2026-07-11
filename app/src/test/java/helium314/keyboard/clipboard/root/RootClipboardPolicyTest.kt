// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import kotlin.test.*
import org.junit.Test

class RootClipboardPolicyTest {
    @Test fun rootAndContextOutputParsing() {
        assertTrue(RootOutputParser.isRootId("uid=0(root) gid=0(root) groups=0(root)"))
        assertFalse(RootOutputParser.isRootId("uid=2000(shell) gid=2000(shell)"))
        assertEquals(10, RootOutputParser.currentUser("10\n"))
        assertEquals(10 to "com.example.app", RootOutputParser.foreground("topResumedActivity=ActivityRecord{abc u10 com.example.app/.Main t7}"))
        assertEquals("hello\nworld", RootOutputParser.clipboard("Clipboard text: hello\nworld"))
        assertEquals("hello\n\"world\"", RootOutputParser.clipboard("ClipData { text=\"hello\\n\\\"world\\\"\"}"))
        assertNull(RootOutputParser.clipboard("Error: clipboard unavailable"))
    }

    @Test fun rootDetectionHandlesGrantDenialAndTimeout() {
        assertTrue(RootAccess { _, _ -> ShellResult(0, "uid=0(root) gid=0(root)", "") }.check().available)
        assertFalse(RootAccess { _, _ -> ShellResult(1, "", "denied") }.check().available)
        assertFalse(RootAccess { _, _ -> ShellResult(-1, "", "", timedOut = true) }.check().available)
    }

    @Test fun clipboardCapabilityDegradesWhenRomCommandsAreUnavailable() {
        val unavailable = RootAccess { _, _ -> ShellResult(127, "", "Unknown command: clipboard") }
        assertEquals(RootClipboardRead(supported = false), unavailable.clipboard())

        val emptyButSupported = RootAccess { command, _ ->
            if (command == RootCommand.CLIPBOARD_GET) ShellResult(0, "No primary clip", "")
            else ShellResult(1, "", "")
        }
        assertEquals(RootClipboardRead(supported = true), emptyButSupported.clipboard())
    }

    @Test fun privacyPolicyRejectsUnknownWorkAndSensitiveContexts() {
        val safe = ForegroundAppContext("com.example.notes", 0, 0)
        assertNull(ClipboardPrivacyPolicy.rejection(safe, "ordinary note"))
        assertEquals(CaptureRejection.UNKNOWN_APP, ClipboardPrivacyPolicy.rejection(safe.copy(packageName = null), "note"))
        assertEquals(CaptureRejection.UNKNOWN_USER, ClipboardPrivacyPolicy.rejection(safe.copy(currentUserId = null), "note"))
        assertEquals(CaptureRejection.WORK_PROFILE, ClipboardPrivacyPolicy.rejection(safe.copy(userId = 10), "note"))
        assertEquals(CaptureRejection.SENSITIVE_FIELD, ClipboardPrivacyPolicy.rejection(safe.copy(passwordField = true), "note"))
        assertEquals(CaptureRejection.HIGH_RISK_APP, ClipboardPrivacyPolicy.rejection(safe.copy(packageName = "com.example.authenticator"), "note"))
        assertEquals(CaptureRejection.SENSITIVE_CONTENT, ClipboardPrivacyPolicy.rejection(safe, "OTP 123456"))
        assertEquals(CaptureRejection.SENSITIVE_CONTENT, ClipboardPrivacyPolicy.rejection(safe, "-----BEGIN PRIVATE KEY-----"))
    }
}
