package com.codegram.android

import com.codegram.android.data.TerminalTabState
import com.codegram.android.pty.PtyEvent
import com.codegram.android.pty.PtyTerminalEmulatorController
import com.codegram.android.pty.TerminalCursorPolicy
import com.codegram.android.pty.TerminalEdgeSwipeTracker
import com.codegram.android.pty.TerminalExitPolicy
import com.codegram.android.pty.TerminalSessionNumbering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class TermuxTerminalPolishTest {

    private fun tab(id: String, title: String = id, customTitle: String = "") =
        TerminalTabState(id = id, title = title, customTitle = customTitle, isConnected = true)

    @Test
    fun exitPolicy_strictAutoCloseRules() {
        // Genuine exit frame + not signaled + user sent input -> auto-close for any exit code
        assertTrue(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(0, fromExitFrame = true, signaled = false), userSentInput = true))
        assertTrue(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(130, fromExitFrame = true, signaled = false), userSentInput = true))
        assertTrue(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(1, fromExitFrame = true, signaled = false), userSentInput = true))

        // Signaled kill (SIGKILL / phantom-process killer) -> keep tab + Restart Session
        assertFalse(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(137, fromExitFrame = true, signaled = true), userSentInput = true))

        // No exit frame (PRoot crash / waitFor fallback) -> keep tab
        assertFalse(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(0, fromExitFrame = false, signaled = false), userSentInput = true))

        // Startup exit with zero user input -> keep tab (no respawn loops)
        assertFalse(TerminalExitPolicy.shouldAutoCloseOnExit(PtyEvent.Exited(0, fromExitFrame = true, signaled = false), userSentInput = false))
    }

    @Test
    fun exitFlow_focusMiddleLastOnlyAndBackgroundExitAndNumbering() {
        val t1 = tab("a")
        val t2 = tab("b")
        val t3 = tab("c")

        // Middle session closes -> focus moves to same index (now t3 -> [2])
        val mid = TerminalExitPolicy.resolveTabRemoval(listOf(t1, t2, t3), currentActiveTabId = "b", closingTabId = "b")
        assertEquals(listOf("a", "c"), mid.tabs.map { it.id })
        assertEquals("c", mid.activeTabId)
        assertFalse(mid.spawnFreshOnlyTab)
        assertEquals("[2]", mid.toastLabel)
        assertEquals("[1]", TerminalSessionNumbering.drawerRowLabel(0, mid.tabs[0].customTitle))
        assertEquals("[2]", TerminalSessionNumbering.drawerRowLabel(1, mid.tabs[1].customTitle))

        // Last session in 3-tab list closes -> focus moves to previous (t2 -> [2])
        val last = TerminalExitPolicy.resolveTabRemoval(listOf(t1, t2, t3), currentActiveTabId = "c", closingTabId = "c")
        assertEquals(listOf("a", "b"), last.tabs.map { it.id })
        assertEquals("b", last.activeTabId)
        assertFalse(last.spawnFreshOnlyTab)
        assertEquals("[2]", last.toastLabel)

        // Only session closes -> stay on Terminal and spawn fresh [1]
        val only = TerminalExitPolicy.resolveTabRemoval(listOf(t1), currentActiveTabId = "a", closingTabId = "a")
        assertTrue(only.tabs.isEmpty())
        assertNull(only.activeTabId)
        assertTrue(only.spawnFreshOnlyTab)
        assertEquals("[1]", only.toastLabel)

        // Background exit after active tab -> focus unchanged, toast silent
        val bgAfter = TerminalExitPolicy.resolveTabRemoval(listOf(t1, t2, t3), currentActiveTabId = "a", closingTabId = "c")
        assertEquals(listOf("a", "b"), bgAfter.tabs.map { it.id })
        assertEquals("a", bgAfter.activeTabId)
        assertNull(bgAfter.toastLabel)

        // Background exit before active tab -> focus unchanged, badge renumbered [3] -> [2]
        val bgBefore = TerminalExitPolicy.resolveTabRemoval(listOf(t1, t2, t3), currentActiveTabId = "c", closingTabId = "a")
        assertEquals(listOf("b", "c"), bgBefore.tabs.map { it.id })
        assertEquals("c", bgBefore.activeTabId)
        assertEquals("[2]", bgBefore.toastLabel)

        // Renamed tab keeps [n] prefix recomputed by position
        assertEquals("[2] build", TerminalSessionNumbering.drawerRowLabel(1, "build"))
    }

    @Test
    fun exitFlow_duplicateExitedAndStaleSessionEventIgnored() {
        val activeSessions = mutableMapOf<String, Any>()
        val active = Any()
        val stale = Any()
        activeSessions["t1"] = active
        val exitHandled = AtomicBoolean(false)
        var closeCount = 0

        fun onExited(tabId: String, instance: Any, event: PtyEvent.Exited, userSentInput: Boolean) {
            if (activeSessions[tabId] !== instance) return
            if (!exitHandled.compareAndSet(false, true)) return
            if (TerminalExitPolicy.shouldAutoCloseOnExit(event, userSentInput)) {
                closeCount++
                activeSessions.remove(tabId)
            }
        }

        // Stale replaced/removed session event must be ignored
        onExited("t1", stale, PtyEvent.Exited(0, fromExitFrame = true, signaled = false), userSentInput = true)
        assertEquals(0, closeCount)
        assertTrue(activeSessions.containsKey("t1"))

        // First real Exited closes once
        onExited("t1", active, PtyEvent.Exited(130, fromExitFrame = true, signaled = false), userSentInput = true)
        assertEquals(1, closeCount)
        assertFalse(activeSessions.containsKey("t1"))

        // Duplicate Exited is strictly idempotent
        onExited("t1", active, PtyEvent.Exited(130, fromExitFrame = false, signaled = false), userSentInput = true)
        assertEquals(1, closeCount)
    }

    @Test
    fun cursorPolicy_solidInvertedWideCharDectcemScrollSelectionAndAltScreen() {
        val emu = PtyTerminalEmulatorController(initialCols = 40, initialRows = 10)
        emu.appendOutput("abc\u001B[3D") // cursor at col 0 over 'a'
        val snapDark = emu.snapshot(scrollOffsetRows = 0, isDark = true)
        val cDark = TerminalCursorPolicy.compute(snapDark, selectionActive = false, liveScrollOffsetRows = 0, isDark = true)
        assertTrue(cDark.draw)
        assertEquals(TerminalCursorPolicy.defaultForegroundArgb(true), cDark.blockColorArgb)
        assertEquals(TerminalCursorPolicy.defaultBackgroundArgb(true), cDark.glyphColorArgb)
        assertEquals("a", cDark.glyphText)
        assertEquals(1, cDark.colSpan)
        assertNotEquals(cDark.blockColorArgb, TerminalCursorPolicy.selectionHandleBlueArgb(true))

        val snapLight = emu.snapshot(scrollOffsetRows = 0, isDark = false)
        val cLight = TerminalCursorPolicy.compute(snapLight, selectionActive = false, liveScrollOffsetRows = 0, isDark = false)
        assertTrue(cLight.draw)
        assertEquals(TerminalCursorPolicy.defaultForegroundArgb(false), cLight.blockColorArgb)
        assertEquals(TerminalCursorPolicy.defaultBackgroundArgb(false), cLight.glyphColorArgb)
        assertNotEquals(cLight.blockColorArgb, TerminalCursorPolicy.selectionHandleBlueArgb(false))

        // Selection active hides cursor
        assertFalse(TerminalCursorPolicy.compute(snapDark, selectionActive = true, liveScrollOffsetRows = 0, isDark = true).draw)
        // Scrolled back hides cursor
        assertFalse(TerminalCursorPolicy.compute(snapDark, selectionActive = false, liveScrollOffsetRows = 2, isDark = true).draw)

        // Wide character under cursor spans 2 cells
        val wideEmu = PtyTerminalEmulatorController(initialCols = 40, initialRows = 10)
        wideEmu.appendOutput("\u4F60\u001B[2D") // CJK char at col 0..1, cursor moved back to col 0
        val wideSpec = TerminalCursorPolicy.compute(wideEmu.snapshot(0, true), false, 0, true)
        assertTrue(wideSpec.draw)
        assertEquals(0, wideSpec.col)
        assertEquals(2, wideSpec.colSpan)
        assertEquals("\u4F60", wideSpec.glyphText)

        // DECTCEM hide honoured in primary & alternate screen
        emu.appendOutput("\u001B[?25l")
        assertFalse(TerminalCursorPolicy.compute(emu.snapshot(0, true), false, 0, true).draw)
        emu.appendOutput("\u001B[?1049h\u001B[2;4H\u001B[?25hX\u001B[1D")
        val altVisible = TerminalCursorPolicy.compute(emu.snapshot(0, true), false, 0, true)
        assertTrue(altVisible.draw)
        assertEquals(1, altVisible.row)
        assertEquals(3, altVisible.col)
        assertEquals("X", altVisible.glyphText)
        emu.appendOutput("\u001B[?25l")
        assertFalse(TerminalCursorPolicy.compute(emu.snapshot(0, true), false, 0, true).draw)
    }

    @Test
    fun edgeSwipeTracker_andExclusionStripAndSourceContracts() {
        val tracker = TerminalEdgeSwipeTracker(edgeZonePx = 60f, touchSlopPx = 16f, triggerDistancePx = 48f)

        // Rightward drag from left edge opens drawer
        tracker.onDown(20f, 300f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        assertEquals(
            TerminalEdgeSwipeTracker.Decision.OPEN_DRAWER,
            tracker.onMove(80f, 305f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        )
        assertEquals(
            TerminalEdgeSwipeTracker.Decision.CONSUMED_AFTER_TRIGGER,
            tracker.onMove(120f, 308f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        )
        assertTrue(tracker.onUpOrCancel())

        // Vertical scroll wins over drawer
        tracker.onDown(20f, 300f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        assertEquals(
            TerminalEdgeSwipeTracker.Decision.CANCELLED,
            tracker.onMove(25f, 340f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        )
        assertFalse(tracker.onUpOrCancel())

        // Pinch / multi-touch wins over drawer
        tracker.onDown(20f, 300f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        assertEquals(
            TerminalEdgeSwipeTracker.Decision.CANCELLED,
            tracker.onMove(90f, 300f, pointerCount = 2, selectionActive = false, suppressSingleFinger = true)
        )
        assertFalse(tracker.onUpOrCancel())

        // Drag outside left edge zone does not trigger drawer
        tracker.onDown(120f, 300f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        assertEquals(
            TerminalEdgeSwipeTracker.Decision.NONE,
            tracker.onMove(220f, 300f, pointerCount = 1, selectionActive = false, suppressSingleFinger = false)
        )

        // Exclusion strip capped strictly at maxStripHeightPx (200dp equivalent)
        val rect = TerminalEdgeSwipeTracker.computeLeftExclusionRectBounds(
            viewWidthPx = 1080,
            viewHeightPx = 1600,
            stripWidthPx = 84,
            maxStripHeightPx = 600
        )
        assertNotNull(rect)
        assertEquals(0, rect!![0])
        assertEquals(84, rect[2])
        assertEquals(600, rect[3] - rect[1])

        // Static structural contracts
        val screenSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertFalse(screenSrc.contains("TerminalMinimalTopBar"))
        assertFalse(screenSrc.contains("R.drawable.ic_close"))
        assertFalse(screenSrc.contains("android.widget.Toast"))
        assertTrue(screenSrc.contains("TerminalCyberBanner"))
        assertTrue(screenSrc.contains("applyLeftEdgeGestureExclusion"))
        assertTrue(screenSrc.contains("clearSystemGestureExclusion"))
        assertTrue(screenSrc.contains("onClearBadgeToast"))

        val viewSrc = resolveSource("com/codegram/android/ui/terminal/NativeTermuxView.kt").readText()
        assertFalse(viewSrc.contains("blinkRunnable"))
        assertTrue(viewSrc.contains("TerminalCursorPolicy.compute"))
        assertTrue(viewSrc.contains("TerminalCursorPolicy.selectionHandleBlueArgb"))
        assertTrue(viewSrc.contains("setSystemGestureExclusionRects"))

        val ptySrc = (File("src/main/assets/runtime/pty_shell.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/pty_shell.py")).readText()
        assertTrue(ptySrc.contains("\"signaled\""))
        assertTrue(ptySrc.contains("_reap_child"))
    }

    private fun resolveSource(relPath: String): File {
        val candidates = listOf(
            File("src/main/java/$relPath"),
            File("app/src/main/java/$relPath")
        )
        return candidates.first { it.exists() }
    }
}
