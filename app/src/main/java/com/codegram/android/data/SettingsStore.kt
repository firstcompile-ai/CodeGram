package com.codegram.android.data

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isDarkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) = prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()

    var onboardingComplete: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, value).apply()

    var baseRuntimeReady: Boolean
        get() = prefs.getBoolean(KEY_BASE_RUNTIME_READY, false)
        set(value) = prefs.edit().putBoolean(KEY_BASE_RUNTIME_READY, value).apply()

    var activeAgentId: AgentId
        get() = AgentId.fromId(prefs.getString(KEY_ACTIVE_AGENT, AgentId.AGY.id) ?: AgentId.AGY.id)
        set(value) = prefs.edit().putString(KEY_ACTIVE_AGENT, value.id).apply()

    var approvalPolicy: ApprovalPolicy
        get() = ApprovalPolicy.fromValue(
            prefs.getString(KEY_APPROVAL_POLICY, ApprovalPolicy.ASK.value) ?: ApprovalPolicy.ASK.value
        )
        set(value) = prefs.edit().putString(KEY_APPROVAL_POLICY, value.value).apply()

    var activeWorkspacePath: String
        get() = prefs.getString(KEY_WORKSPACE_PATH, "/root/workspace") ?: "/root/workspace"
        set(value) = prefs.edit().putString(KEY_WORKSPACE_PATH, value).apply()

    var githubRepoSlug: String
        get() = prefs.getString(KEY_GITHUB_REPO, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GITHUB_REPO, value).apply()

    var keepScreenAwake: Boolean
        get() = prefs.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_SCREEN_AWAKE, value).apply()

    var terminalFontSizeSp: Float
        get() = prefs.getFloat(KEY_TERMINAL_FONT_SIZE, 13f).coerceIn(10f, 22f)
        set(value) = prefs.edit().putFloat(KEY_TERMINAL_FONT_SIZE, value.coerceIn(10f, 22f)).apply()

    fun setApiKey(agentId: AgentId, key: String) {
        prefs.edit().putString("api_key_${agentId.id}", key.trim()).apply()
    }

    fun getApiKey(agentId: AgentId): String =
        prefs.getString("api_key_${agentId.id}", "") ?: ""

    fun clearApiKey(agentId: AgentId) {
        prefs.edit().remove("api_key_${agentId.id}").apply()
    }

    companion object {
        private const val PREFS_NAME = "codegram_settings"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_BASE_RUNTIME_READY = "base_runtime_ready"
        private const val KEY_ACTIVE_AGENT = "active_agent"
        private const val KEY_APPROVAL_POLICY = "approval_policy"
        private const val KEY_WORKSPACE_PATH = "workspace_path"
        private const val KEY_GITHUB_REPO = "github_repo"
        private const val KEY_KEEP_SCREEN_AWAKE = "keep_screen_awake"
        private const val KEY_TERMINAL_FONT_SIZE = "terminal_font_size_sp"
    }
}
