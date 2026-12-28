package com.codegram.android.pty

import com.codegram.android.data.TerminalTabState
import kotlin.math.abs

/**
 * Pure, JUnit-testable helpers for Real-Termux terminal polish:
 *  - Sharp solid non-blinking block cursor with inverted glyph & wide-char handling
 *  - Position-based [1], [2], [3] session numbering & badge toast event model
 *  - Strict idempotent exit/auto-close & focus-selection policy
 *  - Left-edge drawer swipe arbitration & 200dp gesture exclusion strip bounds
 */
data class TerminalCursorRenderSpec(
    val draw: Boolean,
    val row: Int = 0,
    val col: Int = 0,
    val colSpan: Int = 1,
    val blockColorArgb: Int = 0,
    val glyphText: String = "",
    val glyphColorArgb: Int = 0,
    val bold: Boolean = false,
    val italic: Boolean = false
)

data class TerminalBadgeToastEvent(
    val seq: Long,
    val label: String
)

data class TerminalCloseResolution(
    val tabs: List<TerminalTabState>,
    val activeTabId: String?,
    val spawnFreshOnlyTab: Boolean,
    val toastLabel: String?
)

object TerminalSessionNumbering {
    fun numberForIndex(index: Int): Int = index + 1

    fun badgeLabelForIndex(index: Int): String = "[${numberForIndex(index)}]"

    fun drawerRowLabel(index: Int, customTitle: String): String {
        val badge = badgeLabelForIndex(index)
        val clean = customTitle.trim()
        return if (clean.isEmpty()) badge else "$badge $clean"
    }
}

object TerminalCursorPolicy {
    fun defaultForegroundArgb(isDark: Boolean): Int =
        if (isDark) 0xFFE6EDF3.toInt() else 0xFF111827.toInt()

    fun defaultBackgroundArgb(isDark: Boolean): Int =
        if (isDark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

    fun selectionHandleBlueArgb(isDark: Boolean): Int =
        if (isDark) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()

    fun compute(
        snapshot: TerminalScreenSnapshot,
        selectionActive: Boolean,
        liveScrollOffsetRows: Int,
        isDark: Boolean
    ): TerminalCursorRenderSpec {
        // Honour DECTCEM hide, scrolled-back history, active selection, and bounds in all buffers.
        if (!snapshot.cursorVisible || selectionActive ||
            snapshot.scrollOffsetRows > 0 || liveScrollOffsetRows > 0
        ) {
            return TerminalCursorRenderSpec(draw = false)
        }
        if (snapshot.rows <= 0 || snapshot.cols <= 0 ||
            snapshot.cursorRow !in 0 until snapshot.rows ||
            snapshot.cursorCol !in 0 until snapshot.cols
        ) {
            return TerminalCursorRenderSpec(draw = false)
        }

        val blockColor = defaultForegroundArgb(isDark)
        val bgColor = if (snapshot.defaultBgArgb != 0) snapshot.defaultBgArgb else defaultBackgroundArgb(isDark)
        val lineRuns = snapshot.lines.getOrNull(snapshot.cursorRow).orEmpty()

        var drawCol = snapshot.cursorCol
        var drawSpan = 1
        var glyph = ""
        var bold = false
        var italic = false

        outer@ for (run in lineRuns) {
            val runEnd = run.startCol + run.colSpan
            if (snapshot.cursorCol !in run.startCol until runEnd) continue
            var col = run.startCol
            var idx = 0
            val text = run.text
            while (idx < text.length && col < runEnd) {
                val cp = text.codePointAt(idx)
                val charCount = Character.charCount(cp)
                val width = if (cp >= 0x1100 && PtyTerminalEmulatorController.isWideCodePoint(cp)) 2 else 1
                if (snapshot.cursorCol in col until (col + width)) {
                    drawCol = col
                    drawSpan = width.coerceAtMost((snapshot.cols - col).coerceAtLeast(1))
                    glyph = text.substring(idx, idx + charCount)
                    bold = run.bold
                    italic = run.italic
                    break@outer
                }
                idx += charCount
                col += width
            }
        }

        return TerminalCursorRenderSpec(
            draw = true,
            row = snapshot.cursorRow,
            col = drawCol,
            colSpan = drawSpan,
            blockColorArgb = blockColor,
            glyphText = glyph,
            glyphColorArgb = bgColor,
            bold = bold,
            italic = italic
        )
    }
}

object TerminalExitPolicy {
    /**
     * Auto-close ONLY on a genuine user-driven shell exit:
     *  - exit frame arrived from pty_shell.py (not a PRoot crash / waitFor fallback)
     *  - signaled == false (not killed by SIGKILL/SIGSEGV/phantom-process killer)
     *  - user had sent input during this session (no respawn loops on startup exit)
     * Any numeric exit code (0, 1, 130, etc.) is valid when those hold.
     */
    fun shouldAutoCloseOnExit(event: PtyEvent.Exited, userSentInput: Boolean): Boolean =
        event.fromExitFrame && !event.signaled && userSentInput

