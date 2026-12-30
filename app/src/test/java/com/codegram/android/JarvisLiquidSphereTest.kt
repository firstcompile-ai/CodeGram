package com.codegram.android

import com.codegram.android.runtime.JarvisLiquidSpherePhysics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisLiquidSphereTest {

    @Test
    fun freePlacementNeverSnapsToEdgeAndCenterStaysCenter() {
        val bounds = JarvisLiquidSpherePhysics.safeBounds(
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            bubbleSizePx = 160f,
            horizontalMarginPx = 24f,
            topMarginPx = 120f,
            bottomMarginPx = 220f
        )
        val centerX = (1080f - 160f) / 2f
        val centerY = (2400f - 160f) / 2f
        val (rx, ry) = JarvisLiquidSpherePhysics.clampFreePosition(centerX, centerY, bounds)
        assertEquals(centerX, rx, 0.01f)
        assertEquals(centerY, ry, 0.01f)

        val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(-200f, 9999f, bounds)
        assertEquals(24f, cx, 0.01f)
        assertEquals(2020f, cy, 0.01f)
    }

    @Test
    fun flingBounceReflectsAndDampsVelocityInsideBounds() {
        val bounds = JarvisLiquidSpherePhysics.Bounds(minX = 20f, maxX = 900f, minY = 80f, maxY = 2000f)
        val step = JarvisLiquidSpherePhysics.stepFling(
            x = 895f,
            y = 500f,
            vx = 1800f,
            vy = 0f,
            dtSec = 0.016f,
            bounds = bounds,
            restitution = 0.60f
        )
        assertTrue(step.bounced)
        assertEquals(900f, step.x, 0.01f)
        assertTrue("Velocity must reflect left after hitting right wall", step.vx < 0f)
        assertTrue("Reflected speed must be damped", kotlin.math.abs(step.vx) < 1800f * 0.61f)
    }

    @Test
    fun wobbleTrailDismissZoneAndPillAnchoringWorkCleanly() {
        val w = JarvisLiquidSpherePhysics.computeWobble(vx = 1500f, vy = 100f)
        assertTrue(w.scaleX > 1f)
        assertTrue(w.scaleY < 1f)
        assertTrue(w.tiltDegrees > 0f)

        assertFalse(JarvisLiquidSpherePhysics.shouldEmitTrail(10f, 10f))
        assertTrue(JarvisLiquidSpherePhysics.shouldEmitTrail(500f, 200f))

        val inside = JarvisLiquidSpherePhysics.evaluateDismissZone(
            bubbleX = 460f, bubbleY = 2000f, bubbleSizePx = 160f,
            dismissCenterX = 540f, dismissCenterY = 2080f, hitRadiusPx = 140f
        )
        assertTrue(inside.isInside)
        assertTrue(inside.pullFactor > 0f)

        val outside = JarvisLiquidSpherePhysics.evaluateDismissZone(
            bubbleX = 100f, bubbleY = 300f, bubbleSizePx = 160f,
            dismissCenterX = 540f, dismissCenterY = 2080f, hitRadiusPx = 140f
        )
        assertFalse(outside.isInside)
        assertEquals(0f, outside.pullFactor, 0.001f)

        // Pill near right edge stays fully inside screen
        val (px, py) = JarvisLiquidSpherePhysics.anchorMiniPill(
            bubbleX = 950f, bubbleY = 500f, bubbleSizePx = 150f,
            pillWidthPx = 600f, pillHeightPx = 150f,
            containerWidthPx = 1080f, containerHeightPx = 2400f,
            marginPx = 24f, topMarginPx = 120f, bottomMarginPx = 200f
        )
        assertEquals(456f, px, 0.01f)
        assertEquals(500f, py, 0.01f)
        assertEquals(4, JarvisLiquidSpherePhysics.TRAIL_CAPACITY)
    }

    @Test
    fun miniPillAutoCollapseIdleDimLiveModesAndSubtitlesWorkProperly() {
        // 4s mini pill auto-collapse & reset on interaction
        assertFalse(JarvisLiquidSpherePhysics.shouldAutoCollapsePill(isExpanded = false, lastInteractionAtMs = 1_000L, nowMs = 9_000L))
        assertFalse(JarvisLiquidSpherePhysics.shouldAutoCollapsePill(isExpanded = true, lastInteractionAtMs = 5_000L, nowMs = 8_999L))
        assertTrue(JarvisLiquidSpherePhysics.shouldAutoCollapsePill(isExpanded = true, lastInteractionAtMs = 5_000L, nowMs = 9_000L))

        // Idle soft dim after 5s; snaps to 1.0f on touch/drag/speaking/thinking/tool/expanded
        assertEquals(
            1.0f,
            JarvisLiquidSpherePhysics.resolveIdleAlpha(
                com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                isMuted = false, isInteracting = false, isExpanded = false, lastActiveAtMs = 1_000L, nowMs = 5_999L
            ),
            0.001f
        )
        assertEquals(
            JarvisLiquidSpherePhysics.IDLE_DIM_ALPHA,
            JarvisLiquidSpherePhysics.resolveIdleAlpha(
                com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                isMuted = false, isInteracting = false, isExpanded = false, lastActiveAtMs = 1_000L, nowMs = 6_000L
            ),
            0.001f
        )
        assertEquals(
            1.0f,
            JarvisLiquidSpherePhysics.resolveIdleAlpha(
                com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                isMuted = false, isInteracting = true, isExpanded = false, lastActiveAtMs = 1_000L, nowMs = 20_000L
            ),
            0.001f
        )
        assertEquals(
            1.0f,
            JarvisLiquidSpherePhysics.resolveIdleAlpha(
                com.codegram.android.runtime.JarvisConnectionState.SPEAKING,
                isMuted = false, isInteracting = false, isExpanded = false, lastActiveAtMs = 1_000L, nowMs = 20_000L
            ),
            0.001f
        )
        assertEquals(
            1.0f,
            JarvisLiquidSpherePhysics.resolveIdleAlpha(
                com.codegram.android.runtime.JarvisConnectionState.TOOL_RUNNING,
                isMuted = false, isInteracting = false, isExpanded = false, lastActiveAtMs = 1_000L, nowMs = 20_000L
            ),
            0.001f
        )

        // Live state animation mode mapping
        assertEquals(
            JarvisLiquidSpherePhysics.VisualMode.MUTED,
            JarvisLiquidSpherePhysics.resolveVisualMode(com.codegram.android.runtime.JarvisConnectionState.SPEAKING, isMuted = true)
        )
        assertEquals(
            JarvisLiquidSpherePhysics.VisualMode.LISTENING,
            JarvisLiquidSpherePhysics.resolveVisualMode(com.codegram.android.runtime.JarvisConnectionState.LISTENING, isMuted = false)
        )
        assertEquals(
            JarvisLiquidSpherePhysics.VisualMode.THINKING,
            JarvisLiquidSpherePhysics.resolveVisualMode(com.codegram.android.runtime.JarvisConnectionState.THINKING, isMuted = false)
        )
        assertEquals(
            JarvisLiquidSpherePhysics.VisualMode.SPEAKING,
            JarvisLiquidSpherePhysics.resolveVisualMode(com.codegram.android.runtime.JarvisConnectionState.SPEAKING, isMuted = false)
        )
        assertEquals(
            JarvisLiquidSpherePhysics.VisualMode.TOOL_RUNNING,
            JarvisLiquidSpherePhysics.resolveVisualMode(com.codegram.android.runtime.JarvisConnectionState.TOOL_RUNNING, isMuted = false)
        )

        // Dynamic live subtitles
        assertEquals(
            "Waiting for approval...",
            JarvisLiquidSpherePhysics.resolveLiveSubtitle(
                com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                activeToolLabel = "",
                pendingTitle = "Merge PR?",
                isMuted = false
            )
        )
        assertEquals(
            "Read active file...",
            JarvisLiquidSpherePhysics.resolveLiveSubtitle(
                com.codegram.android.runtime.JarvisConnectionState.TOOL_RUNNING,
                activeToolLabel = "read_active_file",
                pendingTitle = null,
                isMuted = false
            )
        )
        assertEquals(
            "Listening...",
            JarvisLiquidSpherePhysics.resolveLiveSubtitle(
                com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                activeToolLabel = "",
                pendingTitle = null,
                isMuted = false
            )
        )
    }

    @Test
    fun bubbleV2CleanupAndOverlayEngineInvariantsHold() {
        val base = java.io.File("app/src/main/java").takeIf { it.isDirectory } ?: java.io.File("src/main/java")
        val screenSrc = java.io.File(base, "com/codegram/android/ui/voice/JarvisLiveScreen.kt").readText()
        assertFalse("Say Hello Test button must be removed", screenSrc.contains("Say Hello Test"))

        val overlaySrc = java.io.File(base, "com/codegram/android/voice/JarvisOverlayManager.kt").readText()
        assertTrue(overlaySrc.contains("Choreographer.FrameCallback"))
        assertTrue(overlaySrc.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue(overlaySrc.contains("LAYER_TYPE_HARDWARE"))
        assertTrue(overlaySrc.contains("MINI_PILL_AUTO_COLLAPSE_MS"))
    }
}
