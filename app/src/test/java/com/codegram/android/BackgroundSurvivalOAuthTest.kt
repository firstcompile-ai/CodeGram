package com.codegram.android

import com.codegram.android.data.AppScreen
import com.codegram.android.data.OAuthPendingTransaction
import com.codegram.android.data.OemBatteryGuide
import com.codegram.android.data.ResumeRoutingResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackgroundSurvivalOAuthTest {

    private fun repoFile(relFromApp: String): File =
        listOf(File(relFromApp), File("app/$relFromApp")).first { it.exists() }

    @Test
    fun oauthPendingTransaction_roundTripsChecksExpiryAndHandlesCorruptJson() {
        val now = 1_700_000_000_000L
        val tx = OAuthPendingTransaction(
            transactionId = "tx-1",
            clientId = "Ov23test",
            deviceCode = "dev-abc",
            userCode = "ABCD-1234",
            verificationUri = "https://github.com/login/device",
            stateToken = "st-999",
            pkceVerifier = "ver-1",
            pkceChallenge = "chal-1",
            returnRoute = AppScreen.SETTINGS.name,
            intervalSec = 5,
            createdAtMs = now,
            expiresAtMs = now + 90_000L
        )
        val restored = OAuthPendingTransaction.deserialize(tx.serialize())
        assertNotNull(restored)
        restored!!
        assertEquals("tx-1", restored.transactionId)
        assertEquals("dev-abc", restored.deviceCode)
        assertEquals("ABCD-1234", restored.userCode)
        assertEquals("st-999", restored.stateToken)
        assertEquals("ver-1", restored.pkceVerifier)
        assertEquals("chal-1", restored.pkceChallenge)
        assertEquals(AppScreen.SETTINGS.name, restored.returnRoute)
        assertFalse(restored.isExpired(now + 10_000L))
        assertEquals(80, restored.secondsRemaining(now + 10_000L))
        assertTrue(restored.isExpired(now + 95_000L))
        assertEquals(0, restored.secondsRemaining(now + 95_000L))

        assertNull(OAuthPendingTransaction.deserialize(""))
        assertNull(OAuthPendingTransaction.deserialize("{bad json"))
        assertNull(OAuthPendingTransaction.deserialize("""{"clientId":"x"}"""))
    }

    @Test
    fun oemBatteryGuide_returnsSingleLineManufacturerInstructions() {
        val samples = mapOf(
            "Xiaomi" to "Xiaomi",
            "Redmi" to "Xiaomi",
            "Realme" to "Realme",
            "vivo" to "Vivo",
            "OPPO" to "Oppo",
            "OnePlus" to "OnePlus",
            "samsung" to "Samsung"
        )
        samples.forEach { (mfg, expectedToken) ->
            val hint = OemBatteryGuide.hintForManufacturer(mfg)
            assertTrue("Expected $expectedToken in '$hint'", hint.contains(expectedToken))
            assertFalse("Hint must be one line", hint.contains("\n"))
        }
        assertFalse(OemBatteryGuide.hintForManufacturer("Pixel").contains("\n"))
    }

    @Test
    fun resumeRoutingResolver_preservesAliveOrPendingAndOpensHomeAfterKill() {
        // Alive Activity / savedInstanceState -> exact route (Chat, Task, Terminal, Settings)
        assertEquals(
            AppScreen.TERMINAL,
            ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = AppScreen.TERMINAL.name,
                lastPersistedRoute = AppScreen.MAIN_CHAT.name,
                hasLiveWork = false,
                hasPendingOAuth = false,
                hasResumeChatId = false
            )
        )
        // Pending OAuth survives cold recreation -> return to SETTINGS / auth route
        assertEquals(
            AppScreen.SETTINGS,
            ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = null,
                lastPersistedRoute = AppScreen.SETTINGS.name,
                hasLiveWork = false,
                hasPendingOAuth = true,
                hasResumeChatId = false
            )
        )
        // Active background work -> preserve active screen
        assertEquals(
            AppScreen.TERMINAL,
            ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = null,
                lastPersistedRoute = AppScreen.TERMINAL.name,
                hasLiveWork = true,
                hasPendingOAuth = false,
                hasResumeChatId = false
            )
        )
        // Genuine OS process death with no live work & no pending OAuth -> Home (MAIN_CHAT), never stale Onboarding/Auth
        assertEquals(
            AppScreen.MAIN_CHAT,
            ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = null,
                lastPersistedRoute = AppScreen.SETTINGS.name,
                hasLiveWork = false,
                hasPendingOAuth = false,
                hasResumeChatId = false
            )
        )
        assertEquals(
            AppScreen.MAIN_CHAT,
            ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = AppScreen.ONBOARDING_SIGN_IN.name,
                lastPersistedRoute = AppScreen.ONBOARDING_WELCOME.name,
                hasLiveWork = false,
                hasPendingOAuth = false,
                hasResumeChatId = false
            )
        )
    }

    @Test
    fun manifestServiceAndOAuthRecoveryContracts() {
        val manifest = repoFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE"))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE"))
        assertTrue(manifest.contains("PROPERTY_SPECIAL_USE_FGS_SUBTYPE"))
        assertTrue(manifest.contains("""android:foregroundServiceType="specialUse""""))
        assertTrue(manifest.contains("""android:launchMode="singleTask""""))
        assertTrue(manifest.contains("screenLayout|smallestScreenSize|keyboard|keyboardHidden|uiMode|density|locale|layoutDirection"))
        assertFalse("Must never spawn separate :bg process", manifest.contains(":bg"))

        val svc = repoFile("src/main/java/com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertTrue(svc.contains("FOREGROUND_SERVICE_TYPE_SPECIAL_USE"))
        assertTrue(svc.contains("PARTIAL_WAKE_LOCK"))
        assertTrue(svc.contains("ACTION_EXIT_APP"))
        assertTrue(svc.contains("exitHandled.compareAndSet(false, true)"))
        assertTrue(svc.contains("performFullGracefulExitCleanup"))
        assertTrue(svc.contains("return START_STICKY"))
        assertFalse("No Wi-Fi lock allowed", svc.contains("WifiLock"))
        assertFalse("No WifiManager allowed", svc.contains("WifiManager"))
        assertFalse("No process-wide killProcess", svc.contains("killProcess"))
        assertFalse("No Activity start from service", svc.contains("startActivity("))
        assertFalse("No fullScreenIntent", svc.contains("setFullScreenIntent"))

        val oauth = repoFile("src/main/java/com/codegram/android/data/GitHubOAuthSessionManager.kt").readText()
        assertTrue(oauth.contains("savePendingGitHubOAuthCommit"))
        assertTrue(oauth.contains("exchangeInFlight.compareAndSet(false, true)"))
        assertTrue(oauth.contains("fun recoverPendingIfNeeded("))
        assertTrue(oauth.contains("fun stopPollingForExit()"))
        assertFalse("GitHub OAuth must not use CustomTabsIntent", oauth.contains("CustomTabsIntent"))

        val main = repoFile("src/main/java/com/codegram/android/MainActivity.kt").readText()
        assertTrue(main.contains("CodeGramWorkspaceService.ensureStarted("))
        assertTrue(main.contains("recoverPendingIfNeeded("))
        assertTrue(main.contains("finishAndRemoveTask()"))
        assertTrue(main.contains("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS"))
        assertTrue(main.contains("ACTION_APPLICATION_DETAILS_SETTINGS"))
        assertFalse("Must never call moveTaskToBack(", main.contains("moveTaskToBack("))

        val settingsStore = repoFile("src/main/java/com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsStore.contains("prefs.getBoolean(KEY_KEEP_CPU_WAKELOCK, true)"))
    }
}
