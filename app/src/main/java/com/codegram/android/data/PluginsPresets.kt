package com.codegram.android.data

data class RuntimeToolchainInfo(
    val nodeVersion: String = "",
    val pythonVersion: String = "",
    val hasNpx: Boolean = false,
    val hasUvx: Boolean = false,
    val probed: Boolean = false,
    val isolatedNode24Version: String = "",
    val hasIsolatedUvx: Boolean = false,
    val hasFirebaseCached: Boolean = false,
    val firebaseCachedJs: String = "",
    val hasMemoryCached: Boolean = false,
    val memoryCachedJs: String = ""
)

data class PresetCompatibility(
    val compatible: Boolean,
    val statusBadge: String,
    val warningMessage: String
)

data class OfficialPluginPreset(
    val id: String,
    val name: String,
    val description: String,
    val packageName: String,
    val pinnedVersion: String,
    val runtime: String,
    val command: String,
    val args: List<String>,
    val license: String,
    val minNodeMajor: Int? = null,
    val minPythonVersion: String? = null,
    val requiresUvx: Boolean = false,
    val requiresNpx: Boolean = false,
    val loginHint: String = "",
    val persistentDataEnvKey: String = "",
    val persistentDataGuestPath: String = "",
    val compatibilityNote: String = "",
    val registryNote: String = ""
)

/**
 * Verified official stdio-only MCP presets with exact pinned registry versions
 * checked against registry.npmjs.org and pypi.org on 2026-12-28.
 */
object OfficialPluginPresets {
    const val MEMORY_DATA_GUEST_PATH = "/root/.codegram/plugin-data/memory/memory.jsonl"

    // Verified from npm firebase-tools@16.0.1 tarball:
    //   package/lib/mcp/types.js SERVER_FEATURES uses "database" (NOT "realtimedatabase";
    //   "realtimedatabase" is only the tool-name prefix in package/lib/mcp/tools/index.js).
    //   package/lib/bin/mcp.js filters --only strictly against SERVER_FEATURES.
    const val FIREBASE_TOOLS_VERSION = "16.0.1"
    const val FETCH_SERVER_VERSION = "2026.12.25"
    const val MEMORY_SERVER_VERSION = "2.2.4"

    val ALL: List<OfficialPluginPreset> = listOf(
        OfficialPluginPreset(
            id = "firebase-mcp",
            name = "Firebase MCP",
            description = "Official Firebase CLI stdio MCP server (Auth, Firestore, Realtime Database, Crashlytics; core tools auto-included).",
            packageName = "firebase-tools",
            pinnedVersion = FIREBASE_TOOLS_VERSION,
            runtime = "node",
            command = "npx",
            args = listOf(
                "-y",
                "firebase-tools@$FIREBASE_TOOLS_VERSION",
                "mcp",
                "--only",
                "auth,firestore,database,crashlytics"
            ),
            license = "MIT",
            minNodeMajor = 22,
            requiresNpx = true,
            loginHint = "npx -y firebase-tools@$FIREBASE_TOOLS_VERSION login --no-localhost",
            compatibilityNote = "Verified --only token is 'database' (core tools included automatically).",
            registryNote = "Pinned npm firebase-tools@$FIREBASE_TOOLS_VERSION (Node 22+)."
        ),
        OfficialPluginPreset(
            id = "mcp-server-fetch",
            name = "Fetch MCP",
            description = "Official web fetch MCP server in strict stdio mode with private/loopback IP protection enabled.",
            packageName = "mcp-server-fetch",
            pinnedVersion = FETCH_SERVER_VERSION,
            runtime = "python3",
            command = "uvx",
            args = listOf(
                "--from",
                "mcp-server-fetch==$FETCH_SERVER_VERSION",
                "mcp-server-fetch"
            ),
            license = "MIT",
            minPythonVersion = "3.11.5",
            requiresUvx = true,
            compatibilityNote = "Requires Python 3.11.5+ and uvx. Never uses --allow-private-ips or HTTP transport.",
            registryNote = "Pinned PyPI mcp-server-fetch==$FETCH_SERVER_VERSION."
        ),
        OfficialPluginPreset(
            id = "mcp-server-memory",
            name = "Memory MCP",
            description = "Official knowledge-graph memory MCP server backed by persistent CodeGram-managed storage.",
            packageName = "@modelcontextprotocol/server-memory",
            pinnedVersion = MEMORY_SERVER_VERSION,
            runtime = "node",
            command = "npx",
            args = listOf(
                "-y",
                "@modelcontextprotocol/server-memory@$MEMORY_SERVER_VERSION"
            ),
            license = "MIT",
            minNodeMajor = 24,
            requiresNpx = true,
            persistentDataEnvKey = "MEMORY_FILE_PATH",
            persistentDataGuestPath = MEMORY_DATA_GUEST_PATH,
            compatibilityNote = "Requires Node.js 24+. Stores graph in MEMORY_FILE_PATH outside temp install dirs.",
            registryNote = "Pinned npm @modelcontextprotocol/server-memory@$MEMORY_SERVER_VERSION."
        )
    )

