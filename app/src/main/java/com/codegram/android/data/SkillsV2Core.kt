package com.codegram.android.data

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

sealed interface GitHubSkillTarget {
    val owner: String
    val repo: String
    val displayUrl: String

    data class Repo(
        override val owner: String,
        override val repo: String,
        val canonicalCloneUrl: String,
        override val displayUrl: String
    ) : GitHubSkillTarget

    data class SingleFile(
        override val owner: String,
        override val repo: String,
        val ref: String,
        val filePath: String,
        val rawUrl: String,
        override val displayUrl: String,
        val isBlobUrl: Boolean
    ) : GitHubSkillTarget
}

data class SkillValidationReport(
    val name: String,
    val description: String,
    val hasFrontmatter: Boolean,
    val hasValidName: Boolean,
    val hasValidDescription: Boolean,
    val approxTokens: Int,
    val warnings: List<String>,
    val errors: List<String>
) {
    val isValid: Boolean get() = errors.isEmpty()
}

data class DiscoveredSkillEntry(
    val suggestedId: String,
    val name: String,
    val description: String,
    val relativePath: String, // e.g. "skills/foo/SKILL.md"
    val relativeDir: String,  // e.g. "skills/foo" (or "" for repo root)
    val hasScripts: Boolean,
    val hasReferences: Boolean,
    val contentHash: String
)

enum class SkillConflictAction {
    SKIP,
    REPLACE,
    RENAME
}

data class SkillConflictCandidate(
    val incomingId: String,
    val incomingName: String,
    val existing: SkillItem,
    val relativePath: String = "",
    val incomingMarkdown: String = "",
    val incomingHash: String = ""
)

enum class SkillUpdateStatus {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    LOCAL_EDITS_WITH_UPDATE,
    UNKNOWN
}

data class SkillBundleFileEntry(
    val relativePath: String,
    val category: String, // "reference" | "script" | "other"
    val sizeBytes: Long
)

/**
 * Strict HTTPS GitHub URI parser using java.net.URI (not regex-only).
 * Supports:
 *  - https://github.com/owner/repo (optional "/" or ".git")
 *  - https://github.com/owner/repo/blob/<ref>/<path>/SKILL.md
 *  - https://raw.githubusercontent.com/<owner>/<repo>/<ref>/<path>/SKILL.md
 */
object GitHubSkillUrlParser {
    private val OWNER_RE = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
    private val REPO_RE = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val REF_RE = Regex("^[A-Za-z0-9._/-]{1,120}$")
    private val IP_LITERAL_RE = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    fun parse(rawInput: String): Result<GitHubSkillTarget> = runCatching {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "Enter a GitHub repository or SKILL.md URL." }
        require(trimmed.length <= 512) { "URL is too long." }
        require(trimmed.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            "URL contains whitespace or control characters."
        }
        require(!trimmed.contains('\\')) { "Backslashes are not allowed in URLs." }
        val lower = trimmed.lowercase(Locale.US)
        require(!lower.contains("%2f") && !lower.contains("%2e") && !lower.contains("%5c")) {
            "Encoded path traversal characters are not allowed."
        }

        val uri = URI(trimmed)
        require(uri.scheme?.equals("https", ignoreCase = true) == true) {
            "Only https:// GitHub URLs are allowed."
        }
        require(uri.rawUserInfo == null && uri.userInfo == null) {
            "Credentials in URL are not allowed."
        }
        require(uri.port == -1) { "Custom ports are not allowed." }
        require(uri.rawFragment == null) { "URL fragments are not allowed." }
        require(uri.rawQuery == null) { "Query strings are not allowed." }

        val host = uri.host?.lowercase(Locale.US).orEmpty()
        require(!IP_LITERAL_RE.matches(host)) { "IP addresses are not allowed." }
        val rawPath = uri.rawPath.orEmpty()
        require(rawPath.startsWith("/") && !rawPath.contains("//")) { "Invalid URL path." }

        val segments = rawPath.removePrefix("/").removeSuffix("/").split('/')
        require(segments.none { it == "." || it == ".." || it.isEmpty() }) {
            "Path traversal segments are not allowed."
        }

