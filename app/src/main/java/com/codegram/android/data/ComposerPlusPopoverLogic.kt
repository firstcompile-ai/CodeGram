package com.codegram.android.data

/**
 * Tabs inside the Style 5 Dual-Tab Compact Popover anchored above the composer `+` button.
 */
enum class ComposerPopoverTab(val label: String) {
    ATTACH("Attach"),
    TOOLS("Tools")
}

/**
 * All 6 real composer actions exposed inside the dual-tab popover.
 * Each tab displays exactly 3 equal rounded tiles in a single row.
 */
enum class ComposerPopoverAction(
    val tab: ComposerPopoverTab,
    val label: String
) {
    PHOTOS(ComposerPopoverTab.ATTACH, "Photos"),
    CAMERA(ComposerPopoverTab.ATTACH, "Camera"),
    FILES(ComposerPopoverTab.ATTACH, "Files"),
    BROWSER(ComposerPopoverTab.TOOLS, "Browser"),
    MENTIONS(ComposerPopoverTab.TOOLS, "Mentions"),
    ACTIONS(ComposerPopoverTab.TOOLS, "Actions")
}

/**
 * Immutable UI state for the composer `+` dual-tab popover.
 */
data class ComposerPlusPopoverState(
    val isOpen: Boolean = false,
    val activeTab: ComposerPopoverTab = ComposerPopoverTab.ATTACH,
    val lastDismissedAtMs: Long = Long.MIN_VALUE / 2
)

/**
 * Pure state transitions and motion parameters for Style 5 — Dual-Tab Compact Popover.
 */
object ComposerPlusPopoverLogic {
    const val REOPEN_GUARD_MS: Long = 240L
    const val OPEN_DURATION_MS: Int = 200
    const val CLOSE_DURATION_MS: Int = 160
    const val TAB_SLIDE_DURATION_MS: Int = 180
    const val INITIAL_SCALE: Float = 0.92f
    const val VERTICAL_LIFT_DP: Float = 8f
    const val POPOVER_WIDTH_DP: Int = 260
    const val POPOVER_CORNER_DP: Int = 22
    const val PLUS_ROTATION_OPEN_DEG: Float = 45f
    const val PLUS_ROTATION_CLOSED_DEG: Float = 0f

    fun open(state: ComposerPlusPopoverState = ComposerPlusPopoverState()): ComposerPlusPopoverState =
        state.copy(isOpen = true, activeTab = ComposerPopoverTab.ATTACH)

    fun dismiss(
        state: ComposerPlusPopoverState,
        nowMs: Long
    ): ComposerPlusPopoverState {
        if (!state.isOpen) return state
        return state.copy(
            isOpen = false,
            activeTab = ComposerPopoverTab.ATTACH,
            lastDismissedAtMs = nowMs
        )
    }

    /**
     * Handles tapping the `+` / `×` button. If `dismissOnClickOutside` just closed
     * the popup milliseconds earlier on the exact same tap gesture, avoid immediately
     * re-opening it.
     */
    fun toggle(
        state: ComposerPlusPopoverState,
        nowMs: Long,
        reopenGuardMs: Long = REOPEN_GUARD_MS
    ): ComposerPlusPopoverState {
        if (state.isOpen) return dismiss(state, nowMs)
        val elapsed = nowMs - state.lastDismissedAtMs
        if (elapsed in 0L until reopenGuardMs) {
            return state
        }
        return open(state)
    }

    fun selectTab(
        state: ComposerPlusPopoverState,
        tab: ComposerPopoverTab
    ): ComposerPlusPopoverState = state.copy(activeTab = tab)

    fun onBackPressed(
        state: ComposerPlusPopoverState,
        nowMs: Long
    ): ComposerPlusPopoverState = if (state.isOpen) dismiss(state, nowMs) else state

    fun onActionSelected(
        state: ComposerPlusPopoverState,
        action: ComposerPopoverAction,
        nowMs: Long
    ): Pair<ComposerPlusPopoverState, ComposerPopoverAction> =
        dismiss(state, nowMs) to action

    fun actionsForTab(tab: ComposerPopoverTab): List<ComposerPopoverAction> =
        ComposerPopoverAction.entries.filter { it.tab == tab }

    fun plusButtonRotationDegrees(isOpen: Boolean): Float =
        if (isOpen) PLUS_ROTATION_OPEN_DEG else PLUS_ROTATION_CLOSED_DEG

    fun shouldAnimate(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f
}
