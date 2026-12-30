package com.codegram.android.runtime

import java.util.Locale

sealed interface JarvisFastPathAction {
    data object ListAccounts : JarvisFastPathAction
    data object CompareAccountsQuota : JarvisFastPathAction
    data object CheckQuota : JarvisFastPathAction
    data class SwitchAccount(val query: String) : JarvisFastPathAction
    data class OpenScreen(val screen: String) : JarvisFastPathAction
    data object BuildStatus : JarvisFastPathAction
    data object GitSummary : JarvisFastPathAction
    data object SystemStats : JarvisFastPathAction
    data object StopActiveTurn : JarvisFastPathAction
    data object MasterPromptSheet : JarvisFastPathAction
}

/**
 * Deterministic 0ms local voice router across English, Hinglish, and Devanagari Hindi.
 * Ensures core CodeGram actions execute instantaneously without waiting on model tool-call hesitation.
 */
object JarvisFastPathRouter {
    private fun normalize(raw: String): String = raw.lowercase(Locale.US)
        .replace(Regex("""[^\p{L}\p{N}\p{M}\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    fun route(rawUtterance: String): JarvisFastPathAction? {
        if (JarvisMasterPromptIntake.isMasterPromptRequest(rawUtterance)) {
            return JarvisFastPathAction.MasterPromptSheet
        }
        val norm = normalize(rawUtterance)
        if (norm.length < 4) return null

        // Stop active task / build
        if (Regex("""\b(stop active turn|stop the build|stop task|cancel build|task stop|build roko|kaam roko|task roko)\b""").containsMatchIn(norm) ||
            norm.contains("बिल्ड रोको") || norm.contains("टास्क रोको") || norm.contains("काम रोको")
        ) {
            return JarvisFastPathAction.StopActiveTurn
        }

        // Compare quota across saved accounts
        if (norm.contains("compare") && norm.contains("quota") ||
            norm.contains("sabse zyada quota") || norm.contains("best account") ||
            norm.contains("kis account") && norm.contains("quota") ||
            norm.contains("सबसे ज्यादा कोटा")
        ) {
            return JarvisFastPathAction.CompareAccountsQuota
        }

        // Count / list saved accounts
        if (Regex("""\b(kitne account|how many account|list account|saved account|accounts dikhao|account list|kaunse account)\b""").containsMatchIn(norm) ||
            norm.contains("कितने अकाउंट") || norm.contains("अकाउंट दिखाओ") || norm.contains("सेव्ड अकाउंट")
        ) {
            return JarvisFastPathAction.ListAccounts
        }

        // Switch account (always routed through voice-only confirmation gate, never silent!)
        if (Regex("""\b(doosra account|dusra account|second account|next account|backup account|switch account|account switch)\b""").containsMatchIn(norm) ||
            norm.contains("दूसरा अकाउंट") || norm.contains("अकाउंट स्विच")
        ) {
            val query = when {
                norm.contains("second") || norm.contains("doosra") || norm.contains("dusra") || norm.contains("दूसरा") -> "next"
                norm.contains("backup") -> "next"
                else -> "next"
            }
            return JarvisFastPathAction.SwitchAccount(query)
        }
        Regex("""\bswitch to ([a-z0-9._@-]+)\s+account\b""").find(norm)?.let { m ->
            return JarvisFastPathAction.SwitchAccount(m.groupValues[1])
        }

        // Quota status
        if (Regex("""\b(quota batao|quota status|check quota|kitna quota|remaining quota|limit check|usage status|daily limit|weekly limit)\b""").containsMatchIn(norm) ||
            norm.contains("कोटा बताओ") || norm.contains("कितना कोटा") || norm.contains("कोटा स्टेटस")
        ) {
            return JarvisFastPathAction.CheckQuota
        }

        // Screen navigation
        val wantsOpen = norm.contains("open ") || norm.contains("khol") || norm.contains("dikhao") ||
            norm.contains("go to ") || norm.contains("खोल") || norm.contains("दिखाओ")
        if (wantsOpen) {
            val target = when {
                norm.contains("terminal") || norm.contains("टर्मिनल") -> "terminal"
                norm.contains("files") || norm.contains("file ") || norm.contains("फाइल") -> "files"
                norm.contains("git") || norm.contains("गिट") -> "git"
                norm.contains("preview") || norm.contains("browser") || norm.contains("ब्राउज़र") -> "preview"
                norm.contains("usage") || norm.contains("quota") || norm.contains("कोटा") -> "usage"
                norm.contains("account") || norm.contains("अकाउंट") -> "accounts"
                norm.contains("settings") || norm.contains("सेटिंग") -> "settings"
                norm.contains("chat") || norm.contains("चैट") -> "chat"
                else -> null
            }
            if (target != null) return JarvisFastPathAction.OpenScreen(target)
        }

        // Git changes summary
        if (Regex("""\b(maine abhi kya badla|what did i change|git status|git diff|kya badla|changes batao)\b""").containsMatchIn(norm) ||
            norm.contains("क्या बदला") || norm.contains("गिट स्टेटस")
        ) {
            return JarvisFastPathAction.GitSummary
        }

        // Build / CI status
        if (Regex("""\b(build status|ci status|build kahan|ci kahan|latest build|build check)\b""").containsMatchIn(norm) ||
            norm.contains("बिल्ड स्टेटस") || norm.contains("सीआई स्टेटस")
        ) {
            return JarvisFastPathAction.BuildStatus
        }

        // Device system stats
        if (Regex("""\b(battery kitni|battery status|ram status|free ram|storage kitna|free storage|system stats|phone stats|thermal status|temperature)\b""").containsMatchIn(norm) ||
            norm.contains("बैटरी कितनी") || norm.contains("रैम स्टेटस") || norm.contains("स्टोरेज कितना")
        ) {
            return JarvisFastPathAction.SystemStats
        }

        return null
    }
}

object JarvisQuotaAutopilot {
    const val LOW_QUOTA_THRESHOLD_PCT = 15

    fun shouldOfferBackupSwitch(
        weeklyRemainingPct: Int?,
        fiveHourRemainingPct: Int?,
        inactiveHealthyAccountCount: Int,
        isTurnRunning: Boolean,
        alreadyOfferedThisSession: Boolean
    ): Boolean {
        if (alreadyOfferedThisSession || isTurnRunning || inactiveHealthyAccountCount <= 0) return false
        val weeklyLow = weeklyRemainingPct != null && weeklyRemainingPct <= LOW_QUOTA_THRESHOLD_PCT
        val fiveHourLow = fiveHourRemainingPct != null && fiveHourRemainingPct <= LOW_QUOTA_THRESHOLD_PCT
        return weeklyLow || fiveHourLow
    }

    fun buildStartupBriefing(
        repo: String,
        branch: String,
        savedAccountsCount: Int,
        activeAccount: String,
        quotaSummary: String,
        ciStatus: String
    ): String {
        val repoPart = if (repo.isBlank() || repo == "None") "No repo linked" else "$repo ($branch)"
        val acctPart = "$savedAccountsCount account(s) saved, active: ${activeAccount.ifBlank { "none" }}"
        val quotaPart = if (quotaSummary.isBlank() || quotaSummary == "Not cached yet") "quota not cached yet" else "quota: $quotaSummary"
        val ciPart = ciStatus.ifBlank { "Idle" }
        return "$repoPart · $acctPart · $quotaPart · CI: $ciPart."
    }
}

/**
 * Pure JVM helpers for on-demand device telemetry (zero estimation — blocked values stay "unavailable").
 */
object JarvisSystemStatsParser {
    fun parseMemInfoSwapMb(memInfoContent: String): Pair<Long, Long>? {
        if (memInfoContent.isBlank()) return null
        var swapTotalKb: Long? = null
        var swapFreeKb: Long? = null
        for (line in memInfoContent.lineSequence()) {
            when {
                line.startsWith("SwapTotal:") ->
                    swapTotalKb = Regex("""(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull()
                line.startsWith("SwapFree:") ->
                    swapFreeKb = Regex("""(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull()
            }
        }
        val total = swapTotalKb ?: return null
        val free = swapFreeKb ?: return null
        return (total / 1024L) to (free / 1024L)
    }

    fun formatThermalStatus(code: Int): String = when (code) {
        0 -> "Normal"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Unavailable"
    }

    fun formatBytesGb(bytes: Long): String {
        if (bytes < 0L) return "unavailable"
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f GB", gb)
    }

    const val CPU_LOAD_BLOCKED_LABEL = "unavailable"
}
