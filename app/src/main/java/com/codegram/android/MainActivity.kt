package com.codegram.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.codegram.android.data.AppScreen
import com.codegram.android.data.MultiPhotoSelectionLogic
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ProjectPillFormatter
import com.codegram.android.data.ThemeMode
import com.codegram.android.navigation.BackExitDecision
import com.codegram.android.navigation.BackNavigationResolver
import com.codegram.android.navigation.DoubleBackExitController
import com.codegram.android.ui.components.CodeGramFloatingToast
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.runtime.ExternalUrlDispatcher
import com.codegram.android.runtime.StoragePermissionHelper
import com.codegram.android.ui.chat.ApprovalDialog
import com.codegram.android.ui.chat.InlinePermissionCard
import com.codegram.android.ui.chat.ChatScreen
import com.codegram.android.ui.chat.CodePreviewBottomSheet
import com.codegram.android.ui.chat.ConversationActionsSheet
import com.codegram.android.ui.chat.ConversationFilesBottomSheet
import com.codegram.android.ui.chat.DeleteConversationDialog
import com.codegram.android.ui.chat.GitCiBottomSheet
import com.codegram.android.ui.chat.McpAgentsBottomSheet
import com.codegram.android.ui.chat.MessageActionsBottomSheet
import com.codegram.android.ui.chat.ProjectBottomSheet
import com.codegram.android.ui.chat.RenameConversationDialog
import com.codegram.android.ui.chat.ReviewChangesFullScreen
import com.codegram.android.ui.chat.SelectBranchBottomSheet
import com.codegram.android.ui.chat.SubagentsBottomSheet
import com.codegram.android.ui.chat.SyntaxFileViewerFullScreen
import com.codegram.android.ui.chat.TurnActivityBottomSheet
import com.codegram.android.ui.drawer.InteractivePushDrawerContainer
import com.codegram.android.ui.drawer.NavigationDrawerContent
import com.codegram.android.ui.auth.AntigravitySignInScreen
import com.codegram.android.ui.onboarding.AgentPickerScreen
import com.codegram.android.ui.onboarding.AgentSignInScreen
import com.codegram.android.ui.onboarding.BaseSetupScreen
import com.codegram.android.ui.onboarding.WelcomeScreen
import com.codegram.android.ui.settings.AboutCodeGramScreen
import com.codegram.android.ui.settings.AgentsManagerScreen
import com.codegram.android.ui.settings.AppearanceScreen
import com.codegram.android.ui.settings.AboutAndLegalContent
import com.codegram.android.ui.settings.GitHubBuilderScreen
import com.codegram.android.ui.settings.ManagePluginsScreen
import com.codegram.android.ui.settings.McpPluginsScreen
import com.codegram.android.ui.settings.OpenSourceLicensesScreen
import com.codegram.android.ui.settings.PermissionsScreen
import com.codegram.android.ui.settings.PrivacyPolicyScreen
import com.codegram.android.ui.settings.SecurityScreen
import com.codegram.android.ui.settings.SettingsScreen
import com.codegram.android.ui.settings.TermsConditionsScreen
import com.codegram.android.ui.settings.UsageScreen
import com.codegram.android.ui.terminal.FullTerminalScreen
import com.codegram.android.ui.workspace.BuiltApkInstallCard
import com.codegram.android.ui.workspace.ContextualWorkspaceStrip
import com.codegram.android.ui.workspace.FilesEditorScreen
import com.codegram.android.ui.workspace.GitControlScreen
import com.codegram.android.ui.workspace.WebPreviewScreen
import com.codegram.android.ui.update.AgyCliUpdateScreen
import com.codegram.android.ui.update.AppUpdateScreen
import com.codegram.android.update.AgyCliUpdateState
import com.codegram.android.update.AppUpdateDownloadService
import com.codegram.android.update.AppUpdateUiState
import com.codegram.android.security.BiometricGuardController
import com.codegram.android.ui.security.CodeGramBiometricLockScreen
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramTheme
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val viewModel: CodeGramViewModel by viewModels()
    private var notificationPermissionRequestedOnce = false
    private var pendingCameraUri: Uri? = null
    private var pendingMicTestAfterPermission = false
    private var pendingJarvisAfterPermission = false
    private val liveVoiceTranscriber by lazy {
        com.codegram.android.runtime.LiveVoiceTranscriber(
            context = this,
            settings = (application as CodeGramApp).settings
        ) { msg ->
            viewModel.setVoiceListening(false)
            viewModel.showToast(msg)
        }
    }
    private val jarvisLiveController: com.codegram.android.runtime.JarvisLiveController
        get() = (application as CodeGramApp).jarvisLiveController

    private var showJarvisOverlayPromptDialog = mutableStateOf(false)

    private fun attachJarvisUiBridge() {
        val cgApp = application as CodeGramApp
        cgApp.jarvisUiBridge = object : CodeGramApp.JarvisUiBridge {
            override fun captureInAppWindowFrame(onResult: (String?) -> Unit) {
                com.codegram.android.voice.JarvisPixelCopyHelper.captureActivityWindowJpegBase64(
                    this@MainActivity,
                    onResult
                )
            }

            override suspend fun sendToAgy(prompt: String, mode: String): Map<String, Any?> =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    val s = viewModel.uiState.value
                    if (!s.baseRuntimeReady && s.isBaseSetupRunning) {
                        return@withContext mapOf(
                            "ok" to false,
                            "error" to "Linux runtime is still installing (${s.setupProgress.percent}%). Try again once ready."
                        )
                    }
                    val hasAuth = s.agyAccount.isSignedIn ||
                        s.agyVaultHasCredentials ||
                        s.installedAgents.any { it.authStatus != com.codegram.android.data.AuthStatus.SIGNED_OUT }
                    if (!hasAuth) {
                        return@withContext mapOf(
                            "ok" to false,
                            "error" to "Sign in to Antigravity CLI first in Account & Authentication."
                        )
                    }
                    val sessionMode = if (mode == "task") {
                        com.codegram.android.data.SessionMode.TASK
                    } else {
                        com.codegram.android.data.SessionMode.CHAT
                    }
                    val wasBusy = s.isGenerating || s.activeCiStatus.isNotBlank()
                    viewModel.setSessionMode(sessionMode)
                    viewModel.sendPrompt(prompt)
                    mapOf(
                        "ok" to true,
                        "status" to if (wasBusy) "queued" else "dispatched",
                        "mode" to mode,
                        "prompt_preview" to prompt.take(120)
                    )
                }

            override suspend fun stopActiveTurn(): Map<String, Any?> =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    viewModel.stopActiveTurn()
                    mapOf("ok" to true, "status" to "stop_requested")
                }

            override suspend fun getAppStatus(): Map<String, Any?> {
                val s = viewModel.uiState.value
                val activeAcct = s.savedAuthAccounts.firstOrNull { it.accountId == s.activeAuthAccountId }
                val quotaSummary = s.agyQuota?.let { q ->
                    listOfNotNull(
                        q.weekly?.let { "weekly ${it.remainingPercent}% remaining" },
                        q.fiveHour?.let { "5h ${it.remainingPercent}% remaining" }
                    ).joinToString(", ")
                }.orEmpty().ifBlank { "Not cached yet" }
                return mapOf(
                    "ok" to true,
                    "screen" to s.currentScreen.name,
                    "mode" to s.sessionMode.value,
                    "is_turn_running" to (s.isGenerating || s.activeCiStatus.isNotBlank()),
                    "active_account" to (activeAcct?.displayTitle ?: "None"),
                    "saved_account_count" to s.savedAuthAccounts.size,
                    "repo" to s.githubRepoSlug.ifBlank { "None" },
                    "branch" to s.activeBranch,
                    "quota_summary" to quotaSummary
                )
            }

            override suspend fun listSavedAccounts(): Map<String, Any?> {
                val s = viewModel.uiState.value
                val items = s.savedAuthAccounts.map { acct ->
                    "${acct.displayTitle} (id=${acct.accountId}, active=${acct.accountId == s.activeAuthAccountId}, needs_reauth=${acct.needsReauth})"
                }
                return mapOf("ok" to true, "count" to items.size, "accounts" to items.joinToString("; ").ifBlank { "No saved accounts" })
            }

            override suspend fun switchAccount(query: String): Map<String, Any?> {
                val s = viewModel.uiState.value
                val running = s.isGenerating || s.activeCiStatus.isNotBlank()
                if (!com.codegram.android.runtime.JarvisToolPolicy.canSwitchAccountNow(running)) {
                    return mapOf("ok" to false, "error" to "An agy turn is currently running. Ask the user to stop it before switching accounts.")
                }
                val refs = s.savedAuthAccounts.map {
                    com.codegram.android.runtime.JarvisToolPolicy.AccountRef(
                        accountId = it.accountId,
                        displayTitle = it.displayTitle,
                        email = it.email,
                        isActive = it.accountId == s.activeAuthAccountId
                    )
                }
                val match = com.codegram.android.runtime.JarvisToolPolicy.resolveAccountByQuery(refs, query)
                    ?: return mapOf("ok" to false, "error" to "No saved account matched '$query'. Available: ${refs.joinToString(", ") { it.displayTitle }}")
                if (match.isActive && refs.size <= 1) {
                    return mapOf("ok" to false, "error" to "Only 1 account (${match.displayTitle}) is saved in Auth Vault. Add another account first.")
                }
                if (match.isActive) {
                    return mapOf("ok" to true, "status" to "already_active", "account" to match.displayTitle)
                }
                return when (val switchRes = viewModel.switchAgyAccountAndVerify(match.accountId)) {
                    is com.codegram.android.data.AccountSwitchResult.Switched -> mapOf(
                        "ok" to true,
                        "status" to "switched",
                        "account" to switchRes.account.displayTitle,
                        "active_account_id" to switchRes.account.accountId,
                        "message" to "Account verified & switched to ${switchRes.account.displayTitle}."
                    )
                    is com.codegram.android.data.AccountSwitchResult.MissingAccount -> mapOf(
                        "ok" to false,
                        "error" to "Account '${match.displayTitle}' missing in Auth Vault."
                    )
                    is com.codegram.android.data.AccountSwitchResult.Failed -> mapOf(
                        "ok" to false,
                        "error" to switchRes.message
                    )
                }
            }

            override suspend fun compareAccountsQuota(): Map<String, Any?> {
                val s = viewModel.uiState.value
                val activeId = s.activeAuthAccountId
                val activeQuota = s.agyQuota
                val rows = s.savedAuthAccounts.map { acct ->
                    val q = s.agyQuotaByAccount[acct.accountId] ?: if (acct.accountId == activeId) activeQuota else null
                    val qText = q?.let {
                        listOfNotNull(
                            it.weekly?.let { w -> "weekly ${w.remainingPercent}%" },
                            it.fiveHour?.let { f -> "5h ${f.remainingPercent}%" }
                        ).joinToString("/")
                    }.orEmpty().ifBlank { "not cached" }
                    val score = q?.weekly?.remainingPercent ?: q?.fiveHour?.remainingPercent ?: -1
                    Triple(acct, "${acct.displayTitle}${if (acct.accountId == activeId) " [ACTIVE]" else ""}: $qText${if (acct.needsReauth) " (needs reauth)" else ""}", score)
                }
                val bestBackup = rows.filter { it.first.accountId != activeId && !it.first.needsReauth }
                    .maxByOrNull { it.third }
                val healthyInactiveCount = s.savedAuthAccounts.count { it.accountId != activeId && !it.needsReauth }
                return mapOf(
                    "ok" to true,
                    "count" to rows.size,
                    "active_weekly_pct" to activeQuota?.weekly?.remainingPercent,
                    "active_5h_pct" to activeQuota?.fiveHour?.remainingPercent,
                    "healthy_inactive_count" to healthyInactiveCount,
                    "recommended_backup" to (bestBackup?.first?.displayTitle.orEmpty()),
                    "summary" to rows.joinToString("; ") { it.second }.ifBlank { "No saved accounts" }
                )
            }

            override suspend fun openScreen(screen: String): Map<String, Any?> {
                val targetName = com.codegram.android.runtime.JarvisToolPolicy.parseTargetScreen(screen)
                    ?: return mapOf("ok" to false, "error" to "Unknown screen '$screen'.")
                val target = runCatching { AppScreen.valueOf(targetName) }.getOrNull()
                    ?: return mapOf("ok" to false, "error" to "Unavailable screen '$targetName'.")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    viewModel.navigateTo(target)
                }
                return mapOf("ok" to true, "screen" to target.name)
            }

            override suspend fun readActiveFile(): Map<String, Any?> {
                val s = viewModel.uiState.value
                val path = s.editorOpenFilePath?.takeIf { it.isNotBlank() }
                    ?: return mapOf("ok" to false, "error" to "No file currently open in Files editor.")
                val sanitized = com.codegram.android.runtime.JarvisToolOutputSanitizer.redactAndTruncate(s.editorText, 3200)
                return mapOf(
                    "ok" to true,
                    "path" to path,
                    "line_count" to s.editorText.lines().size,
                    "content" to sanitized
                )
            }

            override suspend fun runBuildCheck(): Map<String, Any?> {
                val s = viewModel.uiState.value
                val snap = s.liveBuildSnapshot
                return mapOf(
                    "ok" to true,
                    "is_generating" to s.isGenerating,
                    "active_ci_status" to s.activeCiStatus.ifBlank { "Idle" },
                    "repo" to snap.repoSlug.ifBlank { s.githubRepoSlug.ifBlank { "None" } },
                    "latest_run_number" to snap.runNumber,
                    "latest_status" to snap.status.ifBlank { "unknown" },
                    "latest_conclusion" to snap.conclusion.ifBlank { "none" },
                    "is_auto_fixing" to snap.isAutoFixing,
                    "detected_apks" to s.detectedBuiltApks.size
                )
            }

            override suspend fun triggerCi(reason: String): Map<String, Any?> {
                val s = viewModel.uiState.value
                val snap = s.liveBuildSnapshot
                val slug = snap.repoSlug.ifBlank { s.githubRepoSlug }.trim()
                if (slug.isBlank()) {
                    return mapOf("ok" to false, "error" to "No GitHub repository connected.")
                }
                if (snap.runId > 0L) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        viewModel.rerunCurrentBuildRun()
                    }
                    return mapOf("ok" to true, "status" to "ci_rerun_requested", "repo" to slug, "run_number" to snap.runNumber, "reason" to reason)
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    viewModel.refreshBuildStatusOnce()
                }
                return mapOf("ok" to true, "status" to "ci_refresh_requested", "repo" to slug, "reason" to reason)
            }

            override fun requestContactsPermission() {
                runOnUiThread {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.READ_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }
                }
            }
        }
    }

    private fun maybePromptOverlayPermissionOnce() {
        val cgApp = application as CodeGramApp
        val shouldPrompt = com.codegram.android.runtime.JarvisOverlayPolicy.shouldPromptOverlayOnce(
            alreadyPrompted = cgApp.settings.jarvisOverlayPromptedOnce,
            canDrawOverlays = cgApp.jarvisOverlayManager.canDrawOverlays(),
            sdkInt = android.os.Build.VERSION.SDK_INT
        )
        if (shouldPrompt) {
            cgApp.settings.jarvisOverlayPromptedOnce = true
            showJarvisOverlayPromptDialog.value = true
        }
    }

    private fun openOverlayPermissionSettingsSafely() {
        runCatching {
            val intent = Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }.onFailure {
            viewModel.showToast("Overlay settings unavailable — using in-app Jarvis bubble")
        }
    }
    private val biometricGuardController by lazy {
        BiometricGuardController(
            initialEnabled = (application as CodeGramApp).settings.biometricLockEnabled
        )
    }

    private fun triggerBiometricPrompt(manual: Boolean = false) {
        val guardState = biometricGuardController.state.value
        if (!guardState.isLocked || guardState.isPromptShowing) return
        if (!manual && !biometricGuardController.consumeAutoPromptOnForeground()) return
        val manager = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            biometricGuardController.onBiometricUnavailable(
                "Biometric or device screen lock is unavailable on this device."
            )
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    biometricGuardController.onAuthSucceeded()
                }

                override fun onAuthenticationFailed() {
                    biometricGuardController.onAuthFailed("Authentication failed. Try again.")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    biometricGuardController.onAuthErrorOrCancelled(
                        isUserCancelled = userCancelled,
                        message = errString.toString()
                    )
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock CodeGram")
            .setSubtitle("Verify your identity to access your workspace & tokens")
            .setAllowedAuthenticators(authenticators)
            .build()
        biometricGuardController.onPromptLaunched()
        runCatching { prompt.authenticate(info) }.onFailure { err ->
            biometricGuardController.onAuthErrorOrCancelled(
                isUserCancelled = false,
                message = err.message ?: "Unable to start biometric prompt"
            )
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshBatteryOptAndCrashState()
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val runMicTest = pendingMicTestAfterPermission
        val startJarvis = pendingJarvisAfterPermission
        pendingMicTestAfterPermission = false
        pendingJarvisAfterPermission = false
        if (!granted) {
            viewModel.showToast("Microphone permission denied")
        } else if (startJarvis) {
            endVoiceBeforeThreadChange()
            jarvisLiveController.startSession()
        } else if (runMicTest) {
            liveVoiceTranscriber.runMicTest()
        } else {
            startSpeechRecognition()
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCameraCapture() else viewModel.showToast("Camera permission denied")
    }

    private val contactsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.showToast("Contacts access enabled for Jarvis")
        } else {
            viewModel.showToast("Contacts permission denied")
        }
    }

    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { saved ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (saved && uri != null) {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "camera_${System.currentTimeMillis()}.jpg"
            viewModel.attachImageUris(listOf(uri to name))
        }
    }

    private val multiImagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE)
    ) { uris ->
        handlePickedImages(uris)
    }

    private val singleImagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            handlePickedImages(listOf(uri))
        }
    }

    private val dynamicMaxPhotoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            handlePickedImages(extractPickedImageUris(result.data))
        }
    }

    private val legacyMultiImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            handlePickedImages(extractPickedImageUris(result.data))
        }
    }

    private fun extractPickedImageUris(data: Intent?): List<Uri> {
        if (data == null) return emptyList()
        val collected = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { collected.add(it) }
            }
        }
        data.data?.let { single ->
            if (collected.none { it == single }) collected.add(single)
        }
        return collected
    }

    private fun handlePickedImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val now = System.currentTimeMillis()
        val named = uris.mapIndexed { idx, uri ->
            val name = queryDisplayName(uri) ?: "photo_${idx + 1}_$now.jpg"
            uri to name
        }
        viewModel.attachImageUris(named)
    }

    private fun launchLegacyMultiImagePicker() {
        runCatching {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                putExtra(Intent.EXTRA_LOCAL_ONLY, false)
            }
            legacyMultiImageLauncher.launch(Intent.createChooser(intent, "Select photos"))
        }.onFailure {
            viewModel.showToast("Could not open photo picker")
        }
    }

    private fun launchMultiImagePicker() {
        val remaining = MultiPhotoSelectionLogic.remainingSlots(viewModel.uiState.value.attachments)
        if (remaining <= 0) {
            viewModel.showToast("Maximum ${MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE} images per message")
            return
        }
        if (remaining == 1) {
            runCatching {
                singleImagePickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }.onFailure {
                launchLegacyMultiImagePicker()
            }
            return
        }
        if (remaining < MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)
        ) {
            runCatching {
                val intent = Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    type = "image/*"
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, remaining)
                }
                dynamicMaxPhotoPickerLauncher.launch(intent)
            }.onFailure {
                runCatching {
                    multiImagePickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }.onFailure {
                    launchLegacyMultiImagePicker()
                }
            }
            return
        }
        if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
            runCatching {
                multiImagePickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }.onFailure {
                launchLegacyMultiImagePicker()
            }
        } else {
            launchLegacyMultiImagePicker()
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(uri) ?: "attachment_${System.currentTimeMillis()}"
            viewModel.attachUri(uri, name, isImage = false)
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    private var pendingExportSkillIds: List<String>? = null

    private val importSkillZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(uri) ?: "skill.zip"
            viewModel.importSkillZipFromUri(uri, name)
        }
    }

    private val exportSkillsZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val ids = pendingExportSkillIds
        pendingExportSkillIds = null
        if (uri != null) {
            viewModel.exportSkillsZipToUri(uri, ids)
        }
    }

    private val importPluginZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.installPluginZipFromUri(uri)
    }

    private val importBrainJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBrainMemoriesFromUri(uri)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun continueDownloadInBackgroundInApp() {
        if (!ForegroundRuntimeService.isRunning) {
            ForegroundRuntimeService.start(this, acquireWakeLock = true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted && !notificationPermissionRequestedOnce) {
                notificationPermissionRequestedOnce = true
                runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
        viewModel.backgroundDownloadToChat()
    }

    private fun handleCameraAction() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) launchCameraCapture() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun launchCameraCapture() {
        val uri = viewModel.createCameraOutputUri()
        if (uri == null) {
            viewModel.showToast("Camera storage unavailable")
            return
        }
        pendingCameraUri = uri
        runCatching { cameraCaptureLauncher.launch(uri) }
            .onFailure {
                pendingCameraUri = null
                viewModel.showToast("Could not open camera")
            }
    }

    private fun toggleVoiceInput() {
        if (liveVoiceTranscriber.state.value.isListening) {
            if (liveVoiceTranscriber.state.value.isTranscribing) return
            liveVoiceTranscriber.stopAndTranscribe { combined, engineUsed ->
                viewModel.setVoiceListening(false)
                viewModel.updateDraft(combined, hydrateComposer = true)
                if (engineUsed.isNotBlank()) {
                    viewModel.showToast("Transcribed via $engineUsed")
                }
            }
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) startSpeechRecognition() else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startMicTestWithPermission() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            liveVoiceTranscriber.runMicTest()
        } else {
            pendingMicTestAfterPermission = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startSpeechRecognition() {
        val currentDraft = viewModel.uiState.value.draftText
        viewModel.setVoiceListening(true)
        val resolved = liveVoiceTranscriber.resolveActiveEngine()
        if (resolved.usedMissingKeyFallback && resolved.statusNotice.isNotBlank()) {
            viewModel.showToast(resolved.statusNotice)
        }
        liveVoiceTranscriber.start(
            initialDraft = currentDraft,
            onPartialCombined = { combined ->
                viewModel.updateDraft(combined, hydrateComposer = true)
            },
            onAutoComplete = { combined, engineUsed ->
                viewModel.setVoiceListening(false)
                viewModel.updateDraft(combined, hydrateComposer = true)
                if (engineUsed.isNotBlank()) {
                    viewModel.showToast("Transcribed via $engineUsed")
                }
            }
        )
    }

    /**
     * Ends dictation immediately (background / screen dispose / thread switch),
     * keeps captured text in the original thread draft, and never auto-sends.
     */
    private fun endVoicePreservingDraft(): String? {
        val preserved = liveVoiceTranscriber.endForBackground() ?: return null
        viewModel.setVoiceListening(false)
        viewModel.updateDraft(preserved, hydrateComposer = true)
        return preserved
    }

    private fun endVoiceBeforeThreadChange() {
        val preserved = endVoicePreservingDraft()
        if (preserved != null) {
            viewModel.flushCurrentDraftNow()
        }
    }

    private fun navigateStoppingVoice(screen: AppScreen) {
        endVoiceBeforeThreadChange()
        viewModel.navigateTo(screen)
    }

    private fun requestBatteryOptimizationExemption() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                runCatching {
                    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(details)
                }
            }
        }
    }

    private fun requestNotificationPermissionOrSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                return
            }
        }
        runCatching {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        }.onFailure {
            runCatching {
                val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(details)
            }
        }
    }

    private fun requestAllFilesAccess() {
        runCatching {
            startActivity(StoragePermissionHelper.createAllFilesAccessIntent(this))
        }.onFailure {
            runCatching { startActivity(StoragePermissionHelper.createFallbackAllFilesIntent()) }
        }
    }

    private fun openExternalUrl(url: String) {
        // Manual user action: validated http/https only, always allowed to reopen
        // even if the same login URL was auto-opened moments ago.
        if (!ExternalUrlDispatcher.openManual(this, url)) {
            viewModel.showToast("Could not open browser")
        }
    }

    private fun shareFileContent(fileName: String, content: String) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, fileName)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                putExtra(Intent.EXTRA_TEXT, content)
            }
            startActivity(Intent.createChooser(send, "Share $fileName"))
        }.onFailure {
            viewModel.showToast("Share unavailable")
        }
    }

    private fun openExportedCanvasArtifact(artifact: com.codegram.android.data.CanvasArtifact) {
        runCatching {
            val src = java.io.File(artifact.hostPath)
            if (!src.isFile || src.length() <= 0L) {
                viewModel.showToast("File not found")
                return
            }
            val openDir = java.io.File(cacheDir, "canvas_share").apply { mkdirs() }
            val staged = java.io.File(openDir, src.name)
            src.copyTo(staged, overwrite = true)
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "${packageName}.fileprovider", staged)
            val mime = com.codegram.android.data.DeliverableManager.mimeTypeForExtension(
                src.extension.ifBlank { artifact.type.value }
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, "Open ${artifact.fileName}"))
        }.onFailure {
            shareCanvasArtifact(artifact)
        }
    }

    private fun shareCanvasArtifact(artifact: com.codegram.android.data.CanvasArtifact) {
        runCatching {
            val src = java.io.File(artifact.hostPath)
            if (!src.isFile || src.length() <= 0L) {
                viewModel.showToast("File not found")
                return
            }
            val shareDir = java.io.File(cacheDir, "canvas_share").apply { mkdirs() }
            val staged = java.io.File(shareDir, src.name)
            src.copyTo(staged, overwrite = true)
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "${packageName}.fileprovider", staged)
            val mime = com.codegram.android.data.DeliverableManager.mimeTypeForExtension(
                src.extension.ifBlank { artifact.type.value }
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, artifact.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Share ${artifact.fileName}"))
        }.onFailure {
            viewModel.showToast("Share unavailable")
        }
    }

    private fun copyCanvasCode(artifact: com.codegram.android.data.CanvasArtifact, sourceText: String) {
        val textToCopy = if (artifact.type == com.codegram.android.data.CanvasArtifactType.PDF) {
            com.codegram.android.data.CanvasArtifactLogic.extractReadablePdfText(java.io.File(artifact.hostPath))
        } else {
            sourceText
        }
        if (textToCopy.isBlank()) {
            viewModel.showToast("No selectable text to copy")
            return
        }
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText(artifact.fileName, textToCopy))
        viewModel.showToast("Copied to clipboard")
    }

    private fun openDeliverable(deliverable: com.codegram.android.data.DeliverableFile) {
        com.codegram.android.data.CanvasArtifactLogic.fromDeliverable("open", deliverable)?.let { art ->
            viewModel.openCanvasArtifact(art)
            return
        }
        if (deliverable.extension in setOf("json", "csv")) {
            viewModel.openFullFileViewer(deliverable.guestPath)
            return
        }
        runCatching {
            val file = java.io.File(deliverable.hostPath)
            if (!file.isFile || file.length() <= 0L) {
                viewModel.showToast("File not found")
                return
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            val mime = com.codegram.android.data.DeliverableManager.mimeTypeForExtension(deliverable.extension)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(viewIntent)
        }.onFailure {
            viewModel.showToast("No app found to open .${deliverable.extension} file")
        }
    }

    private fun installApkArtifact(meta: com.codegram.android.data.ApkArtifactMeta) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            viewModel.showToast("Allow Install unknown apps for CodeGram, then tap Install again")
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            return
        }
        val apkFile = java.io.File(meta.stagedPath)
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            viewModel.showToast("APK file missing — tap Download again")
            return
        }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "${packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        }.onFailure {
            viewModel.showToast("Unable to launch Android installer")
        }
    }

    private fun openInstalledApp(pkgName: String) {
        if (pkgName.isBlank()) return
        val launch = packageManager.getLaunchIntentForPackage(pkgName)
        if (launch != null) {
            runCatching { startActivity(launch) }.onFailure { viewModel.showToast("Could not launch app") }
        } else {
            viewModel.showToast("App is not launchable")
        }
    }

    private fun copyCrashLogToClipboard() {
        val log = viewModel.getLastCrashLog()
        if (log.isNullOrBlank()) {
            viewModel.showToast("No crash log found")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CodeGram Crash Log", log))
        viewModel.showToast("Crash log copied")
    }

    override fun onStart() {
        super.onStart()
        val cgApp = application as CodeGramApp
        cgApp.isAppInForeground = true
        attachJarvisUiBridge()
        cgApp.jarvisOverlayManager.hide()
        cgApp.ensureCliBridgeStarted()
        biometricGuardController.onConfigChanged(cgApp.settings.biometricLockEnabled)
        if (biometricGuardController.isLocked) {
            triggerBiometricPrompt(manual = false)
        }
    }

    override fun onResume() {
        super.onResume()
        // Lifecycle ON_RESUME: recover any pending encrypted GitHub OAuth transaction
        // after returning from the external browser (also handled in onCreate/onNewIntent).
        viewModel.refreshBatteryOptAndCrashState()
        val app = application as CodeGramApp
        app.cliAuthController.restorePendingIfNeeded()
        app.gitHubOAuthManager.recoverPendingIfNeeded(
            trigger = "onResume",
            callbackState = intent?.data?.getQueryParameter("state")
        )
        app.appUpdateManager.onResumeCheckPendingInstall()
        app.updateManager.onResumeCheckPendingInstall()
    }

    override fun onPause() {
        viewModel.flushCurrentDraftNow()
        super.onPause()
    }

    override fun onStop() {
        val cgApp = application as CodeGramApp
        cgApp.isAppInForeground = false
        if (cgApp.jarvisLiveController.isSessionActive() && cgApp.jarvisOverlayManager.canDrawOverlays()) {
            val st = cgApp.jarvisLiveController.state.value
            cgApp.jarvisOverlayManager.showOrUpdate(
                state = st.connectionState,
                isMuted = st.isMuted,
                visionState = st.visionState,
                faceMood = st.faceMood,
                faceStyle = st.brainConfig.bubbleFaceStyle,
                outputRms = st.outputRms
            )
        }
        endVoicePreservingDraft()
        viewModel.flushCurrentDraftNow()
        // Re-lock on background without interrupting foreground-service background builds.
        biometricGuardController.onAppBackgrounded()
        super.onStop()
    }

    override fun onDestroy() {
        val cgApp = application as CodeGramApp
        cgApp.jarvisUiBridge = null
        viewModel.flushCurrentDraftNow()
        liveVoiceTranscriber.destroy()
        super.onDestroy()
    }

    private fun openJarvisLive() {
        endVoiceBeforeThreadChange()
        jarvisLiveController.syncPreferences()
        jarvisLiveController.setSurfaceMode(com.codegram.android.runtime.JarvisSurfaceMode.FULL_STAGE)
        maybePromptOverlayPermissionOnce()
        viewModel.navigateTo(AppScreen.JARVIS_LIVE)
    }

    private fun startJarvisWithPermissionCheck() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            endVoiceBeforeThreadChange()
            jarvisLiveController.startSession()
        } else {
            pendingJarvisAfterPermission = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun handleIncomingIntent(incoming: Intent?, trigger: String = "intent") {
        if (incoming == null) return
        val app = application as CodeGramApp
        app.gitHubOAuthManager.recoverPendingIfNeeded(
            trigger = trigger,
            callbackState = incoming.data?.getQueryParameter("state")
        )
        if (incoming.getBooleanExtra(EXTRA_OPEN_JARVIS, false)) {
            openJarvisLive()
        }
        if (incoming.getBooleanExtra(AppUpdateDownloadService.EXTRA_OPEN_UPDATE_SCREEN, false)) {
            app.appUpdateManager.reopenUpdateScreenIfActive()
            return
        }
        val shouldNav = incoming.getBooleanExtra(
            ForegroundRuntimeService.EXTRA_NAVIGATE_DOWNLOAD_SCREEN,
            false
        )
        if (shouldNav) {
            val target = incoming.getStringExtra(ForegroundRuntimeService.EXTRA_DOWNLOAD_TARGET)
            viewModel.handleNotificationDownloadIntent(target)
            return
        }
        val chatId = incoming.getStringExtra(com.codegram.android.pty.CodeGramWorkspaceService.EXTRA_CHAT_ID)
        if (!chatId.isNullOrBlank()) {
            endVoiceBeforeThreadChange()
            viewModel.openConversationById(chatId)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, trigger = "onNewIntent")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val st = viewModel.uiState.value
        outState.putString(STATE_ROUTE, st.currentScreen.name)
        outState.putString(STATE_CHAT_ID, st.activeConversationId)
        outState.putString(STATE_SESSION_MODE, st.sessionMode.value)
        val settings = (application as CodeGramApp).settings
        outState.putInt(STATE_SCROLL_INDEX, settings.lastScrollIndex)
        outState.putInt(STATE_SCROLL_OFFSET, settings.lastScrollOffset)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        (application as CodeGramApp).ensureCliBridgeStarted()
        if (savedInstanceState != null) {
            viewModel.restoreSavedInstanceState(
                routeName = savedInstanceState.getString(STATE_ROUTE),
                chatId = savedInstanceState.getString(STATE_CHAT_ID),
                modeValue = savedInstanceState.getString(STATE_SESSION_MODE),
                scrollIndex = savedInstanceState.getInt(STATE_SCROLL_INDEX, 0),
                scrollOffset = savedInstanceState.getInt(STATE_SCROLL_OFFSET, 0)
            )
        }
        // Release the Android 12+ system splash immediately so the branded Compose splash
        // renders on frame 1 with zero empty black launch gap and zero duplicate logo.
        splashScreen.setOnExitAnimationListener { splashViewProvider ->
            runCatching { splashViewProvider.remove() }
        }
        enableEdgeToEdge()
        val appForService = application as CodeGramApp
        appForService.ensureUrlBridgePollerStarted()
        com.codegram.android.pty.CodeGramWorkspaceService.ensureStarted(
            context = this,
            holdWakeLock = appForService.settings.keepCpuWakeLockEnabled
        )
        biometricGuardController.onConfigChanged(appForService.settings.biometricLockEnabled)
        handleIncomingIntent(intent, trigger = "onCreate")

        setContent {
            val state by viewModel.uiState.collectAsState()
            val biometricState by biometricGuardController.state.collectAsState()
            val appInstance = application as CodeGramApp
            val appUpdateMgr = appInstance.appUpdateManager
            val appUpdateState by appUpdateMgr.state.collectAsState()
            val appUpdateScreenVisible by appUpdateMgr.isScreenVisible.collectAsState()
            val agyUpdateMgr = appInstance.agyCliUpdateManager
            val agyUpdateState by agyUpdateMgr.state.collectAsState()
            val agyUpdateScreenVisible by agyUpdateMgr.isScreenVisible.collectAsState()
            var isMenuOpen by remember { mutableStateOf(false) }
            LaunchedEffect(biometricState.isLocked) {
                if (biometricState.isLocked) isMenuOpen = false
            }
            val doubleBackExit = remember { DoubleBackExitController() }
            LaunchedEffect(state.currentScreen, isMenuOpen, state.showReviewChanges, state.showBuildStatusSheet, state.fullFileViewerPath, state.activeCanvasArtifact) {
                if (state.currentScreen != AppScreen.MAIN_CHAT || isMenuOpen || state.showReviewChanges || state.showBuildStatusSheet || state.fullFileViewerPath != null || state.activeCanvasArtifact != null) {
                    doubleBackExit.reset()
                }
            }

            LaunchedEffect(Unit) {
                appUpdateMgr.checkForUpdates(manual = false)
            }
            LaunchedEffect(Unit) {
                appInstance.exitAppTaskEvents.collect {
                    finishAndRemoveTask()
                }
            }
            LaunchedEffect(state.baseRuntimeReady) {
                if (state.baseRuntimeReady) {
                    agyUpdateMgr.checkForUpdates(manual = false)
                }
            }
            val pendingOpenUrl by appInstance.pendingOpenUrl.collectAsState()
            LaunchedEffect(pendingOpenUrl) {
                val url = pendingOpenUrl
                if (!url.isNullOrBlank()) {
                    appInstance.consumePendingOpenUrl()
                    openExternalUrl(url)
                }
            }
            val effectiveDark = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(effectiveDark) {
                val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !effectiveDark
                controller.isAppearanceLightNavigationBars = !effectiveDark
            }

            LaunchedEffect(state.keepScreenAwake) {
                if (state.keepScreenAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            CodeGramTheme(darkTheme = effectiveDark) {
                // Hard Security Gate: when locked, NEVER compose Home, Chat, Drawer, or Settings underneath.
                if (biometricState.isLocked) {
                    BackHandler(enabled = true) { finish() }
                    CodeGramBiometricLockScreen(
                        authError = biometricState.lastAuthError,
                        onUnlock = { triggerBiometricPrompt(manual = true) }
                    )
                    return@CodeGramTheme
                }

                if (appUpdateScreenVisible) {
                    AppUpdateScreen(
                        updateState = appUpdateState,
                        onStartDownload = { rel -> appUpdateMgr.startDownload(rel) },
                        onDownloadInBackground = { appUpdateMgr.minimizeToBackground() },
                        onDismissOptional = { appUpdateMgr.dismissOptionalUpdate() },
                        onRequestInstallPermission = {
                            runCatching { startActivity(appUpdateMgr.createUnknownSourcesIntent()) }
                        },
                        onInstallNow = { ready -> appUpdateMgr.launchApkInstaller(ready.apkFile) },
                        onRetry = { rel -> appUpdateMgr.startDownload(rel) }
                    )
                    return@CodeGramTheme
                }

                if (agyUpdateScreenVisible) {
                    AgyCliUpdateScreen(
                        state = agyUpdateState,
                        onDownloadUpdate = { info -> agyUpdateMgr.startUpgrade(info, background = false) },
                        onDownloadInBackground = { info ->
                            if (agyUpdateState is AgyCliUpdateState.Upgrading) {
                                agyUpdateMgr.moveUpgradeToBackground()
                            } else {
                                agyUpdateMgr.startUpgrade(info, background = true)
                            }
                        },
                        onSkipVersion = { ver -> agyUpdateMgr.skipVersion(ver) },
                        onDone = { agyUpdateMgr.dismissScreen() }
                    )
                    return@CodeGramTheme
                }

                val isCheckingBootstrap = state.isBootstrapping ||
                    state.bootstrapState == com.codegram.android.data.BootstrapReadiness.CHECKING
                var showSplashOverlay by remember { mutableStateOf(isCheckingBootstrap) }
                LaunchedEffect(isCheckingBootstrap) {
                    if (!isCheckingBootstrap) {
                        showSplashOverlay = false
                    }
                }

                if (state.showFirstOpenSetupPopup && !isCheckingBootstrap) {
                    com.codegram.android.ui.settings.BackgroundSetupDialog(
                        notificationsGranted = state.notificationsGranted,
                        isIgnoringBatteryOpt = state.isIgnoringBatteryOpt,
                        cpuWakeLockEnabled = state.cpuWakeLockEnabled,
                        onRequestNotifications = { requestNotificationPermissionOrSettings() },
                        onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                        onDismiss = { viewModel.dismissBackgroundSetupPopup() }
                    )
                }

                Box(modifier = Modifier.fillMaxSize()) {
                if (!isCheckingBootstrap) {

                // Priority 4 (lowest): Root screen Double-Back-to-Exit (2000ms window).
                // Calls finish() cleanly (NEVER moveTaskToBack) so foreground build services keep running.
                val parentScreen = BackNavigationResolver.resolveParentScreen(state.currentScreen)
                BackHandler(enabled = parentScreen == null) {
                    when (doubleBackExit.onBackPressed()) {
                        BackExitDecision.ShouldWarn -> {
                            viewModel.clearToast()
                            viewModel.showToast(DoubleBackExitController.EXIT_HINT)
                        }
                        BackExitDecision.ShouldExit -> {
                            viewModel.clearToast()
                            viewModel.onExplicitExit()
                            finish()
                        }
                    }
                }

                // Priority 3: Sub-screens & workspace sections navigate cleanly to parent
                // without killing running background agy/CI sessions.
                BackHandler(
                    enabled = parentScreen != null &&
                        !(state.openedFromNotificationToDownload &&
                            (state.currentScreen == AppScreen.ONBOARDING_BASE_SETUP ||
                                state.currentScreen == AppScreen.ONBOARDING_AGENT_PICKER))
                ) {
                    doubleBackExit.reset()
                    if (state.currentScreen == AppScreen.AGY_SIGN_IN) {
                        viewModel.cancelAgentSignIn()
                    } else {
                        parentScreen?.let { viewModel.navigateTo(it) }
                    }
                }

                // System Back from About & Legal screens returns cleanly to Settings.
                BackHandler(
                    enabled = state.currentScreen == AppScreen.SETTINGS_ABOUT ||
                        state.currentScreen == AppScreen.SETTINGS_TERMS ||
                        state.currentScreen == AppScreen.SETTINGS_PRIVACY ||
                        state.currentScreen == AppScreen.SETTINGS_LICENSES
                ) {
                    viewModel.navigateTo(AppScreen.SETTINGS)
                }

                // System Back from notification-opened live download screen returns cleanly to Chat
                // without interrupting the running background download.
                BackHandler(
                    enabled = state.openedFromNotificationToDownload &&
                        (state.currentScreen == AppScreen.ONBOARDING_BASE_SETUP ||
                            state.currentScreen == AppScreen.ONBOARDING_AGENT_PICKER)
                ) {
                    doubleBackExit.reset()
                    viewModel.returnToChatFromDownloadScreen()
                }

                val isWorkspaceGroup = state.currentScreen in setOf(
                    AppScreen.MAIN_CHAT, AppScreen.FILES, AppScreen.TERMINAL, AppScreen.GIT, AppScreen.PREVIEW
                )
                androidx.compose.animation.AnimatedContent(
                    targetState = state.currentScreen,
                    transitionSpec = {
                        val enteringSection = targetState != AppScreen.MAIN_CHAT && initialState == AppScreen.MAIN_CHAT
                        val returningChat = targetState == AppScreen.MAIN_CHAT && initialState != AppScreen.MAIN_CHAT
                        if (isWorkspaceGroup && (enteringSection || returningChat)) {
                            val dir = if (enteringSection) 1 else -1
                            androidx.compose.animation.ContentTransform(
                                targetContentEnter = androidx.compose.animation.slideInHorizontally(
                                    animationSpec = androidx.compose.animation.core.tween(240)
                                ) { w -> (w / 4) * dir } + androidx.compose.animation.fadeIn(
                                    animationSpec = androidx.compose.animation.core.tween(200)
                                ),
                                initialContentExit = androidx.compose.animation.slideOutHorizontally(
                                    animationSpec = androidx.compose.animation.core.tween(220)
                                ) { w -> -(w / 5) * dir } + androidx.compose.animation.fadeOut(
                                    animationSpec = androidx.compose.animation.core.tween(160)
                                )
                            )
                        } else {
                            androidx.compose.animation.ContentTransform(
                                targetContentEnter = androidx.compose.animation.fadeIn(
                                    animationSpec = androidx.compose.animation.core.tween(160)
                                ),
                                initialContentExit = androidx.compose.animation.fadeOut(
                                    animationSpec = androidx.compose.animation.core.tween(120)
                                )
                            )
                        }
                    },
                    label = "screenTransition"
                ) { activeScreen ->
                when (activeScreen) {
                    AppScreen.ONBOARDING_WELCOME -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WelcomeScreen(onGetStarted = { viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP) })
                            CodeGramFloatingToast(
                                message = state.statusToast,
                                onDismiss = { viewModel.clearToast() }
                            )
                        }
                    }

                    AppScreen.ONBOARDING_BASE_SETUP -> {
                        BaseSetupScreen(
                            progress = state.setupProgress,
                            isRunning = state.isBaseSetupRunning,
                            needsRecovery = state.needsSetupRecovery,
                            isRepairRunning = state.isRepairRunning,
                            onStartOrRetry = { viewModel.startBaseLinuxSetup(resetFirst = false) },
                            onResetAndRetry = { viewModel.startBaseLinuxSetup(resetFirst = true) },
                            onSoftRepair = { viewModel.runSoftRepair() },
                            onDownloadInBackground = { continueDownloadInBackgroundInApp() },
                            onBack = {
                                if (state.openedFromNotificationToDownload) {
                                    viewModel.returnToChatFromDownloadScreen()
                                } else {
                                    viewModel.navigateTo(AppScreen.ONBOARDING_WELCOME)
                                }
                            }
                        )
                    }

                    AppScreen.ONBOARDING_AGENT_PICKER -> {
                        AgentPickerScreen(
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            installProgress = state.agentInstalls,
                            onDownloadAgent = { viewModel.installAgent(it) },
                            onSelectAgent = { viewModel.selectActiveAgent(it) },
                            onDownloadInBackground = { continueDownloadInBackgroundInApp() },
                            onContinue = { viewModel.continueFromAgentPicker() },
                            onBack = {
                                if (state.openedFromNotificationToDownload) {
                                    viewModel.returnToChatFromDownloadScreen()
                                } else {
                                    viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP)
                                }
                            }
                        )
                    }

                    AppScreen.ONBOARDING_SIGN_IN -> {
                        AgentSignInScreen(
                            activeAgentId = state.activeAgentId,
                            authStatusMessage = state.authStatusMessage,
                            verifyButtonState = state.verifyButtonState,
                            verifyError = state.verifyError,
                            authShakeTrigger = state.authShakeTrigger,
                            oauthLaunching = state.oauthLaunching,
                            oauthUrlDetected = state.oauthUrlDetected,
                            authLog = state.authLog,
                            onStartOAuth = { ctx -> viewModel.launchAgentOAuth(ctx) },
                            onVerifyCode = { input -> viewModel.submitAuthCodeOrKey(input) },
                            onClearVerifyError = { viewModel.clearVerifyError() },
                            onSwitchAgent = { viewModel.cancelAgentSignIn(AppScreen.ONBOARDING_AGENT_PICKER) },
                            onBack = { viewModel.cancelAgentSignIn(AppScreen.ONBOARDING_AGENT_PICKER) }
                        )
                    }

                    AppScreen.AGY_SIGN_IN -> {
                        AntigravitySignInScreen(
                            activeAgentId = state.activeAgentId,
                            authStatusMessage = state.authStatusMessage,
                            verifyButtonState = state.verifyButtonState,
                            verifyError = state.verifyError,
                            authShakeTrigger = state.authShakeTrigger,
                            oauthLaunching = state.oauthLaunching,
                            oauthUrlDetected = state.oauthUrlDetected,
                            onStartOAuth = { ctx -> viewModel.launchAgentOAuth(ctx) },
                            onVerifyCode = { input -> viewModel.submitAuthCodeOrKey(input) },
                            onClearVerifyError = { viewModel.clearVerifyError() },
                            onCancel = { viewModel.cancelAgentSignIn() }
                        )
                    }

                    AppScreen.MAIN_CHAT -> {
                        val activeConv = state.conversations.firstOrNull { it.id == state.activeConversationId }
                        val selectedModelLabel = com.codegram.android.data.AgentModelDiscoveryParser
                            .shortModelDisplayName(state.selectedModelId, state.availableModels)

                        // Priority 2: Full-screen interactive 1:1 push Navigation Drawer
                        BackHandler(enabled = isMenuOpen) {
                            doubleBackExit.reset()
                            isMenuOpen = false
                        }
                        InteractivePushDrawerContainer(
                            isOpen = isMenuOpen,
                            onOpenChange = { open ->
                                if (biometricState.drawerGesturesEnabled || !open) {
                                    isMenuOpen = open
                                }
                            },
                            gesturesEnabled = biometricState.drawerGesturesEnabled,
                            mainContent = {
                                ChatScreen(
                                activeAgentId = state.activeAgentId,
                                activeConversationId = state.activeConversationId,
                                activeConversationTitle = activeConv?.title,
                                initialScrollIndex = state.initialScrollIndex,
                                initialScrollOffset = state.initialScrollOffset,
                                onScrollPositionChanged = { idx, off -> viewModel.onChatScrollPositionChanged(idx, off) },
                                sessionMode = state.sessionMode,
                                onSelectSessionMode = {
                                    endVoiceBeforeThreadChange()
                                    viewModel.setSessionMode(it)
                                },
                                messages = state.messages,
                                isLoadingMessages = state.isLoadingMessages,
                                attachments = state.attachments,
                                isGenerating = state.isGenerating,
                                isStopping = state.isStopping,
                                isListeningVoice = state.isListeningVoice,
                                liveVoiceState = liveVoiceTranscriber.state.collectAsState().value,
                                onCancelVoice = {
                                    // Guard double-taps / stale taps after a Stop or Send already completed.
                                    if (liveVoiceTranscriber.state.value.isListening) {
                                        val restored = liveVoiceTranscriber.cancel()
                                        viewModel.setVoiceListening(false)
                                        viewModel.updateDraft(restored, hydrateComposer = true)
                                    }
                                },
                                onStopVoice = {
                                    liveVoiceTranscriber.stopAndTranscribe { combined, engineUsed ->
                                        viewModel.setVoiceListening(false)
                                        viewModel.updateDraft(combined, hydrateComposer = true)
                                        if (engineUsed.isNotBlank()) {
                                            viewModel.showToast("Transcribed via $engineUsed")
                                        }
                                    }
                                },
                                onSendVoice = {
                                    liveVoiceTranscriber.sendAndTranscribe { combined, engineUsed ->
                                        viewModel.setVoiceListening(false)
                                        val clean = combined.trim()
                                        if (clean.isNotBlank() && engineUsed.isNotBlank()) {
                                            // Put the transcript in composer state first so a running
                                            // thread enqueue or validation failure never drops dictated text.
                                            viewModel.updateDraft(combined, hydrateComposer = true)
                                            viewModel.sendPrompt(clean)
                                        } else {
                                            viewModel.updateDraft(combined, hydrateComposer = true)
                                        }
                                    }
                                },
                                onVoiceScreenDispose = { endVoiceBeforeThreadChange() },
                                activeConversationPinned = activeConv?.pinned == true,
                                activeConversationArchived = activeConv?.archived == true,
                                statusToast = state.statusToast,
                                workspacePath = state.workspacePath,
                                githubRepoSlug = state.githubRepoSlug,
                                activeBranch = state.activeBranch,
                                repoLocked = state.repoLocked,
                                profileDisplayName = state.profileDisplayName,
                                draftText = state.draftText,
                                pastedBlocks = state.pastedBlocks,
                                draftHydrationVersion = state.draftHydrationVersion,
                                queueStateFlow = viewModel.promptQueueState(state.activeConversationId),
                                promotingPromptFlow = viewModel.promotingQueuedPrompt(state.activeConversationId),
                                isSendNextBlocked = viewModel.isQueuedSendNextBlocked(state.activeConversationId),
                                onEditQueuedPrompt = { viewModel.editQueuedPrompt(it) },
                                onRemoveQueuedPrompt = { viewModel.removeQueuedPrompt(it) },
                                onSendNextQueuedPrompt = { viewModel.sendNextQueuedPrompt() },
                                onAddPastedBlock = { viewModel.addPastedBlock(it) },
                                onRemovePastedBlock = { viewModel.removePastedBlock(it) },
                                selectedModelLabel = selectedModelLabel,
                                selectedModelId = state.selectedModelId,
                                selectedEffort = state.selectedEffort,
                                availableModels = state.availableModels,
                                rawModels = state.rawModels,
                                isRefreshingModels = state.isRefreshingModels,
                                modelDiscoveryError = state.modelDiscoveryError,
                                workspaceFiles = state.workspaceFiles,
                                onDraftChange = { editedText ->
                                    if (liveVoiceTranscriber.state.value.isListening) {
                                        val kept = liveVoiceTranscriber.endForManualEdit(editedText)
                                        viewModel.setVoiceListening(false)
                                        viewModel.updateDraft(kept, hydrateComposer = true)
                                    } else {
                                        viewModel.updateDraft(editedText)
                                    }
                                },
                                onOpenDrawer = { if (biometricState.drawerGesturesEnabled) isMenuOpen = true },
                                onNewChat = {
                                    endVoiceBeforeThreadChange()
                                    viewModel.startNewChat()
                                },
                                onOpenTerminal = { navigateStoppingVoice(AppScreen.TERMINAL) },
                                onOpenFilesSection = { navigateStoppingVoice(AppScreen.FILES) },
                                onOpenGitSection = { navigateStoppingVoice(AppScreen.GIT) },
                                onOpenPreviewSection = { navigateStoppingVoice(AppScreen.PREVIEW) },
                                isCurrentProjectGitRepo = state.isCurrentProjectGitRepo,
                                isPreviewReady = state.isPreviewReady,
                                runningTerminalJobs = state.runningTerminalJobs,
                                onOpenFolderPicker = { viewModel.openProjectSheet() },
                                onOpenBranchPicker = { viewModel.openBranchSheet() },
                                onOpenFilePreview = { viewModel.openFilePreview(it) },
                                onMessageLongPress = { viewModel.openMessageMenu(it) },
                                onRegenerateMessage = { viewModel.retryMessage(it) },
                                onDeleteImageAttachment = { msgId, attId -> viewModel.deleteImageAttachment(msgId, attId) },
                                onConversationMenuAction = { action ->
                                    val conv = activeConv ?: return@ChatScreen
                                    when (action) {
                                        "rename" -> viewModel.openRenameDialog()
                                        "pin" -> viewModel.togglePinConversation(conv)
                                        "archive" -> viewModel.toggleArchiveConversation(conv)
                                        "delete" -> viewModel.openDeleteDialog()
                                    }
                                },
                                onOpenTurnActivity = { viewModel.openTurnActivity(it) },
                                onOpenReviewChanges = { viewModel.openReviewChanges() },
                                onOpenDeliverable = { openDeliverable(it) },
                                onOpenCanvasArtifact = { viewModel.openCanvasArtifact(it) },
                                onDownloadDeliverable = { viewModel.downloadDeliverableFile(it) },
                                onOpenHtmlPreview = { viewModel.openHtmlInPreview(it) },
                                resolveHostFile = { viewModel.resolveHostFile(it) },
                                apkArtifacts = state.apkArtifacts,
                                apkDownloadProgress = state.apkDownloadProgress,
                                apkDownloadErrors = state.apkDownloadErrors,
                                onDownloadApkArtifact = { viewModel.downloadApkArtifact(it) },
                                onInstallApkArtifact = { installApkArtifact(it) },
                                onOpenInstalledApp = { openInstalledApp(it) },
                                onOpenCiUrl = { openExternalUrl(it) },
                                activeCiStatus = state.activeCiStatus,
                                isBackgroundBuildActive = state.liveBuildSnapshot.isActiveRun || state.liveBuildSnapshot.isAutoFixing,
                                buildCompletedSteps = state.liveBuildSnapshot.completedSteps,
                                buildTotalSteps = state.liveBuildSnapshot.totalSteps,
                                onOpenBuildStatus = { viewModel.openBuildStatusSheet() },
                                livePlanItems = state.activePlanItems,
                                subagents = state.subagents,
                                taskExecutionTrees = state.taskExecutionTrees,
                                liveStatusFlow = viewModel.liveStatusFlow,
                                activeTurnStartedAtFlow = viewModel.turnStartedAtFlow,
                                onOpenTaskFileInEditor = { path ->
                                    endVoiceBeforeThreadChange()
                                    viewModel.openEditorFile(path, null)
                                    viewModel.navigateTo(AppScreen.FILES)
                                },
                                hasPendingInterviewConfirmation = state.pendingInterviewConfirmation != null,
                                onConfirmPendingInterview = { viewModel.confirmPendingInterviewAndGenerate() },
                                onOpenInterviewFallback = { rawContent, userPrompt ->
                                    viewModel.openInterviewFallback(rawContent, userPrompt)
                                },
                                onRetryInterviewFallback = { userPrompt ->
                                    viewModel.retryInvalidInterview(userPrompt)
                                },
                                onSkipInterviewFallback = { userPrompt ->
                                    viewModel.skipUnparsedInterviewAndBuildNow(userPrompt)
                                },
                                onOpenFilesSheet = { viewModel.openConversationFilesSheet() },
                                onOpenSubagentsSheet = { viewModel.openSubagentsSheet() },
                                onReconnectStream = { viewModel.reconnectStream() },
                                onAttachImage = { launchMultiImagePicker() },
                                onCaptureCamera = { handleCameraAction() },
                                onAttachFile = { runCatching { filePickerLauncher.launch(arrayOf("*/*")) } },
                                browserEnabled = state.browserEnabled,
                                onToggleBrowser = { viewModel.toggleBrowserEnabled() },
                                liveBrowserState = (application as CodeGramApp).liveBrowserController.uiState.collectAsState().value,
                                liveBrowserController = (application as CodeGramApp).liveBrowserController,
                                onLoadWorkspaceFiles = { viewModel.loadWorkspaceFilesForMentions() },
                                onRunGitStatus = { viewModel.runGitStatusInChat() },
                                onSelectModel = { viewModel.selectModel(it) },
                                onSelectEffort = { viewModel.selectEffort(it) },
                                onRefreshModels = { viewModel.refreshModelsFromCli() },
                                onToggleVoiceInput = { toggleVoiceInput() },
                                onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onSendPrompt = { viewModel.sendPrompt(it) },
                                onStop = { viewModel.stopActiveTurn() },
                                onUndo = { viewModel.undoMessageChanges(it) },
                                onDismissToast = { viewModel.clearToast() },
                                onSelectAgent = { viewModel.selectActiveAgent(it) },
                                liveContextPercent = state.liveContextPercent,
                                approvalPolicy = state.approvalPolicy,
                                onToggleApprovalPolicy = {
                                    val modes = ApprovalPolicy.entries
                                    val next = modes[(modes.indexOf(state.approvalPolicy) + 1) % modes.size]
                                    viewModel.setApprovalPolicy(next)
                                    viewModel.showToast("Mode: ${next.label}")
                                },
                                onSelectApprovalPolicy = { policy ->
                                    viewModel.setApprovalPolicy(policy)
                                    viewModel.showToast("Mode: ${policy.label}")
                                },
                                enabledSkills = state.skills.filter { it.enabled },
                                workspaceSwitcherSlot = {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = state.showSectionTabs,
                                        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                                        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
                                    ) {
                                        com.codegram.android.ui.components.WorkspaceTabBar(
                                            activeTab = com.codegram.android.ui.components.WorkspaceTab.CHAT,
                                            terminalTabCount = state.runningTerminalJobs,
                                            onSelectTab = { tab ->
                                                endVoiceBeforeThreadChange()
                                                viewModel.selectWorkspaceTab(tab)
                                            }
                                        )
                                    }
                                },
                                contextualWorkspaceSlot = {
                                    if (!state.showSectionTabs && com.codegram.android.data.SessionModeLogic.shouldShowTaskChrome(state.sessionMode)) {
                                        ContextualWorkspaceStrip(
                                            runningTerminalJobs = state.runningTerminalJobs,
                                            isPreviewReady = state.isPreviewReady,
                                            isGitRepo = state.isCurrentProjectGitRepo,
                                            activeBranch = state.activeBranch,
                                            changedFilesCount = state.changedFilesCount,
                                            hasGitHubRepo = state.githubRepoSlug.isNotBlank(),
                                            sessionMode = state.sessionMode,
                                            activeRepoFullName = state.githubRepoSlug,
                                            liveBuildSnapshot = state.liveBuildSnapshot,
                                            onOpenTerminal = { navigateStoppingVoice(AppScreen.TERMINAL) },
                                            onOpenPreview = { navigateStoppingVoice(AppScreen.PREVIEW) },
                                            onOpenBuildStatus = { viewModel.openBuildStatusSheet() },
                                            onOpenGit = { navigateStoppingVoice(AppScreen.GIT) },
                                            onOpenFiles = { navigateStoppingVoice(AppScreen.FILES) }
                                        )
                                    }
                                },
                                builtApkSlot = {
                                    state.detectedBuiltApks.firstOrNull()?.let { apk ->
                                        BuiltApkInstallCard(
                                            apk = apk,
                                            onInstall = { viewModel.installBuiltApk(it) },
                                            onDismiss = { viewModel.dismissBuiltApkCard(apk) }
                                        )
                                    }
                                    val cliAuth = state.activeCliAuth
                                    val showCliAuth = cliAuth != null && (
                                        cliAuth.threadId.isBlank() ||
                                            state.activeConversationId.isNullOrBlank() ||
                                            cliAuth.threadId == state.activeConversationId
                                        )
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = showCliAuth,
                                        enter = androidx.compose.animation.fadeIn(),
                                        exit = androidx.compose.animation.fadeOut()
                                    ) {
                                        if (cliAuth != null) {
                                            com.codegram.android.ui.chat.InlineCliAuthCard(
                                                authState = cliAuth,
                                                onOpenBrowser = { viewModel.reopenCliAuthBrowser(this@MainActivity) },
                                                onSubmitCode = { code -> viewModel.submitCliAuthCode(code) },
                                                onStartInteractiveHere = { viewModel.startInteractiveCliAuthFromCard(cliAuth) },
                                                onCancel = { viewModel.cancelCliAuth() },
                                                onDismiss = { viewModel.dismissCliAuthCard() }
                                            )
                                        }
                                    }
                                },
                                hasPendingApproval = state.pendingApproval != null,
                                pendingApprovalSlot = {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = state.pendingApproval != null,
                                        enter = androidx.compose.animation.slideInVertically(initialOffsetY = { it / 2 }) + androidx.compose.animation.fadeIn(),
                                        exit = androidx.compose.animation.fadeOut()
                                    ) {
                                        state.pendingApproval?.let { req ->
                                            InlinePermissionCard(
                                                request = req,
                                                onSelectOption = { optId -> viewModel.respondToApproval(optId) }
                                            )
                                        }
                                    }
                                }
                            )
                            },
                            drawerContent = {
                                NavigationDrawerContent(
                                    searchQuery = state.searchQuery,
                                    filter = state.conversationFilter,
                                    conversations = state.conversations,
                                    activeTerminalCount = state.runningTerminalJobs,
                                    isJarvisActive = jarvisLiveController.state.collectAsState().value.connectionState in setOf(
                                        com.codegram.android.runtime.JarvisConnectionState.CONNECTING,
                                        com.codegram.android.runtime.JarvisConnectionState.LISTENING,
                                        com.codegram.android.runtime.JarvisConnectionState.SPEAKING,
                                        com.codegram.android.runtime.JarvisConnectionState.THINKING,
                                        com.codegram.android.runtime.JarvisConnectionState.TOOL_RUNNING,
                                        com.codegram.android.runtime.JarvisConnectionState.RESUMING
                                    ),
                                    activeConversationId = state.activeConversationId,
                                    generatingConversationId = if (state.isGenerating) state.activeConversationId else null,
                                    runningConversationIds = state.runningConversationIds,
                                    draftChatIds = state.draftChatIds,
                                    onSearchChange = { viewModel.updateSearchQuery(it) },
                                    onFilterChange = { viewModel.setConversationFilter(it) },
                                    onNewChat = {
                                        isMenuOpen = false
                                        endVoiceBeforeThreadChange()
                                        viewModel.startNewChat()
                                    },
                                    onOpenConversation = { conv ->
                                        isMenuOpen = false
                                        endVoiceBeforeThreadChange()
                                        viewModel.openConversation(conv)
                                    },
                                    onConversationLongPress = { conv ->
                                        viewModel.openConversationActions(conv)
                                    },
                                    onOpenFiles = {
                                        isMenuOpen = false
                                        navigateStoppingVoice(AppScreen.FILES)
                                    },
                                    onOpenGit = {
                                        isMenuOpen = false
                                        navigateStoppingVoice(AppScreen.GIT)
                                    },
                                    onOpenPreview = {
                                        isMenuOpen = false
                                        navigateStoppingVoice(AppScreen.PREVIEW)
                                    },
                                    onNavigate = { target ->
                                        isMenuOpen = false
                                        endVoiceBeforeThreadChange()
                                        when (target) {
                                            AppScreen.GITHUB_BUILDER -> viewModel.openGitCiSheet()
                                            AppScreen.MCP_PLUGINS -> viewModel.openMcpAgentsSheet()
                                            else -> viewModel.navigateTo(target)
                                        }
                                    },
                                    onClose = { isMenuOpen = false }
                                )
                            }
                        )

                        if (state.showProjectSheet || state.showFolderPicker) {
                            ProjectBottomSheet(
                                currentWorkspacePath = state.workspacePath,
                                projects = state.localProjects,
                                hasAllFilesAccess = state.hasAllFilesAccess,
                                isGitHubAuthorized = state.isGitHubAuthorized,
                                githubRepos = state.githubRepos,
                                isLoadingRepos = state.isLoadingRepos,
                                cloningRepoFullName = state.cloningRepoFullName,
                                githubOAuthClientId = state.githubOAuthClientId,
                                deviceAuthChallenge = state.deviceAuthChallenge,
                                deviceAuthBusy = state.deviceAuthBusy,
                                githubNeedsReconnect = state.githubNeedsReconnect,
                                createRepoStep = state.createRepoStep,
                                githubError = state.githubError,
                                onRequestAllFilesAccess = { requestAllFilesAccess() },
                                onSelectProject = { viewModel.selectProject(it) },
                                onClearProject = { viewModel.clearActiveProject() },
                                onCreateEmptyProject = { viewModel.createEmptyProject(it) },
                                onCreateGitHubRepoProject = { name, desc, priv -> viewModel.createGitHubRepoProject(name, desc, priv) },
                                onOpenTerminalInProject = { viewModel.openTerminalInWorkspace(it) },
                                onSaveGitHubPat = { viewModel.saveGitHubPat(it) },
                                onSignOutGitHub = { viewModel.signOutGitHub() },
                                onStartDeviceOAuth = { viewModel.startGitHubDeviceOAuth(it) },
                                onOpenBrowserUrl = { openExternalUrl(it) },
                                onLaunchGhAuthInTerminal = { viewModel.launchGhAuthInTerminal() },
                                onLoadGitHubRepos = { viewModel.loadGitHubRepos() },
                                onCloneGitHubRepo = { viewModel.cloneGitHubRepo(it) },
                                onDismiss = { viewModel.closeProjectSheet() }
                            )
                        }

                        if (state.showBranchSheet) {
                            SelectBranchBottomSheet(
                                repoSubtitle = state.githubRepoSlug.ifBlank { state.workspacePath },
                                branches = state.gitBranches,
                                isLoading = state.isLoadingBranches,
                                checkingOutBranch = state.checkingOutBranch,
                                onSelectBranch = { viewModel.checkoutBranch(it) },
                                onRefresh = { viewModel.refreshBranches() },
                                onDismiss = { viewModel.closeBranchSheet() }
                            )
                        }

                        if (state.showGitCiSheet) {
                            val hasProj = ProjectPillFormatter.isProjectSelected(state.workspacePath, state.githubRepoSlug)
                            val projLabel = ProjectPillFormatter.formatLabel(state.workspacePath, state.githubRepoSlug, state.activeBranch)
                            GitCiBottomSheet(
                                hasProject = hasProj,
                                projectLabel = projLabel,
                                activeBranch = state.activeBranch,
                                repoSlug = state.githubRepoSlug,
                                changedFiles = state.gitStatusEntries,
                                ciRuns = state.ciWorkflowRuns,
                                isLoading = state.isLoadingGitCi,
                                errorMessage = state.gitCiError,
                                githubAuthState = state.githubAuthState,
                                onStartGitHubDeviceFlow = { viewModel.startGitHubDeviceOAuth() },
                                onCancelGitHubDeviceFlow = { viewModel.cancelGitHubDeviceOAuth() },
                                onOpenGitHubUrl = { openExternalUrl(it) },
                                onSaveGitHubPat = { viewModel.saveGitHubPat(it) },
                                onDisconnectGitHub = { viewModel.signOutGitHub() },
                                onOpenBranchSwitcher = { viewModel.openBranchSheet() },
                                onOpenProjectPicker = { viewModel.openProjectSheet() },
                                onPreviewDiff = { viewModel.previewGitDiff(it) },
                                onRefresh = { viewModel.refreshGitCi() },
                                onOpenTerminal = { viewModel.openTerminalInWorkspace(state.workspacePath) },
                                onDismiss = { viewModel.closeGitCiSheet() }
                            )
                        }

                        if (state.showMcpAgentsSheet) {
                            McpAgentsBottomSheet(
                                agentsMdExists = state.agentsMdExists,
                                agentsMdContent = state.agentsMdContent,
                                isSavingAgentsMd = state.isSavingAgentsMd,
                                agentsMdSavedFlash = state.agentsMdSavedFlash,
                                mcpServers = state.mcpServers,
                                mcpConfigPath = state.mcpConfigPath,
                                mcpProbeStatuses = state.mcpProbeStatuses,
                                onToggleMcpServer = { srv, enabled -> viewModel.toggleMcpServer(srv, enabled) },
                                onAddOrUpdateMcpServer = { entry -> viewModel.addOrUpdateMcpServer(entry) },
                                onDeleteMcpServer = { srv -> viewModel.deleteMcpServer(srv) },
                                onTestMcpServer = { srv -> viewModel.testMcpServer(srv) },
                                onDismiss = { viewModel.closeMcpAgentsSheet() }
                            )
                        }

                        if (state.previewFilePath != null && state.previewFileContent != null) {
                            CodePreviewBottomSheet(
                                filePath = state.previewFilePath!!,
                                content = state.previewFileContent!!,
                                onDismiss = { viewModel.closeFilePreview() }
                            )
                        }

                        state.actionMenuMessage?.let { targetMsg ->
                            androidx.compose.runtime.key(targetMsg.id, targetMsg.content) {
                                val isOnlineNow by (application as CodeGramApp).networkMonitor.isOnline.collectAsState()
                                val canRegenerate = !state.isGenerating && isOnlineNow
                                val regenReason = when {
                                    state.isGenerating -> "Unavailable while running"
                                    !isOnlineNow -> "Offline"
                                    else -> ""
                                }
                                MessageActionsBottomSheet(
                                    message = targetMsg,
                                    isRegenerateEnabled = canRegenerate,
                                    regenerateDisabledReason = regenReason,
                                    onDismiss = { viewModel.closeMessageMenu() },
                                    onCopySingleMessage = { singleText ->
                                        if (singleText.isNotEmpty()) {
                                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("CodeGram Message", singleText))
                                            viewModel.showToast("Message copied")
                                        } else {
                                            viewModel.showToast("Nothing to copy")
                                        }
                                    },
                                    onCopyCodeOnly = { code ->
                                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("CodeGram Code", code))
                                        viewModel.showToast("Code copied")
                                    },
                                    onEditAndResend = { prompt -> viewModel.updateDraft(prompt, hydrateComposer = true) },
                                    onRetry = { viewModel.retryMessage(targetMsg) },
                                    onBranchChat = { viewModel.branchChatFromMessage(targetMsg) },
                                    onShare = { singleText ->
                                        if (singleText.isNotEmpty()) {
                                            runCatching {
                                                val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(android.content.Intent.EXTRA_TEXT, singleText)
                                                }
                                                startActivity(android.content.Intent.createChooser(shareIntent, "Share message"))
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        state.turnActivitySteps?.let { steps ->
                            TurnActivityBottomSheet(
                                steps = steps,
                                onExpandOutput = { title, body -> viewModel.openRawTextViewer(title, body) },
                                onDismiss = { viewModel.closeTurnActivity() }
                            )
                        }

                        state.activeInterview?.let { wizard ->
                            com.codegram.android.ui.chat.AdaptiveInterviewBottomSheet(
                                wizardState = wizard,
                                onSubmitAnswer = { opts, custom -> viewModel.submitInterviewAnswer(opts, custom) },
                                onStepBack = { opts, custom -> viewModel.stepBackInterview(opts, custom) },
                                onSkipAndBuildNow = { viewModel.skipInterviewAndBuildNow() },
                                onDismiss = { viewModel.dismissInterview() }
                            )
                        }

                        if (state.showBuildStatusSheet) {
                            val snap = state.liveBuildSnapshot
                            val artifactId = if (snap.runId > 0L) "${snap.repoSlug}:${snap.runId}" else ""
                            val apkMeta = if (artifactId.isNotBlank()) {
                                state.apkArtifacts[artifactId] ?: com.codegram.android.data.ApkArtifactMeta(
                                    id = artifactId,
                                    repoSlug = snap.repoSlug,
                                    branch = snap.branch.ifBlank { "main" },
                                    runId = snap.runId,
                                    runNumber = snap.runNumber,
                                    buildType = "debug",
                                    fileName = com.codegram.android.data.GitHubCiAutomation.buildApkFileName(
                                        snap.repoSlug,
                                        "debug",
                                        snap.runNumber
                                    ),
                                    htmlUrl = snap.htmlUrl
                                )
                            } else null
                            com.codegram.android.ui.workspace.LiveBuildStatusSheet(
                                snapshot = snap,
                                isPolling = state.isPollingBuildStatus,
                                isRerunning = state.isRerunningBuild,
                                apkMeta = apkMeta,
                                apkDownloadPercent = if (artifactId.isNotBlank()) state.apkDownloadProgress[artifactId] else null,
                                fullJobLogTitle = state.fullJobLogTitle,
                                fullJobLogText = state.fullJobLogText,
                                isLoadingFullJobLog = state.isLoadingFullJobLog,
                                fullJobLogError = state.fullJobLogError,
                                onRefresh = { viewModel.refreshBuildStatusOnce() },
                                onRerunAll = { viewModel.rerunCurrentBuildRun() },
                                onOpenFullJobLogs = { viewModel.openFullJobLogs(it) },
                                onCloseFullJobLogs = { viewModel.closeFullJobLogs() },
                                onFixWithAgy = { viewModel.fixFailedBuildWithAgy(it) },
                                onDownloadApk = { viewModel.downloadApkArtifact(it) },
                                onInstallApk = { installApkArtifact(it) },
                                onOpenGitHubUrl = { openExternalUrl(it) },
                                onDismiss = { viewModel.closeBuildStatusSheet() }
                            )
                        }

                        if (state.showConversationFilesSheet) {
                            val changedFiles = state.messages.flatMap { it.diffs }.map { it.file }.distinct()
                            ConversationFilesBottomSheet(
                                files = changedFiles,
                                onOpenFile = { viewModel.openFullFileViewer(it) },
                                onDismiss = { viewModel.closeConversationFilesSheet() }
                            )
                        }

                        if (state.showSubagentsSheet) {
                            SubagentsBottomSheet(
                                subagents = state.subagents,
                                onDismiss = { viewModel.closeSubagentsSheet() }
                            )
                        }

                        if (state.showRenameDialog && activeConv != null) {
                            RenameConversationDialog(
                                initialTitle = activeConv.title,
                                onSave = { newTitle -> viewModel.renameConversation(activeConv.id, newTitle) },
                                onDismiss = { viewModel.closeRenameDialog() }
                            )
                        }

                        if (state.showDeleteDialog && activeConv != null) {
                            DeleteConversationDialog(
                                title = activeConv.title,
                                onConfirmDelete = { viewModel.deleteConversation(activeConv.id) },
                                onDismiss = { viewModel.closeDeleteDialog() }
                            )
                        }

                        if (state.showReviewChanges) {
                            BackHandler(enabled = true) { viewModel.closeReviewChanges() }
                            ReviewChangesFullScreen(
                                summary = state.reviewChangesSummary,
                                onViewFile = { path -> viewModel.openFullFileViewer(path) },
                                onBack = { viewModel.closeReviewChanges() }
                            )
                        }

                        if (state.fullFileViewerPath != null && state.fullFileViewerContent != null) {
                            BackHandler(enabled = true) { viewModel.closeFullFileViewer() }
                            SyntaxFileViewerFullScreen(
                                filePath = state.fullFileViewerPath!!,
                                content = state.fullFileViewerContent!!,
                                onShare = {
                                    shareFileContent(
                                        state.fullFileViewerPath!!.substringAfterLast('/'),
                                        state.fullFileViewerContent!!
                                    )
                                },
                                onBack = { viewModel.closeFullFileViewer() }
                            )
                        }

                        state.activeCanvasArtifact?.let { activeCanvas ->
                            BackHandler(enabled = true) { viewModel.closeCanvasArtifact() }
                            com.codegram.android.ui.chat.CanvasViewerFullScreen(
                                artifact = activeCanvas,
                                sourceText = state.canvasSourceText,
                                isLoading = state.canvasIsLoading,
                                isAiEditing = state.canvasAiEditPending,
                                reloadTick = state.canvasReloadTick,
                                canUndo = state.canvasCanUndo,
                                canRedo = state.canvasCanRedo,
                                exportBannerMessage = state.canvasExportBannerMessage,
                                onConsumeExportBanner = { viewModel.consumeCanvasExportBanner() },
                                onOpenExported = { openExportedCanvasArtifact(it) },
                                onReload = { viewModel.reloadActiveCanvas() },
                                onDownload = { viewModel.downloadCanvasArtifact(it) },
                                onUndo = { viewModel.undoCanvasRevision() },
                                onRedo = { viewModel.redoCanvasRevision() },
                                onShare = { shareCanvasArtifact(it) },
                                onCopyCode = { art, src -> copyCanvasCode(art, src) },
                                onSubmitAiEdit = { art, inst -> viewModel.submitCanvasAiEdit(art, inst) },
                                onOpenFileLink = { path -> viewModel.openFullFileViewer(path) },
                                onBack = { viewModel.closeCanvasArtifact() }
                            )
                        }

                        state.actionMenuConversation?.let { targetConv ->
                            ConversationActionsSheet(
                                conversation = targetConv,
                                onRename = { newTitle -> viewModel.renameConversation(targetConv.id, newTitle) },
                                onTogglePin = { viewModel.togglePinConversation(targetConv) },
                                onToggleArchive = { viewModel.toggleArchiveConversation(targetConv) },
                                onDelete = { viewModel.deleteConversation(targetConv.id) },
                                onDismiss = { viewModel.closeConversationActions() }
                            )
                        }

                        state.pendingDeleteRepoSlug?.let { targetRepo ->
                            com.codegram.android.ui.chat.DeleteRepoConfirmDialog(
                                ownerRepo = targetRepo,
                                isDeleting = state.isDeletingRepo,
                                needsScopeUpgrade = state.deleteRepoNeedsScopeUpgrade,
                                errorMessage = state.deleteRepoError,
                                onConfirmDelete = { viewModel.confirmDeletePendingRepo() },
                                onUpgradePermissions = { viewModel.upgradeGitHubPermissionsForDelete() },
                                onDismiss = { viewModel.dismissDeleteRepoDialog() }
                            )
                        }
                    }

                    AppScreen.FILES -> {
                        FilesEditorScreen(
                            activeWorkspacePath = state.workspacePath,
                            currentBrowseDir = state.filesBrowseDir,
                            entries = state.fileEntries,
                            isLoadingDir = state.isLoadingFilesDir,
                            hasAllFilesAccess = state.hasAllFilesAccess,
                            terminalTabCount = state.terminalTabs.size,
                            searchQuery = state.rgSearchQuery,
                            searchMatches = state.rgSearchMatches,
                            isSearching = state.isSearchingRg,
                            openFilePath = state.editorOpenFilePath,
                            editorFileKind = state.editorFileKind,
                            editorBinaryHostPath = state.editorBinaryHostPath,
                            editorBinarySizeBytes = state.editorBinarySizeBytes,
                            editorBinaryReason = state.editorBinaryReason,
                            editorText = state.editorText,
                            isEditorDirty = state.editorText != state.editorSavedText,
                            canUndo = state.editorCanUndo,
                            canRedo = state.editorCanRedo,
                            highlightLine = state.editorHighlightLine,
                            isSaving = state.isSavingEditorFile,
                            showSectionTabs = state.showSectionTabs,
                            onSelectWorkspaceTab = { viewModel.selectWorkspaceTab(it) },
                            onBrowseDir = { viewModel.browseFilesDir(it) },
                            onRefreshDir = { viewModel.browseFilesDir(state.filesBrowseDir) },
                            onCreateFile = { viewModel.createWorkspaceFile(it) },
                            onCreateFolder = { viewModel.createExplorerFolder(it) },
                            onRenameEntry = { entry, name -> viewModel.renameWorkspaceEntry(entry, name) },
                            onDeleteEntry = { entry -> viewModel.deleteWorkspaceEntry(entry) },
                            onSearchQueryChange = { viewModel.updateRgSearchQuery(it) },
                            onRunSearch = { viewModel.runRgSearch(it) },
                            onOpenFile = { path, line -> viewModel.openEditorFile(path, line) },
                            onCloseEditor = { viewModel.closeEditorFile() },
                            onEditorTextChange = { viewModel.updateEditorText(it) },
                            onUndo = { viewModel.undoEditor() },
                            onRedo = { viewModel.redoEditor() },
                            onSaveFile = { viewModel.saveEditorFile() },
                            onAskAgentAboutFile = { path, line -> viewModel.askAgentAboutFile(path, line) },
                            onPreviewHtmlFile = { path -> viewModel.openHtmlInPreview(path) },
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) }
                        )
                    }

                    AppScreen.GIT -> {
                        GitControlScreen(
                            workspacePath = state.workspacePath,
                            snapshot = state.gitWorkspaceSnapshot,
                            isBusy = state.isGitWorkspaceBusy,
                            diffTitle = state.gitDiffTitle,
                            diffText = state.gitDiffText,
                            statusMessage = state.gitStatusMessage,
                            terminalTabCount = state.runningTerminalJobs,
                            showSectionTabs = state.showSectionTabs,
                            onSelectWorkspaceTab = { viewModel.selectWorkspaceTab(it) },
                            onRefresh = { viewModel.refreshGitWorkspace() },
                            onInitRepo = { viewModel.gitInitRepo() },
                            onStageFile = { viewModel.gitStageFile(it) },
                            onUnstageFile = { viewModel.gitUnstageFile(it) },
                            onStageAll = { viewModel.gitStageAll() },
                            onUnstageAll = { viewModel.gitUnstageAll() },
                            onInspectDiff = { path, staged -> viewModel.gitInspectDiff(path, staged) },
                            onCommit = { viewModel.gitCommit(it) },
                            onPush = { viewModel.gitPush() },
                            onPull = { viewModel.gitPull() },
                            onCheckoutBranch = { viewModel.gitCheckoutBranch(it) },
                            onCreateBranch = { viewModel.gitCreateBranch(it) },
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) }
                        )
                    }

                    AppScreen.PREVIEW -> {
                        WebPreviewScreen(
                            candidates = state.previewCandidates,
                            selectedGuestPath = state.previewSelectedGuestPath,
                            resolveHostFile = { viewModel.resolveHostFile(it) },
                            readFallbackHtml = { viewModel.readPreviewHtmlFallback(it) },
                            terminalTabCount = state.runningTerminalJobs,
                            showSectionTabs = state.showSectionTabs,
                            onSelectWorkspaceTab = { viewModel.selectWorkspaceTab(it) },
                            onSelectFile = { viewModel.selectPreviewFile(it) },
                            onRefreshCandidates = { viewModel.refreshHtmlPreviewCandidates() },
                            onAskAgentToFix = { path, errLog -> viewModel.askAgentToFixPreviewErrors(path, errLog) },
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) }
                        )
                    }

                    AppScreen.TERMINAL -> {
                        FullTerminalScreen(
                            tabs = state.terminalTabs,
                            activeTabId = state.activeTerminalTabId,
                            fontSizeSp = state.terminalFontSizeSp,
                            keepScreenAwake = state.keepScreenAwake,
                            getSnapshot = { tabId, scroll, dark -> viewModel.getTerminalSnapshot(tabId, scroll, dark) },
                            getCopyText = { tabId -> viewModel.getTerminalCopyText(tabId) },
                            getSelectedText = { tabId, sr, sc, er, ec, scroll ->
                                viewModel.getTerminalSelectedText(tabId, sr, sc, er, ec, scroll)
                            },
                            onResize = { tabId, cols, rows -> viewModel.resizeTerminalTab(tabId, cols, rows) },
                            onLocalResizeReflow = { tabId, cols, rows, dark ->
                                viewModel.resizeTerminalLocalOnly(tabId, cols, rows, dark)
                            },
                            onSendSigwinch = { tabId, cols, rows ->
                                viewModel.sendTerminalSigwinch(tabId, cols, rows)
                            },
                            onPaste = { text -> viewModel.pasteIntoTerminal(text) },
                            onFontSizeChange = { viewModel.updateTerminalFontSize(it) },
                            onToggleKeepAwake = { viewModel.toggleKeepScreenAwake(it) },
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onSwitchToChat = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            showSectionTabs = state.showSectionTabs,
                            onSelectWorkspaceTab = { viewModel.selectWorkspaceTab(it) },
                            agentToolSteps = state.messages.flatMap { it.toolSteps },
                            onNewTab = { viewModel.openNewTerminalTab() },
                            onEnsureActiveSession = { viewModel.ensureTerminalSessionRunning() },
                            onSelectTab = { viewModel.selectTerminalTab(it) },
                            onCloseTab = { viewModel.closeTerminalTab(it) },
                            onRenameTab = { tabId, name -> viewModel.renameTerminalTab(tabId, name) },
                            badgeToast = state.terminalBadgeToast,
                            onClearBadgeToast = { viewModel.clearTerminalBadgeToast() },
                            onReconnect = { viewModel.reconnectTerminal() },
                            onClear = { viewModel.clearTerminal() },
                            onResetTerminal = { viewModel.resetTerminal() },
                            onKillProcess = { viewModel.killTerminalProcess() },
                            onSendInput = { viewModel.sendTerminalInput(it) },
                            onSendKeyEvent = { code, ev -> viewModel.sendTerminalKeyEvent(code, ev) },
                            onScrollWheelAlt = { up, col, row -> viewModel.sendTerminalScrollWheelAlt(up, col, row) },
                            onExtraKey = { viewModel.sendTerminalExtraKey(it) },
                            onExtraKeyDoubleTap = { viewModel.sendTerminalExtraKeyDoubleTap(it) }
                        )
                    }

                    AppScreen.SETTINGS -> RenderSettingsScreen(
                        state = state,
                        effectiveDark = effectiveDark,
                        appUpdateState = appUpdateState,
                        onCheckForUpdates = {
                            appUpdateMgr.checkForUpdates(manual = true)
                            agyUpdateMgr.checkForUpdates(manual = true)
                        }
                    )

                    AppScreen.SETTINGS_CUSTOM_INSTRUCTIONS -> RenderCustomInstructionsScreen(state)

                    AppScreen.SETTINGS_MEMORY_BRAIN -> RenderMemoryBrainScreen(state)

                    AppScreen.SETTINGS_SKILLS -> RenderSkillsScreen(state)

                    AppScreen.SETTINGS_REA -> {
                        com.codegram.android.ui.settings.ReaSettingsScreen(
                            states = state.reaGroupStates,
                            isBusy = state.isReaBusy,
                            onInstall = { viewModel.installReaGroup(it) },
                            onVerify = { viewModel.verifyReaGroup(it) },
                            onRemove = { viewModel.removeReaGroup(it) },
                            onCancel = { viewModel.cancelReaGroup(it) },
                            onRefreshAll = { viewModel.refreshReaStatus() },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
                        )
                    }

                    AppScreen.SETTINGS_VOICE -> RenderVoiceSettingsScreen()

                    AppScreen.JARVIS_LIVE -> RenderJarvisLiveScreen()

                    AppScreen.SETTINGS_ABOUT -> RenderAboutScreen(
                        appUpdateState = appUpdateState,
                        agyUpdateState = agyUpdateState,
                        onCheckForUpdates = {
                            appUpdateMgr.checkForUpdates(manual = true)
                            agyUpdateMgr.checkForUpdates(manual = true)
                        }
                    )

                    AppScreen.SETTINGS_TERMS -> {
                        TermsConditionsScreen(onBack = { viewModel.navigateTo(AppScreen.SETTINGS) })
                    }

                    AppScreen.SETTINGS_PRIVACY -> {
                        PrivacyPolicyScreen(onBack = { viewModel.navigateTo(AppScreen.SETTINGS) })
                    }

                    AppScreen.SETTINGS_LICENSES -> {
                        OpenSourceLicensesScreen(onBack = { viewModel.navigateTo(AppScreen.SETTINGS) })
                    }
                    AppScreen.SETTINGS_USAGE -> {
                        val agyModelLabel = state.usageMetrics.providers
                            .firstOrNull { it.agentId == com.codegram.android.data.AgentId.AGY }
                            ?.activeModelLabel
                            ?.takeIf { it.isNotBlank() }
                            ?: com.codegram.android.data.AgentModelDiscoveryParser
                                .shortModelDisplayName(state.selectedModelId, state.availableModels)
                        val cgApp = application as CodeGramApp
                        UsageScreen(
                            metrics = state.usageMetrics,
                            agyQuota = state.agyQuota,
                            agyAccount = state.agyAccount,
                            savedAccounts = state.savedAuthAccounts,
                            activeAccountId = state.activeAuthAccountId,
                            savedQuotasByAccount = state.agyQuotaByAccount,
                            isTurnRunning = state.isGenerating ||
                                state.runningConversationIds.isNotEmpty() ||
                                cgApp.hasActiveChatOrTaskTurn(),
                            activeModelLabel = agyModelLabel,
                            isLoading = state.isLoadingUsage,
                            onRefresh = { viewModel.refreshUsageMetrics(fetchLiveQuota = true) },
                            onLogout = { viewModel.cleanLogoutAndSwitchAccount() },
                            onSignIn = { viewModel.openAgentSignIn() },
                            onOpenAccounts = { viewModel.navigateTo(AppScreen.AGENT_ACCOUNT_AUTH) },
                            onSwitchAccount = { viewModel.switchAgyAccount(it) },
                            onAddAccount = { viewModel.startAddAgyAccountFlow(AppScreen.SETTINGS_USAGE) },
                            onReauthAccount = { viewModel.startReauthAgyAccount(it, AppScreen.SETTINGS_USAGE) },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
                        )
                    }

                    AppScreen.SETTINGS_PLUGINS -> {
                        com.codegram.android.ui.settings.PluginsManagerScreen(
                            plugins = state.installedPlugins,
                            cliTools = state.pluginTools,
                            runtimeInfo = state.pluginRuntimeInfo,
                            presetInstallStates = state.presetInstallStates,
                            isBusy = state.isPluginsBusy || state.isLoadingPlugins,
                            installProgress = state.pluginInstallProgress,
                            errorMessage = state.pluginsErrorMessage,
                            pendingReview = state.pendingGitHubPluginReview,
                            lastHealthCheck = state.lastPluginHealthCheck,
                            isGitHubConnected = state.isGitHubAuthorized,
                            onInstallFromGitHub = { viewModel.prepareGitHubPluginInstall(it) },
                            onConfirmGitHubInstall = { viewModel.confirmGitHubPluginInstall() },
                            onCancelGitHubReview = { viewModel.cancelGitHubPluginReview() },
                            onInstallPreset = { viewModel.installOfficialPreset(it) },
                            onCancelPresetInstall = { viewModel.cancelPresetInstall(it) },
                            onSignInFirebase = { viewModel.launchFirebaseLoginInTerminal() },
                            onToggleEnabled = { id, enabled -> viewModel.toggleInstalledPlugin(id, enabled) },
                            onScopeChange = { id, chatOn, taskOn -> viewModel.setInstalledPluginScope(id, chatOn, taskOn) },
                            onProbePlugin = { viewModel.probeInstalledPlugin(it) },
                            onDismissHealthCheck = { viewModel.clearPluginHealthCheckDialog() },
                            onSaveSecret = { id, k, v -> viewModel.savePluginSecret(id, k, v) },
                            onDeleteSecret = { id, k -> viewModel.removePluginSecret(id, k) },
                            onUninstallPlugin = { viewModel.uninstallInstalledPlugin(it) },
                            onConnectGitHub = {
                                viewModel.navigateTo(AppScreen.MAIN_CHAT)
                                viewModel.openProjectSheet()
                            },
                            onRefresh = {
                                viewModel.refreshInstalledPlugins()
                                viewModel.refreshPluginRuntime()
                                viewModel.refreshPluginTools()
                            },
                            onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
                        )
                    }

                    AppScreen.SETTINGS_APPEARANCE -> {
                        AppearanceScreen(
                            themeMode = state.themeMode,
                            logoStyle = state.logoStyle,
                            showSectionTabs = state.showSectionTabs,
                            onToggleShowSectionTabs = { viewModel.setShowSectionTabs(it) },
                            onSelectThemeMode = { viewModel.setThemeMode(it) },
                            onSelectLogoStyle = { viewModel.setLogoStyle(it) },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
                        )
                    }

                    AppScreen.SETTINGS_SECURITY -> {
                        SecurityScreen(
                            biometricEnabled = state.biometricLockEnabled,
                            hasGitHubToken = state.isGitHubAuthorized,
                            onToggleBiometric = { enabled ->
                                viewModel.setBiometricLockEnabled(enabled)
                                biometricGuardController.onConfigChanged(enabled)
                            },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
                        )
                    }

                    AppScreen.AGENTS_MANAGER -> {
                        AgentsManagerScreen(
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            installProgress = state.agentInstalls,
                            agyAccount = state.agyAccount,
                            savedAccountCount = state.savedAuthAccounts.size,
                            agyUpdateState = agyUpdateState,
                            runtimeCheckState = state.agyRuntimeCheck,
                            onRefreshStatus = { viewModel.refreshAgyManagerStatus() },
                            onCheckForUpdates = { viewModel.checkAgyUpdatesOrInstall() },
                            onVerifyRuntime = { viewModel.verifyAgyRuntime() },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) },
                            onInstall = { viewModel.installAgent(it) },
                            onSetActive = { viewModel.selectActiveAgent(it) },
                            onRemove = { viewModel.removeAgent(it) },
                            onSignInAgent = { agentId ->
                                viewModel.selectActiveAgent(agentId)
                                viewModel.navigateTo(AppScreen.AGENT_ACCOUNT_AUTH)
                            }
                        )
                    }

                    AppScreen.AGENT_ACCOUNT_AUTH -> {
                        val cgApp = application as CodeGramApp
                        com.codegram.android.ui.settings.AgentAccountAuthScreen(
                            agyAccount = state.agyAccount,
                            vaultHasCredentials = state.agyVaultHasCredentials,
                            savedAccounts = state.savedAuthAccounts,
                            activeAccountId = state.activeAuthAccountId,
                            savedQuotasByAccount = state.agyQuotaByAccount,
                            vaultStorageBytes = state.vaultStorageBytes,
                            safeTempCacheBytes = state.safeTempCacheBytes,
                            isPtySessionRunning = cgApp.ptyAuthManager.isLiveSessionRunning(),
                            isTurnRunning = state.isGenerating ||
                                state.runningConversationIds.isNotEmpty() ||
                                cgApp.hasActiveChatOrTaskTurn(),
                            onRefreshStatus = { viewModel.refreshAgyManagerStatus() },
                            onStartOAuth = { viewModel.startAddAgyAccountFlow() },
                            onSwitchAccount = { viewModel.switchAgyAccount(it) },
                            onReauthAccount = { viewModel.startReauthAgyAccount(it, AppScreen.AGENT_ACCOUNT_AUTH) },
                            onRemoveAccount = { viewModel.removeAgyAccount(it) },
                            onClearSafeCache = { viewModel.clearSafeRuntimeCaches() },
                            onSignOut = { viewModel.signOutAgyAccountInPlace() },
                            onBack = { viewModel.navigateTo(AppScreen.AGENTS_MANAGER) }
                        )
                    }

                    AppScreen.PERMISSIONS -> {
                        PermissionsScreen(
                            policy = state.approvalPolicy,
                            rules = state.approvalRules,
                            hasAllFilesAccess = state.hasAllFilesAccess,
                            onRequestAllFilesAccess = { requestAllFilesAccess() },
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) },
                            onSelectPolicy = { viewModel.setApprovalPolicy(it) },
                            onDeleteRule = { viewModel.deleteApprovalRule(it) }
                        )
                    }

                    AppScreen.GITHUB_BUILDER -> {
                        GitHubBuilderScreen(
                            repoSlug = state.githubRepoSlug,
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onSaveRepo = { viewModel.saveGithubRepoSlug(it) },
                            onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) }
                        )
                    }

                    AppScreen.MCP_PLUGINS -> {
                        McpPluginsScreen(
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) }
                        )
                    }
                }
                }
                }

                val rootBrowserController = appInstance.liveBrowserController
                val rootBrowserState by rootBrowserController.uiState.collectAsState()
                if (rootBrowserState.isFullscreen && rootBrowserState.webViewAlive) {
                    com.codegram.android.ui.chat.BrowserFullscreenOverlay(
                        state = rootBrowserState,
                        controller = rootBrowserController
                    )
                }

                if (state.showFullAccessWarning) {
                    com.codegram.android.ui.settings.FullAccessWarningDialog(
                        onConfirm = { viewModel.confirmFullAccessWarning() },
                        onDismiss = { viewModel.dismissFullAccessWarning() }
                    )
                }

                // In-App Draggable Mini Aurora Orb Bubble floating over Chat/Terminal/Files/Git/Preview
                val rootJarvisState by jarvisLiveController.state.collectAsState()
                val showInAppJarvisBubble = com.codegram.android.runtime.JarvisSurfaceTransitions.shouldShowInAppBubble(
                    isOnJarvisScreen = state.currentScreen == AppScreen.JARVIS_LIVE,
                    isSessionActive = jarvisLiveController.isSessionActive(),
                    hasSystemOverlayVisible = (application as CodeGramApp).jarvisOverlayManager.isShowing()
                )
                if (showInAppJarvisBubble) {
                    com.codegram.android.ui.voice.JarvisMiniBubbleOverlay(
                        uiState = rootJarvisState,
                        onToggleMute = { jarvisLiveController.toggleMute() },
                        onToggleVision = { jarvisLiveController.toggleVision() },
                        onInterrupt = { jarvisLiveController.interruptSpeaking() },
                        onEndSession = { jarvisLiveController.stopSession(keepTranscripts = true) },
                        onExpandFullStage = { openJarvisLive() },
                        onApproveOnScreen = { jarvisLiveController.approvePendingOnScreen() },
                        onDenyPending = { jarvisLiveController.denyPendingConfirmation() }
                    )
                }

                // Root-level Master Prompt Bottom Popup Sheet (opens over ANY active CodeGram screen)
                val masterPromptNote = rootJarvisState.masterPromptSheetRequestNote
                if (masterPromptNote != null) {
                    com.codegram.android.ui.voice.JarvisMasterPromptSheet(
                        noteFromJarvis = masterPromptNote,
                        onConfirmSend = { rawPrompt ->
                            if (jarvisLiveController.submitMasterPrompt(rawPrompt)) {
                                viewModel.showToast("Master prompt sent to agy — Jarvis is monitoring live")
                            }
                        },
                        onDismiss = { jarvisLiveController.dismissMasterPromptSheet() }
                    )
                }

                if (showJarvisOverlayPromptDialog.value) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showJarvisOverlayPromptDialog.value = false },
                        title = { androidx.compose.material3.Text("Floating Jarvis Bubble (Optional)") },
                        text = {
                            androidx.compose.material3.Text(
                                "Allow 'Display over other apps' to keep the mini Jarvis orb visible while using other apps. If skipped, the in-app floating bubble still works across Chat, Terminal, Files, Git, and Preview."
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showJarvisOverlayPromptDialog.value = false
                                    openOverlayPermissionSettingsSafely()
                                }
                            ) { androidx.compose.material3.Text("Allow") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { showJarvisOverlayPromptDialog.value = false }
                            ) { androidx.compose.material3.Text("Not Now") }
                        }
                    )
                }

                AnimatedVisibility(
                    visible = showSplashOverlay,
                    enter = androidx.compose.animation.EnterTransition.None,
                    exit = fadeOut(animationSpec = tween(260))
                ) {
                    val splashBgBrush = if (effectiveDark) {
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0.0f to androidx.compose.ui.graphics.Color(0xFF000000),
                            0.48f to androidx.compose.ui.graphics.Color(0xFF000000),
                            0.78f to androidx.compose.ui.graphics.Color(0xFF0A163D).copy(alpha = 0.92f),
                            1.0f to androidx.compose.ui.graphics.Color(0xFF0D1D52)
                        )
                    } else {
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0.0f to androidx.compose.ui.graphics.Color(0xFFFFFFFF),
                            0.58f to androidx.compose.ui.graphics.Color(0xFFF8FAFC),
                            1.0f to androidx.compose.ui.graphics.Color(0xFFEFF6FF)
                        )
                    }
                    val splashGlowBrush = if (effectiveDark) {
                        androidx.compose.ui.graphics.Brush.radialGradient(
                            colors = listOf(
                                androidx.compose.ui.graphics.Color(0xFF0D1D52).copy(alpha = 0.68f),
                                androidx.compose.ui.graphics.Color.Transparent
                            ),
                            center = androidx.compose.ui.geometry.Offset(x = 540f, y = 2100f),
                            radius = 1200f
                        )
                    } else {
                        androidx.compose.ui.graphics.Brush.radialGradient(
                            colors = listOf(
                                androidx.compose.ui.graphics.Color(0xFF2563EB).copy(alpha = 0.12f),
                                androidx.compose.ui.graphics.Color.Transparent
                            ),
                            center = androidx.compose.ui.geometry.Offset(x = 540f, y = 2100f),
                            radius = 1200f
                        )
                    }
                    val splashTitleColor = if (effectiveDark) {
                        androidx.compose.ui.graphics.Color(0xFFF1F3F4)
                    } else {
                        androidx.compose.ui.graphics.Color(0xFF0F172A)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(splashBgBrush)
                            .background(splashGlowBrush),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_codegram_mark),
                                contentDescription = "CodeGram",
                                modifier = Modifier.size(92.dp)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "CodeGram",
                                color = splashTitleColor,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun RenderSettingsScreen(
        state: MainUiState,
        effectiveDark: Boolean,
        appUpdateState: AppUpdateUiState,
        onCheckForUpdates: () -> Unit
    ) {
        SettingsScreen(
            isDarkTheme = effectiveDark,
            keepScreenAwake = state.keepScreenAwake,
            cpuWakeLockEnabled = state.cpuWakeLockEnabled,
            notificationsGranted = state.notificationsGranted,
            isIgnoringBatteryOpt = state.isIgnoringBatteryOpt,
            hasCrashLog = state.hasCrashLog,
            installedAgents = state.installedAgents,
            activeAgentId = state.activeAgentId,
            agentInstalls = state.agentInstalls,
            baseRuntimeReady = state.baseRuntimeReady,
            baseRuntimeSizeBytes = state.baseRuntimeSizeBytes,
            isRepairRunning = state.isRepairRunning,
            approvalPolicy = state.approvalPolicy,
            profileDisplayName = state.profileDisplayName,
            isGitHubAuthorized = state.isGitHubAuthorized,
            githubAuthState = state.githubAuthState,
            onStartGitHubDeviceFlow = { viewModel.startGitHubDeviceOAuth() },
            onCancelGitHubDeviceFlow = { viewModel.cancelGitHubDeviceOAuth() },
            onOpenGitHubUrl = { openExternalUrl(it) },
            onSaveGitHubPat = { viewModel.saveGitHubPat(it) },
            onDisconnectGitHub = { viewModel.signOutGitHub() },
            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
            onToggleTheme = { viewModel.toggleTheme(it) },
            onToggleKeepAwake = { viewModel.toggleKeepScreenAwake(it) },
            onToggleCpuWakeLock = { viewModel.toggleCpuWakeLock(it) },
            onRequestNotifications = { requestNotificationPermissionOrSettings() },
            onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
            onCopyCrashLog = { copyCrashLogToClipboard() },
            onExportBackup = { runCatching { exportBackupLauncher.launch("codegram-backup.json") } },
            onImportBackup = { runCatching { importBackupLauncher.launch(arrayOf("application/json", "*/*")) } },
            onManageAgents = { viewModel.navigateTo(AppScreen.AGENTS_MANAGER) },
            onDownloadAgent = { viewModel.installAgent(it) },
            onSoftRepair = { viewModel.runSoftRepair() },
            onOpenPermissions = { viewModel.navigateTo(AppScreen.PERMISSIONS) },
            onOpenCustomInstructions = { viewModel.navigateTo(AppScreen.SETTINGS_CUSTOM_INSTRUCTIONS) },
            onOpenMemoryBrain = { viewModel.navigateTo(AppScreen.SETTINGS_MEMORY_BRAIN) },
            onOpenSkills = { viewModel.navigateTo(AppScreen.SETTINGS_SKILLS) },
            onOpenRea = { viewModel.navigateTo(AppScreen.SETTINGS_REA) },
            onOpenUsage = { viewModel.navigateTo(AppScreen.SETTINGS_USAGE) },
            onOpenPlugins = { viewModel.navigateTo(AppScreen.SETTINGS_PLUGINS) },
            onOpenAppearance = { viewModel.navigateTo(AppScreen.SETTINGS_APPEARANCE) },
            onOpenSecurity = { viewModel.navigateTo(AppScreen.SETTINGS_SECURITY) },
            onOpenVoice = { viewModel.navigateTo(AppScreen.SETTINGS_VOICE) },
            onOpenJarvis = { openJarvisLive() },
            onClearBrowserData = { viewModel.clearBrowserData() },
            voiceSummaryLabel = run {
                val s = (application as CodeGramApp).settings
                val resolved = com.codegram.android.runtime.VoiceEngineSelector.resolveActiveEngine(
                    storedEngine = s.voiceEngine,
                    hasGroqKey = s.groqApiKey.isNotBlank(),
                    hasGeminiKey = s.geminiApiKey.isNotBlank()
                )
                "${resolved.engine.displayName} · ${s.voiceLanguageMode.shortLabel}"
            },
            jarvisSummaryLabel = run {
                val s = (application as CodeGramApp).settings
                "${s.jarvisLiveModel.displayName} · ${s.jarvisVoicePreset.voiceName}"
            },
            onCopyAgentDiagnostics = {
                viewModel.copyAgentDiagnostics { text ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("CodeGram Agent Diagnostics", text))
                    viewModel.showToast("Agent diagnostics copied")
                }
            },
            includePrereleaseUpdates = state.includePrereleaseUpdates,
            onToggleIncludePrereleaseUpdates = { viewModel.setIncludePrereleaseUpdates(it) },
            updateStatusLabel = when (val u = appUpdateState) {
                is AppUpdateUiState.Checking -> "Checking GitHub Releases..."
                is AppUpdateUiState.UpToDate -> "Up to date (v${BuildConfig.VERSION_NAME})"
                is AppUpdateUiState.Downloading -> "Downloading ${u.percent}% — tap to view"
                is AppUpdateUiState.ReadyToInstall -> "Ready to install — tap to open"
                is AppUpdateUiState.PermissionNeeded -> "Install permission needed"
                is AppUpdateUiState.Error -> {
                    val reason = u.message.trim().removeSuffix(".")
                    if (reason.isNotBlank()) "$reason — tap to retry" else "Could not check — tap to retry"
                }
                else -> "GitHub Releases auto-updater"
            },
            onCheckForUpdates = onCheckForUpdates,
            onOpenAbout = { viewModel.navigateTo(AppScreen.SETTINGS_ABOUT) },
            onOpenTerms = { viewModel.navigateTo(AppScreen.SETTINGS_TERMS) },
            onOpenPrivacy = { viewModel.navigateTo(AppScreen.SETTINGS_PRIVACY) },
            onOpenLicenses = { viewModel.navigateTo(AppScreen.SETTINGS_LICENSES) },
            onSignOut = { viewModel.cleanLogoutAndSwitchAccount() }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderJarvisLiveScreen() {
        val settings = (application as CodeGramApp).settings
        val jarvisState by jarvisLiveController.state.collectAsState()
        var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }

        LaunchedEffect(Unit) {
            jarvisLiveController.syncPreferences()
            geminiKey = settings.geminiApiKey
        }

        val actions = remember(jarvisLiveController) {
            com.codegram.android.ui.voice.JarvisSettingsActions(
                onSelectModel = { jarvisLiveController.selectModel(it) },
                onSelectVoice = { jarvisLiveController.selectVoice(it) },
                onSelectThinkingLevel = { jarvisLiveController.selectThinkingLevel(it) },
                onSelectLanguageMode = { jarvisLiveController.selectLanguageMode(it) },
                onSelectIdleTimeout = { jarvisLiveController.selectIdleTimeout(it) },
                onSaveGeminiKey = { raw ->
                    settings.geminiApiKey = raw
                    geminiKey = settings.geminiApiKey
                    viewModel.showToast(if (geminiKey.isNotBlank()) "Gemini API key encrypted & saved" else "Gemini API key cleared")
                },
                onClearGeminiKey = {
                    settings.geminiApiKey = ""
                    geminiKey = ""
                    jarvisLiveController.stopSession(keepTranscripts = true)
                    viewModel.showToast("Gemini API key cleared")
                },
                onProbeAllModels = { jarvisLiveController.probeAllModels() },
                onSelectPersona = { jarvisLiveController.selectPersona(it) },
                onUpdateCustomDirective = {
                    jarvisLiveController.updateCustomDirective(it)
                    viewModel.showToast("Jarvis brain directive saved")
                },
                onSelectResponseStyle = { jarvisLiveController.selectResponseStyle(it) },
                onToggleAutoLearn = { jarvisLiveController.updateBrainToggle(autoLearn = it) },
                onToggleInjectMemories = { jarvisLiveController.updateBrainToggle(injectMemories = it) },
                onToggleInjectCustomInstructions = { jarvisLiveController.updateBrainToggle(injectCustomInstructions = it) },
                onToggleInjectAppContext = { jarvisLiveController.updateBrainToggle(injectAppContext = it) },
                onToggleSaveSessionJournal = { jarvisLiveController.updateBrainToggle(saveSessionJournal = it) },
                onTogglePreferSpeaker = { jarvisLiveController.updateBrainToggle(preferSpeaker = it) },
                onToggleAutoBargeIn = { jarvisLiveController.updateBrainToggle(autoBargeIn = it) },
                onToggleProactiveAlerts = { jarvisLiveController.updateBrainToggle(proactiveAlerts = it) },
                onToggleToolEnabled = { tool, enabled -> jarvisLiveController.toggleToolEnabled(tool, enabled) },
                onAddMemory = { content, category, importance, pinned ->
                    val saved = jarvisLiveController.addMemory(content, category, importance, pinned, source = "user")
                    if (saved != null) viewModel.showToast("Memory encrypted & saved")
                    saved != null
                },
                onUpdateMemory = { id, content, category, importance, pinned ->
                    val ok = jarvisLiveController.updateMemory(id, content, category, importance, pinned)
                    if (ok) viewModel.showToast("Memory updated")
                    ok
                },
                onToggleMemoryPin = { jarvisLiveController.toggleMemoryPin(it) },
                onDeleteMemory = {
                    jarvisLiveController.deleteMemory(it)
                    viewModel.showToast("Memory deleted")
                },
                onClearAllMemories = {
                    jarvisLiveController.clearAllMemories()
                    viewModel.showToast("All Jarvis memories cleared")
                },
                onExportMemories = {
                    val json = jarvisLiveController.exportMemoriesJson()
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("CodeGram Jarvis Memories", json))
                    viewModel.showToast("Memories JSON copied")
                },
                onClearSessionJournal = {
                    jarvisLiveController.clearSessionJournal()
                    viewModel.showToast("Session journal cleared")
                },
                onSendTestHello = { jarvisLiveController.sendTestHello() },
                onCopyDiagnostics = {
                    val report = jarvisLiveController.buildDiagnosticsReport()
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("CodeGram Jarvis Diagnostics", report))
                    viewModel.showToast("Jarvis diagnostics copied")
                },
                onUpdateConfigValue = { applyFn ->
                    jarvisLiveController.updateFullConfig { applyFn(settings) }
                },
                onRecordOwnerSample = { onProgress ->
                    jarvisLiveController.captureOwnerEnrollSample(onProgress)
                },
                onSaveOwnerVoiceprint = { samples ->
                    jarvisLiveController.saveEnrolledOwnerVoiceprint(samples)
                },
                onTestOwnerVoice = { onProgress ->
                    jarvisLiveController.testOwnerVoiceSample(onProgress)
                },
                onClearOwnerVoiceprint = {
                    jarvisLiveController.clearOwnerVoiceprint()
                    viewModel.showToast("Owner voiceprint cleared")
                },
                onCalibrateNoiseFloor = { onProgress ->
                    jarvisLiveController.calibrateRoomNoiseFloor(onProgress)
                },
                onOpenAccessibilitySettings = {
                    jarvisLiveController.openAccessibilitySettings()
                },
                onRefreshAccessibilityState = {
                    jarvisLiveController.syncPreferences()
                },
                onSelectJarvisGender = { gender ->
                    jarvisLiveController.selectJarvisGender(gender)
                    viewModel.showToast("Jarvis set to ${gender.label} voice & grammar")
                },
                onLoadToolContracts = {
                    jarvisLiveController.loadToolContracts()
                },
                onLoadOwnerConsistency = {
                    jarvisLiveController.getOwnerVoiceConsistencyPct()
                },
                onClearTranscripts = {
                    jarvisLiveController.clearTranscriptsOnly()
                    viewModel.showToast("Live transcript cleared")
                },
                onCopyText = { label, text ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText(label, text))
                    viewModel.showToast("$label copied")
                },
                onCreateVoiceSession = {
                    jarvisLiveController.createNewVoiceSession()
                    viewModel.showToast("New Jarvis session created")
                },
                onSwitchVoiceSession = { id ->
                    jarvisLiveController.switchVoiceSession(id)
                },
                onRenameVoiceSession = { id, title ->
                    jarvisLiveController.renameVoiceSession(id, title)
                    viewModel.showToast("Session renamed")
                },
                onDeleteVoiceSession = { id ->
                    jarvisLiveController.deleteVoiceSession(id)
                    viewModel.showToast("Session deleted")
                }
            )
        }

        com.codegram.android.ui.voice.JarvisLiveScreen(
            uiState = jarvisState,
            geminiSavedKey = geminiKey,
            onStartOrReconnect = { startJarvisWithPermissionCheck() },
            onStop = { jarvisLiveController.stopSession(keepTranscripts = true) },
            onToggleMute = { jarvisLiveController.toggleMute() },
            onToggleVision = { jarvisLiveController.toggleVision() },
            onInterrupt = { jarvisLiveController.interruptSpeaking() },
            onApproveOnScreen = { jarvisLiveController.approvePendingOnScreen() },
            onDenyPending = { jarvisLiveController.denyPendingConfirmation() },
            onDismissDirectorPlan = { jarvisLiveController.dismissDirectorPlan() },
            onDismissBuildRecap = { jarvisLiveController.dismissBuildRecap() },
            settingsActions = actions,
            onBack = {
                jarvisLiveController.setSurfaceMode(
                    com.codegram.android.runtime.JarvisSurfaceTransitions.onLeaveFullStage(
                        jarvisLiveController.isSessionActive()
                    )
                )
                viewModel.navigateTo(AppScreen.MAIN_CHAT)
            }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderVoiceSettingsScreen() {
        val settings = (application as CodeGramApp).settings
        val connResult by liveVoiceTranscriber.connectionTestResult.collectAsState()
        val isTestingConn by liveVoiceTranscriber.isTestingConnection.collectAsState()
        val micTestState by liveVoiceTranscriber.micTestState.collectAsState()

        var activeEngine by remember { mutableStateOf(settings.voiceEngine) }
        var activeGeminiModel by remember { mutableStateOf(settings.geminiTranscribeModel) }
        var languageMode by remember { mutableStateOf(settings.voiceLanguageMode) }
        var autoFallback by remember { mutableStateOf(settings.voiceAutoFallback) }
        var groqKey by remember { mutableStateOf(settings.groqApiKey) }
        var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }
        val speechAvailable = remember { liveVoiceTranscriber.isDeviceSpeechAvailable() }

        val resolved = com.codegram.android.runtime.VoiceEngineSelector.resolveActiveEngine(
            storedEngine = activeEngine,
            hasGroqKey = groqKey.isNotBlank(),
            hasGeminiKey = geminiKey.isNotBlank()
        )

        LaunchedEffect(Unit) {
            liveVoiceTranscriber.syncSettings()
        }

        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                liveVoiceTranscriber.stopMicTest()
            }
        }

        com.codegram.android.ui.settings.VoiceSettingsScreen(
            uiState = com.codegram.android.runtime.VoiceSettingsUiState(
                activeEngine = activeEngine,
                effectiveEngine = resolved.engine,
                fallbackNotice = resolved.statusNotice,
                speechServiceAvailable = speechAvailable,
                activeGeminiModel = activeGeminiModel,
                languageMode = languageMode,
                autoFallbackEnabled = autoFallback,
                groqKeyConfigured = groqKey.isNotBlank(),
                geminiKeyConfigured = geminiKey.isNotBlank(),
                isTestingConnection = isTestingConn,
                connectionTestResult = connResult,
                micTestState = micTestState
            ),
            groqSavedKey = groqKey,
            geminiSavedKey = geminiKey,
            onSelectEngine = { engine ->
                settings.voiceEngine = engine
                activeEngine = engine
                liveVoiceTranscriber.syncSettings()
            },
            onSelectGeminiModel = { gm ->
                settings.geminiTranscribeModel = gm
                activeGeminiModel = gm
            },
            onSelectLanguageMode = { mode ->
                settings.voiceLanguageMode = mode
                languageMode = mode
                liveVoiceTranscriber.syncSettings()
            },
            onToggleAutoFallback = { enabled ->
                settings.voiceAutoFallback = enabled
                autoFallback = enabled
            },
            onSaveGroqKey = { raw ->
                settings.groqApiKey = raw
                groqKey = settings.groqApiKey
                viewModel.showToast(if (groqKey.isNotBlank()) "Groq API key encrypted & saved" else "Groq API key cleared")
            },
            onClearGroqKey = {
                settings.groqApiKey = ""
                groqKey = ""
                viewModel.showToast("Groq API key cleared")
            },
            onSaveGeminiKey = { raw ->
                settings.geminiApiKey = raw
                geminiKey = settings.geminiApiKey
                viewModel.showToast(if (geminiKey.isNotBlank()) "Gemini API key encrypted & saved" else "Gemini API key cleared")
            },
            onClearGeminiKey = {
                settings.geminiApiKey = ""
                geminiKey = ""
                viewModel.showToast("Gemini API key cleared")
            },
            onTestConnection = { engine -> liveVoiceTranscriber.testConnection(engine) },
            onTestMic = { startMicTestWithPermission() },
            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderCustomInstructionsScreen(state: MainUiState) {
        com.codegram.android.ui.settings.CustomInstructionsScreen(
            initialEnabled = state.customInstructionsEnabled,
            initialText = state.customInstructionsText,
            saveState = state.customInstructionsSaveState,
            saveError = state.customInstructionsSaveError,
            onDirty = { viewModel.markCustomInstructionsDirty() },
            onSave = { enabled, text -> viewModel.saveCustomInstructions(enabled, text) },
            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderMemoryBrainScreen(state: MainUiState) {
        com.codegram.android.ui.settings.MemoryBrainScreen(
            uiState = state.memoryBrainState,
            onToggleSmartAutoSave = { viewModel.setBrainSmartAutoSaveEnabled(it) },
            onSelectTab = { viewModel.selectBrainTab(it) },
            onSearchQueryChange = { viewModel.searchBrainMemories(it) },
            onLoadMore = { viewModel.loadMoreBrainMemories() },
            onSaveMemory = { existing, scope, cat, content, keywords, imp, pinned ->
                viewModel.saveManualBrainMemory(existing, scope, cat, content, keywords, imp, pinned)
            },
            onTogglePin = { viewModel.togglePinBrainMemory(it) },
            onToggleArchive = { viewModel.toggleArchiveBrainMemory(it) },
            onDeleteMemory = { viewModel.deleteBrainMemory(it) },
            onExportJson = { viewModel.exportBrainMemories() },
            onImportJson = { runCatching { importBrainJsonLauncher.launch(arrayOf("application/json", "*/*")) } },
            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderSkillsScreen(state: MainUiState) {
        com.codegram.android.ui.settings.SkillsManagerScreen(
            skills = state.skills,
            isBusy = state.isSkillsBusy,
            progressText = state.skillsProgressText,
            errorMessage = state.skillsErrorMessage,
            detailSkill = state.selectedSkillDetail,
            detailMarkdown = state.selectedSkillMarkdown,
            detailBundleFiles = state.selectedSkillBundleFiles,
            detailBundleContent = state.selectedSkillBundleContent,
            updateStatus = state.skillUpdateStatus,
            updateMessage = state.skillUpdateMessage,
            canApplyRemoteUpdate = state.skillUpdateRemoteMarkdown != null,
            pendingRepoPicker = state.pendingRepoSkillPicker,
            pendingConflict = state.pendingSkillConflict,
            onImportZip = { runCatching { importSkillZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) } },
            onExportAllZip = {
                pendingExportSkillIds = null
                runCatching { exportSkillsZipLauncher.launch("codegram-skills-backup.zip") }
            },
            onExportSingleSkill = { skillId ->
                pendingExportSkillIds = listOf(skillId)
                runCatching { exportSkillsZipLauncher.launch("$skillId.zip") }
            },
            onImportGitHub = { viewModel.importSkillFromGitHub(it) },
            onConfirmRepoSelection = { viewModel.confirmInstallSelectedRepoSkills(it) },
            onCancelRepoPicker = { viewModel.cancelRepoSkillPicker() },
            onResolveConflict = { action, renameTo -> viewModel.resolveSkillConflict(action, renameTo) },
            onCreateCustomSkill = { slug, desc, body -> viewModel.createCustomSkill(slug, desc, body) },
            onToggleEnabled = { id, enabled -> viewModel.toggleSkillEnabled(id, enabled) },
            onTogglePinned = { id, pinned -> viewModel.toggleSkillPinned(id, pinned) },
            onOpenDetail = { viewModel.openSkillDetail(it) },
            onCloseDetail = { viewModel.closeSkillDetail() },
            onSaveDetailMarkdown = { id, md -> viewModel.saveEditedSkillMarkdown(id, md) },
            onOpenBundleFile = { id, path -> viewModel.openSkillBundleFile(id, path) },
            onCloseBundleFile = { viewModel.closeSkillBundleFile() },
            onCheckUpdate = { viewModel.checkSkillForUpdate(it) },
            onApplyUpdate = { viewModel.applySkillRemoteUpdate(it) },
            onDeleteSkill = { viewModel.deleteSkill(it) },
            onRefresh = { viewModel.refreshSkills() },
            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderAboutScreen(
        appUpdateState: AppUpdateUiState,
        agyUpdateState: AgyCliUpdateState,
        onCheckForUpdates: () -> Unit
    ) {
        val checkingAny = appUpdateState is AppUpdateUiState.Checking ||
            agyUpdateState is AgyCliUpdateState.Checking
        val appLabel = when (val u = appUpdateState) {
            is AppUpdateUiState.Checking -> "Checking..."
            is AppUpdateUiState.UpToDate -> "Up to date (v${BuildConfig.VERSION_NAME})"
            is AppUpdateUiState.UpdateAvailable -> "Update ${u.release.tagName} available"
            is AppUpdateUiState.Downloading -> "Downloading ${u.percent}%"
            is AppUpdateUiState.Verifying -> "Verifying APK..."
            is AppUpdateUiState.ReadyToInstall -> "Ready to install"
            is AppUpdateUiState.PermissionNeeded -> "Permission needed"
            is AppUpdateUiState.Error -> u.message
            else -> "Not checked yet"
        }
        val agyLabel = when (val a = agyUpdateState) {
            is AgyCliUpdateState.Checking -> "Checking..."
            is AgyCliUpdateState.UpToDate -> "Up to date (v${a.currentVersion})"
            is AgyCliUpdateState.UpdateAvailable -> "Update v${a.info.latestVersion} available"
            is AgyCliUpdateState.Upgrading -> "Updating ${a.percent}%"
            is AgyCliUpdateState.Completed -> "Updated to v${a.newVersion}"
            is AgyCliUpdateState.Error -> a.message
            else -> "Not checked yet"
        }
        AboutCodeGramScreen(
            isCheckingUpdates = checkingAny,
            appUpdateStatusText = appLabel,
            agyUpdateStatusText = agyLabel,
            onOpenGitHubRepo = { openExternalUrl(AboutAndLegalContent.GITHUB_REPO_URL) },
            onCheckForUpdates = onCheckForUpdates,
            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) }
        )
    }

    companion object {
        const val EXTRA_OPEN_JARVIS = "extra_open_jarvis"
    }
}

private const val STATE_ROUTE = "cg_resume_route"
private const val STATE_CHAT_ID = "cg_resume_chat_id"
private const val STATE_SESSION_MODE = "cg_resume_session_mode"
private const val STATE_SCROLL_INDEX = "cg_resume_scroll_index"
private const val STATE_SCROLL_OFFSET = "cg_resume_scroll_offset"
