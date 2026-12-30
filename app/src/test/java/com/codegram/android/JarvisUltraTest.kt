package com.codegram.android

import com.codegram.android.runtime.JarvisAlertPriority
import com.codegram.android.runtime.JarvisBubbleLayer
import com.codegram.android.runtime.JarvisEdgeSnapHelper
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisOverlayPolicy
import com.codegram.android.runtime.JarvisPendingConfirmation
import com.codegram.android.runtime.JarvisProactiveAlertQueue
import com.codegram.android.runtime.JarvisSafetyGate
import com.codegram.android.runtime.JarvisSurfaceMode
import com.codegram.android.runtime.JarvisSurfaceTransitions
import com.codegram.android.runtime.JarvisToolOutputSanitizer
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.VoiceLanguageMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisUltraTest {

    @Test
    fun orbPillFullStateTransitionsAndInAppVisibilityLogic() {
        assertEquals(JarvisSurfaceMode.MINI_PILL, JarvisSurfaceTransitions.onOrbTapped(JarvisSurfaceMode.MINI_ORB))
        assertEquals(JarvisSurfaceMode.MINI_ORB, JarvisSurfaceTransitions.onOrbTapped(JarvisSurfaceMode.MINI_PILL))
        assertEquals(JarvisSurfaceMode.FULL_STAGE, JarvisSurfaceTransitions.onExpandToFull())
        assertEquals(JarvisSurfaceMode.MINI_ORB, JarvisSurfaceTransitions.onLeaveFullStage(isSessionActive = true))
        assertEquals(JarvisSurfaceMode.HIDDEN, JarvisSurfaceTransitions.onLeaveFullStage(isSessionActive = false))

        assertTrue(JarvisSurfaceTransitions.shouldShowInAppBubble(isOnJarvisScreen = false, isSessionActive = true, hasSystemOverlayVisible = false))
        assertFalse(JarvisSurfaceTransitions.shouldShowInAppBubble(isOnJarvisScreen = true, isSessionActive = true, hasSystemOverlayVisible = false))
        assertFalse(JarvisSurfaceTransitions.shouldShowInAppBubble(isOnJarvisScreen = false, isSessionActive = false, hasSystemOverlayVisible = false))
        assertFalse(JarvisSurfaceTransitions.shouldShowInAppBubble(isOnJarvisScreen = false, isSessionActive = true, hasSystemOverlayVisible = true))

        assertEquals(JarvisBubbleLayer.NONE, JarvisSurfaceTransitions.resolveBubbleLayer(false, true, false, true))
        assertEquals(JarvisBubbleLayer.NONE, JarvisSurfaceTransitions.resolveBubbleLayer(true, true, true, true))
        assertEquals(JarvisBubbleLayer.IN_APP_BUBBLE, JarvisSurfaceTransitions.resolveBubbleLayer(true, true, false, true))
        assertEquals(JarvisBubbleLayer.SYSTEM_OVERLAY, JarvisSurfaceTransitions.resolveBubbleLayer(true, false, false, true))
        assertEquals(JarvisBubbleLayer.NONE, JarvisSurfaceTransitions.resolveBubbleLayer(true, false, false, false))
    }

    @Test
    fun edgeSnapCalculationClampsToNearestEdgeAndSafeVerticalBounds() {
        val snapRight = JarvisEdgeSnapHelper.snapToNearestEdge(
            currentXPx = 700f,
            currentYPx = 5000f,
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            bubbleSizePx = 150f,
            horizontalMarginPx = 20f,
            topMarginPx = 100f,
            bottomMarginPx = 200f
        )
        assertTrue(snapRight.snappedRight)
        assertEquals(910f, snapRight.xPx, 0.01f)
        assertEquals(2050f, snapRight.yPx, 0.01f)

        val snapLeft = JarvisEdgeSnapHelper.snapToNearestEdge(
            currentXPx = 80f,
            currentYPx = -50f,
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            bubbleSizePx = 150f,
            horizontalMarginPx = 20f,
            topMarginPx = 100f,
            bottomMarginPx = 200f
        )
        assertFalse(snapLeft.snappedRight)
        assertEquals(20f, snapLeft.xPx, 0.01f)
        assertEquals(100f, snapLeft.yPx, 0.01f)
    }

    @Test
    fun overlayPermissionPromptsOnceAndFallsBackSilentlyWhenDenied() {
        assertTrue(JarvisOverlayPolicy.shouldPromptOverlayOnce(alreadyPrompted = false, canDrawOverlays = false, sdkInt = 34))
        assertFalse(JarvisOverlayPolicy.shouldPromptOverlayOnce(alreadyPrompted = true, canDrawOverlays = false, sdkInt = 34))
        assertFalse(JarvisOverlayPolicy.shouldPromptOverlayOnce(alreadyPrompted = false, canDrawOverlays = true, sdkInt = 34))
        assertFalse(JarvisOverlayPolicy.shouldPromptOverlayOnce(alreadyPrompted = false, canDrawOverlays = false, sdkInt = 22))
    }

    @Test
    fun safetyGateRequiresBothSpokenAndOnScreenConfirmationForTriggerCiAndDestructiveActions() {
        assertEquals("trigger_ci", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_TRIGGER_CI, mapOf("reason" to "run debug build")))
        assertEquals("force_push", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "git reset --hard HEAD~1")))
        assertEquals("force_push", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "git push --force origin main")))
        assertEquals("delete", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "rm -rf build/cache")))
        assertNull(JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_READ_TERMINAL_TAIL, emptyMap()))
        assertNull(JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_GET_GIT_STATUS_AND_DIFF, emptyMap()))

        assertTrue(JarvisSafetyGate.isSpokenConfirmation("yes confirm"))
        assertTrue(JarvisSafetyGate.isSpokenConfirmation("haan kar do"))
        assertFalse(JarvisSafetyGate.isSpokenConfirmation("cancel confirm"))
        assertTrue(JarvisSafetyGate.isSpokenCancel("mat karo"))
        assertTrue(JarvisSafetyGate.isSpokenCancel("cancel"))

        val initial = JarvisPendingConfirmation("1", "c1", JarvisLiveProtocol.TOOL_TRIGGER_CI, "trigger_ci", "Run CI", "main")
        assertFalse(JarvisSafetyGate.isFullyApproved(initial))
        assertFalse(JarvisSafetyGate.isFullyApproved(initial.copy(onScreenApproved = true)))
        assertFalse(JarvisSafetyGate.isFullyApproved(initial.copy(spokenConfirmed = true)))
        assertTrue(JarvisSafetyGate.isFullyApproved(initial.copy(onScreenApproved = true, spokenConfirmed = true)))
    }

    @Test
    fun terminalTailTruncatesTo40LinesStripsAnsiAndRedactsSecrets() {
        val lines = (1..65).map { idx ->
            when (idx) {
                60 -> "\u001B[31mError\u001B[0m key=AIzaSySecret1234567890abcdef"
                61 -> "Authorization: Bearer super_secret_token_987654"
                62 -> "token=ghp_1234567890abcdefghij"
                else -> "line $idx output"
            }
        } + listOf("", "   ")
        val tail = JarvisToolOutputSanitizer.tailTerminalLines(lines.joinToString("\n"), maxLines = 40)
        val outLines = tail.lines()
        assertEquals(40, outLines.size)
        assertTrue(outLines.first().contains("line 26"))
        assertTrue(outLines.last().contains("line 65"))
        assertFalse(tail.contains("\u001B[31m"))
        assertFalse(tail.contains("AIzaSySecret1234567890abcdef"))
        assertFalse(tail.contains("super_secret_token_987654"))
        assertFalse(tail.contains("ghp_1234567890abcdefghij"))
        assertTrue(tail.contains("[REDACTED]"))
    }

    @Test
    fun proactiveAlertQueueCoalescesRapidStepsPrioritizesCiAndPreventsOverlap() {
        val q = JarvisProactiveAlertQueue(minCooldownMs = 2_000L)
        q.enqueue(JarvisAlertPriority.STEP, "Step done: read file", nowMs = 1_000L)
        q.enqueue(JarvisAlertPriority.STEP, "Step done: edit file", nowMs = 1_200L)
        q.enqueue(JarvisAlertPriority.STEP, "Step done: run test", nowMs = 1_400L)
        assertEquals(1, q.pendingCount())

        // Never overlaps while Jarvis is speaking or mid-turn
        assertNull(q.pollNextIfReady(isJarvisSpeaking = true, isTurnInProgress = false, nowMs = 5_000L))
        assertNull(q.pollNextIfReady(isJarvisSpeaking = false, isTurnInProgress = true, nowMs = 5_000L))

        // Higher priority CI alert jumps ahead of coalesced STEP alert
        q.enqueue(JarvisAlertPriority.CI, "CI build green run 42", nowMs = 1_500L)
        val first = q.pollNextIfReady(isJarvisSpeaking = false, isTurnInProgress = false, nowMs = 2_000L)
        assertNotNull(first)
        assertEquals(JarvisAlertPriority.CI, first!!.priority)

        // Cooldown prevents cutting off immediately after first alert
        assertNull(q.pollNextIfReady(isJarvisSpeaking = false, isTurnInProgress = false, nowMs = 3_000L))

        val second = q.pollNextIfReady(isJarvisSpeaking = false, isTurnInProgress = false, nowMs = 4_500L)
        assertNotNull(second)
        assertEquals(JarvisAlertPriority.STEP, second!!.priority)
        assertTrue(second.message.contains("3 steps finished"))
        assertTrue(second.message.contains("run test"))
        assertEquals(0, q.pendingCount())
    }

    @Test
    fun newCodingBrainToolsRegisteredAsNonBlockingAndRespectToggleFilter() {
        val setup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.CHARON,
                languageMode = VoiceLanguageMode.AUTO
            )
        ).getJSONObject("setup")
        val fns = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until fns.length()).map { fns.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.contains(JarvisLiveProtocol.TOOL_READ_TERMINAL_TAIL))
        assertTrue(names.contains(JarvisLiveProtocol.TOOL_GET_GIT_STATUS_AND_DIFF))
        assertTrue(names.contains(JarvisLiveProtocol.TOOL_READ_ACTIVE_FILE))
        assertTrue(names.contains(JarvisLiveProtocol.TOOL_RUN_BUILD_CHECK))
        assertTrue(names.contains(JarvisLiveProtocol.TOOL_TRIGGER_CI))
        // gemini-live-1 omits NON_BLOCKING; gemini-4-live with HIGH thinking includes it
        for (i in 0 until fns.length()) {
            assertFalse(fns.getJSONObject(i).has("behavior"))
        }
        val g4Setup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = com.codegram.android.runtime.JarvisLiveModel.GEMINI_4_LIVE,
                voice = JarvisVoicePreset.CHARON,
                languageMode = VoiceLanguageMode.AUTO,
                thinkingLevel = com.codegram.android.runtime.JarvisThinkingLevel.HIGH
            )
        ).getJSONObject("setup")
        val g4Fns = g4Setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals("NON_BLOCKING", g4Fns.getJSONObject(0).getString("behavior"))
    }

    @Test
    fun manifestAndJarvisServiceEnforceAndroid14MicrophoneFgsAndZeroForbiddenCalls() {
        val manifestFile = File("app/src/main/AndroidManifest.xml").takeIf { it.isFile }
            ?: File("src/main/AndroidManifest.xml")
        val manifest = manifestFile.readText()
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE"))
        assertTrue(manifest.contains("android.permission.SYSTEM_ALERT_WINDOW"))
        assertTrue(manifest.contains("android:name=\".voice.JarvisLiveService\""))
        assertTrue(manifest.contains("android:foregroundServiceType=\"microphone\""))
        assertTrue(manifest.contains("android:name=\".voice.JarvisQuickTileService\""))
        assertTrue(manifest.contains("android.permission.BIND_QUICK_SETTINGS_TILE"))

        val serviceFile = File("app/src/main/java/com/codegram/android/voice/JarvisLiveService.kt").takeIf { it.isFile }
            ?: File("src/main/java/com/codegram/android/voice/JarvisLiveService.kt")
        val serviceCode = serviceFile.readText()
        assertFalse("Service must NEVER use fullScreenIntent", serviceCode.contains("setFullScreenIntent("))
        assertFalse("Service must NEVER call startActivity", serviceCode.contains("startActivity("))
        assertFalse("Service must NEVER use Android TextToSpeech", serviceCode.contains("android.speech.tts"))
        assertTrue(serviceCode.contains("IMPORTANCE_LOW"))
        assertTrue(serviceCode.contains("setSilent(true)"))
    }
}