        when (host) {
            "github.com" -> parseGitHubCom(segments, trimmed)
            "raw.githubusercontent.com" -> parseRawGitHub(segments, trimmed)
            else -> error("Only github.com and raw.githubusercontent.com URLs are allowed.")
        }
    }

    private fun parseGitHubCom(segments: List<String>, displayUrl: String): GitHubSkillTarget {
        require(segments.size >= 2) { "Use https://github.com/owner/repo or a /blob/.../SKILL.md URL." }
        val owner = segments[0]
        require(OWNER_RE.matches(owner)) { "Invalid GitHub owner '$owner'." }

        if (segments.size == 2) {
            val repo = segments[1].removeSuffix(".git")
            require(repo != "." && repo != ".." && !repo.contains("..") && REPO_RE.matches(repo)) {
                "Invalid repository name '${segments[1]}'."
            }
            return GitHubSkillTarget.Repo(
                owner = owner,
                repo = repo,
                canonicalCloneUrl = "https://github.com/$owner/$repo.git",
                displayUrl = "https://github.com/$owner/$repo"
            )
        }

        // Direct single SKILL.md blob URL: /owner/repo/blob/<ref>/<path...>/SKILL.md
        val repo = segments[1]
        require(REPO_RE.matches(repo) && !repo.contains("..")) { "Invalid repository name '$repo'." }
        require(segments.size >= 5 && segments[2] == "blob") {
            "For subdirectories or files, use a /blob/<branch>/.../SKILL.md URL."
        }
        val ref = segments[3]
        require(REF_RE.matches(ref) && !ref.contains("..")) { "Invalid git ref '$ref'." }
        val filePath = segments.drop(4).joinToString("/")
        require(filePath.lowercase(Locale.US).endsWith("skill.md")) {
            "Single-file URL must point to a SKILL.md file."
        }
        require(SkillsLogic.isSafeZipEntryPath(filePath)) { "Unsafe file path '$filePath'." }

        return GitHubSkillTarget.SingleFile(
            owner = owner,
            repo = repo,
            ref = ref,
            filePath = filePath,
            rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$ref/$filePath",
            displayUrl = displayUrl,
            isBlobUrl = true
        )
    }

    private fun parseRawGitHub(segments: List<String>, displayUrl: String): GitHubSkillTarget {
        // /owner/repo/<ref>/<path...>/SKILL.md
        require(segments.size >= 4) { "Invalid raw.githubusercontent.com SKILL.md URL." }
        val owner = segments[0]
        val repo = segments[1]
        val ref = segments[2]
        require(OWNER_RE.matches(owner)) { "Invalid GitHub owner '$owner'." }
        require(REPO_RE.matches(repo) && !repo.contains("..")) { "Invalid repository name '$repo'." }
        require(REF_RE.matches(ref) && !ref.contains("..")) { "Invalid git ref '$ref'." }
        val filePath = segments.drop(3).joinToString("/")
        require(filePath.lowercase(Locale.US).endsWith("skill.md")) {
            "raw.githubusercontent.com URL must point to a SKILL.md file."
        }
        require(SkillsLogic.isSafeZipEntryPath(filePath)) { "Unsafe file path '$filePath'." }

        return GitHubSkillTarget.SingleFile(
            owner = owner,
            repo = repo,
            ref = ref,
            filePath = filePath,
            rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$ref/$filePath",
            displayUrl = displayUrl,
            isBlobUrl = false
        )
    }

    fun buildShallowCloneCommand(repo: GitHubSkillTarget.Repo, guestDestDir: String): List<String> = listOf(
        "git",
        "-c", "core.hooksPath=/dev/null",
        "-c", "core.symlinks=false",
        "-c", "protocol.allow=never",
        "-c", "protocol.https.allow=always",
        "clone",
        "--depth", "1",
        "--no-tags",
        "--no-recurse-submodules",
        "--single-branch",
        repo.canonicalCloneUrl,
        guestDestDir
    )

    fun nonInteractiveGitEnv(): Map<String, String> = mapOf(
        "GIT_TERMINAL_PROMPT" to "0",
        "GIT_LFS_SKIP_SMUDGE" to "1",
        "GIT_CONFIG_NOSYSTEM" to "1",
        "GIT_ASKPASS" to "/bin/false",
        "SSH_ASKPASS" to "/bin/false"
    )
}

