package com.codegram.android.data

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

data class GitHubRepo(
    val id: Long,
    val name: String,
    val fullName: String,
    val defaultBranch: String,
    val isPrivate: Boolean,
    val cloneUrl: String,
    val updatedAt: String
)

data class WorkflowRun(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val headSha: String,
    val headBranch: String,
    val durationSec: Long,
    val htmlUrl: String
)

data class GitStatusEntry(
    val code: String,
    val path: String
)

data class GitBranchInfo(
    val name: String,
    val isCurrent: Boolean,
    val isDefault: Boolean
)

data class LocalProjectInfo(
    val name: String,
    val guestPath: String,
    val repoSlug: String,
    val defaultBranch: String = "main",
    val isGitRepo: Boolean = false
)

data class DeviceAuthChallenge(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val intervalSec: Int,
    val expiresInSec: Int
)

data class McpServerEntry(
    val name: String,
    val command: String,
    val enabled: Boolean,
    val configPath: String,
    val transport: String = "stdio",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap()
)

/**
 * Direct GitHub REST API client (zero backend, zero Firebase, zero GitHub MCP).
 * Includes pure JSON and git output parsers that are fully unit-testable.
 */
object GitHubRestClient {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun requestDeviceCode(clientId: String): Result<DeviceAuthChallenge> = runCatching {
        val cleanId = clientId.trim()
        require(cleanId.isNotEmpty()) { "Enter a GitHub OAuth App Client ID first." }
        val form = FormBody.Builder()
            .add("client_id", cleanId)
            .add("scope", "repo delete_repo workflow read:user")
            .build()
        val req = Request.Builder()
            .url("https://github.com/login/device/code")
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GitHub returned HTTP ${resp.code}")
            val json = JSONObject(body)
            val err = json.optString("error_description").ifBlank { json.optString("error") }
            if (err.isNotBlank()) error(err)
            DeviceAuthChallenge(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                intervalSec = json.optInt("interval", 5).coerceAtLeast(5),
                expiresInSec = json.optInt("expires_in", 900)
            )
        }
    }

    fun pollDeviceToken(clientId: String, deviceCode: String): Result<String?> = runCatching {
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        val req = Request.Builder()
            .url("https://github.com/login/oauth/access_token")
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GitHub returned HTTP ${resp.code}")
            val json = JSONObject(body)
            val token = json.optString("access_token")
            if (token.isNotBlank()) return@use token
            val err = json.optString("error")
            if (err == "authorization_pending" || err == "slow_down") return@use null
            error(json.optString("error_description").ifBlank { err.ifBlank { "Authorization failed" } })
        }
    }

    fun fetchAuthenticatedLogin(token: String): Result<String> = runCatching {
        val clean = GitHubTokenResolver.sanitizeToken(token)
        require(clean.isNotEmpty()) { "GitHub token missing (HTTP 401)" }
        val fastClient = http.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("https://api.github.com/user")
            .header("Authorization", "Bearer $clean")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "CodeGram-Android")
            .build()
        fastClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GitHub auth check failed (HTTP ${resp.code})")
            val json = JSONObject(body)
            json.optString("name").ifBlank { json.optString("login") }
        }
    }

    fun fetchUserRepos(token: String): Result<List<GitHubRepo>> = runCatching {
        val clean = GitHubTokenResolver.sanitizeToken(token)
        require(clean.isNotEmpty()) { "GitHub session expired (HTTP 401)" }
        val req = Request.Builder()
            .url("https://api.github.com/user/repos?sort=updated&per_page=100")
            .header("Authorization", "Bearer $clean")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "CodeGram-Android")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Failed to list repos (HTTP ${resp.code})")
            parseReposJson(body)
        }
    }

    /** Creates a real GitHub repository via REST API (POST /user/repos) with `auto_init = true`. */
    fun createRepo(
        token: String,
        name: String,
        description: String = "",
        isPrivate: Boolean = true,
        autoInit: Boolean = true
    ): Result<GitHubRepo> = runCatching {
        val cleanToken = GitHubTokenResolver.sanitizeToken(token)
        require(cleanToken.isNotEmpty()) { "GitHub session expired (HTTP 401)" }
        val cleanName = name.trim().replace(Regex("[^A-Za-z0-9._-]"), "-")
        require(cleanName.isNotEmpty()) { "Enter a valid repository name." }

        val payload = JSONObject()
            .put("name", cleanName)
            .put("description", description.trim())
            .put("private", isPrivate)
            .put("auto_init", autoInit)
            .toString()

        val reqBody = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url("https://api.github.com/user/repos")
            .header("Authorization", "Bearer $cleanToken")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "CodeGram-Android")
            .post(reqBody)
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = when (resp.code) {
                    401 -> "GitHub session expired (HTTP 401)"
                    422 -> "Repository name already exists or is invalid (HTTP 422)."
                    else -> runCatching { JSONObject(body).optString("message") }.getOrDefault("")
                }
                error(msg.ifBlank { "GitHub returned HTTP ${resp.code}" })
            }
            val o = JSONObject(body)
            val fullName = o.optString("full_name")
            GitHubRepo(
                id = o.optLong("id", 0L),
                name = o.optString("name", cleanName),
                fullName = fullName,
                defaultBranch = o.optString("default_branch", "main").ifBlank { "main" },
                isPrivate = o.optBoolean("private", isPrivate),
                cloneUrl = o.optString("clone_url", "https://github.com/$fullName.git"),
                updatedAt = o.optString("updated_at", "")
            )
        }
    }

    class MissingDeleteScopeException(message: String) : IllegalStateException(message)

    /**
     * Deletes a real GitHub repository via REST API (`DELETE /repos/{owner}/{repo}`).
     * Throws [MissingDeleteScopeException] on HTTP 403 / missing `delete_repo` scope so
     * the UI can offer a clean 1-tap Upgrade GitHub Permissions (Reconnect) card.
     */
    fun deleteRepo(token: String, ownerRepo: String): Result<Unit> = runCatching {
        val cleanToken = GitHubTokenResolver.sanitizeToken(token)
        require(cleanToken.isNotEmpty()) { "GitHub session expired (HTTP 401)" }
        val cleanSlug = ownerRepo.trim().trim('/')
        require(cleanSlug.contains("/")) { "Invalid repository slug: $ownerRepo" }

        val req = Request.Builder()
            .url("https://api.github.com/repos/$cleanSlug")
            .header("Authorization", "Bearer $cleanToken")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "CodeGram-Android")
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.isSuccessful || resp.code == 204) return@use Unit
            if (resp.code == 403) {
                throw MissingDeleteScopeException(
                    "GitHub token is missing the delete_repo permission. Reconnect GitHub to upgrade permissions."
                )
            }
            val msg = when (resp.code) {
                401 -> "GitHub session expired (HTTP 401)"
                404 -> "Repository $cleanSlug not found or already deleted (HTTP 404)."
                else -> runCatching { JSONObject(body).optString("message") }.getOrDefault("")
            }
            error(msg.ifBlank { "GitHub delete returned HTTP ${resp.code}" })
        }
    }

    fun fetchActionsRuns(token: String, ownerRepo: String): Result<List<WorkflowRun>> = runCatching {
        val cleanSlug = ownerRepo.trim().trim('/')
        require(cleanSlug.contains("/")) { "Invalid repository slug: $ownerRepo" }
        val builder = Request.Builder()
            .url("https://api.github.com/repos/$cleanSlug/actions/runs?per_page=10")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
        if (token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${token.trim()}")
        }
        http.newCall(builder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Actions API returned HTTP ${resp.code}")
            parseWorkflowRunsJson(body)
        }
    }

    // --- Pure Unit-Testable Parsers ---

    fun parseReposJson(rawJson: String): List<GitHubRepo> {
        val arr = JSONArray(rawJson)
        val out = ArrayList<GitHubRepo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val fullName = o.optString("full_name")
            if (fullName.isBlank()) continue
            out += GitHubRepo(
                id = o.optLong("id", i.toLong()),
                name = o.optString("name", fullName.substringAfter('/')),
                fullName = fullName,
                defaultBranch = o.optString("default_branch", "main").ifBlank { "main" },
                isPrivate = o.optBoolean("private", false),
                cloneUrl = o.optString("clone_url", "https://github.com/$fullName.git"),
                updatedAt = o.optString("updated_at", "")
            )
        }
        return out
    }

    fun filterRepos(repos: List<GitHubRepo>, query: String): List<GitHubRepo> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return repos
        return repos.filter {
            it.fullName.lowercase().contains(q) || it.name.lowercase().contains(q)
        }
    }

    fun parseWorkflowRunsJson(rawJson: String): List<WorkflowRun> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("workflow_runs") ?: return emptyList()
        val out = ArrayList<WorkflowRun>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val startStr = o.optString("run_started_at").ifBlank { o.optString("created_at") }
            val endStr = o.optString("updated_at")
            val duration = runCatching {
                val s = Instant.parse(startStr).epochSecond
                val e = Instant.parse(endStr).epochSecond
                (e - s).coerceAtLeast(0L)
            }.getOrDefault(0L)
            out += WorkflowRun(
                id = o.optLong("id", 0L),
                name = o.optString("name", "Workflow"),
                status = o.optString("status", "unknown"),
                conclusion = o.optString("conclusion", ""),
                headSha = o.optString("head_sha", "").take(7),
                headBranch = o.optString("head_branch", ""),
                durationSec = duration,
                htmlUrl = o.optString("html_url", "")
            )
        }
        return out
    }

    fun parseGitStatusShort(output: String): List<GitStatusEntry> {
        return output.lines()
            .filter { it.length >= 4 && !it.startsWith("fatal:") }
            .map { line ->
                val code = line.substring(0, 2).trim().ifBlank { "M" }
                val path = line.substring(3).trim().substringAfter(" -> ")
                GitStatusEntry(code = code, path = path)
            }
            .filter { it.path.isNotBlank() }
    }

    fun parseBranches(rawOutput: String, defaultBranch: String = "main"): List<GitBranchInfo> {
        val current = rawOutput.lines().firstOrNull { it.startsWith("*") }
            ?.removePrefix("*")?.trim().orEmpty()
        val seen = linkedSetOf<String>()
        val results = mutableListOf<GitBranchInfo>()
        rawOutput.lines().forEach { raw ->
            val trimmed = raw.trim().removePrefix("*").trim()
            if (trimmed.isBlank() || trimmed.contains("->") || trimmed.startsWith("fatal:")) return@forEach
            val clean = trimmed.removePrefix("remotes/origin/")
            if (clean == "HEAD" || clean.isBlank()) return@forEach
            if (seen.add(clean)) {
                results += GitBranchInfo(
                    name = clean,
                    isCurrent = clean == current,
                    isDefault = clean == defaultBranch
                )
            }
        }
        return results.sortedWith(
            compareByDescending<GitBranchInfo> { it.isCurrent }
                .thenByDescending { it.isDefault }
                .thenBy { it.name.lowercase() }
        )
    }

    fun extractRepoSlugFromRemote(remoteUrl: String): String {
        val trimmed = remoteUrl.trim().removeSuffix(".git")
        val regex = Regex("github\\.com[:/]([^/]+/[^/\\s]+)$", RegexOption.IGNORE_CASE)
        return regex.find(trimmed)?.groupValues?.getOrNull(1).orEmpty()
    }

    /**
     * Parses local CLI MCP JSON config (supports "mcpServers" or "mcp" schema)
     * strictly excluding any GitHub MCP entries.
     */
    fun parseMcpConfig(rawJson: String, configPath: String): List<McpServerEntry> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(rawJson)
            val servers = root.optJSONObject("mcpServers") ?: root.optJSONObject("mcp") ?: return@runCatching emptyList()
            val out = mutableListOf<McpServerEntry>()
            val keys = servers.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                if (name.lowercase().contains("github")) continue
                val obj = servers.optJSONObject(name) ?: continue
                val url = obj.optString("url", "")
                val cmd = obj.optString("command", url)
                val transport = obj.optString("type", obj.optString("transport", if (url.isNotBlank()) "streamable-http" else "stdio"))
                val argsArr = obj.optJSONArray("args")
                val argsList = if (argsArr != null) List(argsArr.length()) { i -> argsArr.optString(i) }.filter { it.isNotEmpty() } else emptyList()
                val envObj = obj.optJSONObject("env")
                val envMap = linkedMapOf<String, String>()
                if (envObj != null) {
                    val ek = envObj.keys()
                    while (ek.hasNext()) {
                        val k = ek.next()
                        envMap[k] = envObj.optString(k, "")
                    }
                }
                val headersObj = obj.optJSONObject("headers")
                val headersMap = linkedMapOf<String, String>()
                if (headersObj != null) {
                    val hk = headersObj.keys()
                    while (hk.hasNext()) {
                        val k = hk.next()
                        headersMap[k] = headersObj.optString(k, "")
                    }
                }
                val disabled = obj.optBoolean("disabled", false)
                val enabled = if (obj.has("enabled")) obj.optBoolean("enabled", true) else !disabled
                out += McpServerEntry(
                    name = name,
                    command = cmd,
                    enabled = enabled,
                    configPath = configPath,
                    transport = transport,
                    args = argsList,
                    env = envMap,
                    headers = headersMap
                )
            }
            out.sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun upsertMcpServerInJson(rawJson: String, entry: McpServerEntry): String {
        val cleanName = entry.name.trim()
        require(cleanName.isNotEmpty() && !cleanName.lowercase().contains("github")) {
            "Provide a valid non-GitHub MCP server name."
        }
        val root = if (rawJson.isBlank()) JSONObject() else runCatching { JSONObject(rawJson) }.getOrDefault(JSONObject())
        val containerKey = if (root.has("mcp")) "mcp" else "mcpServers"
        val servers = root.optJSONObject(containerKey) ?: JSONObject().also { root.put(containerKey, it) }
        val obj = JSONObject()
        if (entry.transport == "sse" || entry.transport == "streamable-http" || entry.command.startsWith("http://") || entry.command.startsWith("https://")) {
            obj.put("type", if (entry.transport == "sse") "sse" else "streamable-http")
            obj.put("url", entry.command.trim())
            if (entry.headers.isNotEmpty()) {
                obj.put("headers", JSONObject(entry.headers))
            }
        } else {
            obj.put("type", "stdio")
            obj.put("command", entry.command.trim())
            obj.put("args", JSONArray(entry.args))
            if (entry.env.isNotEmpty()) {
                obj.put("env", JSONObject(entry.env))
            }
        }
        obj.put("disabled", !entry.enabled)
        servers.put(cleanName, obj)
        return root.toString(2)
    }

    fun deleteMcpServerFromJson(rawJson: String, serverName: String): String {
        if (rawJson.isBlank()) return rawJson
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return rawJson
        val containerKey = if (root.has("mcpServers")) "mcpServers" else if (root.has("mcp")) "mcp" else return rawJson
        root.optJSONObject(containerKey)?.remove(serverName)
        return root.toString(2)
    }

    fun toggleMcpServerInJson(rawJson: String, serverName: String, enabled: Boolean): String {
        if (serverName.lowercase().contains("github")) return rawJson
        val root = if (rawJson.isBlank()) JSONObject() else JSONObject(rawJson)
        val containerKey = if (root.has("mcpServers")) "mcpServers" else if (root.has("mcp")) "mcp" else "mcpServers"
        val servers = root.optJSONObject(containerKey) ?: return rawJson
        val target = servers.optJSONObject(serverName) ?: return rawJson
        target.put("disabled", !enabled)
        if (target.has("enabled")) target.put("enabled", enabled)
        return root.toString(2)
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "0s"
        val mins = seconds / 60L
        val secs = seconds % 60L
        return if (mins > 0L) "${mins}m ${secs}s" else "${secs}s"
    }
}
