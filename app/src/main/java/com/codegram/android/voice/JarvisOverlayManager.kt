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
import android.provider.Settings
import android.util.TypedValue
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
import kotlin.math.abs

/**
 * Playful system-wide `TYPE_APPLICATION_OVERLAY` **3D Glassmorphic Liquid Sphere** bubble.
 * - ZERO forced left/right edge snapping — stays anywhere inside safe bounds (including center).
 * - Momentum throw + damped elastic bounce + haptic tick via [JarvisLiquidSpherePhysics].
 * - Double-tap toggles Mute/Unmute instantly; 1-tap expands sleek glassmorphic mini pill.
 * - Vector drawables only (`res/drawable/ic_*.xml`), `FLAG_NOT_FOCUSABLE`, zero Activity refs.
 */
class JarvisOverlayManager(
    context: Context,
    private val onToggleMute: () -> Unit,
    private val onInterrupt: () -> Unit,
    private val onEnd: () -> Unit
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var sphereView: LiquidSphereOverlayView? = null
    private var pillContainer: LinearLayout? = null
    private var muteButton: ImageView? = null
    private var isExpanded = false
    private var lastTapUpTimeMs = 0L
    private var pendingSingleTap: Runnable? = null
    private var flingRunnable: Runnable? = null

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
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayInternal() {
        val wm = windowManager ?: return
        val dm = appContext.resources.displayMetrics
        val orbPx = dp(58)
        val marginPx = dp(10).toFloat()
        val topMarginPx = dp(48).toFloat()
        val bottomMarginPx = dp(72).toFloat()
        val bounds = JarvisLiquidSpherePhysics.safeBounds(
            containerWidthPx = dm.widthPixels.toFloat(),
            containerHeightPx = dm.heightPixels.toFloat(),
            bubbleSizePx = orbPx.toFloat(),
            horizontalMarginPx = marginPx,
            topMarginPx = topMarginPx,
            bottomMarginPx = bottomMarginPx
        )

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val sphere = LiquidSphereOverlayView(appContext)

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
                setOnClickListener { onClick() }
            }

        val collapseBtn = iconBtn(R.drawable.ic_jarvis_wave, "Collapse sphere", Color.parseColor("#38BDF8")) {
            isExpanded = false
            pill.visibility = View.GONE
            sphere.visibility = View.VISIBLE
            layoutParams?.let { params ->
                val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(params.x.toFloat(), params.y.toFloat(), bounds)
                params.x = cx.toInt()
                params.y = cy.toInt()
                runCatching { wm.updateViewLayout(container, params) }
            }
        }
        val muteBtn = iconBtn(R.drawable.ic_mic, "Toggle mute", Color.WHITE) { onToggleMute() }
        val interruptBtn = iconBtn(R.drawable.ic_stop_square, "Interrupt", Color.parseColor("#38BDF8")) { onInterrupt() }
        val endBtn = iconBtn(R.drawable.ic_close, "End Jarvis", Color.parseColor("#F87171")) { onEnd() }

        pill.addView(collapseBtn)
        pill.addView(muteBtn)
        pill.addView(interruptBtn)
        pill.addView(endBtn)

        container.addView(sphere, LinearLayout.LayoutParams(orbPx, orbPx))
        container.addView(pill)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bounds.maxX.toInt()
            y = (dm.heightPixels * 0.44f).coerceIn(bounds.minY, bounds.maxY).toInt()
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
                    cancelFling()
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    downX = ev.rawX
                    downY = ev.rawY
                    startParamX = params.x
                    startParamY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(startParamX + dx, startParamY + dy, bounds)
                    params.x = cx.toInt()
                    params.y = cy.toInt()
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    val wobble = JarvisLiquidSpherePhysics.computeWobble(vx, vy)
                    sphere.scaleX = wobble.scaleX
                    sphere.scaleY = wobble.scaleY
                    sphere.rotation = wobble.tiltDegrees
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val rawVx = velocityTracker?.xVelocity ?: 0f
                    val rawVy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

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
                                isExpanded = !isExpanded
                                sphere.visibility = if (isExpanded) View.GONE else View.VISIBLE
                                pill.visibility = if (isExpanded) View.VISIBLE else View.GONE
                                if (isExpanded) {
                                    val pillWidth = dp(208).toFloat()
                                    val (px, py) = JarvisLiquidSpherePhysics.anchorMiniPill(
                                        bubbleX = params.x.toFloat(),
                                        bubbleY = params.y.toFloat(),
                                        bubbleSizePx = orbPx.toFloat(),
                                        pillWidthPx = pillWidth,
                                        pillHeightPx = dp(56).toFloat(),
                                        containerWidthPx = dm.widthPixels.toFloat(),
                                        containerHeightPx = dm.heightPixels.toFloat(),
                                        marginPx = marginPx,
                                        topMarginPx = topMarginPx,
                                        bottomMarginPx = bottomMarginPx
                                    )
                                    params.x = px.toInt()
                                    params.y = py.toInt()
                                }
                                runCatching { wm.updateViewLayout(container, params) }
                            }
                            pendingSingleTap = tapAction
                            mainHandler.postDelayed(tapAction, 260L)
                        }
                    } else {
                        // Free anywhere placement with momentum fling + damped wall bounce (NO edge snap!)
                        val (initVx, initVy) = JarvisLiquidSpherePhysics.clampVelocity(rawVx, rawVy)
                        var vx = initVx
                        var vy = initVy
                        var fx = params.x.toFloat()
                        var fy = params.y.toFloat()
                        var ticks = 0
                        val runner = object : Runnable {
                            override fun run() {
                                if (rootView == null || isExpanded || ticks >= 150) {
                                    sphere.scaleX = 1f
                                    sphere.scaleY = 1f
                                    sphere.rotation = 0f
                                    flingRunnable = null
                                    return
                                }
                                val step = JarvisLiquidSpherePhysics.stepFling(fx, fy, vx, vy, 0.016f, bounds)
                                fx = step.x
                                fy = step.y
                                vx = step.vx
                                vy = step.vy
                                params.x = fx.toInt()
                                params.y = fy.toInt()
                                val wobble = JarvisLiquidSpherePhysics.computeWobble(vx, vy, if (step.bounced) step.bounceStrength else 0f)
                                sphere.scaleX = wobble.scaleX
                                sphere.scaleY = wobble.scaleY
                                sphere.rotation = wobble.tiltDegrees
                                if (step.bounced && step.bounceStrength > 0.14f) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                runCatching { wm.updateViewLayout(container, params) }
                                ticks++
                                if (step.isMoving) {
                                    mainHandler.postDelayed(this, 16L)
                                } else {
                                    sphere.scaleX = 1f
                                    sphere.scaleY = 1f
                                    sphere.rotation = 0f
                                    flingRunnable = null
                                }
                            }
                        }
                        flingRunnable = runner
                        mainHandler.post(runner)
                    }
                    true
                }
                else -> false
            }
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

    private fun cancelFling() {
        flingRunnable?.let { mainHandler.removeCallbacks(it) }
        flingRunnable = null
    }

    private fun applyVisualState(state: JarvisConnectionState, isMuted: Boolean) {
        sphereView?.updateState(state, isMuted)
        muteButton?.setImageResource(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        muteButton?.setColorFilter(if (isMuted) Color.parseColor("#FBBF24") else Color.WHITE)
    }

    private fun hideInternal() {
        cancelFling()
        pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
        pendingSingleTap = null
        val v = rootView ?: return
        rootView = null
        sphereView = null
        pillContainer = null
        muteButton = null
        layoutParams = null
        isExpanded = false
        runCatching { windowManager?.removeView(v) }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        appContext.resources.displayMetrics
    ).toInt()

    /**
     * Lightweight Canvas-rendered 3D Glassmorphic Liquid Sphere for the system-wide overlay.
     */
    private class LiquidSphereOverlayView(context: Context) : View(context) {
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val glossRect = RectF()
        private var state = JarvisConnectionState.LISTENING
        private var isMuted = false
        private val iconDrawable = context.getDrawable(R.drawable.ic_jarvis_wave)?.mutate()
        private val mutedDrawable = context.getDrawable(R.drawable.ic_mic_off)?.mutate()

        init {
            contentDescription = "Jarvis floating liquid sphere"
        }

        fun updateState(nextState: JarvisConnectionState, muted: Boolean) {
            state = nextState
            isMuted = muted
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.40f
            val density = resources.displayMetrics.density

            val (c1, c2, c3) = when {
                isMuted -> Triple(0xFFFBBF24.toInt(), 0xFFD97706.toInt(), 0xFF451A03.toInt())
                state == JarvisConnectionState.SPEAKING -> Triple(0xFF2DD4BF.toInt(), 0xFF38BDF8.toInt(), 0xFF0A244D.toInt())
                state == JarvisConnectionState.LISTENING -> Triple(0xFF34D399.toInt(), 0xFF06B6D4.toInt(), 0xFF064E3B.toInt())
                state == JarvisConnectionState.THINKING || state == JarvisConnectionState.TOOL_RUNNING ->
                    Triple(0xFFA78BFA.toInt(), 0xFF2DD4BF.toInt(), 0xFF1E1B4B.toInt())
                state == JarvisConnectionState.ERROR -> Triple(0xFFF87171.toInt(), 0xFFEF4444.toInt(), 0xFF450A0A.toInt())
                else -> Triple(0xFF38BDF8.toInt(), 0xFF2563EB.toInt(), 0xFF0A1638.toInt())
            }

            // Ambient halo
            haloPaint.shader = RadialGradient(
                cx, cy, r + 9f * density,
                intArrayOf((c1 and 0x00FFFFFF) or 0x66000000, Color.TRANSPARENT),
                floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r + 9f * density, haloPaint)

            // Liquid radial sphere body
            bodyPaint.shader = RadialGradient(
                cx - r * 0.25f, cy - r * 0.25f, r * 1.45f,
                intArrayOf(0xB8FFFFFF.toInt(), c1, c2, c3),
                floatArrayOf(0f, 0.28f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, bodyPaint)

            // Curved top-left gloss highlight
            glossPaint.strokeWidth = 2.4f * density
            glossPaint.shader = LinearGradient(
                cx - r * 0.7f, cy - r * 0.7f, cx, cy,
                intArrayOf(0xDDFFFFFF.toInt(), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            glossRect.set(cx - r * 0.72f, cy - r * 0.74f, cx + r * 0.72f, cy + r * 0.70f)
            canvas.drawArc(glossRect, 200f, 70f, false, glossPaint)

            // Specular rim
            rimPaint.strokeWidth = 1.2f * density
            rimPaint.shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                intArrayOf(0xB3FFFFFF.toInt(), (c1 and 0x00FFFFFF) or 0x55000000, 0x66FFFFFF),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, rimPaint)

            // Centered vector icon
            val d = if (isMuted) mutedDrawable else iconDrawable
            if (d != null) {
                val half = (10.5f * density).toInt()
                d.setTint(Color.WHITE)
                d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
                d.draw(canvas)
            }
        }
    }
}
