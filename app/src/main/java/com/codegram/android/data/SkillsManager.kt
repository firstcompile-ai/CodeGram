package com.codegram.android.data

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

data class SkillItem(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean = true,
    val source: String = "local",
    val updatedAt: Long = 0L,
    val guestPath: String = "/root/.codegram/skills/$id/SKILL.md",
    val hostPath: String = ""
)

data class SkillMetadata(
    val enabled: Boolean = true,
    val source: String = "local",
    val updatedAt: Long = 0L
)

data class ParsedSkillFrontmatter(
    val name: String,
    val description: String
)

object SkillFrontmatterParser {
    fun parse(markdown: String, fallbackId: String): ParsedSkillFrontmatter {
        val clean = markdown.replace("\r\n", "\n").removePrefix("\uFEFF")
        var fmName = ""
        var fmDesc = ""
        var body = clean
        if (clean.startsWith("---\n")) {
            val endIdx = clean.indexOf("\n---", startIndex = 4)
            if (endIdx > 4) {
                val fmBlock = clean.substring(4, endIdx)
                body = clean.substring(endIdx + 4).trimStart('\n', ' ')
                for (line in fmBlock.lines()) {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim().trim('"', '\'')
                    if (key == "name" && fmName.isEmpty() && value.isNotEmpty()) fmName = value
                    if (key == "description" && fmDesc.isEmpty() && value.isNotEmpty()) fmDesc = value
                }
            }
        }
        val bodyLines = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("```") }
        val heading = bodyLines.firstOrNull { it.startsWith("#") }?.trimStart('#', ' ')?.trim().orEmpty()
        val firstPara = bodyLines.firstOrNull {
            !it.startsWith("#") && !it.startsWith("---") && !it.startsWith("<!--")
        }.orEmpty()
        val name = fmName.ifBlank { heading }.ifBlank { fallbackId }.take(64)
        val desc = fmDesc.ifBlank { firstPara }.ifBlank { "Custom SKILL.md instruction" }
            .replace(Regex("\\s+"), " ")
            .take(140)
        return ParsedSkillFrontmatter(name = name, description = desc)
    }
}

object SkillsLogic {
    const val GUEST_SKILLS_ROOT = "/root/.codegram/skills"
    private const val MAX_ZIP_BYTES = 20L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 250
    private val GITHUB_REPO_RE = Regex("^https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?/?$")
    private val SLASH_TOKEN_RE = Regex("(?:^|\\s)(/[A-Za-z0-9_-]*)$")

    fun normalizeSkillId(raw: String): String {
        val cleaned = raw.trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(48)
            .trim('-', '_')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return ""
        return cleaned
    }

