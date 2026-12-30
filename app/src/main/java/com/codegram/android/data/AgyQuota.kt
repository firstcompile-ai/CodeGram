package com.codegram.android.data

import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Exact dynamic quota health thresholds shared by BOTH the Weekly Hero Ring
 * and the Daily 5-Hour progress bar + status badges:
 * - Green (#10B981): remainingPct > 40 (41%–100%, "Healthy")
 * - Yellow (#F59E0B): remainingPct in 21..40 (21%–40%, "Moderate")
 * - Red (#EF4444): remainingPct <= 20 (0%–20%, "Low")
 */
enum class QuotaHealth(val label: String, val colorHex: Long) {
    HEALTHY("Healthy", 0xFF10B981L),
    MODERATE("Moderate", 0xFFF59E0BL),
    LOW("Low", 0xFFEF4444L);

    companion object {
        fun fromRemainingPercent(remainingPct: Int): QuotaHealth = when {
            remainingPct > 40 -> HEALTHY
            remainingPct >= 21 -> MODERATE
            else -> LOW
        }
    }
}

enum class AgyQuotaSource {
    LIVE,
    CACHED,
    SIGNED_OUT,
    OFFLINE,
    ERROR
}

data class AgyQuotaBucket(
    val id: String,
    val name: String,
    val window: String,
    val remainingFraction: Double,
    val remainingPercent: Int,
    val resetTimeIso: String
) {
    val health: QuotaHealth
        get() = QuotaHealth.fromRemainingPercent(remainingPercent)
}

data class AgyQuotaSnapshot(
    val groupName: String = "",
    val groupDescription: String = "",
    val weekly: AgyQuotaBucket? = null,
    val fiveHour: AgyQuotaBucket? = null,
    val fetchedAtMs: Long = 0L,
    val source: AgyQuotaSource = AgyQuotaSource.ERROR,
    val errorMessage: String = ""
) {
    val hasQuotaData: Boolean
        get() = weekly != null || fiveHour != null
}

data class FormattedResetTime(
    val countdown: String,
    val localTime: String,
    val combined: String
)

data class AgyAccountInfo(
    val email: String = "",
    val authMethod: String = "",
    val isSignedIn: Boolean = false
) {
    val displayTitle: String
        get() = email.ifBlank { if (isSignedIn) "Antigravity account" else "Not signed in" }

    val displaySubtitle: String
        get() = when {
            !isSignedIn -> "Sign in to sync live quota"
            authMethod.contains("oauth", ignoreCase = true) || authMethod.contains("google", ignoreCase = true) ->
                "Antigravity CLI \u00B7 Google OAuth"
            authMethod.contains("api", ignoreCase = true) ->
                "Antigravity CLI \u00B7 API key"
            else -> "Antigravity CLI \u00B7 Signed in"
        }

    val avatarInitial: String
        get() = email.trim().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
}

/**
 * Pure JVM parser & formatter for `agy usage --json`.
 * Zero Android dependencies so every branch is 100% unit-testable on the JVM.
 */
object AgyQuotaParser {
    /**
     * Reads ONLY non-secret account metadata (`id_token_email`, `auth_method`) from
     * `antigravity-oauth-token-unified`. NEVER reads, returns, or logs any token value.
     */
    fun parseAccountInfoFromJson(rawJson: String): AgyAccountInfo? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val email = obj.optString("id_token_email", "").trim()
                .ifBlank { obj.optString("email", "").trim() }
            val method = obj.optString("auth_method", "").trim()
            if (email.isBlank() && method.isBlank() && !obj.has("token")) return@runCatching null
            AgyAccountInfo(
                email = email,
                authMethod = method,
                isSignedIn = true
            )
        }.getOrNull()
    }
    private val ANSI_REGEX = Regex("\\u001B\\[[0-9;]*[A-Za-z]")
    private val TIME_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val UPDATED_TIME_FMT = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)

    /**
     * Extracts the JSON payload object from raw stdout that may contain leading non-JSON
     * log lines such as `ERROR: logging before google.Init: ... Initialized Android local timezone ...`.
     */
    fun extractJsonObject(rawOutput: String): String? {
        val clean = rawOutput.replace(ANSI_REGEX, "")
        if (clean.isBlank()) return null

        var searchIdx = clean.indexOf('{')
        while (searchIdx >= 0) {
            val endIdx = findMatchingBrace(clean, searchIdx)
            if (endIdx > searchIdx) {
                val candidate = clean.substring(searchIdx, endIdx + 1)
                if (candidate.contains("\"command\"") || candidate.contains("\"groups\"")) {
                    val valid = runCatching { JSONObject(candidate) }.isSuccess
                    if (valid) return candidate
                }
            }
            searchIdx = clean.indexOf('{', searchIdx + 1)
        }
        return null
    }

    private fun findMatchingBrace(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    fun parse(
        rawOutput: String,
        exitCode: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): AgyQuotaSnapshot? {
        val jsonStr = extractJsonObject(rawOutput) ?: return null
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null

        val status = root.optString("status", "")
        if (status.isNotBlank() && !status.equals("SUCCESS", ignoreCase = true)) {
            return null
        }

        val dataObj = root.optJSONObject("command")?.optJSONObject("data")
            ?: root.optJSONObject("data")
            ?: if (root.has("groups")) root else return null

        val groups = dataObj.optJSONArray("groups") ?: return null
        if (groups.length() == 0) return null

        var pickedGroupName = ""
        var pickedGroupDesc = ""
        var weeklyBucket: AgyQuotaBucket? = null
        var fiveHourBucket: AgyQuotaBucket? = null

        for (gi in 0 until groups.length()) {
            val group = groups.optJSONObject(gi) ?: continue
            val gName = group.optString("name", "").trim()
            val gDescRaw = group.optString("description", "").trim()
            val gDesc = cleanGroupDescription(gDescRaw)
            val buckets = group.optJSONArray("buckets") ?: continue

            var localWeekly: AgyQuotaBucket? = null
            var localFiveHour: AgyQuotaBucket? = null
            for (bi in 0 until buckets.length()) {
                val b = buckets.optJSONObject(bi) ?: continue
                val id = b.optString("id", "").trim()
                val name = b.optString("name", "").trim()
                val window = b.optString("window", "").trim()
                val resetTime = b.optString("reset_time", "").trim()
                if (!b.has("remaining_fraction") || b.isNull("remaining_fraction")) continue
                val rawFraction = b.optDouble("remaining_fraction", Double.NaN)
                if (rawFraction.isNaN() || rawFraction.isInfinite()) continue
                val fraction = rawFraction.coerceIn(0.0, 1.0)
                val pct = (fraction * 100.0).roundToInt().coerceIn(0, 100)

                val parsed = AgyQuotaBucket(
                    id = id,
                    name = name,
                    window = window,
                    remainingFraction = fraction,
                    remainingPercent = pct,
                    resetTimeIso = resetTime
                )
                val lowerWindow = window.lowercase(Locale.US)
                val lowerId = id.lowercase(Locale.US)
                when {
                    lowerWindow == "weekly" || lowerId.contains("weekly") -> {
                        if (localWeekly == null) localWeekly = parsed
                    }
                    lowerWindow == "5h" || lowerId.contains("5h") -> {
                        if (localFiveHour == null) localFiveHour = parsed
                    }
                }
            }

            if (localWeekly != null || localFiveHour != null) {
                pickedGroupName = gName
                pickedGroupDesc = gDesc
                weeklyBucket = localWeekly
                fiveHourBucket = localFiveHour
                break
            }
        }

        if (weeklyBucket == null && fiveHourBucket == null) return null
        if (exitCode != 0 && status.isBlank()) return null

        return AgyQuotaSnapshot(
            groupName = pickedGroupName.ifBlank { "Gemini Models" },
            groupDescription = pickedGroupDesc,
            weekly = weeklyBucket,
            fiveHour = fiveHourBucket,
            fetchedAtMs = nowMs,
            source = AgyQuotaSource.LIVE,
            errorMessage = ""
        )
    }

    fun cleanGroupDescription(raw: String): String {
        val trimmed = raw.trim()
        val prefixes = listOf(
            "Models within this group:",
            "Models in this group:"
        )
        for (p in prefixes) {
            if (trimmed.startsWith(p, ignoreCase = true)) {
                return trimmed.substring(p.length).trim()
            }
        }
        return trimmed
    }

    fun classifyFailure(rawOutput: String, exitCode: Int): AgyQuotaSource {
        val lower = rawOutput.lowercase(Locale.US)
        return when {
            lower.contains("not signed in") ||
                lower.contains("not logged in") ||
                lower.contains("sign in required") ||
                lower.contains("login required") ||
                lower.contains("unauthenticated") ||
                lower.contains("unauthorized") ||
                lower.contains("invalid_grant") ||
                lower.contains("no credentials") ||
                lower.contains("token expired") ||
                lower.contains("401") -> AgyQuotaSource.SIGNED_OUT

            lower.contains("unknownhost") ||
                lower.contains("unable to resolve") ||
                lower.contains("network is unreachable") ||
                lower.contains("connection refused") ||
                lower.contains("failed to connect") ||
                lower.contains("no internet") ||
                lower.contains("timed out") ||
                exitCode == -124 -> AgyQuotaSource.OFFLINE

            else -> AgyQuotaSource.ERROR
        }
    }

    fun friendlyErrorMessage(source: AgyQuotaSource, rawOutput: String): String {
        return when (source) {
            AgyQuotaSource.SIGNED_OUT -> "Sign in to Antigravity CLI to view live quota."
            AgyQuotaSource.OFFLINE -> "Unable to reach Antigravity quota service."
            AgyQuotaSource.ERROR -> {
                val useful = rawOutput.replace(ANSI_REGEX, "")
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { line ->
                        line.isNotEmpty() && !line.startsWith("ERROR: logging before google.Init:")
                    }
                useful?.take(120) ?: "Could not read quota from agy usage."
            }
            else -> ""
        }
    }

    /**
     * Parses ISO-8601 `reset_time` into the device's local timezone and formats
     * both the live remaining duration and human-friendly local date/time:
     * e.g. `1d 9h · Dec 28, 2:31 AM` and `2h 23m · Today, 7:01 PM`.
     */
    fun formatResetTime(
        isoResetTime: String,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): FormattedResetTime {
        val clean = isoResetTime.trim()
        if (clean.isEmpty()) return FormattedResetTime("", "", "")
        val target = runCatching { Instant.parse(clean) }.getOrNull()
            ?: return FormattedResetTime("", "", "")

        val duration = Duration.between(now, target)
        val totalSeconds = duration.seconds
        val countdown = when {
            totalSeconds <= 0L -> "Now"
            totalSeconds < 60L -> "<1m"
            totalSeconds < 3600L -> "${totalSeconds / 60L}m"
            totalSeconds < 86_400L -> {
                val h = totalSeconds / 3600L
                val m = (totalSeconds % 3600L) / 60L
                if (m > 0L) "${h}h ${m}m" else "${h}h"
            }
            else -> {
                val d = totalSeconds / 86_400L
                val h = (totalSeconds % 86_400L) / 3600L
                if (h > 0L) "${d}d ${h}h" else "${d}d"
            }
        }

        val nowLocal = now.atZone(zoneId)
        val targetLocal = target.atZone(zoneId)
        val localTime = when (targetLocal.toLocalDate()) {
            nowLocal.toLocalDate() -> "Today, ${targetLocal.format(TIME_FMT)}"
            nowLocal.toLocalDate().plusDays(1) -> "Tomorrow, ${targetLocal.format(TIME_FMT)}"
            else -> targetLocal.format(DATE_TIME_FMT)
        }

        return FormattedResetTime(
            countdown = countdown,
            localTime = localTime,
            combined = "$countdown \u00B7 $localTime"
        )
    }

    fun formatCompactTokens(tokens: Long): String {
        val safe = tokens.coerceAtLeast(0L)
        return when {
            safe < 1_000L -> "$safe"
            safe < 10_000L -> {
                val k = safe / 1000.0
                val rounded = (k * 10.0).roundToInt() / 10.0
                if (rounded % 1.0 == 0.0) "${rounded.toInt()}k"
                else String.format(Locale.US, "%.1fk", rounded)
            }
            safe < 1_000_000L -> "${(safe / 1000.0).roundToInt()}k"
            else -> {
                val m = safe / 1_000_000.0
                val rounded = (m * 10.0).roundToInt() / 10.0
                if (rounded % 1.0 == 0.0) "${rounded.toInt()}M"
                else String.format(Locale.US, "%.1fM", rounded)
            }
        }
    }

    fun formatStorageSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
            safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
            safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
            else -> "$safe B"
        }
    }

    fun formatLastUpdated(
        fetchedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (fetchedAtMs <= 0L) return ""
        val deltaSec = ((nowMs - fetchedAtMs) / 1000L).coerceAtLeast(0L)
        return when {
            deltaSec < 60L -> "Updated just now"
            deltaSec < 3600L -> "Updated ${deltaSec / 60L}m ago"
            deltaSec < 86_400L -> "Updated ${deltaSec / 3600L}h ago"
            else -> "Updated ${Instant.ofEpochMilli(fetchedAtMs).atZone(zoneId).format(UPDATED_TIME_FMT)}"
        }
    }

    fun serialize(snapshot: AgyQuotaSnapshot): String {
        val root = JSONObject()
        root.put("group_name", snapshot.groupName)
        root.put("group_description", snapshot.groupDescription)
        root.put("fetched_at_ms", snapshot.fetchedAtMs)
        snapshot.weekly?.let { root.put("weekly", encodeBucket(it)) }
        snapshot.fiveHour?.let { root.put("five_hour", encodeBucket(it)) }
        return root.toString()
    }

    fun deserialize(json: String): AgyQuotaSnapshot? {
        if (json.isBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val weekly = root.optJSONObject("weekly")?.let { decodeBucket(it) }
            val fiveHour = root.optJSONObject("five_hour")?.let { decodeBucket(it) }
            if (weekly == null && fiveHour == null) return null
            AgyQuotaSnapshot(
                groupName = root.optString("group_name", "Gemini Models"),
                groupDescription = root.optString("group_description", ""),
                weekly = weekly,
                fiveHour = fiveHour,
                fetchedAtMs = root.optLong("fetched_at_ms", 0L),
                source = AgyQuotaSource.CACHED,
                errorMessage = ""
            )
        }.getOrNull()
    }

    private fun encodeBucket(b: AgyQuotaBucket): JSONObject = JSONObject().apply {
        put("id", b.id)
        put("name", b.name)
        put("window", b.window)
        put("remaining_fraction", b.remainingFraction)
        put("remaining_percent", b.remainingPercent)
        put("reset_time", b.resetTimeIso)
    }

    private fun decodeBucket(o: JSONObject): AgyQuotaBucket? {
        val fraction = o.optDouble("remaining_fraction", Double.NaN)
        if (fraction.isNaN() || fraction.isInfinite()) return null
        val coerced = fraction.coerceIn(0.0, 1.0)
        return AgyQuotaBucket(
            id = o.optString("id", ""),
            name = o.optString("name", ""),
            window = o.optString("window", ""),
            remainingFraction = coerced,
            remainingPercent = (coerced * 100.0).roundToInt().coerceIn(0, 100),
            resetTimeIso = o.optString("reset_time", "")
        )
    }
}

