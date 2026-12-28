package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale

data class ParsedGitHubRepo(
    val owner: String,
    val repo: String,
    val canonicalCloneUrl: String,
    val displayUrl: String
)

enum class SecurityVerdict {
    SAFE_STDIO,
    MANUAL_REVIEW_REQUIRED,
    BLOCKED_HTTP_ONLY
}

data class ZeroPortScanResult(
    val verdict: SecurityVerdict,
    val findings: List<String>
)

data class CommandValidationResult(
    val allowed: Boolean,
    val reason: String = ""
)

data class TomlDocument(
    val root: Map<String, Any>,
    val tables: Map<String, Map<String, Any>>
) {
    fun table(name: String): Map<String, Any> = tables[name].orEmpty()
}

data class PluginInstallPlan(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val license: String,
    val runtime: String,
    val command: String,
    val args: List<String>,
    val entrypointSource: String,
    val installRequirements: List<String>,
    val requiresNodeInstall: Boolean,
    val pythonBuildBackendWarning: String,
    val verdict: SecurityVerdict,
    val securityFindings: List<String>,
    val discoveredSkillRelPaths: List<String>,
    val declaredTools: List<PluginToolSchema>,
    val envKeyHints: List<String>
)

/**
 * Strict HTTPS GitHub repository URL parser using java.net.URI (not regex-only).
 * Accepts strictly https://github.com/owner/repo with optional trailing "/" or ".git".
 */
object GitHubRepoUrlValidator {
    private val OWNER_RE = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
    private val REPO_RE = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val IP_LITERAL_RE = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    fun validate(rawInput: String): Result<ParsedGitHubRepo> = runCatching {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "Enter a GitHub repository URL." }
        require(trimmed.length <= 256) { "URL is too long." }
        require(trimmed.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            "URL contains whitespace or control characters."
        }
        require(!trimmed.contains('\\')) { "Backslashes are not allowed in repository URLs." }
        val lower = trimmed.lowercase(Locale.US)
        require(!lower.contains("%2f") && !lower.contains("%2e") && !lower.contains("%5c")) {
            "Encoded path characters are not allowed."
        }

