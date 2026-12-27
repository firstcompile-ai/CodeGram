package com.codegram.android

import com.codegram.android.security.BiometricGuardController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricGuardControllerTest {

    @Test
    fun coldStartWithGuardEnabledLocksRootAndDisablesDrawer() {
        val guard = BiometricGuardController(initialEnabled = true)
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.isUnlocked)
        assertFalse(guard.state.value.drawerGesturesEnabled)
        assertTrue(guard.consumeAutoPromptOnForeground())
        assertFalse(guard.consumeAutoPromptOnForeground())
    }

    @Test
    fun cancelledFailedAndErrorAuthNeverUnlockState() {
        val guard = BiometricGuardController(initialEnabled = true)
        guard.onPromptLaunched()
        assertTrue(guard.isLocked)

        // User tapped outside or cancelled BiometricPrompt
        guard.onAuthErrorOrCancelled(isUserCancelled = true, message = "Canceled")
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.isUnlocked)
        assertFalse(guard.state.value.isPromptShowing)
        assertNull(guard.state.value.lastAuthError)
        assertFalse(guard.consumeAutoPromptOnForeground())

        // Failed biometric attempt
        guard.onPromptLaunched()
        guard.onAuthFailed("Fingerprint not recognized")
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.isUnlocked)
        assertEquals("Fingerprint not recognized", guard.state.value.lastAuthError)

        // System/hardware error
        guard.onAuthErrorOrCancelled(isUserCancelled = false, message = "Too many attempts")
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.isUnlocked)
        assertEquals("Too many attempts", guard.state.value.lastAuthError)

        // Unavailable biometrics still never bypasses lock
        guard.onBiometricUnavailable("No biometric or screen lock configured")
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.isUnlocked)

        // ONLY onAuthSucceeded unlocks
        guard.onPromptLaunched()
        guard.onAuthSucceeded()
        assertFalse(guard.isLocked)
        assertTrue(guard.state.value.isUnlocked)
        assertTrue(guard.state.value.drawerGesturesEnabled)
        assertNull(guard.state.value.lastAuthError)
    }

    @Test
    fun backgroundReturnRelocksAndRequestsFreshPromptWithoutLoopingOnCredentialCancel() {
        val guard = BiometricGuardController(initialEnabled = true)
        guard.onAuthSucceeded()
        assertFalse(guard.isLocked)

        // Backgrounding immediately re-locks and schedules one auto-prompt on return
        guard.onAppBackgrounded()
        assertTrue(guard.isLocked)
        assertFalse(guard.state.value.drawerGesturesEnabled)
        assertTrue(guard.consumeAutoPromptOnForeground())

        // If the system credential screen itself triggers onStop while prompt is showing, do not auto-re-loop
        guard.onPromptLaunched()
        guard.onAppBackgrounded()
        assertTrue(guard.isLocked)
        assertFalse(guard.consumeAutoPromptOnForeground())
    }

    @Test
    fun togglingGuardOffUnlocksAndEnablingInSettingsWaitsForBackground() {
        val guard = BiometricGuardController(initialEnabled = false)
        assertFalse(guard.isLocked)
        assertTrue(guard.state.value.drawerGesturesEnabled)

        // Enabling while inside Settings keeps current session unlocked until background/next launch
        guard.onConfigChanged(enabled = true)
        assertFalse(guard.isLocked)
        guard.onAppBackgrounded()
        assertTrue(guard.isLocked)

        // Disabling unlocks cleanly
        guard.onConfigChanged(enabled = false)
        assertFalse(guard.isLocked)
        assertTrue(guard.state.value.drawerGesturesEnabled)
    }
}