/**
 * Pure JVM per-account cached quota map (non-secret remaining % & reset timestamps only).
 * Bounded to [MAX_CACHED_ACCOUNTS] entries; never fabricates placeholder quotas.
 */
object AgyQuotaCacheByAccount {
    const val MAX_CACHED_ACCOUNTS = 20

    fun deserializeMap(rawJson: String): Map<String, AgyQuotaSnapshot> {
        if (rawJson.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(rawJson)
            val result = linkedMapOf<String, AgyQuotaSnapshot>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val accountId = keys.next()
                if (accountId.isBlank()) continue
                val entryStr = root.optString(accountId, "")
                val snap = AgyQuotaParser.deserialize(entryStr) ?: continue
                result[accountId] = snap.copy(source = AgyQuotaSource.CACHED)
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun serializeMap(map: Map<String, AgyQuotaSnapshot>): String {
        val valid = map.entries
            .filter { it.key.isNotBlank() && it.value.hasQuotaData }
            .sortedByDescending { it.value.fetchedAtMs }
            .take(MAX_CACHED_ACCOUNTS)
        if (valid.isEmpty()) return ""
        val root = JSONObject()
        for ((accountId, snap) in valid) {
            root.put(accountId, AgyQuotaParser.serialize(snap))
        }
        return root.toString()
    }

    fun upsert(rawJson: String, accountId: String, snapshot: AgyQuotaSnapshot): String {
        val id = accountId.trim()
        if (id.isEmpty() || !snapshot.hasQuotaData) return rawJson
        val map = deserializeMap(rawJson).toMutableMap()
        map[id] = snapshot
        return serializeMap(map)
    }

    fun remove(rawJson: String, accountId: String): String {
        val id = accountId.trim()
        if (id.isEmpty() || rawJson.isBlank()) return rawJson
        val map = deserializeMap(rawJson).toMutableMap()
        if (map.remove(id) == null) return rawJson
        return serializeMap(map)
    }

    fun prune(rawJson: String, validAccountIds: Set<String>): String {
        if (rawJson.isBlank()) return ""
        val map = deserializeMap(rawJson).filterKeys { it in validAccountIds }
        return serializeMap(map)
    }

    fun formatCompactChipLabel(snapshot: AgyQuotaSnapshot): String {
        val parts = buildList {
            snapshot.weekly?.let { add("W ${it.remainingPercent}%") }
            snapshot.fiveHour?.let { add("5h ${it.remainingPercent}%") }
        }
        return parts.joinToString(" \u00B7 ")
    }
}