        val uri = URI(trimmed)
        require(uri.scheme?.equals("https", ignoreCase = true) == true) {
            "Only https://github.com/owner/repo URLs are allowed."
        }
        require(uri.rawUserInfo == null && uri.userInfo == null) {
            "Credentials in repository URL are not allowed."
        }
        require(uri.port == -1) {
            "Custom ports are not allowed."
        }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "Query strings and fragments are not allowed."
        }
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        require(host == "github.com" && !IP_LITERAL_RE.matches(host)) {
            "Only github.com repositories are allowed."
        }

        val rawPath = uri.rawPath.orEmpty()
        require(rawPath.startsWith("/") && !rawPath.contains("//")) {
            "Invalid repository path."
        }
        val stripped = rawPath.removePrefix("/").removeSuffix("/")
        val segments = stripped.split('/')
        require(segments.size == 2) {
            "Use exact repository format: https://github.com/owner/repo"
        }
        val owner = segments[0]
        val repoRaw = segments[1]
        val repo = repoRaw.removeSuffix(".git")

        require(OWNER_RE.matches(owner)) { "Invalid GitHub owner '$owner'." }
        require(repo != "." && repo != ".." && !repo.contains("..") && REPO_RE.matches(repo)) {
            "Invalid GitHub repository name '$repoRaw'."
        }

        ParsedGitHubRepo(
            owner = owner,
            repo = repo,
            canonicalCloneUrl = "https://github.com/$owner/$repo.git",
            displayUrl = "https://github.com/$owner/$repo"
        )
    }

    fun buildShallowCloneCommand(repo: ParsedGitHubRepo, guestDestDir: String): List<String> = listOf(
        "git",
        "-c", "core.hooksPath=/dev/null",
        "-c", "core.symlinks=false",
        "-c", "protocol.allow=never",
        "-c", "protocol.https.allow=always",
        "clone",
        "--depth", "1",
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
 * Validates command + argument arrays directly (zero shell invocation).
 * Rejects interpreters with inline eval flags, path traversal, and unsafe flags.
 */
object CommandSafetyValidator {
    val APPROVED_RUNTIMES = setOf("node", "python3", "npx", "uvx")
    private val FORBIDDEN_EXECUTABLES = setOf(
        "sh", "bash", "dash", "zsh", "ash", "ksh", "fish",
        "cmd", "cmd.exe", "powershell", "pwsh",
        "env", "eval", "exec", "source", "xargs", "curl", "wget", "socat", "nc", "ncat"
    )
    private val FORBIDDEN_ARGS = setOf(
        "--allow-private-ips",
        "--transport=streamable-http",
        "--transport=sse",
        "--sse",
        "--ignore-scripts=false"
    )
    private val SHELL_FLAG_RE = Regex("^-.*[ce].*")

    fun validate(
        command: String,
        args: List<String>,
        canonicalPluginDir: File? = null
    ): CommandValidationResult {
        val cmd = command.trim()
        if (cmd.isEmpty()) return CommandValidationResult(false, "Command is empty.")
        if (hasControlChars(cmd) || args.any { hasControlChars(it) }) {
            return CommandValidationResult(false, "Control characters or newlines are forbidden in command/args.")
        }
        val baseName = cmd.substringAfterLast('/').lowercase(Locale.US)
        if (baseName in FORBIDDEN_EXECUTABLES) {
            return CommandValidationResult(false, "Forbidden executable '$cmd'.")
        }

        val isApprovedRuntime = cmd in APPROVED_RUNTIMES || cmd in IsolatedRuntimes.APPROVED_ISOLATED_BINARIES
        val isLocalCanonical = if (!isApprovedRuntime && canonicalPluginDir != null) {
            val candidate = File(canonicalPluginDir, cmd)
            val root = runCatching { canonicalPluginDir.canonicalPath }.getOrNull()
            val resolved = runCatching { candidate.canonicalPath }.getOrNull()
            root != null && resolved != null &&
                resolved.startsWith(root + File.separator) && candidate.isFile
        } else false

        if (!isApprovedRuntime && !isLocalCanonical) {
            return CommandValidationResult(
                false,
                "Executable '$cmd' is not an approved runtime (${APPROVED_RUNTIMES.joinToString()}) or canonical plugin path."
            )
        }

        // Reject shell/script inline evaluation and dangerous flags.
        var i = 0
        while (i < args.size) {
            val arg = args[i].trim()
            val lower = arg.lowercase(Locale.US)
            if (lower in FORBIDDEN_ARGS) {
                return CommandValidationResult(false, "Forbidden flag '$arg'.")
            }
            if ((lower == "--transport" || lower == "-t") && i + 1 < args.size) {
                val tv = args[i + 1].trim().lowercase(Locale.US)
                if (tv in setOf("http", "sse", "streamable-http", "websocket", "ws")) {
                    return CommandValidationResult(false, "HTTP/SSE transport '$tv' is blocked.")
                }
            }
            if (baseName in setOf("node", "nodejs") &&
                (lower == "-e" || lower == "--eval" || lower == "-p" || lower == "--print" || lower == "-r")
            ) {
                return CommandValidationResult(false, "Inline JS evaluation flag '$arg' is forbidden.")
            }
            if (baseName in setOf("python", "python3") && lower == "-c") {
                return CommandValidationResult(false, "Inline Python execution '-c' is forbidden.")
            }
            if (baseName in setOf("python", "python3") && lower == "-m" && i + 1 < args.size &&
                args[i + 1].trim().lowercase(Locale.US) == "http.server"
            ) {
                return CommandValidationResult(false, "HTTP listener module http.server is blocked.")
            }
            if (lower == "--port" || lower.startsWith("--port=") || lower == "--listen" || lower.startsWith("--listen=")) {
                return CommandValidationResult(false, "Listening port flag '$arg' is blocked.")
            }
            if (lower == "eval" || lower == "exec" || (baseName.endsWith("sh") && SHELL_FLAG_RE.matches(lower))) {
                return CommandValidationResult(false, "Shell execution argument '$arg' is forbidden.")
            }
            if (lower.contains("..")) {
                return CommandValidationResult(false, "Path traversal '..' is forbidden in args.")
            }
            if (lower.startsWith("http://localhost") || lower.startsWith("http://127.0.0.1") ||
                lower.startsWith("http://0.0.0.0") || lower.startsWith("https://localhost")
            ) {
                return CommandValidationResult(false, "Localhost endpoint '$arg' is blocked.")
            }
            i++
        }

        return CommandValidationResult(true)
    }

    private fun hasControlChars(s: String): Boolean =
        s.any { it.code < 0x20 || it.code == 0x7F }
}

/**
 * Static zero-port detector blocking HTTP/SSE/localhost listening MCP servers.
 * Note: actual runtime listener checks also run inside plugin_mcp_supervisor.py.
 */
object ZeroPortSecurityScanner {
    private const val MAX_SCANNED_FILES = 80
    private const val MAX_FILE_BYTES = 128 * 1024

    private val BLOCKED_CONFIG_KEYS = setOf("url", "serverurl", "sseurl", "endpoint", "port", "host", "listen")
    private val BLOCKED_TRANSPORT_VALUES = setOf("http", "https", "sse", "streamable-http", "streamable_http", "ws", "wss")
    private val HTTP_LISTENER_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("\\bhttp\\.createServer\\s*\\(") to "http.createServer listener detected",
        Regex("\\bhttps\\.createServer\\s*\\(") to "https.createServer listener detected",
        Regex("\\bnew\\s+ServerSocket\\s*\\(") to "ServerSocket listener detected",
        Regex("\\bSSEServerTransport\\b") to "SSE MCP transport detected",
        Regex("\\bStreamableHTTPServerTransport\\b") to "Streamable HTTP MCP transport detected",
        Regex("\\bstreamable-http\\b", RegexOption.IGNORE_CASE) to "streamable-http transport flag detected",
        Regex("\\bHTTPServer\\s*\\(") to "Python HTTPServer listener detected",
        Regex("\\bThreadingHTTPServer\\s*\\(") to "Python ThreadingHTTPServer listener detected",
        Regex("\\buvicorn\\.run\\s*\\(") to "uvicorn HTTP server detected",
        Regex("\\bapp\\.listen\\s*\\(") to "app.listen() socket binding detected",
        Regex("\\.run\\s*\\([^)]*transport\\s*=\\s*[\"'](?:sse|streamable-http|http)[\"']", RegexOption.IGNORE_CASE) to "HTTP/SSE server run() detected",
        Regex("https?://(?:127\\.0\\.0\\.1|localhost|0\\.0\\.0\\.0):\\d{2,5}", RegexOption.IGNORE_CASE) to "Localhost HTTP endpoint detected",
        Regex("--port(?:=|\\s+)\\d{2,5}") to "--port listener flag detected"
    )
    private val SCAN_EXTENSIONS = setOf("js", "mjs", "cjs", "ts", "py", "json", "toml")

    fun scanConfigObject(obj: JSONObject): ZeroPortScanResult {
        val findings = mutableListOf<String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next() ?: continue
            val key = rawKey.lowercase(Locale.US)
            val value = obj.opt(rawKey)
            if (key in BLOCKED_CONFIG_KEYS) {
                findings += "Blocked HTTP/endpoint config key '$rawKey'."
            }
            if (key == "transport" || key == "type") {
                val tv = value?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
                if (tv in BLOCKED_TRANSPORT_VALUES) {
                    findings += "Blocked non-stdio transport '$tv'."
                }
            }
            if (value is JSONObject) {
                findings += scanConfigObject(value).findings
            } else if (value is JSONArray) {
                for (idx in 0 until value.length()) {
                    val elem = value.opt(idx)
                    if (elem is JSONObject) {
                        findings += scanConfigObject(elem).findings
                    } else if (elem is String) {
                        val lower = elem.lowercase(Locale.US)
                        if (lower == "--port" || lower.startsWith("--port=") ||
                            lower == "--sse" || lower == "streamable-http" || lower == "--transport=sse"
                        ) {
                            findings += "Blocked HTTP/SSE arg '$elem'."
                        }
                    }
                }
            }
        }
        val unique = findings.distinct()
        return ZeroPortScanResult(
            verdict = if (unique.isEmpty()) SecurityVerdict.SAFE_STDIO else SecurityVerdict.BLOCKED_HTTP_ONLY,
            findings = unique
        )
    }

    fun scanText(content: String): ZeroPortScanResult {
        val findings = mutableListOf<String>()
        for ((regex, message) in HTTP_LISTENER_PATTERNS) {
            if (regex.containsMatchIn(content)) {
                findings += message
            }
        }
        val unique = findings.distinct()
        return ZeroPortScanResult(
            verdict = if (unique.isEmpty()) SecurityVerdict.SAFE_STDIO else SecurityVerdict.BLOCKED_HTTP_ONLY,
            findings = unique
        )
    }

    fun scanRepository(repoDir: File): ZeroPortScanResult {
        val rootCanonical = runCatching { repoDir.canonicalPath }.getOrNull()
            ?: return ZeroPortScanResult(SecurityVerdict.MANUAL_REVIEW_REQUIRED, listOf("Cannot resolve repository path."))
        val findings = mutableListOf<String>()
        var scanned = 0
        repoDir.walkTopDown()
            .onEnter { dir ->
                val name = dir.name
                name !in setOf(".git", "node_modules", "__pycache__", "test", "tests", "docs") &&
                    isInsideRoot(dir, rootCanonical)
            }
            .filter { it.isFile && it.extension.lowercase(Locale.US) in SCAN_EXTENSIONS }
            .forEach { file ->
                if (scanned >= MAX_SCANNED_FILES) return@forEach
                if (!isInsideRoot(file, rootCanonical)) {
                    findings += "Symlink or path escapes repository: ${file.name}"
                    return@forEach
                }
                if (file.length() > MAX_FILE_BYTES) return@forEach
                scanned++
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
                scanText(text).findings.forEach { f ->
                    findings += "${file.relativeTo(repoDir).path}: $f"
                }
            }
        val unique = findings.distinct().take(12)
        return ZeroPortScanResult(
            verdict = if (unique.isEmpty()) SecurityVerdict.SAFE_STDIO else SecurityVerdict.BLOCKED_HTTP_ONLY,
            findings = unique
        )
    }

    fun isInsideRoot(target: File, rootCanonical: String): Boolean {
        val resolved = runCatching { target.canonicalPath }.getOrNull() ?: return false
        return resolved == rootCanonical || resolved.startsWith(rootCanonical + File.separator)
    }
}

