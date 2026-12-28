package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

data class PluginToolSchema(
    val name: String,
    val description: String = "",
    val inputSchemaJson: String = "{}"
)

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val icon: String = "",
    val runtime: String,
    val entry: String,
    val mcpTools: List<PluginToolSchema> = emptyList(),
    val hasSkillsDir: Boolean = false
)

data class InstalledPlugin(
    val manifest: PluginManifest,
    val enabled: Boolean = false,
    val guestDir: String = "",
    val hostDir: String = "",
    val lastError: String = "",
    val updatedAt: Long = 0L,
    val registeredSkillIds: List<String> = emptyList()
)

data class PluginInstallOutcome(
    val pluginId: String,
    val version: String,
    val previousVersion: String?,
    val action: String,
    val registeredSkillIds: List<String>
)

data class PluginMetadata(
    val enabled: Boolean = false,
    val lastError: String = "",
    val updatedAt: Long = 0L,
    val registeredSkillIds: List<String> = emptyList()
)

object PluginVersionComparator {
    fun compare(installed: String, incoming: String): Int {
        val normA = installed.trim().removePrefix("v").removePrefix("V")
        val normB = incoming.trim().removePrefix("v").removePrefix("V")
        val a = parseNumericParts(normA)
        val b = parseNumericParts(normB)
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return normA.compareTo(normB, ignoreCase = true)
    }

    private fun parseNumericParts(version: String): List<Int> {
        val core = version.substringBefore('-').substringBefore('+')
        return core.split('.').map { seg -> seg.filter { it.isDigit() }.toIntOrNull() ?: 0 }
    }
}

object PluginManifestParser {
    val ALLOWED_RUNTIMES = setOf("node", "python3")
    private val ID_RE = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")

    fun parse(rawJson: String): Result<PluginManifest> = runCatching {
        require(rawJson.isNotBlank()) { "manifest.json is empty." }
        val o = JSONObject(rawJson)
        val id = o.optString("id", "").trim().lowercase(Locale.US)
        require(ID_RE.matches(id)) { "Invalid plugin id '$id'. Use lowercase letters, digits, '-' or '_'." }
        val name = o.optString("name", "").trim()
        require(name.isNotEmpty()) { "Plugin manifest is missing 'name'." }
        val version = o.optString("version", "").trim()
        require(version.isNotEmpty()) { "Plugin manifest is missing 'version'." }
        val runtime = o.optString("runtime", "").trim().lowercase(Locale.US)
        require(runtime in ALLOWED_RUNTIMES) {
            "Unsupported plugin runtime '$runtime'. Allowed stdio runtimes: node, python3."
        }
        val entry = o.optString("entry", "").trim().replace('\\', '/')
        require(entry.isNotEmpty() && SkillsLogic.isSafeZipEntryPath(entry) && !entry.startsWith("/")) {
            "Invalid plugin entry path '$entry'."
        }
        val toolsArr = o.optJSONArray("mcp_tools") ?: JSONArray()
        val tools = buildList {
            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.optJSONObject(i) ?: continue
                val tName = t.optString("name", "").trim()
                if (tName.isEmpty()) continue
                val schemaObj = t.opt("inputSchema")
                val schemaStr = when (schemaObj) {
                    is JSONObject -> schemaObj.toString(2)
                    is String -> schemaObj.ifBlank { "{}" }
                    else -> "{}"
                }
                add(
                    PluginToolSchema(
                        name = tName,
                        description = t.optString("description", "").trim(),
                        inputSchemaJson = schemaStr
                    )
                )
            }
        }
        PluginManifest(
            id = id,
            name = name,
            version = version,
            description = o.optString("description", "").trim(),
            icon = o.optString("icon", "").trim(),
            runtime = runtime,
            entry = entry,
            mcpTools = tools
        )
    }
}

object PluginsLogic {
    const val GUEST_PLUGINS_ROOT = "/root/.codegram/plugins"
    const val ENABLED_MCP_CONFIG_FILENAME = "enabled_stdio_mcp.json"
    private const val MAX_ZIP_BYTES = 30L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 400

