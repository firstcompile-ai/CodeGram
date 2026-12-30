package com.codegram.android.runtime

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Pure JVM physics & geometry engine for the playful 3D Glassmorphic Liquid Sphere bubble.
 * Zero forced edge snapping — the sphere rests anywhere inside safe screen bounds (including center).
 */
object JarvisLiquidSpherePhysics {
    const val DEFAULT_RESTITUTION = 0.60f
    const val DEFAULT_FRICTION_PER_FRAME = 0.92f
    const val STOP_SPEED_PX_PER_SEC = 45f
    const val TRAIL_CAPACITY = 5
    const val TRAIL_MIN_SPEED_PX_PER_SEC = 90f

    data class Bounds(
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float
    ) {
        fun clampX(x: Float): Float = x.coerceIn(minX, maxX.coerceAtLeast(minX))
        fun clampY(y: Float): Float = y.coerceIn(minY, maxY.coerceAtLeast(minY))
    }

    data class FlingStep(
        val x: Float,
        val y: Float,
        val vx: Float,
        val vy: Float,
        val bounced: Boolean,
        val bounceStrength: Float,
        val isMoving: Boolean
    )

    data class WobbleState(
        val scaleX: Float,
        val scaleY: Float,
        val tiltDegrees: Float
    )

    data class DismissZoneResult(
        val isInside: Boolean,
        val pullFactor: Float,
        val snappedX: Float,
        val snappedY: Float
    )

    data class TrailPoint(val x: Float, val y: Float)

    fun safeBounds(
        containerWidthPx: Float,
        containerHeightPx: Float,
        bubbleSizePx: Float,
        horizontalMarginPx: Float,
        topMarginPx: Float,
        bottomMarginPx: Float
    ): Bounds {
        val minX = horizontalMarginPx.coerceAtLeast(0f)
        val maxX = (containerWidthPx - bubbleSizePx - horizontalMarginPx).coerceAtLeast(minX)
        val minY = topMarginPx.coerceAtLeast(0f)
        val maxY = (containerHeightPx - bubbleSizePx - bottomMarginPx).coerceAtLeast(minY)
        return Bounds(minX, maxX, minY, maxY)
    }

    /**
     * Free placement clamp — NEVER snaps left or right. A sphere dropped in the center stays in the center.
     */
    fun clampFreePosition(xPx: Float, yPx: Float, bounds: Bounds): Pair<Float, Float> =
        bounds.clampX(xPx) to bounds.clampY(yPx)

    /**
     * Advances a thrown sphere by [dtSec] with smooth decay and damped elastic wall bounce.
     */
    fun stepFling(
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        dtSec: Float,
        bounds: Bounds,
        restitution: Float = DEFAULT_RESTITUTION,
        friction60Fps: Float = DEFAULT_FRICTION_PER_FRAME
    ): FlingStep {
        val safeDt = dtSec.coerceIn(0.001f, 0.05f)
        var nx = x + vx * safeDt
        var ny = y + vy * safeDt
        var nvx = vx
        var nvy = vy
        var bounced = false
        var bounceSpeed = 0f

        if (nx < bounds.minX) {
            nx = bounds.minX
            bounceSpeed = maxOf(bounceSpeed, abs(nvx))
            nvx = abs(nvx) * restitution
            bounced = true
        } else if (nx > bounds.maxX) {
            nx = bounds.maxX
            bounceSpeed = maxOf(bounceSpeed, abs(nvx))
            nvx = -abs(nvx) * restitution
            bounced = true
        }

        if (ny < bounds.minY) {
            ny = bounds.minY
            bounceSpeed = maxOf(bounceSpeed, abs(nvy))
            nvy = abs(nvy) * restitution
            bounced = true
        } else if (ny > bounds.maxY) {
            ny = bounds.maxY
            bounceSpeed = maxOf(bounceSpeed, abs(nvy))
            nvy = -abs(nvy) * restitution
            bounced = true
        }

        // Frame-rate independent exponential velocity decay
        val frameSteps = safeDt * 60f
        val decay = Math.pow(friction60Fps.toDouble(), frameSteps.toDouble()).toFloat()
        nvx *= decay
        nvy *= decay

        val speed = hypot(nvx, nvy)
        val isMoving = speed >= STOP_SPEED_PX_PER_SEC
        if (!isMoving) {
            nvx = 0f
            nvy = 0f
        }
        val strength = (bounceSpeed / 1800f).coerceIn(0f, 1f)
        return FlingStep(nx, ny, nvx, nvy, bounced, strength, isMoving)
    }

