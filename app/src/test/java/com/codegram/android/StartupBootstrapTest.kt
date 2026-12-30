package com.codegram.android

import com.codegram.android.data.AppScreen
import com.codegram.android.data.BootstrapReadiness
import com.codegram.android.data.StartupBootstrapResolver
import com.codegram.android.runtime.ExistingRuntimeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StartupBootstrapTest {

    private fun source(relPath: String): String =
        listOf(File("src/main/$relPath"), File("app/src/main/$relPath"))
            .first { it.exists() }
            .readText()

    @Test
    fun initialUiStateDefaultsStrictlyToCheckingNeverOnboarding() {
        val initial = MainUiState()
        assertTrue(initial.isBootstrapping)
        assertEquals(BootstrapReadiness.CHECKING, initial.bootstrapState)
        assertFalse(initial.currentScreen.name.startsWith("ONBOARDING_"))
    }

    @Test
    fun existingRootfsNeverTriggersOnboardingOnApkUpdateOrDbTimeout() {
        val fullRootfs = ExistingRuntimeStatus(
            hasStage2Rootfs = true,
            hasNode = true,
            hasPython3 = true,
            hasGit = true,
            hasRipgrep = true
        )

        // Normal cold start after APK update
        val normal = StartupBootstrapResolver.resolve(
            diskStatus = fullRootfs,
            markedReady = true,
            cachedBaseReady = true,
            interrupted = false,
            hasExtractedRootfsWithDpkg = true,
            runningNow = false,
            hasInstalledAgent = true,
            onboardingDone = true,
            resumeRoute = AppScreen.MAIN_CHAT,
            dbLoadTimedOut = false
        )
        assertEquals(BootstrapReadiness.READY, normal.readiness)
        assertEquals(AppScreen.MAIN_CHAT, normal.targetScreen)
        assertTrue(normal.baseRuntimeReady)
        assertFalse(normal.needsSetupRecovery)

        // Slow DB hydration / timeout right after APK update must NEVER open Onboarding
        val timedOut = StartupBootstrapResolver.resolve(
            diskStatus = fullRootfs,
            markedReady = false,
            cachedBaseReady = true,
            interrupted = false,
            hasExtractedRootfsWithDpkg = true,
            runningNow = false,
            hasInstalledAgent = false,
            onboardingDone = true,
            resumeRoute = AppScreen.MAIN_CHAT,
            dbLoadTimedOut = true
        )
        assertEquals(BootstrapReadiness.READY, timedOut.readiness)
        assertEquals(AppScreen.MAIN_CHAT, timedOut.targetScreen)
        assertTrue(timedOut.baseRuntimeReady)
        assertFalse(timedOut.needsSetupRecovery)

        // Core rootfs present + prior ready flag avoids Linux Setup Onboarding even if a binary check lags
        val coreOnly = ExistingRuntimeStatus(
            hasStage2Rootfs = true,
            hasNode = true,
            hasPython3 = true,
            hasGit = true,
            hasRipgrep = false
        )
        val corePreserved = StartupBootstrapResolver.resolve(
            diskStatus = coreOnly,
            markedReady = true,
            cachedBaseReady = true,
            interrupted = false,
            hasExtractedRootfsWithDpkg = true,
            runningNow = false,
            hasInstalledAgent = true,
            onboardingDone = true,
            resumeRoute = AppScreen.TERMINAL,
            dbLoadTimedOut = false
        )
        assertEquals(BootstrapReadiness.READY, corePreserved.readiness)
        assertEquals(AppScreen.TERMINAL, corePreserved.targetScreen)
        assertTrue(corePreserved.baseRuntimeReady)
        assertFalse(corePreserved.needsSetupRecovery)
    }

    @Test
    fun missingRootfsOrGenuinePartialInstallOpensOnboarding() {
        val missing = ExistingRuntimeStatus(false, false, false, false, false)
        val fresh = StartupBootstrapResolver.resolve(
            diskStatus = missing,
            markedReady = false,
            cachedBaseReady = false,
            interrupted = false,
            hasExtractedRootfsWithDpkg = false,
            runningNow = false,
            hasInstalledAgent = false,
            onboardingDone = false,
            resumeRoute = AppScreen.MAIN_CHAT
        )
        assertEquals(BootstrapReadiness.NEEDS_ONBOARDING, fresh.readiness)
        assertEquals(AppScreen.ONBOARDING_WELCOME, fresh.targetScreen)
        assertFalse(fresh.baseRuntimeReady)

        val partial = StartupBootstrapResolver.resolve(
            diskStatus = ExistingRuntimeStatus(true, false, false, false, false),
            markedReady = false,
            cachedBaseReady = false,
            interrupted = true,
            hasExtractedRootfsWithDpkg = true,
            runningNow = false,
            hasInstalledAgent = false,
            onboardingDone = false,
            resumeRoute = AppScreen.MAIN_CHAT
        )
        assertEquals(BootstrapReadiness.NEEDS_ONBOARDING, partial.readiness)
        assertEquals(AppScreen.ONBOARDING_BASE_SETUP, partial.targetScreen)
        assertTrue(partial.needsSetupRecovery)
    }

    @Test
    fun startupRunsSilentBackgroundScriptRefreshAndGatesUiOnChecking() {
        val vmSrc = source("java/com/codegram/android/CodeGramViewModel.kt")
        assertTrue(vmSrc.contains("BootstrapReadiness.CHECKING"))
        assertTrue(vmSrc.contains("StartupBootstrapResolver.resolve("))
        assertTrue(vmSrc.contains("dbLoadTimedOut = true"))
        assertFalse(
            "Timeout fallback must never blindly route to ONBOARDING_BASE_SETUP",
            vmSrc.contains("needsSetupRecovery = true,\n                    currentScreen = AppScreen.ONBOARDING_BASE_SETUP")
        )
        // Script refresh must run silently on Dispatchers.IO without sitting inside withTimeoutOrNull.
        val timeoutIdx = vmSrc.indexOf("withTimeoutOrNull(10_000L)")
        val syncIdx = vmSrc.indexOf("launcher.syncOfflineRuntimeScripts()")
        assertTrue("syncOfflineRuntimeScripts must start before/outside DB timeout", syncIdx in 1 until timeoutIdx)

        val mainSrc = source("java/com/codegram/android/MainActivity.kt")
        assertTrue(mainSrc.contains("val isCheckingBootstrap = state.isBootstrapping"))
        assertTrue(mainSrc.contains("BootstrapReadiness.CHECKING"))

        val launcherSrc = source("java/com/codegram/android/runtime/PRootLauncher.kt")
        assertTrue(launcherSrc.contains("writeAssetAtomicallyIfChanged("))
        assertTrue(launcherSrc.contains("synchronized(bridgeAssetsLock)"))
    }
}
