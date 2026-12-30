package com.codegram.android.runtime

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.codegram.android.voice.JarvisAccessibilityService
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure JVM armed-flag policy for [JarvisAccessibilityService].
 * Strictly prevents any Accessibility click unless the matching tool armed it within its TTL.
 */
object JarvisAccessibilityPolicy {
    const val WHATSAPP_TTL_MS = 10_000L
    const val YOUTUBE_TTL_MS = 15_000L
    const val YOUTUBE_POLL_INTERVAL_MS = 500L

    enum class ArmedMode { NONE, WHATSAPP_SEND, YOUTUBE_PLAY }

    data class ArmState(
        val mode: ArmedMode = ArmedMode.NONE,
        val targetLabel: String = "",
        val last4Digits: String = "",
        val expiresAtMs: Long = 0L
    ) {
        fun isActive(expected: ArmedMode, nowMs: Long): Boolean =
            mode == expected && nowMs <= expiresAtMs

        fun isExpired(nowMs: Long): Boolean =
            mode != ArmedMode.NONE && nowMs > expiresAtMs
    }

    fun armWhatsApp(contactName: String, last4: String, nowMs: Long): ArmState =
        ArmState(
            mode = ArmedMode.WHATSAPP_SEND,
            targetLabel = contactName.trim(),
            last4Digits = last4.filter { it.isDigit() }.takeLast(4),
            expiresAtMs = nowMs + WHATSAPP_TTL_MS
        )

    fun armYouTube(query: String, nowMs: Long): ArmState =
        ArmState(
            mode = ArmedMode.YOUTUBE_PLAY,
            targetLabel = query.trim(),
            expiresAtMs = nowMs + YOUTUBE_TTL_MS
        )

    fun disarmed(): ArmState = ArmState()
}

data class JarvisContactEntry(
    val displayName: String,
    val rawNumber: String,
    val isWhatsAppAccount: Boolean = false,
    val isMobileType: Boolean = false
)

sealed interface JarvisContactMatchResult {
    data class Matched(
        val displayName: String,
        val waNumber: String,
        val last4: String
    ) : JarvisContactMatchResult

    data class Multiple(val candidateNames: List<String>) : JarvisContactMatchResult
    data class NotFound(val query: String, val suggestions: List<String>) : JarvisContactMatchResult
}

/**
 * Pure JVM contact deduplication and matching for `whatsapp_message`:
 * - Strips non-digits and dedupes entries sharing the same last 10 digits.
 * - Prefers `com.whatsapp` account numbers, then mobile numbers.
 * - Prepends `91` if a 10-digit Indian number lacks a country code.
 * - Exact full-name match (case-insensitive) wins immediately without false "multiple" errors.
 * - Reports ONLY last 4 digits in spoken/UI output.
 */
object JarvisContactMatcher {
    fun digitsOnly(raw: String): String = raw.filter { it.isDigit() }

    fun last10Digits(raw: String): String = digitsOnly(raw).takeLast(10)

    fun last4Digits(raw: String): String = digitsOnly(raw).takeLast(4)

    fun toWhatsAppNumber(raw: String, defaultCountryCode: String = "91"): String {
        val digits = digitsOnly(raw).trimStart('0')
        return when {
            digits.length == 10 -> defaultCountryCode + digits
            digits.isNotEmpty() -> digits
            else -> ""
        }
    }

    fun matchContact(query: String, rawEntries: List<JarvisContactEntry>): JarvisContactMatchResult {
        val qNorm = normalizeName(query)
        if (qNorm.isEmpty()) return JarvisContactMatchResult.NotFound(query, emptyList())

        val valid = rawEntries.filter { it.displayName.isNotBlank() && last10Digits(it.rawNumber).length >= 7 }
        if (valid.isEmpty()) return JarvisContactMatchResult.NotFound(query, emptyList())

        // Group entries belonging to the same person (normalized full name) and prefer WA -> Mobile -> first
        val byPerson = valid.groupBy { normalizeName(it.displayName) }
            .values
            .map { group -> pickBestNumber(group) }
            // Dedupe identical last-10-digit numbers keeping the best-annotated entry
            .groupBy { last10Digits(it.rawNumber) }
            .values
            .map { group -> pickBestNumber(group) }

        val exactMatches = byPerson.filter { normalizeName(it.displayName) == qNorm }
        if (exactMatches.size == 1) {
            return matched(exactMatches.first())
        }
        if (exactMatches.size > 1) {
            return JarvisContactMatchResult.Multiple(exactMatches.map { it.displayName }.distinct().take(5))
        }

        val tokenMatches = byPerson.filter { entry ->
            val n = normalizeName(entry.displayName)
            n.contains(qNorm) || qNorm.contains(n) || n.split(" ").any { it == qNorm }
        }
        if (tokenMatches.size == 1) {
            return matched(tokenMatches.first())
        }
        if (tokenMatches.size > 1) {
            return JarvisContactMatchResult.Multiple(tokenMatches.map { it.displayName }.distinct().take(5))
        }

        val ranked = byPerson.map { entry ->
            entry to levenshtein(qNorm, normalizeName(entry.displayName))
        }.sortedBy { it.second }

        val best = ranked.firstOrNull()
        val maxFuzzyDist = maxOf(1, qNorm.length / 3)
        if (best != null && best.second <= maxFuzzyDist) {
            val tied = ranked.filter { it.second == best.second }.map { it.first }
            return if (tied.size == 1) {
                matched(tied.first())
            } else {
                JarvisContactMatchResult.Multiple(tied.map { it.displayName }.distinct().take(5))
            }
        }

        return JarvisContactMatchResult.NotFound(
            query = query,
            suggestions = ranked.take(3).map { it.first.displayName }.distinct()
        )
    }

