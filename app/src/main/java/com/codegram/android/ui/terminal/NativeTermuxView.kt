package com.codegram.android.ui.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.codegram.android.pty.TerminalCursorPolicy
import com.codegram.android.pty.TerminalEdgeSwipeTracker
import com.codegram.android.pty.TerminalImeHandler
import com.codegram.android.pty.TerminalKeyEncoder
import com.codegram.android.pty.TerminalModifierState
import com.codegram.android.pty.TerminalScreenSnapshot
import com.codegram.android.pty.TerminalSelectionHelper
import com.codegram.android.pty.TermuxPinchZoomAccumulator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class TerminalSelectionState(
    val active: Boolean = false,
    val startRow: Int = 0,
    val startCol: Int = 0,
    val endRow: Int = 0,
    val endCol: Int = 0,
    val topPx: Float = 0f,
    val bottomPx: Float = 0f,
    val centerXPx: Float = 0f,
    val viewHeightPx: Int = 0,
    val viewWidthPx: Int = 0
)

/**
 * 100% native direct-typing Termux-equivalent Android [View] backed by the official
 * Apache-2.0 Termux TerminalEmulator snapshot:
 *  - Direct soft & hardware keyboard input via BaseInputConnection (zero bottom input box)
 *  - Auto-matched OLED Dark (#000000 / #E6EDF3 / #60A5FA) & Light (#FFFFFF / #111827 / #1D4ED8)
 *  - 2-finger pinch-to-zoom font resizing (8sp..26sp) with live SIGWINCH
 *  - Smooth 1-finger touch scroll & fling + Alternate Screen SGR 1006 / arrow wheel
 *  - Long-press Text Selection Mode with draggable left & right teardrop handles
 */
class NativeTermuxView(context: Context) : View(context) {

    var onTextInput: (String) -> Unit = {}
    var onPasteText: (String) -> Unit = {}
    var onRequestClipboardPaste: () -> Unit = {}
    var onKeyInput: (keyCode: Int, event: KeyEvent) -> Boolean = { _, _ -> false }
    var onResizeGrid: (cols: Int, rows: Int) -> Unit = { _, _ -> }
    var onLocalResizeReflow: (cols: Int, rows: Int, isDark: Boolean) -> TerminalScreenSnapshot? = { _, _, _ -> null }
    var onSendSigwinch: (cols: Int, rows: Int) -> Unit = { _, _ -> }
    var onFontSizeChanged: (Float) -> Unit = {}
    var onScrollWheelAlt: (up: Boolean, col1Based: Int, row1Based: Int) -> Unit = { _, _, _ -> }
    var onSelectionChanged: (TerminalSelectionState) -> Unit = {}
    var onOpenSessionsDrawer: () -> Unit = {}
    var getCtrlState: () -> TerminalModifierState = { TerminalModifierState.OFF }
    var getAltState: () -> TerminalModifierState = { TerminalModifierState.OFF }

    private var snapshot: TerminalScreenSnapshot? = null
    private var fontSizeSp: Float = 13f
    private var isDark: Boolean = true
    private var lastRenderedRevision: Int = -1
    private var scrollOffsetRows: Int = 0
    private var scrollRemainderPx: Float = 0f
    private var selection: TerminalSelectionState = TerminalSelectionState()
    private var draggingHandle: Int = 0 // 0=none, 1=start, 2=end

