package com.codegram.android

import com.codegram.android.runtime.AutoOpenUrlDebouncer
import com.codegram.android.runtime.CliBridgeProtocol
import com.codegram.android.runtime.ExternalUrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExternalUrlBridgeTest {

    @Test
    fun externalUrlPolicy_allowsOnlyHttpAndHttps() {
        val google = "https://accounts.google.com/o/oauth2/v2/auth?client_id=abc&redirect_uri=http%3A%2F%2Flocalhost"
        assertEquals(google, ExternalUrlPolicy.sanitize(google))
        assertTrue(ExternalUrlPolicy.isAllowed(google))
        assertEquals("accounts.google.com", ExternalUrlPolicy.host(google))

        val localCallback = "http://localhost:8085/callback?code=test"
        assertEquals(localCallback, ExternalUrlPolicy.sanitize(localCallback))
        assertTrue(ExternalUrlPolicy.isAllowed("HTTP://example.com/path"))
        assertTrue(ExternalUrlPolicy.isAllowed("  https://github.com/login/device  "))

        // Strictly reject non-http(s) schemes and malformed payloads.
        assertNull(ExternalUrlPolicy.sanitize("file:///etc/passwd"))
        assertNull(ExternalUrlPolicy.sanitize("content://com.example.provider/token"))
        assertNull(ExternalUrlPolicy.sanitize("javascript:alert(1)"))
        assertNull(ExternalUrlPolicy.sanitize("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(ExternalUrlPolicy.sanitize("ftp://example.com/file"))
        assertNull(ExternalUrlPolicy.sanitize("https://"))
        assertNull(ExternalUrlPolicy.sanitize("http:///missing-host"))
        assertNull(ExternalUrlPolicy.sanitize(""))
        assertNull(ExternalUrlPolicy.sanitize("   "))
        assertNull(ExternalUrlPolicy.sanitize("https://example.com/\nfile"))
        assertNull(ExternalUrlPolicy.sanitize("https://example.com/\\evil"))
        assertNull(ExternalUrlPolicy.sanitize("https://example.com/" + "a".repeat(9000)))
        assertFalse(ExternalUrlPolicy.isAllowed("javascript:alert(1)"))
    }

    @Test
    fun autoOpenDebouncer_suppressesRapidDuplicatesWithinAttemptOnly() {
        val debouncer = AutoOpenUrlDebouncer(windowMs = 3000L)
        val url = "https://github.com/login/device"
        val other = "https://accounts.google.com/o/oauth2/v2/auth?state=1"

        assertTrue(debouncer.shouldAutoOpen(url, "auth-1", 1_000L))
        assertFalse(debouncer.shouldAutoOpen(url, "auth-1", 1_100L))
        assertFalse(debouncer.shouldAutoOpen(url, "auth-1", 3_999L))

        // Different URL is always allowed, even in the same attempt.
        assertTrue(debouncer.shouldAutoOpen(other, "auth-1", 4_100L))
        // A new auth attempt may open the same URL immediately.
        assertTrue(debouncer.shouldAutoOpen(other, "auth-2", 4_200L))
        // After the debounce window the same URL may reopen.
        assertTrue(debouncer.shouldAutoOpen(other, "auth-2", 7_200L))

        // Null attempt ids still suppress rapid duplicates from the generic terminal bridge.
        assertTrue(debouncer.shouldAutoOpen(url, null, 8_000L))
        assertFalse(debouncer.shouldAutoOpen(url, null, 8_500L))

        debouncer.reset()
        assertTrue(debouncer.shouldAutoOpen(url, null, 8_600L))
    }

    @Test
    fun cliBridgeProtocol_parsesAtomicUrlSpoolAndRejectsInvalidSchemes() {
        val parsed = CliBridgeProtocol.parseUrlRequest(
            """{"type":"open_url","url":"https://github.com/login/device","attempt_id":"auth_1","ts":1234,"pid":77}"""
        )
        assertNotNull(parsed)
        assertEquals("https://github.com/login/device", parsed!!.url)
        assertEquals("auth_1", parsed.attemptId)
        assertEquals(1234L, parsed.timestampMs)
        assertEquals(77L, parsed.pid)

        val noAttempt = CliBridgeProtocol.parseUrlRequest(
            """{"type":"open_url","url":"https://example.com/login","ts":9}"""
        )
        assertNotNull(noAttempt)
        assertNull(noAttempt!!.attemptId)

        assertNull(CliBridgeProtocol.parseUrlRequest("""{"type":"open_url","url":"file:///etc/passwd"}"""))
        assertNull(CliBridgeProtocol.parseUrlRequest("""{"type":"open_url","url":"javascript:alert(1)"}"""))
        assertNull(CliBridgeProtocol.parseUrlRequest("""{"type":"other","url":"https://example.com"}"""))
        assertNull(CliBridgeProtocol.parseUrlRequest("not json"))
        assertNull(CliBridgeProtocol.parseUrlRequest(""))
    }

    @Test
    fun urlBridgeScriptsAndHostMount_useSpoolValidationAndZeroLocalhostPorts() {
        fun source(rel: String): String =
            listOf(File("src/main/$rel"), File("app/src/main/$rel"))
                .first { it.exists() }
                .readText()

        val openUrl = source("assets/runtime/codegram-open-url")
        assertTrue(openUrl.contains("/run/codegram"))
        assertTrue(openUrl.contains("\"type\":\"open_url\""))
        assertTrue(openUrl.contains("mv -f"))
        assertTrue(openUrl.contains("http://*|https://*"))
        assertFalse(openUrl.contains("localhost"))

        val termuxOpen = source("assets/runtime/termux-open-url")
        assertTrue(termuxOpen.contains("codegram-open-url"))
        assertFalse(termuxOpen.contains("localhost"))

        val proot = source("java/com/codegram/android/runtime/PRootLauncher.kt")
        assertTrue(proot.contains("CliBridgeProtocol.HOST_BRIDGE_DIR_NAME"))
        assertTrue(proot.contains("CliBridgeProtocol.GUEST_BRIDGE_DIR"))
        assertTrue(proot.contains("CliBridgeProtocol.HOST_URL_SPOOL_DIR_NAME"))

        val dispatcher = source("java/com/codegram/android/runtime/ExternalUrlDispatcher.kt")
        assertTrue(dispatcher.contains("Intent.ACTION_VIEW"))
        assertTrue(dispatcher.contains("FLAG_ACTIVITY_NEW_TASK"))
        assertTrue(dispatcher.contains("fun openManual"))
        assertTrue(dispatcher.contains("postOpenUrlNotification"))

        val mainActivity = source("java/com/codegram/android/MainActivity.kt")
        assertTrue(mainActivity.contains("ExternalUrlDispatcher.openManual"))
    }
}