/**
 * Structured state-machine TOML parser supporting tables, arrays, inline tables,
 * basic/literal/multiline strings, booleans, numbers, and comments (no regex hacks).
 */
object TomlMiniParser {
    fun parse(input: String): Result<TomlDocument> = runCatching {
        val root = linkedMapOf<String, Any>()
        val tables = linkedMapOf<String, MutableMap<String, Any>>()
        var currentTable: MutableMap<String, Any> = root

        val lines = input.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = stripComment(lines[i]).trim()
            i++
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]") && !line.startsWith("[[")) {
                val tableName = line.substring(1, line.length - 1).trim()
                require(tableName.isNotEmpty() && !tableName.contains('\n')) { "Invalid TOML table header '[$tableName]'." }
                currentTable = tables.getOrPut(tableName) { linkedMapOf() }
                continue
            }
            if (line.startsWith("[[") && line.endsWith("]]")) {
                val tableName = line.substring(2, line.length - 2).trim()
                require(tableName.isNotEmpty()) { "Invalid TOML array-of-tables header." }
                currentTable = tables.getOrPut(tableName) { linkedMapOf() }
                continue
            }
            val eqIdx = findTopLevelEquals(line)
            require(eqIdx > 0) { "Malformed TOML line: $line" }
            val key = line.substring(0, eqIdx).trim().trim('"', '\'')
            require(key.isNotEmpty()) { "Empty TOML key in line: $line" }
            var rawVal = line.substring(eqIdx + 1).trim()

            // Collect multiline basic/literal strings or multiline arrays
            if ((rawVal.startsWith("\"\"\"") && !rawVal.substring(3).contains("\"\"\"")) ||
                (rawVal.startsWith("'''") && !rawVal.substring(3).contains("'''"))
            ) {
                val delim = rawVal.substring(0, 3)
                val buf = StringBuilder(rawVal)
                while (i < lines.size) {
                    buf.append('\n').append(lines[i])
                    if (lines[i].contains(delim)) {
                        i++
                        break
                    }
                    i++
                }
                rawVal = buf.toString()
            } else if (rawVal.startsWith("[") && bracketDepth(rawVal) > 0) {
                val buf = StringBuilder(rawVal)
                while (i < lines.size && bracketDepth(buf.toString()) > 0) {
                    buf.append('\n').append(stripComment(lines[i]))
                    i++
                }
                rawVal = buf.toString()
            }
            currentTable[key] = parseValue(rawVal.trim())
        }
        TomlDocument(root = root, tables = tables)
    }

    private fun parseValue(raw: String): Any {
        return when {
            raw.startsWith("\"\"\"") && raw.endsWith("\"\"\"") && raw.length >= 6 ->
                unescapeBasic(raw.substring(3, raw.length - 3))
            raw.startsWith("'''") && raw.endsWith("'''") && raw.length >= 6 ->
                raw.substring(3, raw.length - 3)
            raw.startsWith("\"") && raw.endsWith("\"") && raw.length >= 2 ->
                unescapeBasic(raw.substring(1, raw.length - 1))
            raw.startsWith("'") && raw.endsWith("'") && raw.length >= 2 ->
                raw.substring(1, raw.length - 1)
            raw == "true" -> true
            raw == "false" -> false
            raw.startsWith("[") && raw.endsWith("]") -> parseArray(raw.substring(1, raw.length - 1))
            raw.startsWith("{") && raw.endsWith("}") -> parseInlineTable(raw.substring(1, raw.length - 1))
            raw.toLongOrNull() != null -> raw.toLong()
            raw.toDoubleOrNull() != null -> raw.toDouble()
            else -> error("Unsupported TOML value: $raw")
        }
    }

    private fun parseArray(inner: String): List<Any> {
        val result = mutableListOf<Any>()
        for (part in splitTopLevel(inner, ',')) {
            val item = part.trim()
            if (item.isNotEmpty()) result += parseValue(item)
        }
        return result
    }

    private fun parseInlineTable(inner: String): Map<String, Any> {
        val map = linkedMapOf<String, Any>()
        for (part in splitTopLevel(inner, ',')) {
            val entry = part.trim()
            if (entry.isEmpty()) continue
            val eq = findTopLevelEquals(entry)
            require(eq > 0) { "Malformed TOML inline table entry: $entry" }
            val k = entry.substring(0, eq).trim().trim('"', '\'')
            val v = entry.substring(eq + 1).trim()
            map[k] = parseValue(v)
        }
        return map
    }

    private fun stripComment(line: String): String {
        var inBasic = false
        var inLiteral = false
        var escaped = false
        for (idx in line.indices) {
            val ch = line[idx]
            if (inBasic) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inBasic = false
            } else if (inLiteral) {
                if (ch == '\'') inLiteral = false
            } else {
                when (ch) {
                    '"' -> inBasic = true
                    '\'' -> inLiteral = true
                    '#' -> return line.substring(0, idx)
                }
            }
        }
        return line
    }

    private fun findTopLevelEquals(s: String): Int {
        var inBasic = false
        var inLiteral = false
        var escaped = false
        for (idx in s.indices) {
            val ch = s[idx]
            if (inBasic) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inBasic = false
            } else if (inLiteral) {
                if (ch == '\'') inLiteral = false
            } else {
                when (ch) {
                    '"' -> inBasic = true
                    '\'' -> inLiteral = true
                    '=' -> return idx
                }
            }
        }
        return -1
    }

    private fun bracketDepth(s: String): Int {
        var depth = 0
        var inBasic = false
        var inLiteral = false
        var escaped = false
        for (ch in s) {
            if (inBasic) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inBasic = false
            } else if (inLiteral) {
                if (ch == '\'') inLiteral = false
            } else {
                when (ch) {
                    '"' -> inBasic = true
                    '\'' -> inLiteral = true
                    '[' -> depth++
                    ']' -> depth--
                }
            }
        }
        return depth
    }

    private fun splitTopLevel(s: String, sep: Char): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var inBasic = false
        var inLiteral = false
        var escaped = false
        var bracket = 0
        var brace = 0
        for (ch in s) {
            if (inBasic) {
                cur.append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inBasic = false
                continue
            }
            if (inLiteral) {
                cur.append(ch)
                if (ch == '\'') inLiteral = false
                continue
            }
            when (ch) {
                '"' -> { inBasic = true; cur.append(ch) }
                '\'' -> { inLiteral = true; cur.append(ch) }
                '[' -> { bracket++; cur.append(ch) }
                ']' -> { bracket--; cur.append(ch) }
                '{' -> { brace++; cur.append(ch) }
                '}' -> { brace--; cur.append(ch) }
                sep -> if (bracket == 0 && brace == 0) {
                    parts += cur.toString()
                    cur.setLength(0)
                } else cur.append(ch)
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) parts += cur.toString()
        return parts
    }

    private fun unescapeBasic(s: String): String =
        s.replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
}

