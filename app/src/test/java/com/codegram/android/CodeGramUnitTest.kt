package com.codegram.android

import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.pty.AnsiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeGramUnitTest {

    @Test
    fun secretMasker_redactsCommonTokens() {
        val sample = "key=sk-ant-api03-abcdefghijklmnop bearer Bearer eyJhbGciOiJIUzI1NiJ9.abcdefghi " +
            "gh=ghp_1234567890abcdefghij123456 google=AIzaSyA1234567890abcdefghij code=4/0AbCdEfGhIjKlMnOpQr"
        val masked = SecretMasker.mask(sample)
        assertFalse(masked.contains("sk-ant-api03-"))
        assertFalse(masked.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(masked.contains("ghp_1234567890"))
        assertFalse(masked.contains("AIzaSyA1234567890"))
        assertFalse(masked.contains("4/0AbCdEfGhIjKlMnOpQr"))
        assertTrue(masked.contains("[REDACTED]"))
    }

    @Test
    fun secretMasker_extractsOAuthCodeFromUrlOrRaw() {
        val url = "http://127.0.0.1/callback?state=xyz&code=4%2F0TestCode12345&scope=email"
        assertEquals("4/0TestCode12345", SecretMasker.extractOAuthCode(url))
        assertEquals("raw-auth-code-999", SecretMasker.extractOAuthCode("  raw-auth-code-999  "))
    }

    @Test
    fun secretMasker_extractsGoogleAuthUrl() {
        val ptyOut = "Open this URL:\nhttps://accounts.google.com/o/oauth2/v2/auth?client_id=123&scope=openid\nPaste code:"
        val extracted = SecretMasker.extractAuthUrl(ptyOut)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("https://accounts.google.com/"))
    }

    @Test
    fun agentRegistry_containsAllThreeAgents() {
        assertEquals(3, AgentRegistry.all.size)
        val ids = AgentRegistry.all.map { it.id }.toSet()
        assertTrue(ids.contains(AgentId.AGY))
        assertTrue(ids.contains(AgentId.CLAUDE))
        assertTrue(ids.contains(AgentId.OPENCODE))
        AgentRegistry.all.forEach { spec ->
            assertTrue(spec.installCommand.isNotBlank())
            assertTrue(spec.verifyCommand.isNotBlank())
            assertTrue(spec.loginCommand.isNotBlank())
        }
    }

    @Test
    fun ansiParser_stripsEscapeSequences() {
        val input = "\u001B[32mOn branch main\u001B[0m\n\u001B]0;title\u0007hello"
        assertEquals("On branch main\nhello", AnsiParser.stripAnsi(input))
    }
}