    fun resolveTabRemoval(
        tabs: List<TerminalTabState>,
        currentActiveTabId: String?,
        closingTabId: String
    ): TerminalCloseResolution {
        val removeIdx = tabs.indexOfFirst { it.id == closingTabId }
        if (removeIdx < 0) {
            return TerminalCloseResolution(
                tabs = tabs,
                activeTabId = currentActiveTabId,
                spawnFreshOnlyTab = false,
                toastLabel = null
            )
        }
        val remaining = tabs.filterNot { it.id == closingTabId }
        if (remaining.isEmpty()) {
            return TerminalCloseResolution(
                tabs = emptyList(),
                activeTabId = null,
                spawnFreshOnlyTab = true,
                toastLabel = TerminalSessionNumbering.badgeLabelForIndex(0)
            )
        }

        val oldActiveIdx = tabs.indexOfFirst { it.id == currentActiveTabId }
        val closingActive = currentActiveTabId == closingTabId || oldActiveIdx < 0
        val newActiveId: String
        val newActiveIdx: Int
        if (closingActive) {
            // Focus session at the same index if available, else the previous session.
            newActiveIdx = removeIdx.coerceAtMost(remaining.lastIndex)
            newActiveId = remaining[newActiveIdx].id
        } else {
            // Closing a background session must never change focus.
            newActiveId = currentActiveTabId!!
            newActiveIdx = remaining.indexOfFirst { it.id == newActiveId }.coerceAtLeast(0)
        }

        val toast = if (closingActive || newActiveIdx != oldActiveIdx) {
            TerminalSessionNumbering.badgeLabelForIndex(newActiveIdx)
        } else {
            null
        }

        return TerminalCloseResolution(
            tabs = remaining,
            activeTabId = newActiveId,
            spawnFreshOnlyTab = false,
            toastLabel = toast
        )
    }
}

/**
 * Pure left-edge rightward drag recognizer for opening the Termux sessions drawer
 * without fighting vertical scroll, pinch zoom, or long-press text selection.
 */
class TerminalEdgeSwipeTracker(
    private val edgeZonePx: Float,
    private val touchSlopPx: Float,
    private val triggerDistancePx: Float
) {
    enum class Decision {
        NONE,
        OPEN_DRAWER,
        CONSUMED_AFTER_TRIGGER,
        CANCELLED
    }

    private var candidate = false
    private var triggered = false
    private var downX = 0f
    private var downY = 0f

    fun onDown(x: Float, y: Float, pointerCount: Int, selectionActive: Boolean, suppressSingleFinger: Boolean) {
        triggered = false
        candidate = pointerCount == 1 && !selectionActive && !suppressSingleFinger && x <= edgeZonePx
        downX = x
        downY = y
    }

    fun onMove(x: Float, y: Float, pointerCount: Int, selectionActive: Boolean, suppressSingleFinger: Boolean): Decision {
        if (triggered) return Decision.CONSUMED_AFTER_TRIGGER
        if (!candidate) return Decision.NONE
        if (pointerCount >= 2 || selectionActive || suppressSingleFinger) {
            candidate = false
            return Decision.CANCELLED
        }
        val dx = x - downX
        val dy = y - downY
        if (abs(dy) > touchSlopPx && abs(dy) > abs(dx)) {
            candidate = false
            return Decision.CANCELLED
        }
        if (dx >= triggerDistancePx && dx > abs(dy) * 1.5f) {
            candidate = false
            triggered = true
            return Decision.OPEN_DRAWER
        }
        return Decision.NONE
    }

    fun onUpOrCancel(): Boolean {
        val wasTriggered = triggered
        candidate = false
        triggered = false
        return wasTriggered
    }

    companion object {
        /** Computes a left-edge gesture exclusion strip capped strictly at [maxStripHeightPx] (200dp limit). */
        fun computeLeftExclusionRectBounds(
            viewWidthPx: Int,
            viewHeightPx: Int,
            stripWidthPx: Int,
            maxStripHeightPx: Int
        ): IntArray? {
            if (viewWidthPx <= 0 || viewHeightPx <= 0 || stripWidthPx <= 0 || maxStripHeightPx <= 0) {
                return null
            }
            val safeWidth = stripWidthPx.coerceAtMost(viewWidthPx)
            val safeHeight = maxStripHeightPx.coerceAtMost(viewHeightPx)
            val top = ((viewHeightPx - safeHeight) / 2).coerceAtLeast(0)
            return intArrayOf(0, top, safeWidth, top + safeHeight)
        }
    }
}
