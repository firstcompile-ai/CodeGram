package com.codegram.android

import com.codegram.android.data.CliAuthPhase
import com.codegram.android.data.CliAuthPromptParser
import com.codegram.android.data.CliAuthSessionState
import com.codegram.android.pty.PtyEvent
import com.codegram.android.pty.PtySessionHandle
import com.codegram.android.runtime.AutoOpenUrlDebouncer
import com.codegram.android.runtime.ExternalUrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

class CliAuthBridgeTest {

    private class FakePtySession : PtySessionHandle {
        private val _events = MutableSharedFlow<PtyEvent>(extraBufferCapacity = 32)
        override val events: SharedFlow<PtyEvent> = _events.asSharedFlow()
        override var isRunning: Boolean = false
        override var isStarting: Boolean = false
        val stdinReceived = mutableListOf<String>()
        var closed: Boolean = false

        override fun start(cols: Int, rows: Int) { isRunning = true }
        override fun resize(cols: Int, rows: Int) = Unit
        override fun sendSignal(sig: Int) = Unit
        override fun sendInputAndFlush(data: String): Boolean {
            if (!isRunning) return false
            stdinReceived += data
            return true
        }
        override fun sendInput(data: String) { stdinReceived += data }
        override fun close() {
            closed = true
            isRunning = false
        }
    }

