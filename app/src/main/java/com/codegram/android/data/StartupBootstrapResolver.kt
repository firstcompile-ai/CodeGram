package com.codegram.android.data

import com.codegram.android.runtime.ExistingRuntimeStatus

/**
 * Explicit startup readiness gate so initial UI never defaults to Onboarding
 * before local rootfs files are checked on Dispatchers.IO.
 */
enum class BootstrapReadiness {
    CHECKING,
    READY,
    NEEDS_ONBOARDING
}

data class StartupBootstrapDecision(
    val readiness: BootstrapReadiness,
    val targetScreen: AppScreen,
    val baseRuntimeReady: Boolean,
    val needsSetupRecovery: Boolean
)

/**
 * Pure, unit-testable startup routing resolver:
 * - An existing healthy rootfs on disk (or core rootfs with prior ready marker/flag)
 *   NEVER triggers Linux Setup Onboarding on APK update, cold start, or slow DB load.
 * - Linux Setup Onboarding opens strictly when the core rootfs is genuinely missing
 *   or an incomplete first-time setup is actually running / interrupted.
 */
object StartupBootstrapResolver {
    fun resolve(
        diskStatus: ExistingRuntimeStatus,
        markedReady: Boolean,
        cachedBaseReady: Boolean,
        interrupted: Boolean,
        hasExtractedRootfsWithDpkg: Boolean,
        runningNow: Boolean,
        hasInstalledAgent: Boolean,
        onboardingDone: Boolean,
        resumeRoute: AppScreen,
        dbLoadTimedOut: Boolean = false
    ): StartupBootstrapDecision {
        val hasCoreRootfs = diskStatus.hasStage2Rootfs
        val baseReady = diskStatus.isFullyReady ||
            (hasCoreRootfs && (markedReady || cachedBaseReady)) ||
            (markedReady && !interrupted)
        val safeResume = resumeRoute.takeUnless { it.name.startsWith("ONBOARDING_") }
            ?: AppScreen.MAIN_CHAT

        return when {
            runningNow -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_BASE_SETUP,
                baseRuntimeReady = baseReady,
                needsSetupRecovery = false
            )
            diskStatus.isFullyReady -> when {
                (hasInstalledAgent || dbLoadTimedOut) && onboardingDone -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.READY,
                    targetScreen = safeResume,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
                hasInstalledAgent -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                    targetScreen = AppScreen.ONBOARDING_SIGN_IN,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
                else -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                    targetScreen = AppScreen.ONBOARDING_AGENT_PICKER,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
            }
            hasCoreRootfs && (markedReady || cachedBaseReady) -> when {
                (hasInstalledAgent || dbLoadTimedOut || onboardingDone) && onboardingDone -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.READY,
                    targetScreen = safeResume,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
                hasInstalledAgent -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                    targetScreen = AppScreen.ONBOARDING_SIGN_IN,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
                else -> StartupBootstrapDecision(
                    readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                    targetScreen = AppScreen.ONBOARDING_AGENT_PICKER,
                    baseRuntimeReady = true,
                    needsSetupRecovery = false
                )
            }
            interrupted -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_BASE_SETUP,
                baseRuntimeReady = false,
                needsSetupRecovery = true
            )
            baseReady && hasInstalledAgent && onboardingDone -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.READY,
                targetScreen = safeResume,
                baseRuntimeReady = true,
                needsSetupRecovery = false
            )
            baseReady && hasInstalledAgent -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_SIGN_IN,
                baseRuntimeReady = true,
                needsSetupRecovery = false
            )
            baseReady -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_AGENT_PICKER,
                baseRuntimeReady = true,
                needsSetupRecovery = false
            )
            !markedReady && hasExtractedRootfsWithDpkg -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_BASE_SETUP,
                baseRuntimeReady = false,
                needsSetupRecovery = false
            )
            else -> StartupBootstrapDecision(
                readiness = BootstrapReadiness.NEEDS_ONBOARDING,
                targetScreen = AppScreen.ONBOARDING_WELCOME,
                baseRuntimeReady = false,
                needsSetupRecovery = false
            )
        }
    }
}
