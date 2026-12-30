package com.codegram.android

import com.codegram.android.runtime.JarvisFastPathAction
import com.codegram.android.runtime.JarvisFastPathRouter
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisPendingConfirmation
import com.codegram.android.runtime.JarvisQuotaAutopilot
import com.codegram.android.runtime.JarvisSafetyGate
import com.codegram.android.runtime.JarvisSystemStatsParser
import com.codegram.android.runtime.JarvisToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisPhase4UpgradeTest {

    @Test
    fun optionBVoiceOnlyConfirmationRejectsBareHaanAndUntrustedData() {
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("haan"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("yes"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("ok"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("haan confirm", source = "log"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("yes confirm", source = "web"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("confirm kar do", source = "tool_output"))
        assertFalse(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("cancel confirm"))

        assertTrue(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("haan confirm"))
        assertTrue(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("yes confirm"))
        assertTrue(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("confirm kar do"))
        assertTrue(JarvisSafetyGate.isStrictVoiceOnlyConfirmation("हां कन्फर्म"))

        val p = JarvisPendingConfirmation(
            id = "v1",
            toolCallId = "tc1",
            toolName = JarvisLiveProtocol.TOOL_UNINSTALL_APP,
            actionType = "uninstall",
            title = "Uninstall?",
            detail = "com.example",
            target = "com.example",
            spokenConfirmed = true,
            createdAtMs = 1_000L
        )
        assertTrue(JarvisSafetyGate.canExecuteVoiceOnly(p, "uninstall", "com.example", nowMs = 2_000L))
        assertFalse(JarvisSafetyGate.canExecuteVoiceOnly(p, "delete", "com.example", nowMs = 2_000L))
        assertFalse(JarvisSafetyGate.canExecuteVoiceOnly(p, "uninstall", "other.pkg", nowMs = 2_000L))
        assertFalse(JarvisSafetyGate.canExecuteVoiceOnly(p.copy(consumed = true), "uninstall", "com.example", nowMs = 2_000L))
        assertFalse(JarvisSafetyGate.canExecuteVoiceOnly(p, "uninstall", "com.example", nowMs = 62_000L))
    }

    @Test
    fun fastPathRouterHandlesEnglishHinglishAndDevanagariInstantCommands() {
        assertEquals(JarvisFastPathAction.ListAccounts, JarvisFastPathRouter.route("kitne account add hain"))
        assertEquals(JarvisFastPathAction.ListAccounts, JarvisFastPathRouter.route("कितने अकाउंट हैं"))
        assertEquals(JarvisFastPathAction.CompareAccountsQuota, JarvisFastPathRouter.route("kis account mein sabse zyada quota hai"))
        assertEquals(JarvisFastPathAction.CheckQuota, JarvisFastPathRouter.route("quota batao"))
        assertEquals(JarvisFastPathAction.CheckQuota, JarvisFastPathRouter.route("कोटा बताओ"))
        assertEquals(JarvisFastPathAction.SwitchAccount("next"), JarvisFastPathRouter.route("doosra account laga do"))
        assertEquals(JarvisFastPathAction.OpenScreen("terminal"), JarvisFastPathRouter.route("terminal kholo"))
        assertEquals(JarvisFastPathAction.OpenScreen("usage"), JarvisFastPathRouter.route("open usage"))
        assertEquals(JarvisFastPathAction.BuildStatus, JarvisFastPathRouter.route("build kahan tak pahuncha"))
        assertEquals(JarvisFastPathAction.GitSummary, JarvisFastPathRouter.route("maine abhi kya badla"))
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("battery kitni hai"))
        assertEquals(JarvisFastPathAction.StopActiveTurn, JarvisFastPathRouter.route("task stop karo"))
        assertEquals(JarvisFastPathAction.MasterPromptSheet, JarvisFastPathRouter.route("मुझे अपना प्रॉम्प्ट देना है"))
        assertNull(JarvisFastPathRouter.route("tell me a quick joke about Kotlin"))
    }

    @Test
    fun quotaAutopilotAndSystemStatsParserStayHonest() {
        assertTrue(
            JarvisQuotaAutopilot.shouldOfferBackupSwitch(
                weeklyRemainingPct = 10, fiveHourRemainingPct = 80,
                inactiveHealthyAccountCount = 1, isTurnRunning = false, alreadyOfferedThisSession = false
            )
        )
        assertFalse(
            JarvisQuotaAutopilot.shouldOfferBackupSwitch(
                weeklyRemainingPct = 10, fiveHourRemainingPct = 10,
                inactiveHealthyAccountCount = 1, isTurnRunning = true, alreadyOfferedThisSession = false
            )
        )
        assertFalse(
            JarvisQuotaAutopilot.shouldOfferBackupSwitch(
                weeklyRemainingPct = 5, fiveHourRemainingPct = 5,
                inactiveHealthyAccountCount = 0, isTurnRunning = false, alreadyOfferedThisSession = false
            )
        )
        val brief = JarvisQuotaAutopilot.buildStartupBriefing(
            repo = "org/app", branch = "main", savedAccountsCount = 3,
            activeAccount = "a@gmail.com", quotaSummary = "weekly 70% remaining", ciStatus = "Green"
        )
        assertTrue(brief.contains("org/app (main)"))
        assertTrue(brief.contains("3 account(s)"))

        val swap = JarvisSystemStatsParser.parseMemInfoSwapMb("SwapTotal:       2097152 kB\nSwapFree:        1048576 kB\n")
        assertEquals(2048L to 1024L, swap)
        assertEquals("Normal", JarvisSystemStatsParser.formatThermalStatus(0))
        assertEquals("Severe", JarvisSystemStatsParser.formatThermalStatus(3))
        assertEquals("unavailable", JarvisSystemStatsParser.CPU_LOAD_BLOCKED_LABEL)
    }

    @Test
    fun confirmationCardRemovedFromUiAndAll34ToolsRegistered() {
        val base = File("app/src/main/java").takeIf { it.isDirectory } ?: File("src/main/java")
        val stageSrc = File(base, "com/codegram/android/ui/voice/JarvisLiveScreen.kt").readText()
        val bubbleSrc = File(base, "com/codegram/android/ui/voice/JarvisMiniBubbleOverlay.kt").readText()
        assertFalse("Confirmation card must be removed from JarvisLiveScreen", stageSrc.contains("JarvisSafetyConfirmCard("))
        assertFalse("Confirmation card must be removed from JarvisMiniBubbleOverlay", bubbleSrc.contains("JarvisSafetyConfirmCard("))

        assertEquals(35, JarvisLiveProtocol.ALL_TOOL_NAMES.size)
        JarvisLiveProtocol.ALL_TOOL_NAMES.forEach { name ->
            assertNotNull("Missing tool spec for $name", JarvisToolRegistry.specFor(name))
        }
    }
}
