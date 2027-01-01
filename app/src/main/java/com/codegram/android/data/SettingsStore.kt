package com.codegram.android.data

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // One-time upgrade off legacy slow/choppy audio gate defaults so speech is crisp & fast immediately
        if (!prefs.getBoolean(KEY_JARVIS_AUDIO_LATENCY_V2, false)) {
            prefs.edit()
                .putInt(KEY_JARVIS_TURN_PAUSE_MS, 580)
                .putString(KEY_JARVIS_NOISE_SHIELD, com.codegram.android.runtime.JarvisNoiseShieldMode.BALANCED.id)
                .putFloat(KEY_JARVIS_NOISE_SENSITIVITY, 0.72f)
                .putFloat(KEY_JARVIS_NOISE_FLOOR_RMS, 0.012f)
                .putInt(KEY_JARVIS_ECHO_COOLDOWN_MS, 280)
                .putBoolean(KEY_JARVIS_AUDIO_LATENCY_V2, true)
                .apply()
        }
        // One-time upgrade: disable unsolicited startup briefing & harden speaker self-interrupt guard
        if (!prefs.getBoolean(KEY_JARVIS_CHATGPT_VOICE_V3, false)) {
            prefs.edit()
                .putBoolean(KEY_JARVIS_STARTUP_BRIEFING, false)
                .putInt(KEY_JARVIS_TURN_PAUSE_MS, 580)
                .putInt(KEY_JARVIS_BARGE_IN_CHUNKS, 3)
                .putInt(KEY_JARVIS_ECHO_COOLDOWN_MS, 280)
                .putBoolean(KEY_JARVIS_CHATGPT_VOICE_V3, true)
                .apply()
        }
    }

    var isDarkTheme: Boolean
        get() = themeMode != ThemeMode.LIGHT
        set(value) {
            themeMode = if (value) ThemeMode.DARK else ThemeMode.LIGHT
        }

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, if (prefs.getBoolean(KEY_DARK_THEME, true)) "dark" else "light") ?: "dark")
        set(value) = prefs.edit()
            .putString(KEY_THEME_MODE, value.id)
            .putBoolean(KEY_DARK_THEME, value != ThemeMode.LIGHT)
            .apply()

    var logoStyle: LogoStyle
        get() = LogoStyle.fromId(prefs.getString(KEY_LOGO_STYLE, LogoStyle.FULL_COLOR.id) ?: LogoStyle.FULL_COLOR.id)
        set(value) = prefs.edit().putString(KEY_LOGO_STYLE, value.id).apply()

    var biometricLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC_LOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_BIOMETRIC_LOCK, value).apply()

    var showSectionTabs: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SECTION_TABS, false)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_SECTION_TABS, value).apply()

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
            prefs.getString(KEY_APPROVAL_POLICY, ApprovalPolicy.AUTO_EDIT.value) ?: ApprovalPolicy.AUTO_EDIT.value
        )
        set(value) = prefs.edit().putString(KEY_APPROVAL_POLICY, value.value).apply()

    var activeWorkspacePath: String
        get() = prefs.getString(KEY_WORKSPACE_PATH, "/root/workspace") ?: "/root/workspace"
        set(value) = prefs.edit().putString(KEY_WORKSPACE_PATH, value).apply()

    var githubRepoSlug: String
        get() = prefs.getString(KEY_GITHUB_REPO, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GITHUB_REPO, value.trim()).apply()

    var activeBranch: String
        get() = prefs.getString(KEY_ACTIVE_BRANCH, "Default") ?: "Default"
        set(value) = prefs.edit().putString(KEY_ACTIVE_BRANCH, value.trim().ifBlank { "Default" }).apply()

    var agyQuotaCacheJson: String
        get() = prefs.getString(KEY_AGY_QUOTA_CACHE, "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_AGY_QUOTA_CACHE).apply()
            } else {
                prefs.edit().putString(KEY_AGY_QUOTA_CACHE, value).apply()
            }
        }

    var agyQuotaCacheByAccountJson: String
        get() = prefs.getString(KEY_AGY_QUOTA_CACHE_BY_ACCOUNT, "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_AGY_QUOTA_CACHE_BY_ACCOUNT).apply()
            } else {
                prefs.edit().putString(KEY_AGY_QUOTA_CACHE_BY_ACCOUNT, value).apply()
            }
        }

    var githubOAuthClientId: String
        get() = prefs.getString(KEY_GITHUB_OAUTH_CLIENT_ID, "")?.takeIf { it.isNotBlank() }
            ?: GitHubDeviceAuthManager.DEFAULT_CLIENT_ID
        set(value) = prefs.edit().putString(KEY_GITHUB_OAUTH_CLIENT_ID, value.trim()).apply()

    var githubProfileJson: String
        get() {
            val enc = prefs.getString(KEY_GITHUB_PROFILE_ENC, "") ?: ""
            return TokenCipher.decrypt(enc)
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) {
                prefs.edit().remove(KEY_GITHUB_PROFILE_ENC).apply()
            } else {
                prefs.edit().putString(KEY_GITHUB_PROFILE_ENC, TokenCipher.encrypt(clean)).apply()
            }
        }

    var githubToken: String
        get() {
            val enc = prefs.getString(KEY_GITHUB_TOKEN_ENC, "") ?: ""
            if (enc.isEmpty()) return ""
            val decrypted = runCatching { TokenCipher.decrypt(enc) }.getOrNull().orEmpty()
            val clean = GitHubTokenResolver.sanitizeToken(decrypted)
            if (clean.isEmpty()) {
                // Heal corrupt or unreadable keystore entry so UI never gets trapped in fake signed-in state
                prefs.edit().remove(KEY_GITHUB_TOKEN_ENC).apply()
            }
            return clean
        }
        set(value) {
            val clean = GitHubTokenResolver.sanitizeToken(value)
            if (clean.isEmpty()) {
                prefs.edit().remove(KEY_GITHUB_TOKEN_ENC).apply()
            } else {
                prefs.edit().putString(KEY_GITHUB_TOKEN_ENC, TokenCipher.encrypt(clean)).apply()
            }
        }

    var keepScreenAwake: Boolean
        get() = prefs.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_SCREEN_AWAKE, value).apply()

    /** Per-chat persisted structured plan cards (bounded to latest 30 chats; zero DB migration). */
    var savedPlanCardsByChatJson: String
        get() = prefs.getString(KEY_SAVED_PLAN_CARDS_JSON, "") ?: ""
        set(value) {
            savePlanCardsByChatCommit(value)
        }

    fun savePlanCardsByChatCommit(value: String): Boolean =
        if (value.isBlank()) {
            prefs.edit().remove(KEY_SAVED_PLAN_CARDS_JSON).commit()
        } else {
            prefs.edit().putString(KEY_SAVED_PLAN_CARDS_JSON, value).commit()
        }

    /** Latest active/last turn metadata for instant cold-start recovery. */
    var activeTurnJournalJson: String
        get() = prefs.getString(KEY_ACTIVE_TURN_JOURNAL_JSON, "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_ACTIVE_TURN_JOURNAL_JSON).commit()
            } else {
                prefs.edit().putString(KEY_ACTIVE_TURN_JOURNAL_JSON, value).commit()
            }
        }

    /** Per-chat persisted subagent states (bounded to latest 30 chats; zero DB migration). */
    var savedSubagentsByChatJson: String
        get() = prefs.getString(KEY_SAVED_SUBAGENTS_JSON, "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_SAVED_SUBAGENTS_JSON).apply()
            } else {
                prefs.edit().putString(KEY_SAVED_SUBAGENTS_JSON, value).apply()
            }
        }

    /** Non-secret pending CLI auth metadata encrypted via TokenCipher (survives Chrome switch). */
    var pendingCliAuthJson: String
        get() {
            val enc = prefs.getString(KEY_PENDING_CLI_AUTH_ENC, "") ?: ""
            if (enc.isEmpty()) return ""
            return runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            savePendingCliAuthCommit(value)
        }

    fun savePendingCliAuthCommit(rawJson: String): Boolean {
        val clean = rawJson.trim()
        return if (clean.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_CLI_AUTH_ENC).commit()
        } else {
            val enc = TokenCipher.encrypt(clean)
            if (enc.isEmpty()) return false
            prefs.edit().putString(KEY_PENDING_CLI_AUTH_ENC, enc).commit()
        }
    }

    fun clearPendingCliAuth() {
        prefs.edit().remove(KEY_PENDING_CLI_AUTH_ENC).commit()
    }

    /** Default ON per background-survival spec until user turns OFF or taps Exit. */
    var keepCpuWakeLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEEP_CPU_WAKELOCK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_KEEP_CPU_WAKELOCK, value).commit()
        }

    var backgroundSetupPopupDismissed: Boolean
        get() = prefs.getBoolean(KEY_BG_SETUP_DISMISSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BG_SETUP_DISMISSED, value).apply()
        }

    var pendingGitHubOAuthJson: String
        get() {
            val enc = prefs.getString(KEY_PENDING_GITHUB_OAUTH_ENC, "") ?: ""
            if (enc.isEmpty()) return ""
            return runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            savePendingGitHubOAuthCommit(value)
        }

    fun savePendingGitHubOAuthCommit(rawJson: String): Boolean {
        val clean = rawJson.trim()
        return if (clean.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_GITHUB_OAUTH_ENC).commit()
        } else {
            val enc = TokenCipher.encrypt(clean)
            if (enc.isEmpty()) return false
            prefs.edit().putString(KEY_PENDING_GITHUB_OAUTH_ENC, enc).commit()
        }
    }

    fun clearPendingGitHubOAuth() {
        prefs.edit().remove(KEY_PENDING_GITHUB_OAUTH_ENC).commit()
    }

    fun saveGitHubTokenCommit(rawToken: String): Boolean {
        val clean = GitHubTokenResolver.sanitizeToken(rawToken)
        return if (clean.isEmpty()) {
            prefs.edit().remove(KEY_GITHUB_TOKEN_ENC).commit()
        } else {
            val enc = TokenCipher.encrypt(clean)
            if (enc.isEmpty()) return false
            prefs.edit().putString(KEY_GITHUB_TOKEN_ENC, enc).commit()
        }
    }

    var fullAccessWarningAcknowledged: Boolean
        get() = prefs.getBoolean(KEY_FULL_ACCESS_WARNING_ACK, false)
        set(value) = prefs.edit().putBoolean(KEY_FULL_ACCESS_WARNING_ACK, value).apply()

    var terminalFontSizeSp: Float
        get() = prefs.getFloat(KEY_TERMINAL_FONT_SIZE, 13f).coerceIn(8f, 26f)
        set(value) = prefs.edit().putFloat(KEY_TERMINAL_FONT_SIZE, value.coerceIn(8f, 26f)).apply()

    var profileDisplayName: String
        get() = prefs.getString(KEY_PROFILE_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PROFILE_NAME, value.trim()).apply()

    var selectedEffortLevel: EffortLevel
        get() {
            val raw = prefs.getString(KEY_EFFORT_LEVEL, EffortLevel.HIGH.id)?.lowercase().orEmpty()
            return if (raw == "extra") {
                EffortLevel.EXTRA
            } else {
                EffortLevel.entries.firstOrNull { it.id == raw } ?: EffortLevel.HIGH
            }
        }
        set(value) = prefs.edit().putString(KEY_EFFORT_LEVEL, value.id).apply()

    var includePrereleaseUpdates: Boolean
        get() = prefs.getBoolean(KEY_INCLUDE_PRERELEASE_UPDATES, false)
        set(value) = prefs.edit().putBoolean(KEY_INCLUDE_PRERELEASE_UPDATES, value).apply()

    var lastAppUpdateCheckMs: Long
        get() = prefs.getLong(KEY_LAST_APP_UPDATE_CHECK_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_APP_UPDATE_CHECK_MS, value).apply()

    var skippedAgyCliVersion: String
        get() = prefs.getString(KEY_SKIPPED_AGY_CLI_VERSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SKIPPED_AGY_CLI_VERSION, value.trim()).apply()

    var lastAgyUpdateCheckMs: Long
        get() = prefs.getLong(KEY_LAST_AGY_UPDATE_CHECK_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_AGY_UPDATE_CHECK_MS, value).apply()

    fun getSelectedModelId(agentId: AgentId): String =
        prefs.getString("selected_model_${agentId.id}", "default") ?: "default"

    fun setSelectedModelId(agentId: AgentId, modelId: String) {
        prefs.edit().putString("selected_model_${agentId.id}", modelId.trim().ifBlank { "default" }).apply()
    }

    fun getCachedModels(agentId: AgentId): List<String> {
        val raw = prefs.getString("cached_models_${agentId.id}", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setCachedModels(agentId: AgentId, models: List<String>) {
        prefs.edit().putString("cached_models_${agentId.id}", models.distinct().joinToString("\n")).apply()
    }

    fun getDraft(sessionKey: String): String =
        prefs.getString("draft_$sessionKey", "") ?: ""

    fun saveDraft(sessionKey: String, text: String) {
        if (text.isEmpty()) {
            prefs.edit().remove("draft_$sessionKey").apply()
        } else {
            prefs.edit().putString("draft_$sessionKey", text).apply()
        }
    }

    var lastActiveChatId: String?
        get() = prefs.getString("last_active_chat_id", null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) {
                prefs.edit().remove("last_active_chat_id").commit()
            } else {
                prefs.edit().putString("last_active_chat_id", value).commit()
            }
        }

    var lastActiveMode: SessionMode
        get() = SessionMode.fromValue(prefs.getString("last_active_mode", SessionMode.CHAT.value))
        set(value) {
            prefs.edit().putString("last_active_mode", value.value).commit()
        }

    var lastActiveRoute: String
        get() = prefs.getString("last_active_route", AppScreen.MAIN_CHAT.name) ?: AppScreen.MAIN_CHAT.name
        set(value) {
            prefs.edit().putString("last_active_route", value.ifBlank { AppScreen.MAIN_CHAT.name }).commit()
        }

    var lastScrollIndex: Int
        get() = prefs.getInt("last_scroll_index", 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt("last_scroll_index", value.coerceAtLeast(0)).apply()
        }

    var lastScrollOffset: Int
        get() = prefs.getInt("last_scroll_offset", 0)
        set(value) {
            prefs.edit().putInt("last_scroll_offset", value).apply()
        }

    var explicitExitToHome: Boolean
        get() = prefs.getBoolean("explicit_exit_to_home", false)
        set(value) {
            prefs.edit().putBoolean("explicit_exit_to_home", value).commit()
        }

    var threadApkBannersJson: String
        get() = prefs.getString("thread_apk_banners_json", "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove("thread_apk_banners_json").apply()
            } else {
                prefs.edit().putString("thread_apk_banners_json", value).apply()
            }
        }

    var customInstructionsEnabled: Boolean
        get() = prefs.getBoolean("custom_instructions_enabled", false)
        set(value) {
            prefs.edit().putBoolean("custom_instructions_enabled", value).apply()
        }

    var customInstructionsText: String
        get() = prefs.getString("custom_instructions_text", "") ?: ""
        set(value) {
            prefs.edit().putString("custom_instructions_text", value).apply()
        }

    fun activeCustomInstructions(): String =
        if (customInstructionsEnabled) customInstructionsText.trim() else ""

    /**
     * Synchronously commits Custom Instructions to disk so callers can verify
     * real persistence success/failure instead of fire-and-forget apply().
     */
    fun saveCustomInstructionsCommit(enabled: Boolean, text: String): Boolean =
        prefs.edit()
            .putBoolean("custom_instructions_enabled", enabled)
            .putString("custom_instructions_text", text)
            .commit()

    var brainSmartAutoSaveEnabled: Boolean
        get() = prefs.getBoolean("brain_smart_auto_save_enabled", false)
        set(value) {
            prefs.edit().putBoolean("brain_smart_auto_save_enabled", value).apply()
        }

    var skillsMetadataJson: String
        get() = prefs.getString("skills_metadata_json", "") ?: ""
        set(value) {
            if (value.isBlank()) prefs.edit().remove("skills_metadata_json").apply()
            else prefs.edit().putString("skills_metadata_json", value).apply()
        }

    var pluginsMetadataJson: String
        get() = prefs.getString("plugins_metadata_json", "") ?: ""
        set(value) {
            if (value.isBlank()) prefs.edit().remove("plugins_metadata_json").apply()
            else prefs.edit().putString("plugins_metadata_json", value).apply()
        }

    var reaStatusJson: String
        get() = prefs.getString("rea_status_json", "") ?: ""
        set(value) {
            if (value.isBlank()) prefs.edit().remove("rea_status_json").apply()
            else prefs.edit().putString("rea_status_json", value).apply()
        }

    var voiceEngine: com.codegram.android.runtime.VoiceEngineType
        get() = com.codegram.android.runtime.VoiceEngineType.fromId(
            prefs.getString(KEY_VOICE_ENGINE, com.codegram.android.runtime.VoiceEngineType.DEVICE_SPEECH.id)
        )
        set(value) = prefs.edit().putString(KEY_VOICE_ENGINE, value.id).apply()

    var whisperModelsCleanedV1: Boolean
        get() = prefs.getBoolean(KEY_WHISPER_MODELS_CLEANED_V1, false)
        set(value) = prefs.edit().putBoolean(KEY_WHISPER_MODELS_CLEANED_V1, value).apply()

    var geminiTranscribeModel: com.codegram.android.runtime.GeminiTranscribeModel
        get() = com.codegram.android.runtime.GeminiTranscribeModel.fromId(
            prefs.getString(KEY_GEMINI_TRANSCRIBE_MODEL, com.codegram.android.runtime.GeminiTranscribeModel.GEMINI_3_5_LIVE.modelId)
        )
        set(value) = prefs.edit().putString(KEY_GEMINI_TRANSCRIBE_MODEL, value.modelId).apply()

    var voiceLanguageMode: com.codegram.android.runtime.VoiceLanguageMode
        get() = com.codegram.android.runtime.VoiceLanguageMode.fromId(
            prefs.getString(KEY_VOICE_LANGUAGE_MODE, com.codegram.android.runtime.VoiceLanguageMode.AUTO.id)
        )
        set(value) = prefs.edit().putString(KEY_VOICE_LANGUAGE_MODE, value.id).apply()

    var voiceAutoFallback: Boolean
        get() = prefs.getBoolean(KEY_VOICE_AUTO_FALLBACK, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_AUTO_FALLBACK, value).apply()

    var groqApiKey: String
        get() {
            val enc = prefs.getString(KEY_GROQ_API_KEY_ENC, "") ?: ""
            return if (enc.isBlank()) "" else TokenCipher.decrypt(enc).trim()
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_GROQ_API_KEY_ENC).apply()
            else prefs.edit().putString(KEY_GROQ_API_KEY_ENC, TokenCipher.encrypt(clean)).apply()
        }

    var geminiApiKey: String
        get() {
            val enc = prefs.getString(KEY_GEMINI_API_KEY_ENC, "") ?: ""
            return if (enc.isBlank()) "" else TokenCipher.decrypt(enc).trim()
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_GEMINI_API_KEY_ENC).apply()
            else prefs.edit().putString(KEY_GEMINI_API_KEY_ENC, TokenCipher.encrypt(clean)).apply()
        }

    var jarvisLiveModel: com.codegram.android.runtime.JarvisLiveModel
        get() = com.codegram.android.runtime.JarvisLiveModel.fromId(
            prefs.getString(KEY_JARVIS_LIVE_MODEL, com.codegram.android.runtime.JarvisLiveModel.GEMINI_LIVE_1.modelId)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_LIVE_MODEL, value.modelId).apply()

    var jarvisVoicePreset: com.codegram.android.runtime.JarvisVoicePreset
        get() = com.codegram.android.runtime.JarvisVoicePreset.fromName(
            prefs.getString(KEY_JARVIS_VOICE_PRESET, com.codegram.android.runtime.JarvisVoicePreset.CHARON.voiceName)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_VOICE_PRESET, value.voiceName).apply()

    var jarvisThinkingLevel: com.codegram.android.runtime.JarvisThinkingLevel
        get() = com.codegram.android.runtime.JarvisThinkingLevel.fromId(
            prefs.getString(KEY_JARVIS_THINKING_LEVEL, com.codegram.android.runtime.JarvisThinkingLevel.LOW.apiValue)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_THINKING_LEVEL, value.apiValue).apply()

    var jarvisIdleTimeout: com.codegram.android.runtime.JarvisIdleTimeoutOption
        get() = com.codegram.android.runtime.JarvisIdleTimeoutOption.fromId(
            prefs.getString(KEY_JARVIS_IDLE_TIMEOUT, com.codegram.android.runtime.JarvisIdleTimeoutOption.MIN_5.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_IDLE_TIMEOUT, value.id).apply()

    var jarvisPersonaPreset: com.codegram.android.runtime.JarvisPersonaPreset
        get() = com.codegram.android.runtime.JarvisPersonaPreset.fromId(
            prefs.getString(KEY_JARVIS_PERSONA, com.codegram.android.runtime.JarvisPersonaPreset.CLASSIC.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_PERSONA, value.id).apply()

    var jarvisCustomDirective: String
        get() = prefs.getString(KEY_JARVIS_CUSTOM_DIRECTIVE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_JARVIS_CUSTOM_DIRECTIVE, value.trim().take(600)).apply()

    var jarvisDisplayName: String
        get() = (prefs.getString(KEY_JARVIS_DISPLAY_NAME, "Jarvis") ?: "Jarvis").trim().ifBlank { "Jarvis" }.take(24)
        set(value) {
            val clean = value.trim().ifBlank { "Jarvis" }.take(24)
            prefs.edit().putString(KEY_JARVIS_DISPLAY_NAME, clean).apply()
        }

    var jarvisUserName: String
        get() = (prefs.getString(KEY_JARVIS_USER_NAME, "") ?: "").trim().take(40)
        set(value) = prefs.edit().putString(KEY_JARVIS_USER_NAME, value.trim().take(40)).apply()

    var jarvisUserGender: com.codegram.android.runtime.JarvisUserGender
        get() = com.codegram.android.runtime.JarvisUserGender.fromId(
            prefs.getString(KEY_JARVIS_USER_GENDER, com.codegram.android.runtime.JarvisUserGender.UNSPECIFIED.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_USER_GENDER, value.id).apply()

    var jarvisGender: com.codegram.android.runtime.JarvisGender
        get() = com.codegram.android.runtime.JarvisGender.fromId(
            prefs.getString(KEY_JARVIS_GENDER, com.codegram.android.runtime.JarvisGender.MALE.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_GENDER, value.id).apply()

    var jarvisContextPreset: com.codegram.android.runtime.JarvisContextWindowPreset
        get() = com.codegram.android.runtime.JarvisContextWindowPreset.fromId(
            prefs.getString(KEY_JARVIS_CONTEXT_PRESET, com.codegram.android.runtime.JarvisContextWindowPreset.BALANCED.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_CONTEXT_PRESET, value.id).apply()

    var jarvisActiveSessionId: String
        get() = prefs.getString(KEY_JARVIS_ACTIVE_SESSION_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_JARVIS_ACTIVE_SESSION_ID, value.trim()).commit().let { }

    var jarvisVoiceSessionsJson: String
        get() {
            val enc = prefs.getString(KEY_JARVIS_SESSIONS_ENC, "") ?: ""
            return if (enc.isBlank()) "" else runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_JARVIS_SESSIONS_ENC).commit()
            else prefs.edit().putString(KEY_JARVIS_SESSIONS_ENC, TokenCipher.encrypt(clean)).commit()
        }

    var jarvisClayThemeEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_CLAY_THEME, false)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_CLAY_THEME, value).apply()

    var jarvisResponseStyle: com.codegram.android.runtime.JarvisResponseStyle
        get() = com.codegram.android.runtime.JarvisResponseStyle.fromId(
            prefs.getString(KEY_JARVIS_RESPONSE_STYLE, com.codegram.android.runtime.JarvisResponseStyle.CONCISE.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_RESPONSE_STYLE, value.id).apply()

    var jarvisAutoLearn: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_AUTO_LEARN, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_AUTO_LEARN, value).apply()

    var jarvisInjectMemories: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_INJECT_MEMORIES, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_INJECT_MEMORIES, value).apply()

    var jarvisInjectCustomInstructions: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_INJECT_CUSTOM_INSTRUCTIONS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_INJECT_CUSTOM_INSTRUCTIONS, value).apply()

    var jarvisInjectAppContext: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_INJECT_APP_CONTEXT, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_INJECT_APP_CONTEXT, value).apply()

    var jarvisSaveSessionJournal: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_SAVE_JOURNAL, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_SAVE_JOURNAL, value).apply()

    var jarvisPreferSpeaker: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_PREFER_SPEAKER, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_PREFER_SPEAKER, value).apply()

    var jarvisAutoBargeIn: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_AUTO_BARGE_IN, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_AUTO_BARGE_IN, value).apply()

    var jarvisProactiveAlerts: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_PROACTIVE_ALERTS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_PROACTIVE_ALERTS, value).apply()

    var jarvisHinglishRegister: com.codegram.android.runtime.JarvisHinglishRegister
        get() = com.codegram.android.runtime.JarvisHinglishRegister.fromId(
            prefs.getString(KEY_JARVIS_HINGLISH_REGISTER, com.codegram.android.runtime.JarvisHinglishRegister.PROFESSIONAL_AAP.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_HINGLISH_REGISTER, value.id).apply()

    var jarvisTechMixLevel: com.codegram.android.runtime.JarvisTechMixLevel
        get() = com.codegram.android.runtime.JarvisTechMixLevel.fromId(
            prefs.getString(KEY_JARVIS_TECH_MIX, com.codegram.android.runtime.JarvisTechMixLevel.BALANCED.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_TECH_MIX, value.id).apply()

    var jarvisHumanStyleEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_HUMAN_STYLE, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_HUMAN_STYLE, value).apply()

    var jarvisHumanVibe: com.codegram.android.runtime.JarvisHumanVoiceVibe
        get() = com.codegram.android.runtime.JarvisHumanVoiceVibe.fromId(
            prefs.getString(KEY_JARVIS_HUMAN_VIBE, com.codegram.android.runtime.JarvisHumanVoiceVibe.NATURAL_HUMAN.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_HUMAN_VIBE, value.id).apply()

    var jarvisNaturalTurnPauses: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_NATURAL_PAUSES, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_NATURAL_PAUSES, value).apply()

    var jarvisHumanAcknowledgments: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_HUMAN_ACKS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_HUMAN_ACKS, value).apply()

    var jarvisEmotionMirroring: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_EMOTION_MIRROR, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_EMOTION_MIRROR, value).apply()

    var jarvisProactiveFollowUp: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_PROACTIVE_FOLLOWUP, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_PROACTIVE_FOLLOWUP, value).apply()

    var jarvisTurnPauseMs: Int
        get() = prefs.getInt(KEY_JARVIS_TURN_PAUSE_MS, 380).coerceIn(320, 1000)
        set(value) = prefs.edit().putInt(KEY_JARVIS_TURN_PAUSE_MS, value.coerceIn(320, 1000)).apply()

    var jarvisReactionLevel: com.codegram.android.runtime.JarvisReactionLevel
        get() = com.codegram.android.runtime.JarvisReactionLevel.fromId(
            prefs.getString(KEY_JARVIS_REACTION_LEVEL, com.codegram.android.runtime.JarvisReactionLevel.NATURAL.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_REACTION_LEVEL, value.id).apply()

    var jarvisDuplexMode: com.codegram.android.runtime.JarvisDuplexMode
        get() = com.codegram.android.runtime.JarvisDuplexMode.fromId(
            prefs.getString(KEY_JARVIS_DUPLEX_MODE, com.codegram.android.runtime.JarvisDuplexMode.AUTO.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_DUPLEX_MODE, value.id).apply()

    var jarvisBargeInChunks: Int
        get() = prefs.getInt(KEY_JARVIS_BARGE_IN_CHUNKS, 3).coerceIn(1, 4)
        set(value) = prefs.edit().putInt(KEY_JARVIS_BARGE_IN_CHUNKS, value.coerceIn(1, 4)).apply()

    var jarvisOrbStyle: com.codegram.android.runtime.JarvisOrbStyle
        get() = com.codegram.android.runtime.JarvisOrbStyle.fromId(
            prefs.getString(KEY_JARVIS_ORB_STYLE, com.codegram.android.runtime.JarvisOrbStyle.AURORA_CORE.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_ORB_STYLE, value.id).apply()

    var jarvisBubbleFaceStyle: com.codegram.android.runtime.JarvisBubbleFaceStyle
        get() = com.codegram.android.runtime.JarvisBubbleFaceStyle.fromId(
            prefs.getString(KEY_JARVIS_BUBBLE_FACE_STYLE, com.codegram.android.runtime.JarvisBubbleFaceStyle.CYBER_VISOR.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_BUBBLE_FACE_STYLE, value.id).apply()

    var jarvisVisionAutoOffSec: Int
        get() = prefs.getInt(KEY_JARVIS_VISION_AUTO_OFF_SEC, com.codegram.android.runtime.JarvisThermalPolicy.DEFAULT_AUTO_OFF_SEC).coerceIn(0, 600)
        set(value) = prefs.edit().putInt(KEY_JARVIS_VISION_AUTO_OFF_SEC, value.coerceIn(0, 600)).apply()

    var jarvisSphereSize: com.codegram.android.runtime.JarvisSphereSize
        get() = com.codegram.android.runtime.JarvisSphereSize.fromId(
            prefs.getString(KEY_JARVIS_SPHERE_SIZE, com.codegram.android.runtime.JarvisSphereSize.MEDIUM.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_SPHERE_SIZE, value.id).apply()

    var jarvisGlowIntensity: Float
        get() = prefs.getFloat(KEY_JARVIS_GLOW_INTENSITY, 0.85f).coerceIn(0.3f, 1.3f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_GLOW_INTENSITY, value.coerceIn(0.3f, 1.3f)).apply()

    var jarvisBubbleRestitution: Float
        get() = prefs.getFloat(KEY_JARVIS_BUBBLE_RESTITUTION, com.codegram.android.runtime.JarvisLiquidSpherePhysics.DEFAULT_RESTITUTION).coerceIn(0.25f, 0.85f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_BUBBLE_RESTITUTION, value.coerceIn(0.25f, 0.85f)).apply()

    var jarvisBubbleTrailCount: Int
        get() = prefs.getInt(KEY_JARVIS_BUBBLE_TRAIL_COUNT, 4).coerceIn(0, 4)
        set(value) = prefs.edit().putInt(KEY_JARVIS_BUBBLE_TRAIL_COUNT, value.coerceIn(0, 4)).apply()

    var jarvisBubbleIdleDimEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_BUBBLE_IDLE_DIM_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_BUBBLE_IDLE_DIM_ENABLED, value).apply()

    var jarvisBubbleIdleDimDelaySec: Int
        get() = prefs.getInt(KEY_JARVIS_BUBBLE_IDLE_DIM_SEC, 5).coerceIn(3, 12)
        set(value) = prefs.edit().putInt(KEY_JARVIS_BUBBLE_IDLE_DIM_SEC, value.coerceIn(3, 12)).apply()

    var jarvisMiniPillCollapseSec: Int
        get() = prefs.getInt(KEY_JARVIS_MINI_PILL_COLLAPSE_SEC, 4).coerceIn(2, 8)
        set(value) = prefs.edit().putInt(KEY_JARVIS_MINI_PILL_COLLAPSE_SEC, value.coerceIn(2, 8)).apply()

    var jarvisCaptionSize: com.codegram.android.runtime.JarvisCaptionSize
        get() = com.codegram.android.runtime.JarvisCaptionSize.fromId(
            prefs.getString(KEY_JARVIS_CAPTION_SIZE, com.codegram.android.runtime.JarvisCaptionSize.NORMAL.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_CAPTION_SIZE, value.id).apply()

    var jarvisShowTranscripts: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_SHOW_TRANSCRIPTS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_SHOW_TRANSCRIPTS, value).apply()

    var jarvisShowTelemetryChips: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_SHOW_CHIPS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_SHOW_CHIPS, value).apply()

    var jarvisHapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_HAPTICS, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_HAPTICS, value).apply()

    var jarvisAnimIntensity: com.codegram.android.runtime.JarvisAnimIntensity
        get() = com.codegram.android.runtime.JarvisAnimIntensity.fromId(
            prefs.getString(KEY_JARVIS_ANIM_INTENSITY, com.codegram.android.runtime.JarvisAnimIntensity.FULL.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_ANIM_INTENSITY, value.id).apply()

    var jarvisCompactStageLayout: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_COMPACT_STAGE, false)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_COMPACT_STAGE, value).apply()

    var jarvisNoiseShieldMode: com.codegram.android.runtime.JarvisNoiseShieldMode
        get() = com.codegram.android.runtime.JarvisNoiseShieldMode.fromId(
            prefs.getString(KEY_JARVIS_NOISE_SHIELD, com.codegram.android.runtime.JarvisNoiseShieldMode.BALANCED.id)
        )
        set(value) = prefs.edit().putString(KEY_JARVIS_NOISE_SHIELD, value.id).apply()

    var jarvisNoiseSensitivity: Float
        get() = prefs.getFloat(KEY_JARVIS_NOISE_SENSITIVITY, 0.72f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_NOISE_SENSITIVITY, value.coerceIn(0f, 1f)).apply()

    var jarvisNoiseFloorRms: Float
        get() = prefs.getFloat(KEY_JARVIS_NOISE_FLOOR_RMS, 0.012f).coerceIn(0.003f, 0.10f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_NOISE_FLOOR_RMS, value.coerceIn(0.003f, 0.10f)).apply()

    var jarvisEchoCooldownMs: Int
        get() = prefs.getInt(KEY_JARVIS_ECHO_COOLDOWN_MS, 280).coerceIn(120, 800)
        set(value) = prefs.edit().putInt(KEY_JARVIS_ECHO_COOLDOWN_MS, value.coerceIn(120, 800)).apply()

    var jarvisBargeInThreshold: Float
        get() = prefs.getFloat(KEY_JARVIS_BARGE_IN_THRESHOLD, com.codegram.android.runtime.JarvisBargeInController.DEFAULT_SPEECH_THRESHOLD_RMS).coerceIn(0.18f, 0.55f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_BARGE_IN_THRESHOLD, value.coerceIn(0.18f, 0.55f)).apply()

    var jarvisOwnerVoiceLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_OWNER_LOCK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_OWNER_LOCK_ENABLED, value).apply()

    var jarvisOwnerVoiceThreshold: Float
        get() = prefs.getFloat(KEY_JARVIS_OWNER_LOCK_THRESHOLD, com.codegram.android.runtime.JarvisOwnerVoiceprint.DEFAULT_MATCH_THRESHOLD).coerceIn(0.55f, 0.95f)
        set(value) = prefs.edit().putFloat(KEY_JARVIS_OWNER_LOCK_THRESHOLD, value.coerceIn(0.55f, 0.95f)).apply()

    var jarvisOwnerVoiceprintJson: String
        get() {
            val enc = prefs.getString(KEY_JARVIS_OWNER_VOICEPRINT_ENC, "") ?: ""
            return if (enc.isBlank()) "" else runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_JARVIS_OWNER_VOICEPRINT_ENC).commit()
            else prefs.edit().putString(KEY_JARVIS_OWNER_VOICEPRINT_ENC, TokenCipher.encrypt(clean)).commit()
        }

    var jarvisStartupBriefingEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_STARTUP_BRIEFING, false)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_STARTUP_BRIEFING, value).apply()

    var jarvisLowQuotaAutopilotEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_LOW_QUOTA_AUTOPILOT, true)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_LOW_QUOTA_AUTOPILOT, value).apply()

    var jarvisLowQuotaThresholdPct: Int
        get() = prefs.getInt(KEY_JARVIS_LOW_QUOTA_THRESHOLD, com.codegram.android.runtime.JarvisQuotaAutopilot.LOW_QUOTA_THRESHOLD_PCT).coerceIn(5, 40)
        set(value) = prefs.edit().putInt(KEY_JARVIS_LOW_QUOTA_THRESHOLD, value.coerceIn(5, 40)).apply()

    var jarvisOverlayPromptedOnce: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_OVERLAY_PROMPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_JARVIS_OVERLAY_PROMPTED, value).apply()

    var jarvisEnabledTools: Set<String>
        get() {
            val all = com.codegram.android.runtime.JarvisLiveProtocol.ALL_TOOL_NAMES
            val disabledRaw = prefs.getString(KEY_JARVIS_DISABLED_TOOLS, null) ?: return all
            if (disabledRaw.isBlank()) return all
            val disabled = disabledRaw.split(",")
                .map { it.trim() }
                .filter { it in all }
                .toSet()
            return all - disabled
        }
        set(value) {
            val all = com.codegram.android.runtime.JarvisLiveProtocol.ALL_TOOL_NAMES
            val disabled = (all - value).joinToString(",")
            prefs.edit().putString(KEY_JARVIS_DISABLED_TOOLS, disabled).apply()
        }

    var jarvisLongTermMemoryJson: String
        get() {
            val enc = prefs.getString(KEY_JARVIS_MEMORY_ENC, "") ?: ""
            return if (enc.isBlank()) "" else runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_JARVIS_MEMORY_ENC).apply()
            else prefs.edit().putString(KEY_JARVIS_MEMORY_ENC, TokenCipher.encrypt(clean)).apply()
        }

    var jarvisSessionJournalJson: String
        get() {
            val enc = prefs.getString(KEY_JARVIS_JOURNAL_ENC, "") ?: ""
            return if (enc.isBlank()) "" else runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_JARVIS_JOURNAL_ENC).apply()
            else prefs.edit().putString(KEY_JARVIS_JOURNAL_ENC, TokenCipher.encrypt(clean)).apply()
        }

    /** Persisted Phase 2 Director plan/task state (survives app restart via synchronous commit). */
    var jarvisDirectorPlanJson: String
        get() {
            val enc = prefs.getString(KEY_JARVIS_DIRECTOR_PLAN_ENC, "") ?: ""
            return if (enc.isBlank()) "" else runCatching { TokenCipher.decrypt(enc) }.getOrDefault("")
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(KEY_JARVIS_DIRECTOR_PLAN_ENC).commit()
            else prefs.edit().putString(KEY_JARVIS_DIRECTOR_PLAN_ENC, TokenCipher.encrypt(clean)).commit()
        }

    fun setApiKey(agentId: AgentId, key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove("api_key_enc_${agentId.id}").remove("api_key_${agentId.id}").apply()
        } else {
            prefs.edit()
                .putString("api_key_enc_${agentId.id}", TokenCipher.encrypt(clean))
                .remove("api_key_${agentId.id}")
                .apply()
        }
    }

    fun getApiKey(agentId: AgentId): String {
        val enc = prefs.getString("api_key_enc_${agentId.id}", "") ?: ""
        if (enc.isNotBlank()) return TokenCipher.decrypt(enc)
        return prefs.getString("api_key_${agentId.id}", "") ?: ""
    }

    fun clearApiKey(agentId: AgentId) {
        prefs.edit()
            .remove("api_key_enc_${agentId.id}")
            .remove("api_key_${agentId.id}")
            .remove("api_key_env_${agentId.id}")
            .apply()
    }

    fun setApiKeyEnvName(agentId: AgentId, envVarName: String) {
        prefs.edit().putString("api_key_env_${agentId.id}", envVarName.trim()).apply()
    }

    fun getApiKeyEnvName(agentId: AgentId): String =
        prefs.getString("api_key_env_${agentId.id}", "") ?: ""

    fun clearGitHubAuthOnly() {
        prefs.edit()
            .remove(KEY_GITHUB_TOKEN_ENC)
            .remove(KEY_GITHUB_PROFILE_ENC)
            .remove(KEY_PROFILE_NAME)
            .apply()
    }

    /** Clears ONLY auth tokens & credentials; preserves chats, projects, and preferences. */
    fun clearAllAuthTokensOnly() {
        val editor = prefs.edit()
            .remove(KEY_GITHUB_TOKEN_ENC)
            .remove(KEY_GITHUB_PROFILE_ENC)
            .remove(KEY_PROFILE_NAME)
            .remove(KEY_AGY_QUOTA_CACHE)
            .remove(KEY_AGY_QUOTA_CACHE_BY_ACCOUNT)
        AgentId.entries.forEach { agent ->
            editor.remove("api_key_enc_${agent.id}")
                .remove("api_key_${agent.id}")
                .remove("api_key_env_${agent.id}")
        }
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "codegram_settings"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_LOGO_STYLE = "logo_style"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        private const val KEY_SHOW_SECTION_TABS = "show_section_tabs"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_BASE_RUNTIME_READY = "base_runtime_ready"
        private const val KEY_ACTIVE_AGENT = "active_agent"
        private const val KEY_APPROVAL_POLICY = "approval_policy"
        private const val KEY_FULL_ACCESS_WARNING_ACK = "full_access_warning_ack"
        private const val KEY_WORKSPACE_PATH = "workspace_path"
        private const val KEY_GITHUB_REPO = "github_repo"
        private const val KEY_ACTIVE_BRANCH = "active_branch"
        private const val KEY_GITHUB_OAUTH_CLIENT_ID = "github_oauth_client_id"
        private const val KEY_GITHUB_TOKEN_ENC = "github_token_enc"
        private const val KEY_GITHUB_PROFILE_ENC = "github_profile_enc"
        private const val KEY_KEEP_SCREEN_AWAKE = "keep_screen_awake"
        private const val KEY_SAVED_PLAN_CARDS_JSON = "saved_plan_cards_by_chat_json"
        private const val KEY_ACTIVE_TURN_JOURNAL_JSON = "active_turn_journal_json"
        private const val KEY_SAVED_SUBAGENTS_JSON = "saved_subagents_by_chat_json"
        private const val KEY_PENDING_CLI_AUTH_ENC = "pending_cli_auth_enc"
        private const val KEY_KEEP_CPU_WAKELOCK = "keep_cpu_wakelock_enabled"
        private const val KEY_BG_SETUP_DISMISSED = "background_setup_popup_dismissed"
        private const val KEY_PENDING_GITHUB_OAUTH_ENC = "pending_github_oauth_enc"
        private const val KEY_TERMINAL_FONT_SIZE = "terminal_font_size_sp"
        private const val KEY_PROFILE_NAME = "profile_display_name"
        private const val KEY_EFFORT_LEVEL = "effort_level"
        private const val KEY_AGY_QUOTA_CACHE = "agy_quota_cache_json"
        private const val KEY_AGY_QUOTA_CACHE_BY_ACCOUNT = "agy_quota_cache_by_account_json"
        private const val KEY_INCLUDE_PRERELEASE_UPDATES = "include_prerelease_updates"
        private const val KEY_LAST_APP_UPDATE_CHECK_MS = "last_app_update_check_ms"
        private const val KEY_SKIPPED_AGY_CLI_VERSION = "skipped_agy_cli_version"
        private const val KEY_LAST_AGY_UPDATE_CHECK_MS = "last_agy_update_check_ms"
        private const val KEY_VOICE_ENGINE = "voice_engine"
        private const val KEY_WHISPER_MODELS_CLEANED_V1 = "whisper_models_cleaned_v1"
        private const val KEY_GEMINI_TRANSCRIBE_MODEL = "gemini_transcribe_model"
        private const val KEY_VOICE_LANGUAGE_MODE = "voice_language_mode"
        private const val KEY_VOICE_AUTO_FALLBACK = "voice_auto_fallback"
        private const val KEY_GROQ_API_KEY_ENC = "groq_api_key_enc"
        private const val KEY_GEMINI_API_KEY_ENC = "gemini_api_key_enc"
        private const val KEY_JARVIS_LIVE_MODEL = "jarvis_live_model"
        private const val KEY_JARVIS_VOICE_PRESET = "jarvis_voice_preset"
        private const val KEY_JARVIS_THINKING_LEVEL = "jarvis_thinking_level"
        private const val KEY_JARVIS_IDLE_TIMEOUT = "jarvis_idle_timeout"
        private const val KEY_JARVIS_PERSONA = "jarvis_persona_preset"
        private const val KEY_JARVIS_CUSTOM_DIRECTIVE = "jarvis_custom_directive"
        private const val KEY_JARVIS_DISPLAY_NAME = "jarvis_display_name"
        private const val KEY_JARVIS_USER_NAME = "jarvis_user_name"
        private const val KEY_JARVIS_USER_GENDER = "jarvis_user_gender"
        private const val KEY_JARVIS_GENDER = "jarvis_gender"
        private const val KEY_JARVIS_CONTEXT_PRESET = "jarvis_context_preset"
        private const val KEY_JARVIS_ACTIVE_SESSION_ID = "jarvis_active_session_id"
        private const val KEY_JARVIS_SESSIONS_ENC = "jarvis_voice_sessions_enc"
        private const val KEY_JARVIS_CLAY_THEME = "jarvis_clay_theme_enabled"
        private const val KEY_JARVIS_RESPONSE_STYLE = "jarvis_response_style"
        private const val KEY_JARVIS_AUTO_LEARN = "jarvis_auto_learn"
        private const val KEY_JARVIS_INJECT_MEMORIES = "jarvis_inject_memories"
        private const val KEY_JARVIS_INJECT_CUSTOM_INSTRUCTIONS = "jarvis_inject_custom_instructions"
        private const val KEY_JARVIS_INJECT_APP_CONTEXT = "jarvis_inject_app_context"
        private const val KEY_JARVIS_SAVE_JOURNAL = "jarvis_save_session_journal"
        private const val KEY_JARVIS_PREFER_SPEAKER = "jarvis_prefer_speaker"
        private const val KEY_JARVIS_AUTO_BARGE_IN = "jarvis_auto_barge_in"
        private const val KEY_JARVIS_PROACTIVE_ALERTS = "jarvis_proactive_alerts"
        private const val KEY_JARVIS_OVERLAY_PROMPTED = "jarvis_overlay_prompted_once"
        private const val KEY_JARVIS_DISABLED_TOOLS = "jarvis_disabled_tools_csv"
        private const val KEY_JARVIS_ENABLED_TOOLS = "jarvis_enabled_tools_csv"
        private const val KEY_JARVIS_HINGLISH_REGISTER = "jarvis_hinglish_register"
        private const val KEY_JARVIS_TECH_MIX = "jarvis_tech_mix"
        private const val KEY_JARVIS_HUMAN_STYLE = "jarvis_human_style"
        private const val KEY_JARVIS_HUMAN_VIBE = "jarvis_human_vibe"
        private const val KEY_JARVIS_NATURAL_PAUSES = "jarvis_natural_turn_pauses"
        private const val KEY_JARVIS_HUMAN_ACKS = "jarvis_human_acks"
        private const val KEY_JARVIS_EMOTION_MIRROR = "jarvis_emotion_mirroring"
        private const val KEY_JARVIS_PROACTIVE_FOLLOWUP = "jarvis_proactive_followup"
        private const val KEY_JARVIS_TURN_PAUSE_MS = "jarvis_turn_pause_ms"
        private const val KEY_JARVIS_REACTION_LEVEL = "jarvis_reaction_level"
        private const val KEY_JARVIS_DUPLEX_MODE = "jarvis_duplex_mode"
        private const val KEY_JARVIS_BARGE_IN_CHUNKS = "jarvis_barge_in_chunks"
        private const val KEY_JARVIS_ORB_STYLE = "jarvis_orb_style"
        private const val KEY_JARVIS_BUBBLE_FACE_STYLE = "jarvis_bubble_face_style"
        private const val KEY_JARVIS_VISION_AUTO_OFF_SEC = "jarvis_vision_auto_off_sec"
        private const val KEY_JARVIS_SPHERE_SIZE = "jarvis_sphere_size"
        private const val KEY_JARVIS_GLOW_INTENSITY = "jarvis_glow_intensity"
        private const val KEY_JARVIS_BUBBLE_RESTITUTION = "jarvis_bubble_restitution"
        private const val KEY_JARVIS_BUBBLE_TRAIL_COUNT = "jarvis_bubble_trail_count"
        private const val KEY_JARVIS_BUBBLE_IDLE_DIM_ENABLED = "jarvis_bubble_idle_dim_enabled"
        private const val KEY_JARVIS_BUBBLE_IDLE_DIM_SEC = "jarvis_bubble_idle_dim_sec"
        private const val KEY_JARVIS_MINI_PILL_COLLAPSE_SEC = "jarvis_mini_pill_collapse_sec"
        private const val KEY_JARVIS_CAPTION_SIZE = "jarvis_caption_size"
        private const val KEY_JARVIS_SHOW_TRANSCRIPTS = "jarvis_show_transcripts"
        private const val KEY_JARVIS_SHOW_CHIPS = "jarvis_show_telemetry_chips"
        private const val KEY_JARVIS_HAPTICS = "jarvis_haptics_enabled"
        private const val KEY_JARVIS_ANIM_INTENSITY = "jarvis_anim_intensity"
        private const val KEY_JARVIS_COMPACT_STAGE = "jarvis_compact_stage"
        private const val KEY_JARVIS_NOISE_SHIELD = "jarvis_noise_shield_mode"
        private const val KEY_JARVIS_NOISE_SENSITIVITY = "jarvis_noise_sensitivity"
        private const val KEY_JARVIS_AUDIO_LATENCY_V2 = "jarvis_audio_latency_v2_migrated"
        private const val KEY_JARVIS_CHATGPT_VOICE_V3 = "jarvis_chatgpt_voice_v3_migrated"
        private const val KEY_JARVIS_NOISE_FLOOR_RMS = "jarvis_noise_floor_rms"
        private const val KEY_JARVIS_ECHO_COOLDOWN_MS = "jarvis_echo_cooldown_ms"
        private const val KEY_JARVIS_BARGE_IN_THRESHOLD = "jarvis_barge_in_threshold"
        private const val KEY_JARVIS_OWNER_LOCK_ENABLED = "jarvis_owner_voice_lock_enabled"
        private const val KEY_JARVIS_OWNER_LOCK_THRESHOLD = "jarvis_owner_voice_threshold"
        private const val KEY_JARVIS_OWNER_VOICEPRINT_ENC = "jarvis_owner_voiceprint_enc"
        private const val KEY_JARVIS_STARTUP_BRIEFING = "jarvis_startup_briefing"
        private const val KEY_JARVIS_LOW_QUOTA_AUTOPILOT = "jarvis_low_quota_autopilot"
        private const val KEY_JARVIS_LOW_QUOTA_THRESHOLD = "jarvis_low_quota_threshold_pct"
        private const val KEY_JARVIS_MEMORY_ENC = "jarvis_long_term_memory_enc"
        private const val KEY_JARVIS_JOURNAL_ENC = "jarvis_session_journal_enc"
        private const val KEY_JARVIS_DIRECTOR_PLAN_ENC = "jarvis_director_plan_enc"
    }
}
