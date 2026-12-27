package com.codegram.android.data

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

data class GitHubAccountDisplay(
    val title: String,
    val subtitlePrefix: String,
    val statusWord: String = "Connected",
    val initials: String = "GH"
)

/**
 * Pure unit-testable display formatter ensuring displayName and @login are NEVER duplicated.
 */
object GitHubAccountDisplayFormatter {
    fun format(profile: GitHubProfile?): GitHubAccountDisplay {
        val rawName = profile?.name?.trim().orEmpty()
        val rawLogin = profile?.login?.trim()?.removePrefix("@").orEmpty()
        val title = when {
            rawName.isNotBlank() -> rawName
            rawLogin.isNotBlank() -> rawLogin
            else -> "GitHub"
        }
        val isDuplicate = rawName.isBlank() ||
            rawLogin.isBlank() ||
            rawName.equals(rawLogin, ignoreCase = true) ||
            rawName.equals("@$rawLogin", ignoreCase = true)
        val subtitlePrefix = if (!isDuplicate) "@$rawLogin" else "GitHub"
        val initials = title
            .split(Regex("[\\s._-]+"))
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "GH" }
            .take(2)
        return GitHubAccountDisplay(
            title = title,
            subtitlePrefix = subtitlePrefix,
            statusWord = "Connected",
            initials = initials
        )
    }
}

data class GitHubProfile(
    val login: String = "",
    val name: String = "",
    val email: String = "",
    val avatarUrl: String = ""
) {
    val displayName: String
        get() = name.ifBlank { login.ifBlank { "GitHub User" } }

    val handle: String
        get() = if (login.isNotBlank()) "@$login" else ""

    fun serialize(): String = JSONObject().apply {
        put("login", login)
        put("name", name)
        put("email", email)
        put("avatar_url", avatarUrl)
    }.toString()

    companion object {
        fun deserialize(json: String): GitHubProfile? {
            if (json.isBlank()) return null
            return runCatching {
                val o = JSONObject(json)
                val login = o.optString("login", "").trim()
                val name = o.optString("name", "").trim()
                if (login.isBlank() && name.isBlank()) return@runCatching null
                GitHubProfile(
                    login = login,
                    name = name,
                    email = o.optString("email", "").trim(),
                    avatarUrl = o.optString("avatar_url", "").trim()
                )
            }.getOrNull()
        }
    }
}

sealed interface GitHubPollResult {
    data object Pending : GitHubPollResult
    data class SlowDown(val nextIntervalSec: Int) : GitHubPollResult
    data class Authorized(val accessToken: String) : GitHubPollResult
    data object Expired : GitHubPollResult
    data object Denied : GitHubPollResult
    data class Failed(val message: String) : GitHubPollResult
}

enum class GitHubAuthPhase {
    DISCONNECTED,
    REQUESTING,
    WAITING_FOR_USER,
    CONNECTED,
    ERROR
}

data class GitHubAuthUiState(
    val phase: GitHubAuthPhase = GitHubAuthPhase.DISCONNECTED,
    val challenge: DeviceAuthChallenge? = null,
    val secondsRemaining: Int = 0,
    val profile: GitHubProfile? = null,
    val errorMessage: String = "",
    val statusMessage: String = ""
)

/**
 * Zero-backend GitHub OAuth Device Flow manager (`github.com/login/device`).
 * Public OAuth App Client ID only — zero client secret, zero backend, zero localhost ports.
 */
object GitHubDeviceAuthManager {
    const val DEFAULT_CLIENT_ID = "Ov23linfrrBmcK9iivW5"
    const val DEFAULT_SCOPE = "repo delete_repo workflow read:user"
    const val DEFAULT_VERIFICATION_URI = "https://github.com/login/device"
    const val MSG_EXPIRED = "Code expired \u2014 tap to generate a new code"
    const val MSG_DENIED = "Authorization cancelled"
    const val MSG_WAITING = "Waiting for GitHub authorization\u2026"

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    // --- Network Calls (run on Dispatchers.IO) ---

