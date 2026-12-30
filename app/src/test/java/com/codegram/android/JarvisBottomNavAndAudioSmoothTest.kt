package com.codegram.android

import com.codegram.android.runtime.JarvisAudioEngine
import com.codegram.android.ui.voice.JarvisBottomTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisBottomNavAndAudioSmoothTest {

    @Test
    fun bottomNavHasExactlyFourDedicatedTabsInOrder() {
        assertEquals(
            listOf("Home", "Chat", "Memory", "More"),
            JarvisBottomTab.entries.map { it.label }
        )
    }

    @Test
    fun audioEngineUsesSmoothJitterBufferAndPreservesEchoTailConstant() {
        assertTrue(
            "AudioTrack buffer should be >= 400ms (19200B @ 24kHz 16-bit mono)",
            JarvisAudioEngine.OUTPUT_BUFFER_MIN_BYTES >= 19_200
        )
        assertTrue(JarvisAudioEngine.PLAYBACK_DRAIN_TAIL_MS >= JarvisAudioEngine.POST_SPEECH_ECHO_TAIL_MS)
        assertEquals(350L, JarvisAudioEngine.POST_SPEECH_ECHO_TAIL_MS)
    }

    @Test
    fun readOnlyChatTabHasNoComposerOrSendButton() {
        val base = listOf(File("app/src/main/java"), File("src/main/java")).first { it.exists() }
        val screenSrc = File(base, "com/codegram/android/ui/voice/JarvisLiveScreen.kt").readText()
        val chatStart = screenSrc.indexOf("private fun JarvisReadOnlyChatTab(")
        assertTrue("JarvisReadOnlyChatTab must exist", chatStart >= 0)
        val chatEnd = screenSrc.indexOf("private fun JarvisMemoryTab(", chatStart)
        val chatBody = screenSrc.substring(chatStart, if (chatEnd > chatStart) chatEnd else screenSrc.length)
        assertFalse("Read-only Chat tab must NOT contain BasicTextField", chatBody.contains("BasicTextField"))
        assertFalse("Read-only Chat tab must NOT contain TextField(", chatBody.contains("TextField("))
        assertFalse("Read-only Chat tab must NOT contain sendToAgy", chatBody.contains("sendToAgy"))
        assertTrue("Read-only Chat tab must label read-only", chatBody.contains("Read-only"))
    }

    @Test
    fun settingsHubGroupsAreCleanlyOrganizedWithoutDuplicates() {
        val base = listOf(File("app/src/main/java"), File("src/main/java")).first { it.exists() }
        val hubSrc = File(base, "com/codegram/android/ui/voice/JarvisSettingsHub.kt").readText()
        val brainStart = hubSrc.indexOf("private fun JarvisBrainSection(")
        val brainEnd = hubSrc.indexOf("private fun JarvisToolsSection(", brainStart)
        val brainBody = hubSrc.substring(brainStart, if (brainEnd > brainStart) brainEnd else hubSrc.length)
        assertFalse("Duplicate PERSONALITY PRESET must be removed from Brain section", brainBody.contains("PERSONALITY PRESET"))
        assertFalse("Duplicate CUSTOM BRAIN DIRECTIVE must be removed from Brain section", brainBody.contains("CUSTOM BRAIN DIRECTIVE"))
        assertTrue(brainBody.contains("RESPONSE STYLE"))
    }
}