    private fun pickBestNumber(group: List<JarvisContactEntry>): JarvisContactEntry =
        group.sortedWith(
            compareByDescending<JarvisContactEntry> { it.isWhatsAppAccount }
                .thenByDescending { it.isMobileType }
                .thenByDescending { digitsOnly(it.rawNumber).length }
        ).first()

    private fun matched(entry: JarvisContactEntry): JarvisContactMatchResult.Matched {
        val waNum = toWhatsAppNumber(entry.rawNumber)
        return JarvisContactMatchResult.Matched(
            displayName = entry.displayName.trim(),
            waNumber = waNum,
            last4 = last4Digits(waNum)
        )
    }

    private fun normalizeName(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}

/**
 * Pure JVM filter for YouTube search result accessibility nodes.
 * Skips ads, sponsored cards, promoted cards, and Shorts; selects the first genuine playable video
 * whose metadata contains both view count and duration.
 */
object JarvisYouTubeNodeFilter {
    private val SKIP_PATTERNS = listOf(
        Regex("""\bsponsored\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpromoted\b""", RegexOption.IGNORE_CASE),
        Regex("""\bad\b""", RegexOption.IGNORE_CASE),
        Regex("""\bshorts?\b""", RegexOption.IGNORE_CASE),
        Regex("""\blive\s+now\b""", RegexOption.IGNORE_CASE)
    )

    private val VIEWS_REGEX = Regex(
        """\b\d[\d.,]*\s*[kmb]?\s*(views?|lakh|crore)\b|\bview\s+count\b""",
        RegexOption.IGNORE_CASE
    )
    private val DURATION_REGEX = Regex(
        """\b\d+\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b|\b\d{1,2}:\d{2}\b""",
        RegexOption.IGNORE_CASE
    )

    fun isRealVideo(text: String?, contentDescription: String?): Boolean {
        val combined = listOfNotNull(text, contentDescription).joinToString(" ").trim()
        if (combined.length < 12) return false
        if (SKIP_PATTERNS.any { it.containsMatchIn(combined) }) return false
        return VIEWS_REGEX.containsMatchIn(combined) && DURATION_REGEX.containsMatchIn(combined)
    }

    fun extractTitle(text: String?, contentDescription: String?): String {
        val preferred = text?.trim()?.takeIf { it.length >= 4 && !it.startsWith("Ad ", ignoreCase = true) }
            ?: contentDescription?.trim().orEmpty()
        return preferred
            .substringBefore(" - ")
            .substringBefore(" · ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(80)
            .ifBlank { "video" }
    }
}

/**
 * Android runtime executor for `whatsapp_message` and `play_youtube`.
 * Uses `PendingIntent.getActivity(...).send()` so `CodeGramApp.kt` stays free of `startActivity(`.
 */
object JarvisAutomationTools {
    suspend fun sendWhatsAppMessage(
        context: Context,
        rawName: String?,
        rawMessage: String?,
        onRequestContactsPermission: () -> Unit = {}
    ): Map<String, Any?> {
        val name = rawName?.trim().orEmpty()
        val message = rawMessage?.trim().orEmpty()
        if (name.isEmpty() || message.isEmpty()) {
            return mapOf("ok" to false, "error" to "WhatsApp message ke liye contact ka naam aur message dono zaroori hain.")
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onRequestContactsPermission()
            return mapOf(
                "ok" to false,
                "status" to "permission_required",
                "error" to "Contacts permission allow karo, phir dobara bolo."
            )
        }

        val entries = queryDeviceContacts(context)
        return when (val match = JarvisContactMatcher.matchContact(name, entries)) {
            is JarvisContactMatchResult.NotFound -> {
                val hint = if (match.suggestions.isNotEmpty()) {
                    " Milte-julte naam: ${match.suggestions.joinToString(", ")}."
                } else {
                    ""
                }
                mapOf(
                    "ok" to false,
                    "error" to "contact nahi mila: ${match.query}.$hint",
                    "suggestions" to match.suggestions.joinToString(", ")
                )
            }
            is JarvisContactMatchResult.Multiple -> {
                mapOf(
                    "ok" to false,
                    "status" to "multiple_contacts",
                    "error" to "Kai contacts mile: ${match.candidateNames.joinToString(", ")}. Poora naam batao.",
                    "candidates" to match.candidateNames.joinToString(", ")
                )
            }
            is JarvisContactMatchResult.Matched -> {
                val accEnabled = JarvisAccessibilityService.isEnabled(context)
                val encoded = runCatching { URLEncoder.encode(message, "UTF-8") }.getOrDefault(message)
                val uri = Uri.parse("https://wa.me/${match.waNumber}?text=$encoded")
                val waIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val deferred = if (accEnabled) {
                    JarvisAccessibilityService.armWhatsAppSend(match.displayName, match.last4)
                } else {
                    null
                }
                val launched = runCatching {
                    PendingIntent.getActivity(
                        context,
                        4401,
                        waIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    ).send()
                    true
                }.getOrDefault(false)
                if (!launched) {
                    JarvisAccessibilityService.disarm()
                    return mapOf("ok" to false, "error" to "WhatsApp open nahi hua. Install hai ya nahi check karo.")
                }
                if (!accEnabled) {
                    return mapOf(
                        "ok" to true,
                        "sent" to false,
                        "contact" to match.displayName,
                        "last4" to match.last4,
                        "message" to "Accessibility band hai, Settings me on karo, abhi Send khud dabao (${match.displayName}, ****${match.last4})."
                    )
                }
                val result = withTimeoutOrNull(JarvisAccessibilityPolicy.WHATSAPP_TTL_MS) {
                    deferred?.await()
                }
                JarvisAccessibilityService.disarm()
                if (result?.succeeded == true) {
                    mapOf(
                        "ok" to true,
                        "sent" to true,
                        "contact" to match.displayName,
                        "last4" to match.last4,
                        "message" to "${match.displayName} (****${match.last4}) ko message bhej diya"
                    )
                } else {
                    mapOf(
                        "ok" to true,
                        "sent" to false,
                        "contact" to match.displayName,
                        "last4" to match.last4,
                        "message" to "chat khol di par Send nahi daba, khud dabao (${match.displayName}, ****${match.last4})"
                    )
                }
            }
        }
    }