    fun byId(id: String): OfficialPluginPreset? = ALL.firstOrNull { it.id == id }
}

object RuntimeCompatibilityChecker {
    fun parseMajorVersion(raw: String): Int? {
        val clean = raw.trim().removePrefix("v").removePrefix("V")
        return clean.substringBefore('.').filter { it.isDigit() }.toIntOrNull()
    }

    fun checkPreset(preset: OfficialPluginPreset, info: RuntimeToolchainInfo): PresetCompatibility {
        if (!info.probed) {
            return PresetCompatibility(
                compatible = false,
                statusBadge = "Runtime unchecked",
                warningMessage = "Refresh runtime probe before installing."
            )
        }
        val issues = mutableListOf<String>()

        preset.minNodeMajor?.let { reqMajor ->
            val actualMajor = parseMajorVersion(info.nodeVersion)
            if (actualMajor == null) {
                issues += "Node.js $reqMajor+ required (node not detected)."
            } else if (actualMajor < reqMajor) {
                issues += "Node $reqMajor+ required (detected Node $actualMajor)."
            }
        }
        if (preset.requiresNpx && !info.hasNpx) {
            issues += "npx is not available in the Linux runtime."
        }
        preset.minPythonVersion?.let { minPy ->
            if (info.pythonVersion.isBlank()) {
                issues += "Python $minPy+ required (python3 not detected)."
            } else if (PluginVersionComparator.compare(info.pythonVersion, minPy) < 0) {
                issues += "Python $minPy+ required (detected Python ${info.pythonVersion})."
            }
        }
        if (preset.requiresUvx && !info.hasUvx) {
            issues += "uvx not installed. Install Astral uv in Terminal to enable Fetch MCP (not bundled in this build)."
        }

        return if (issues.isEmpty()) {
            PresetCompatibility(
                compatible = true,
                statusBadge = "Compatible",
                warningMessage = ""
            )
        } else {
            val badge = when {
                preset.minNodeMajor != null && (parseMajorVersion(info.nodeVersion) ?: 0) < preset.minNodeMajor ->
                    "Node ${preset.minNodeMajor}+ required"
                preset.requiresUvx && !info.hasUvx -> "uvx missing"
                else -> "Incompatible"
            }
            PresetCompatibility(
                compatible = false,
                statusBadge = badge,
                warningMessage = issues.joinToString(" ")
            )
        }
    }

    fun buildUpdateWarning(installedVersion: String, pinnedVersion: String): String {
        if (installedVersion.isBlank() || pinnedVersion.isBlank()) return ""
        val cmp = PluginVersionComparator.compare(installedVersion, pinnedVersion)
        return when {
            cmp < 0 -> "Update available: installed v$installedVersion, pinned preset is v$pinnedVersion."
            cmp > 0 -> "Version mismatch: installed v$installedVersion differs from pinned v$pinnedVersion."
            else -> ""
        }
    }
}