    fun requestDeviceCode(clientId: String = DEFAULT_CLIENT_ID): Result<DeviceAuthChallenge> = runCatching {
        val cleanId = clientId.trim().ifBlank { DEFAULT_CLIENT_ID }
        val form = FormBody.Builder()
            .add("client_id", cleanId)
            .add("scope", DEFAULT_SCOPE)
            .build()
        val req = Request.Builder()
            .url("https://github.com/login/device/code")
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GitHub returned HTTP ${resp.code}")
            parseDeviceCodeJson(body)
        }
    }

    fun pollAccessToken(
        clientId: String,
        deviceCode: String,
        currentIntervalSec: Int
    ): GitHubPollResult {
        return runCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId.trim().ifBlank { DEFAULT_CLIENT_ID })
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
                if (!resp.isSuccessful) {
                    GitHubPollResult.Failed("GitHub returned HTTP ${resp.code}")
                } else {
                    parsePollResponse(body, currentIntervalSec)
                }
            }
        }.getOrElse { err ->
            GitHubPollResult.Failed(err.message ?: "Network error while polling GitHub")
        }
    }

    fun fetchUserProfile(accessToken: String): Result<GitHubProfile> = runCatching {
        val cleanToken = accessToken.trim()
        require(cleanToken.isNotEmpty()) { "Missing GitHub access token" }
        val req = Request.Builder()
            .url("https://api.github.com/user")
            .header("Authorization", "Bearer $cleanToken")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
            .build()
        val profile = http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GitHub profile fetch failed (HTTP ${resp.code})")
            parseUserProfileJson(body)
        }
        if (profile.email.isNotBlank()) return@runCatching profile

        // Fallback: fetch /user/emails when profile email is private/null
        val fallbackEmail = runCatching {
            val emailReq = Request.Builder()
                .url("https://api.github.com/user/emails")
                .header("Authorization", "Bearer $cleanToken")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CodeGram-Android")
                .build()
            http.newCall(emailReq).execute().use { resp ->
                if (!resp.isSuccessful) "" else parsePrimaryEmailJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault("")

        profile.copy(email = fallbackEmail)
    }

    // --- Pure JVM Unit-Testable Parsers & Formatters ---

    fun parseDeviceCodeJson(rawJson: String): DeviceAuthChallenge {
        val json = JSONObject(rawJson)
        val err = json.optString("error_description").ifBlank { json.optString("error") }
        if (err.isNotBlank()) error(err)
        val deviceCode = json.getString("device_code")
        val userCode = formatUserCode(json.getString("user_code"))
        return DeviceAuthChallenge(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = json.optString("verification_uri", DEFAULT_VERIFICATION_URI).ifBlank { DEFAULT_VERIFICATION_URI },
            intervalSec = json.optInt("interval", 5).coerceAtLeast(5),
            expiresInSec = json.optInt("expires_in", 900).coerceAtLeast(60)
        )
    }

    fun parsePollResponse(rawJson: String, currentIntervalSec: Int): GitHubPollResult {
        val json = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return GitHubPollResult.Failed("Invalid JSON response from GitHub")
        val token = json.optString("access_token", "").trim()
        if (token.isNotEmpty()) {
            return GitHubPollResult.Authorized(token)
        }
        return when (json.optString("error", "").trim().lowercase(Locale.US)) {
            "authorization_pending" -> GitHubPollResult.Pending
            "slow_down" -> {
                val serverInterval = json.optInt("interval", 0)
                val next = maxOf(serverInterval, currentIntervalSec.coerceAtLeast(5) + 5)
                GitHubPollResult.SlowDown(next)
            }
            "expired_token" -> GitHubPollResult.Expired
            "access_denied" -> GitHubPollResult.Denied
            else -> {
                val desc = json.optString("error_description").ifBlank { json.optString("error") }
                GitHubPollResult.Failed(desc.ifBlank { "GitHub authorization failed" })
            }
        }
    }

    fun parseUserProfileJson(rawJson: String, fallbackEmail: String = ""): GitHubProfile {
        val o = JSONObject(rawJson)
        val login = o.optString("login", "").trim()
        val rawName = if (o.isNull("name")) "" else o.optString("name", "").trim()
        val rawEmail = if (o.isNull("email")) "" else o.optString("email", "").trim()
        val avatar = if (o.isNull("avatar_url")) "" else o.optString("avatar_url", "").trim()
        return GitHubProfile(
            login = login,
            name = rawName.ifBlank { login },
            email = rawEmail.ifBlank { fallbackEmail.trim() },
            avatarUrl = avatar
        )
    }

    fun parsePrimaryEmailJson(rawJson: String): String {
        if (rawJson.isBlank()) return ""
        return runCatching {
            val arr = JSONArray(rawJson)
            var verifiedFallback = ""
            var firstFallback = ""
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val email = item.optString("email", "").trim()
                if (email.isEmpty()) continue
                if (firstFallback.isEmpty()) firstFallback = email
                val primary = item.optBoolean("primary", false)
                val verified = item.optBoolean("verified", false)
                if (primary && verified) return@runCatching email
                if (verified && verifiedFallback.isEmpty()) verifiedFallback = email
            }
            verifiedFallback.ifBlank { firstFallback }
        }.getOrDefault("")
    }

    fun formatUserCode(raw: String): String =
        raw.trim().uppercase(Locale.US)

    fun formatCountdown(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val m = safe / 60
        val s = safe % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    // --- PRoot Linux Git Credential Sync & Wipe (NEVER logs token) ---

    fun buildGitCredentialsContent(accessToken: String): String {
        val clean = accessToken.trim()
        if (clean.isEmpty()) return ""
        return "https://x-access-token:$clean@github.com\n"
    }

    fun buildUpdatedGitConfigContent(
        existingContent: String,
        userName: String,
        userEmail: String
    ): String {
        val filteredLines = mutableListOf<String>()
        var skipSection = false
        for (line in existingContent.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                val header = trimmed.lowercase(Locale.US)
                skipSection = (header == "[credential]" || header == "[user]")
                if (skipSection) continue
            }
            if (!skipSection) {
                filteredLines += line
            }
        }
        while (filteredLines.isNotEmpty() && filteredLines.last().isBlank()) {
            filteredLines.removeAt(filteredLines.lastIndex)
        }
        val sb = StringBuilder()
        if (filteredLines.isNotEmpty()) {
            sb.append(filteredLines.joinToString("\n")).append("\n\n")
        }
        sb.append("[credential]\n")
        sb.append("\thelper = store\n")
        val cleanName = userName.trim()
        val cleanEmail = userEmail.trim()
        if (cleanName.isNotEmpty() || cleanEmail.isNotEmpty()) {
            sb.append("[user]\n")
            if (cleanName.isNotEmpty()) sb.append("\tname = ").append(cleanName).append("\n")
            if (cleanEmail.isNotEmpty()) sb.append("\temail = ").append(cleanEmail).append("\n")
        }
        return sb.toString()
    }

    /**
     * Writes `https://x-access-token:<token>@github.com` to PRoot `$HOME/.git-credentials`
     * with owner-only `chmod 600` permissions and updates `$HOME/.gitconfig` so `git clone`,
     * `git pull`, and `git push` (including private repos) work immediately in Terminal and `agy`.
     */
    fun syncCredentialsToPRoot(
        rootfsDir: File,
        accessToken: String,
        profile: GitHubProfile?
    ): Boolean {
        val content = buildGitCredentialsContent(accessToken)
        if (content.isEmpty()) return false
        return runCatching {
            val rootHome = File(rootfsDir, "root").apply { mkdirs() }
            val credsFile = File(rootHome, ".git-credentials")
            credsFile.writeText(content, Charsets.UTF_8)
            // Enforce chmod 600 cleanly
            runCatching { android.system.Os.chmod(credsFile.absolutePath, 0b110_000_000) }
                .onFailure {
                    credsFile.setReadable(false, false)
                    credsFile.setWritable(false, false)
                    credsFile.setReadable(true, true)
                    credsFile.setWritable(true, true)
                }

            val gitConfigFile = File(rootHome, ".gitconfig")
            val existingCfg = if (gitConfigFile.isFile) gitConfigFile.readText(Charsets.UTF_8) else ""
            val updatedCfg = buildUpdatedGitConfigContent(
                existingContent = existingCfg,
                userName = profile?.displayName.orEmpty(),
                userEmail = profile?.email.orEmpty()
            )
            gitConfigFile.writeText(updatedCfg, Charsets.UTF_8)

            // Keep GitHub CLI (`gh`) synced with the exact same live token (chmod 600).
            val ghDir = File(rootHome, ".config/gh").apply { mkdirs() }
            val ghHostsFile = File(ghDir, "hosts.yml")
            val login = profile?.login?.ifBlank { "x-access-token" } ?: "x-access-token"
            val cleanTok = accessToken.trim()
            val hostsYaml = buildString {
                appendLine("github.com:")
                appendLine("    oauth_token: $cleanTok")
                appendLine("    user: $login")
                appendLine("    git_protocol: https")
            }
            ghHostsFile.writeText(hostsYaml, Charsets.UTF_8)
            runCatching { android.system.Os.chmod(ghHostsFile.absolutePath, 0b110_000_000) }
                .onFailure {
                    ghHostsFile.setReadable(false, false)
                    ghHostsFile.setWritable(false, false)
                    ghHostsFile.setReadable(true, true)
                    ghHostsFile.setWritable(true, true)
                }
            true
        }.getOrDefault(false)
    }

    /**
     * Cleanly wipes PRoot `$HOME/.git-credentials` and `gh/hosts.yml` on Disconnect / Sign Out.
     * Never touches repositories, projects, or chat history.
     */
    fun wipeCredentialsFromPRoot(rootfsDir: File): Boolean {
        return runCatching {
            val credsFile = File(rootfsDir, "root/.git-credentials")
            if (credsFile.exists()) credsFile.delete()
            val ghHostsFile = File(rootfsDir, "root/.config/gh/hosts.yml")
            if (ghHostsFile.exists()) ghHostsFile.delete()
            true
        }.getOrDefault(false)
    }
}