/**
 * Inspects a shallow-cloned GitHub repository WITHOUT executing any repository code.
 * Priority: 1. manifest.json -> 2. mcp.json -> 3. package.json -> 4. pyproject.toml
 */
object GitHubPluginAutoDetector {
    private val LIFECYCLE_SCRIPTS = setOf("preinstall", "install", "postinstall", "prepare", "prepublish", "preprepare")

    fun inspect(repoDir: File, repoFallbackName: String): Result<PluginInstallPlan> = runCatching {
        val rootCanonical = repoDir.canonicalPath
        require(repoDir.isDirectory) { "Cloned repository directory does not exist." }

        // Reject any symlink inside the repo that escapes the canonical repository root.
        val escapingSymlinks = findEscapingSymlinks(repoDir, rootCanonical)
        require(escapingSymlinks.isEmpty()) {
            "Blocked escaping symlink(s): ${escapingSymlinks.joinToString()}"
        }

        val discoveredSkills = discoverBundledSkills(repoDir, rootCanonical)
        val scan = ZeroPortSecurityScanner.scanRepository(repoDir)

        val manifestFile = File(repoDir, "manifest.json").takeIf { it.isFile }
        val mcpFile = File(repoDir, "mcp.json").takeIf { it.isFile }
        val packageFile = File(repoDir, "package.json").takeIf { it.isFile }
        val pyprojectFile = File(repoDir, "pyproject.toml").takeIf { it.isFile }

        val plan = when {
            manifestFile != null -> fromManifest(manifestFile, repoDir, scan, discoveredSkills)
            mcpFile != null -> fromMcpJson(mcpFile, repoFallbackName, repoDir, scan, discoveredSkills)
            packageFile != null -> fromPackageJson(packageFile, repoFallbackName, repoDir, scan, discoveredSkills)
            pyprojectFile != null -> fromPyProjectToml(pyprojectFile, repoFallbackName, repoDir, scan, discoveredSkills)
            else -> PluginInstallPlan(
                id = SkillsLogic.normalizeSkillId(repoFallbackName).ifBlank { "github-plugin" },
                name = repoFallbackName,
                version = "0.0.0",
                description = "No manifest.json, mcp.json, package.json, or pyproject.toml found.",
                license = "Unknown",
                runtime = "unknown",
                command = "",
                args = emptyList(),
                entrypointSource = "none",
                installRequirements = listOf("Manual configuration required"),
                requiresNodeInstall = false,
                pythonBuildBackendWarning = "",
                verdict = if (scan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY) SecurityVerdict.BLOCKED_HTTP_ONLY else SecurityVerdict.MANUAL_REVIEW_REQUIRED,
                securityFindings = scan.findings + "No recognized MCP entrypoint found.",
                discoveredSkillRelPaths = discoveredSkills,
                declaredTools = emptyList(),
                envKeyHints = emptyList()
            )
        }
        plan
    }