/**
 * Real YAML frontmatter parser & validator supporting single-line, quoted, and multiline
 * (`|`, `|-`, `>`, `>-`, indented continuation) fields + deterministic token estimate.
 */
object SkillYamlValidator {
    const val OVERSIZED_TOKEN_WARNING_THRESHOLD = 5_000
    private val SLUG_RE = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return ((text.length + 3) / 4).coerceAtLeast(1)
    }

    fun validate(markdown: String, fallbackId: String = ""): SkillValidationReport {
        val clean = markdown.replace("\r\n", "\n").removePrefix("\uFEFF")
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()

        var hasFrontmatter = false
        var fmName = ""
        var fmDesc = ""
        var body = clean

        if (clean.startsWith("---\n")) {
            val endIdx = clean.indexOf("\n---", startIndex = 4)
            if (endIdx > 4) {
                hasFrontmatter = true
                val fmBlock = clean.substring(4, endIdx)
                body = clean.substring(endIdx + 4).trimStart('\n', ' ')
                val fields = parseYamlMapping(fmBlock)
                fmName = fields["name"].orEmpty().trim()
                fmDesc = fields["description"].orEmpty().trim().replace(Regex("\\s+"), " ")
            } else {
                errors += "Unclosed YAML frontmatter fence ('---')."
            }
        } else {
            warnings += "Missing YAML frontmatter ('---' with name and description)."
        }

        val bodyLines = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("```") }
        val heading = bodyLines.firstOrNull { it.startsWith("#") }?.trimStart('#', ' ')?.trim().orEmpty()
        val firstPara = bodyLines.firstOrNull {
            !it.startsWith("#") && !it.startsWith("---") && !it.startsWith("<!--")
        }.orEmpty()

        val hasValidName = fmName.isNotEmpty()
        val hasValidDesc = fmDesc.isNotEmpty()

        if (!hasValidName) {
            warnings += "Frontmatter is missing 'name'."
        } else if (!SLUG_RE.matches(fmName) && fmName.contains(' ')) {
            // Allow human-readable names while noting slug style is recommended.
            warnings += "Name '$fmName' uses spaces/uppercase; lowercase hyphenated slug is recommended."
        }
        if (!hasValidDesc) {
            warnings += "Frontmatter is missing 'description'."
        } else if (fmDesc.length > 300) {
            warnings += "Description is long (${fmDesc.length} chars); concise 1-sentence descriptions work best."
        }
        if (body.isBlank()) {
            errors += "SKILL.md instruction body is empty."
        }

        val tokens = estimateTokens(clean)
        if (tokens > OVERSIZED_TOKEN_WARNING_THRESHOLD) {
            warnings += "Large skill (~$tokens tokens > $OVERSIZED_TOKEN_WARNING_THRESHOLD). Consider trimming or moving details into references/."
        }

        val resolvedName = fmName.ifBlank { heading }.ifBlank { fallbackId }.take(64)
        val resolvedDesc = fmDesc.ifBlank { firstPara }.ifBlank { "Custom SKILL.md instruction" }
            .replace(Regex("\\s+"), " ")
            .take(180)

        return SkillValidationReport(
            name = resolvedName,
            description = resolvedDesc,
            hasFrontmatter = hasFrontmatter,
            hasValidName = hasValidName,
            hasValidDescription = hasValidDesc,
            approxTokens = tokens,
            warnings = warnings.distinct(),
            errors = errors.distinct()
        )
    }

    private fun parseYamlMapping(block: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val lines = block.lines()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                i++
                continue
            }
            val colon = raw.indexOf(':')
            if (colon <= 0 || raw[0].isWhitespace()) {
                i++
                continue
            }
            val key = raw.substring(0, colon).trim().lowercase(Locale.US)
            val after = raw.substring(colon + 1).trim()
            if (after in setOf("|", "|-", "|+", ">", ">-", ">+")) {
                val folded = after.startsWith(">")
                val buf = mutableListOf<String>()
                var j = i + 1
                while (j < lines.size) {
                    val cont = lines[j]
                    if (cont.isBlank()) {
                        buf += ""
                        j++
                        continue
                    }
                    if (!cont[0].isWhitespace()) break
                    buf += cont.trim()
                    j++
                }
                val joined = if (folded) {
                    buf.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                } else {
                    buf.joinToString("\n").trim()
                }
                map[key] = joined
                i = j
            } else if (after.isEmpty()) {
                // Indented plain continuation
                val buf = mutableListOf<String>()
                var j = i + 1
                while (j < lines.size && lines[j].startsWith(" ") && lines[j].isNotBlank()) {
                    buf += lines[j].trim()
                    j++
                }
                map[key] = buf.joinToString(" ").trim()
                i = j
            } else {
                var value = stripQuotes(after)
                // Handle plain multiline continuation after single-line value
                val unquoted = !(after.startsWith("\"") && after.endsWith("\"")) &&
                    !(after.startsWith("'") && after.endsWith("'"))
                var j = i + 1
                if (unquoted) {
                    val extra = mutableListOf<String>()
                    while (j < lines.size && lines[j].startsWith(" ") && lines[j].isNotBlank()) {
                        extra += lines[j].trim()
                        j++
                    }
                    if (extra.isNotEmpty()) {
                        value = (listOf(value) + extra).joinToString(" ").trim()
                    }
                }
                map[key] = value
                i = j
            }
        }
        return map
    }

    private fun stripQuotes(raw: String): String {
        val t = raw.trim()
        return when {
            t.length >= 2 && t.startsWith("\"") && t.endsWith("\"") ->
                t.substring(1, t.length - 1).replace("\\\"", "\"").replace("\\n", " ")
            t.length >= 2 && t.startsWith("'") && t.endsWith("'") ->
                t.substring(1, t.length - 1).replace("''", "'")
            else -> t
        }
    }
}