    /**
     * Velocity-driven elastic squish/stretch wobble and gentle horizontal tilt.
     */
    fun computeWobble(vx: Float, vy: Float, bounceSquish: Float = 0f): WobbleState {
        val speed = hypot(vx, vy)
        val stretch = (speed / 2600f).coerceIn(0f, 0.14f)
        val dominantHorizontal = abs(vx) >= abs(vy)
        val baseScaleX = if (dominantHorizontal) 1f + stretch else 1f - stretch * 0.65f
        val baseScaleY = if (dominantHorizontal) 1f - stretch * 0.65f else 1f + stretch
        val sx = (baseScaleX + bounceSquish * 0.16f).coerceIn(0.84f, 1.22f)
        val sy = (baseScaleY - bounceSquish * 0.16f).coerceIn(0.84f, 1.22f)
        val tilt = (vx / 180f).coerceIn(-14f, 14f)
        return WobbleState(scaleX = sx, scaleY = sy, tiltDegrees = tilt)
    }

    fun evaluateDismissZone(
        bubbleX: Float,
        bubbleY: Float,
        bubbleSizePx: Float,
        dismissCenterX: Float,
        dismissCenterY: Float,
        hitRadiusPx: Float,
        magnetRadiusPx: Float = hitRadiusPx * 1.9f
    ): DismissZoneResult {
        val cx = bubbleX + bubbleSizePx / 2f
        val cy = bubbleY + bubbleSizePx / 2f
        val dist = hypot(cx - dismissCenterX, cy - dismissCenterY)
        if (dist >= magnetRadiusPx) {
            return DismissZoneResult(isInside = false, pullFactor = 0f, snappedX = bubbleX, snappedY = bubbleY)
        }
        val inside = dist <= hitRadiusPx
        val pull = if (inside) 0.55f else ((magnetRadiusPx - dist) / (magnetRadiusPx - hitRadiusPx)).coerceIn(0f, 1f) * 0.28f
        val targetX = dismissCenterX - bubbleSizePx / 2f
        val targetY = dismissCenterY - bubbleSizePx / 2f
        return DismissZoneResult(
            isInside = inside,
            pullFactor = pull,
            snappedX = bubbleX + (targetX - bubbleX) * pull,
            snappedY = bubbleY + (targetY - bubbleY) * pull
        )
    }

    /**
     * Anchors the expanded glassmorphic mini pill safely near the sphere without clipping off-screen.
     */
    fun anchorMiniPill(
        bubbleX: Float,
        bubbleY: Float,
        bubbleSizePx: Float,
        pillWidthPx: Float,
        pillHeightPx: Float,
        containerWidthPx: Float,
        containerHeightPx: Float,
        marginPx: Float,
        topMarginPx: Float,
        bottomMarginPx: Float
    ): Pair<Float, Float> {
        val centeredX = bubbleX + (bubbleSizePx - pillWidthPx) / 2f
        val maxX = (containerWidthPx - pillWidthPx - marginPx).coerceAtLeast(marginPx)
        val safeX = centeredX.coerceIn(marginPx, maxX)
        val centeredY = bubbleY + (bubbleSizePx - pillHeightPx) / 2f
        val maxY = (containerHeightPx - pillHeightPx - bottomMarginPx).coerceAtLeast(topMarginPx)
        val safeY = centeredY.coerceIn(topMarginPx, maxY)
        return safeX to safeY
    }

    fun shouldEmitTrail(vx: Float, vy: Float): Boolean =
        hypot(vx, vy) >= TRAIL_MIN_SPEED_PX_PER_SEC

    fun pushTrailPoint(existing: List<TrailPoint>, x: Float, y: Float, maxSize: Int = TRAIL_CAPACITY): List<TrailPoint> {
        val last = existing.lastOrNull()
        if (last != null && hypot(x - last.x, y - last.y) < 4f) return existing
        return (existing + TrailPoint(x, y)).takeLast(maxSize.coerceAtLeast(1))
    }

    fun clampVelocity(vx: Float, vy: Float, maxSpeed: Float = 3200f): Pair<Float, Float> {
        val speed = hypot(vx, vy)
        if (speed <= maxSpeed || speed == 0f) return vx to vy
        val factor = maxSpeed / speed
        return (vx * factor) to (vy * factor)
    }

    fun signOrPositive(value: Float): Float = if (value == 0f) 1f else sign(value)
}
