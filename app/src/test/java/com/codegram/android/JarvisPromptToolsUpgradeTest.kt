package com.codegram.android

import com.codegram.android.runtime.JarvisAccessibilityPolicy
import com.codegram.android.runtime.JarvisAppMatcher
import com.codegram.android.runtime.JarvisAudioEngine
import com.codegram.android.runtime.JarvisBatteryFormatter
import com.codegram.android.runtime.JarvisBrainConfig
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisContactEntry
import com.codegram.android.runtime.JarvisContactMatchResult
import com.codegram.android.runtime.JarvisContactMatcher
import com.codegram.android.runtime.JarvisHardwarePolicy
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisOrbStyle
import com.codegram.android.runtime.JarvisToolChipEvent
import com.codegram.android.runtime.JarvisToolChipStatus
import com.codegram.android.runtime.JarvisYouTubeNodeFilter
import com.codegram.android.runtime.VoiceLanguageMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisPromptToolsUpgradeTest {

    @Test
    fun agentsMdExistsWithKeyRulesAndPaths() {
        val f = listOf(File("AGENTS.md"), File("../AGENTS.md")).firstOrNull { it.exists() }
        assertNotNull("AGENTS.md must exist at repo root", f)
        val txt = f!!.readText()
        assertTrue(txt.contains("JarvisLiveController.kt"))
        assertTrue(txt.contains("JarvisAccessibilityService.kt"))
        assertTrue(txt.contains("android-debug.yml"))
        assertTrue(txt.contains("/storage/emulated/0/CodeGram Debug/CodeGram-debug.apk"))
    }

    @Test
    fun contactMatcherDedupesExactMatchPrefersWhatsAppAndMasksLast4() {
        val entries = listOf(
            JarvisContactEntry("Rahul Sharma", "98765 43210", isWhatsAppAccount = false, isMobileType = true),
            JarvisContactEntry("Rahul Sharma", "+91 98765-43210", isWhatsAppAccount = true, isMobileType = false),
            JarvisContactEntry("Rahul Sharma Work", "+91 9123456789", isWhatsAppAccount = false, isMobileType = true)
        )
        val res = JarvisContactMatcher.matchContact("rahul sharma", entries)
        assertTrue(res is JarvisContactMatchResult.Matched)
        val matched = res as JarvisContactMatchResult.Matched
        assertEquals("919876543210", matched.waNumber)
        assertEquals("3210", matched.last4)
    }

    @Test
    fun contactMatcherReportsMultipleOnlyForDistinctPeople() {
        val entries = listOf(
            JarvisContactEntry("Amit Verma", "9811111111", isWhatsAppAccount = true),
            JarvisContactEntry("Amit Kumar", "9822222222", isWhatsAppAccount = true)
        )
        val res = JarvisContactMatcher.matchContact("Amit", entries)
        assertTrue(res is JarvisContactMatchResult.Multiple)
        val multi = res as JarvisContactMatchResult.Multiple
        assertEquals(2, multi.candidateNames.size)
    }

    @Test
    fun contactMatcherPrepends91For10DigitNumberAndHandlesNotFound() {
        assertEquals("919876543210", JarvisContactMatcher.toWhatsAppNumber("098765-43210"))
        val res = JarvisContactMatcher.matchContact(
            "ZzzUnknown",
            listOf(
                JarvisContactEntry("Mummy", "9000000001"),
                JarvisContactEntry("Papa", "9000000002"),
                JarvisContactEntry("Bhai", "9000000003")
            )
        )
        assertTrue(res is JarvisContactMatchResult.NotFound)
        assertEquals(3, (res as JarvisContactMatchResult.NotFound).suggestions.size)
    }

    @Test
    fun youtubeNodeFilterSkipsAdsShortsAndSelectsRealVideo() {
        assertFalse(JarvisYouTubeNodeFilter.isRealVideo("Sponsored", "Buy shoes now 10K views 30 seconds"))
        assertFalse(JarvisYouTubeNodeFilter.isRealVideo("Ad", "Special offer 5K views 15 seconds"))
        assertFalse(JarvisYouTubeNodeFilter.isRealVideo("Shorts", "Funny clip 2M views 45 seconds"))
        assertFalse(JarvisYouTubeNodeFilter.isRealVideo("Home", "Navigation button"))
        assertTrue(
            JarvisYouTubeNodeFilter.isRealVideo(
                "Kesariya - Brahmastra",
                "Kesariya - Brahmastra · 500M views · 4 minutes, 28 seconds"
            )
        )
        assertEquals(
            "Kesariya",
            JarvisYouTubeNodeFilter.extractTitle(
                "Kesariya - Brahmastra",
                "Kesariya - Brahmastra · 500M views · 4 minutes, 28 seconds"
            )
        )
    }

    @Test
    fun accessibilityPolicyRequiresActiveArmedFlagAndRespectsTtl() {
        val disarmed = JarvisAccessibilityPolicy.disarmed()
        assertFalse(disarmed.isActive(JarvisAccessibilityPolicy.ArmedMode.WHATSAPP_SEND, 1000L))
        assertFalse(disarmed.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, 1000L))

        val wa = JarvisAccessibilityPolicy.armWhatsApp("Mummy", "9876543210", nowMs = 5_000L)
        assertTrue(wa.isActive(JarvisAccessibilityPolicy.ArmedMode.WHATSAPP_SEND, 14_999L))
        assertFalse(wa.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, 6_000L))
        assertFalse(wa.isActive(JarvisAccessibilityPolicy.ArmedMode.WHATSAPP_SEND, 15_001L))
        assertTrue(wa.isExpired(15_001L))
        assertEquals("3210", wa.last4Digits)

        val yt = JarvisAccessibilityPolicy.armYouTube("lofi", nowMs = 2_000L)
        assertTrue(yt.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, 16_999L))
        assertFalse(yt.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, 17_001L))
    }

    @Test
    fun appMatcherSupportsFuzzySpellingAndReturnsThreeSuggestions() {
        val apps = listOf(
            "WhatsApp" to "com.whatsapp",
            "YouTube" to "com.google.android.youtube",
            "Chrome" to "com.android.chrome",
            "Camera" to "com.android.camera",
            "Settings" to "com.android.settings"
        )
        val fuzzy = JarvisAppMatcher.match("WatsAp", apps)
        assertEquals("com.whatsapp", fuzzy.matched?.second)

        val miss = JarvisAppMatcher.match("NonExistentAppXyz", apps)
        assertNull(miss.matched)
        assertEquals(3, miss.suggestions.size)
    }

    @Test
    fun batteryFormatterTrustsPluggedFlagAndReportsFullAsPooriCharge() {
        // USB plugged (2) even if status isn't CHARGING (e.g. 3 = DISCHARGING on buggy OEMs)
        assertTrue(JarvisBatteryFormatter.resolveCharging(pluggedCode = 2, statusCode = 3))
        assertEquals(
            "78%, charge ho rahi hai (USB)",
            JarvisBatteryFormatter.formatLine(percent = 78, pluggedCode = 2, statusCode = 3)
        )
        assertEquals(
            "100%, poori charge (AC)",
            JarvisBatteryFormatter.formatLine(percent = 100, pluggedCode = 1, statusCode = 5)
        )
        assertEquals(
            "42%, charge nahi ho rahi",
            JarvisBatteryFormatter.formatLine(percent = 42, pluggedCode = 0, statusCode = 3)
        )
    }

    @Test
    fun hardwareAliasesCompactToolCountAndEchoTailConstantStayIntact() {
        assertEquals(36, JarvisLiveProtocol.ALL_TOOL_NAMES.size)
        assertEquals("whatsapp_message", JarvisHardwarePolicy.resolveAliasAction("whatsapp_message"))
        assertEquals("play_youtube", JarvisHardwarePolicy.resolveAliasAction("play_youtube"))
        assertEquals("get_battery", JarvisHardwarePolicy.resolveAliasAction("get_battery"))
        assertEquals("set_torch", JarvisHardwarePolicy.normalizeAction("light"))
        assertEquals(350L, JarvisAudioEngine.POST_SPEECH_ECHO_TAIL_MS)
        assertEquals(JarvisOrbStyle.CLAY_3D, JarvisOrbStyle.fromId("clay_3d"))
        val chip = JarvisToolChipEvent("c1", "set_torch", "torch on", JarvisToolChipStatus.SUCCESS)
        assertEquals("torch on", chip.resultText)
    }

    @Test
    fun customDisplayNameInjectedIntoSystemPromptWithHonestToolRules() {
        val prompt = JarvisBrainEngine.buildFullSystemInstruction(
            brainConfig = JarvisBrainConfig(displayName = "Friday", clayThemeEnabled = true),
            languageMode = VoiceLanguageMode.AUTO,
            memories = emptyList(),
            journal = emptyList()
        )
        assertTrue(prompt.contains("You are Friday,"))
        assertTrue(prompt.contains("sent=true"))
        assertTrue(prompt.contains("auto_played=true"))
        assertTrue(prompt.contains("get_battery"))
    }
}