    /**
     * Rejects zip-slip traversal (`../`), absolute paths, Windows drive letters, NUL bytes,
     * and backslashes escaping the target extraction root.
     */
    fun isSafeZipEntryPath(entryName: String): Boolean {
        if (entryName.isBlank() || entryName.contains('\u0000')) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) return false
        val segments = normalized.split('/')
        if (segments.any { it == ".." }) return false
        return true
    }

    /**
     * Safely validates and extracts a ZIP containing `SKILL.md` (either at archive root or
     * inside top-level `<skill-dir>/SKILL.md` folder(s)) into [skillsRootHostDir].
     */
    fun extractZipSkills(
        zipInput: InputStream,
        skillsRootHostDir: File,
        fallbackSkillId: String = "imported-skill"
    ): Result<List<String>> = runCatching {
        val staging = File(skillsRootHostDir.parentFile ?: skillsRootHostDir, ".tmp_skill_${System.nanoTime()}")
        staging.mkdirs()
        try {
            val rootCanonical = staging.canonicalPath + File.separator
            var totalBytes = 0L
            var entryCount = 0
            ZipInputStream(zipInput).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    require(entryCount <= MAX_ZIP_ENTRIES) { "ZIP contains too many files (max $MAX_ZIP_ENTRIES)." }
                    val name = entry.name
                    require(isSafeZipEntryPath(name)) { "Blocked unsafe ZIP path: $name" }
                    val outFile = File(staging, name.replace('\\', '/'))
                    require(
                        outFile.canonicalPath.startsWith(rootCanonical) || outFile.canonicalPath == staging.canonicalPath
                    ) { "ZIP path escapes extraction directory: $name" }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        val buf = ByteArray(8192)
                        outFile.outputStream().use { out ->
                            var read = zis.read(buf)
                            while (read > 0) {
                                totalBytes += read
                                require(totalBytes <= MAX_ZIP_BYTES) { "ZIP exceeds 20 MB safety limit." }
                                out.write(buf, 0, read)
                                read = zis.read(buf)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            // Locate every SKILL.md (max depth 3).
            val skillFiles = staging.walkTopDown()
                .maxDepth(4)
                .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
                .toList()
            require(skillFiles.isNotEmpty()) { "No SKILL.md found inside the selected ZIP." }

            skillsRootHostDir.mkdirs()
            val installedIds = mutableListOf<String>()
            for (skillMd in skillFiles) {
                val srcDir = skillMd.parentFile ?: continue
                val idRaw = if (srcDir.canonicalPath == staging.canonicalPath) {
                    fallbackSkillId
                } else {
                    srcDir.name
                }
                val skillId = normalizeSkillId(idRaw).ifBlank {
                    normalizeSkillId(fallbackSkillId).ifBlank { "skill-${System.currentTimeMillis()}" }
                }
                val destDir = File(skillsRootHostDir, skillId)
                destDir.deleteRecursively()
                destDir.mkdirs()
                srcDir.walkTopDown().forEach { f ->
                    if (f.canonicalPath == srcDir.canonicalPath) return@forEach
                    val rel = f.relativeTo(srcDir).path
                    val target = File(destDir, rel)
                    if (f.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        val outName = if (f.name.equals("SKILL.md", ignoreCase = true) && f.parentFile?.canonicalPath == srcDir.canonicalPath) {
                            File(destDir, "SKILL.md")
                        } else {
                            target
                        }
                        f.copyTo(outName, overwrite = true)
                    }
                }
                installedIds += skillId
            }
            installedIds.distinct()
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    /**
     * Compact progressive-loading index injected into system prompt:
     * ONLY enabled skills, 1 line each, with exact PRoot disk path so `agy` reads full SKILL.md on demand.
     */
    fun buildProgressiveIndex(skills: List<SkillItem>): String {
        val enabled = skills.filter { it.enabled }
        if (enabled.isEmpty()) return ""
        return buildString {
            appendLine("[Installed Skills Index — Progressive Loading]")
            appendLine("Read the full SKILL.md from disk ONLY when relevant to the user's request:")
            enabled.forEach { skill ->
                val oneLine = skill.description.replace(Regex("[\\r\\n]+"), " ").trim().take(120)
                appendLine("- `${skill.id}`: $oneLine (path: `${skill.guestPath}`)")
            }
        }.trim()
    }

    /**
     * Matches trailing `/query` token in composer input (start of string or preceded by whitespace).
     * Never triggers on mid-word slashes like `foo/bar` or URLs.
     */
    fun matchSlashQuery(input: String, enabledSkills: List<SkillItem>): Pair<String, List<SkillItem>>? {
        if (enabledSkills.isEmpty() || input.isEmpty()) return null
        val match = SLASH_TOKEN_RE.find(input) ?: return null
        val token = match.groupValues[1]
        val query = token.removePrefix("/").lowercase(Locale.US)
        val filtered = enabledSkills.filter { s ->
            query.isEmpty() ||
                s.id.lowercase(Locale.US).contains(query) ||
                s.name.lowercase(Locale.US).contains(query) ||
                s.description.lowercase(Locale.US).contains(query)
        }
        return query to filtered
    }

    fun applySlashPick(input: String, skillId: String): String {
        val match = SLASH_TOKEN_RE.find(input) ?: return "$input /$skillId ".trimStart()
        val tokenStart = match.groups[1]?.range?.first ?: return input
        return input.substring(0, tokenStart) + "/$skillId "
    }

    fun detectReferencedSkills(prompt: String, enabledSkills: List<SkillItem>): List<SkillItem> {
        if (prompt.isBlank() || enabledSkills.isEmpty()) return emptyList()
        return enabledSkills.filter { s ->
            Regex("(?:^|\\s)/${Regex.escape(s.id)}(?![A-Za-z0-9_-])").containsMatchIn(prompt)
        }
    }

    fun buildRequestedSkillDirective(referenced: List<SkillItem>): String {
        if (referenced.isEmpty()) return ""
        return buildString {
            appendLine("[Explicitly Selected Skill(s)]")
            referenced.forEach { s ->
                appendLine("- Read and apply `${s.id}` from `${s.guestPath}`.")
            }
        }.trim()
    }

    fun buildGitHubImportShellCommand(rawUrl: String): Result<String> = runCatching {
        val trimmed = rawUrl.trim()
        val match = GITHUB_REPO_RE.matchEntire(trimmed)
            ?: error("Enter a valid GitHub repo URL: https://github.com/owner/repo")
        val owner = match.groupValues[1]
        val repo = match.groupValues[2]
        val safeUrl = "https://github.com/$owner/$repo.git"
        val repoSlug = normalizeSkillId(repo).ifBlank { "github-skill" }
        """
            set -euo pipefail
            TMP="/tmp/codegram_skill_${'$'}$"
            trap 'rm -rf "${'$'}TMP"' EXIT
            if ! command -v git >/dev/null 2>&1; then
              echo "CODEGRAM_SKILL_ERROR:git is not installed inside PRoot." >&2
              exit 1
            fi
            git clone --depth 1 "$safeUrl" "${'$'}TMP/repo"
            FOUND="$(find "${'$'}TMP/repo" -maxdepth 3 -iname 'SKILL.md' | head -n 1 || true)"
            if [ -z "${'$'}FOUND" ]; then
              echo "CODEGRAM_SKILL_ERROR:No SKILL.md found in repository." >&2
              exit 1
            fi
            SRC_DIR="$(dirname "${'$'}FOUND")"
            SKILL_ID="$(basename "${'$'}SRC_DIR" | tr '[:upper:]' '[:lower:]' | sed 's/[^a-z0-9_-]/-/g')"
            if [ "${'$'}SKILL_ID" = "repo" ] || [ -z "${'$'}SKILL_ID" ]; then
              SKILL_ID="$repoSlug"
            fi
            mkdir -p "$GUEST_SKILLS_ROOT"
            rm -rf "$GUEST_SKILLS_ROOT/${'$'}SKILL_ID"
            mkdir -p "$GUEST_SKILLS_ROOT/${'$'}SKILL_ID"
            cp -a "${'$'}SRC_DIR/." "$GUEST_SKILLS_ROOT/${'$'}SKILL_ID/"
            echo "CODEGRAM_SKILL_INSTALLED:${'$'}SKILL_ID"
        """.trimIndent()
    }

    fun parseMetadataMap(rawJson: String): MutableMap<String, SkillMetadata> {
        val map = mutableMapOf<String, SkillMetadata>()
        if (rawJson.isBlank()) return map
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()?.trim().orEmpty()
                val o = root.optJSONObject(id) ?: continue
                map[id] = SkillMetadata(
                    enabled = o.optBoolean("enabled", true),
                    source = o.optString("source", "local").ifBlank { "local" },
                    updatedAt = o.optLong("updatedAt", 0L)
                )
            }
        }
        return map
    }

    fun encodeMetadataMap(map: Map<String, SkillMetadata>): String {
        val root = JSONObject()
        map.forEach { (id, meta) ->
            root.put(
                id,
                JSONObject().apply {
                    put("enabled", meta.enabled)
                    put("source", meta.source)
                    put("updatedAt", meta.updatedAt)
                }
            )
        }
        return root.toString()
    }
}

class SkillsDiskManager(
    private val rootfsDir: File,
    private val settings: SettingsStore
) {
    val skillsRootHostDir: File
        get() = File(rootfsDir, "root/.codegram/skills")

    fun listSkills(): List<SkillItem> {
        val root = skillsRootHostDir
        if (!root.isDirectory) return emptyList()
        val metaMap = SkillsLogic.parseMetadataMap(settings.skillsMetadataJson)
        return root.listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val md = File(dir, "SKILL.md").takeIf { it.isFile }
                    ?: File(dir, "skill.md").takeIf { it.isFile }
                    ?: return@mapNotNull null
                val content = runCatching { md.readText(Charsets.UTF_8) }.getOrDefault("")
                val parsed = SkillFrontmatterParser.parse(content, dir.name)
                val meta = metaMap[dir.name] ?: SkillMetadata(
                    enabled = true,
                    source = "local",
                    updatedAt = md.lastModified()
                )
                SkillItem(
                    id = dir.name,
                    name = parsed.name,
                    description = parsed.description,
                    enabled = meta.enabled,
                    source = meta.source,
                    updatedAt = if (meta.updatedAt > 0L) meta.updatedAt else md.lastModified(),
                    guestPath = "${SkillsLogic.GUEST_SKILLS_ROOT}/${dir.name}/${md.name}",
                    hostPath = md.absolutePath
                )
            }
            .sortedBy { it.name.lowercase(Locale.US) }
    }

    fun readSkillMarkdown(skillId: String): String {
        val safeId = SkillsLogic.normalizeSkillId(skillId)
        if (safeId.isEmpty()) return ""
        val dir = File(skillsRootHostDir, safeId)
        val md = File(dir, "SKILL.md").takeIf { it.isFile }
            ?: File(dir, "skill.md").takeIf { it.isFile }
            ?: return ""
        return runCatching { md.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun setSkillEnabled(skillId: String, enabled: Boolean) {
        val metaMap = SkillsLogic.parseMetadataMap(settings.skillsMetadataJson)
        val prev = metaMap[skillId] ?: SkillMetadata()
        metaMap[skillId] = prev.copy(enabled = enabled, updatedAt = System.currentTimeMillis())
        settings.skillsMetadataJson = SkillsLogic.encodeMetadataMap(metaMap)
    }

    fun markSkillInstalled(skillId: String, source: String) {
        val metaMap = SkillsLogic.parseMetadataMap(settings.skillsMetadataJson)
        val prev = metaMap[skillId]
        metaMap[skillId] = SkillMetadata(
            enabled = prev?.enabled ?: true,
            source = source,
            updatedAt = System.currentTimeMillis()
        )
        settings.skillsMetadataJson = SkillsLogic.encodeMetadataMap(metaMap)
    }

    fun deleteSkill(skillId: String): Boolean {
        val safeId = SkillsLogic.normalizeSkillId(skillId)
        if (safeId.isEmpty()) return false
        val dir = File(skillsRootHostDir, safeId)
        val removed = if (dir.exists()) dir.deleteRecursively() else true
        val metaMap = SkillsLogic.parseMetadataMap(settings.skillsMetadataJson)
        metaMap.remove(safeId)
        settings.skillsMetadataJson = SkillsLogic.encodeMetadataMap(metaMap)
        return removed
    }

    fun importFromZipStream(input: InputStream, displayName: String): Result<List<String>> {
        val fallbackId = displayName.substringBeforeLast('.').ifBlank { "imported-skill" }
        val res = SkillsLogic.extractZipSkills(input, skillsRootHostDir, fallbackId)
        res.getOrNull()?.forEach { id -> markSkillInstalled(id, "zip") }
        return res
    }
}
