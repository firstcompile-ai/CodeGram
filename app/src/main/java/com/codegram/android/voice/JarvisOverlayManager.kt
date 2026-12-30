package com.codegram.android.voice

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisEdgeSnapHelper
import kotlin.math.abs

/**
 * Optional system-wide `TYPE_APPLICATION_OVERLAY` floating bubble shown ONLY when:
 *  - `Settings.canDrawOverlays(context)` is granted
 *  - Jarvis session is active
 *  - App is backgrounded (never duplicates with the in-app Compose Mini Orb!)
 *
 * Uses strictly vector drawables (`res/drawable/ic_*.xml`), `FLAG_NOT_FOCUSABLE`,
 * zero Activity references, and zero `startActivity` calls from background services.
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
    private var orbButton: ImageView? = null
    private var pillContainer: LinearLayout? = null
    private var muteButton: ImageView? = null
    private var isExpanded = false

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
        val orbPx = dp(52)

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val orbBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#0A1638"))
            setStroke(dp(2), Color.parseColor("#3B82F6"))
        }
        val orb = ImageView(appContext).apply {
            background = orbBg
            setImageResource(R.drawable.ic_jarvis_wave)
            setColorFilter(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            contentDescription = "Jarvis floating bubble"
        }

        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(26).toFloat()
            setColor(Color.parseColor("#EE0A1638"))
            setStroke(dp(1), Color.parseColor("#4D60A5FA"))
        }
        val pill = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            visibility = View.GONE
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }

        fun iconBtn(resId: Int, desc: String, tintHex: Int, onClick: () -> Unit): ImageView =
            ImageView(appContext).apply {
                setImageResource(resId)
                setColorFilter(tintHex)
                contentDescription = desc
                val p = dp(10)
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                setOnClickListener { onClick() }
            }

        val muteBtn = iconBtn(R.drawable.ic_mic, "Toggle mute", Color.WHITE) { onToggleMute() }
        val interruptBtn = iconBtn(R.drawable.ic_stop_square, "Interrupt", Color.parseColor("#60A5FA")) { onInterrupt() }
        val endBtn = iconBtn(R.drawable.ic_close, "End Jarvis", Color.parseColor("#EF4444")) { onEnd() }
        val collapseBtn = iconBtn(R.drawable.ic_jarvis_wave, "Collapse bubble", Color.parseColor("#34D399")) {
            isExpanded = false
            pill.visibility = View.GONE
            orb.visibility = View.VISIBLE
        }

        pill.addView(collapseBtn)
        pill.addView(muteBtn)
        pill.addView(interruptBtn)
        pill.addView(endBtn)

        container.addView(orb, LinearLayout.LayoutParams(orbPx, orbPx))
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
            x = dm.widthPixels - orbPx - dp(12)
            y = (dm.heightPixels * 0.42f).toInt()
        }

        var downX = 0f
        var downY = 0f
        var startParamX = 0
        var startParamY = 0
        var moved = false

        orb.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startParamX = params.x
                    startParamY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    params.x = (startParamX + dx).toInt()
                    params.y = (startParamY + dy).toInt()
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isExpanded = !isExpanded
                        orb.visibility = if (isExpanded) View.GONE else View.VISIBLE
                        pill.visibility = if (isExpanded) View.VISIBLE else View.GONE
                    } else {
                        val snap = JarvisEdgeSnapHelper.snapToNearestEdge(
                            currentXPx = params.x.toFloat(),
                            currentYPx = params.y.toFloat(),
                            containerWidthPx = dm.widthPixels.toFloat(),
                            containerHeightPx = dm.heightPixels.toFloat(),
                            bubbleSizePx = orbPx.toFloat(),
                            horizontalMarginPx = dp(10).toFloat(),
                            topMarginPx = dp(48).toFloat(),
                            bottomMarginPx = dp(72).toFloat()
                        )
                        params.x = snap.xPx.toInt()
                        params.y = snap.yPx.toInt()
                    }
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, params)
            rootView = container
            layoutParams = params
            orbButton = orb
            pillContainer = pill
            muteButton = muteBtn
        }
    }

    private fun applyVisualState(state: JarvisConnectionState, isMuted: Boolean) {
        val strokeColor = when (state) {
            JarvisConnectionState.LISTENING -> Color.parseColor("#34D399")
            JarvisConnectionState.SPEAKING -> Color.parseColor("#60A5FA")
            JarvisConnectionState.THINKING,
            JarvisConnectionState.TOOL_RUNNING -> Color.parseColor("#A78BFA")
            JarvisConnectionState.ERROR -> Color.parseColor("#EF4444")
            else -> Color.parseColor("#3B82F6")
        }
        (orbButton?.background as? GradientDrawable)?.setStroke(dp(2), strokeColor)
        muteButton?.setImageResource(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        muteButton?.setColorFilter(if (isMuted) Color.parseColor("#FBBF24") else Color.WHITE)
    }

    private fun hideInternal() {
        val v = rootView ?: return
        rootView = null
        orbButton = null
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
}
