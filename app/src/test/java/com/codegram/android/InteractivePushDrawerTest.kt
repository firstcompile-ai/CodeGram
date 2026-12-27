package com.codegram.android

import com.codegram.android.ui.drawer.PushDrawerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InteractivePushDrawerTest {

    @Test
    fun resolvesSettleTargetFromOffsetAndVelocity() {
        // High rightward velocity snaps open even from small offset
        assertTrue(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.12f, velocityX = 900f, wasOpen = false))
        // High leftward velocity snaps closed even when mostly open
        assertFalse(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.88f, velocityX = -900f, wasOpen = true))
        // Low velocity uses offset hysteresis cleanly
        assertFalse(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.25f, velocityX = 0f, wasOpen = false))
        assertTrue(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.35f, velocityX = 0f, wasOpen = false))
        assertTrue(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.72f, velocityX = 0f, wasOpen = true))
        assertFalse(PushDrawerLogic.resolveSettleTarget(currentProgress = 0.62f, velocityX = 0f, wasOpen = true))
    }

    @Test
    fun clampsProgressAndScrimAlphaCleanly() {
        assertEquals(0f, PushDrawerLogic.clampProgress(-0.4f), 0.001f)
        assertEquals(1f, PushDrawerLogic.clampProgress(1.5f), 0.001f)
        assertEquals(0f, PushDrawerLogic.scrimAlpha(0f, isDark = true), 0.001f)
        assertTrue(PushDrawerLogic.scrimAlpha(1f, isDark = true) > PushDrawerLogic.scrimAlpha(1f, isDark = false))
    }

    @Test
    fun pushDrawerDismissesKeyboardAndUsesInteractiveTranslation() {
        val drawerSrc = listOf(
            File("src/main/java/com/codegram/android/ui/drawer/InteractivePushDrawerContainer.kt"),
            File("app/src/main/java/com/codegram/android/ui/drawer/InteractivePushDrawerContainer.kt")
        ).first { it.exists() }.readText()

        assertTrue(drawerSrc.contains("LocalSoftwareKeyboardController"))
        assertTrue(drawerSrc.contains("latestKeyboard?.hide()"))
        assertTrue(drawerSrc.contains("translationX = progress.value * widthPx"))
        assertTrue(drawerSrc.contains("translationX = (p - 1f) * widthPx"))
        assertTrue(drawerSrc.contains("spring<Float>("))

        val mainSrc = listOf(
            File("src/main/java/com/codegram/android/MainActivity.kt"),
            File("app/src/main/java/com/codegram/android/MainActivity.kt")
        ).first { it.exists() }.readText()
        assertTrue(mainSrc.contains("InteractivePushDrawerContainer("))
    }
}
