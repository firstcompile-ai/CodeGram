package com.codegram.android

import com.codegram.android.data.ComposerPlusPopoverLogic
import com.codegram.android.data.ComposerPlusPopoverState
import com.codegram.android.data.ComposerPopoverAction
import com.codegram.android.data.ComposerPopoverTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ComposerPlusPopoverTest {

    private fun source(relPath: String): String =
        listOf(File("src/main/$relPath"), File("app/src/main/$relPath"))
            .first { it.exists() }
            .readText()

    @Test
    fun defaultOpenUsesAttachTabAndResetsAfterDismiss() {
        val initial = ComposerPlusPopoverState()
        assertFalse(initial.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, initial.activeTab)

        val opened = ComposerPlusPopoverLogic.open(initial)
        assertTrue(opened.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, opened.activeTab)

        val onTools = ComposerPlusPopoverLogic.selectTab(opened, ComposerPopoverTab.TOOLS)
        assertEquals(ComposerPopoverTab.TOOLS, onTools.activeTab)
        assertTrue(onTools.isOpen)

        val closed = ComposerPlusPopoverLogic.dismiss(onTools, nowMs = 1000L)
        assertFalse(closed.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, closed.activeTab)

        val reopened = ComposerPlusPopoverLogic.toggle(closed, nowMs = 1500L)
        assertTrue(reopened.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, reopened.activeTab)
    }

    @Test
    fun toggleGuardsAgainstImmediateReopenAfterOutsideDismiss() {
        val opened = ComposerPlusPopoverLogic.open()
        val dismissed = ComposerPlusPopoverLogic.dismiss(opened, nowMs = 5000L)
        assertFalse(dismissed.isOpen)

        // Tap arriving inside guard window (same tap gesture on the x button).
        val suppressed = ComposerPlusPopoverLogic.toggle(dismissed, nowMs = 5100L)
        assertFalse(suppressed.isOpen)

        // Subsequent intentional tap after guard window reopens cleanly.
        val reopened = ComposerPlusPopoverLogic.toggle(dismissed, nowMs = 5300L)
        assertTrue(reopened.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, reopened.activeTab)

        // Tapping while open closes immediately.
        val closedAgain = ComposerPlusPopoverLogic.toggle(reopened, nowMs = 5400L)
        assertFalse(closedAgain.isOpen)
    }

    @Test
    fun backPressAndActionSelectionDismissCleanly() {
        val onTools = ComposerPlusPopoverLogic.selectTab(
            ComposerPlusPopoverLogic.open(),
            ComposerPopoverTab.TOOLS
        )

        val afterBack = ComposerPlusPopoverLogic.onBackPressed(onTools, nowMs = 2000L)
        assertFalse(afterBack.isOpen)
        assertEquals(ComposerPopoverTab.ATTACH, afterBack.activeTab)

        // Back when already closed is a no-op (keeps prior timestamp).
        val noopBack = ComposerPlusPopoverLogic.onBackPressed(afterBack, nowMs = 2500L)
        assertEquals(afterBack, noopBack)

        for (action in ComposerPopoverAction.entries) {
            val start = ComposerPlusPopoverLogic.selectTab(
                ComposerPlusPopoverLogic.open(),
                action.tab
            )
            val (nextState, dispatched) = ComposerPlusPopoverLogic.onActionSelected(
                start,
                action,
                nowMs = 3000L
            )
            assertFalse("Picking ${action.label} must dismiss popover", nextState.isOpen)
            assertEquals(action, dispatched)
        }
    }

    @Test
    fun eachTabHasExactlyThreeExpectedActions() {
        assertEquals(
            listOf("Photos", "Camera", "Files"),
            ComposerPlusPopoverLogic.actionsForTab(ComposerPopoverTab.ATTACH).map { it.label }
        )
        assertEquals(
            listOf("Browser", "Mentions", "Actions"),
            ComposerPlusPopoverLogic.actionsForTab(ComposerPopoverTab.TOOLS).map { it.label }
        )
    }

    @Test
    fun rotationAndReduceMotionContract() {
        assertEquals(0f, ComposerPlusPopoverLogic.plusButtonRotationDegrees(false), 0.001f)
        assertEquals(45f, ComposerPlusPopoverLogic.plusButtonRotationDegrees(true), 0.001f)
        assertFalse(ComposerPlusPopoverLogic.shouldAnimate(0f))
        assertFalse(ComposerPlusPopoverLogic.shouldAnimate(-1f))
        assertTrue(ComposerPlusPopoverLogic.shouldAnimate(1f))
        assertTrue(ComposerPlusPopoverLogic.shouldAnimate(0.5f))
    }

    @Test
    fun sourceContractsVerifyAllSixHandlersKeyboardSafetyAndThemeParity() {
        val sheets = source("java/com/codegram/android/ui/chat/ComposerSheets.kt")
        val chat = source("java/com/codegram/android/ui/chat/ChatScreen.kt")
        val plusBlock = sheets.substringAfter("fun ComposerPlusPopup").substringBefore("fun BrowserUrlDialog")

        assertTrue(plusBlock.contains("Popup("))
        assertTrue(plusBlock.contains("focusable = false"))
        assertTrue(plusBlock.contains("dismissOnClickOutside = true"))
        assertTrue(plusBlock.contains("dismissOnBackPress = true"))
        assertTrue(plusBlock.contains("0xFF0A1638"))
        assertTrue(plusBlock.contains("0xFF10204D"))
        assertTrue(plusBlock.contains("0xFFF1F5F9"))
        assertTrue(plusBlock.contains("AnimatedContent("))
        assertTrue(plusBlock.contains("LocalCodeGramReduceMotion"))
        assertFalse(plusBlock.contains("ModalBottomSheet("))

        assertTrue(chat.contains("BackHandler(enabled = plusPopoverState.isOpen)"))
        assertTrue(chat.contains("onPhotos = onAttachImage"))
        assertTrue(chat.contains("onCamera = onCaptureCamera"))
        assertTrue(chat.contains("onFiles = onAttachFile"))
        assertTrue(chat.contains("onBrowser = { showBrowserDialog = true }"))
        assertTrue(chat.contains("onMentions = {"))
        assertTrue(chat.contains("onActions = { showActionsSheet = true }"))
        assertTrue(chat.contains("rotationZ = plusRotation"))
        assertTrue(chat.contains("plusPopoverGapPx"))
    }
}