    private var padHPx = 8f * resources.displayMetrics.density
    private var padVPx = 6f * resources.displayMetrics.density
    private var handleRadiusPx = 7.5f * resources.displayMetrics.density
    private var handleHitRadiusPx = 22f * resources.displayMetrics.density // 44dp touch target
    private var lastGridCols = 0
    private var lastGridRows = 0

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val bgPaint = Paint()
    private val cursorPaint = Paint()
    private val selPaint = Paint().apply { color = 0x4D3B82F6 }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() }
    private val handlePath = Path()

    private var cellWidthPx: Float = 12f
    private var cellHeightPx: Float = 24f
    private var baselineOffsetPx: Float = 18f

    private val edgeSwipeTracker = TerminalEdgeSwipeTracker(
        edgeZonePx = 28f * resources.displayMetrics.density,
        touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        triggerDistancePx = max(ViewConfiguration.get(context).scaledTouchSlop * 2f, 24f * resources.displayMetrics.density)
    )

    private val scroller = OverScroller(context)
    private var lastFlingY = 0
    private val pinchAccumulator = TermuxPinchZoomAccumulator()
    private var pendingSigwinchCols = 0
    private var pendingSigwinchRows = 0
    private val sigwinchRunnable = Runnable {
        if (pendingSigwinchCols > 0 && pendingSigwinchRows > 0) {
            onSendSigwinch(pendingSigwinchCols, pendingSigwinchRows)
            pendingSigwinchCols = 0
            pendingSigwinchRows = 0
        }
    }
    private val imeHandler = TerminalImeHandler(
        onSendText = { text -> onTextInput(text) },
        onSendPaste = { text -> onPasteText(text) },
        onSendRawKey = { raw ->
            if (raw.all { it == '\u007F' }) {
                repeat(raw.length) {
                    val ev = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)
                    if (!onKeyInput(KeyEvent.KEYCODE_DEL, ev)) {
                        onTextInput("\u007F")
                    }
                }
            } else {
                onTextInput(raw)
            }
        }
    )

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinchAccumulator.onScaleBegin()
                parent?.requestDisallowInterceptTouchEvent(true)
                scroller.forceFinished(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val nextSp = pinchAccumulator.onScale(fontSizeSp, detector.scaleFactor) ?: return true
                applyFontSizeSp(nextSp, notify = false, localReflowImmediate = true, debounceSigwinch = true)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinchAccumulator.onScaleEnd(SystemClock.uptimeMillis())
                parent?.requestDisallowInterceptTouchEvent(false)
                // Flush debounced SIGWINCH immediately on pinch release & persist final font size
                flushPendingSigwinch()
                onFontSizeChanged(fontSizeSp)
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                scroller.forceFinished(true)
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (pinchAccumulator.shouldSuppressSingleFingerGestures(SystemClock.uptimeMillis(), e.pointerCount)) {
                    return false
                }
                if (selection.active) {
                    clearSelection()
                }
                focusAndShowKeyboard()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (pinchAccumulator.shouldSuppressSingleFingerGestures(SystemClock.uptimeMillis(), e.pointerCount)) return
                val (r, c) = pixelToGrid(e.x, e.y)
                val snap = snapshot ?: return
                val rowText = buildRowPlainText(snap, r)
                val (startC, endC) = TerminalSelectionHelper.findWordBounds(rowText, c)
                selection = withSelectionBounds(
                    TerminalSelectionState(
                        active = true,
                        startRow = r,
                        startCol = startC,
                        endRow = r,
                        endCol = endC
                    )
                )
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                onSelectionChanged(selection)
                invalidate()
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (pinchAccumulator.shouldSuppressSingleFingerGestures(SystemClock.uptimeMillis(), e2.pointerCount) || selection.active) {
                    return false
                }
                scrollByPixels(distanceY, e2.x, e2.y)
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (pinchAccumulator.shouldSuppressSingleFingerGestures(SystemClock.uptimeMillis(), e2.pointerCount) || selection.active) {
                    return false
                }
                if (snapshot?.isAlternateBuffer == true) return false
                lastFlingY = 0
                scroller.fling(
                    0, 0, 0, (-velocityY).toInt(),
                    0, 0, -50_000, 50_000
                )
                postInvalidateOnAnimation()
                return true
            }
        }
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        updateMetrics()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(sigwinchRunnable)
        clearSystemGestureExclusion()
        super.onDetachedFromWindow()
    }

    /** Restricts gesture exclusion strictly to a <=200dp left strip on API 29+. */
    fun applyLeftEdgeGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val density = resources.displayMetrics.density
        val bounds = TerminalEdgeSwipeTracker.computeLeftExclusionRectBounds(
            viewWidthPx = width,
            viewHeightPx = height,
            stripWidthPx = (28f * density).toInt(),
            maxStripHeightPx = (200f * density).toInt()
        )
        val rects = if (bounds != null) {
            listOf(Rect(bounds[0], bounds[1], bounds[2], bounds[3]))
        } else {
            emptyList()
        }
        ViewCompat.setSystemGestureExclusionRects(this, rects)
    }

    fun clearSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        ViewCompat.setSystemGestureExclusionRects(this, emptyList())
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        imeHandler.reset()
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                scrollOffsetRows = 0
                val ok = imeHandler.handleCommitText(text)
                invalidate()
                return ok
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                scrollOffsetRows = 0
                val ok = imeHandler.handleSetComposingText(text)
                invalidate()
                return ok
            }

            override fun finishComposingText(): Boolean {
                return imeHandler.handleFinishComposingText()
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                scrollOffsetRows = 0
                val ok = imeHandler.handleDeleteSurroundingText(beforeLength, afterLength)
                invalidate()
                return ok
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                return deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_MULTIPLE) {
                    scrollOffsetRows = 0
                    if (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        imeHandler.reset()
                    }
                    if (event.keyCode == KeyEvent.KEYCODE_PASTE ||
                        (event.keyCode == KeyEvent.KEYCODE_V && event.isCtrlPressed && event.isShiftPressed)
                    ) {
                        onRequestClipboardPaste()
                        invalidate()
                        return true
                    }
                    val handled = onKeyInput(event.keyCode, event)
                    if (handled) {
                        invalidate()
                        return true
                    }
                }
                return super.sendKeyEvent(event)
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                scrollOffsetRows = 0
                val ok = imeHandler.handlePerformEditorAction()
                invalidate()
                return ok
            }
        }
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_TAB)
        ) {
            if (onKeyInput(keyCode, event)) {
                invalidate()
                return true
            }
        }
        return super.onKeyPreIme(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        scrollOffsetRows = 0
        if (keyCode == KeyEvent.KEYCODE_PASTE ||
            (keyCode == KeyEvent.KEYCODE_V && event.isCtrlPressed && event.isShiftPressed)
        ) {
            onRequestClipboardPaste()
            invalidate()
            return true
        }
        if (onKeyInput(keyCode, event)) {
            invalidate()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    fun focusAndShowKeyboard() {
        requestFocus()
        requestFocusFromTouch()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val shown = imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) ?: false
        if (!shown) {
            val activity = findActivity()
            activity?.window?.let { win ->
                WindowInsetsControllerCompat(win, this).show(WindowInsetsCompat.Type.ime())
            }
        }
    }

    fun toggleSoftKeyboard() {
        val insets = ViewCompat.getRootWindowInsets(this)
        val imeVisible = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (imeVisible) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(windowToken, 0)
        } else {
            focusAndShowKeyboard()
        }
    }

    private fun findActivity(): android.app.Activity? {
        var ctx = context
        while (ctx is android.content.ContextWrapper) {
            if (ctx is android.app.Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun updateState(
        newSnapshot: TerminalScreenSnapshot?,
        newFontSizeSp: Float,
        darkTheme: Boolean,
        requestedScrollOffset: Int,
        revision: Int = 0
    ) {
        val themeChanged = isDark != darkTheme
        snapshot = newSnapshot
        isDark = darkTheme
        lastRenderedRevision = revision
        if (abs(newFontSizeSp - fontSizeSp) >= 0.05f || themeChanged) {
            applyFontSizeSp(newFontSizeSp, notify = false)
        }
        val maxScroll = newSnapshot?.activeTranscriptRows ?: 0
        scrollOffsetRows = requestedScrollOffset.coerceIn(0, maxScroll)
        postInvalidate()
    }

    fun currentScrollOffsetRows(): Int = scrollOffsetRows

    fun resetScrollToBottom() {
        scrollOffsetRows = 0
        invalidate()
    }

    fun selectAllVisible() {
        val snap = snapshot ?: return
        selection = TerminalSelectionState(
            active = true,
            startRow = 0,
            startCol = 0,
            endRow = (snap.rows - 1).coerceAtLeast(0),
            endCol = (snap.cols - 1).coerceAtLeast(0)
        )
        onSelectionChanged(selection)
        invalidate()
    }

    fun clearSelection() {
        if (!selection.active) return
        selection = TerminalSelectionState()
        draggingHandle = 0
        onSelectionChanged(selection)
        invalidate()
    }

    private fun applyFontSizeSp(
        sp: Float,
        notify: Boolean,
        localReflowImmediate: Boolean = false,
        debounceSigwinch: Boolean = false
    ) {
        fontSizeSp = TerminalKeyEncoder.clampFontSizeSp(sp)
        updateMetrics()
        if (localReflowImmediate && width > 0 && height > 0) {
            val (newCols, newRows) = TerminalKeyEncoder.computeGridSize(
                widthPx = width,
                heightPx = height,
                padHPx = padHPx,
                padVPx = padVPx,
                cellWidthPx = cellWidthPx,
                cellHeightPx = cellHeightPx
            )
            if (newCols != lastGridCols || newRows != lastGridRows) {
                lastGridCols = newCols
                lastGridRows = newRows
                // Immediate true soft-wrap reflow on frame 0 so zero characters clip on the right edge
                val reflowed = onLocalResizeReflow(newCols, newRows, isDark)
                if (reflowed != null) {
                    snapshot = reflowed
                }
                // Keep active cursor / prompt anchored smoothly at bottom of viewport
                scrollOffsetRows = 0
                if (debounceSigwinch) {
                    scheduleDebouncedSigwinch(newCols, newRows)
                } else {
                    onSendSigwinch(newCols, newRows)
                }
            }
        } else {
            emitResizeIfChanged(width, height)
        }
        if (notify) onFontSizeChanged(fontSizeSp)
        invalidate()
    }

    private fun scheduleDebouncedSigwinch(cols: Int, rows: Int) {
        pendingSigwinchCols = cols
        pendingSigwinchRows = rows
        removeCallbacks(sigwinchRunnable)
        postDelayed(sigwinchRunnable, 80L)
    }

    private fun flushPendingSigwinch() {
        removeCallbacks(sigwinchRunnable)
        if (pendingSigwinchCols > 0 && pendingSigwinchRows > 0) {
            onSendSigwinch(pendingSigwinchCols, pendingSigwinchRows)
            pendingSigwinchCols = 0
            pendingSigwinchRows = 0
        }
    }

    private fun updateMetrics() {
        val density = resources.displayMetrics.scaledDensity
        textPaint.textSize = fontSizeSp * density
        cellWidthPx = textPaint.measureText("M").coerceAtLeast(5f)
        val fm = textPaint.fontMetrics
        cellHeightPx = (fm.descent - fm.ascent + fm.leading).coerceAtLeast(10f)
        baselineOffsetPx = -fm.ascent
        handlePaint.color = TerminalCursorPolicy.selectionHandleBlueArgb(isDark)
        selPaint.color = 0x4D3B82F6
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        emitResizeIfChanged(w, h, debouncePtySigwinch = (lastGridCols > 0 && lastGridRows > 0))
    }

    private fun emitResizeIfChanged(w: Int, h: Int, debouncePtySigwinch: Boolean = false) {
        if (w <= 0 || h <= 0) return
        val (cols, rows) = TerminalKeyEncoder.computeGridSize(
            widthPx = w,
            heightPx = h,
            padHPx = padHPx,
            padVPx = padVPx,
            cellWidthPx = cellWidthPx,
            cellHeightPx = cellHeightPx
        )
        if (cols != lastGridCols || rows != lastGridRows) {
            lastGridCols = cols
            lastGridRows = rows
            if (debouncePtySigwinch) {
                val reflowed = onLocalResizeReflow(cols, rows, isDark)
                if (reflowed != null) {
                    snapshot = reflowed
                }
                scheduleDebouncedSigwinch(cols, rows)
                invalidate()
            } else {
                onResizeGrid(cols, rows)
            }
        }
    }

    private fun scrollByPixels(distanceY: Float, x: Float, y: Float) {
        val snap = snapshot ?: return
        scrollRemainderPx += distanceY
        val rowsDelta = (scrollRemainderPx / cellHeightPx).toInt()
        if (rowsDelta == 0) return
        scrollRemainderPx -= rowsDelta * cellHeightPx
        if (snap.isAlternateBuffer) {
            val (row, col) = pixelToGrid(x, y)
            val up = rowsDelta < 0
            repeat(min(abs(rowsDelta), 3)) {
                onScrollWheelAlt(up, col + 1, row + 1)
            }
        } else {
            val maxScroll = snap.activeTranscriptRows
            // Dragging content down (distanceY < 0) scrolls up into history (+scrollOffsetRows).
            scrollOffsetRows = (scrollOffsetRows - rowsDelta).coerceIn(0, maxScroll)
            invalidate()
        }
    }

    private fun pixelToGrid(x: Float, y: Float): Pair<Int, Int> {
        val snap = snapshot ?: return 0 to 0
        val col = ((x - padHPx) / cellWidthPx).toInt().coerceIn(0, (snap.cols - 1).coerceAtLeast(0))
        val row = ((y - padVPx) / cellHeightPx).toInt().coerceIn(0, (snap.rows - 1).coerceAtLeast(0))
        return row to col
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        val allLifted = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        pinchAccumulator.onPointerCountChanged(event.pointerCount, allLifted, now)
        if (event.pointerCount >= 2) {
            parent?.requestDisallowInterceptTouchEvent(true)
        } else if (allLifted) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }

        val suppressSingle = pinchAccumulator.shouldSuppressSingleFingerGestures(now, event.pointerCount)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edgeSwipeTracker.onDown(event.x, event.y, event.pointerCount, selection.active, suppressSingle)
            }
            MotionEvent.ACTION_MOVE -> {
                when (edgeSwipeTracker.onMove(event.x, event.y, event.pointerCount, selection.active, suppressSingle)) {
                    TerminalEdgeSwipeTracker.Decision.OPEN_DRAWER -> {
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        gestureDetector.onTouchEvent(cancel)
                        cancel.recycle()
                        onOpenSessionsDrawer()
                        return true
                    }
                    TerminalEdgeSwipeTracker.Decision.CONSUMED_AFTER_TRIGGER -> return true
                    TerminalEdgeSwipeTracker.Decision.CANCELLED,
                    TerminalEdgeSwipeTracker.Decision.NONE -> Unit
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (edgeSwipeTracker.onUpOrCancel()) return true
            }
        }

        if (selection.active && !suppressSingle) {
            val handled = handleSelectionTouch(event)
            if (handled) return true
        }
        scaleDetector.onTouchEvent(event)
        if (!suppressSingle) {
            gestureDetector.onTouchEvent(event)
        }
        return true
    }

    private fun buildRowPlainText(snap: TerminalScreenSnapshot, row: Int): String {
        val runs = snap.lines.getOrNull(row) ?: return ""
        val buf = CharArray(snap.cols) { ' ' }
        for (run in runs) {
            var col = run.startCol
            for (ch in run.text) {
                if (col in buf.indices) buf[col] = ch
                col++
            }
        }
        return String(buf)
    }

    private fun withSelectionBounds(sel: TerminalSelectionState): TerminalSelectionState {
        if (!sel.active) return sel
        val (r1, c1, r2, c2) = TerminalSelectionHelper.normalizeRange(sel.startRow, sel.startCol, sel.endRow, sel.endCol)
        val topPx = padVPx + r1 * cellHeightPx
        val bottomPx = padVPx + (r2 + 1) * cellHeightPx
        val sx = padHPx + c1 * cellWidthPx
        val ex = padHPx + (c2 + 1) * cellWidthPx
        val centerX = if (r1 == r2) (sx + ex) / 2f else width / 2f
        return sel.copy(
            topPx = topPx,
            bottomPx = bottomPx,
            centerXPx = centerX,
            viewHeightPx = height,
            viewWidthPx = width
        )
    }

    private fun handleSelectionTouch(event: MotionEvent): Boolean {
        val (r1, c1, r2, c2) = normalizedSelection()
        val startX = padHPx + c1 * cellWidthPx
        val startY = padVPx + (r1 + 1) * cellHeightPx + handleRadiusPx
        val endX = padHPx + (c2 + 1) * cellWidthPx
        val endY = padVPx + (r2 + 1) * cellHeightPx + handleRadiusPx
        val hitRadius = handleHitRadiusPx
        val edgeZonePx = 36f * resources.displayMetrics.density

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val dStart = hypot(event.x - startX, event.y - startY)
                val dEnd = hypot(event.x - endX, event.y - endY)
                draggingHandle = when {
                    dStart <= hitRadius && dStart <= dEnd -> 1
                    dEnd <= hitRadius -> 2
                    else -> 0
                }
                if (draggingHandle != 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    true
                } else {
                    false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle == 0) return false
                // Auto-scroll smoothly when dragging a handle near top or bottom edge
                val snap = snapshot
                if (snap != null && !snap.isAlternateBuffer) {
                    if (event.y < edgeZonePx && scrollOffsetRows < snap.activeTranscriptRows) {
                        scrollOffsetRows = (scrollOffsetRows + 1).coerceAtMost(snap.activeTranscriptRows)
                    } else if (event.y > height - edgeZonePx && scrollOffsetRows > 0) {
                        scrollOffsetRows = (scrollOffsetRows - 1).coerceAtLeast(0)
                    }
                }
                val (row, col) = pixelToGrid(event.x, event.y - handleRadiusPx * 0.8f)
                val updated = if (draggingHandle == 1) {
                    selection.copy(startRow = row, startCol = col)
                } else {
                    selection.copy(endRow = row, endCol = col)
                }
                selection = withSelectionBounds(updated)
                onSelectionChanged(selection)
                invalidate()
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingHandle != 0) {
                    draggingHandle = 0
                    parent?.requestDisallowInterceptTouchEvent(false)
                    true
                } else false
            }
            else -> false
        }
    }

    private fun normalizedSelection(): IntArray =
        TerminalSelectionHelper.normalizeRange(
            selection.startRow,
            selection.startCol,
            selection.endRow,
            selection.endCol
        )

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val currY = scroller.currY
            val dy = (currY - lastFlingY).toFloat()
            lastFlingY = currY
            if (dy != 0f) {
                scrollByPixels(dy, width / 2f, height / 2f)
            }
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val defaultBg = TerminalCursorPolicy.defaultBackgroundArgb(isDark)
        val defaultFg = TerminalCursorPolicy.defaultForegroundArgb(isDark)

        val snap = snapshot
        val bgDefault = snap?.defaultBgArgb?.takeIf { it != 0 } ?: defaultBg
        bgPaint.color = bgDefault
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Never leave a pure blank screen while PTY is initializing; use same sharp solid block cursor.
        if (snap == null) {
            textPaint.typeface = Typeface.MONOSPACE
            textPaint.color = defaultFg
            textPaint.isUnderlineText = false
            textPaint.isStrikeThruText = false
            canvas.drawText("Starting CodeGram Terminal...", padHPx, padVPx + baselineOffsetPx, textPaint)
            cursorPaint.color = defaultFg
            val cy = padVPx + cellHeightPx
            canvas.drawRect(padHPx, cy, padHPx + cellWidthPx.coerceAtLeast(8f), cy + cellHeightPx, cursorPaint)
            return
        }
        canvas.save()
        canvas.clipRect(padHPx, 0f, (width - padHPx).coerceAtLeast(padHPx), height.toFloat())
        for (rowIdx in snap.lines.indices) {
            val topY = padVPx + rowIdx * cellHeightPx
            val baselineY = topY + baselineOffsetPx
            for (run in snap.lines[rowIdx]) {
                if (run.startCol >= snap.cols) continue
                val startX = padHPx + run.startCol * cellWidthPx
                val safeSpan = min(run.colSpan, (snap.cols - run.startCol).coerceAtLeast(0))
                val wPx = safeSpan * cellWidthPx
                val safeFg = if (run.fgArgb == bgDefault) defaultFg else run.fgArgb
                if (run.bgArgb != bgDefault) {
                    textPaint.color = run.bgArgb
                    canvas.drawRect(startX, topY, startX + wPx, topY + cellHeightPx, textPaint)
                }
                val tfStyle = when {
                    run.bold && run.italic -> Typeface.BOLD_ITALIC
                    run.bold -> Typeface.BOLD
                    run.italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                textPaint.typeface = Typeface.create(Typeface.MONOSPACE, tfStyle)
                textPaint.color = if (run.dim) (safeFg and 0x00FFFFFF) or (0x99 shl 24) else safeFg
                textPaint.isUnderlineText = run.underline
                textPaint.isStrikeThruText = run.strikethrough
                canvas.drawText(run.text, startX, baselineY, textPaint)
            }
        }
        canvas.restore()
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.isUnderlineText = false
        textPaint.isStrikeThruText = false

        // Draw selection highlight & Termux-style blue teardrop handles (never inherit cursor color)
        if (selection.active) {
            val (r1, c1, r2, c2) = normalizedSelection()
            for (row in r1..r2) {
                val topY = padVPx + row * cellHeightPx
                val fromCol = if (row == r1) c1 else 0
                val toCol = if (row == r2) c2 + 1 else snap.cols
                val sx = padHPx + fromCol * cellWidthPx
                val ex = padHPx + toCol * cellWidthPx
                canvas.drawRect(sx, topY, ex, topY + cellHeightPx, selPaint)
            }
            handlePaint.color = TerminalCursorPolicy.selectionHandleBlueArgb(isDark)
            drawTeardropHandle(canvas, padHPx + c1 * cellWidthPx, padVPx + (r1 + 1) * cellHeightPx, left = true)
            drawTeardropHandle(canvas, padHPx + (c2 + 1) * cellWidthPx, padVPx + (r2 + 1) * cellHeightPx, left = false)
        } else {
            val cursorSpec = TerminalCursorPolicy.compute(
                snapshot = snap,
                selectionActive = false,
                liveScrollOffsetRows = scrollOffsetRows,
                isDark = isDark
            )
            if (cursorSpec.draw) {
                val cx = padHPx + cursorSpec.col * cellWidthPx
                val cy = padVPx + cursorSpec.row * cellHeightPx
                val blockW = (cellWidthPx * cursorSpec.colSpan).coerceAtLeast(6f)
                cursorPaint.color = cursorSpec.blockColorArgb
                canvas.drawRect(cx, cy, cx + blockW, cy + cellHeightPx, cursorPaint)
                if (cursorSpec.glyphText.isNotEmpty()) {
                    canvas.save()
                    canvas.clipRect(cx, cy, cx + blockW, cy + cellHeightPx)
                    val tfStyle = when {
                        cursorSpec.bold && cursorSpec.italic -> Typeface.BOLD_ITALIC
                        cursorSpec.bold -> Typeface.BOLD
                        cursorSpec.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    textPaint.typeface = Typeface.create(Typeface.MONOSPACE, tfStyle)
                    textPaint.color = cursorSpec.glyphColorArgb
                    textPaint.isUnderlineText = false
                    textPaint.isStrikeThruText = false
                    canvas.drawText(cursorSpec.glyphText, cx, cy + baselineOffsetPx, textPaint)
                    canvas.restore()
                    textPaint.typeface = Typeface.MONOSPACE
                }
            }
        }
    }

    private fun drawTeardropHandle(canvas: Canvas, tipX: Float, tipY: Float, left: Boolean) {
        val r = handleRadiusPx
        val cx = if (left) tipX - r * 0.85f else tipX + r * 0.85f
        val cy = tipY + r * 1.15f
        handlePath.reset()
        handlePath.moveTo(tipX, tipY)
        handlePath.lineTo(cx, cy - r * 0.95f)
        handlePath.lineTo(if (left) cx + r * 0.95f else cx - r * 0.95f, cy)
        handlePath.close()
        canvas.drawPath(handlePath, handlePaint)
        canvas.drawCircle(cx, cy, r * 0.92f, handlePaint)
    }

    companion object {
        @Suppress("unused")
        fun createKeyDownEvent(keyCode: Int): KeyEvent =
            KeyEvent(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, keyCode, 0)
    }
}
