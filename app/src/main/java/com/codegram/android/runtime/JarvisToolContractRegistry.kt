package com.codegram.android.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class JarvisToolRisk {
    READ,
    LOW,
    WRITE,
    CONFIRM,
    DESTRUCTIVE;

    companion object {
        fun fromRaw(raw: String?): JarvisToolRisk =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LOW
    }
}

enum class JarvisDeviceTestStatus(val label: String) {
    REAL_DEVICE_PASS("Locked PASS"),
    NEEDS_DEVICE_TEST("Needs Test"),
    PLANNED("Planned");

    companion object {
        fun fromRaw(raw: String?): JarvisDeviceTestStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NEEDS_DEVICE_TEST
    }
}

data class JarvisToolDomainInfo(
    val id: String,
    val title: String,
    val lazyPack: Boolean
)

data class JarvisToolContract(
    val id: String,
    val domain: String,
    val version: String,
    val risk: JarvisToolRisk,
    val requiresConfirm: Boolean,
    val routedVia: String,
    val locked: Boolean,
    val deviceTestStatus: JarvisDeviceTestStatus,
    val summary: String
)

data class JarvisToolContractCatalog(
    val schemaVersion: Int,
    val maxTargetTools: Int,
    val maxActiveGeminiDeclarations: Int,
    val domains: List<JarvisToolDomainInfo>,
    val tools: List<JarvisToolContract>
) {
    fun lockedCount(): Int = tools.count { it.locked }
    fun directCount(): Int = tools.count { it.routedVia == "direct" }
    fun gatewayCount(): Int = tools.count { it.routedVia != "direct" }
    fun toolsByDomain(domainId: String): List<JarvisToolContract> =
        if (domainId == "all") tools else tools.filter { it.domain.equals(domainId, ignoreCase = true) }
    fun findContract(toolId: String): JarvisToolContract? =
        tools.firstOrNull { it.id.equals(toolId.trim(), ignoreCase = true) }

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (maxTargetTools < 500) errors += "maxTargetTools must support >= 500 tools"
        if (directCount() > maxActiveGeminiDeclarations) {
            errors += "direct Gemini declarations (${directCount()}) exceed cap ($maxActiveGeminiDeclarations)"
        }
        val ids = mutableSetOf<String>()
        val validDomains = domains.map { it.id }.toSet()
        for (t in tools) {
            if (!ids.add(t.id.lowercase(Locale.US))) errors += "Duplicate contract id: ${t.id}"
            if (t.domain !in validDomains) errors += "Unknown domain '${t.domain}' on ${t.id}"
            if (t.locked && t.deviceTestStatus != JarvisDeviceTestStatus.REAL_DEVICE_PASS) {
                errors += "Locked tool ${t.id} must have deviceTestStatus=REAL_DEVICE_PASS"
            }
            if (t.version.isBlank()) errors += "Missing version on ${t.id}"
        }
        return errors
    }
}

object JarvisToolContractRegistry {
    const val ASSET_PATH = "jarvis/tool_contracts.json"

    fun parseJson(rawJson: String): JarvisToolContractCatalog {
        val root = JSONObject(rawJson)
        val domainsArr = root.optJSONArray("domains") ?: JSONArray()
        val domains = buildList {
            for (i in 0 until domainsArr.length()) {
                val o = domainsArr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isNotEmpty()) {
                    add(
                        JarvisToolDomainInfo(
                            id = id,
                            title = o.optString("title", id),
                            lazyPack = o.optBoolean("lazyPack", true)
                        )
                    )
                }
            }
        }
        val toolsArr = root.optJSONArray("tools") ?: JSONArray()
        val tools = buildList {
            for (i in 0 until toolsArr.length()) {
                val o = toolsArr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isNotEmpty()) {
                    add(
                        JarvisToolContract(
                            id = id,
                            domain = o.optString("domain", "device_hw"),
                            version = o.optString("version", "1.0.0"),
                            risk = JarvisToolRisk.fromRaw(o.optString("risk")),
                            requiresConfirm = o.optBoolean("requiresConfirm", false),
                            routedVia = o.optString("routedVia", "direct"),
                            locked = o.optBoolean("locked", false),
                            deviceTestStatus = JarvisDeviceTestStatus.fromRaw(o.optString("deviceTestStatus")),
                            summary = o.optString("summary", "")
                        )
                    )
                }
            }
        }
        return JarvisToolContractCatalog(
            schemaVersion = root.optInt("schemaVersion", 1),
            maxTargetTools = root.optInt("maxTargetTools", 500),
            maxActiveGeminiDeclarations = root.optInt("maxActiveGeminiDeclarations", 36),
            domains = domains,
            tools = tools
        )
    }

    @Volatile
    private var cached: JarvisToolContractCatalog? = null

    fun getCachedOrLoad(rawLoader: () -> String): JarvisToolContractCatalog {
        cached?.let { return it }
        val loaded = runCatching { parseJson(rawLoader()) }.getOrElse {
            JarvisToolContractCatalog(1, 500, 36, emptyList(), emptyList())
        }
        if (loaded.tools.isNotEmpty()) cached = loaded
        return loaded
    }

    fun resetCacheForTests() {
        cached = null
    }
}

/**
 * Concise, verified CodeGram product knowledge & radical honesty policy injected into Jarvis.
 * Zero lies, zero fake claims, zero invented features.
 */
object CodeGramKnowledgeManifest {
    fun buildCompactKnowledgeBlock(): String = buildString {
        append("\n\nCodeGram App Knowledge (exact verified facts — never invent features):\n")
        append("- Screens: Chat/Task (`MAIN_CHAT`), Jarvis Live (`JARVIS_LIVE`), Terminal (`TERMINAL`), Files (`FILES`), Git (`GIT`), Web Preview (`PREVIEW`), Usage/Quota (`SETTINGS_USAGE`), Multi-Account Auth Vault (`AGENT_ACCOUNT_AUTH`), Voice & Dictation (`SETTINGS_VOICE`), Settings (`SETTINGS`).\n")
        append("- Coding engine: Local Antigravity CLI (`agy`) inside PRoot ARM64 Linux. Android debug/release APK builds run on GitHub Actions CI (`android-debug.yml`), NOT local Gradle on Termux.\n")
        append("- Auth Vault: Keystore-encrypted multi-account Google storage. Switch works ONLY between turns (never mid-turn) via `switch_account` and only counts as done when tool returns `status='switched'` with verified active account.\n")
        append("- Memory: Per-repo encrypted SQLite (`brain_memories`). Never leak memories across repos or store API keys/passwords.\n")
        append("- Scoped Accessibility: Only `com.whatsapp` (10s Send) and `com.google.android.youtube` (15s first real video) when enabled by user in Android Settings. Armed-flag only.\n")
        append("- Real Limitations (state honestly if asked): Owner Voice ID is an offline MFCC DSP voice filter (NOT bank-grade biometric or Google Voice Match); Gemini Live has no built-in voice enrollment API; Alarms/Calls/SMS/Calendar tools are planned in future contract packs and NOT installed yet; zero Android TTS is used.\n")
        append("- RADICAL HONESTY RULE: Never bluff, never pretend a tool ran, never say 'ho gaya', 'bhej diya', 'switch ho gaya', or 'chala diya' unless the exact tool response confirms success in this turn. If something fails, is blocked, or is unavailable, state the exact reason plainly.")
    }
}
