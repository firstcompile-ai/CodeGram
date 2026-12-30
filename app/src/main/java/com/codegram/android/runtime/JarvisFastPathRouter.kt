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

        // Device info & system stats (English, Hinglish & Devanagari) — skip coding/edit requests
        val isCodingRequest = Regex("""\b(fix|edit|build|code|create|add|refactor|screen|ui|bug|error|commit|push|file|class|kotlin|compose|app banao|banao)\b""").containsMatchIn(norm)
        if (!isCodingRequest && JarvisDirectToolRouter.matchesSystemStatsIntent(norm)) {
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
 * Routes system-stats / device-info tool calls and accidental delegation prompts
 * straight to the native Android provider — NEVER to `agy`, PRoot shell, or subagents.
 */
object JarvisDirectToolRouter {
    private val SYSTEM_STATS_ALIASES = setOf(
        JarvisLiveProtocol.TOOL_GET_SYSTEM_STATS,
        "get_device_info",
        "device_info",
        "get_phone_info",
        "phone_info",
        "get_battery_status",
        "battery_status",
        "get_ram_info",
        "get_memory_info",
        "get_storage_info",
        "system_stats"
    )

    private val CODING_WORDS = Regex(
        """\b(fix|edit|build|code|create|add|write|update|refactor|screen|ui|bug|error|crash|commit|push|pull|branch|file|class|function|kotlin|compose|layout|xml|gradle|test|apk|install|uninstall)\b"""
    )

    private val STATS_WORDS = Regex(
        """\b(battery|charging|plugged|voltage|ram|memory|storage|space|swap|zram|thermal|temperature|temp|device info|phone info|device details|phone details|device specs|phone specs|system stats|phone stats|device ki jankari|phone ki jankari|android version|sdk|processor|hardware|model|cpu|loadavg)\b"""
    )

    fun isSystemStatsTool(toolName: String): Boolean =
        toolName.trim().lowercase(Locale.US) in SYSTEM_STATS_ALIASES

    fun matchesSystemStatsIntent(normalizedText: String): Boolean {
        val norm = normalizedText.lowercase(Locale.US)
        if (STATS_WORDS.containsMatchIn(norm)) return true
        return norm.contains("बैटरी") || norm.contains("रैम") || norm.contains("स्टोरेज") ||
            norm.contains("मेमोरी") || norm.contains("डिवाइस") || norm.contains("फोन की जानकारी") ||
            norm.contains("फ़ोन की जानकारी") || norm.contains("तापमान")
    }

    fun isPureSystemStatsQuery(rawPrompt: String): Boolean {
        val norm = rawPrompt.lowercase(Locale.US)
            .replace(Regex("""[^\p{L}\p{N}\p{M}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (norm.length < 3) return false
        if (CODING_WORDS.containsMatchIn(norm)) return false
        return matchesSystemStatsIntent(norm)
    }

    /**
     * Resolves a Gemini tool call directly against native stats when applicable,
     * guaranteeing battery/RAM/storage/device-info calls NEVER delegate to `agy`.
     */
    suspend fun executeSystemStatsOrDelegate(
        toolName: String,
        args: Map<String, String>,
        nativeStatsProvider: suspend () -> Map<String, Any?>,
        delegateToAgy: suspend (String) -> Map<String, Any?>
    ): Map<String, Any?> {
        if (isSystemStatsTool(toolName)) {
            return nativeStatsProvider()
        }
        val prompt = args["prompt"].orEmpty().trim()
        if (toolName == JarvisLiveProtocol.TOOL_SEND_TO_AGY && isPureSystemStatsQuery(prompt)) {
            return nativeStatsProvider()
        }
        return delegateToAgy(prompt)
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

    fun parseLoadAvg(loadAvgContent: String): String? {
        val clean = loadAvgContent.trim()
        if (clean.isEmpty()) return null
        val parts = clean.split(Regex("""\s+"""))
        if (parts.size < 3) return null
        val valid = parts.take(3).all { it.toDoubleOrNull() != null }
        return if (valid) "${parts[0]}, ${parts[1]}, ${parts[2]}" else null
    }

    fun formatPluggedType(pluggedCode: Int): String = when (pluggedCode) {
        1 -> "AC"
        2 -> "USB"
        4 -> "Wireless"
        8 -> "Dock"
        0 -> "Battery"
        else -> "unavailable"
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

    fun bytesToGbRounded(bytes: Long?): Double? {
        if (bytes == null || bytes < 0L) return null
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return Math.round(gb * 10.0) / 10.0
    }

    /**
     * Pure JVM builder guaranteeing `ok: true` and preserving all valid fields
     * even when restricted fields (thermal, `/proc/meminfo`, `/proc/loadavg`) return null.
     */
    fun buildResponseMap(
        batteryPercent: Int?,
        isCharging: Boolean?,
        pluggedType: String?,
        batteryTempC: Double?,
        voltageMv: Int?,
        ramTotalMb: Long?,
        ramAvailableMb: Long?,
        isLowMemory: Boolean?,
        swapMb: Pair<Long, Long>?,
        storageTotalBytes: Long?,
        storageFreeBytes: Long?,
        manufacturer: String?,
        model: String?,
        androidVersion: String?,
        sdkInt: Int?,
        supportedAbis: List<String>?,
        thermalStatus: String?,
        loadAvg: String?
    ): Map<String, Any?> {
        val ramUsedMb = if (ramTotalMb != null && ramAvailableMb != null) {
            (ramTotalMb - ramAvailableMb).coerceAtLeast(0L)
        } else null
        val ramUsedPct = if (ramTotalMb != null && ramTotalMb > 0L && ramUsedMb != null) {
            ((ramUsedMb * 100L) / ramTotalMb).toInt().coerceIn(0, 100)
        } else null
        val storageUsedBytes = if (storageTotalBytes != null && storageFreeBytes != null) {
            (storageTotalBytes - storageFreeBytes).coerceAtLeast(0L)
        } else null

        val storageTotalGb = bytesToGbRounded(storageTotalBytes)
        val storageFreeGb = bytesToGbRounded(storageFreeBytes)
        val storageUsedGb = bytesToGbRounded(storageUsedBytes)
        val abisClean = supportedAbis?.filter { it.isNotBlank() }.orEmpty()

        return linkedMapOf(
            "ok" to true,
            "source" to "direct_android_native",
            "batteryPercent" to (batteryPercent ?: "unavailable"),
            "battery" to (batteryPercent?.let { "$it%" } ?: "unavailable"),
            "isCharging" to (isCharging ?: "unavailable"),
            "charging" to (isCharging ?: "unavailable"),
            "pluggedType" to (pluggedType ?: "unavailable"),
            "batteryTempC" to (batteryTempC ?: "unavailable"),
            "battery_temp" to (batteryTempC?.let { String.format(Locale.US, "%.1f C", it) } ?: "unavailable"),
            "voltageMv" to (voltageMv ?: "unavailable"),
            "ramTotalMb" to (ramTotalMb ?: "unavailable"),
            "ramAvailableMb" to (ramAvailableMb ?: "unavailable"),
            "ramUsedMb" to (ramUsedMb ?: "unavailable"),
            "ramUsedPercent" to (ramUsedPct ?: "unavailable"),
            "isLowMemory" to (isLowMemory ?: "unavailable"),
            "ram_available" to (ramAvailableMb?.let { "$it MB" } ?: "unavailable"),
            "ram_total" to (ramTotalMb?.let { "$it MB" } ?: "unavailable"),
            "swap_zram" to (swapMb?.let { (total, free) -> "$free MB free / $total MB total" } ?: "unavailable"),
            "swapTotalMb" to (swapMb?.first ?: "unavailable"),
            "swapFreeMb" to (swapMb?.second ?: "unavailable"),
            "storageTotalGb" to (storageTotalGb ?: "unavailable"),
            "storageFreeGb" to (storageFreeGb ?: "unavailable"),
            "storageUsedGb" to (storageUsedGb ?: "unavailable"),
            "storage_free" to (storageFreeBytes?.let { formatBytesGb(it) } ?: "unavailable"),
            "storage_total" to (storageTotalBytes?.let { formatBytesGb(it) } ?: "unavailable"),
            "manufacturer" to (manufacturer?.takeIf { it.isNotBlank() } ?: "unavailable"),
            "model" to (model?.takeIf { it.isNotBlank() } ?: "unavailable"),
            "androidVersion" to (androidVersion?.takeIf { it.isNotBlank() } ?: "unavailable"),
            "sdkInt" to (sdkInt ?: "unavailable"),
            "supportedAbis" to (if (abisClean.isNotEmpty()) abisClean.joinToString(", ") else "unavailable"),
            "thermalStatus" to (thermalStatus?.takeIf { it.isNotBlank() } ?: "unavailable"),
            "thermal_status" to (thermalStatus?.takeIf { it.isNotBlank() } ?: "unavailable"),
            "loadAvg" to (loadAvg ?: "unavailable"),
            "cpu_load" to (loadAvg ?: CPU_LOAD_BLOCKED_LABEL)
        )
    }

    const val CPU_LOAD_BLOCKED_LABEL = "unavailable"
}
