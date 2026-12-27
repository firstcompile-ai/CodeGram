package com.codegram.android.ui.drawer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Pure JVM-testable physics & threshold helpers for the 1:1 interactive full-screen push drawer.
 */
object PushDrawerLogic {
    const val EDGE_SWIPE_WIDTH_DP = 44f
    const val OPEN_VELOCITY_PX_PER_SEC = 550f
    const val CLOSE_VELOCITY_PX_PER_SEC = -550f

    fun clampProgress(progress: Float): Float = progress.coerceIn(0f, 1f)

    fun resolveSettleTarget(
        currentProgress: Float,
        velocityX: Float,
        wasOpen: Boolean
    ): Boolean {
        val p = clampProgress(currentProgress)
        return when {
            velocityX >= OPEN_VELOCITY_PX_PER_SEC -> true
            velocityX <= CLOSE_VELOCITY_PX_PER_SEC -> false
            !wasOpen -> p >= 0.32f
            else -> p > 0.68f
        }
    }

    fun scrimAlpha(progress: Float, isDark: Boolean): Float {
        val maxAlpha = if (isDark) 0.52f else 0.30f
        return maxAlpha * clampProgress(progress)
    }
}

/**
 * Gemini-style 1:1 interactive full-screen push drawer:
 * - Drawer slides in from the left (`(p - 1) * width`) while pushing the main screen right (`p * width`).
 * - Supports left-edge swipe right to open, hamburger tap to open, swipe left or Close (X) to close.
 * - Immediately hides the soft keyboard (`LocalSoftwareKeyboardController`) as soon as an open swipe starts.
 * - Uses GPU-only `graphicsLayer` transforms + spring settle based on offset and release velocity.
 */
@Composable
fun InteractivePushDrawerContainer(
    isOpen: Boolean,
    onOpenChange: (Boolean) -> Unit,
    gesturesEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    mainContent: @Composable () -> Unit,
    drawerContent: @Composable () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val progress = remember { Animatable(if (isOpen) 1f else 0f) }
    var isDragging by remember { mutableStateOf(false) }

    val latestIsOpen by rememberUpdatedState(isOpen)
    val latestOnOpenChange by rememberUpdatedState(onOpenChange)
    val latestGesturesEnabled by rememberUpdatedState(gesturesEnabled)
    val latestKeyboard by rememberUpdatedState(keyboardController)
    val latestFocus by rememberUpdatedState(focusManager)

    val settleSpec = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 420f
        )
    }

    // Keep animation synchronized with button taps (hamburger, X close, BackHandler, item clicks, biometric lock).
    LaunchedEffect(isOpen) {
        if (isOpen) {
            latestKeyboard?.hide()
            latestFocus.clearFocus(force = true)
        }
        val target = if (isOpen) 1f else 0f
        if (!isDragging && abs(progress.value - target) > 0.001f) {
            progress.animateTo(target, settleSpec)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val edgeWidthPx = with(density) { PushDrawerLogic.EDGE_SWIPE_WIDTH_DP.dp.toPx() }
        val seamColor = if (c.isDark) Color(0xFF1F2B47) else Color(0xFFD5DDEA)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx, edgeWidthPx) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        if (!latestGesturesEnabled) return@awaitEachGesture

                        val startProgress = progress.value
                        val wasOpen = startProgress >= 0.5f
                        val canStartOpen = startProgress <= 0.02f && down.position.x <= edgeWidthPx
                        val canStartClose = startProgress >= 0.98f
                        val canCatchMid = startProgress > 0.02f && startProgress < 0.98f
                        if (!canStartOpen && !canStartClose && !canCatchMid) return@awaitEachGesture

                        var totalDx = 0f
                        var totalDy = 0f
                        var dragProgress = startProgress
                        var claimed = false
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)

                        try {
                            while (true) {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val active = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!active.pressed) {
                                    velocityTracker.addPosition(active.uptimeMillis, active.position)
                                    break
                                }
                                if (event.changes.count { it.pressed } > 1 && !claimed) {
                                    break
                                }

                                val delta = active.positionChange()
                                totalDx += delta.x
                                totalDy += delta.y
                                velocityTracker.addPosition(active.uptimeMillis, active.position)

                                if (!claimed) {
                                    // Yield immediately to vertical scrolls (LazyColumn, chat messages, history list)
                                    if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                        break
                                    }
                                    val wantsOpenSwipe = !wasOpen && totalDx > touchSlop && totalDx > abs(totalDy) * 1.25f
                                    val wantsCloseSwipe = wasOpen && totalDx < -touchSlop && abs(totalDx) > abs(totalDy) * 1.25f
                                    val wantsMidSwipe = canCatchMid && abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f
                                    if (wantsOpenSwipe || wantsCloseSwipe || wantsMidSwipe) {
                                        claimed = true
                                        isDragging = true
                                        // Dismiss soft keyboard immediately as soon as open-drawer swipe begins
                                        latestKeyboard?.hide()
                                        latestFocus.clearFocus(force = true)
                                        scope.launch { progress.stop() }
                                        active.consume()
                                        dragProgress = PushDrawerLogic.clampProgress(startProgress + totalDx / widthPx)
                                        val targetSnap = dragProgress
                                        scope.launch { progress.snapTo(targetSnap) }
                                    }
                                } else {
                                    active.consume()
                                    dragProgress = PushDrawerLogic.clampProgress(dragProgress + delta.x / widthPx)
                                    val targetSnap = dragProgress
                                    scope.launch { progress.snapTo(targetSnap) }
                                }
                            }
                        } finally {
                            if (claimed) {
                                val vx = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
                                val settleOpen = PushDrawerLogic.resolveSettleTarget(
                                    currentProgress = dragProgress,
                                    velocityX = vx,
                                    wasOpen = latestIsOpen
                                )
                                isDragging = false
                                latestOnOpenChange(settleOpen)
                                scope.launch {
                                    progress.animateTo(if (settleOpen) 1f else 0f, settleSpec)
                                }
                            }
                        }
                    }
                }
        ) {
            // Layer 1: Main Home/Chat/Task screen smoothly pushed right 1:1 with the drawer
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = progress.value * widthPx
                    }
            ) {
                mainContent()
            }

            // Layer 2: Subtle dim scrim over the pushed main content while opening/open
            val p = progress.value
            if (p > 0.001f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = p * widthPx
                        }
                        .background(Color.Black.copy(alpha = PushDrawerLogic.scrimAlpha(p, c.isDark)))
                )
            }

            // Layer 3: Full-width Navigation Drawer sliding in 1:1 from the left
            if (p > 0.001f || isDragging || isOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = (p - 1f) * widthPx
                        }
                ) {
                    drawerContent()
                    if (p in 0.005f..0.995f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(seamColor)
                        )
                    }
                }
            }
        }
    }
}