/**
 * Memory-safe scanner for multi-skill GitHub repos (including 3,967+ skill repos).
 * Reads only the leading 4 KB header of each SKILL.md while indexing (zero giant RAM loads),
 * skips .git/node_modules and test/eval fixtures unless explicitly under skills/,
 * and enforces canonical path confinement against escaping symlinks.
 */
object MultiSkillRepoScanner {
    const val LARGE_REPO_UNSELECTED_THRESHOLD = 10
    private const val HEADER_READ_BYTES = 4096
    private const val MAX_SCAN_DEPTH = 6
    private val SKIP_DIRS_ALWAYS = setOf(".git", "node_modules", "__pycache__", ".venv", "dist", "build")
    private val SKIP_FIXTURE_DIRS = setOf("test", "tests", "__tests__", "eval", "evals", "fixture", "fixtures")

    fun scan(repoDir: File, repoFallbackName: String): Result<List<DiscoveredSkillEntry>> = runCatching {
        require(repoDir.isDirectory) { "Cloned repository directory does not exist." }
        val rootCanonical = repoDir.canonicalPath
        val entries = mutableListOf<DiscoveredSkillEntry>()
        val seenIds = mutableMapOf<String, Int>()

        repoDir.walkTopDown()
            .maxDepth(MAX_SCAN_DEPTH)
            .onEnter { dir ->
                if (!isInsideRoot(dir, rootCanonical)) return@onEnter false
                val name = dir.name.lowercase(Locale.US)
                if (name in SKIP_DIRS_ALWAYS) return@onEnter false
                if (name in SKIP_FIXTURE_DIRS) {
                    val rel = dir.relativeTo(repoDir).path.replace('\\', '/').lowercase(Locale.US)
                    val insideSkills = rel == "skills" || rel.startsWith("skills/") || rel.contains("/skills/")
                    if (!insideSkills) return@onEnter false
                }
                true
            }
            .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
            .forEach { md ->
                if (!isInsideRoot(md, rootCanonical)) return@forEach
                val parent = md.parentFile ?: return@forEach
                if (!isInsideRoot(parent, rootCanonical)) return@forEach
                val relPath = md.relativeTo(repoDir).path.replace('\\', '/')
                val relDir = if (parent.canonicalPath == rootCanonical) "" else parent.relativeTo(repoDir).path.replace('\\', '/')

                val headerText = readLeadingUtf8(md, HEADER_READ_BYTES)
                val fallbackRaw = if (relDir.isEmpty()) repoFallbackName else parent.name
                val report = SkillYamlValidator.validate(headerText, fallbackRaw)
                val baseId = SkillsLogic.normalizeSkillId(fallbackRaw)
                    .ifBlank { SkillsLogic.normalizeSkillId(report.name) }
                    .ifBlank { "skill" }
                val count = seenIds.getOrDefault(baseId, 0)
                seenIds[baseId] = count + 1
                val uniqueId = if (count == 0) baseId else SkillsLogic.normalizeSkillId("$baseId-${count + 1}")

                val hasScripts = File(parent, "scripts").let {
                    it.isDirectory && isInsideRoot(it, rootCanonical) && (it.listFiles()?.isNotEmpty() == true)
                }
                val hasRefs = File(parent, "references").let {
                    it.isDirectory && isInsideRoot(it, rootCanonical) && (it.listFiles()?.isNotEmpty() == true)
                }
                val hash = SkillHashUtil.sha256File(md)

                entries += DiscoveredSkillEntry(
                    suggestedId = uniqueId,
                    name = report.name,
                    description = report.description.replace(Regex("[\\r\\n]+"), " ").take(120),
                    relativePath = relPath,
                    relativeDir = relDir,
                    hasScripts = hasScripts,
                    hasReferences = hasRefs,
                    contentHash = hash
                )
            }

        entries.sortedBy { it.suggestedId.lowercase(Locale.US) }
    }

