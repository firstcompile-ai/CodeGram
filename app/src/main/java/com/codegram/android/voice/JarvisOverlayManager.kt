package com.codegram.android.voice

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisLiquidSpherePhysics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 60fps butter-smooth system-wide `TYPE_APPLICATION_OVERLAY` **3D Glassmorphic Liquid Sphere**.
 * - Single `Choreographer.FrameCallback` loop for fling/bounce/squish physics & live sphere animations.
 * - `View.LAYER_TYPE_HARDWARE` + cached `Paint`/shaders (zero per-frame allocations!).
 * - Dedicated non-touchable `TYPE_APPLICATION_OVERLAY` bottom-center glass `X` dismiss zone with magnetic pull, red glow & haptic tick.
 * - 3-icon Mini Pill (**Mic**, **Interrupt**, **Expand** — NO red X) auto-collapsing after **4s idle**.
 * - Free anywhere placement (stays where dropped, including center — NO forced edge snap).
 * - Idle soft dim to `0.55f` after 5s; snaps to `1.0f` on touch/drag/speaking/thinking/tool.
 * - Pauses frame loop automatically when screen is off (`PowerManager.isInteractive == false`).
 */
class JarvisOverlayManager(
    context: Context,
    private val onToggleMute: () -> Unit,
    private val onInterrupt: () -> Unit,
    private val onEnd: () -> Unit,
    private val onExpand: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()

    private var rootView: View? = null
    private var dismissOverlayView: DismissZoneOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var dismissParams: WindowManager.LayoutParams? = null
    private var sphereView: LiquidSphereOverlayView? = null
    private var pillContainer: LinearLayout? = null
    private var muteButton: ImageView? = null

    private var isExpanded = false
    private var isDragging = false
    private var overDismiss = false
    private var currentVisualMode = JarvisLiquidSpherePhysics.VisualMode.LISTENING
    private var currentState = JarvisConnectionState.LISTENING
    private var currentMuted = false
    private var lastActiveAtMs = System.currentTimeMillis()
    private var lastTapUpTimeMs = 0L
    private var pendingSingleTap: Runnable? = null

    private var flingActive = false
    private var flingX = 0f
    private var flingY = 0f
    private var flingVx = 0f
    private var flingVy = 0f
    private var flingBounds = JarvisLiquidSpherePhysics.Bounds(0f, 0f, 0f, 0f)
    private var bounceSquish = 0f
    private var lastFrameNanos = 0L
    private var frameCallbackPosted = false

    private val autoCollapseRunnable = Runnable {
        if (isExpanded) {
            collapseToSphere()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameCallbackPosted = false
            val root = rootView ?: return
            val sphere = sphereView ?: return
            val params = layoutParams ?: return
            val wm = windowManager ?: return

            if (powerManager?.isInteractive == false) {
                return
            }

            val dt = if (lastFrameNanos == 0L) 0.016f else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.04f)
            lastFrameNanos = frameTimeNanos
            val nowMs = System.currentTimeMillis()

            // Advance 60fps fling physics with integer pixel WindowManager updates
            if (flingActive && !isExpanded && !isDragging) {
                val step = JarvisLiquidSpherePhysics.stepFling(flingX, flingY, flingVx, flingVy, dt, flingBounds)
                flingX = step.x
                flingY = step.y
                flingVx = step.vx
                flingVy = step.vy
                params.x = flingX.toInt()
                params.y = flingY.toInt()
                if (step.bounced && step.bounceStrength > 0.14f) {
                    bounceSquish = step.bounceStrength
                    sphere.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else {
                    bounceSquish *= 0.80f
                }
                val wobble = JarvisLiquidSpherePhysics.computeWobble(flingVx, flingVy, bounceSquish)
                sphere.scaleX = wobble.scaleX
                sphere.scaleY = wobble.scaleY
                sphere.rotation = wobble.tiltDegrees
                runCatching { wm.updateViewLayout(root, params) }
                if (!step.isMoving && bounceSquish < 0.02f) {
                    flingActive = false
                    sphere.scaleX = 1f
                    sphere.scaleY = 1f
                    sphere.rotation = 0f
                }
            }

            // Smooth idle soft dim to 0.55f after 5s; snap back to 1.0f immediately when active
            val targetAlpha = JarvisLiquidSpherePhysics.resolveIdleAlpha(
                state = currentState,
                isMuted = currentMuted,
                isInteracting = isDragging || flingActive,
                isExpanded = isExpanded,
                lastActiveAtMs = lastActiveAtMs,
                nowMs = nowMs
            )
            val nextAlpha = if (targetAlpha > sphere.alpha) {
                1.0f
            } else {
                sphere.alpha + (targetAlpha - sphere.alpha) * 0.14f
            }
            if (abs(nextAlpha - sphere.alpha) > 0.005f) {
                sphere.alpha = nextAlpha
            }

            // Advance live state animation phase directly inside cached Canvas view
            val needsAnim = flingActive || currentVisualMode != JarvisLiquidSpherePhysics.VisualMode.IDLE || abs(nextAlpha - targetAlpha) > 0.01f
            if (!isExpanded && needsAnim) {
                sphere.advancePhase(dt)
                scheduleNextFrame()
            }
        }
    }

    fun canDrawOverlays(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appContext)

    fun isShowing(): Boolean = rootView != null

    fun showOrUpdate(state: JarvisConnectionState, isMuted: Boolean) {
        mainHandler.post {
            if (!canDrawOverlays() || windowManager == null) {
                hideInternal()
                return@post
            }
            if (rootView == null) {
                createOverlayInternal()
            }
            applyVisualState(state, isMuted)
            scheduleNextFrame()
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    private fun scheduleNextFrame() {
        if (frameCallbackPosted || rootView == null) return
        frameCallbackPosted = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun resetPillAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded) {
            mainHandler.postDelayed(autoCollapseRunnable, JarvisLiquidSpherePhysics.MINI_PILL_AUTO_COLLAPSE_MS)
        }
    }

    private fun collapseToSphere() {
        val sphere = sphereView ?: return
        val pill = pillContainer ?: return
        val root = rootView ?: return
        val params = layoutParams ?: return
        val wm = windowManager ?: return
        mainHandler.removeCallbacks(autoCollapseRunnable)
        isExpanded = false
        pill.visibility = View.GONE
        sphere.visibility = View.VISIBLE
        lastActiveAtMs = System.currentTimeMillis()
        val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(params.x.toFloat(), params.y.toFloat(), flingBounds)
        params.x = cx.toInt()
        params.y = cy.toInt()
        runCatching { wm.updateViewLayout(root, params) }
        scheduleNextFrame()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayInternal() {
        val wm = windowManager ?: return
        val dm = appContext.resources.displayMetrics
        val orbPx = dp(58)
        val marginPx = dp(10).toFloat()
        val topMarginPx = dp(48).toFloat()
        val bottomMarginPx = dp(72).toFloat()
        val dismissSizePx = dp(62)
        val dismissCenterX = dm.widthPixels / 2f
        val dismissCenterY = dm.heightPixels - dp(106).toFloat()
        val dismissHitRadiusPx = dp(56).toFloat()

        flingBounds = JarvisLiquidSpherePhysics.safeBounds(
            containerWidthPx = dm.widthPixels.toFloat(),
            containerHeightPx = dm.heightPixels.toFloat(),
            bubbleSizePx = orbPx.toFloat(),
            horizontalMarginPx = marginPx,
            topMarginPx = topMarginPx,
            bottomMarginPx = bottomMarginPx
        )

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Dedicated non-touchable bottom-center frosted glass `X` dismiss window
        val dismissView = DismissZoneOverlayView(appContext).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            alpha = 0f
            visibility = View.GONE
        }
        val dParams = WindowManager.LayoutParams(
            dismissSizePx,
            dismissSizePx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dismissCenterX - dismissSizePx / 2f).toInt()
            y = (dismissCenterY - dismissSizePx / 2f).toInt()
        }

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val sphere = LiquidSphereOverlayView(appContext).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }

        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(28).toFloat()
            setColor(Color.parseColor("#EB091536"))
            setStroke(dp(1), Color.parseColor("#8038BDF8"))
        }
        val pill = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            visibility = View.GONE
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }

        fun iconBtn(resId: Int, desc: String, tintHex: Int, onClick: () -> Unit): ImageView =
            ImageView(appContext).apply {
                setImageResource(resId)
                setColorFilter(tintHex)
                contentDescription = desc
                val p = dp(12)
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setOnClickListener {
                    lastActiveAtMs = System.currentTimeMillis()
                    resetPillAutoCollapse()
                    onClick()
                }
            }

        // Clean 3-button mini pill (Mic, Interrupt, Expand — NO red X!)
        val muteBtn = iconBtn(R.drawable.ic_mic, "Toggle mute", Color.WHITE) { onToggleMute() }
        val interruptBtn = iconBtn(R.drawable.ic_stop_square, "Interrupt", Color.parseColor("#38BDF8")) { onInterrupt() }
        val expandBtn = iconBtn(R.drawable.ic_expand, "Open full Jarvis stage", Color.WHITE) {
            collapseToSphere()
            val intent = android.content.Intent(appContext, com.codegram.android.MainActivity::class.java).apply {
                flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(com.codegram.android.MainActivity.EXTRA_OPEN_JARVIS, true)
            }
            val pi = android.app.PendingIntent.getActivity(
                appContext,
                4110,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            runCatching { pi.send() }
            onExpand()
        }

        pill.addView(muteBtn)
        pill.addView(interruptBtn)
        pill.addView(expandBtn)

        container.addView(sphere, LinearLayout.LayoutParams(orbPx, orbPx))
        container.addView(pill)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = flingBounds.maxX.toInt()
            y = (dm.heightPixels * 0.44f).coerceIn(flingBounds.minY, flingBounds.maxY).toInt()
        }

        var downX = 0f
        var downY = 0f
        var startParamX = 0
        var startParamY = 0
        var moved = false
        var velocityTracker: VelocityTracker? = null

        sphere.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    flingActive = false
                    isDragging = true
                    overDismiss = false
                    lastActiveAtMs = System.currentTimeMillis()
                    sphere.alpha = 1.0f
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    downX = ev.rawX
                    downY = ev.rawY
                    startParamX = params.x
                    startParamY = params.y
                    moved = false
                    scheduleNextFrame()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!moved && (abs(dx) > dp(6) || abs(dy) > dp(6))) {
                        moved = true
                        showDismissZone(true, overZone = false)
                    }
                    if (moved) {
                        val rawX = (startParamX + dx).coerceIn(0f, (dm.widthPixels - orbPx).toFloat().coerceAtLeast(0f))
                        val rawY = (startParamY + dy).coerceIn(topMarginPx, (dm.heightPixels - orbPx).toFloat().coerceAtLeast(topMarginPx))
                        val dismissEval = JarvisLiquidSpherePhysics.evaluateDismissZone(
                            bubbleX = rawX,
                            bubbleY = rawY,
                            bubbleSizePx = orbPx.toFloat(),
                            dismissCenterX = dismissCenterX,
                            dismissCenterY = dismissCenterY,
                            hitRadiusPx = dismissHitRadiusPx
                        )
                        if (dismissEval.isInside != overDismiss) {
                            overDismiss = dismissEval.isInside
                            showDismissZone(true, overZone = overDismiss)
                            sphere.setOverDismiss(overDismiss)
                            if (overDismiss) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                        params.x = dismissEval.snappedX.toInt()
                        params.y = dismissEval.snappedY.toInt()
                        velocityTracker?.computeCurrentVelocity(1000)
                        val wobble = JarvisLiquidSpherePhysics.computeWobble(
                            velocityTracker?.xVelocity ?: 0f,
                            velocityTracker?.yVelocity ?: 0f
                        )
                        sphere.scaleX = wobble.scaleX
                        sphere.scaleY = wobble.scaleY
                        sphere.rotation = wobble.tiltDegrees
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val rawVx = velocityTracker?.xVelocity ?: 0f
                    val rawVy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

                    val wasOverDismiss = overDismiss
                    isDragging = false
                    overDismiss = false
                    lastActiveAtMs = System.currentTimeMillis()
                    showDismissZone(false, overZone = false)
                    sphere.setOverDismiss(false)

                    if (wasOverDismiss && ev.action == MotionEvent.ACTION_UP) {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        hideInternal()
                        onEnd()
                        return@setOnTouchListener true
                    }

                    if (!moved && ev.action == MotionEvent.ACTION_UP) {
                        sphere.scaleX = 1f
                        sphere.scaleY = 1f
                        sphere.rotation = 0f
                        val now = System.currentTimeMillis()
                        if (now - lastTapUpTimeMs <= 260L) {
                            pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                            pendingSingleTap = null
                            lastTapUpTimeMs = 0L
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            onToggleMute()
                        } else {
                            lastTapUpTimeMs = now
                            val tapAction = Runnable {
                                isExpanded = true
                                sphere.visibility = View.GONE
                                pill.visibility = View.VISIBLE
                                val (px, py) = JarvisLiquidSpherePhysics.anchorMiniPill(
                                    bubbleX = params.x.toFloat(),
                                    bubbleY = params.y.toFloat(),
                                    bubbleSizePx = orbPx.toFloat(),
                                    pillWidthPx = dp(164).toFloat(),
                                    pillHeightPx = dp(56).toFloat(),
                                    containerWidthPx = dm.widthPixels.toFloat(),
                                    containerHeightPx = dm.heightPixels.toFloat(),
                                    marginPx = marginPx,
                                    topMarginPx = topMarginPx,
                                    bottomMarginPx = bottomMarginPx
                                )
                                params.x = px.toInt()
                                params.y = py.toInt()
                                runCatching { wm.updateViewLayout(container, params) }
                                resetPillAutoCollapse()
                            }
                            pendingSingleTap = tapAction
                            mainHandler.postDelayed(tapAction, 260L)
                        }
                    } else {
                        val (initVx, initVy) = JarvisLiquidSpherePhysics.clampVelocity(rawVx, rawVy)
                        flingX = params.x.toFloat()
                        flingY = params.y.toFloat()
                        flingVx = initVx
                        flingVy = initVy
                        bounceSquish = 0f
                        lastFrameNanos = 0L
                        flingActive = true
                        scheduleNextFrame()
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(dismissView, dParams)
            dismissOverlayView = dismissView
            dismissParams = dParams
        }
        runCatching {
            wm.addView(container, params)
            rootView = container
            layoutParams = params
            sphereView = sphere
            pillContainer = pill
            muteButton = muteBtn
        }
    }

    private fun showDismissZone(show: Boolean, overZone: Boolean) {
        val dv = dismissOverlayView ?: return
        dv.setHighlighted(overZone)
        if (show) {
            dv.visibility = View.VISIBLE
            dv.animate().alpha(1f).scaleX(if (overZone) 1.18f else 1f).scaleY(if (overZone) 1.18f else 1f)
                .setDuration(150L).start()
        } else {
            dv.animate().alpha(0f).scaleX(0.75f).scaleY(0.75f).setDuration(130L)
                .withEndAction { dv.visibility = View.GONE }.start()
        }
    }

    private fun applyVisualState(state: JarvisConnectionState, isMuted: Boolean) {
        currentState = state
        currentMuted = isMuted
        currentVisualMode = JarvisLiquidSpherePhysics.resolveVisualMode(state, isMuted)
        if (currentVisualMode != JarvisLiquidSpherePhysics.VisualMode.LISTENING &&
            currentVisualMode != JarvisLiquidSpherePhysics.VisualMode.IDLE
        ) {
            lastActiveAtMs = System.currentTimeMillis()
            sphereView?.alpha = 1.0f
        }
        sphereView?.updateMode(currentVisualMode)
        muteButton?.setImageResource(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        muteButton?.setColorFilter(if (isMuted) Color.parseColor("#FBBF24") else Color.WHITE)
    }

    private fun hideInternal() {
        flingActive = false
        if (frameCallbackPosted) {
            choreographer.removeFrameCallback(frameCallback)
            frameCallbackPosted = false
        }
        mainHandler.removeCallbacks(autoCollapseRunnable)
        pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
        pendingSingleTap = null
        dismissOverlayView?.let { dv -> runCatching { windowManager?.removeView(dv) } }
        dismissOverlayView = null
        dismissParams = null
        val v = rootView ?: return
        rootView = null
        sphereView = null
        pillContainer = null
        muteButton = null
        layoutParams = null
        isExpanded = false
        isDragging = false
        overDismiss = false
        runCatching { windowManager?.removeView(v) }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        appContext.resources.displayMetrics
    ).toInt()

    /**
     * Non-touchable frosted glass `X` dismiss target shown at bottom-center while dragging.
     */
    private class DismissZoneOverlayView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val closeDrawable = context.getDrawable(R.drawable.ic_close)?.mutate()
        private var highlighted = false

        fun setHighlighted(active: Boolean) {
            if (highlighted == active) return
            highlighted = active
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.44f
            val density = resources.displayMetrics.density
            bgPaint.color = if (highlighted) 0xCCEF4444.toInt() else 0xCC0D1838.toInt()
            canvas.drawCircle(cx, cy, r, bgPaint)
            rimPaint.strokeWidth = 1.4f * density
            rimPaint.color = if (highlighted) 0xFFFCA5A5.toInt() else 0x80FFFFFF.toInt()
            canvas.drawCircle(cx, cy, r, rimPaint)
            closeDrawable?.let { d ->
                val half = (11f * density).toInt()
                d.setTint(if (highlighted) Color.WHITE else 0xFFFCA5A5.toInt())
                d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
                d.draw(canvas)
            }
        }
    }

    /**
     * Zero-allocation Canvas-rendered 3D Glassmorphic Liquid Sphere with live state animations.
     * Caches all `Paint`, `RectF`, and `Shader` objects — rebuilds shaders ONLY on size/mode change.
     */
    private class LiquidSphereOverlayView(context: Context) : View(context) {
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glossRect = RectF()
        private val fxRect = RectF()

        private var mode = JarvisLiquidSpherePhysics.VisualMode.LISTENING
        private var overDismiss = false
        private var phaseDeg = 0f
        private var shaderKey = ""
        private var cachedAccent = 0xFF14B8A6.toInt()

        private val waveDrawable = context.getDrawable(R.drawable.ic_jarvis_wave)?.mutate()
        private val mutedDrawable = context.getDrawable(R.drawable.ic_mic_off)?.mutate()
        private val closeDrawable = context.getDrawable(R.drawable.ic_close)?.mutate()

        init {
            contentDescription = "Jarvis floating liquid sphere"
        }

        fun updateMode(next: JarvisLiquidSpherePhysics.VisualMode) {
            if (mode == next) return
            mode = next
            rebuildShadersIfNeeded()
            invalidate()
        }

        fun setOverDismiss(active: Boolean) {
            if (overDismiss == active) return
            overDismiss = active
            rebuildShadersIfNeeded()
            invalidate()
        }

        fun advancePhase(dtSec: Float) {
            phaseDeg = (phaseDeg + dtSec * 100f) % 360f
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildShadersIfNeeded()
        }

        private fun rebuildShadersIfNeeded() {
            if (width <= 0 || height <= 0) return
            val key = "${width}x${height}_${mode.name}_$overDismiss"
            if (key == shaderKey) return
            shaderKey = key

            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.39f
            val density = resources.displayMetrics.density

            val (c1, c2, c3) = if (overDismiss) {
                Triple(0xFFF87171.toInt(), 0xFFEF4444.toInt(), 0xFF450A0A.toInt())
            } else {
                when (mode) {
                    JarvisLiquidSpherePhysics.VisualMode.MUTED -> Triple(0xFF94A3B8.toInt(), 0xFFD97706.toInt(), 0xFF334155.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.SPEAKING -> Triple(0xFF2DD4BF.toInt(), 0xFF38BDF8.toInt(), 0xFF0A244D.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.LISTENING -> Triple(0xFF14B8A6.toInt(), 0xFF2563EB.toInt(), 0xFF082F49.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.THINKING -> Triple(0xFFA78BFA.toInt(), 0xFF22D3EE.toInt(), 0xFF1E1B4B.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.TOOL_RUNNING -> Triple(0xFF38BDF8.toInt(), 0xFF818CF8.toInt(), 0xFF0A1638.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.ERROR -> Triple(0xFFF87171.toInt(), 0xFFEF4444.toInt(), 0xFF450A0A.toInt())
                    JarvisLiquidSpherePhysics.VisualMode.IDLE -> Triple(0xFF38BDF8.toInt(), 0xFF2563EB.toInt(), 0xFF0A1638.toInt())
                }
            }
            cachedAccent = c1

            haloPaint.shader = RadialGradient(
                cx, cy, r + 9f * density,
                intArrayOf((c1 and 0x00FFFFFF) or 0x6E000000, Color.TRANSPARENT),
                floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            bodyPaint.shader = RadialGradient(
                cx - r * 0.25f, cy - r * 0.25f, r * 1.45f,
                intArrayOf(0xB8FFFFFF.toInt(), c1, c2, c3),
                floatArrayOf(0f, 0.28f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            glossPaint.strokeWidth = 2.3f * density
            glossPaint.shader = LinearGradient(
                cx - r * 0.7f, cy - r * 0.7f, cx, cy,
                intArrayOf(0xDDFFFFFF.toInt(), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            rimPaint.strokeWidth = 1.2f * density
            rimPaint.shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                intArrayOf(0xB3FFFFFF.toInt(), (c1 and 0x00FFFFFF) or 0x55000000, 0x66FFFFFF),
                null,
                Shader.TileMode.CLAMP
            )
            glossRect.set(cx - r * 0.72f, cy - r * 0.74f, cx + r * 0.72f, cy + r * 0.70f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.39f
            val density = resources.displayMetrics.density
            val rad = (phaseDeg * PI / 180.0).toFloat()
            val pulse = (sin(rad * 1.6f) + 1f) * 0.5f

            canvas.drawCircle(cx, cy, r + 9f * density, haloPaint)
            canvas.drawCircle(cx, cy, r, bodyPaint)

            // State-reactive live animations (zero allocations)
            when (mode) {
                JarvisLiquidSpherePhysics.VisualMode.LISTENING -> {
                    fxPaint.color = Color.WHITE
                    fxPaint.alpha = (115 - (pulse * 75).toInt()).coerceIn(24, 120)
                    fxPaint.strokeWidth = 1.4f * density
                    canvas.drawCircle(cx, cy, r * (0.36f + pulse * 0.44f), fxPaint)
                }
                JarvisLiquidSpherePhysics.VisualMode.THINKING -> {
                    val orbitR = r + 2.8f * density
                    fxRect.set(cx - orbitR, cy - orbitR, cx + orbitR, cy + orbitR)
                    fxPaint.color = 0xFF22D3EE.toInt()
                    fxPaint.alpha = 215
                    fxPaint.strokeWidth = 1.7f * density
                    canvas.drawArc(fxRect, phaseDeg, 135f, false, fxPaint)
                    for (i in 0..2) {
                        val theta = rad + i * (2.0 * PI / 3.0).toFloat()
                        dotPaint.color = if (i % 2 == 0) Color.WHITE else 0xFFA78BFA.toInt()
                        canvas.drawCircle(cx + cos(theta) * orbitR, cy + sin(theta) * orbitR, 2.2f * density, dotPaint)
                    }
                }
                JarvisLiquidSpherePhysics.VisualMode.SPEAKING -> {
                    val waveR = r + (2f + pulse * 5f) * density
                    fxPaint.color = cachedAccent
                    fxPaint.alpha = (150 + (pulse * 85).toInt()).coerceIn(80, 240)
                    fxPaint.strokeWidth = (1.6f + pulse * 1.2f) * density
                    canvas.drawCircle(cx, cy, waveR, fxPaint)
                }
                JarvisLiquidSpherePhysics.VisualMode.TOOL_RUNNING -> {
                    val hudR = r + 3.4f * density
                    fxRect.set(cx - hudR, cy - hudR, cx + hudR, cy + hudR)
                    fxPaint.strokeWidth = 2.0f * density
                    for (i in 0 until 4) {
                        fxPaint.color = if (i % 2 == 0) 0xFF38BDF8.toInt() else Color.WHITE
                        fxPaint.alpha = 220
                        canvas.drawArc(fxRect, phaseDeg + i * 90f, 52f, false, fxPaint)
                    }
                }
                else -> Unit
            }

            canvas.drawArc(glossRect, 200f, 70f, false, glossPaint)
            canvas.drawCircle(cx, cy, r, rimPaint)

            val d = when {
                overDismiss -> closeDrawable
                mode == JarvisLiquidSpherePhysics.VisualMode.MUTED -> mutedDrawable
                else -> waveDrawable
            }
            if (d != null) {
                val half = (10.5f * density).toInt()
                d.setTint(Color.WHITE)
                d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
                d.draw(canvas)
            }
        }
    }
}
