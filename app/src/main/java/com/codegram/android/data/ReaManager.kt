package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class ReaToolGroup(
    val id: String,
    val title: String,
    val summary: String,
    val promptCommands: String
) {
    APK_CORE(
        id = "apk_core",
        title = "Java / Kotlin APK Core",
        summary = "jadx, apktool, ARM64 aapt2, dexdump",
        promptCommands = "jadx, apktool, ARM64 aapt2, dexdump"
    ),
    CROSS_PLATFORM(
        id = "cross_platform",
        title = "React Native / Flutter",
        summary = "codegram-rea-rn-inspect, codegram-rea-flutter-inspect, codegram-rea-strings-scan",
        promptCommands = "codegram-rea-rn-inspect, codegram-rea-flutter-inspect, codegram-rea-strings-scan"
    ),
    NATIVE_BIN(
        id = "native_bin",
        title = "Native .so Binaries",
        summary = "binutils: readelf, objdump, nm, strings",
        promptCommands = "readelf, objdump, nm, strings"
    );

    companion object {
        fun fromId(id: String): ReaToolGroup? = entries.firstOrNull { it.id == id.trim().lowercase() }
    }
}

enum class ReaInstallStatus {
    NOT_INSTALLED,
    INSTALLING,
    INSTALLED,
    CANCELLED,
    ERROR
}

data class ReaGroupState(
    val group: ReaToolGroup,
    val status: ReaInstallStatus = ReaInstallStatus.NOT_INSTALLED,
    val detectedVersion: String = "",
    val details: String = "",
    val lastError: String = "",
    val currentStep: String = "",
    val progressPercent: Int? = null,
    val downloadedMb: Float? = null,
    val totalMb: Float? = null,
    val speedMbps: Float? = null,
    val logLines: List<String> = emptyList(),
    val verified: Boolean = false
)

object ReaLogic {
    const val SETUP_SCRIPT_GUEST_PATH = "/usr/local/bin/rea-setup.sh"
    const val MAX_LOG_LINES = 60
    private val ALLOWED_ACTIONS = setOf("status", "install", "verify", "remove")

    fun defaultStates(): List<ReaGroupState> =
        ReaToolGroup.entries.map { ReaGroupState(group = it, status = ReaInstallStatus.NOT_INSTALLED) }

    fun buildSetupCommand(action: String, group: ReaToolGroup? = null): Result<String> = runCatching {
        val cleanAction = action.trim().lowercase()
        require(cleanAction in ALLOWED_ACTIONS) { "Unsupported REA action: $cleanAction" }
        if (cleanAction == "status") {
            "bash $SETUP_SCRIPT_GUEST_PATH status"
        } else {
            val g = group ?: error("REA tool group is required for '$cleanAction'.")
            "bash $SETUP_SCRIPT_GUEST_PATH $cleanAction ${g.id}"
        }
    }

    /**
     * Parses structured live output lines from `rea-setup.sh`:
     * - `[REA_STEP] <label>` -> updates currentStep, resets byte progress to honest indeterminate
     * - `[REA_PROGRESS] <pct_or_-1>|<dl_mb>|<tot_mb_or_0>|<speed_mbps>` -> updates real transfer stats
     * - `[REA_DONE] <group>|<summary>` -> marks step complete
     * - `[REA_ERROR] <message>` -> records real error message
     * - Any other stdout/stderr line (excluding `REA_GROUP:`) -> appended to trailing [logLines].
     */
    fun applyProgressLine(state: ReaGroupState, rawLine: String): ReaGroupState {
        val line = rawLine.trimEnd()
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("REA_GROUP:")) return state