    fun extractAndInstallZip(
        zipInput: InputStream,
        pluginsRootHostDir: File,
        onRegisterSkillDir: (skillHostDir: File, pluginId: String) -> String? = { _, _ -> null },
        existingVersionProvider: (pluginId: String) -> String? = { null }
    ): Result<PluginInstallOutcome> = runCatching {
        val staging = File(pluginsRootHostDir.parentFile ?: pluginsRootHostDir, ".tmp_plugin_${System.nanoTime()}")
        staging.mkdirs()
        try {
            val rootCanonical = staging.canonicalPath + File.separator
            var totalBytes = 0L
            var entryCount = 0
            ZipInputStream(zipInput).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    require(entryCount <= MAX_ZIP_ENTRIES) { "Plugin ZIP contains too many files (max $MAX_ZIP_ENTRIES)." }
                    val name = entry.name
                    require(SkillsLogic.isSafeZipEntryPath(name)) { "Blocked unsafe ZIP path: $name" }
                    val outFile = File(staging, name.replace('\\', '/'))
                    require(
                        outFile.canonicalPath.startsWith(rootCanonical) || outFile.canonicalPath == staging.canonicalPath
                    ) { "ZIP path escapes extraction root: $name" }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        val buf = ByteArray(8192)
                        outFile.outputStream().use { out ->
                            var read = zis.read(buf)
                            while (read > 0) {
                                totalBytes += read
                                require(totalBytes <= MAX_ZIP_BYTES) { "Plugin ZIP exceeds 30 MB safety limit." }
                                out.write(buf, 0, read)
                                read = zis.read(buf)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val manifestFile = staging.walkTopDown()
                .maxDepth(3)
                .firstOrNull { it.isFile && it.name.equals("manifest.json", ignoreCase = true) }
                ?: error("No manifest.json found inside the plugin ZIP.")
            val pluginSrcDir = manifestFile.parentFile ?: staging
            val manifest = PluginManifestParser.parse(manifestFile.readText(Charsets.UTF_8)).getOrThrow()

            val entryFile = File(pluginSrcDir, manifest.entry)
            require(
                entryFile.isFile && entryFile.canonicalPath.startsWith(pluginSrcDir.canonicalPath + File.separator)
            ) { "Plugin entry file '${manifest.entry}' not found or escapes plugin directory." }

            val prevVersion = existingVersionProvider(manifest.id)
            val action = when {
                prevVersion == null -> "installed"
                PluginVersionComparator.compare(prevVersion, manifest.version) < 0 -> "updated"
                PluginVersionComparator.compare(prevVersion, manifest.version) == 0 -> "reinstalled"
                else -> "downgraded"
            }

            pluginsRootHostDir.mkdirs()
            val destDir = File(pluginsRootHostDir, manifest.id)
            destDir.deleteRecursively()
            destDir.mkdirs()
            pluginSrcDir.walkTopDown().forEach { f ->
                if (f.canonicalPath == pluginSrcDir.canonicalPath) return@forEach
                val rel = f.relativeTo(pluginSrcDir).path
                val target = File(destDir, rel)
                if (f.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    f.copyTo(target, overwrite = true)
                }
            }

            // Optional bundled skills/ folder auto-registration
            val registeredSkills = mutableListOf<String>()
            val bundledSkillsDir = File(destDir, "skills")
            if (bundledSkillsDir.isDirectory) {
                bundledSkillsDir.walkTopDown()
                    .maxDepth(3)
                    .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
                    .forEach { md ->
                        md.parentFile?.let { dir ->
                            onRegisterSkillDir(dir, manifest.id)?.let { sid ->
                                registeredSkills += sid
                            }
                        }
                    }
            }

            PluginInstallOutcome(
                pluginId = manifest.id,
                version = manifest.version,
                previousVersion = prevVersion,
                action = action,
                registeredSkillIds = registeredSkills.distinct()
            )
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    /**
     * Generates ACP stdio-only `mcpServers` JSON for ENABLED plugins exclusively.
     * Disabled plugins are omitted completely (0 processes spawned, 0 MB RAM).
     */
    fun buildEnabledStdioMcpConfigJson(plugins: List<InstalledPlugin>): String {
        val arr = JSONArray()
        plugins.filter { it.enabled }.forEach { plugin ->
            val m = plugin.manifest
            if (m.runtime !in PluginManifestParser.ALLOWED_RUNTIMES) return@forEach
            val guestEntry = "${GUEST_PLUGINS_ROOT}/${m.id}/${m.entry.trimStart('/')}"
            arr.put(
                JSONObject().apply {
                    put("name", m.id)
                    put("command", m.runtime)
                    put("args", JSONArray().put(guestEntry))
                    put("env", JSONArray())
                }
            )
        }
        return arr.toString(2)
    }

    fun parseMetadataMap(rawJson: String): MutableMap<String, PluginMetadata> {
        val map = mutableMapOf<String, PluginMetadata>()
        if (rawJson.isBlank()) return map
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()?.trim().orEmpty()
                val o = root.optJSONObject(id) ?: continue
                val regArr = o.optJSONArray("registeredSkillIds") ?: JSONArray()
                val regIds = buildList {
                    for (i in 0 until regArr.length()) {
                        regArr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
                map[id] = PluginMetadata(
                    enabled = o.optBoolean("enabled", false),
                    lastError = o.optString("lastError", ""),
                    updatedAt = o.optLong("updatedAt", 0L),
                    registeredSkillIds = regIds
                )
            }
        }
        return map
    }

    fun encodeMetadataMap(map: Map<String, PluginMetadata>): String {
        val root = JSONObject()
        map.forEach { (id, meta) ->
            val regArr = JSONArray()
            meta.registeredSkillIds.forEach { regArr.put(it) }
            root.put(
                id,
                JSONObject().apply {
                    put("enabled", meta.enabled)
                    put("lastError", meta.lastError.take(4000))
                    put("updatedAt", meta.updatedAt)
                    put("registeredSkillIds", regArr)
                }
            )
        }
        return root.toString()
    }
}

class PluginsDiskManager(
    private val rootfsDir: File,
    private val settings: SettingsStore,
    private val skillsManager: SkillsDiskManager
) {
    val pluginsRootHostDir: File
        get() = File(rootfsDir, "root/.codegram/plugins")

    private val enabledConfigFile: File
        get() = File(pluginsRootHostDir, PluginsLogic.ENABLED_MCP_CONFIG_FILENAME)

    fun listPlugins(): List<InstalledPlugin> {
        val root = pluginsRootHostDir
        if (!root.isDirectory) return emptyList()
        val metaMap = PluginsLogic.parseMetadataMap(settings.pluginsMetadataJson)
        return root.listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val manifestFile = File(dir, "manifest.json").takeIf { it.isFile } ?: return@mapNotNull null
                val parsed = PluginManifestParser.parse(
                    runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrDefault("")
                ).getOrNull() ?: return@mapNotNull null
                val hasSkills = File(dir, "skills").isDirectory
                val meta = metaMap[parsed.id] ?: PluginMetadata(enabled = false, updatedAt = manifestFile.lastModified())
                InstalledPlugin(
                    manifest = parsed.copy(hasSkillsDir = hasSkills),
                    enabled = meta.enabled,
                    guestDir = "${PluginsLogic.GUEST_PLUGINS_ROOT}/${parsed.id}",
                    hostDir = dir.absolutePath,
                    lastError = meta.lastError,
                    updatedAt = if (meta.updatedAt > 0L) meta.updatedAt else manifestFile.lastModified(),
                    registeredSkillIds = meta.registeredSkillIds
                )
            }
            .sortedBy { it.manifest.name.lowercase(Locale.US) }
    }

    fun syncEnabledStdioConfig() {
        val plugins = listPlugins()
        pluginsRootHostDir.mkdirs()
        runCatching {
            enabledConfigFile.writeText(PluginsLogic.buildEnabledStdioMcpConfigJson(plugins), Charsets.UTF_8)
        }
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        val metaMap = PluginsLogic.parseMetadataMap(settings.pluginsMetadataJson)
        val prev = metaMap[pluginId] ?: PluginMetadata()
        metaMap[pluginId] = prev.copy(enabled = enabled, updatedAt = System.currentTimeMillis())
        settings.pluginsMetadataJson = PluginsLogic.encodeMetadataMap(metaMap)
        syncEnabledStdioConfig()
    }

    fun recordPluginError(pluginId: String, errorLog: String) {
        val metaMap = PluginsLogic.parseMetadataMap(settings.pluginsMetadataJson)
        val prev = metaMap[pluginId] ?: PluginMetadata()
        metaMap[pluginId] = prev.copy(lastError = errorLog.take(4000), updatedAt = System.currentTimeMillis())
        settings.pluginsMetadataJson = PluginsLogic.encodeMetadataMap(metaMap)
    }

    fun installFromZipStream(input: InputStream): Result<PluginInstallOutcome> {
        val existing = listPlugins().associate { it.manifest.id to it.manifest.version }
        val res = PluginsLogic.extractAndInstallZip(
            zipInput = input,
            pluginsRootHostDir = pluginsRootHostDir,
            existingVersionProvider = { id -> existing[id] },
            onRegisterSkillDir = { skillDir, pluginId ->
                val skillId = SkillsLogic.normalizeSkillId("${pluginId}-${skillDir.name}")
                if (skillId.isEmpty()) return@extractAndInstallZip null
                val dest = File(skillsManager.skillsRootHostDir, skillId)
                dest.deleteRecursively()
                dest.mkdirs()
                skillDir.walkTopDown().forEach { f ->
                    if (f.canonicalPath == skillDir.canonicalPath) return@forEach
                    val target = File(dest, f.relativeTo(skillDir).path)
                    if (f.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        f.copyTo(target, overwrite = true)
                    }
                }
                skillsManager.markSkillInstalled(skillId, "plugin:$pluginId")
                skillId
            }
        )
        res.getOrNull()?.let { outcome ->
            val metaMap = PluginsLogic.parseMetadataMap(settings.pluginsMetadataJson)
            val prev = metaMap[outcome.pluginId]
            metaMap[outcome.pluginId] = PluginMetadata(
                enabled = prev?.enabled ?: false,
                lastError = "",
                updatedAt = System.currentTimeMillis(),
                registeredSkillIds = outcome.registeredSkillIds
            )
            settings.pluginsMetadataJson = PluginsLogic.encodeMetadataMap(metaMap)
            syncEnabledStdioConfig()
        }
        return res
    }

    fun uninstallPlugin(pluginId: String): Boolean {
        val metaMap = PluginsLogic.parseMetadataMap(settings.pluginsMetadataJson)
        val meta = metaMap.remove(pluginId)
        settings.pluginsMetadataJson = PluginsLogic.encodeMetadataMap(metaMap)
        meta?.registeredSkillIds?.forEach { sid ->
            runCatching { skillsManager.deleteSkill(sid) }
        }
        val dir = File(pluginsRootHostDir, pluginId)
        val removed = if (dir.exists()) dir.deleteRecursively() else true
        syncEnabledStdioConfig()
        return removed
    }
}