    private fun fromManifest(
        file: File,
        repoDir: File,
        repoScan: ZeroPortScanResult,
        skills: List<String>
    ): PluginInstallPlan {
        val raw = file.readText(Charsets.UTF_8)
        val obj = JSONObject(raw)
        val configScan = ZeroPortSecurityScanner.scanConfigObject(obj)
        val manifest = PluginManifestParser.parse(raw).getOrThrow()
        val entryFile = File(repoDir, manifest.entry)
        val entrySafe = entryFile.isFile && ZeroPortSecurityScanner.isInsideRoot(entryFile, repoDir.canonicalPath)
        val cmdCheck = CommandSafetyValidator.validate(manifest.runtime, listOf(manifest.entry), repoDir)
        val findings = (repoScan.findings + configScan.findings + buildList {
            if (!entrySafe) add("Entry file '${manifest.entry}' missing or escapes repo.")
            if (!cmdCheck.allowed) add(cmdCheck.reason)
        }).distinct()
        val verdict = when {
            configScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY ||
                repoScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY -> SecurityVerdict.BLOCKED_HTTP_ONLY
            !entrySafe || !cmdCheck.allowed -> SecurityVerdict.MANUAL_REVIEW_REQUIRED
            else -> SecurityVerdict.SAFE_STDIO
        }
        val license = obj.optString("license", "").ifBlank { "Unspecified" }
        val envHints = extractEnvKeys(obj.opt("env"))
        return PluginInstallPlan(
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            description = manifest.description,
            license = license,
            runtime = manifest.runtime,
            command = manifest.runtime,
            args = listOf("${PluginsLogic.GUEST_PLUGINS_ROOT}/${manifest.id}/${manifest.entry.trimStart('/')}"),
            entrypointSource = "manifest.json",
            installRequirements = if (manifest.runtime == "node" && File(repoDir, "package.json").isFile) {
                listOf("npm install --ignore-scripts --no-audit --no-fund (isolated)")
            } else listOf("Direct stdio launch (${manifest.runtime})"),
            requiresNodeInstall = manifest.runtime == "node" && File(repoDir, "package.json").isFile,
            pythonBuildBackendWarning = "",
            verdict = verdict,
            securityFindings = findings,
            discoveredSkillRelPaths = skills,
            declaredTools = manifest.mcpTools,
            envKeyHints = envHints
        )
    }