    /**
     * Defaults to UNSELECTED when a repo has > 10 skills so 4 GB RAM devices never
     * accidentally install or inject thousands of skills at once.
     */
    fun defaultSelectedIds(candidates: List<DiscoveredSkillEntry>): Set<String> =
        if (candidates.size > LARGE_REPO_UNSELECTED_THRESHOLD) {
            emptySet()
        } else {
            candidates.map { it.suggestedId }.toSet()
        }

    fun isInsideRoot(target: File, rootCanonical: String): Boolean {
        val resolved = runCatching { target.canonicalPath }.getOrNull() ?: return false
        return resolved == rootCanonical || resolved.startsWith(rootCanonical + File.separator)
    }

    private fun readLeadingUtf8(file: File, maxBytes: Int): String = runCatching {
        file.inputStream().use { inp ->
            val buf = ByteArray(maxBytes)
            val n = inp.read(buf)
            if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
        }
    }.getOrDefault("")
}

object SkillHashUtil {
    fun sha256Text(text: String): String =
        sha256Bytes(text.toByteArray(Charsets.UTF_8))

    fun sha256Bytes(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun sha256File(file: File): String = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(8192)
            var n = inp.read(buf)
            while (n > 0) {
                md.update(buf, 0, n)
                n = inp.read(buf)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
}

object SkillConflictResolver {
    fun findUniqueSlug(baseId: String, existingIds: Set<String>): String {
        val norm = SkillsLogic.normalizeSkillId(baseId).ifBlank { "skill" }
        if (norm !in existingIds) return norm
        var i = 2
        while (i < 10_000) {
            val suffix = "-$i"
            val candidate = norm.take(48 - suffix.length).trimEnd('-', '_') + suffix
            if (candidate !in existingIds) return candidate
            i++
        }
        return "${norm.take(36)}-${System.currentTimeMillis() % 100000}"
    }

    fun evaluateUpdate(
        installed: SkillItem,
        remoteCommitSha: String,
        remoteContentHash: String
    ): SkillUpdateStatus {
        val shaMatch = installed.sourceRef.isNotBlank() &&
            remoteCommitSha.isNotBlank() &&
            installed.sourceRef.equals(remoteCommitSha, ignoreCase = true)
        val hashMatch = installed.contentHash.isNotBlank() &&
            remoteContentHash.isNotBlank() &&
            installed.contentHash.equals(remoteContentHash, ignoreCase = true)
        return when {
            hashMatch || shaMatch -> SkillUpdateStatus.UP_TO_DATE
            remoteContentHash.isBlank() && remoteCommitSha.isBlank() -> SkillUpdateStatus.UNKNOWN
            installed.isLocallyEdited -> SkillUpdateStatus.LOCAL_EDITS_WITH_UPDATE
            else -> SkillUpdateStatus.UPDATE_AVAILABLE
        }
    }
}
