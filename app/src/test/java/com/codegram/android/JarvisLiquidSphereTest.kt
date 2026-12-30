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
    }
}