    private fun fromMcpJson(
        file: File,
        fallbackName: String,
        repoDir: File,
        repoScan: ZeroPortScanResult,
        skills: List<String>
    ): PluginInstallPlan {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val configScan = ZeroPortSecurityScanner.scanConfigObject(obj)
        val serversObj = obj.optJSONObject("mcpServers") ?: obj.optJSONObject("mcp")
        val (serverName, serverSpec) = when {
            serversObj != null && serversObj.length() == 1 -> {
                val k = serversObj.keys().next()
                k to (serversObj.optJSONObject(k) ?: JSONObject())
            }
            serversObj != null && serversObj.length() > 1 -> {
                return PluginInstallPlan(
                    id = SkillsLogic.normalizeSkillId(fallbackName),
                    name = fallbackName,
                    version = "0.0.0",
                    description = "Multiple servers declared in mcp.json; manual review required.",
                    license = "Unspecified",
                    runtime = "unknown",
                    command = "",
                    args = emptyList(),
                    entrypointSource = "mcp.json",
                    installRequirements = listOf("Choose a single stdio server entrypoint manually"),
                    requiresNodeInstall = false,
                    pythonBuildBackendWarning = "",
                    verdict = if (configScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY || repoScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY) {
                        SecurityVerdict.BLOCKED_HTTP_ONLY
                    } else SecurityVerdict.MANUAL_REVIEW_REQUIRED,
                    securityFindings = (configScan.findings + repoScan.findings + "Multiple entries in mcp.json require manual review.").distinct(),
                    discoveredSkillRelPaths = skills,
                    declaredTools = emptyList(),
                    envKeyHints = emptyList()
                )
            }
            else -> fallbackName to obj
        }

        val cmd = serverSpec.optString("command", "").trim()
        val argsArr = serverSpec.optJSONArray("args") ?: JSONArray()
        val args = (0 until argsArr.length()).mapNotNull { argsArr.optString(it, "").takeIf { s -> s.isNotEmpty() } }
        val cmdCheck = CommandSafetyValidator.validate(cmd, args, repoDir)
        val runtime = when (cmd) {
            "node", "npx" -> "node"
            "python3", "uvx" -> "python3"
            else -> "unknown"
        }
        val findings = (configScan.findings + repoScan.findings + buildList {
            if (!cmdCheck.allowed) add(cmdCheck.reason)
        }).distinct()
        val verdict = when {
            configScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY ||
                repoScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY -> SecurityVerdict.BLOCKED_HTTP_ONLY
            !cmdCheck.allowed || runtime == "unknown" -> SecurityVerdict.MANUAL_REVIEW_REQUIRED
            else -> SecurityVerdict.SAFE_STDIO
        }
        val id = SkillsLogic.normalizeSkillId(serverName).ifBlank { SkillsLogic.normalizeSkillId(fallbackName) }
        return PluginInstallPlan(
            id = id,
            name = serverName,
            version = obj.optString("version", "0.0.0").ifBlank { "0.0.0" },
            description = serverSpec.optString("description", "").ifBlank { "Detected from mcp.json" },
            license = obj.optString("license", "Unspecified").ifBlank { "Unspecified" },
            runtime = runtime,
            command = cmd,
            args = args,
            entrypointSource = "mcp.json",
            installRequirements = if (runtime == "node" && File(repoDir, "package.json").isFile) {
                listOf("npm install --ignore-scripts --no-audit --no-fund (isolated)")
            } else listOf("Direct stdio launch ($cmd)"),
            requiresNodeInstall = runtime == "node" && File(repoDir, "package.json").isFile,
            pythonBuildBackendWarning = "",
            verdict = verdict,
            securityFindings = findings,
            discoveredSkillRelPaths = skills,
            declaredTools = emptyList(),
            envKeyHints = extractEnvKeys(serverSpec.opt("env"))
        )
    }