    @Test
    fun parsesAnsiPollutedUrlsDeviceCodesPromptsAndSuccessWithoutSecrets() {
        val ansiOutput = "\u001B[36m\u280B Waiting...\r\u001B[0m" +
            "Please visit this URL: https://accounts.example.com/o/oauth2/auth?client_id=abc.\n" +
            "One-time code: abcd-ef12\n" +
            "Paste authorization code: "

        val d = CliAuthPromptParser.parseChunk(ansiOutput)
        assertNotNull(d)
        d!!
        assertEquals("https://accounts.example.com/o/oauth2/auth?client_id=abc", d.loginUrl)
        assertEquals("ABCD-EF12", d.deviceCode)
        assertTrue(d.expectsCodeInput)
        assertNull(d.accountLabel)

        // Unsafe URL schemes must never be extracted or accepted
        assertNull(CliAuthPromptParser.parseChunk("Open file:///etc/passwd"))
        assertNull(CliAuthPromptParser.parseChunk("Open javascript:alert(1)"))
        assertNull(CliAuthPromptParser.parseChunk("Open content://com.android/x"))
        assertTrue(ExternalUrlPolicy.isAllowed("https://github.com/login/device"))
        assertFalse(ExternalUrlPolicy.isAllowed("javascript:alert(1)"))

        // Success extraction captures email/username but never raw tokens
        val okEmail = CliAuthPromptParser.parseChunk("Success! Logged in as dev@example.com\n")
        assertNotNull(okEmail)
        assertEquals("dev@example.com", okEmail!!.accountLabel)

        val okGh = CliAuthPromptParser.parseChunk("Logged in to github.com account octocat")
        assertNotNull(okGh)
        assertEquals("octocat", okGh!!.accountLabel)

        val tokNotAccount = CliAuthPromptParser.parseChunk("Logged in as gho_1234567890abcdefghijklmnop")
        assertNotNull(tokNotAccount)
        assertEquals("", tokNotAccount!!.accountLabel)

        // Secret redaction masks tokens, JWTs, API keys, and query codes
        val dirty = "Bearer abcdefgh12345678 gho_1234567890abcdefghijklmnop " +
            "access_token=supersecret99 https://x.example/cb?code=secretcode123"
        val clean = CliAuthPromptParser.redactSecrets(dirty)
        assertFalse(clean.contains("abcdefgh12345678"))
        assertFalse(clean.contains("gho_1234567890abcdefghijklmnop"))
        assertFalse(clean.contains("supersecret99"))
        assertFalse(clean.contains("secretcode123"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun detectsLoginCommandsAndRoundTripsNonSecretMetadata() {
        assertTrue(CliAuthPromptParser.isCliAuthLoginCommand("gh auth login"))
        assertTrue(CliAuthPromptParser.isCliAuthLoginCommand("vercel login"))
        assertTrue(CliAuthPromptParser.isCliAuthLoginCommand("netlify login"))
        assertTrue(CliAuthPromptParser.isCliAuthLoginCommand("wrangler login"))
        assertTrue(CliAuthPromptParser.isCliAuthLoginCommand("gcloud auth login"))
        assertFalse(CliAuthPromptParser.isCliAuthLoginCommand("git status"))
        assertFalse(CliAuthPromptParser.isCliAuthLoginCommand("npm run build"))

        val state = CliAuthSessionState(
            attemptId = "cli-abc",
            threadId = "chat-42",
            commandLabel = "gh auth login",
            phase = CliAuthPhase.WAITING_DEVICE_CODE,
            loginUrl = "https://github.com/login/device",
            deviceCode = "WXYZ-9876",
            expectsCodeInput = true,
            hasOwnedPtyStdin = true,
            accountLabel = "",
            startedAtMs = 1000L,
            updatedAtMs = 2000L
        )
        val restored = CliAuthSessionState.deserialize(state.serializeNonSecret())
        assertNotNull(restored)
        restored!!
        assertEquals("cli-abc", restored.attemptId)
        assertEquals("chat-42", restored.threadId)
        assertEquals("WXYZ-9876", restored.deviceCode)
        assertEquals(CliAuthPhase.WAITING_DEVICE_CODE, restored.phase)
        assertFalse("PTY ownership is never persisted across restarts", restored.hasOwnedPtyStdin)
        assertTrue(restored.isExpired(nowMs = 1000L + CliAuthSessionState.DEFAULT_TTL_MS + 1L))
        assertNull(CliAuthSessionState.deserialize("{broken"))
    }

    @Test
    fun debouncerSuppressesDuplicateAutoOpensWithinSameAttempt() {
        val debouncer = AutoOpenUrlDebouncer(windowMs = 3_000L)
        assertTrue(debouncer.shouldAutoOpen("https://github.com/login/device", "cli-1", 1000L))
        assertFalse(debouncer.shouldAutoOpen("https://github.com/login/device", "cli-1", 2500L))
        assertTrue(debouncer.shouldAutoOpen("https://github.com/login/device", "cli-2", 2600L))
        assertTrue(debouncer.shouldAutoOpen("https://github.com/login/device", "cli-2", 6000L))
    }

    @Test
    fun fakePtyStdinSubmissionCancelAndInlineCardContracts() {
        val fake = FakePtySession()
        fake.start(80, 24)
        assertTrue(fake.sendInputAndFlush("AUTH_CODE_TEST\r"))
        assertEquals(listOf("AUTH_CODE_TEST\r"), fake.stdinReceived)
        fake.close()
        assertTrue(fake.closed)
        assertFalse(fake.sendInputAndFlush("LATE\r"))

        val cardSrc = listOf(
            File("src/main/java/com/codegram/android/ui/chat/InlineCliAuthCard.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/InlineCliAuthCard.kt")
        ).first { it.exists() }.readText()
        assertTrue(cardSrc.contains("PasswordVisualTransformation"))
        assertTrue(cardSrc.contains("Open Browser"))
        assertTrue(cardSrc.contains("Verify"))
        assertTrue(cardSrc.contains("Cancel"))
        assertTrue(cardSrc.contains("Copy"))
        assertFalse(cardSrc.contains("moveTaskToBack("))

        val ctrlSrc = listOf(
            File("src/main/java/com/codegram/android/runtime/CliAuthSessionController.kt"),
            File("app/src/main/java/com/codegram/android/runtime/CliAuthSessionController.kt")
        ).first { it.exists() }.readText()
        assertTrue(ctrlSrc.contains("sendInputAndFlush"))
        assertTrue(ctrlSrc.contains("ExternalUrlDispatcher.openAuto"))
        assertTrue(ctrlSrc.contains("ExternalUrlDispatcher.openManual"))
        assertTrue(ctrlSrc.contains("savePendingCliAuthCommit"))
        assertTrue(ctrlSrc.contains("clearPendingCliAuth"))
    }
}
