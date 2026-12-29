package com.codegram.android.data

import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Encrypted persistent GitHub OAuth Device Flow transaction.
 * Stored synchronously via TokenCipher (Android Keystore AES-256-GCM) BEFORE
 * launching the external browser so process recreation/kill never loses auth state.
 */
data class OAuthPendingTransaction(
    val transactionId: String = UUID.randomUUID().toString(),
    val clientId: String,
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val stateToken: String = UUID.randomUUID().toString(),
    val pkceVerifier: String = "",
    val pkceChallenge: String = "",
    val returnRoute: String = AppScreen.SETTINGS.name,
    val intervalSec: Int = 5,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        deviceCode.isBlank() || expiresAtMs <= nowMs

    fun secondsRemaining(nowMs: Long = System.currentTimeMillis()): Int =
        ((expiresAtMs - nowMs).coerceAtLeast(0L) / 1000L).toInt()

    fun toDeviceAuthChallenge(nowMs: Long = System.currentTimeMillis()): DeviceAuthChallenge =
        DeviceAuthChallenge(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = verificationUri.ifBlank { GitHubDeviceAuthManager.DEFAULT_VERIFICATION_URI },
            intervalSec = intervalSec.coerceAtLeast(5),
            expiresInSec = secondsRemaining(nowMs).coerceAtLeast(1)
        )

    fun serialize(): String = JSONObject().apply {
        put("txId", transactionId)
        put("clientId", clientId)
        put("deviceCode", deviceCode)
        put("userCode", userCode)
        put("verificationUri", verificationUri)
        put("state", stateToken)
        put("pkceVerifier", pkceVerifier)
        put("pkceChallenge", pkceChallenge)
        put("returnRoute", returnRoute)
        put("intervalSec", intervalSec.coerceAtLeast(5))
        put("createdAtMs", createdAtMs)
        put("expiresAtMs", expiresAtMs)
    }.toString()

    companion object {
        fun deserialize(rawJson: String): OAuthPendingTransaction? {
            if (rawJson.isBlank()) return null
            return runCatching {
                val o = JSONObject(rawJson)
                val deviceCode = o.optString("deviceCode", "").trim()
                val clientId = o.optString("clientId", "").trim()
                val expiresAt = o.optLong("expiresAtMs", 0L)
                if (deviceCode.isEmpty() || clientId.isEmpty() || expiresAt <= 0L) return@runCatching null
                OAuthPendingTransaction(
                    transactionId = o.optString("txId", "").ifBlank { UUID.randomUUID().toString() },
                    clientId = clientId,
                    deviceCode = deviceCode,
                    userCode = o.optString("userCode", ""),
                    verificationUri = o.optString("verificationUri", GitHubDeviceAuthManager.DEFAULT_VERIFICATION_URI)
                        .ifBlank { GitHubDeviceAuthManager.DEFAULT_VERIFICATION_URI },
                    stateToken = o.optString("state", "").ifBlank { UUID.randomUUID().toString() },
                    pkceVerifier = o.optString("pkceVerifier", ""),
                    pkceChallenge = o.optString("pkceChallenge", ""),
                    returnRoute = o.optString("returnRoute", AppScreen.SETTINGS.name)
                        .ifBlank { AppScreen.SETTINGS.name },
                    intervalSec = o.optInt("intervalSec", 5).coerceAtLeast(5),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    expiresAtMs = expiresAt
                )
            }.getOrNull()
        }
    }
}

/**
 * Crisp one-line OEM background-restriction instructions (no complex OEM screens).
 */
object OemBatteryGuide {
    fun hintForManufacturer(rawManufacturer: String): String {
        val m = rawManufacturer.trim().lowercase(Locale.US)
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ->
                "Xiaomi: Settings > Apps > CodeGram > Battery saver > No restrictions & enable Autostart."
            m.contains("realme") ->
                "Realme: Settings > Battery > App battery management > CodeGram > Allow background activity."
            m.contains("vivo") || m.contains("iqoo") ->
                "Vivo: Settings > Battery > Background power consumption > CodeGram > High background power."
            m.contains("oppo") ->
                "Oppo: Settings > Apps > CodeGram > Battery usage > Allow background & foreground activity."
            m.contains("oneplus") ->
                "OnePlus: Settings > Apps > CodeGram > Battery usage > Allow background activity & disable optimization."
            m.contains("samsung") ->
                "Samsung: Settings > Apps > CodeGram > Battery > Unrestricted (and remove from Deep sleeping apps)."
            else ->
                "Keep Battery set to Unrestricted so Android preserves active terminal and OAuth sessions."
        }
    }
}

/**
 * Pure resume-routing rules:
 *  - Alive Activity / saved instance state / active work / pending OAuth -> exact active route (never Splash).
 *  - Genuine OS process death with no live work or pending OAuth -> Home (MAIN_CHAT), never stale Auth/Splash.
 */
object ResumeRoutingResolver {
    fun resolveRouteAfterStartup(
        savedInstanceRoute: String?,
        lastPersistedRoute: String?,
        hasLiveWork: Boolean,
        hasPendingOAuth: Boolean,
        hasResumeChatId: Boolean
    ): AppScreen {
        val candidateRaw = when {
            !savedInstanceRoute.isNullOrBlank() -> savedInstanceRoute
            hasLiveWork || hasPendingOAuth || hasResumeChatId -> lastPersistedRoute
            else -> null
        } ?: return AppScreen.MAIN_CHAT

        val resolved = AppScreen.entries.firstOrNull {
            it.name == candidateRaw && !it.name.startsWith("ONBOARDING_")
        }
        return resolved ?: AppScreen.MAIN_CHAT
    }
}
