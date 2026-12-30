package com.codegram.android.navigation

import android.os.SystemClock
import com.codegram.android.data.AppScreen

/**
 * Outcome of a root-screen Back press evaluated by [DoubleBackExitController].
 */
enum class BackExitDecision {
    ShouldWarn,
    ShouldExit
}

/**
 * Pure, monotonic-clock controller implementing the 2-second Double-Back-to-Exit confirmation.
 *
 * - 1st press records the timestamp and returns [BackExitDecision.ShouldWarn].
 * - 2nd press within `<= windowMs` clears the timestamp and returns [BackExitDecision.ShouldExit].
 * - Presses after `> windowMs` reset the window and return [BackExitDecision.ShouldWarn].
 */
class DoubleBackExitController(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    private var lastBackPressMs: Long? = null

    fun onBackPressed(): BackExitDecision {
        val now = clock()
        val prev = lastBackPressMs
        return if (prev != null && now >= prev && (now - prev) <= windowMs) {
            lastBackPressMs = null
            BackExitDecision.ShouldExit
        } else {
            lastBackPressMs = now
            BackExitDecision.ShouldWarn
        }
    }

    fun reset() {
        lastBackPressMs = null
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 2_000L
        const val EXIT_HINT = "Press back again to exit"
    }
}

/**
 * Centralized parent-screen resolver for the predictive-back-compatible navigation hierarchy.
 * Returning `null` indicates a root screen where [DoubleBackExitController] should run.
 */
object BackNavigationResolver {
    fun resolveParentScreen(screen: AppScreen): AppScreen? = when (screen) {
        AppScreen.SETTINGS_CUSTOM_INSTRUCTIONS,
        AppScreen.SETTINGS_MEMORY_BRAIN,
        AppScreen.SETTINGS_SKILLS,
        AppScreen.SETTINGS_REA,
        AppScreen.SETTINGS_USAGE,
        AppScreen.SETTINGS_PLUGINS,
        AppScreen.SETTINGS_APPEARANCE,
        AppScreen.SETTINGS_SECURITY,
        AppScreen.SETTINGS_VOICE,
        AppScreen.SETTINGS_ABOUT,
        AppScreen.SETTINGS_TERMS,
        AppScreen.SETTINGS_PRIVACY,
        AppScreen.SETTINGS_LICENSES,
        AppScreen.AGENTS_MANAGER,
        AppScreen.PERMISSIONS -> AppScreen.SETTINGS

        AppScreen.AGENT_ACCOUNT_AUTH -> AppScreen.AGENTS_MANAGER

        AppScreen.AGY_SIGN_IN,
        AppScreen.FILES,
        AppScreen.TERMINAL,
        AppScreen.GIT,
        AppScreen.PREVIEW,
        AppScreen.SETTINGS,
        AppScreen.JARVIS_LIVE,
        AppScreen.GITHUB_BUILDER,
        AppScreen.MCP_PLUGINS -> AppScreen.MAIN_CHAT

        AppScreen.ONBOARDING_BASE_SETUP -> AppScreen.ONBOARDING_WELCOME
        AppScreen.ONBOARDING_AGENT_PICKER -> AppScreen.ONBOARDING_BASE_SETUP
        AppScreen.ONBOARDING_SIGN_IN -> AppScreen.ONBOARDING_AGENT_PICKER

        AppScreen.MAIN_CHAT,
        AppScreen.ONBOARDING_WELCOME -> null
    }
}
