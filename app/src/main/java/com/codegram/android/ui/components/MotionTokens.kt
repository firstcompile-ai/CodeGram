package com.codegram.android.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.TelemetryMode

enum class AsyncButtonState {
    IDLE,
    LOADING,
    SUCCESS,
    ERROR
}

object CodeGramMotion {
    val bouncySpring = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium
    )
    val shakeSpring = spring<Float>(
        dampingRatio = 0.25f,
        stiffness = Spring.StiffnessHigh
    )
}

/**
 * Tactile spring press-scale animation (0.96f on press) with subtle haptic feedback.
 */
fun Modifier.pressScaleAnimation(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed by src.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(isPressed, enabled) {
        if (isPressed && enabled) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = CodeGramMotion.bouncySpring,
        label = "pressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Pure unit-testable state machine for Step 4 Verify button with strict double-tap guard.
 */
class VerifyButtonStateMachine(
    initialState: AsyncButtonState = AsyncButtonState.IDLE
) {
    var state: AsyncButtonState = initialState
        private set

    var errorMessage: String? = null
        private set

    /**
     * Attempts to enter LOADING. Returns false if blocked by double-tap guard
     * (already LOADING or SUCCESS) or if input token is empty.
     */
    fun startVerify(rawInput: String): Boolean {
        if (state == AsyncButtonState.LOADING || state == AsyncButtonState.SUCCESS) {
            return false
        }
        if (rawInput.trim().isEmpty()) {
            state = AsyncButtonState.ERROR
            errorMessage = "Enter your authorization code or callback URL."
            return false
        }
        state = AsyncButtonState.LOADING
        errorMessage = null
        return true
    }

    fun markSuccess() {
        state = AsyncButtonState.SUCCESS
        errorMessage = null
    }

    fun markError(message: String) {
        state = AsyncButtonState.ERROR
        errorMessage = message
    }

    fun resetToIdle() {
        state = AsyncButtonState.IDLE
        errorMessage = null
    }
}

data class BackgroundBannerState(
    val visible: Boolean = false,
    val title: String = "",
    val telemetryLine: String = "",
    val percent: Int = 0,
    val isReadyFlash: Boolean = false,
    val isError: Boolean = false
) {
    companion object {
        fun compute(
            isBaseSetupRunning: Boolean,
            setupProgress: SetupProgress,
            agentInstalls: Map<AgentId, AgentInstallProgress>,
            showReadyFlash: Boolean
        ): BackgroundBannerState {
            if (isBaseSetupRunning) {
                val telemetry = when (setupProgress.telemetryMode) {
                    TelemetryMode.HTTP_DOWNLOAD -> {
                        val speed = if (setupProgress.bytesPerSec > 0L) {
                            " · ${formatSpeedMbPerSec(setupProgress.bytesPerSec)}"
                        } else ""
                        "Installing Linux runtime · ${setupProgress.percent}%$speed"
                    }
                    TelemetryMode.DISK_INSTALL -> {
                        val active = setupProgress.activeFile.take(28)
                        val detail = if (active.isNotBlank()) " · $active" else ""
                        "Installing Linux runtime · ${setupProgress.percent}%$detail"
                    }
                    else -> "Preparing Linux runtime · ${setupProgress.percent}%"
                }
                return BackgroundBannerState(
                    visible = true,
                    title = setupProgress.stageTitle,
                    telemetryLine = telemetry,
                    percent = setupProgress.percent.coerceIn(0, 100)
                )
            }

            val activeAgent = agentInstalls.values.firstOrNull { it.running }
            if (activeAgent != null) {
                val line = if (activeAgent.statusLine.isNotBlank()) {
                    "Installing ${activeAgent.agentId.displayName} · ${activeAgent.percent}% · ${activeAgent.statusLine}"
                } else {
                    "Installing ${activeAgent.agentId.displayName} · ${activeAgent.percent}%"
                }
                return BackgroundBannerState(
                    visible = true,
                    title = "Installing ${activeAgent.agentId.displayName}",
                    telemetryLine = line,
                    percent = activeAgent.percent.coerceIn(0, 100)
                )
            }

            if (setupProgress.error != null) {
                return BackgroundBannerState(
                    visible = true,
                    title = setupProgress.stageTitle,
                    telemetryLine = setupProgress.error,
                    percent = setupProgress.percent,
                    isError = true
                )
            }

            val failedAgent = agentInstalls.values.firstOrNull { it.error != null }
            if (failedAgent != null) {
                return BackgroundBannerState(
                    visible = true,
                    title = "${failedAgent.agentId.displayName} install failed",
                    telemetryLine = failedAgent.error ?: "Tap to retry",
                    percent = failedAgent.percent,
                    isError = true
                )
            }

            if (showReadyFlash) {
                return BackgroundBannerState(
                    visible = true,
                    title = "Runtime ready",
                    telemetryLine = "Runtime ready · You can start coding now",
                    percent = 100,
                    isReadyFlash = true
                )
            }

            return BackgroundBannerState(visible = false)
        }
    }
}