    private fun fromPackageJson(
        file: File,
        fallbackName: String,
        repoDir: File,
        repoScan: ZeroPortScanResult,
        skills: List<String>
    ): PluginInstallPlan {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val name = obj.optString("name", fallbackName).ifBlank { fallbackName }
        val cleanId = SkillsLogic.normalizeSkillId(name.substringAfterLast('/'))
            .ifBlank { SkillsLogic.normalizeSkillId(fallbackName) }
        val version = obj.optString("version", "0.0.0").ifBlank { "0.0.0" }
        val desc = obj.optString("description", "").trim()
        val license = when (val lic = obj.opt("license")) {
            is String -> lic.ifBlank { "Unspecified" }
            is JSONObject -> lic.optString("type", "Unspecified")
            else -> "Unspecified"
        }
        val bin = obj.opt("bin")
        val entryCandidate = when (bin) {
            is String -> bin.trim()
            is JSONObject -> if (bin.length() == 1) bin.optString(bin.keys().next(), "").trim() else ""
            else -> obj.optString("main", "").trim()
        }
        val scriptsObj = obj.optJSONObject("scripts")
        val lifecycleFound = mutableListOf<String>()
        scriptsObj?.keys()?.forEach { k ->
            if (k in LIFECYCLE_SCRIPTS) lifecycleFound += k
        }

        val entrySafe = entryCandidate.isNotEmpty() &&
            SkillsLogic.isSafeZipEntryPath(entryCandidate) &&
            !entryCandidate.startsWith("/") &&
            File(repoDir, entryCandidate).let {
                it.isFile && ZeroPortSecurityScanner.isInsideRoot(it, repoDir.canonicalPath)
            }
        val ambiguousBin = bin is JSONObject && bin.length() > 1
        val cmdCheck = if (entrySafe) {
            CommandSafetyValidator.validate("node", listOf(entryCandidate), repoDir)
        } else {
            CommandValidationResult(false, "No unambiguous Node entrypoint found in package.json.")
        }

        val findings = (repoScan.findings + buildList {
            if (lifecycleFound.isNotEmpty()) {
                add("Ignored lifecycle script(s): ${lifecycleFound.joinToString()} (never auto-executed).")
            }
            if (ambiguousBin) add("Multiple 'bin' entries in package.json require manual selection.")
            if (!cmdCheck.allowed) add(cmdCheck.reason)
        }).distinct()

        val verdict = when {
            repoScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY -> SecurityVerdict.BLOCKED_HTTP_ONLY
            ambiguousBin || !entrySafe || !cmdCheck.allowed -> SecurityVerdict.MANUAL_REVIEW_REQUIRED
            else -> SecurityVerdict.SAFE_STDIO
        }

        return PluginInstallPlan(
            id = cleanId,
            name = name,
            version = version,
            description = desc,
            license = license,
            runtime = "node",
            command = if (entrySafe) "node" else "",
            args = if (entrySafe) listOf("${PluginsLogic.GUEST_PLUGINS_ROOT}/$cleanId/${entryCandidate.removePrefix("./").trimStart('/')}") else emptyList(),
            entrypointSource = "package.json",
            installRequirements = listOf(
                "npm install --ignore-scripts --no-audit --no-fund (isolated; lifecycle scripts disabled)"
            ),
            requiresNodeInstall = true,
            pythonBuildBackendWarning = "",
            verdict = verdict,
            securityFindings = findings,
            discoveredSkillRelPaths = skills,
            declaredTools = emptyList(),
            envKeyHints = emptyList()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun fromPyProjectToml(
        file: File,
        fallbackName: String,
        repoDir: File,
        repoScan: ZeroPortScanResult,
        skills: List<String>
    ): PluginInstallPlan {
        val doc = TomlMiniParser.parse(file.readText(Charsets.UTF_8)).getOrThrow()
        val proj = doc.table("project")
        val scripts = doc.table("project.scripts")
        val buildSys = doc.table("build-system")

        val name = (proj["name"] as? String).orEmpty().ifBlank { fallbackName }
        val cleanId = SkillsLogic.normalizeSkillId(name).ifBlank { SkillsLogic.normalizeSkillId(fallbackName) }
        val version = (proj["version"] as? String).orEmpty().ifBlank { "0.0.0" }
        val desc = (proj["description"] as? String).orEmpty()
        val license = when (val l = proj["license"]) {
            is String -> l.ifBlank { "Unspecified" }
            is Map<*, *> -> (l["text"] as? String).orEmpty().ifBlank { "Unspecified" }
            else -> "Unspecified"
        }
        val reqPy = (proj["requires-python"] as? String).orEmpty()
        val buildBackend = (buildSys["build-backend"] as? String).orEmpty()
        val buildBackendWarning = if (buildBackend.isNotEmpty()) {
            "Untrusted Python build backend '$buildBackend' requires explicit user review before installation."
        } else ""

        val findings = (repoScan.findings + buildList {
            if (buildBackendWarning.isNotEmpty()) add(buildBackendWarning)
            if (scripts.size != 1) add("pyproject.toml defines ${scripts.size} [project.scripts] entrypoints; manual review required.")
        }).distinct()

        val reqs = buildList {
            if (reqPy.isNotEmpty()) add("Python $reqPy")
            if (buildBackendWarning.isNotEmpty()) add("Review build backend: $buildBackend")
            add("Isolated Python install requires explicit confirmation")
        }

        val verdict = when {
            repoScan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY -> SecurityVerdict.BLOCKED_HTTP_ONLY
            else -> SecurityVerdict.MANUAL_REVIEW_REQUIRED
        }
        val scriptEntry = if (scripts.size == 1) scripts.entries.first().key else ""

        return PluginInstallPlan(
            id = cleanId,
            name = name,
            version = version,
            description = desc,
            license = license,
            runtime = "python3",
            command = if (scriptEntry.isNotEmpty()) "python3" else "",
            args = emptyList(),
            entrypointSource = "pyproject.toml",
            installRequirements = reqs,
            requiresNodeInstall = false,
            pythonBuildBackendWarning = buildBackendWarning,
            verdict = verdict,
            securityFindings = findings,
            discoveredSkillRelPaths = skills,
            declaredTools = emptyList(),
            envKeyHints = emptyList()
        )
    }

    private fun extractEnvKeys(rawEnv: Any?): List<String> = when (rawEnv) {
        is JSONObject -> rawEnv.keys().asSequence().filter { !it.isNullOrBlank() }.toList().sorted()
        is JSONArray -> (0 until rawEnv.length()).mapNotNull { i ->
            val item = rawEnv.opt(i)
            when (item) {
                is JSONObject -> item.optString("name", "").takeIf { it.isNotBlank() }
                is String -> item.substringBefore('=').takeIf { it.isNotBlank() }
                else -> null
            }
        }.distinct().sorted()
        else -> emptyList()
    }

    private fun findEscapingSymlinks(repoDir: File, rootCanonical: String): List<String> {
        val bad = mutableListOf<String>()
        repoDir.walkTopDown()
            .onEnter { dir -> dir.name != ".git" }
            .forEach { file ->
                if (!ZeroPortSecurityScanner.isInsideRoot(file, rootCanonical)) {
                    bad += file.name
                }
            }
        return bad.distinct().take(10)
    }

    private fun discoverBundledSkills(repoDir: File, rootCanonical: String): List<String> {
        val skillsDir = File(repoDir, "skills")
        if (!skillsDir.isDirectory || !ZeroPortSecurityScanner.isInsideRoot(skillsDir, rootCanonical)) {
            return emptyList()
        }
        return skillsDir.walkTopDown()
            .maxDepth(4)
            .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
            .filter { ZeroPortSecurityScanner.isInsideRoot(it, rootCanonical) }
            .mapNotNull { md -> md.parentFile?.relativeTo(repoDir)?.path?.replace('\\', '/') }
            .distinct()
            .take(20)
            .toList()
    }
}
