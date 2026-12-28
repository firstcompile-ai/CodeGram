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

    @Test
    fun manifest_declaresExactSpecialUseSubtypeNetworkStateAndNoForbiddenSurvivalHacks() {
        val manifest = repoFile("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "ACCESS_NETWORK_STATE permission required for background/network state",
            manifest.contains("""<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />""")
        )
        assertTrue(
            "Exact specialUse FGS subtype value required by Play/Android policy",
            manifest.contains("android:value=\"Persistent local Linux terminal, AI coding session, and background tasks\"")
        )
        assertTrue(manifest.contains("android.permission.WAKE_LOCK"))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE"))
        assertFalse("Must skip boot receiver", manifest.contains("BOOT_COMPLETED"))
        assertFalse("Must skip boot receiver class", manifest.contains("BootReceiver"))
        assertFalse("Must never declare :bg process", manifest.contains(":bg"))
    }

    @Test
    fun foregroundService_isIdempotentSilentLowImportanceWakeLockToggleWithDirectExit() {
        val svc = repoFile("src/main/java/com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertTrue(svc.contains("override fun onStartCommand("))
        assertTrue(svc.contains("override fun onTaskRemoved("))
        assertTrue(svc.contains("START_STICKY"))
        assertFalse("No Wi-Fi lock", svc.contains("WifiLock") || svc.contains("WifiManager"))
        assertTrue(svc.contains("PARTIAL_WAKE_LOCK"))
        assertTrue(svc.contains("NotificationManager.IMPORTANCE_MIN"))
        assertTrue(svc.contains("setOngoing(true)"))
        assertTrue(svc.contains("setSilent(true)"))
        assertTrue(svc.contains("setOnlyAlertOnce(true)"))
        assertFalse(svc.contains("setFullScreenIntent"))
        assertFalse(svc.contains("startActivity("))
        // Persisted OFF preference is never overridden by default UPDATE extras.
        assertTrue(svc.contains("keepCpuWakeLockEnabled"))
        assertTrue(svc.contains("app?.settings?.keepCpuWakeLockEnabled"))
        // Action labels + detail use exact ON/OFF wording and direct Exit triggers full cleanup.
        assertTrue(svc.contains("\"WakeLock ON\""))
        assertTrue(svc.contains("\"WakeLock OFF\""))
        assertTrue(svc.contains("\"WakeLock: ON\""))
        assertTrue(svc.contains("\"WakeLock: OFF\""))
        assertTrue(svc.contains("\"Exit\""))
        assertTrue(svc.contains("ACTION_EXIT_APP"))
        assertTrue(svc.contains("performFullGracefulExitCleanup(finishTask = true)"))
        assertTrue(svc.contains("exitHandled.compareAndSet(false, true)"))
        assertEquals("WakeLock: ON", com.codegram.android.pty.CodeGramWorkspaceService.formatWakeLockDetail(true))
        assertEquals("WakeLock: OFF", com.codegram.android.pty.CodeGramWorkspaceService.formatWakeLockDetail(false))

        val setup = repoFile("src/main/java/com/codegram/android/ui/settings/BackgroundSetupDialog.kt").readText()
        assertTrue(setup.contains("Notifications"))
        assertTrue(setup.contains("Unrestricted Battery"))
        assertTrue(setup.contains("CPU WakeLock"))
        assertTrue(setup.contains("OemBatteryGuide.hintForManufacturer"))
        assertTrue(setup.contains("onDismissRequest = onDismiss"))
    }

    @Test
    fun oauthPendingState_isPersistedEncryptedBeforeBrowserAndRecoveredOnLifecycleEvents() {
        val oauth = repoFile("src/main/java/com/codegram/android/data/GitHubOAuthSessionManager.kt").readText()
        val saveIdx = oauth.indexOf("settings.savePendingGitHubOAuthCommit(tx.serialize())")
        val waitIdx = oauth.indexOf("GitHubAuthPhase.WAITING_FOR_USER", saveIdx)
        val pollIdx = oauth.indexOf("startCountdownAndPoll(tx)", saveIdx)
        assertTrue("Pending OAuth transaction must be synchronously saved", saveIdx >= 0)
        assertTrue("WAITING state only after encrypted save", waitIdx > saveIdx)
        assertTrue("Polling starts only after encrypted save", pollIdx > saveIdx)
        assertTrue(oauth.contains("tx.isExpired()"))
        assertTrue(oauth.contains("settings.clearPendingGitHubOAuth()"))
        assertTrue(oauth.contains("fun recoverPendingIfNeeded("))
        assertTrue(oauth.contains("fun cancelPendingAuth()"))
        assertTrue(oauth.contains("fun stopPollingForExit()"))
        assertTrue(oauth.contains("exchangeInFlight.compareAndSet(false, true)"))
        assertTrue("Mismatched state callback must be rejected", oauth.contains("callbackState != tx.stateToken"))
        val recoverStart = oauth.indexOf("fun recoverPendingIfNeeded(")
        val recoverExpired = oauth.substring(recoverStart, oauth.indexOf("private fun startCountdownAndPoll(", recoverStart))
        assertTrue("Process-death recovery must clear expired pending state", recoverExpired.contains("if (tx.isExpired())") && recoverExpired.contains("settings.clearPendingGitHubOAuth()"))
        val cancelStart = oauth.indexOf("fun cancelPendingAuth()")
        val cancelBlock = oauth.substring(cancelStart, oauth.indexOf("/** Stops polling coroutines on Exit", cancelStart))
        assertTrue("Cancel must stop polling and clear pending transaction", cancelBlock.contains("stopPollingJobsOnly()") && cancelBlock.contains("settings.clearPendingGitHubOAuth()"))
        val exitStart = oauth.indexOf("fun stopPollingForExit()")
        val exitBlock = oauth.substring(exitStart, oauth.indexOf("private fun stopPollingJobsOnly()", exitStart))
        assertTrue("Exit stops polling only and keeps pending OAuth recoverable", exitBlock.contains("stopPollingJobsOnly()") && !exitBlock.contains("clearPendingGitHubOAuth"))

        val settings = repoFile("src/main/java/com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settings.contains("TokenCipher.encrypt(clean)"))
        assertTrue(settings.contains("prefs.edit().putString(KEY_PENDING_GITHUB_OAUTH_ENC, enc).commit()"))
        assertTrue(settings.contains("fun clearPendingGitHubOAuth()"))
        assertTrue(settings.contains("prefs.getBoolean(KEY_KEEP_CPU_WAKELOCK, true)"))

        val main = repoFile("src/main/java/com/codegram/android/MainActivity.kt").readText()
        assertTrue(main.contains("handleIncomingIntent(intent, trigger = \"onCreate\")"))
        assertTrue(main.contains("handleIncomingIntent(intent, trigger = \"onNewIntent\")"))
        assertTrue(main.contains("trigger = \"onResume\""))
        assertTrue(main.contains("ON_RESUME"))
        assertTrue(main.contains("callbackState = intent?.data?.getQueryParameter(\"state\")"))
        assertFalse("No custom tabs anywhere in MainActivity", main.contains("CustomTabsIntent"))
    }
}