    suspend fun playYouTube(context: Context, rawQuery: String?): Map<String, Any?> {
        val query = rawQuery?.trim().orEmpty()
        if (query.isEmpty()) {
            return mapOf("ok" to false, "error" to "YouTube pe kya chalana hai, naam batao.")
        }
        val accEnabled = JarvisAccessibilityService.isEnabled(context)
        val encoded = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrDefault(query)
        val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
            setPackage("com.google.android.youtube")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val deferred = if (accEnabled) {
            JarvisAccessibilityService.armYouTubePlay(query)
        } else {
            null
        }
        val launched = runCatching {
            PendingIntent.getActivity(
                context,
                4402,
                ytIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ).send()
            true
        }.getOrElse {
            runCatching {
                PendingIntent.getActivity(
                    context,
                    4403,
                    fallbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ).send()
                true
            }.getOrDefault(false)
        }
        if (!launched) {
            JarvisAccessibilityService.disarm()
            return mapOf("ok" to false, "error" to "YouTube open nahi hua.")
        }
        if (!accEnabled) {
            return mapOf(
                "ok" to true,
                "auto_played" to false,
                "message" to "search khol di, gaana khud chuno"
            )
        }
        val result = withTimeoutOrNull(JarvisAccessibilityPolicy.YOUTUBE_TTL_MS) {
            deferred?.await()
        }
        JarvisAccessibilityService.disarm()
        return if (result?.succeeded == true) {
            mapOf(
                "ok" to true,
                "auto_played" to true,
                "title" to result.detail,
                "message" to "chala diya: ${result.detail}"
            )
        } else {
            mapOf(
                "ok" to true,
                "auto_played" to false,
                "message" to "search khol di, gaana khud chuno"
            )
        }
    }

    private fun queryDeviceContacts(context: Context): List<JarvisContactEntry> {
        val out = mutableListOf<JarvisContactEntry>()
        val cr = context.contentResolver
        val projection = arrayOf(
            ContactsContract.Data.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.RawContacts.ACCOUNT_TYPE
        )
        val selection = "${ContactsContract.Data.MIMETYPE} = ?"
        val args = arrayOf(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
        runCatching {
            cr.query(ContactsContract.Data.CONTENT_URI, projection, selection, args, null)?.use { c ->
                val nameIdx = c.getColumnIndex(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
                val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val acctIdx = c.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                while (c.moveToNext()) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                    val num = if (numIdx >= 0) c.getString(numIdx).orEmpty() else ""
                    val type = if (typeIdx >= 0) c.getInt(typeIdx) else -1
                    val acct = if (acctIdx >= 0) c.getString(acctIdx).orEmpty() else ""
                    if (name.isNotBlank() && num.isNotBlank()) {
                        out += JarvisContactEntry(
                            displayName = name,
                            rawNumber = num,
                            isWhatsAppAccount = acct.equals("com.whatsapp", ignoreCase = true),
                            isMobileType = type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        )
                    }
                }
            }
        }
        return out
    }
}