        return when {
            trimmed.startsWith("[REA_STEP]") -> {
                val step = trimmed.removePrefix("[REA_STEP]").trim()
                state.copy(
                    currentStep = step,
                    progressPercent = null,
                    downloadedMb = null,
                    totalMb = null,
                    speedMbps = null,
                    logLines = appendLogLine(state.logLines, step)
                )
            }
            trimmed.startsWith("[REA_PROGRESS]") -> {
                val payload = trimmed.removePrefix("[REA_PROGRESS]").trim()
                val parts = payload.split('|')
                val pct = parts.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it in 0..100 }
                val dlMb = parts.getOrNull(1)?.trim()?.toFloatOrNull()?.takeIf { it >= 0f }
                val totMb = parts.getOrNull(2)?.trim()?.toFloatOrNull()?.takeIf { it > 0f }
                val speed = parts.getOrNull(3)?.trim()?.toFloatOrNull()?.takeIf { it >= 0f }
                state.copy(
                    progressPercent = pct,
                    downloadedMb = dlMb,
                    totalMb = totMb,
                    speedMbps = speed
                )
            }
            trimmed.startsWith("[REA_DONE]") -> {
                val payload = trimmed.removePrefix("[REA_DONE]").trim()
                val summary = payload.substringAfter('|', missingDelimiterValue = "Verified").trim()
                    .ifBlank { "Verified" }
                state.copy(
                    currentStep = summary,
                    progressPercent = 100,
                    speedMbps = null,
                    logLines = appendLogLine(state.logLines, summary)
                )
            }
            trimmed.startsWith("[REA_ERROR]") -> {
                val msg = trimmed.removePrefix("[REA_ERROR]").trim().ifBlank { "Installation error" }
                state.copy(
                    currentStep = "Failed",
                    progressPercent = null,
                    speedMbps = null,
                    lastError = msg,
                    logLines = appendLogLine(state.logLines, "ERROR: $msg")
                )
            }
            else -> {
                state.copy(logLines = appendLogLine(state.logLines, trimmed))
            }
        }
    }

    fun markCancelled(state: ReaGroupState): ReaGroupState {
        val updatedLogs = if (state.logLines.lastOrNull() == "Cancelled by user") {
            state.logLines
        } else {
            appendLogLine(state.logLines, "Cancelled by user")
        }
        return state.copy(
            status = ReaInstallStatus.CANCELLED,
            currentStep = "Cancelled - tap Install to retry",
            progressPercent = null,
            downloadedMb = null,
            totalMb = null,
            speedMbps = null,
            lastError = "",
            verified = false,
            logLines = updatedLogs
        )
    }

    fun formatTransferStats(state: ReaGroupState): String {
        val parts = mutableListOf<String>()
        val dl = state.downloadedMb
        val tot = state.totalMb
        if (dl != null && tot != null && tot > 0f) {
            parts.add(String.format(Locale.US, "%.1f / %.1f MB", dl, tot))
        } else if (dl != null && dl > 0f) {
            parts.add(String.format(Locale.US, "%.1f MB downloaded", dl))
        }
        val speed = state.speedMbps
        if (speed != null && speed > 0f) {
            parts.add(String.format(Locale.US, "%.2f MB/s", speed))
        }
        val pct = state.progressPercent
        if (pct != null && pct in 0..100) {
            parts.add("$pct%")
        }
        return parts.joinToString(" | ")
    }

    private fun appendLogLine(existing: List<String>, line: String): List<String> {
        if (line.isBlank()) return existing
        val next = existing + line
        return if (next.size > MAX_LOG_LINES) next.takeLast(MAX_LOG_LINES) else next
    }

    /**
     * Parses machine-readable `REA_GROUP:<id>|<INSTALLED|NOT_INSTALLED>|<version>|<details>` lines
     * emitted dynamically by `rea-setup.sh` (never assumes hardcoded JAR patch versions).
     */
    fun parseStatusOutput(output: String): Map<ReaToolGroup, ReaGroupState> {
        val map = linkedMapOf<ReaToolGroup, ReaGroupState>()
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("REA_GROUP:")) continue
            val parts = trimmed.removePrefix("REA_GROUP:").split('|', limit = 4)
            if (parts.size < 2) continue
            val group = ReaToolGroup.fromId(parts[0]) ?: continue
            val statusToken = parts[1].trim().uppercase()
            val version = parts.getOrNull(2)?.trim().orEmpty()
            val details = parts.getOrNull(3)?.trim().orEmpty()
            val status = when (statusToken) {
                "INSTALLED" -> ReaInstallStatus.INSTALLED
                "ERROR" -> ReaInstallStatus.ERROR
                else -> ReaInstallStatus.NOT_INSTALLED
            }
            map[group] = ReaGroupState(
                group = group,
                status = status,
                detectedVersion = version,
                details = details,
                lastError = if (status == ReaInstallStatus.ERROR) details else "",
                verified = status == ReaInstallStatus.INSTALLED
            )
        }
        return map
    }

    fun mergeStates(
        current: List<ReaGroupState>,
        parsed: Map<ReaToolGroup, ReaGroupState>
    ): List<ReaGroupState> {
        val base = if (current.isEmpty()) defaultStates() else current
        return ReaToolGroup.entries.map { group ->
            val prev = base.firstOrNull { it.group == group } ?: ReaGroupState(group)
            val next = parsed[group] ?: return@map prev
            next.copy(
                currentStep = prev.currentStep,
                progressPercent = prev.progressPercent,
                downloadedMb = prev.downloadedMb,
                totalMb = prev.totalMb,
                speedMbps = prev.speedMbps,
                logLines = prev.logLines
            )
        }
    }

    /**
     * Advertises REA commands in Task mode ONLY for groups verified INSTALLED.
     * Returns empty string when no REA group is installed.
     */
    fun buildTaskPromptSection(states: List<ReaGroupState>): String {
        val installed = states.filter { it.status == ReaInstallStatus.INSTALLED }
        if (installed.isEmpty()) return ""
        return buildString {
            appendLine("Installed Reverse Engineering (REA) Tools (authorized own-APK/binary debugging only):")
            installed.forEach { st ->
                val ver = st.detectedVersion.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                appendLine("- ${st.group.title}$ver: ${st.group.promptCommands}")
            }
        }.trim()
    }

    fun encodeStatesJson(states: List<ReaGroupState>): String {
        val arr = JSONArray()
        states.forEach { st ->
            arr.put(
                JSONObject().apply {
                    put("group", st.group.id)
                    put("status", st.status.name)
                    put("detectedVersion", st.detectedVersion)
                    put("details", st.details)
                    put("lastError", st.lastError)
                    put("verified", st.verified)
                }
            )
        }
        return arr.toString()
    }

    fun decodeStatesJson(rawJson: String): List<ReaGroupState> {
        if (rawJson.isBlank()) return defaultStates()
        val parsed = mutableMapOf<ReaToolGroup, ReaGroupState>()
        runCatching {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val group = ReaToolGroup.fromId(o.optString("group", "")) ?: continue
                val status = runCatching {
                    ReaInstallStatus.valueOf(o.optString("status", "NOT_INSTALLED"))
                }.getOrDefault(ReaInstallStatus.NOT_INSTALLED)
                val normalized = if (status == ReaInstallStatus.INSTALLING) ReaInstallStatus.NOT_INSTALLED else status
                parsed[group] = ReaGroupState(
                    group = group,
                    status = normalized,
                    detectedVersion = o.optString("detectedVersion", ""),
                    details = o.optString("details", ""),
                    lastError = o.optString("lastError", ""),
                    currentStep = if (normalized == ReaInstallStatus.CANCELLED) "Cancelled - tap Install to retry" else "",
                    verified = o.optBoolean("verified", normalized == ReaInstallStatus.INSTALLED) &&
                        normalized == ReaInstallStatus.INSTALLED
                )
            }
        }
        return ReaToolGroup.entries.map { parsed[it] ?: ReaGroupState(it) }
    }
}
