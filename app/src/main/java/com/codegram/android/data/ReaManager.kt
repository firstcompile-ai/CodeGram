package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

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
    ERROR
}

data class ReaGroupState(
    val group: ReaToolGroup,
    val status: ReaInstallStatus = ReaInstallStatus.NOT_INSTALLED,
    val detectedVersion: String = "",
    val details: String = "",
    val lastError: String = ""
)

object ReaLogic {
    const val SETUP_SCRIPT_GUEST_PATH = "/usr/local/bin/rea-setup.sh"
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
                lastError = if (status == ReaInstallStatus.ERROR) details else ""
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
            parsed[group] ?: base.firstOrNull { it.group == group } ?: ReaGroupState(group)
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
                parsed[group] = ReaGroupState(
                    group = group,
                    status = if (status == ReaInstallStatus.INSTALLING) ReaInstallStatus.NOT_INSTALLED else status,
                    detectedVersion = o.optString("detectedVersion", ""),
                    details = o.optString("details", ""),
                    lastError = o.optString("lastError", "")
                )
            }
        }
        return ReaToolGroup.entries.map { parsed[it] ?: ReaGroupState(it) }
    }
}
