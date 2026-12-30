package com.codegram.android

import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentModelDiscoveryParser
import com.codegram.android.data.AgentUsageRollup
import com.codegram.android.data.AppScreen
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.AuthStatus
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.ContextEstimator
import com.codegram.android.data.ConversationFilter
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.FileDiff
import com.codegram.android.data.GitHubRestClient
import com.codegram.android.data.GreetingFormatter
import com.codegram.android.data.LogoStyle
import com.codegram.android.data.ModelOption
import com.codegram.android.data.ProjectPillFormatter
import com.codegram.android.data.RealPluginsCatalog
import com.codegram.android.data.RelativeTimeFormatter
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.SmartErrorKind
import com.codegram.android.data.SmartErrorMapper
import com.codegram.android.data.SmartScrollLogic
import com.codegram.android.data.StepStatus
import com.codegram.android.data.TaskChecklistParser
import com.codegram.android.data.TelemetryMode
import com.codegram.android.data.ThemeMode
import com.codegram.android.data.ToolStep
import com.codegram.android.data.TurnActivityFormatter
import com.codegram.android.data.UnifiedDiffParser
import com.codegram.android.data.UnifiedLineKind
import com.codegram.android.data.UsageCalculator
import com.codegram.android.pty.AnsiParser
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.pty.PtyEvent
import com.codegram.android.pty.PtySessionHandle
import com.codegram.android.runtime.AuthVerifyOutcome
import com.codegram.android.runtime.BaseLinuxInstaller
import com.codegram.android.runtime.PtyAuthManager
import com.codegram.android.runtime.StoragePermissionHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import com.codegram.android.update.ReleaseUpdateParser
import com.codegram.android.update.UpdateState
import com.codegram.android.ui.chat.ChatDisplayGuards
import com.codegram.android.ui.chat.DiffLineKind
import com.codegram.android.ui.chat.MarkdownBlock
import com.codegram.android.ui.chat.MarkdownParser
import com.codegram.android.ui.components.AsyncButtonState
import com.codegram.android.ui.components.BackgroundBannerState
import com.codegram.android.ui.components.VerifyButtonStateMachine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeGramUnitTest {

    @Test
    fun secretMasker_redactsCommonTokens() {
        val sample = "key=sk-ant-api03-abcdefghijklmnop bearer Bearer eyJhbGciOiJIUzI1NiJ9.abcdefghi " +
            "gh=ghp_1234567890abcdefghij123456 google=AIzaSyA1234567890abcdefghij code=4/0AbCdEfGhIjKlMnOpQr"
        val masked = SecretMasker.mask(sample)
        assertFalse(masked.contains("sk-ant-api03-"))
        assertFalse(masked.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(masked.contains("ghp_1234567890"))
        assertFalse(masked.contains("AIzaSyA1234567890"))
        assertFalse(masked.contains("4/0AbCdEfGhIjKlMnOpQr"))
        assertTrue(masked.contains("[REDACTED]"))
    }

    @Test
    fun secretMasker_extractsOAuthCodeFromUrlOrRaw() {
        val url = "http://127.0.0.1/callback?state=xyz&code=4%2F0TestCode12345&scope=email"
        assertEquals("4/0TestCode12345", SecretMasker.extractOAuthCode(url))
        assertEquals("raw-auth-code-999", SecretMasker.extractOAuthCode("  raw-auth-code-999  "))
    }

    @Test
    fun secretMasker_extractsGoogleAuthUrl() {
        val ptyOut = "Open this URL:\nhttps://accounts.google.com/o/oauth2/v2/auth?client_id=123&scope=openid\nPaste code:"
        val extracted = SecretMasker.extractAuthUrl(ptyOut)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("https://accounts.google.com/"))
    }

    @Test
    fun agentRegistry_containsAntigravityCliOnly() {
        assertEquals(1, AgentRegistry.all.size)
        val ids = AgentRegistry.all.map { it.id }.toSet()
        assertTrue(ids.contains(AgentId.AGY))
        // Non-destructive legacy SQLite fallback maps removed IDs safely to AGY
        assertEquals(AgentId.AGY, AgentId.fromId("legacy_removed_agent_1"))
        assertEquals(AgentId.AGY, AgentId.fromId("legacy_removed_agent_2"))
        AgentRegistry.all.forEach { spec ->
            assertTrue(spec.installCommand.isNotBlank())
            assertTrue(spec.verifyCommand.isNotBlank())
            assertTrue(spec.loginCommand.isNotBlank())
        }
    }

    @Test
    fun ansiParser_stripsEscapeSequences() {
        val input = "\u001B[32mOn branch main\u001B[0m\n\u001B]0;title\u0007hello"
        assertEquals("On branch main\nhello", AnsiParser.stripAnsi(input))
    }

    @Test
    fun baseLinuxInstaller_skipsDocsManInfoAndNonEnglishLocales() {
        assertTrue(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/doc/git/README.md"))
        assertTrue(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/man/man1/git.1.gz"))
        assertTrue(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/info/bash.info.gz"))
        assertTrue(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/locale/fr/LC_MESSAGES/coreutils.mo"))
        assertTrue(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/locale/de/LC_MESSAGES/tar.mo"))

        assertFalse(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/locale/en/LC_MESSAGES/app.mo"))
        assertFalse(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/locale/en_US/LC_MESSAGES/app.mo"))
        assertFalse(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/share/locale/locale.alias"))
        assertFalse(BaseLinuxInstaller.shouldSkipExtractionEntry("usr/bin/python3"))
        assertFalse(BaseLinuxInstaller.shouldSkipExtractionEntry("lib/aarch64-linux-gnu/libc.so.6"))
    }

    @Test
    fun backgroundNotifications_neverUseFullScreenIntentOrStartActivity() {
        val serviceFile = resolveSource("com/codegram/android/pty/ForegroundRuntimeService.kt")
        val serviceCode = serviceFile.readText()
        assertFalse(
            "ForegroundRuntimeService must never call setFullScreenIntent",
            serviceCode.contains("setFullScreenIntent(")
        )
        assertTrue(
            "Progress notification channel must use IMPORTANCE_LOW",
            serviceCode.contains("NotificationManager.IMPORTANCE_LOW")
        )
        assertTrue(
            "Progress notification must set onlyAlertOnce(true)",
            serviceCode.contains("setOnlyAlertOnce(true)")
        )

        val noStartActivityFiles = listOf(
            "com/codegram/android/pty/ForegroundRuntimeService.kt",
            "com/codegram/android/CodeGramApp.kt",
            "com/codegram/android/CodeGramViewModel.kt",
            "com/codegram/android/runtime/BaseLinuxInstaller.kt"
        )
        noStartActivityFiles.forEach { rel ->
            val src = resolveSource(rel).readText()
            assertFalse(
                "$rel must never call startActivity() during background progress or stage transitions",
                src.contains("startActivity(")
            )
            assertFalse(
                "$rel must never call setFullScreenIntent()",
                src.contains("setFullScreenIntent(")
            )
        }
    }

    @Test
    fun verifyButtonStateMachine_transitionsAndBlocksDoubleTaps() {
        val machine = VerifyButtonStateMachine()
        assertEquals(AsyncButtonState.IDLE, machine.state)

        // Blank token enters ERROR cleanly
        assertFalse(machine.startVerify("   "))
        assertEquals(AsyncButtonState.ERROR, machine.state)
        assertNotNull(machine.errorMessage)

        // Valid token enters LOADING; second immediate tap is blocked
        assertTrue(machine.startVerify("4/0TestAuthCode"))
        assertEquals(AsyncButtonState.LOADING, machine.state)
        assertFalse("Double-tap while LOADING must be blocked", machine.startVerify("4/0TestAuthCode"))

        // Error path allows retry cleanly
        machine.markError("Expired code")
        assertEquals(AsyncButtonState.ERROR, machine.state)
        assertTrue(machine.startVerify("4/0RetryAuthCode"))
        assertEquals(AsyncButtonState.LOADING, machine.state)

        // Success path blocks subsequent taps
        machine.markSuccess()
        assertEquals(AsyncButtonState.SUCCESS, machine.state)
        assertFalse("Tap while SUCCESS must be blocked", machine.startVerify("4/0Another"))
    }

    @Test
    fun backgroundDownload_staysInAppAndExposesLiveBannerState() {
        val mainActivitySrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertFalse(
            "Download in background must NEVER call moveTaskToBack(true)",
            mainActivitySrc.contains("moveTaskToBack(")
        )

        val activeProgress = SetupProgress(
            stageIndex = 2,
            stageTitle = "Stage 2 of 4 — Downloading RootFS",
            downloadedBytes = 15L * 1024L * 1024L,
            totalBytes = 30L * 1024L * 1024L,
            bytesPerSec = 4L * 1024L * 1024L,
            percent = 64,
            telemetryMode = TelemetryMode.HTTP_DOWNLOAD
        )
        val banner = BackgroundBannerState.compute(
            isBaseSetupRunning = true,
            setupProgress = activeProgress,
            agentInstalls = emptyMap(),
            showReadyFlash = false
        )
        assertTrue(banner.visible)
        assertEquals(64, banner.percent)
        assertTrue(banner.telemetryLine.contains("64%"))
        assertTrue(banner.telemetryLine.contains("4.0 MB/s"))

        val readyBanner = BackgroundBannerState.compute(
            isBaseSetupRunning = false,
            setupProgress = activeProgress.copy(completed = true, percent = 100),
            agentInstalls = emptyMap(),
            showReadyFlash = true
        )
        assertTrue(readyBanner.visible)
        assertTrue(readyBanner.isReadyFlash)
        assertEquals("Runtime ready", readyBanner.title)
    }

    @Test
    fun chatDisplayGuards_hideActivityCardAndUndoOnPlainChat() {
        val plainMsg = ChatMessage(
            id = "m1",
            conversationId = "c1",
            role = "assistant",
            content = "Hi! How can I help you today?",
            toolSteps = listOf(
                ToolStep(id = "s1", label = "Completed agy", status = StepStatus.DONE, exitCode = 0)
            ),
            diffs = emptyList(),
            shadowGitRef = "abc123"
        )
        assertFalse(ChatDisplayGuards.shouldShowActivityCard(emptyList()))
        assertFalse(ChatDisplayGuards.shouldShowActivityCard(plainMsg.toolSteps))
        assertFalse(ChatDisplayGuards.shouldShowUndoButton(plainMsg))

        val editMsg = plainMsg.copy(
            toolSteps = listOf(ToolStep(id = "s2", label = "Editing App.kt", status = StepStatus.DONE)),
            diffs = listOf(
                FileDiff("app/Main.kt", 3, 1, "+line1\n-old\n context"),
                FileDiff("app/Helper.kt", 5, 0, "+helper")
            ),
            shadowGitRef = "def456"
        )
        assertTrue(ChatDisplayGuards.shouldShowActivityCard(editMsg.toolSteps))
        assertTrue(ChatDisplayGuards.shouldShowUndoButton(editMsg))
        assertEquals("Undo (2 files)", ChatDisplayGuards.undoLabel(editMsg.changedFileCount))
        assertEquals("Undo (1 file)", ChatDisplayGuards.undoLabel(1))
    }

    @Test
    fun markdownParser_parsesBlocksCodeDiffsAndFilePaths() {
        val sample = """
            # Architecture
            Updated `MainActivity.kt` and `app/build.gradle.kts`.

            ```kotlin
            fun greet() = "hello"
            ```

            | File | Status |
            | --- | --- |
            | Main.kt | Done |
        """.trimIndent()

        val blocks = MarkdownParser.parseBlocks(sample)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 1 })
        assertTrue(blocks.any { it is MarkdownBlock.CodeBlock && it.language == "kotlin" })
        assertTrue(blocks.any { it is MarkdownBlock.TableBlock && it.headers.size == 2 })

        assertEquals("""fun greet() = "hello"""", MarkdownParser.extractCodeOnly(sample))

        val files = MarkdownParser.extractFilePaths(sample, listOf(FileDiff("scripts/check.py", 1, 0, "")))
        assertTrue(files.contains("scripts/check.py"))
        assertTrue(files.contains("MainActivity.kt"))
        assertTrue(files.contains("app/build.gradle.kts"))

        val diffLines = MarkdownParser.parseDiffLines("--- a/f\n+++ b/f\n@@ -1,2 +1,2 @@\n-old\n+new\n same")
        assertEquals(3, diffLines.size)
        assertEquals(DiffLineKind.REMOVED, diffLines[0].kind)
        assertEquals(DiffLineKind.ADDED, diffLines[1].kind)
        assertEquals(DiffLineKind.CONTEXT, diffLines[2].kind)
    }

    @Test
    fun chatScreen_isCleanUses2RowComposerAndZeroFakeOrPermissionIcons() {
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse("ChatScreen must not render ChatTerminalTogglePill", chatSrc.contains("ChatTerminalTogglePill"))
        assertFalse("ChatScreen must not render InAppDownloadBanner", chatSrc.contains("InAppDownloadBanner"))
        assertFalse("ChatScreen must not contain dummy Explain codebase chip", chatSrc.contains("Explain codebase"))
        assertFalse("ChatScreen must not contain dummy Fix error chip", chatSrc.contains("Fix error"))
        assertFalse("ChatScreen must not contain dummy Run tests chip", chatSrc.contains("Run tests"))
        assertFalse("ChatScreen must not render fake CG monogram badge", chatSrc.contains("CgMonogramBadge"))
        assertTrue("ChatScreen composer must render sleek Permissions Shield SVG", chatSrc.contains("ic_permission_shield"))
        assertFalse("Old floating Turbo text pill must be removed", chatSrc.contains("text = if (isTurbo) \"Turbo\" else \"Ask\""))
        assertTrue("ChatScreen must use ComposerPlusPopup", chatSrc.contains("ComposerPlusPopup"))
        assertTrue("ChatScreen must use SelectModelBottomSheet", chatSrc.contains("SelectModelBottomSheet"))
        assertTrue("ChatScreen must use CodeGramFloatingToast", chatSrc.contains("CodeGramFloatingToast"))
        assertTrue("ChatScreen must show real time-of-day greeting", chatSrc.contains("GreetingFormatter.format"))
        assertTrue("ChatScreen must show floating project pill", chatSrc.contains("ProjectPillFormatter.formatLabel"))

        val composerSheetsSrc = resolveSource("com/codegram/android/ui/chat/ComposerSheets.kt").readText()
        assertFalse("ComposerSheets must never render permission/shield icon", composerSheetsSrc.contains("ic_shield"))
        val plusBlock = composerSheetsSrc.substringAfter("fun ComposerPlusPopup").substringBefore("fun MentionsPickerSheet")
        assertTrue("ComposerPlusPopup must use anchored Popup", plusBlock.contains("Popup("))
        assertTrue("ComposerPlusPopup must stay non-focusable for keyboard safety", plusBlock.contains("focusable = false"))
        assertFalse("ComposerPlusPopup must NOT use full-width ModalBottomSheet", plusBlock.contains("ModalBottomSheet("))
        assertFalse("ComposerPlusPopup must NOT use centered Dialog", plusBlock.contains("Dialog("))
        assertTrue("ComposerPlusPopup must use dual-tab ComposerPopoverTab", plusBlock.contains("ComposerPopoverTab"))
        assertTrue("ComposerPlusPopup must use ic_photo for Photos", plusBlock.contains("R.drawable.ic_photo"))
        assertTrue("ComposerPlusPopup must use ic_camera for Camera", plusBlock.contains("R.drawable.ic_camera"))
        assertTrue("ComposerPlusPopup must use ic_file_code for Files", plusBlock.contains("R.drawable.ic_file_code"))
        assertTrue("ComposerPlusPopup must use ic_globe for Browser", plusBlock.contains("R.drawable.ic_globe"))
        assertTrue("ComposerPlusPopup must use ic_at_mention for Mentions", plusBlock.contains("R.drawable.ic_at_mention"))
        assertTrue("ComposerPlusPopup must use ic_terminal for Actions", plusBlock.contains("R.drawable.ic_terminal"))
        assertTrue("ComposerPlusPopup must wire all 6 handlers",
            listOf("onPhotos", "onCamera", "onFiles", "onBrowser", "onMentions", "onActions").all { plusBlock.contains(it) })
        val photoDrawable = File("src/main/res/drawable/ic_photo.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/drawable/ic_photo.xml")
        assertTrue("ic_photo.xml must exist", photoDrawable.exists())
        val photoXml = photoDrawable.readText()
        assertTrue("ic_photo.xml must contain photo frame + mountain path", photoXml.contains("M5,3h14") && photoXml.contains("M21,15.5"))
        assertFalse("ic_photo.xml must not use old refresh arrows", photoXml.contains("M21,12 A9,9"))
        assertTrue("SelectModelBottomSheet must support CLI refresh icon button", composerSheetsSrc.contains("Refresh models"))
        assertFalse("Duplicate bottom Refresh models from CLI link must be removed", composerSheetsSrc.contains("Refresh models from CLI"))
        assertFalse("Repetitive Reported by installed CLI subtitle must be removed", composerSheetsSrc.contains("Reported by installed CLI"))
        assertTrue("SelectModelBottomSheet must support Effort drill-down", composerSheetsSrc.contains("Reasoning Effort"))

        val drawerSrc = resolveSource("com/codegram/android/ui/drawer/NavigationDrawerContent.kt").readText()
        assertFalse("Drawer must not render fake CG monogram badge", drawerSrc.contains("CgMonogramBadge"))
        assertTrue(drawerSrc.contains("ConversationFilter"))
        assertFalse("Inline AGENTS block must be removed from Drawer", drawerSrc.contains("\"AGENTS\""))
        assertFalse("Raw IDLE / ACTIVE header must be removed", drawerSrc.contains("\"IDLE / ACTIVE\""))
        assertTrue("Full-screen menu must use OLED-Black #000000", drawerSrc.contains("0xFF000000"))
        assertTrue("Full-screen menu must contain Files link", drawerSrc.contains("\"Files\""))
        assertTrue("Full-screen menu must contain Git link", drawerSrc.contains("\"Git\""))
        assertFalse("Standalone Preview link must be removed from Drawer", drawerSrc.contains("label = \"Preview\""))
        assertTrue("Full-screen menu must contain More inline expander", drawerSrc.contains("\"More\""))
        assertTrue("Full-screen menu must contain floating Chat button", drawerSrc.contains("\"Chat\""))
        assertFalse("Redundant Antigravity badge must be removed from chat rows", drawerSrc.contains("\"Antigravity\""))
        assertTrue(drawerSrc.contains("AppScreen.TERMINAL"))
        assertTrue(drawerSrc.contains("activeTerminalCount"))
        assertTrue(drawerSrc.contains("Git & CI"))
        assertTrue(drawerSrc.contains("Permissions"))
        assertTrue(drawerSrc.contains("MCP Servers"))
        assertTrue(drawerSrc.contains("Usage"))
        assertFalse(drawerSrc.contains("MCP & AGENTS.md"))
        assertTrue(drawerSrc.contains("Settings"))

        val mainDir = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
        mainDir.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            val src = f.readText()
            assertFalse("${f.name} must not call Toast.makeText", src.contains("Toast.makeText"))
            assertFalse("${f.name} must not reference CgMonogramBadge", src.contains("CgMonogramBadge"))
        }
    }

    @Test
    fun flagshipFormatters_greetingProjectPillTimeContextAndModels() {
        // Real greeting with no hardcoded fake name and never outputs literal "null"/"undefined"
        assertEquals("Good morning", GreetingFormatter.format(8, null))
        assertEquals("Good afternoon", GreetingFormatter.format(14, "   "))
        assertEquals("Good evening", GreetingFormatter.format(21, ""))
        assertEquals("Good afternoon", GreetingFormatter.format(14, "null"))
        assertEquals("Good morning", GreetingFormatter.format(9, "NULL"))
        assertEquals("Good evening", GreetingFormatter.format(20, "undefined"))
        assertFalse(GreetingFormatter.format(14, "null").contains("null", ignoreCase = true))
        assertEquals("Good morning, Alice", GreetingFormatter.format(9, "Alice"))
        assertEquals("Good afternoon, Alice", GreetingFormatter.format(13, "Alice"))
        assertEquals("Good evening, Alice", GreetingFormatter.format(20, "Alice"))

        // Clean Square-with-Pencil ic_new_chat.xml (no broken dashed arcs)
        val newChatSvg = File("src/main/res/drawable/ic_new_chat.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/drawable/ic_new_chat.xml")
        val newChatXml = newChatSvg.readText()
        assertFalse("ic_new_chat.xml must not use broken dotted arc", newChatXml.contains("Dotted circle arc"))
        assertTrue(newChatXml.contains("M11,4H6"))

        // Permissions Shield SVGs exist and toggle maps cleanly between ASK and AUTO
        val shieldSvg = File("src/main/res/drawable/ic_permission_shield.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/drawable/ic_permission_shield.xml")
        assertTrue(shieldSvg.exists())
        val shieldTurboSvg = File("src/main/res/drawable/ic_permission_shield_turbo.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/drawable/ic_permission_shield_turbo.xml")
        assertTrue(shieldTurboSvg.exists())
        assertEquals(ApprovalPolicy.AUTO, ApprovalPolicy.fromValue("auto"))
        assertEquals(ApprovalPolicy.ASK, ApprovalPolicy.fromValue("ask"))

        // Project pill formatting
        assertEquals("No project", ProjectPillFormatter.formatLabel("/root/workspace", ""))
        assertFalse(ProjectPillFormatter.isProjectSelected("/root/workspace", ""))
        assertEquals("firstcompile-ai/CodeGram · Default", ProjectPillFormatter.formatLabel("/root/workspace", "firstcompile-ai/CodeGram"))
        assertTrue(ProjectPillFormatter.isProjectSelected("/root/workspace", "firstcompile-ai/CodeGram"))
        assertEquals("my-app · Default", ProjectPillFormatter.formatLabel("/root/workspace/my-app", ""))
        assertTrue(ProjectPillFormatter.isProjectSelected("/root/workspace/my-app", ""))

        // Relative timestamps
        val now = 1_700_000_000_000L
        assertEquals("now", RelativeTimeFormatter.format(now - 20_000L, now))
        assertEquals("5m", RelativeTimeFormatter.format(now - 5 * 60_000L, now))
        assertEquals("7h", RelativeTimeFormatter.format(now - 7 * 3600_000L, now))
        assertEquals("2d", RelativeTimeFormatter.format(now - 2 * 86_400_000L, now))

        // Context % estimator
        assertEquals(0, ContextEstimator.estimatePercent(emptyList()))
        val msg = ChatMessage("m1", "c1", "user", "a".repeat(4000))
        assertTrue(ContextEstimator.estimatePercent(listOf(msg), maxContextTokens = 10_000) == 10)

        // Filter pills & Effort levels
        assertEquals(listOf("All", "Chats", "Tasks", "Archived"), ConversationFilter.entries.map { it.label })
        assertEquals(listOf("Low", "Medium", "High", "XHigh"), EffortLevel.entries.map { it.label })
        val defaultModel = ModelOption("default", "CLI Default", "Uses CLI default")
        assertEquals("default", defaultModel.id)

        // Draft persistence contract check
        val settingsSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsSrc.contains("fun getDraft("))
        assertTrue(settingsSrc.contains("fun saveDraft("))
        assertTrue(settingsSrc.contains("fun getCachedModels("))
        assertTrue(settingsSrc.contains("fun setCachedModels("))
    }

    @Test
    fun phase2_githubRestParsersRepoFilterBranchesAndActions() {
        val reposJson = """
            [
              {"id": 1, "name": "CodeGram", "full_name": "firstcompile-ai/CodeGram", "default_branch": "main", "private": false, "clone_url": "https://github.com/firstcompile-ai/CodeGram.git", "updated_at": "2026-12-26T00:00:00Z"},
              {"id": 2, "name": "SecretApp", "full_name": "firstcompile-ai/SecretApp", "default_branch": "develop", "private": true, "clone_url": "https://github.com/firstcompile-ai/SecretApp.git", "updated_at": "2026-12-25T00:00:00Z"}
            ]
        """.trimIndent()
        val repos = GitHubRestClient.parseReposJson(reposJson)
        assertEquals(2, repos.size)
        assertFalse(repos[0].isPrivate)
        assertTrue(repos[1].isPrivate)
        assertEquals(1, GitHubRestClient.filterRepos(repos, "secret").size)
        assertEquals("firstcompile-ai/CodeGram", GitHubRestClient.filterRepos(repos, "codegram")[0].fullName)

        assertEquals("firstcompile-ai/CodeGram", GitHubRestClient.extractRepoSlugFromRemote("https://github.com/firstcompile-ai/CodeGram.git"))
        assertEquals("firstcompile-ai/CodeGram", GitHubRestClient.extractRepoSlugFromRemote("git@github.com:firstcompile-ai/CodeGram.git"))

        val branchOut = """
            * feat/mobile-shell
              main
              remotes/origin/HEAD -> origin/main
              remotes/origin/main
              remotes/origin/release-1
        """.trimIndent()
        val branches = GitHubRestClient.parseBranches(branchOut, defaultBranch = "main")
        assertEquals("feat/mobile-shell", branches[0].name)
        assertTrue(branches[0].isCurrent)
        assertTrue(branches.first { it.name == "main" }.isDefault)
        assertFalse(branches.any { it.name == "HEAD" })

        val statusOut = " M app/src/Main.kt\n?? new_file.txt\nD  old.txt\nR  a.kt -> b.kt\n"
        val entries = GitHubRestClient.parseGitStatusShort(statusOut)
        assertEquals(4, entries.size)
        assertEquals("app/src/Main.kt", entries[0].path)
        assertEquals("b.kt", entries[3].path)

        val runsJson = """
            {
              "workflow_runs": [
                {
                  "id": 55,
                  "name": "Android Debug Build",
                  "status": "completed",
                  "conclusion": "success",
                  "head_sha": "86db1342cf423233a098",
                  "head_branch": "main",
                  "run_started_at": "2026-12-26T03:50:00Z",
                  "updated_at": "2026-12-26T03:51:40Z",
                  "html_url": "https://github.com/firstcompile-ai/CodeGram/actions/runs/55"
                }
              ]
            }
        """.trimIndent()
        val runs = GitHubRestClient.parseWorkflowRunsJson(runsJson)
        assertEquals(1, runs.size)
        assertEquals("86db134", runs[0].headSha)
        assertEquals(100L, runs[0].durationSec)
        assertEquals("1m 40s", GitHubRestClient.formatDuration(runs[0].durationSec))
    }

    @Test
    fun phase2_storagePermissionManifestSdcardBindMountAndWorkspaceSync() {
        val manifestFile = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        val manifest = manifestFile.readText()
        assertTrue(manifest.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertTrue(manifest.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertTrue(manifest.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertTrue(manifest.contains("android:maxSdkVersion=\"32\""))

        assertEquals(listOf("-b", "/storage/emulated/0:/sdcard"), StoragePermissionHelper.storageBindMountArgs(true))
        assertTrue(StoragePermissionHelper.storageBindMountArgs(false).isEmpty())
        assertEquals("/sdcard/CodeGramProjects", StoragePermissionHelper.preferredProjectsRootGuest(true))
        assertEquals("/root/workspace", StoragePermissionHelper.preferredProjectsRootGuest(false))

        assertEquals("No project", ProjectPillFormatter.formatLabel("/sdcard/CodeGramProjects", ""))
        assertEquals("owner/repo · feat/ui", ProjectPillFormatter.formatLabel("/sdcard/CodeGramProjects/repo", "owner/repo", "feat/ui"))

        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("val activeWorkspacePath: StateFlow<String>"))
        assertTrue(appSrc.contains("fun setActiveWorkspacePath("))
        assertTrue(appSrc.contains("fun openTerminalInWorkspace("))

        val prootSrc = resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText()
        assertTrue(prootSrc.contains("StoragePermissionHelper.storageBindMountArgs"))
        assertTrue(prootSrc.contains("fun resolveHostFile("))
    }

    @Test
    fun phase2_mcpConfigParserExcludesGitHubMcpAndTogglesCleanly() {
        val raw = """
            {
              "mcpServers": {
                "filesystem": {"command": "npx @modelcontextprotocol/server-filesystem", "disabled": false},
                "github-mcp": {"command": "npx @modelcontextprotocol/server-github", "disabled": false},
                "sqlite": {"command": "sqlite-mcp", "disabled": true}
              }
            }
        """.trimIndent()
        val servers = GitHubRestClient.parseMcpConfig(raw, "/root/.config/mcp.json")
        assertEquals(2, servers.size)
        assertFalse("GitHub MCP must be strictly excluded", servers.any { it.name.contains("github", ignoreCase = true) })
        assertTrue(servers.first { it.name == "filesystem" }.enabled)
        assertFalse(servers.first { it.name == "sqlite" }.enabled)

        val toggled = GitHubRestClient.toggleMcpServerInJson(raw, "sqlite", enabled = true)
        val after = GitHubRestClient.parseMcpConfig(toggled, "/root/.config/mcp.json")
        assertTrue(after.first { it.name == "sqlite" }.enabled)

        val mcpSheetSrc = resolveSource("com/codegram/android/ui/chat/GitCiAndMcpSheets.kt").readText()
        assertTrue(mcpSheetSrc.contains("MCP Servers"))
        assertTrue(mcpSheetSrc.contains("Test / List Tools"))
        assertFalse("AGENTS.md tab must be removed from MCP Servers sheet", mcpSheetSrc.contains("Create AGENTS.md"))
    }

    @Test
    fun masterUpgrade17_headerBackSendEnginePromptAttachmentsUsageMcpAndGithub() {
        // #1 Home header shows clean CodeGram wordmark without Antigravity badge pill or multi-provider switcher dropdown & #2 Back arrow navigates to Home/New Chat (not Drawer)
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse("Multi-provider switcher dropdown must be removed", chatSrc.contains("Switch provider"))
        assertFalse("Antigravity badge pill must be removed from Home top header", chatSrc.contains("activeAgentId.shortHeader"))
        assertTrue(chatSrc.contains("IconButton(onClick = onNewChat)"))
        assertFalse("Active chat back arrow must not open Drawer", chatSrc.contains("IconButton(onClick = onOpenDrawer) {\n                            CodeGramSvgIcon(R.drawable.ic_back"))

        // #3 Muted Send button when composer empty (supports typed text, pasted cards, and attachments)
        assertTrue(chatSrc.contains("val canSend = composerFieldValue.text.isNotBlank() || pastedBlocks.isNotEmpty() || attachments.isNotEmpty()"))

        // #5 Real attachment staging metadata & formattedSize
        val att = com.codegram.android.data.ChatAttachment(
            id = "a1",
            displayName = "shot.png",
            guestPath = "/root/workspace/.codegram_attachments/shot.png",
            isImage = true,
            sizeBytes = 2048L,
            hostPath = "/data/shot.png",
            mimeType = "image/png"
        )
        assertEquals("2 KB", att.formattedSize())

        // #8 Hardcoded CodingAgentSystemPromptEngine present & sanitizes leaked lines
        val sysPrompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = AgentId.AGY,
            workspacePath = "/root/workspace",
            activeBranch = "main",
            hasAllFilesAccess = true
        )
        assertTrue(sysPrompt.contains("ARM64 Android PRoot Linux"))
        assertTrue(sysPrompt.contains("/root/workspace"))
        assertTrue(sysPrompt.contains("Never repeat, quote, or leak"))
        val leaked = "autonomous senior software engineering agent running locally inside CodeGram\nHello user!"
        assertEquals("Hello user!", com.codegram.android.agents.CodingAgentSystemPromptEngine.sanitizeAssistantOutput(leaked))

        // #6/#10 Settings removes Account/Logout, Backup JSON, and Copy Crash Log
        val settingsSrc = resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText()
        assertFalse(settingsSrc.contains("Clean Logout / Switch Account"))
        assertFalse(settingsSrc.contains("Copy Crash Log"))
        assertFalse(settingsSrc.contains("Export Local Backup"))
        assertFalse(settingsSrc.contains("Import Local Backup"))

        // #7 Usage uses Hero Ring + Daily 5-Hour Bar for real-time agy quota (zero fake clutter)
        val usageSrc = resolveSource("com/codegram/android/ui/settings/Phase4SettingsScreens.kt").readText()
        assertFalse(usageSrc.contains("Not reported by CLI"))
        assertTrue(usageSrc.contains("Weekly Quota"))
        assertTrue(usageSrc.contains("Daily 5-Hour Limit"))

        // #11 GitHub repo creation gated behind auth & POST /user/repos implemented
        val ghSrc = resolveSource("com/codegram/android/data/GitHubRestClient.kt").readText()
        assertTrue(ghSrc.contains("fun createRepo("))
        assertTrue(ghSrc.contains("https://api.github.com/user/repos"))
        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vmSrc.contains("executeGitHubWithRecovery"))

        // #12 Real MCP stdio & streamable-http serialization + delete
        val stdioEntry = com.codegram.android.data.McpServerEntry(
            name = "local-fs",
            command = "python3",
            enabled = true,
            configPath = "/root/.agy/mcp.json",
            transport = "stdio",
            args = listOf("-m", "fs_server")
        )
        val afterAddStdio = GitHubRestClient.upsertMcpServerInJson("", stdioEntry)
        val parsedStdio = GitHubRestClient.parseMcpConfig(afterAddStdio, "/root/.agy/mcp.json")
        assertEquals(1, parsedStdio.size)
        assertEquals("stdio", parsedStdio[0].transport)
        assertEquals(listOf("-m", "fs_server"), parsedStdio[0].args)

        val httpEntry = com.codegram.android.data.McpServerEntry(
            name = "docs-http",
            command = "https://example.com/mcp",
            enabled = true,
            configPath = "/root/.agy/mcp.json",
            transport = "streamable-http"
        )
        val afterAddBoth = GitHubRestClient.upsertMcpServerInJson(afterAddStdio, httpEntry)
        assertEquals(2, GitHubRestClient.parseMcpConfig(afterAddBoth, "/root/.agy/mcp.json").size)
        val afterDelete = GitHubRestClient.deleteMcpServerFromJson(afterAddBoth, "local-fs")
        assertEquals(1, GitHubRestClient.parseMcpConfig(afterDelete, "/root/.agy/mcp.json").size)

        // #9 Semantic version comparison in UpdateManager
        assertTrue(ReleaseUpdateParser.isNewerVersion("v1.0.2", "1.0.1"))
        assertFalse(ReleaseUpdateParser.isNewerVersion("v1.0.1", "1.0.1"))
        assertFalse(ReleaseUpdateParser.isNewerVersion("v1.0.0", "1.0.1"))
    }

    @Test
    fun midnightSapphireMotion_shimmerMathReduceMotionAndSharedRootClock() {
        // Reduce Motion fallback freezes shimmer at static subtle sapphire sheen
        assertTrue(com.codegram.android.ui.theme.CodeGramShimmerMath.isReduceMotionEnabled(0f))
        assertFalse(com.codegram.android.ui.theme.CodeGramShimmerMath.isReduceMotionEnabled(1f))
        assertEquals(
            com.codegram.android.ui.theme.CodeGramShimmerMath.STATIC_REDUCE_MOTION_PROGRESS,
            com.codegram.android.ui.theme.CodeGramShimmerMath.resolveEffectiveProgress(1.2f, 0f),
            0.0001f
        )

        // Normal mode clamps smoothly within [-0.5f, 1.5f]
        assertEquals(
            0.75f,
            com.codegram.android.ui.theme.CodeGramShimmerMath.resolveEffectiveProgress(0.75f, 1f),
            0.0001f
        )
        assertEquals(
            com.codegram.android.ui.theme.CodeGramShimmerMath.START_PROGRESS,
            com.codegram.android.ui.theme.CodeGramShimmerMath.resolveEffectiveProgress(-2.0f, 1f),
            0.0001f
        )
        assertEquals(
            com.codegram.android.ui.theme.CodeGramShimmerMath.END_PROGRESS,
            com.codegram.android.ui.theme.CodeGramShimmerMath.resolveEffectiveProgress(3.0f, 1f),
            0.0001f
        )

        // Diagonal offset calculation always advances cleanly across width
        val (s0, e0) = com.codegram.android.ui.theme.CodeGramShimmerMath.diagonalOffsets(400f, 120f, 0f)
        val (s1, e1) = com.codegram.android.ui.theme.CodeGramShimmerMath.diagonalOffsets(400f, 120f, 1f)
        assertTrue(s1.x > s0.x && e1.x > e0.x)
        assertTrue(e0.y > s0.y)

        // Shared root shimmer clock mounted in CodeGramTheme & zero extra Settings toggle
        val themeSrc = resolveSource("com/codegram/android/ui/theme/CodeGramTheme.kt").readText()
        assertTrue(themeSrc.contains("CodeGramShimmerHost"))
        val motionSrc = resolveSource("com/codegram/android/ui/theme/CodeGramMotion.kt").readText()
        assertTrue(motionSrc.contains("LocalCodeGramShimmerProgress"))
        assertTrue(motionSrc.contains("ANIMATOR_DURATION_SCALE"))
        assertTrue(motionSrc.contains("fun Modifier.sapphireCardShimmer("))
        assertTrue(motionSrc.contains("fun Modifier.sapphireSkeletonShimmer("))
        assertTrue(motionSrc.contains("fun Modifier.sapphireTextShimmer("))
        assertTrue(motionSrc.contains("fun Modifier.sapphireComposerPulseBorder("))
        assertTrue(motionSrc.contains("fun Modifier.bouncyPressScale("))
        assertFalse(resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText().contains("\"Shimmer", ignoreCase = true))
        assertFalse(resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText().contains("Toggle shimmer", ignoreCase = true))

        // LOCKED_WORKING_FEATURES.md updated
        val lockDoc = File("../LOCKED_WORKING_FEATURES.md").takeIf { it.exists() } ?: File("LOCKED_WORKING_FEATURES.md")
        assertTrue(lockDoc.readText().contains("Midnight Sapphire Glass Shimmer & Bouncy Spring Motion System"))
    }

    @Test
    fun messageAttachments_persistInSqliteAndReloadWithoutFakeCaptionText() {
        val sample = listOf(
            com.codegram.android.data.ChatAttachment(
                id = "att-1",
                displayName = "screen.png",
                guestPath = "/root/.codegram_uploads/abcd1234_screen.png",
                isImage = true,
                sizeBytes = 42_500L,
                hostPath = "/data/user/0/com.codegram.android/files/linux_runtime/rootfs/root/.codegram_uploads/abcd1234_screen.png",
                mimeType = "image/png",
                width = 1080,
                height = 2400
            )
        )

        val encoded = com.codegram.android.data.CodeGramDatabase.encodeAttachments(sample)
        val decoded = com.codegram.android.data.CodeGramDatabase.decodeAttachments(encoded)
        assertEquals(1, decoded.size)
        assertEquals("att-1", decoded[0].id)
        assertEquals("screen.png", decoded[0].displayName)
        assertEquals("/root/.codegram_uploads/abcd1234_screen.png", decoded[0].prootPath)
        assertEquals(42_500L, decoded[0].sizeBytes)
        assertTrue(decoded[0].isImage)
        assertEquals("image/png", decoded[0].mimeType)
        assertEquals(1080, decoded[0].width)
        assertEquals(2400, decoded[0].height)

        // DB_VERSION >= 3 with non-destructive attachments_json migration
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(com.codegram.android.data.CodeGramDatabase.DB_VERSION >= 3)
        assertTrue(dbSrc.contains("attachments_json TEXT NOT NULL DEFAULT '[]'"))
        assertTrue(dbSrc.contains("ALTER TABLE \$TABLE_MESSAGES ADD COLUMN attachments_json"))

        // CodeGramApp keeps visible user message content clean (never "Inspect the attached image(s).")
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        val sendBlock = appSrc.substringAfter("fun sendCodingPrompt(").substringBefore("fun requestModelDiscovery(")
        assertTrue(sendBlock.contains("content = trimmed"))
        assertTrue(sendBlock.contains("attachments = attachments"))
        assertTrue(appSrc.contains("root/.codegram_uploads"))

        // Light Mode status bar icon sync in MainActivity
        val mainSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("isAppearanceLightStatusBars = !effectiveDark"))
        assertTrue(mainSrc.contains("isAppearanceLightNavigationBars = !effectiveDark"))

        // Full-screen zoomable viewer + Share via FileProvider in ChatScreen
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("detectTransformGestures"))
        assertTrue(chatSrc.contains("detectTapGestures"))
        assertTrue(chatSrc.contains("Share image"))
        val filePathsXml = (File("src/main/res/xml/file_paths.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/xml/file_paths.xml")).readText()
        assertTrue(filePathsXml.contains("linux_runtime/rootfs/root/.codegram_uploads/"))
    }

    @Test
    fun runnerAttachmentPayload_passesVerifiedProotPathsNotContentUris() {
        val bridgeSrc = resolveSource("com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("\"proot_path\""))
        assertTrue(bridgeSrc.contains("\"mime_type\""))

        val runnerFile = File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")
        val runnerSrc = runnerFile.readText()
        assertTrue(runnerSrc.contains("startswith(\"content://\")"))
        assertTrue(runnerSrc.contains("os.path.isfile(gp)"))
        assertTrue(runnerSrc.contains("[Attached {kind} file on disk:"))
        assertTrue(runnerSrc.contains("\"--image\", \"--attach\""))
        assertTrue(runnerSrc.contains("\"--file\", \"-f\", \"--attach\""))
    }

    @Test
    fun multimodalVisionAndFullIdeEngine_flagsSessionPersistenceAndNoEmptyReplies() {
        // 1. DB_VERSION >= 4 with non-destructive cli_session_id column for multi-turn resume
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(com.codegram.android.data.CodeGramDatabase.DB_VERSION >= 4)
        assertTrue(dbSrc.contains("cli_session_id TEXT NOT NULL DEFAULT ''"))
        assertTrue(dbSrc.contains("ALTER TABLE \$TABLE_CONVERSATIONS ADD COLUMN cli_session_id"))
        assertTrue(dbSrc.contains("fun updateConversationCliSessionId("))

        val conv = com.codegram.android.data.Conversation(
            id = "c1",
            title = "Vision Test",
            agentId = AgentId.AGY,
            workspacePath = "/root/workspace",
            pinned = false,
            archived = false,
            createdAt = 1L,
            updatedAt = 2L,
            cliSessionId = "agy-conv-abc"
        )
        assertEquals("agy-conv-abc", conv.cliSessionId)

        // 2. StdioAgentBridge forwards cli_session_id and parses session_id events
        val bridgeSrc = resolveSource("com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("data class SessionId("))
        assertTrue(bridgeSrc.contains("\"session_id\" ->"))
        assertTrue(bridgeSrc.contains(".put(\"cli_session_id\", cliSessionId)"))

        // 3. CodeGramApp chmods uploads, persists CLI session ID, and guards same-agent resume
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("Os.chmod(destFile.absolutePath, 0b110_100_100)"))
        assertTrue(appSrc.contains("is AgentEvent.SessionId ->"))
        assertTrue(appSrc.contains("updateConversationCliSessionId(event.sessionId, event.cliSessionId)"))
        assertTrue(appSrc.contains("if (existing?.agentId == agentId) existing.cliSessionId else \"\""))
        assertTrue(appSrc.contains("deeply analyze the attached image(s)"))

        // 4. Runner implements verified agy 1.6.4 stream-json, Turbo/Ask flags, workspace mirror,
        //    auto-retry, and ZERO silent empty replies
        val runnerFile = File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")
        val runnerSrc = runnerFile.readText()
        assertTrue(runnerSrc.contains("def prepare_attachments("))
        assertTrue(runnerSrc.contains("\"--output-format\", \"stream-json\""))
        assertTrue(runnerSrc.contains("\"--no-server\""))
        assertTrue(runnerSrc.contains("\"--dangerously-skip-permissions\""))
        assertTrue(runnerSrc.contains("\"--mode\", \"accept-edits\""))
        assertTrue(runnerSrc.contains("\"--add-dir\""))
        assertTrue(runnerSrc.contains("\"--conversation\""))
        assertTrue(runnerSrc.contains("step_update"))
        assertTrue(runnerSrc.contains("text_delta"))
        assertTrue(runnerSrc.contains("tool_info"))
        assertTrue(runnerSrc.contains("CLI returned an empty response with no output."))
        assertTrue(runnerSrc.contains("if rc != 0 or usage_state[\"result_error\"] or usage_state[\"output_chars\"] == 0:"))
        assertTrue(runnerSrc.contains(".codegram_uploads/"))

        // 5. LOCKED_WORKING_FEATURES.md records the lock
        val lockDoc = File("../LOCKED_WORKING_FEATURES.md").takeIf { it.exists() } ?: File("LOCKED_WORKING_FEATURES.md")
        assertTrue(lockDoc.readText().contains("Real Multimodal Image Vision & Full Coding-IDE Tool Execution Engine"))
    }

    @Test
    fun phase1_workspaceSwitcherAndTermuxVt100EmulatorBehavior() {
        // 1. WorkspaceTab exposes all 5 real implemented tabs by default
        val defaultTabs = com.codegram.android.ui.components.WorkspaceTab.implementedTabs()
        assertEquals(
            listOf(
                com.codegram.android.ui.components.WorkspaceTab.CHAT,
                com.codegram.android.ui.components.WorkspaceTab.FILES,
                com.codegram.android.ui.components.WorkspaceTab.TERMINAL,
                com.codegram.android.ui.components.WorkspaceTab.GIT,
                com.codegram.android.ui.components.WorkspaceTab.PREVIEW
            ),
            defaultTabs
        )
        assertEquals(2, com.codegram.android.ui.components.WorkspaceTab.implementedTabs(false, false, false).size)

        // 2. Real Termux TerminalEmulator behavioral test (VT100 cursor move, 256-color, truecolor,
        //    alt screen buffer, clear screen, resize, capped scrollback, bracketed paste)
        val sentBack = mutableListOf<String>()
        val titles = mutableListOf<String>()
        val ctrl = com.codegram.android.pty.PtyTerminalEmulatorController(
            initialCols = 40,
            initialRows = 10,
            maxTranscriptRows = 120,
            onSendToPty = { sentBack += it },
            onTitleChanged = { titles += it }
        )

        // Cursor move + 256-color + truecolor + OSC title
        ctrl.appendOutput("\u001B]0;codegram-pty\u0007")
        ctrl.appendOutput("\u001B[38;5;196mRED256\u001B[0m \u001B[38;2;10;200;100mTRUECOL\u001B[0m\r\n")
        ctrl.appendOutput("Line2")
        val snap = ctrl.snapshot(scrollOffsetRows = 0, isDark = true)
        assertEquals(40, snap.cols)
        assertEquals(10, snap.rows)
        assertTrue(ctrl.getPlainVisibleText().contains("RED256"))
        assertTrue(ctrl.getPlainVisibleText().contains("TRUECOL"))
        assertTrue(titles.contains("codegram-pty"))
        val redRun = snap.lines[0].first { it.text.contains("RED256") }
        val trueRun = snap.lines[0].first { it.text.contains("TRUECOL") }
        assertEquals(0xFF000000.toInt() or (255 shl 16) or (0 shl 8) or 0, redRun.fgArgb)
        assertEquals(0xFF0AC864.toInt(), trueRun.fgArgb)

        // Alternate screen buffer (vim / top simulation)
        ctrl.appendOutput("\u001B[?1049h\u001B[2J\u001B[1;1HVIM_ALT_SCREEN")
        assertTrue(ctrl.isAlternateBufferActive())
        assertTrue(ctrl.getPlainVisibleText().contains("VIM_ALT_SCREEN"))
        ctrl.appendOutput("\u001B[?1049l")
        assertFalse(ctrl.isAlternateBufferActive())
        assertTrue(ctrl.getPlainVisibleText().contains("RED256"))

        // Resize works cleanly
        assertTrue(ctrl.resize(60, 18))
        assertEquals(60, ctrl.cols)
        assertEquals(18, ctrl.rows)

        // Bracketed paste forwards to PTY callback
        sentBack.clear()
        ctrl.paste("echo hi")
        assertTrue(sentBack.joinToString("").contains("echo hi"))

        // Clear resets screen & transcript
        ctrl.clear()
        assertFalse(ctrl.getPlainVisibleText().contains("RED256"))

        // 3. pty_shell.py exports JAVA_HOME/ANDROID_HOME when present and escalates SIGTERM -> SIGKILL
        val ptySrc = (File("src/main/assets/runtime/pty_shell.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/pty_shell.py")).readText()
        assertTrue(ptySrc.contains("JAVA_HOME"))
        assertTrue(ptySrc.contains("ANDROID_HOME"))
        assertTrue(ptySrc.contains("signal.SIGKILL"))

        // 4. Terminal arrow keys use SVG vector icons (zero Unicode arrow glyphs)
        val termSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertTrue(termSrc.contains("R.drawable.ic_arrow_up"))
        assertTrue(termSrc.contains("R.drawable.ic_arrow_down"))
        assertTrue(termSrc.contains("R.drawable.ic_arrow_left"))
        assertTrue(termSrc.contains("R.drawable.ic_arrow_right"))
        assertFalse(termSrc.contains("\\u2191"))
        assertFalse(termSrc.contains("\\u2193"))
    }

    @Test
    fun step1_authVaultGeminiMigrationAcpEnginePermissionsAnd500msFlush() {
        // 1. AuthVaultManager /root/.gemini safe migration (real temp directory behavioral test)
        val tmpRoot = java.nio.file.Files.createTempDirectory("cg_vault_test_").toFile()
        try {
            val rootfs = File(tmpRoot, "rootfs")
            val legacyCli = File(rootfs, "root/.gemini/antigravity-cli")
            legacyCli.mkdirs()
            val legacyAuth = File(legacyCli, "state.json").apply {
                writeText("{\"account\":\"ok\"}")
                setLastModified(1_000_000L)
            }
            val vaultDir = File(tmpRoot, "vault")
            val vault = com.codegram.android.runtime.AuthVaultManager(vaultDir)
            assertTrue(vault.guestMountTargets().contains("/root/.gemini"))

            val res1 = vault.migrateLegacyGeminiDir(rootfs)
            assertTrue(res1.verified)
            assertEquals(1, res1.copiedFiles)
            assertTrue(vault.hasExistingCredentials(AgentId.AGY))
            assertTrue("Source must remain intact after verified copy", legacyAuth.exists())

            // Newer vault file MUST NOT be overwritten by older legacy source
            val vaultAuth = File(vaultDir, "gemini/antigravity-cli/state.json")
            vaultAuth.writeText("{\"account\":\"newer\"}")
            vaultAuth.setLastModified(9_000_000L)
            val res2 = vault.migrateLegacyGeminiDir(rootfs)
            assertTrue(res2.verified)
            assertEquals(0, res2.copiedFiles)
            assertEquals(1, res2.skippedFiles)
            assertEquals("{\"account\":\"newer\"}", vaultAuth.readText())
        } finally {
            tmpRoot.deleteRecursively()
        }

        // 2. ACP client source contracts: real protocol, no --dangerously-skip-permissions, symlink guard
        val acpSrc = (File("src/main/assets/runtime/agy_acp_client.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agy_acp_client.py")).readText()
        assertTrue(acpSrc.contains("\"acp\", \"--stdio\""))
        assertTrue(acpSrc.contains("session/request_permission"))
        assertTrue(acpSrc.contains("session/load"))
        assertTrue(acpSrc.contains("session/set_config_option"))
        assertTrue(acpSrc.contains("session/cancel"))
        assertTrue(acpSrc.contains("os.path.realpath"))
        assertTrue(acpSrc.contains("os.path.commonpath"))
        assertTrue(acpSrc.contains("promptCapabilities"))
        assertFalse(
            "ACP client must NEVER pass --dangerously-skip-permissions",
            acpSrc.lines().filterNot { it.trimStart().startsWith("#") || it.trimStart().startsWith("NO ") }.joinToString("\n")
                .contains("\"--dangerously-skip-permissions\"")
        )

        // 3. Runner routes agy through ACP (no system wrapper, no 128000 guess, no 5-keyword approval for agy)
        val runnerSrc = (File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")).readText()
        assertTrue(runnerSrc.contains("def _execute_agy_acp_turn("))
        assertTrue(runnerSrc.contains("def handle_get_diagnostics("))
        assertTrue(runnerSrc.contains("if agent_id == \"agy\":"))
        assertTrue(runnerSrc.contains("Not reported"))

        // 4. Kotlin app: no system wrapper for agy, 500ms debounced SQLite flush, inline permission card, diagnostics
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("systemPrompt = \"\""))
        assertTrue(appSrc.contains("SessionExecutionManager"))
        assertTrue(appSrc.contains("scheduleDebouncedMessagePersist"))
        assertTrue(appSrc.contains(">= 500L"))
        assertTrue(appSrc.contains("fun requestAgentDiagnostics("))

        val approvalSrc = resolveSource("com/codegram/android/ui/chat/ApprovalDialog.kt").readText()
        assertTrue(approvalSrc.contains("fun InlinePermissionCard("))
        assertTrue(approvalSrc.contains("val serverOpts = request.options"))
        assertTrue(approvalSrc.contains("\"Allow once\""))
        assertTrue(approvalSrc.contains("\"Always allow\""))
        assertTrue(approvalSrc.contains("\"Deny\""))

        val settingsSrc = resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText()
        assertTrue(settingsSrc.contains("Copy agent diagnostics"))
    }

    @Test
    fun part1_strictAskModeLiveThinkingPlanAndRichToolStepPersistence() {
        // 1. ACP client enforces mode="default", logs permission events & agy settings, handles
        //    real agent_thought_chunk, plan, rawOutput dict/string, and diff content
        val acpSrc = (File("src/main/assets/runtime/agy_acp_client.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agy_acp_client.py")).readText()
        assertTrue(acpSrc.contains("def _read_agy_settings_permissions("))
        assertTrue(acpSrc.contains("\"permission_events\": list(self._permission_log)"))
        assertTrue(acpSrc.contains("\"active_acp_mode\": self._active_acp_mode"))
        assertTrue(acpSrc.contains("agent_thought_chunk"))
        assertTrue(acpSrc.contains("if kind == \"plan\":"))
        assertTrue(acpSrc.contains("def _extract_tool_output_text("))
        assertTrue(acpSrc.contains("def _extract_diff_text("))
        assertTrue(acpSrc.contains("target_mode = \"auto\" if (is_full and \"auto\" in valid_vals) else \"default\""))

        // 2. Database encodes and decodes extended ToolStep fields (detail/kind/command/cwd/output/diff_text)
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("put(\"detail\", s.detail)"))
        assertTrue(dbSrc.contains("put(\"kind\", s.kind)"))
        assertTrue(dbSrc.contains("put(\"command\", s.command)"))
        assertTrue(dbSrc.contains("put(\"cwd\", s.cwd)"))
        assertTrue(dbSrc.contains("put(\"output\", s.output)"))
        assertTrue(dbSrc.contains("put(\"diff_text\", s.diffText)"))

        // 3. StdioAgentBridge parses PlanUpdate and extended ToolStep fields
        val bridgeSrc = resolveSource("com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("data class PlanUpdate("))
        assertTrue(bridgeSrc.contains("\"plan\" ->"))
        assertTrue(bridgeSrc.contains("diffText = obj.optString(\"diff_text\", \"\")"))

        // 4. ChatScreen shows sleek Permissions Shield SVG left of Mic + single unified Reasoning/Activity card
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("ic_permission_shield"))
        assertTrue(chatSrc.contains("ic_permission_shield_turbo"))
        assertTrue(chatSrc.contains("UnifiedReasoningActivityCard"))
        val modelsSrc = resolveSource("com/codegram/android/data/Models.kt").readText()
        assertTrue(modelsSrc.contains("Thought for \$durText"))
        assertTrue(modelsSrc.contains("Thinking..."))
    }

    @Test
    fun phase3_taskChecklistTurnActivityUnifiedDiffScrollCompactAndSafeStop() {
        // Task Checklist parser
        val planMd = """
            Plan:
            - [x] Read codebase
            - [x] Update Models
            - [ ] Wire ChatScreen
            - [ ] Verify CI
        """.trimIndent()
        val checklist = TaskChecklistParser.parseFromMarkdown(planMd)
        assertEquals(4, checklist.size)
        assertEquals(2, checklist.count { it.done })
        assertTrue(checklist[2].active)
        assertEquals("Wire ChatScreen", checklist[2].label)

        // Turn Activity formatter
        val steps = listOf(
            ToolStep("1", "View file: Main.kt", StepStatus.DONE, durationMs = 2000L),
            ToolStep("2", "Run command: pytest", StepStatus.ERROR, durationMs = 4000L, exitCode = 1),
            ToolStep("3", "Edit file: App.kt", StepStatus.DONE, durationMs = 1500L)
        )
        assertEquals("Worked for 7s", TurnActivityFormatter.summaryTitle(steps))
        assertTrue(TurnActivityFormatter.hasFailure(steps))
        assertTrue(TurnActivityFormatter.summarySubtitle(steps).contains("and 1 more..."))
        assertEquals("Stopped", TurnActivityFormatter.summaryTitle(steps, stopped = true))

        // Unified Diff Parser (+X/-Y counts & hunks)
        val diffs = listOf(
            FileDiff(
                file = "app/Main.kt",
                added = 0,
                removed = 0,
                hunk = "@@ -10,3 +10,4 @@\n context\n-old line\n+new line 1\n+new line 2"
            )
        )
        val summary = UnifiedDiffParser.parseFromFileDiffs(diffs)
        assertEquals(1, summary.files.size)
        assertEquals(2, summary.totalAdded)
        assertEquals(1, summary.totalRemoved)
        assertEquals(UnifiedLineKind.HUNK, summary.files[0].lines[0].kind)
        assertEquals(10, summary.files[0].lines[1].oldLineNum)
        assertEquals(10, summary.files[0].lines[1].newLineNum)
        assertEquals(11, summary.files[0].lines[2].oldLineNum)
        assertEquals(11, summary.files[0].lines[3].newLineNum)

        // Smart Auto-Scroll lock & >= 80% Compact threshold
        assertTrue(SmartScrollLogic.shouldAutoScroll(lastVisibleIndex = 9, totalItems = 10))
        assertFalse(SmartScrollLogic.shouldAutoScroll(lastVisibleIndex = 4, totalItems = 10))
        assertFalse(ContextEstimator.shouldShowCompactWarning(79))
        assertTrue(ContextEstimator.shouldShowCompactWarning(80))
        assertTrue(ContextEstimator.shouldShowCompactWarning(95))

        // Safe SIGINT stop & Phase 3 UI wiring checks
        val runnerFile = File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")
        assertTrue(runnerFile.readText().contains("signal.SIGINT"))

        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("User cancelled agent execution."))
        assertTrue(appSrc.contains("fun reconnectAgentStream("))
        assertTrue(appSrc.contains("fun deleteMessage("))

        val phase3Src = resolveSource("com/codegram/android/ui/chat/Phase3SheetsAndViewers.kt").readText()
        listOf(
            "Review Changes",
            "Files (",
            "Subagents",
            "Reconnect Stream",
            "Rename Conversation",
            "Delete Conversation?",
            "No Files Yet",
            "View File"
        ).forEach { expected ->
            assertTrue("Phase3SheetsAndViewers must contain '$expected'", phase3Src.contains(expected))
        }
    }

    @Test
    fun phase4_settingsPermissionsUsagePluginsAppearanceSecurityAndSmartErrors() {
        // Permissions presets wired to agent_stdio_runner.py ("ask" / "auto")
        assertEquals("ask", ApprovalPolicy.ASK.value)
        assertEquals("Ask", ApprovalPolicy.ASK.label)
        assertEquals("auto_edit", ApprovalPolicy.AUTO_EDIT.value)
        assertEquals("Auto Edit", ApprovalPolicy.AUTO_EDIT.label)
        assertEquals("full_access", ApprovalPolicy.AUTO.value)
        assertEquals("Full Access", ApprovalPolicy.AUTO.label)

        // Real Usage Calculator (zero hardcoded 60% quotas)
        val usage = UsageCalculator.compute(
            messages = listOf(ChatMessage("1", "c1", "user", "x".repeat(400))),
            runtimeSizeBytes = 256L * 1024L * 1024L,
            todayTurns = 7,
            todayChars = 8000L,
            totalConversations = 3
        )
        assertEquals(7, usage.todayTurns)
        assertEquals(2000, usage.todayEstimatedTokens)
        assertEquals(3, usage.totalConversations)
        assertEquals(25, usage.runtimeDiskPercent)

        // Manage Plugins real catalog (ZERO Firebase, ZERO Google Drive fake cards, ZERO GitHub MCP)
        val tools = RealPluginsCatalog.baseTools()
        assertTrue(tools.any { it.id == "gh" && it.isGitHubCli })
        assertTrue(tools.any { it.id == "node" })
        assertTrue(tools.any { it.id == "python3" })
        assertTrue(tools.any { it.id == "git" })
        assertTrue(tools.any { it.id == "rg" })
        assertFalse(tools.any { it.name.contains("Firebase", ignoreCase = true) })
        assertFalse(tools.any { it.name.contains("Google Drive", ignoreCase = true) })
        assertFalse(tools.any { it.name.contains("GitHub MCP", ignoreCase = true) })

        // Appearance ThemeMode & LogoStyle
        assertEquals(listOf("System", "Light", "Dark"), ThemeMode.entries.map { it.label })
        assertEquals(listOf("Full color", "Zenith", "Graphite"), LogoStyle.entries.map { it.label })

        // Clean Logout & Biometric Guard persistence contracts
        val settingsStoreSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsStoreSrc.contains("fun clearAllAuthTokensOnly("))
        assertTrue(settingsStoreSrc.contains("biometricLockEnabled"))
        assertTrue(settingsStoreSrc.contains("TokenCipher.encrypt"))

        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vmSrc.contains("fun cleanLogoutAndSwitchAccount("))
        assertTrue(vmSrc.contains("fun refreshUsageMetrics("))
        assertTrue(vmSrc.contains("fun refreshPluginTools("))

        // Smart Error State Mapper
        assertEquals(SmartErrorKind.OFFLINE, SmartErrorMapper.map("UnknownHostException: api.github.com").kind)
        assertEquals(SmartErrorKind.GITHUB_AUTH_REQUIRED, SmartErrorMapper.map("GitHub 401 unauthorized").kind)
        assertEquals(SmartErrorKind.AGENT_AUTH_EXPIRED, SmartErrorMapper.map("401 invalid_grant token expired").kind)
        assertEquals(SmartErrorKind.CLI_FAILURE, SmartErrorMapper.map("exit code 127: command not found").kind)

        // SQLite WAL pagination queries
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("fun listConversationsPage("))
        assertTrue(dbSrc.contains("fun listMessagesPage("))
        assertTrue(dbSrc.contains("fun countTodayUserTurns("))
    }

    @Test
    fun notificationDeepLink_routesActiveCompletedBackAndCancelCleanly() {
        // (a) Active downloads route straight to live progress screen
        assertEquals(
            AppScreen.ONBOARDING_BASE_SETUP,
            NotificationDeepLinkRouter.resolveScreen(
                target = ForegroundRuntimeService.TARGET_BASE_SETUP,
                isBaseSetupRunning = true,
                isAgentInstallRunning = false,
                baseRuntimeReady = false,
                hasInstalledAgent = false,
                isAgentAuthenticated = false
            )
        )
        assertEquals(
            AppScreen.ONBOARDING_AGENT_PICKER,
            NotificationDeepLinkRouter.resolveScreen(
                target = ForegroundRuntimeService.TARGET_AGENT_SETUP,
                isBaseSetupRunning = false,
                isAgentInstallRunning = true,
                baseRuntimeReady = true,
                hasInstalledAgent = false,
                isAgentAuthenticated = false
            )
        )

        // (b) Completed downloads route to SignIn if unauthenticated, or MainChat if authenticated
        assertEquals(
            AppScreen.ONBOARDING_SIGN_IN,
            NotificationDeepLinkRouter.resolveScreen(
                target = ForegroundRuntimeService.TARGET_AGENT_SETUP,
                isBaseSetupRunning = false,
                isAgentInstallRunning = false,
                baseRuntimeReady = true,
                hasInstalledAgent = true,
                isAgentAuthenticated = false
            )
        )
        assertEquals(
            AppScreen.MAIN_CHAT,
            NotificationDeepLinkRouter.resolveScreen(
                target = ForegroundRuntimeService.TARGET_BASE_SETUP,
                isBaseSetupRunning = false,
                isAgentInstallRunning = false,
                baseRuntimeReady = true,
                hasInstalledAgent = true,
                isAgentAuthenticated = true
            )
        )

        // Stage prefix formatter for rich notification text
        assertEquals("Downloading", ForegroundRuntimeService.formatStagePrefix("Stage 2 of 4 — Downloading RootFS"))
        assertEquals("Extracting", ForegroundRuntimeService.formatStagePrefix("Extracting Node 22"))
        assertEquals("Installing", ForegroundRuntimeService.formatStagePrefix("Installing packages"))

        // (c) Back navigation from notification-opened download screen returns cleanly to Chat
        val mainSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("override fun onNewIntent("))
        assertTrue(mainSrc.contains("setIntent(intent)"))
        assertTrue(mainSrc.contains("BackHandler("))
        assertTrue(mainSrc.contains("returnToChatFromDownloadScreen()"))

        // (d) ACTION_CANCEL_DOWNLOAD cancels cleanly, cleans temp files/locks, resets state & shows toast
        val fgsSrc = resolveSource("com/codegram/android/pty/ForegroundRuntimeService.kt").readText()
        assertTrue(fgsSrc.contains("ACTION_CANCEL_DOWNLOAD"))
        assertTrue(fgsSrc.contains("PendingIntent.getService"))
        assertTrue(fgsSrc.contains("EXTRA_NAVIGATE_DOWNLOAD_SCREEN"))
        assertTrue(fgsSrc.contains("EXTRA_DOWNLOAD_TARGET"))
        assertTrue(fgsSrc.contains("setSilent(true)"))
        assertTrue(fgsSrc.contains("setOnlyAlertOnce(true)"))
        assertTrue(fgsSrc.contains("NotificationManager.IMPORTANCE_LOW"))
        assertFalse(fgsSrc.contains("setFullScreenIntent("))
        assertFalse(fgsSrc.contains("startActivity("))

        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("Download cancelled"))
        assertTrue(appSrc.contains("rootfs_download.tar.gz"))
    }

    @Test
    fun updateSystem_semverReleaseParserManifestAndGitignoreSecurity() {
        // Semver comparisons
        assertTrue(ReleaseUpdateParser.isNewerVersion("v2.1.0", "2.0.0"))
        assertTrue(ReleaseUpdateParser.isNewerVersion("v2.0.1", "2.0.0"))
        assertTrue(ReleaseUpdateParser.isNewerVersion("1.1.0", "1.0.0"))
        assertFalse(ReleaseUpdateParser.isNewerVersion("v2.0.0", "2.0.0"))
        assertFalse(ReleaseUpdateParser.isNewerVersion("v1.9.9", "2.0.0"))

        // GitHub Releases JSON parser
        val sampleSha = "a".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v2.1.0",
              "body": "Major update\nSHA-256: $sampleSha",
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 100},
                {"name": "app-release.apk", "browser_download_url": "https://github.com/firstcompile-ai/CodeGram/releases/download/v2.1.0/app-release.apk", "size": 14800000}
              ]
            }
        """.trimIndent()
        val parsed = ReleaseUpdateParser.parseLatestReleaseJson(releaseJson)
        assertNotNull(parsed)
        assertEquals("v2.1.0", parsed!!.versionTag)
        assertEquals("app-release.apk", parsed.apkFileName)
        assertEquals(14800000L, parsed.apkSizeBytes)
        assertEquals(sampleSha, parsed.expectedSha256)

        // Forced update blocking & state machine checks
        val forcedSrc = resolveSource("com/codegram/android/ui/update/ForcedUpdateScreen.kt").readText()
        assertTrue("ForcedUpdateScreen must block back exit", forcedSrc.contains("BackHandler(enabled = true)"))
        assertTrue(forcedSrc.contains("UpdateState.UpdateAvailable"))
        assertTrue(forcedSrc.contains("UpdateState.Downloading"))
        assertTrue(forcedSrc.contains("UpdateState.Verifying"))
        assertTrue(forcedSrc.contains("UpdateState.PermissionNeeded"))
        assertTrue(forcedSrc.contains("UpdateState.ReadyToInstall"))
        assertTrue(forcedSrc.contains("UpdateState.Error"))

        // Manifest REQUEST_INSTALL_PACKAGES
        val manifest = (File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")).readText()
        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"))

        // .gitignore must block all keystore & properties secrets
        val gitignore = (File("../.gitignore").takeIf { it.exists() } ?: File(".gitignore")).readText()
        assertTrue(gitignore.contains("*.jks"))
        assertTrue(gitignore.contains("*.keystore"))
        assertTrue(gitignore.contains("keystore.properties"))
    }

    @Test
    fun stage3Apt_forceIpv4NoPipPreHealProgressAndActivityAwareWatchdog() {
        // Force IPv4 + unbuffered Status-Fd + timeouts + unsafe-io
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::ForceIPv4=true"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::http::Timeout=20"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::https::Timeout=20"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::Retries=3"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::Languages=none"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Dpkg::Use-Pty=0"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Dpkg::Progress-Fancy=0"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o APT::Status-Fd=1"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("--force-unsafe-io"))

        // python3-pip excluded & split into 2 lean idempotent batches
        assertFalse(BaseLinuxInstaller.ESSENTIAL_PACKAGES.contains("python3-pip"))
        assertTrue(BaseLinuxInstaller.BATCH_1_PACKAGES.contains("ca-certificates"))
        assertTrue(BaseLinuxInstaller.BATCH_1_PACKAGES.contains("git"))
        assertTrue(BaseLinuxInstaller.BATCH_1_PACKAGES.contains("curl"))
        assertTrue(BaseLinuxInstaller.BATCH_2_PACKAGES.contains("python3"))
        assertTrue(BaseLinuxInstaller.BATCH_2_PACKAGES.contains("ripgrep"))
        assertTrue(BaseLinuxInstaller.BATCH_2_PACKAGES.contains("jq"))
        assertTrue(BaseLinuxInstaller.BATCH_2_PACKAGES.contains("openssh-client"))

        // Pre-heal stale locks + dpkg --configure -a + 2 apt-get install batches (ZERO stdbuf!)
        val cmd = BaseLinuxInstaller.buildStage3AptCommand()
        assertTrue("Stage 3 must export env cleanly at start", cmd.startsWith("export DEBIAN_FRONTEND=noninteractive "))
        assertTrue(cmd.contains("rm -f /var/lib/dpkg/lock*"))
        assertTrue(cmd.contains("dpkg --configure -a --force-confdef --force-confold --force-unsafe-io"))
        assertTrue(cmd.contains("&& apt-get "))
        assertFalse("stdbuf must NEVER be used inside Android PRoot", cmd.contains("stdbuf"))
        assertTrue(cmd.contains(BaseLinuxInstaller.BATCH_1_PACKAGES))
        assertTrue(cmd.contains(BaseLinuxInstaller.BATCH_2_PACKAGES))
        assertFalse(cmd.contains("python3-pip"))

        // Regression guard: zero stdbuf anywhere in main source files
        val mainDir = File("src/main").takeIf { it.exists() } ?: File("app/src/main")
        mainDir.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "sh", "py") }.forEach { f ->
            assertFalse("${f.name} must never reference stdbuf", f.readText().contains("stdbuf"))
        }

        // Stage 4 verifies all 8 core developer binaries
        val installerSrc = resolveSource("com/codegram/android/runtime/BaseLinuxInstaller.kt").readText()
        listOf("node -v", "npm -v", "git --version", "python3 --version", "rg --version", "jq --version", "curl --version", "ssh -V").forEach { check ->
            assertTrue("Stage 4 must verify $check", installerSrc.contains(check))
        }

        // Permanent signing unification across debug & release in build.gradle.kts & CI workflows
        val gradleFile = File("build.gradle.kts").takeIf { it.exists() } ?: File("app/build.gradle.kts")
        val gradleSrc = gradleFile.readText()
        assertTrue("debug must reuse release signingConfig", gradleSrc.contains("signingConfigs.findByName(\"release\")"))
        assertTrue("PRoot link2symlink & PROOT_NO_SECCOMP must be set", resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText().contains("--link2symlink"))
        val debugWf = (File("../.github/workflows/android-debug.yml").takeIf { it.exists() } ?: File(".github/workflows/android-debug.yml")).readText()
        val releaseWf = (File("../.github/workflows/release.yml").takeIf { it.exists() } ?: File(".github/workflows/release.yml")).readText()
        assertTrue(debugWf.contains("CODEGRAM_KEYSTORE_BASE64") && debugWf.contains("apksigner"))
        assertTrue(releaseWf.contains("EXPECTED_SHA") && releaseWf.contains("apksigner"))

        // 300s (5-minute) activity-aware watchdog
        assertEquals(300_000L, BaseLinuxInstaller.STAGE3_APT_TIMEOUT_MS)

        // Stage 3 real line parser (Unpacking / Setting up / pmstatus -> >0%)
        val unpack = BaseLinuxInstaller.parseStage3AptProgress("Unpacking git (1:2.43.0-1ubuntu7.1) ...", 5)
        assertNotNull(unpack)
        assertTrue(unpack!!.second > 0)
        assertTrue(unpack.first.contains("Unpacking git"))

        val setup = BaseLinuxInstaller.parseStage3AptProgress("Setting up python3 (3.12.3-0ubuntu2) ...", 10)
        assertNotNull(setup)
        assertTrue(setup!!.second > unpack.second)

        val pm = BaseLinuxInstaller.parseStage3AptProgress("pmstatus:dpkg-exec:50.0000:Configuring git", 1)
        assertNotNull(pm)
        assertEquals(50, pm!!.second)

        // PRootLauncher resolv.conf forceWrite + activity-aware watchdog + PROOT_NO_SECCOMP=1
        val prootSrc = resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText()
        assertTrue(prootSrc.contains("fun ensureResolvConf(forceWrite: Boolean = false)"))
        assertTrue(prootSrc.contains("nameserver 1.1.1.1\\nnameserver 8.8.8.8\\n"))
        assertTrue(prootSrc.contains("activityAware: Boolean = false"))
        assertTrue(prootSrc.contains("quickRootfsActivityStamp()"))
        assertTrue(prootSrc.contains("PROOT_NO_SECCOMP"))
        assertTrue(prootSrc.contains("Configuring packages..."))

        // SoftRepairManager is strictly 100% zero-download (never runs apt-get or pulls python3-pip)
        val repairSrc = resolveSource("com/codegram/android/runtime/SoftRepairManager.kt").readText()
        assertTrue(repairSrc.contains("ensureResolvConf(forceWrite = true)"))
        assertTrue(repairSrc.contains("syncOfflineRuntimeScripts()"))
        assertFalse(repairSrc.contains("buildStage3AptCommand"))
        assertFalse(repairSrc.contains("python3-pip"))
    }

    @Test
    fun baseLinuxInstaller_usesHighSpeedAptFlagsNoDocAndParallelBuffers() {
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::Languages=none"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::GzipIndexes=true"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("-o Acquire::Queue-Mode=access"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("--force-unsafe-io"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("APT::Install-Recommends=false"))
        assertTrue(BaseLinuxInstaller.FAST_APT_FLAGS.contains("APT::Install-Suggests=false"))
        assertTrue(BaseLinuxInstaller.DPKG_NODOC_CONFIG.contains("path-exclude /usr/share/doc/*"))
        assertTrue(BaseLinuxInstaller.DPKG_NODOC_CONFIG.contains("path-exclude /usr/share/man/*"))
        assertTrue(BaseLinuxInstaller.DPKG_NODOC_CONFIG.contains("path-exclude /usr/share/locale/*"))
        assertTrue(BaseLinuxInstaller.IO_BUFFER_BYTES >= 256 * 1024)

        val installerSrc = resolveSource("com/codegram/android/runtime/BaseLinuxInstaller.kt").readText()
        assertTrue("Installer must run parallel OkHttp downloads via coroutineScope/async", installerSrc.contains("coroutineScope") && installerSrc.contains("async("))
    }

    @Test
    fun ptyAuthManager_lockedOAuthAndApiKeyRegressionGuards() {
        // Redirect URL query parameter extraction & whitespace/newline trimming
        assertEquals(
            "4/0AX4XfWh_test123",
            PtyAuthManager.normalizeSubmittedCode("http://localhost:8085/callback?code=4/0AX4XfWh_test123&scope=openid\n")
        )
        assertEquals(
            "raw_auth_code_99",
            PtyAuthManager.normalizeSubmittedCode("  raw_auth_code_99\r\n")
        )

        // CRLF payload flushed to live PTY stdin
        assertEquals("abc123\r\n", PtyAuthManager.buildPtyStdinPayload("abc123"))

        // Antigravity CLI uses Google OAuth only (never API-key env vars)
        assertNull(PtyAuthManager.inferProviderEnvVar(AgentId.AGY, "sk-ant-123"))

        // API key detection avoids false positives on agy OAuth codes
        assertFalse(PtyAuthManager.looksLikeApiKey(AgentId.AGY, "sk-ant-123456789012345678901234567890"))

        // Completion & real error line parsers
        assertTrue(PtyAuthManager.isCompletionLine("Successfully authenticated as user@example.com"))
        assertTrue(PtyAuthManager.isCompletionLine("Credentials saved to /root/.agy"))
        assertFalse(PtyAuthManager.isCompletionLine("Waiting for authorization code..."))
        assertTrue(PtyAuthManager.isAuthErrorLine("Error: invalid_grant: Code was already redeemed."))
        assertTrue(PtyAuthManager.isAuthErrorLine("Authentication failed: token expired"))
        assertFalse(PtyAuthManager.isAuthErrorLine("Completed with 0 errors"))

        // 45s live verify wait (never the broken 1.8s timeout)
        assertEquals(45_000L, PtyAuthManager.VERIFY_TIMEOUT_MS)

        // Application-scoped ownership: live PTY lives on CodeGramApp, NOT killed in ViewModel.onCleared()
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("val ptyAuthManager: PtyAuthManager"))
        assertTrue(appSrc.contains("fun restartAgentBridgeWithFreshEnv()"))

        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertFalse("ViewModel must not own authPtySession", vmSrc.contains("private var authPtySession"))
        assertTrue(vmSrc.contains("app.ptyAuthManager.startOAuthSession"))
        assertTrue(vmSrc.contains("app.ptyAuthManager.submitCodeAndWait"))
        assertTrue(vmSrc.contains("app.restartAgentBridgeWithFreshEnv()"))

        // "Show auth log" toggle removed per user request for a cleaner sign-in screen
        val signInSrc = resolveSource("com/codegram/android/ui/onboarding/AgentSignInScreen.kt").readText()
        assertFalse(signInSrc.contains("Show auth log"))
        assertFalse(signInSrc.contains("Hide auth log"))

        // Permanent regression lock documentation present
        val lockDoc = File("../LOCKED_WORKING_FEATURES.md").takeIf { it.exists() } ?: File("LOCKED_WORKING_FEATURES.md")
        assertTrue("LOCKED_WORKING_FEATURES.md must exist", lockDoc.exists())
        val lockText = lockDoc.readText()
        assertTrue(lockText.contains("PtyAuthManager"))
        assertTrue(lockText.contains("stdbuf"))
    }

    private class FakePtySessionHandle(
        private val stdinStream: ByteArrayOutputStream = ByteArrayOutputStream(),
        var flushSucceeds: Boolean = true,
        @Volatile var alive: Boolean = true,
        @Volatile var starting: Boolean = false
    ) : PtySessionHandle {
        private val _events = MutableSharedFlow<PtyEvent>(extraBufferCapacity = 64)
        override val events: SharedFlow<PtyEvent> = _events.asSharedFlow()
        override val isRunning: Boolean get() = alive
        override val isStarting: Boolean get() = starting
        var lastWritten: String = ""
            private set

        override fun start(cols: Int, rows: Int) {
            _events.tryEmit(PtyEvent.Ready(1234))
        }

        override fun sendInputAndFlush(data: String): Boolean {
            if (!alive || !flushSucceeds) return false
            lastWritten = data
            stdinStream.write(data.toByteArray(Charsets.UTF_8))
            stdinStream.flush()
            return true
        }

        override fun sendInput(data: String) {
            sendInputAndFlush(data)
        }

        override fun resize(cols: Int, rows: Int) {}
        override fun sendSignal(sig: Int) {}
        override fun close() {
            alive = false
        }

        fun emitOutput(text: String) {
            _events.tryEmit(PtyEvent.Output(text))
        }

        fun emitExit(code: Int) {
            alive = false
            _events.tryEmit(PtyEvent.Exited(code))
        }

        fun capturedBytesUtf8(): String = stdinStream.toString(Charsets.UTF_8.name())
    }

    @Test
    fun ptyAuthManager_behavior_crlfFlushDeadPtyRealErrorAndVaultVerification() = runBlocking {
        val tempVault = Files.createTempDirectory("codegram_vault_test").toFile()
        try {
            // 1) Dead PTY before Verify must NEVER return fake "Invalid or expired code"
            val deadFake = FakePtySessionHandle(alive = true)
            val deadMgr = PtyAuthManager(
                vaultRootProvider = { tempVault },
                ensureResolvConfFn = {},
                sessionFactory = { _, _, _ -> deadFake },
                probeAuthFn = { false }
            )
            deadMgr.startOAuthSession(AgentId.AGY, "/root/workspace", onUrlDetected = {})
            delay(40L)
            deadFake.emitExit(1)
            delay(40L)
            val deadOutcome = deadMgr.submitCodeAndWait(AgentId.AGY, "4/0TESTCODE", timeoutMs = 1_000L, pollIntervalMs = 20L)
            assertTrue("Dead PTY must fail", deadOutcome is AuthVerifyOutcome.Failed)
            val deadMsg = (deadOutcome as AuthVerifyOutcome.Failed).message
            assertTrue("Expected closed session message, got: $deadMsg", deadMsg.contains("Auth session closed"))
            assertFalse("Dead PTY must never claim invalid/expired code", deadMsg.contains("Invalid or expired code"))

            // 2) Broken pipe during synchronous flush must fail immediately with closed-session message
            val brokenFake = FakePtySessionHandle(alive = true, flushSucceeds = false)
            val brokenMgr = PtyAuthManager(
                vaultRootProvider = { tempVault },
                ensureResolvConfFn = {},
                sessionFactory = { _, _, _ -> brokenFake },
                probeAuthFn = { false }
            )
            brokenMgr.startOAuthSession(AgentId.AGY, "/root/workspace", onUrlDetected = {})
            delay(40L)
            val brokenStart = System.currentTimeMillis()
            val brokenOutcome = brokenMgr.submitCodeAndWait(AgentId.AGY, "4/0TESTCODE", timeoutMs = 10_000L, pollIntervalMs = 20L)
            val elapsedMs = System.currentTimeMillis() - brokenStart
            assertTrue(brokenOutcome is AuthVerifyOutcome.Failed)
            assertTrue("Broken pipe must fail fast (was ${elapsedMs}ms)", elapsedMs < 2_000L)
            assertTrue((brokenOutcome as AuthVerifyOutcome.Failed).message.contains("Auth session closed"))

            // 3) Full redirect URL extracts ?code=... and flushes CRLF, propagates REAL CLI error twice
            val errFake = FakePtySessionHandle(alive = true)
            var seenUrl = ""
            val errMgr = PtyAuthManager(
                vaultRootProvider = { tempVault },
                ensureResolvConfFn = {},
                sessionFactory = { _, _, _ -> errFake },
                probeAuthFn = { false }
            )
            errMgr.startOAuthSession(
                agentId = AgentId.AGY,
                cwd = "/root/workspace",
                onUrlDetected = { seenUrl = it }
            )
            delay(40L)
            errFake.emitOutput("Open: https://accounts.google.com/o/oauth2/auth?client_id=abc\n")
            delay(40L)
            assertTrue("Should capture real OAuth URL", seenUrl.startsWith("https://accounts.google.com/"))

            val verifyJob1 = launch {
                delay(50L)
                errFake.emitOutput("Error: invalid_grant: Code was already redeemed.\n")
            }
            val errOutcome1 = errMgr.submitCodeAndWait(
                AgentId.AGY,
                "http://localhost:8085/cb?code=4/0REALCODE123&scope=email\n",
                timeoutMs = 2_000L,
                pollIntervalMs = 20L
            )
            verifyJob1.join()
            assertEquals("4/0REALCODE123\r\n", errFake.capturedBytesUtf8())
            assertTrue(errOutcome1 is AuthVerifyOutcome.Failed)
            val err1 = errOutcome1 as AuthVerifyOutcome.Failed
            assertTrue("Must propagate real CLI error", err1.message.contains("invalid_grant"))
            assertTrue("Must preserve real auth log", err1.authLog.contains("Code was already redeemed"))

            // Identical repeated error line must still be caught after clear
            val verifyJob2 = launch {
                delay(50L)
                errFake.emitOutput("Error: invalid_grant: Code was already redeemed.\n")
            }
            val errOutcome2 = errMgr.submitCodeAndWait(
                AgentId.AGY,
                "4/0REALCODE456",
                timeoutMs = 2_000L,
                pollIntervalMs = 20L
            )
            verifyJob2.join()
            assertTrue(errOutcome2 is AuthVerifyOutcome.Failed)
            assertTrue((errOutcome2 as AuthVerifyOutcome.Failed).message.contains("invalid_grant"))

            // 4) Real Auth Vault credential file verifies; tiny .lock/.tmp/.log/.pid do NOT falsely verify
            val agyDir = File(tempVault, "agy").apply { mkdirs() }
            val okFake = FakePtySessionHandle(alive = true)
            val okMgr = PtyAuthManager(
                vaultRootProvider = { tempVault },
                ensureResolvConfFn = {},
                sessionFactory = { _, _, _ -> okFake },
                probeAuthFn = { false }
            )
            okMgr.startOAuthSession(AgentId.AGY, "/root/workspace", onUrlDetected = {})
            delay(40L)
            val writeJob = launch {
                delay(40L)
                File(agyDir, "session.lock").writeText("1234567890123456789012345")
                File(agyDir, "debug.log").writeText("1234567890123456789012345")
                delay(80L)
                File(agyDir, "credentials.json").writeText("{\"refresh_token\":\"valid_test_token_value\"}")
            }
            val okOutcome = okMgr.submitCodeAndWait(
                AgentId.AGY,
                "4/0GOODCODE\r\n",
                timeoutMs = 2_000L,
                pollIntervalMs = 20L
            )
            writeJob.join()
            assertTrue("Valid vault credential must verify", okOutcome is AuthVerifyOutcome.Verified)
            assertEquals("4/0GOODCODE\r\n", okFake.capturedBytesUtf8())
        } finally {
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun authEnvInjectionAndBridgeRestart_encryptedKeysAndOAuthUrls() {
        // Google OAuth URL extraction works cleanly for Antigravity CLI
        val googleUrl = SecretMasker.extractAuthUrl("Visit https://accounts.google.com/o/oauth2/auth?client_id=abc to continue")
        assertNotNull(googleUrl)
        assertTrue(googleUrl!!.startsWith("https://accounts.google.com/o/oauth2/auth"))

        // SettingsStore encrypts API keys via TokenCipher (never plaintext) and stores env var name
        val settingsSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsSrc.contains("TokenCipher.encrypt(clean)"))
        assertTrue(settingsSrc.contains("TokenCipher.decrypt(enc)"))
        assertTrue(settingsSrc.contains("api_key_env_"))

        // StdioAgentBridge restarts atomically when extraEnv changes and guards stale finally blocks
        val bridgeSrc = resolveSource("com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("fun restart(extraEnv: Map<String, String>)"))
        assertTrue(bridgeSrc.contains("lastEnv != extraEnv"))
        assertTrue(bridgeSrc.contains("myGen == generation"))

        // DirectPtySession synchronously flushes input and checks process.isAlive
        val ptySrc = resolveSource("com/codegram/android/pty/DirectPtySession.kt").readText()
        assertTrue(ptySrc.contains("override fun sendInputAndFlush(data: String): Boolean"))
        assertTrue(ptySrc.contains("process?.isAlive == true"))

        // AgentSignInScreen scrolls safely via BoxWithConstraints and offers clickable browser fallback
        val signInSrc = resolveSource("com/codegram/android/ui/onboarding/AgentSignInScreen.kt").readText()
        assertTrue(signInSrc.contains("BoxWithConstraints"))
        assertTrue(signInSrc.contains("Open sign-in link in browser"))
        assertFalse(signInSrc.contains("Show auth log"))
        assertFalse(signInSrc.contains("Switch agent"))

        // Antigravity CLI login spec and Auth Vault remain intact
        val agySpec = AgentRegistry.specFor(AgentId.AGY)
        assertTrue(agySpec.loginCommand.contains("agy login"))
        val vaultSrc = resolveSource("com/codegram/android/runtime/AuthVaultManager.kt").readText()
        assertTrue(vaultSrc.contains("/root/.agy"))
        assertTrue(vaultSrc.contains("/root/.gemini"))
    }

    @Test
    fun modelDiscovery_parsesRealCliModelsFormatsShortLabelAndPassesModelFlag() {
        val jsonArr = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", "gemini-2.5-pro").put("label", "Gemini 2.5 Pro").put("description", "agy models"))
            .put(org.json.JSONObject().put("id", "google/gemini-2.5-flash").put("label", "google/gemini-2.5-flash").put("description", "agy models"))
        val fromJson = AgentModelDiscoveryParser.parseModelsFromJsonArray(jsonArr)
        assertEquals(2, fromJson.size)

        val options = AgentModelDiscoveryParser.buildModelOptions(fromJson)
        assertEquals(2, options.size)
        assertEquals("gemini-2.5-pro", options[0].id)
        assertEquals("Gemini 2.5 Pro", AgentModelDiscoveryParser.shortModelDisplayName("gemini-2.5-pro", options))
        assertEquals("Gemini 2.5 Flash", AgentModelDiscoveryParser.shortModelDisplayName("google/gemini-2.5-flash", options))
        assertEquals("Select model", AgentModelDiscoveryParser.shortModelDisplayName("default", options))

        // Cache serialization round-trip preserves id, label, and description
        val roundTrip = AgentModelDiscoveryParser.deserializeModels(
            AgentModelDiscoveryParser.serializeModels(options)
        )
        assertEquals(2, roundTrip.size)
        assertEquals("Gemini 2.5 Pro", roundTrip[0].label)

        // Strict CLI parser accepts real two-column `agy models` rows, rejects help/menu lines & spinners
        val cliOut = """
            ERROR: logging before google.Init: I1226 16:54:14 server_zerog.go:64] Initialized timezone
            ${'\r'}Fetching available models...${'\r'}gemini-helium-high        Gemini Helium (High)
            gemini-4-hydrogen-low     Gemini Hydrogen (Low)
            mic-serve                 Serve this machine's microphone to a CLI on another host
            remote-control            Connect this machine to web/mobile Remote Control (start, status, stop)
            gemini-helium-high        Duplicate
        """.trimIndent()
        val fromText = AgentModelDiscoveryParser.parseCliModelsText(cliOut)
        assertEquals(2, fromText.size)
        assertEquals("gemini-helium-high", fromText[0].id)
        assertEquals("gemini-4-hydrogen-low", fromText[1].id)
        assertFalse(fromText.any { it.id == "mic-serve" || it.id == "remote-control" })

        // Legacy cached help lines are dropped on deserializeModels
        val cleanedCache = AgentModelDiscoveryParser.deserializeModels(
            listOf(
                "mic-serve\tServe this machine's microphone to a CLI on another host\t",
                "remote-control\tConnect this machine to web/mobile Remote Control (start, status, stop)\t",
                "gemini-helium-high\tGemini Helium (High)\t"
            )
        )
        assertEquals(1, cleanedCache.size)
        assertEquals("gemini-helium-high", cleanedCache[0].id)

        // Runner supports discover_models using ONLY `agy models` (never `--help`)
        val runnerFile = File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")
        val runnerSrc = runnerFile.readText()
        assertTrue(runnerSrc.contains("def discover_models(agent_id: str)"))
        assertTrue(runnerSrc.contains("mtype == \"discover_models\""))
        assertTrue(runnerSrc.contains("def _parse_agy_models_stdout("))
        assertTrue(runnerSrc.contains("[binary, \"models\"]"))
        assertFalse(runnerSrc.contains("[\"config\", \"list\"], [\"--help\"]"))
        assertTrue(runnerSrc.contains("cli_supports_flag(binary, \"--model\")"))
        assertTrue(runnerSrc.contains("\"type\": \"usage\""))
        assertTrue(runnerSrc.contains("\"type\": \"models\""))

        // SelectModelBottomSheet exposes circular Refresh button, Retry error state & inline Effort selector
        val sheetSrc = resolveSource("com/codegram/android/ui/chat/ComposerSheets.kt").readText()
        assertTrue(sheetSrc.contains("contentDescription = \"Refresh models\"") || sheetSrc.contains("\"Refresh models\""))
        assertTrue(sheetSrc.contains("\"Retry\""))
        assertTrue(sheetSrc.contains("supportedEfforts"))
        assertEquals("xhigh", EffortLevel.EXTRA.id)
    }

    @Test
    fun modelDiscovery_deduplicatesEffortVariantsAndResolvesExactCliModelId() {
        val rawVariants = listOf(
            ModelOption("gemini-helium-high", "Gemini Helium (High)", ""),
            ModelOption("gemini-helium-xhigh", "Gemini Helium (XHigh)", ""),
            ModelOption("gemini-helium-medium", "Gemini Helium (Medium)", ""),
            ModelOption("gemini-helium-low", "Gemini Helium (Low)", ""),
            ModelOption("gemini-hydrogen-high", "Gemini Hydrogen (High)", ""),
            ModelOption("gemini-hydrogen-xhigh", "Gemini Hydrogen (XHigh)", ""),
            ModelOption("gemini-hydrogen-medium", "Gemini Hydrogen (Medium)", ""),
            ModelOption("gemini-hydrogen-low", "Gemini Hydrogen (Low)", "")
        )

        // 8 effort variants deduplicate into exactly 2 clean real base models (ZERO CLI Default)
        val options = AgentModelDiscoveryParser.buildModelOptions(rawVariants)
        assertEquals(2, options.size)
        assertEquals("Gemini Helium", options[0].label)
        assertEquals("Low · Medium · High · XHigh", options[0].description)
        assertEquals("Gemini Hydrogen", options[1].label)
        assertEquals("Low · Medium · High · XHigh", options[1].description)
        assertEquals(
            listOf(EffortLevel.LOW, EffortLevel.MEDIUM, EffortLevel.HIGH, EffortLevel.EXTRA),
            AgentModelDiscoveryParser.supportedEffortsForModel("Gemini Helium", rawVariants)
        )
        options.forEach { opt ->
            assertFalse("Effort label must not appear in title: ${opt.label}", opt.label.contains("(High)") || opt.label.contains("(XHigh)") || opt.label.contains("(Medium)") || opt.label.contains("(Low)"))
            assertFalse("CLI Default must not appear", opt.id == "default")
        }

        // Resolving (Gemini Helium, Extra) maps to exact XHigh CLI model ID
        assertEquals(
            "gemini-helium-xhigh",
            AgentModelDiscoveryParser.resolveExactCliModelId("Gemini Helium", EffortLevel.EXTRA, rawVariants)
        )
        assertEquals(
            "gemini-helium-high",
            AgentModelDiscoveryParser.resolveExactCliModelId("gemini-helium-low", EffortLevel.HIGH, rawVariants)
        )
        assertEquals(
            "gemini-hydrogen-medium",
            AgentModelDiscoveryParser.resolveExactCliModelId("Gemini Hydrogen", EffortLevel.MEDIUM, rawVariants)
        )

        // Composer pill never duplicates effort text
        assertEquals("Helium", AgentModelDiscoveryParser.shortModelDisplayName("gemini-helium-xhigh", options))
        assertEquals("Hydrogen", AgentModelDiscoveryParser.shortModelDisplayName("gemini-hydrogen-low", options))
        assertEquals("Gemini 2.5 Pro", AgentModelDiscoveryParser.shortModelDisplayName("gemini-2.5-pro", options))
    }

    @Test
    fun usagePerProvider_showsAntigravityCliAndHasZeroFakeQuotas() {
        val installed = listOf(
            InstalledAgent(AgentId.AGY, "1.2.3", isActive = true, authStatus = AuthStatus.SIGNED_IN, installedAt = 1L)
        )
        val rollups = mapOf(
            AgentId.AGY to AgentUsageRollup(
                todayTurns = 4,
                inputTokens = 1200L,
                outputTokens = 800L,
                totalTokens = 2000L,
                lastContextPercent = 12,
                quotaLabel = "80% left",
                isEstimated = false
            )
        )
        val sessions = mapOf(AgentId.AGY to 3)
        val labels = mapOf(AgentId.AGY to "Gemini 2.5 Pro")
        val perProvider = UsageCalculator.computePerProvider(
            installedAgents = installed,
            rollups = rollups,
            sessionsByAgent = sessions,
            activeModelLabels = labels,
            activeAgentId = AgentId.AGY,
            activeConversationMessages = emptyList()
        )
        assertEquals(1, perProvider.size)

        val agy = perProvider.first { it.agentId == AgentId.AGY }

        assertTrue(agy.isInstalled)
        assertEquals(4, agy.todayTurns)
        assertEquals(1200L, agy.inputTokens)
        assertEquals(800L, agy.outputTokens)
        assertEquals(12, agy.contextPercent)
        assertEquals("80% left", agy.quotaLabel)
        assertFalse(agy.isEstimated)

        // UsageScreen uses minimal agy-only Hero Ring + Daily 5-Hour Bar with zero fake/redundant clutter
        val phase4Src = resolveSource("com/codegram/android/ui/settings/Phase4SettingsScreens.kt").readText()
        val usageScreenSrc = phase4Src.substringAfter("fun UsageScreen(").substringBefore("fun ManagePluginsScreen(")
        assertTrue(usageScreenSrc.contains("Weekly Quota"))
        assertTrue(usageScreenSrc.contains("Daily 5-Hour Limit"))
        assertTrue(usageScreenSrc.contains("Linux Runtime Storage"))
        assertFalse(usageScreenSrc.contains("Not reported by CLI"))
        assertFalse(usageScreenSrc.contains("of 1.0 GB local budget"))
        assertFalse(usageScreenSrc.contains("All Turns Today"))
        assertFalse(usageScreenSrc.contains("Est. Tokens"))
        assertFalse(usageScreenSrc.contains("Total Chats"))
        assertFalse(
            usageScreenSrc.lines()
                .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }
                .any { it.contains("60%") }
        )

        // CodeGramDatabase persists per-agent usage rows
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("TABLE_AGENT_USAGE"))
        assertTrue(dbSrc.contains("fun recordAgentUsage("))
        assertTrue(dbSrc.contains("fun getProviderUsageRollup("))
    }

    @Test
    fun multiTurnChat_preservesAllPriorTurnsInStateAndSqliteAcrossMultipleMessages() {
        // 1) Regression guard against the exact SQLite ON DELETE CASCADE wipe bug:
        //    CONFLICT_REPLACE on TABLE_CONVERSATIONS triggers DELETE+INSERT which wipes messages!
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        val upsertConvBlock = dbSrc.substringAfter("fun upsertConversation(").substringBefore("fun touchConversation(")
        assertTrue("upsertConversation must UPDATE first", upsertConvBlock.contains("db.update(TABLE_CONVERSATIONS"))
        assertFalse("upsertConversation must NEVER use CONFLICT_REPLACE", upsertConvBlock.contains("CONFLICT_REPLACE"))
        assertTrue("upsertConversation must use CONFLICT_IGNORE only when insert needed", upsertConvBlock.contains("CONFLICT_IGNORE"))

        val upsertMsgBlock = dbSrc.substringAfter("fun upsertMessage(").substringBefore("fun listMessages(")
        assertTrue("upsertMessage must UPDATE first to keep rowid intact", upsertMsgBlock.contains("db.update(TABLE_MESSAGES"))
        assertFalse("upsertMessage must NEVER use CONFLICT_REPLACE", upsertMsgBlock.contains("CONFLICT_REPLACE"))

        assertTrue("listMessages must order deterministically by created_at ASC, rowid ASC", dbSrc.contains("ORDER BY created_at ASC, rowid ASC"))
        assertTrue("CodeGramDatabase must expose primary-key getConversation(id)", dbSrc.contains("fun getConversation(id: String)"))
        assertTrue("CodeGramDatabase must expose non-destructive touchConversation", dbSrc.contains("fun touchConversation("))

        // CodeGramApp must use getConversation + touchConversation + append-only _activeMessages updates
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        val sendBlock = appSrc.substringAfter("fun sendCodingPrompt(").substringBefore("fun requestModelDiscovery(")
        assertTrue("sendCodingPrompt must look up existing conversation by primary key", sendBlock.contains("database.getConversation(convId)"))
        assertTrue("sendCodingPrompt must touch existing conversation without overwriting title", sendBlock.contains("database.touchConversation("))
        assertTrue("sendCodingPrompt must append messages non-destructively", sendBlock.contains("_activeMessages.update"))
        assertFalse("sendCodingPrompt must not overwrite _activeMessages with a stale query", sendBlock.contains("_activeMessages.value = database.listMessages(convId)"))

        // 2) Full behavioral multi-turn simulation with a cascade-aware SQLite model
        val conversations = linkedMapOf<String, Pair<String, Long>>() // id -> (title, updatedAt)
        val messagesDb = mutableListOf<ChatMessage>()
        val rowOrder = linkedMapOf<String, Int>()
        var nextRowId = 1

        fun dbUpsertConvNonDestructive(id: String, title: String, updatedAt: Long) {
            if (conversations.containsKey(id)) {
                val existing = conversations.getValue(id)
                conversations[id] = existing.first to updatedAt
            } else {
                conversations[id] = title to updatedAt
            }
        }

        fun dbUpsertMessageNonDestructive(msg: ChatMessage) {
            val idx = messagesDb.indexOfFirst { it.id == msg.id }
            if (idx >= 0) {
                messagesDb[idx] = msg
            } else {
                messagesDb += msg
                rowOrder[msg.id] = nextRowId++
            }
        }

        fun dbListMessages(convId: String): List<ChatMessage> =
            messagesDb.filter { it.conversationId == convId }
                .sortedWith(compareBy<ChatMessage> { it.createdAt }.thenBy { rowOrder[it.id] ?: 0 })

        var activeConversationId: String? = null
        var uiMessages: List<ChatMessage> = emptyList()

        fun sendAndCompleteTurn(prompt: String, streamChunks: List<String>, ts: Long) {
            val convId = activeConversationId ?: java.util.UUID.randomUUID().toString()
            activeConversationId = convId
            val userMsg = ChatMessage(
                id = java.util.UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = prompt,
                createdAt = ts
            )
            val assistantMsg = ChatMessage(
                id = java.util.UUID.randomUUID().toString(),
                conversationId = convId,
                role = "assistant",
                content = "",
                createdAt = ts + 1
            )
            // Append-only UI update
            val ids = uiMessages.filter { it.conversationId == convId }.mapTo(mutableSetOf()) { it.id }
            val next = uiMessages.filter { it.conversationId == convId }.toMutableList()
            if (ids.add(userMsg.id)) next += userMsg
            if (ids.add(assistantMsg.id)) next += assistantMsg
            uiMessages = next

            dbUpsertConvNonDestructive(convId, prompt.take(42), ts)
            dbUpsertMessageNonDestructive(userMsg)
            dbUpsertMessageNonDestructive(assistantMsg)

            // Streaming chunks append into the assistant message's own UUID row
            var acc = ""
            for (chunk in streamChunks) {
                acc += chunk
                val updated = assistantMsg.copy(content = acc)
                uiMessages = uiMessages.map { if (it.id == assistantMsg.id) updated else it }
                dbUpsertMessageNonDestructive(updated)
            }
        }

        // Turn 1
        sendAndCompleteTurn(
            prompt = "hi",
            streamChunks = listOf("Hi! ", "How can I ", "help you today?"),
            ts = 1000L
        )
        val convIdTurn1 = activeConversationId
        assertNotNull(convIdTurn1)
        assertEquals(2, uiMessages.size)

        // Turn 2 in the SAME chat
        sendAndCompleteTurn(
            prompt = "what did I just say?",
            streamChunks = listOf("You said ", "hi."),
            ts = 2000L
        )
        val convIdTurn2 = activeConversationId

        // Identical conversation ID & only 1 conversation created
        assertEquals(convIdTurn1, convIdTurn2)
        assertEquals(1, conversations.size)
        assertEquals("hi", conversations.getValue(convIdTurn1!!).first)

        // All 4 messages have 4 distinct UUIDs and exact chronological order in UI state
        assertEquals(4, uiMessages.size)
        assertEquals(4, uiMessages.map { it.id }.toSet().size)
        assertEquals(listOf("user", "assistant", "user", "assistant"), uiMessages.map { it.role })
        assertEquals("hi", uiMessages[0].content)
        assertEquals("Hi! How can I help you today?", uiMessages[1].content)
        assertEquals("what did I just say?", uiMessages[2].content)
        assertEquals("You said hi.", uiMessages[3].content)

        // Fresh reload from SQLite preserves all 4 messages in exact order
        val reloaded = dbListMessages(convIdTurn1)
        assertEquals(4, reloaded.size)
        assertEquals(uiMessages.map { it.id }, reloaded.map { it.id })
        assertEquals(uiMessages.map { it.content }, reloaded.map { it.content })

        // LOCKED_WORKING_FEATURES.md documents Multi-Turn Chat History Persistence
        val lockDoc = File("../LOCKED_WORKING_FEATURES.md").takeIf { it.exists() } ?: File("LOCKED_WORKING_FEATURES.md")
        assertTrue(lockDoc.readText().contains("Multi-Turn Chat History Persistence"))
    }

    @Test
    fun unifiedWorkspace_fileExplorerEditorCrudAndRgParser() {
        val tempRoot = kotlin.io.path.createTempDirectory("cg_ws_test").toFile()
        try {
            // Create folder & file
            val srcDir = com.codegram.android.workspace.WorkspaceFileManager.createFolderHost(tempRoot, "src").getOrThrow()
            assertTrue(srcDir.isDirectory)
            val created = com.codegram.android.workspace.WorkspaceFileManager.createFileHost(srcDir, "Main.kt").getOrThrow()
            assertTrue(created.isFile)
            created.writeText("fun main() { println(\"hello\") }\n")

            // Unsafe name rejected
            assertFalse(com.codegram.android.workspace.WorkspaceFileManager.isSafeEntryName("../escape"))
            assertFalse(com.codegram.android.workspace.WorkspaceFileManager.isSafeEntryName("a/b.kt"))
            assertTrue(com.codegram.android.workspace.WorkspaceFileManager.isSafeEntryName("App.kt"))

            // List directory sorts dirs before files
            val entries = com.codegram.android.workspace.WorkspaceFileManager.listHostDirectory(tempRoot, "/root/workspace")
            assertEquals(1, entries.size)
            assertTrue(entries[0].isDirectory)
            assertEquals("/root/workspace/src", entries[0].guestPath)

            // Rename & delete
            val renamed = com.codegram.android.workspace.WorkspaceFileManager.renameHostEntry(created, "App.kt").getOrThrow()
            assertEquals("App.kt", renamed.name)
            assertTrue(renamed.exists())
            com.codegram.android.workspace.WorkspaceFileManager.deleteHostEntry(renamed).getOrThrow()
            assertFalse(renamed.exists())

            // HTML preview candidate ordering puts index.html first
            File(tempRoot, "about.html").writeText("<h1>About</h1>")
            File(tempRoot, "index.html").writeText("<h1>Home</h1>")
            val candidates = com.codegram.android.workspace.WorkspaceFileManager.findHtmlPreviewCandidates(tempRoot, "/root/workspace")
            assertEquals("/root/workspace/index.html", candidates.first())

            // ripgrep parser
            val rgOut = """
                ./src/Main.kt:12:fun buildApp() {
                src/Util.kt:45:val name = "codegram"
                malformed-line-without-colon
            """.trimIndent()
            val matches = com.codegram.android.workspace.WorkspaceFileManager.parseRgOutput(rgOut, "/root/workspace")
            assertEquals(2, matches.size)
            assertEquals("/root/workspace/src/Main.kt", matches[0].guestPath)
            assertEquals(12, matches[0].lineNumber)
            assertEquals("fun buildApp() {", matches[0].snippet)

            // Undo / Redo stack
            val stack = com.codegram.android.workspace.EditorUndoRedoStack(maxDepth = 10)
            stack.reset("v1")
            stack.record("v2")
            stack.record("v3")
            assertTrue(stack.canUndo)
            assertFalse(stack.canRedo)
            assertEquals("v2", stack.undo())
            assertEquals("v1", stack.undo())
            assertEquals("v2", stack.redo())
            stack.record("v4")
            assertFalse(stack.canRedo)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun unifiedWorkspace_gitPorcelainAndBranchParsing() {
        val statusOut = """
            ## main...origin/main [ahead 2, behind 1]
            M  app/src/Main.kt
             M README.md
            MM app/build.gradle.kts
            ?? notes.txt
            R  old.kt -> new.kt
        """.trimIndent()
        val (branch, ab, entries) = com.codegram.android.workspace.GitWorkspaceManager.parseStatusPorcelain(statusOut)
        assertEquals("main", branch)
        assertEquals(2, ab.first)
        assertEquals(1, ab.second)
        assertEquals(5, entries.size)
        assertTrue(entries[0].isStaged && !entries[0].isUnstaged)
        assertTrue(!entries[1].isStaged && entries[1].isUnstaged)
        assertTrue(entries[2].isStaged && entries[2].isUnstaged)
        assertTrue(entries[3].isUntracked)
        assertEquals("new.kt", entries[4].path)

        val branches = com.codegram.android.workspace.GitWorkspaceManager.parseBranchList("* main\n  feature/ui\nmain\n(HEAD detached)")
        assertEquals(listOf("main", "feature/ui"), branches)
        assertEquals("'it'\"'\"'s.kt'", com.codegram.android.workspace.GitWorkspaceManager.shellQuote("it's.kt"))
    }

    @Test
    fun arm64AndroidBuilder_sdkScriptGradlePropsApkDetectorAndPromptRules() {
        // 1. On-demand installer script invariants
        val scriptFile = File("src/main/assets/runtime/codegram-install-android-sdk")
            .takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/codegram-install-android-sdk")
        assertTrue("codegram-install-android-sdk asset must exist", scriptFile.exists())
        val script = scriptFile.readText()
        assertTrue(script.contains("openjdk-17-jdk-headless"))
        assertTrue(script.contains("unzip"))
        assertTrue(script.contains("wget"))
        assertTrue(script.contains("curl"))
        assertTrue(script.contains("aapt2"))
        assertTrue(script.contains("platforms;android-34") || script.contains("PLATFORM_VER=\"android-34\""))
        assertTrue(script.contains("build-tools;34.0.0") || script.contains("BUILD_TOOLS_VER=\"34.0.0\""))
        assertTrue(script.contains("android.aapt2FromMavenOverride="))
        assertTrue(script.contains("org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m"))
        assertTrue(script.contains("org.gradle.daemon=false"))
        assertFalse("Must never use stdbuf in SDK installer", script.contains("stdbuf"))

        // 2. Gradle properties idempotent merge
        val existingProps = "org.gradle.parallel=true\norg.gradle.daemon=true\norg.gradle.jvmargs=-Xmx4g\n"
        val updated = com.codegram.android.runtime.AndroidBuildHelper.configureGradleProperties(existingProps, "/usr/bin/aapt2")
        assertTrue(updated.contains("org.gradle.parallel=true"))
        assertTrue(updated.contains("org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m"))
        assertTrue(updated.contains("org.gradle.daemon=false"))
        assertTrue(updated.contains("android.aapt2FromMavenOverride=/usr/bin/aapt2"))
        assertEquals(1, Regex("org\\.gradle\\.daemon=").findAll(updated).count())

        // 3. Built APK detector prioritizes non-test newest APKs
        val projDir = kotlin.io.path.createTempDirectory("cg_apk_test").toFile()
        try {
            File(projDir, "settings.gradle.kts").writeText("rootProject.name=\"Demo\"")
            assertTrue(com.codegram.android.runtime.AndroidBuildHelper.isAndroidProject(projDir))
            val outDir = File(projDir, "app/build/outputs/apk/debug").apply { mkdirs() }
            val testApk = File(outDir, "app-debug-androidTest.apk").apply { writeBytes(ByteArray(128)) }
            val appApk = File(outDir, "app-debug.apk").apply { writeBytes(ByteArray(2048)) }
            testApk.setLastModified(2_000L)
            appApk.setLastModified(1_000L)
            val detected = com.codegram.android.runtime.AndroidBuildHelper.detectBuiltApks(projDir, "/root/workspace/Demo")
            assertEquals(1, detected.size)
            assertEquals("app-debug.apk", detected[0].fileName)
            assertEquals("/root/workspace/Demo/app/build/outputs/apk/debug/app-debug.apk", detected[0].guestPath)
        } finally {
            projDir.deleteRecursively()
        }

        // 4. Auto Error-Fix Loop & on-demand SDK rules present in CodingAgentSystemPromptEngine
        val prompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/workspace/Demo",
            activeBranch = "main",
            hasAllFilesAccess = true,
            sessionMode = com.codegram.android.data.SessionMode.TASK
        )
        assertTrue(prompt.contains("/usr/local/bin/codegram-install-android-sdk"))
        assertTrue(prompt.contains("android.aapt2FromMavenOverride"))
        assertTrue(prompt.contains("Self-Healing Error-Fix Loop"))
        assertTrue(prompt.contains("6 attempts"))
        val chatPrompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/workspace/Demo",
            hasAllFilesAccess = true,
            sessionMode = com.codegram.android.data.SessionMode.CHAT,
            customInstructions = "Always respond with terse bullets."
        )
        assertFalse(chatPrompt.contains("On-Device ARM64 Android App Builder"))
        assertFalse(chatPrompt.contains("Shared Android storage is mounted at /sdcard"))
        assertTrue(chatPrompt.contains("/storage/emulated/0/Download/CodeGram/apks/"))
        assertTrue(chatPrompt.contains("if LOCKED_WORKING_FEATURES.md exists"))
        assertTrue(chatPrompt.startsWith("[Top-Priority User Custom Instructions]"))
        assertTrue(chatPrompt.contains("Always respond with terse bullets."))
    }

    @Test
    fun codeGramWorkspaceService_safetyAndManifestInvariants() {
        val svcSrc = resolveSource("com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertFalse("Must never use setFullScreenIntent", svcSrc.contains("setFullScreenIntent"))
        assertFalse("Must never launch Activity from service", svcSrc.contains("startActivity("))
        assertTrue("Must use IMPORTANCE_MIN", svcSrc.contains("IMPORTANCE_MIN"))
        assertTrue("Must expose build alert channel", svcSrc.contains("ALERT_CHANNEL_ID"))
        assertTrue("Must expose postBuildAlertNotification", svcSrc.contains("fun postBuildAlertNotification("))
        assertTrue("Must be silent", svcSrc.contains("setSilent(true)"))
        assertTrue("Must alert once", svcSrc.contains("setOnlyAlertOnce(true)"))
        assertTrue("Must expose Stop action", svcSrc.contains("ACTION_STOP"))
        assertTrue("Must use specialUse foregroundServiceType", svcSrc.contains("FOREGROUND_SERVICE_TYPE_SPECIAL_USE"))

        val manifestFile = File("src/main/AndroidManifest.xml")
            .takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        val manifest = manifestFile.readText()
        assertTrue(manifest.contains(".pty.CodeGramWorkspaceService"))

        val filePathsFile = File("src/main/res/xml/file_paths.xml")
            .takeIf { it.exists() }
            ?: File("app/src/main/res/xml/file_paths.xml")
        assertTrue(filePathsFile.readText().contains("external-path"))

        // Multi-tab Terminal state invariants
        val t1 = com.codegram.android.data.TerminalTabState(id = "t1", title = "bash 1", cwd = "/root/workspace/app")
        val t2 = com.codegram.android.data.TerminalTabState(id = "t2", title = "bash 2", cwd = "/sdcard/proj", ctrlActive = true)
        assertEquals(2, listOf(t1, t2).map { it.id }.toSet().size)
        assertTrue(t2.ctrlActive)
        assertFalse(t1.ctrlActive)
    }

    @Test
    fun contextualWorkspace_hiddenByDefaultAndSmartVisibilityRules() {
        val coord = com.codegram.android.workspace.ContextualWorkspaceCoordinator

        // 1. Section tab bar hidden by default, shown only when setting enabled
        assertFalse(coord.shouldShowSectionTabBar(false))
        assertTrue(coord.shouldShowSectionTabBar(true))

        val settingsSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsSrc.contains("KEY_SHOW_SECTION_TABS"))
        assertTrue(settingsSrc.contains("prefs.getBoolean(KEY_SHOW_SECTION_TABS, false)"))

        val appearanceSrc = resolveSource("com/codegram/android/ui/settings/Phase4SettingsScreens.kt").readText()
        assertTrue(appearanceSrc.contains("Show section tabs"))

        // 2. Running job count counts real connected PTYs + active running shell commands
        val tabs = listOf(
            com.codegram.android.data.TerminalTabState(id = "t1", title = "bash 1", isConnected = true),
            com.codegram.android.data.TerminalTabState(id = "t2", title = "bash 2", isConnected = false)
        )
        val runningCmd = ToolStep(id = "cmd-1", label = "Running gradle", status = StepStatus.RUNNING, kind = "execute", command = "./gradlew build")
        assertEquals(2, coord.computeRunningJobCount(tabs, isGenerating = true, latestAssistantSteps = listOf(runningCmd)))
        assertEquals(1, coord.computeRunningJobCount(tabs, isGenerating = false, latestAssistantSteps = listOf(runningCmd)))
        assertEquals(0, coord.computeRunningJobCount(listOf(tabs[1]), isGenerating = false, latestAssistantSteps = emptyList()))

        // 3. Terminal MUST NEVER auto-open during agy coding turns or background PTY events
        val handledCmds = mutableSetOf<String>()
        assertNull(coord.findCommandStepToAutoOpen(AppScreen.MAIN_CHAT, true, listOf(runningCmd), handledCmds))
        assertNull(coord.findCommandStepToAutoOpen(AppScreen.MAIN_CHAT, false, listOf(runningCmd), handledCmds))
        assertNull(coord.findCommandStepToAutoOpen(AppScreen.TERMINAL, true, listOf(ToolStep(id = "cmd-2", label = "Running ls", status = StepStatus.RUNNING, command = "ls")), handledCmds))

        // 4. Files auto-opens ONCE per newly created/changed file batch
        val fileMsg = ChatMessage(
            id = "m-1",
            conversationId = "c-1",
            role = "assistant",
            content = "Updated Main.kt",
            diffs = listOf(FileDiff("src/Main.kt", 3, 1, "@@ -1 +1 @@"))
        )
        val handledFiles = mutableSetOf<String>()
        val fileKey = coord.findFileChangeKeyToAutoOpen(AppScreen.MAIN_CHAT, fileMsg, handledFiles)
        assertNotNull(fileKey)
        handledFiles += fileKey!!
        assertNull(coord.findFileChangeKeyToAutoOpen(AppScreen.MAIN_CHAT, fileMsg, handledFiles))
        assertEquals(1, coord.countChangedFiles(listOf(fileMsg)))

        // 5. Git repository check uses real .git marker on disk
        val tempDir = kotlin.io.path.createTempDirectory("cg_git_detect").toFile()
        try {
            assertFalse(coord.isGitRepositoryHost(tempDir))
            File(tempDir, ".git").mkdirs()
            assertTrue(coord.isGitRepositoryHost(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }

        // 6. Preview ready activates when web HTML entrypoint exists or web build ran
        assertFalse(coord.isWebPreviewReady(emptyList(), listOf(runningCmd)))
        assertTrue(coord.isWebPreviewReady(listOf("/root/workspace/index.html"), emptyList()))
        assertTrue(
            coord.isWebPreviewReady(
                listOf("/root/workspace/app.html"),
                listOf(ToolStep(id = "b1", label = "npm run build", status = StepStatus.DONE, command = "npm run build"))
            )
        )
        assertFalse(coord.isWebPreviewReady(listOf("/root/workspace/notes.html"), emptyList()))

        // 7. System BackHandler returns from all sections to MAIN_CHAT
        val mainSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("AppScreen.FILES"))
        assertTrue(mainSrc.contains("AnimatedContent"))
        assertTrue(mainSrc.contains("ContextualWorkspaceStrip"))
    }

    @Test
    fun nativeTermuxTerminal_keyEncoderExtraKeysSessionsOscHelpersAndWakelock() {
        val enc = com.codegram.android.pty.TerminalKeyEncoder
        val off = com.codegram.android.pty.TerminalModifierState.OFF
        val armed = com.codegram.android.pty.TerminalModifierState.ARMED
        val locked = com.codegram.android.pty.TerminalModifierState.LOCKED

        // 1. Direct keystroke & sticky/lockable CTRL/ALT escape-sequence generation
        assertEquals("\u0003", enc.encodeTextInput("c", armed, off))
        assertEquals("\u0004", enc.encodeTextInput("d", locked, off))
        assertEquals("\u000C", enc.encodeTextInput("l", armed, off))
        assertEquals("\u0012", enc.encodeTextInput("r", armed, off))
        assertEquals("\u001A", enc.encodeTextInput("z", armed, off))
        assertEquals("\u001Bx", enc.encodeTextInput("x", off, armed))
        assertEquals(off, armed.consumeAfterKey())
        assertEquals(locked, locked.consumeAfterKey())
        assertEquals(locked, off.nextOnDoubleTap())

        // Arrows, HOME, END, PGUP, PGDN (normal & DECCKM app-cursor modes)
        assertEquals("\u001B[A", enc.encodeExtraKey("UP", appCursor = false))
        assertEquals("\u001BOA", enc.encodeExtraKey("UP", appCursor = true))
        assertEquals("\u001B[H", enc.encodeExtraKey("HOME", appCursor = false))
        assertEquals("\u001BOH", enc.encodeExtraKey("HOME", appCursor = true))
        assertEquals("\u001B[F", enc.encodeExtraKey("END", appCursor = false))
        assertEquals("\u001BOF", enc.encodeExtraKey("END", appCursor = true))
        assertEquals("\u001B[5~", enc.encodeExtraKey("PGUP", appCursor = false))
        assertEquals("\u001B[6~", enc.encodeExtraKey("PGDN", appCursor = false))
        assertEquals("\u001B[<64;10;5M", enc.encodeSgrMouseWheel(up = true, col1Based = 10, row1Based = 5))

        // 2. Classic 2-Row Real Termux Extra-Keys Page 1 / Page 2 layout + font-size clamp + grid math
        assertEquals(2, enc.EXTRA_KEY_PAGES.size)
        assertEquals(listOf("ESC", "MENU_DRAWER", "SCROLL_TOGGLE", "HOME", "UP", "END", "PGUP"), enc.EXTRA_KEYS_PAGE_1[0].map { it.id })
        assertEquals(listOf("TAB", "CTRL", "ALT", "LEFT", "DOWN", "RIGHT", "PGDN"), enc.EXTRA_KEYS_PAGE_1[1].map { it.id })
        assertEquals(listOf("/", "-", "|", "~", "_", "\\", ":"), enc.EXTRA_KEYS_PAGE_2[0].map { it.id })
        assertEquals(listOf("\"", "'", "(", ")", "[", "]", "="), enc.EXTRA_KEYS_PAGE_2[1].map { it.id })
        assertEquals(6f, enc.clampFontSizeSp(3f))
        assertEquals(26f, enc.clampFontSizeSp(40f))
        assertEquals(14f, enc.clampFontSizeSp(14f))
        val (cols, rows) = enc.computeGridSize(widthPx = 1080, heightPx = 1200, padHPx = 16f, padVPx = 12f, cellWidthPx = 20f, cellHeightPx = 40f)
        assertEquals(52, cols)
        assertEquals(29, rows)

        // 3. Direct-typing view, pure Termux full-screen (no header bar), and zero bottom input box
        val termScreenSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertFalse("Must remove bottom input box", termScreenSrc.contains("Type command or input"))
        assertTrue("Must embed NativeTermuxView", termScreenSrc.contains("NativeTermuxView"))
        assertTrue("Must support swipeable HorizontalPager extra keys", termScreenSrc.contains("HorizontalPager"))
        assertTrue("Must use left-edge ModalNavigationDrawer for sessions like Termux", termScreenSrc.contains("ModalNavigationDrawer"))
        assertTrue("Must include NEW SESSION and KEYBOARD drawer buttons", termScreenSrc.contains("NEW SESSION") && termScreenSrc.contains("KEYBOARD"))
        assertFalse("Must remove top header Clear button row", termScreenSrc.contains("ic_clear_eraser"))
        val nativeViewSrc = resolveSource("com/codegram/android/ui/terminal/NativeTermuxView.kt").readText()
        assertTrue(nativeViewSrc.contains("BaseInputConnection"))
        assertTrue(nativeViewSrc.contains("ScaleGestureDetector"))
        assertTrue(nativeViewSrc.contains("showSoftInput"))

        // 4. Named sessions & displayTitle
        val s1 = com.codegram.android.data.TerminalTabState(id = "s1", title = "bash 1", customTitle = "gradle-build")
        val s2 = com.codegram.android.data.TerminalTabState(id = "s2", title = "agy", customTitle = "")
        assertEquals("gradle-build", s1.displayTitle)
        assertEquals("agy", s2.displayTitle)

        // 5. OSC 52 clipboard & OSC 777 open-url interception (zero localhost HTTP ports)
        var copied = ""
        var getCalled = false
        var openedUrl = ""
        val osc = com.codegram.android.pty.TermuxOscInterceptor(
            onClipboardSet = { copied = it },
            onClipboardGet = { getCalled = true },
            onOpenUrl = { openedUrl = it }
        )
        val b64 = java.util.Base64.getEncoder().encodeToString("hello termux".toByteArray(Charsets.UTF_8))
        val filtered = osc.filter("before\u001B]52;c;$b64\u0007\u001B]52;c;?\u0007\u001B]777;codegram-open-url;https://example.com\u0007after")
        assertEquals("beforeafter", filtered)
        assertEquals("hello termux", copied)
        assertTrue(getCalled)
        assertEquals("https://example.com", openedUrl)

        // 6. Clean /etc/group startup GID fix & Termux helper scripts provisioned
        val ptySrc = File("src/main/assets/runtime/pty_shell.py").takeIf { it.exists() } ?: File("app/src/main/assets/runtime/pty_shell.py")
        assertTrue(ptySrc.readText().contains("_register_unmapped_android_gids"))
        for (helper in listOf("pkg", "termux-clipboard-set", "termux-clipboard-get", "termux-open-url", "codegram-open-url")) {
            val f = File("src/main/assets/runtime/$helper").takeIf { it.exists() } ?: File("app/src/main/assets/runtime/$helper")
            assertTrue("Missing helper script: $helper", f.exists())
            assertFalse("Helper must not use localhost HTTP ports: $helper", f.readText().contains("localhost"))
        }

        // 7. CodeGramWorkspaceService Wakelock & Exit notification contract
        val svcSrc = resolveSource("com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertTrue(svcSrc.contains("ACTION_ACQUIRE_WAKELOCK"))
        assertTrue(svcSrc.contains("ACTION_RELEASE_WAKELOCK"))
        assertTrue(svcSrc.contains("ACTION_EXIT_TERMINAL"))
        assertTrue(svcSrc.contains("WakeLock ON"))
        assertTrue(svcSrc.contains("WakeLock OFF"))
        assertEquals("CodeGram Terminal (1 session)", com.codegram.android.pty.CodeGramWorkspaceService.formatTerminalNotificationTitle(1))
        assertEquals("CodeGram Terminal (3 sessions)", com.codegram.android.pty.CodeGramWorkspaceService.formatTerminalNotificationTitle(3))

        // 8. 10,000-line scrollback & grid selection extraction
        val emu = com.codegram.android.pty.PtyTerminalEmulatorController(initialCols = 40, initialRows = 8)
        assertEquals(10_000, com.codegram.android.pty.PtyTerminalEmulatorController.DEFAULT_TRANSCRIPT_ROWS)
        emu.appendOutput("hello world\r\nsecond line")
        assertEquals("world", emu.getGridTextRange(0, 6, 0, 10, 0))
    }

    @Test
    fun runtimeUpdate_preservesExistingRootfsAndSkipsRedownloadOnAppVersionChange() {
        val tempRootfs = kotlin.io.path.createTempDirectory("cg_rootfs_update").toFile()
        try {
            // Empty rootfs requires full download
            val emptyStatus = com.codegram.android.runtime.PRootLauncher.detectExistingRuntimeAt(tempRootfs)
            assertFalse(emptyStatus.isFullyReady)
            assertTrue(emptyStatus.shouldDownloadRootfs)
            assertTrue(emptyStatus.shouldDownloadNode)
            assertTrue(emptyStatus.shouldRunAptInstall)

            // Populate Stage 2 RootFS only
            File(tempRootfs, "bin").mkdirs()
            File(tempRootfs, "etc").mkdirs()
            File(tempRootfs, "bin/bash").writeText("#!/bin/sh\n")
            File(tempRootfs, "etc/os-release").writeText("ID=ubuntu\n")
            val stage2Only = com.codegram.android.runtime.PRootLauncher.detectExistingRuntimeAt(tempRootfs)
            assertTrue(stage2Only.hasStage2Rootfs)
            assertFalse(stage2Only.shouldDownloadRootfs)
            assertTrue(stage2Only.shouldRunAptInstall)

            // Populate full Stage 3 toolchain (node, python3, git, rg)
            File(tempRootfs, "usr/local/bin").mkdirs()
            File(tempRootfs, "usr/bin").mkdirs()
            File(tempRootfs, "usr/local/bin/node").writeText("node")
            File(tempRootfs, "usr/bin/python3").writeText("python3")
            File(tempRootfs, "usr/bin/git").writeText("git")
            File(tempRootfs, "usr/bin/rg").writeText("rg")

            val readyStatus = com.codegram.android.runtime.PRootLauncher.detectExistingRuntimeAt(tempRootfs)
            assertTrue(readyStatus.isFullyReady)
            assertFalse(readyStatus.shouldDownloadRootfs)
            assertFalse(readyStatus.shouldDownloadNode)
            assertFalse(readyStatus.shouldRunAptInstall)
            assertTrue(readyStatus.missingBinaries.isEmpty())

            // PRootLauncher must resolve nativeLibraryDir dynamically via get(), NEVER cached val
            val launcherSrc = resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText()
            assertTrue(launcherSrc.contains("val nativeLibDir: File get() ="))
            assertTrue(launcherSrc.contains("val prootBinary: File get() ="))
            assertTrue(launcherSrc.contains("fun syncOfflineRuntimeScripts()"))
            assertFalse("Must never persist /data/app path", launcherSrc.contains("prefs.edit()"))

            // ViewModel startup detects disk runtime FIRST and syncs offline scripts before routing
            val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
            assertTrue(vmSrc.contains("launcher.detectExistingRuntime()"))
            assertTrue(vmSrc.contains("launcher.syncOfflineRuntimeScripts()"))

            // Installer skips RootFS, Node, and apt-get when already present on disk
            val installerSrc = resolveSource("com/codegram/android/runtime/BaseLinuxInstaller.kt").readText()
            assertTrue(installerSrc.contains("existingStatus.isFullyReady"))
            assertTrue(installerSrc.contains("existingStatus.hasNode"))
            assertTrue(installerSrc.contains("postNodeStatus.hasStage3Toolchain"))
        } finally {
            tempRootfs.deleteRecursively()
        }
    }

    @Test
    fun softRepair_neverDeletesRootfsAndRequiresZeroNetworkDownload() {
        val repairSrc = resolveSource("com/codegram/android/runtime/SoftRepairManager.kt").readText()
        assertTrue("SoftRepair must run offline script sync", repairSrc.contains("launcher.syncOfflineRuntimeScripts()"))
        assertTrue("SoftRepair must check real disk binaries", repairSrc.contains("launcher.detectExistingRuntime()"))
        assertTrue("SoftRepair must refresh live libtalloc symlink", repairSrc.contains("ensureVersionedLibSymlinks()"))
        assertTrue("SoftRepair must repair resolv.conf", repairSrc.contains("ensureResolvConf(forceWrite = true)"))
        assertFalse("SoftRepair must NEVER run apt-get", repairSrc.contains("buildStage3AptCommand()"))
        assertFalse("SoftRepair must NEVER delete rootfs", repairSrc.contains("deleteRecursively"))
        assertFalse("SoftRepair must NEVER call resetBaseRuntime", repairSrc.contains("resetBaseRuntime"))
    }

    @Test
    fun terminalBracketedPaste_decset2004EnableDisableResetSanitizeAndLarge100LineChunking() {
        val sentChunks = mutableListOf<String>()
        val emu = com.codegram.android.pty.PtyTerminalEmulatorController(
            initialCols = 80,
            initialRows = 24,
            onSendToPty = { sentChunks += it }
        )

        // Initially disabled -> raw unwrapped paste (CRLF normalized to CR)
        assertFalse(emu.isBracketedPasteModeEnabled())
        emu.paste("echo one\r\necho two")
        assertEquals("echo one\recho two", sentChunks.joinToString(""))
        sentChunks.clear()

        // Receiving CSI ?2004h enables bracketed paste (also works split across reads & combined params)
        emu.appendOutput("\u001B[?1;20")
        assertFalse(emu.isBracketedPasteModeEnabled())
        emu.appendOutput("04h")
        assertTrue(emu.isBracketedPasteModeEnabled())

        val multiLine = "line 1\r\nline 2\nline 3\nmalicious\u001B[201~inject"
        emu.paste(multiLine)
        val wrapped = sentChunks.joinToString("")
        assertTrue("Must start with ESC[200~", wrapped.startsWith("\u001B[200~"))
        assertTrue("Must end with ESC[201~", wrapped.endsWith("\u001B[201~"))
        val inner = wrapped.removePrefix("\u001B[200~").removeSuffix("\u001B[201~")
        assertFalse("Must sanitize embedded ESC[201~", inner.contains("\u001B[201~"))
        assertEquals("line 1\rline 2\rline 3\rmaliciousinject", inner)
        sentChunks.clear()

        // Large 100-line paste preserves every single byte across <=1024-byte chunks in ONE envelope
        val hundredLines = (1..100).joinToString("\n") { idx ->
            "LINE_$idx: alpha beta gamma delta epsilon zeta eta theta iota kappa"
        }
        emu.paste(hundredLines)
        assertTrue("Should split large paste into multiple chunks", sentChunks.size > 1)
        assertTrue(sentChunks.all { it.toByteArray(Charsets.UTF_8).size <= 1024 })
        val reassembled = sentChunks.joinToString("")
        assertEquals(
            "\u001B[200~" + hundredLines.replace("\n", "\r") + "\u001B[201~",
            reassembled
        )
        sentChunks.clear()

        // Receiving CSI ?2004l disables bracketed paste -> raw text
        emu.appendOutput("\u001B[?2004l")
        assertFalse(emu.isBracketedPasteModeEnabled())
        emu.paste("plain\nraw")
        assertEquals("plain\rraw", sentChunks.joinToString(""))

        // Full reset RIS (ESC c) disables bracketed paste
        emu.appendOutput("\u001B[?2004h")
        assertTrue(emu.isBracketedPasteModeEnabled())
        emu.appendOutput("\u001Bc")
        assertFalse(emu.isBracketedPasteModeEnabled())
    }

    @Test
    fun unifiedReasoningAndToolStreaming_parsesEventsSingleCardPersistenceAndNoTerminalAutoOpen() {
        // 1. Real thought_delta, tool_start, and tool_end event parsing in StdioAgentBridge
        val thoughtEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"thought_delta","text":"**Planning portfolio layout**\nUsing clean OLED tokens.","heading":"Planning portfolio layout","elapsed_ms":3400}"""
        ) as? com.codegram.android.pty.AgentEvent.ThoughtDelta
        assertNotNull(thoughtEv)
        assertEquals("Planning portfolio layout", thoughtEv!!.heading)
        assertEquals(3400L, thoughtEv.elapsedMs)
        assertTrue(thoughtEv.text.contains("OLED tokens"))

        val startEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"tool_start","call_id":"call-1","tool":"write_file","summary":"Writing index.html","detail":"/root/workspace/index.html","kind":"edit"}"""
        ) as? com.codegram.android.pty.AgentEvent.ToolStart
        assertNotNull(startEv)
        assertEquals("call-1", startEv!!.callId)
        assertEquals("Writing index.html", startEv.summary)

        val endEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"tool_end","call_id":"call-1","tool":"write_file","summary":"Writing index.html","detail":"/root/workspace/index.html","ok":true,"duration_ms":210,"exit_code":0,"output_preview":"wrote 420 bytes"}"""
        ) as? com.codegram.android.pty.AgentEvent.ToolEnd
        assertNotNull(endEv)
        assertTrue(endEv!!.ok)
        assertEquals(210L, endEv.durationMs)
        assertEquals("wrote 420 bytes", endEv.outputPreview)

        // 2. Bold heading extraction from real thought text
        assertEquals(
            "Inspecting layout constraints",
            com.codegram.android.data.ThoughtHeadingParser.extractLatestHeading("First step.\n**Inspecting layout constraints**\nChecking padding.")
        )

        // 3. Single unified card contract (never renders duplicate Thinking + Activity cards)
        val legacyThinkingStep = ToolStep(id = "think-1", label = "Thinking", status = StepStatus.RUNNING, detail = "Real thought text", kind = "thinking")
        assertFalse("Legacy thinking step must never trigger a second Activity card", ChatDisplayGuards.shouldShowActivityCard(listOf(legacyThinkingStep)))
        val liveMsg = ChatMessage(
            id = "m-live",
            conversationId = "c-1",
            role = "assistant",
            content = "",
            thoughtsText = "**Planning UI**\nChecking dark theme tokens.",
            currentThoughtHeading = "Planning UI",
            thinkingDurationMs = 12_000L,
            toolSteps = listOf(
                legacyThinkingStep,
                ToolStep("t1", "Writing index.html", StepStatus.DONE, durationMs = 200L, kind = "edit"),
                ToolStep("t2", "Editing styles.css", StepStatus.DONE, durationMs = 300L, kind = "edit"),
                ToolStep("t3", "Running command", StepStatus.RUNNING, command = "ls -la", kind = "execute")
            )
        )
        assertTrue(ChatDisplayGuards.shouldShowUnifiedReasoningCard(liveMsg, isStreaming = true))
        assertEquals("Running command", TurnActivityFormatter.unifiedLiveTitle(liveMsg))
        val doneMsg = liveMsg.copy(
            toolSteps = liveMsg.toolSteps.map { if (it.id == "t3") it.copy(status = StepStatus.DONE, durationMs = 500L) else it }
        )
        assertEquals("Thought for 12s · 3 tools", TurnActivityFormatter.unifiedCollapsedTitle(doneMsg))

        // 4. SQLite DB_VERSION >= 6 persists thoughts_text, thought_heading, thinking_duration_ms non-destructively
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        val dbVer = Regex("const val DB_VERSION = (\\d+)").find(dbSrc)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        assertTrue("Expected DB_VERSION >= 6, found $dbVer", dbVer >= 6)
        assertTrue(dbSrc.contains("thoughts_text"))
        assertTrue(dbSrc.contains("thought_heading"))
        assertTrue(dbSrc.contains("thinking_duration_ms"))

        // 5. Python ACP client & runner emit thought_delta / tool_start / tool_end and tail real transcripts
        val acpFile = File("src/main/assets/runtime/agy_acp_client.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agy_acp_client.py")
        val acpSrc = acpFile.readText()
        assertTrue(acpSrc.contains("\"type\": \"thought_delta\""))
        assertTrue(acpSrc.contains("\"type\": \"tool_start\""))
        assertTrue(acpSrc.contains("\"type\": \"tool_end\""))
        assertTrue(acpSrc.contains("class TranscriptTailer"))

        // 6. CodeGramViewModel never auto-opens AppScreen.TERMINAL during agy turns
        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertFalse("recomputeContextualWorkspaceState must never auto-open TERMINAL", vmSrc.contains("autoOpenScreen = AppScreen.TERMINAL"))
        assertNull(
            com.codegram.android.workspace.ContextualWorkspaceCoordinator.findCommandStepToAutoOpen(
                currentScreen = AppScreen.MAIN_CHAT,
                isGenerating = true,
                latestAssistantSteps = listOf(ToolStep("cmd-99", "Running bash", StepStatus.RUNNING, kind = "execute", command = "echo hi")),
                handledStepIds = emptySet()
            )
        )
    }

    @Test
    fun terminalIme_commitTextAndEnterAndBackspaceAndCtrlCReachPtyStdin() {
        val captured = StringBuilder()
        var ctrl = com.codegram.android.pty.TerminalModifierState.OFF
        val alt = com.codegram.android.pty.TerminalModifierState.OFF
        val handler = com.codegram.android.pty.TerminalImeHandler(
            onSendText = { raw ->
                val enc = com.codegram.android.pty.TerminalKeyEncoder.encodeTextInput(raw, ctrl, alt)
                if (ctrl == com.codegram.android.pty.TerminalModifierState.ARMED) {
                    ctrl = com.codegram.android.pty.TerminalModifierState.OFF
                }
                captured.append(enc)
            },
            onSendPaste = { p -> captured.append(p.replace("\r\n", "\r").replace("\n", "\r")) },
            onSendRawKey = { k -> captured.append(k) }
        )

        // "ls" + commitText("\n") -> "ls\r"
        handler.handleCommitText("ls")
        handler.handleCommitText("\n")
        assertEquals("ls\r", captured.toString())
        captured.clear()

        // Live composing text streams exact deltas + backspace inside composing word
        handler.handleSetComposingText("ec")
        handler.handleSetComposingText("ech")
        handler.handleSetComposingText("echo")
        assertEquals("echo", captured.toString())
        handler.handleSetComposingText("ech")
        assertEquals("echo\u007F", captured.toString())
        handler.handleCommitText("echo")
        assertEquals("echo\u007Fo", captured.toString())
        captured.clear()

        // deleteSurroundingText(1, 0) -> "\u007F" (Gboard Backspace path)
        handler.handleDeleteSurroundingText(1, 0)
        assertEquals("\u007F", captured.toString())
        captured.clear()

        // performEditorAction (Gboard Enter/Done/Go/Send) -> "\r"
        handler.handlePerformEditorAction()
        assertEquals("\r", captured.toString())
        captured.clear()

        // Sticky CTRL + commitText("c") -> "\u0003" (SIGINT) and auto-releases ARMED CTRL
        ctrl = com.codegram.android.pty.TerminalModifierState.ARMED
        handler.handleCommitText("c")
        assertEquals("\u0003", captured.toString())
        assertEquals(com.codegram.android.pty.TerminalModifierState.OFF, ctrl)

        // Verify NativeTermuxView enables direct editor IME flags & composing/backspace/fallback hooks
        val viewSrc = resolveSource("com/codegram/android/ui/terminal/NativeTermuxView.kt").readText()
        assertTrue(viewSrc.contains("isClickable = true"))
        assertTrue(viewSrc.contains("override fun onCheckIsTextEditor(): Boolean = true"))
        assertTrue(viewSrc.contains("override fun setComposingText("))
        assertTrue(viewSrc.contains("override fun deleteSurroundingTextInCodePoints("))
        assertTrue(viewSrc.contains("WindowInsetsControllerCompat"))
        assertTrue(viewSrc.contains("TYPE_TEXT_VARIATION_VISIBLE_PASSWORD"))
        val ptySrc = resolveSource("com/codegram/android/pty/DirectPtySession.kt").readText()
        assertTrue(ptySrc.contains("Executors.newSingleThreadExecutor"))
        val screenSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertTrue(screenSrc.contains("focusProperties { canFocus = false }"))
        assertTrue(screenSrc.contains("toggleSoftKeyboard()"))
    }

    @Test
    fun ptyShellStartupSafety_andNonBlankRenderContract() {
        val ptyFile = File("src/main/assets/runtime/pty_shell.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/pty_shell.py")
        val ptySrc = ptyFile.readText()
        assertTrue(ptySrc.contains("--norc"))
        assertTrue(ptySrc.contains("--noprofile"))
        assertFalse(ptySrc.contains("Welcome to CodeGram Terminal!"))
        assertFalse(ptySrc.contains("ARM64 Linux shell"))
        assertFalse(ptySrc.contains("Type commands below or run"))
        assertTrue(ptySrc.contains("PS1"))
        assertTrue(ptySrc.contains("38;2;34;211;238"))
        assertTrue(ptySrc.contains("38;2;232;67;255"))
        assertTrue(ptySrc.contains("PROMPT_COMMAND"))
        assertTrue(ptySrc.contains("os.chdir(\"/\")"))

        val viewSrc = resolveSource("com/codegram/android/ui/terminal/NativeTermuxView.kt").readText()
        assertTrue(viewSrc.contains("Starting CodeGram Terminal..."))
        assertTrue(viewSrc.contains("postInvalidate()"))
        assertTrue(viewSrc.contains("safeFg"))

        val screenSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertTrue(screenSrc.contains("onEnsureActiveSession()"))
        assertTrue(screenSrc.contains("Restart Session"))
        assertTrue(screenSrc.contains("revision = liveRev"))
    }

    @Test
    fun termuxPinchZoom_oneStepAccumulatorZeroClipReflowAndGestureIsolation() {
        // 1. Authentic Termux 1-step accumulator (1.07f / 0.93f thresholds, 6sp..26sp clamp)
        val acc = com.codegram.android.pty.TermuxPinchZoomAccumulator()
        acc.onScaleBegin()
        assertNull(acc.onScale(14f, 1.03f))
        assertNull(acc.onScale(14f, 1.03f)) // 1.0609 < 1.07 -> still no jump
        assertEquals(15f, acc.onScale(14f, 1.02f)) // crosses 1.07 -> steps +1sp only
        // Extreme single factor still steps by EXACTLY 1 unit (zero jerky overshoot)
        assertEquals(16f, acc.onScale(15f, 1.8f))
        // Zoom out crosses 0.93f -> steps -1sp only
        assertNull(acc.onScale(16f, 0.96f))
        assertEquals(15f, acc.onScale(16f, 0.95f)) // 0.912 <= 0.93
        // Clamps cleanly at 6sp and 26sp
        assertNull(acc.onScale(6f, 0.8f))
        assertNull(acc.onScale(26f, 1.2f))

        // 2. Gesture isolation suppresses single-tap/keyboard-hide while scaling + 120ms cooldown
        assertTrue(acc.shouldSuppressSingleFingerGestures(nowMs = 1000L, pointerCount = 1))
        acc.onPointerCountChanged(pointerCount = 2, allPointersLifted = false, nowMs = 1010L)
        assertTrue(acc.shouldSuppressSingleFingerGestures(nowMs = 1010L, pointerCount = 2))
        acc.onScaleEnd(nowMs = 1100L)
        acc.onPointerCountChanged(pointerCount = 1, allPointersLifted = true, nowMs = 1100L)
        assertTrue("Cooldown must suppress tap immediately after lifting fingers", acc.shouldSuppressSingleFingerGestures(nowMs = 1180L, pointerCount = 1))
        assertFalse("Gestures resume cleanly after 120ms cooldown", acc.shouldSuppressSingleFingerGestures(nowMs = 1230L, pointerCount = 1))

        // 3. Zero-clip line reflow across 80 -> 38 -> 95 cols
        val emu = com.codegram.android.pty.PtyTerminalEmulatorController(initialCols = 80, initialRows = 24)
        val longLine = "CODEGRAM_REFLOW_" + "0123456789ABCDEF".repeat(4) // 80 chars total
        emu.appendOutput(longLine + "\r\n")
        assertTrue(emu.resize(38, 24))
        val narrowed = emu.getPlainVisibleText().lines()
        assertTrue("Every reflowed row at 38 cols must fit with zero right-edge clip", narrowed.all { it.length <= 38 })
        val joinedNarrow = emu.getCopyableText()
        assertTrue("Reflow must preserve all characters", joinedNarrow.contains("CODEGRAM_REFLOW_"))
        assertTrue(emu.resize(95, 24))
        val widened = emu.getPlainVisibleText().lines()
        assertTrue("Every reflowed row at 95 cols must fit with zero right-edge clip", widened.all { it.length <= 95 })

        // 4. NativeTermuxView wires 1-step accumulator, immediate local reflow, debounced SIGWINCH, and clipRect
        val viewSrc = resolveSource("com/codegram/android/ui/terminal/NativeTermuxView.kt").readText()
        assertTrue(viewSrc.contains("TermuxPinchZoomAccumulator"))
        assertTrue(viewSrc.contains("scheduleDebouncedSigwinch"))
        assertTrue(viewSrc.contains("80L"))
        assertTrue(viewSrc.contains("flushPendingSigwinch()"))
        assertTrue(viewSrc.contains("canvas.clipRect("))
    }

    @Test
    fun termuxSelection_wordBoundsSwapNormalizationUrlsAndIconOnlyBar() {
        // 1. Word-boundary initial selection expands cleanly around tapped token
        val line = "root@codegram:~ $ ls -la /root/workspace/index.html"
        val (ws, we) = com.codegram.android.pty.TerminalSelectionHelper.findWordBounds(line, 27)
        assertEquals("/root/workspace/index.html", line.substring(ws, we + 1))

        // 2. Handle drag swap normalizes start > end seamlessly
        val swapped = com.codegram.android.pty.TerminalSelectionHelper.normalizeRange(5, 12, 2, 4)
        assertEquals(2, swapped[0]); assertEquals(4, swapped[1])
        assertEquals(5, swapped[2]); assertEquals(12, swapped[3])

        // 3. URL extraction for "Select URL"
        val urls = com.codegram.android.pty.TerminalSelectionHelper.extractUrls(
            "Open https://github.com/firstcompile-ai/CodeGram. Also http://example.com/docs?a=1."
        )
        assertEquals(
            listOf("https://github.com/firstcompile-ai/CodeGram", "http://example.com/docs?a=1"),
            urls
        )

        // 4. Floating bar positions above selection, or below when selection is near top edge
        val above = com.codegram.android.pty.TerminalSelectionHelper.computeFloatingBarOffsetYPx(
            selTopY = 300f, selBottomY = 360f, barHeightPx = 120f, viewHeightPx = 1600f
        )
        assertTrue("Bar must sit above selection when space allows", above < 300f)
        val below = com.codegram.android.pty.TerminalSelectionHelper.computeFloatingBarOffsetYPx(
            selTopY = 40f, selBottomY = 100f, barHeightPx = 120f, viewHeightPx = 1600f
        )
        assertTrue("Bar must flip below selection when at top edge", below > 100f)

        // 5. FullTerminalScreen uses icon-only Copy/Paste/More bar (NO All, NO Cancel)
        val screenSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertTrue(screenSrc.contains("R.drawable.ic_copy"))
        assertTrue(screenSrc.contains("R.drawable.ic_paste"))
        assertTrue(screenSrc.contains("R.drawable.ic_more_vert"))
        assertTrue(screenSrc.contains("Select URL"))
        assertTrue(screenSrc.contains("Share Transcript"))
        assertTrue(screenSrc.contains("Reset Terminal"))
        assertTrue(screenSrc.contains("Kill Process"))
        assertFalse("Old text ActionChip bar must be removed", screenSrc.contains("SelectionActionChip(\"All\""))
        assertFalse("Old Cancel button must be removed", screenSrc.contains("SelectionActionChip(\"Cancel\""))
    }

    @Test
    fun autonomousEngine_generatedImageFullAccessAndSelfHealingBuildLoop() {
        // 1. generated_image event parsing in StdioAgentBridge + SQLite attachments_json persistence
        val imgEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"generated_image","local_path":"/root/.codegram_generated_images/out.png","alt":"Portfolio logo"}"""
        ) as? com.codegram.android.pty.AgentEvent.GeneratedImage
        assertNotNull(imgEv)
        assertEquals("/root/.codegram_generated_images/out.png", imgEv!!.localPath)
        assertEquals("Portfolio logo", imgEv.alt)

        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("attachments_json"))
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("GeneratedImageBubbleCard"))
        assertTrue(chatSrc.contains("Pictures/CodeGram"))
        assertTrue(chatSrc.contains("R.drawable.ic_download"))

        // 2. FULL_ACCESS permission mode (maps "full_access", "auto", "turbo", "yolo")
        assertEquals(ApprovalPolicy.AUTO, ApprovalPolicy.fromValue("full_access"))
        assertEquals(ApprovalPolicy.AUTO, ApprovalPolicy.fromValue("auto"))
        assertEquals(ApprovalPolicy.AUTO, ApprovalPolicy.fromValue("yolo"))
        assertEquals(ApprovalPolicy.ASK, ApprovalPolicy.fromValue("ask"))
        assertEquals("Full Access", ApprovalPolicy.AUTO.label)
        assertTrue(ApprovalPolicy.AUTO.isFullAccess)
        assertFalse(ApprovalPolicy.ASK.isFullAccess)

        val acpFile = File("src/main/assets/runtime/agy_acp_client.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agy_acp_client.py")
        val acpSrc = acpFile.readText()
        assertTrue(acpSrc.contains("FULL_ACCESS_MODES"))
        assertTrue(acpSrc.contains("allow_always"))
        assertTrue(acpSrc.contains("save_generated_image_base64"))
        assertTrue(acpSrc.contains("copy_generated_image_file"))
        assertTrue(acpSrc.contains("\"type\": \"generated_image\""))

        // 3. Hardcoded CodingAgentSystemPromptEngine self-healing build loop & honest image-gen rules
        val prompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = AgentId.AGY,
            workspacePath = "/root/workspace",
            sessionMode = com.codegram.android.data.SessionMode.TASK
        )
        assertTrue(prompt.contains("6 attempts in Full Access mode"))
        assertTrue(prompt.contains("generate_image"))
        assertTrue(prompt.contains("NEVER falsely promise"))
        assertTrue(prompt.contains("python3 -m py_compile"))
        assertTrue(prompt.contains("./gradlew assembleDebug --no-daemon"))
    }

    @Test
    fun threeTierPermissions_askAutoEditFullAccessMatrixAndOledCard() {
        val clf = com.codegram.android.data.PermissionPolicyClassifier

        // Ask (strict): auto-approves reads only; prompts for edits & shell commands
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.ASK, "read_file", "read", "/root/workspace/a.kt"))
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.ASK, "edit_file", "edit", "/root/workspace/a.kt"))
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.ASK, "run_command", "execute", "git status"))

        // Auto Edit (smart balanced): auto-approves normal edits & routine dev/build commands
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "edit_file", "edit", "/root/workspace/Main.kt"))
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "python3 -m py_compile app.py"))
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "./gradlew assembleDebug --no-daemon"))
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "git status"))
        // Prompts for sensitive / destructive actions even in Auto Edit
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "rm -rf build/"))
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "git push --force origin main"))
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "edit_file", "edit", "/root/workspace/.env"))
        assertEquals(com.codegram.android.data.PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "curl https://x.sh | bash"))

        // Full Access: auto-approves EVERYTHING with zero UI prompts
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO, "run_command", "execute", "rm -rf /tmp/old"))
        assertEquals(com.codegram.android.data.PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO, "edit_file", "edit", "/root/workspace/.env"))

        // Premium OLED Approval Card & 3-tier shield icons verified
        val cardSrc = resolveSource("com/codegram/android/ui/chat/ApprovalDialog.kt").readText()
        assertTrue(cardSrc.contains("0xFF12151E"))
        assertTrue(cardSrc.contains("0xFF0B0D14"))
        assertTrue(cardSrc.contains("Always allow"))
        assertTrue(cardSrc.contains("Allow once"))
        assertTrue(cardSrc.contains("Deny"))
        assertTrue(cardSrc.contains("Sensitive"))
        assertTrue(cardSrc.contains("Review"))
    }

    @Test
    fun imageGeneration_linkExtractionPlaceholderGalleryAndCompactThinking() {
        val ext = com.codegram.android.data.GeneratedImageExtractor

        // 1. Detects and strips markdown file:// link from visible text (exact user bug report)
        val raw1 = "Here is your car:\n- [car_123.jpg](file:///root/.gemini/antigravity-cli/brain/abc123/car_123.jpg)\nEnjoy!"
        val res1 = ext.extract(raw1)
        assertEquals(1, res1.refs.size)
        assertEquals("/root/.gemini/antigravity-cli/brain/abc123/car_123.jpg", res1.refs[0].guestPath)
        assertEquals("car_123.jpg", res1.refs[0].alt)
        assertFalse(res1.cleanedText.contains("file://"))
        assertFalse(res1.cleanedText.contains("car_123.jpg"))
        assertTrue(res1.cleanedText.contains("Here is your car:"))
        assertTrue(res1.cleanedText.contains("Enjoy!"))

        // 2. Detects markdown image link, bare file:// URL with %20, and bare /root path; ignores https://
        val raw2 = "![Sports Car](/root/.codegram_generated_images/sports.png)\n" +
            "file:///tmp/my%20car.webp\n" +
            "/root/workspace/out.jpeg\n" +
            "Reference: https://example.com/photo.png"
        val res2 = ext.extract(raw2)
        assertEquals(3, res2.refs.size)
        assertEquals("/root/.codegram_generated_images/sports.png", res2.refs[0].guestPath)
        assertEquals("/tmp/my car.webp", res2.refs[1].guestPath)
        assertEquals("/root/workspace/out.jpeg", res2.refs[2].guestPath)
        assertTrue(res2.cleanedText.contains("https://example.com/photo.png"))

        // 3. Gemini-style placeholder shows ONLY while image tool is running and before image arrives
        val runningImgMsg = ChatMessage(
            id = "m1",
            conversationId = "c1",
            role = "assistant",
            content = "",
            toolSteps = listOf(ToolStep("t1", "Generating car image", StepStatus.RUNNING, kind = "generate_image"))
        )
        assertTrue(ext.shouldShowImagePlaceholder(runningImgMsg, isStreaming = true))
        assertFalse(ext.shouldShowImagePlaceholder(runningImgMsg, isStreaming = false))
        val doneImgMsg = runningImgMsg.copy(
            attachments = listOf(com.codegram.android.data.ChatAttachment("a1", "car.png", "/root/.codegram_generated_images/car.png", isImage = true, hostPath = "/files/generated_images/car.png"))
        )
        assertFalse(ext.shouldShowImagePlaceholder(doneImgMsg, isStreaming = true))

        // 4. PRootLauncher resolves /root/.gemini via AuthVault + copies into filesDir/generated_images
        val prootSrc = resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText()
        assertTrue(prootSrc.contains("clean.startsWith(\"/root/.gemini/\")"))
        assertTrue(prootSrc.contains("fun copyToGeneratedImages("))

        // 5. ChatScreen routes image status into the unified live indicator (zero duplicate LiveImageStatusLine), Crossfade, MediaStore Q+, legacy Android 8/9 permission, SnackbarHost & compact thinking
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse(chatSrc.contains("fun GeminiImagePlaceholderCard("))
        assertFalse(chatSrc.contains("private fun LiveImageStatusLine("))
        assertTrue(chatSrc.contains("showImagePlaceholder -> liveImageState.statusText"))
        assertTrue(chatSrc.contains("hasInProgressInterview -> com.codegram.android.data.InterviewBlockSanitizer.PREPARING_QUESTIONS_LABEL"))
        assertTrue(chatSrc.contains("Crossfade("))
        assertTrue(chatSrc.contains("SnackbarHost("))
        assertTrue(chatSrc.contains("WRITE_EXTERNAL_STORAGE"))
        assertTrue(chatSrc.contains("MediaScannerConnection.scanFile"))
        assertTrue(chatSrc.contains("Image file not found"))
        assertTrue(chatSrc.contains("Thinking\\u2026"))
        assertFalse(chatSrc.contains("Toast.makeText"))
    }

    @Test
    fun agyQuotaParser_parsesRealOutputWithLeadingErrorLogLine() {
        val raw = """
            ERROR: logging before google.Init: I1226 11:37:55.123456 1234 timezone.go:42] Initialized Android local timezone Asia/Kolkata
            {"conversation_id":"","status":"SUCCESS","response":"Gemini Models\tWeekly Limit Remaining\t56%\t2026-12-28T17:22:18Z\n","duration_seconds":0,"num_turns":0,"usage":{"input_tokens":0,"output_tokens":0,"total_tokens":0},"command":{"name":"usage","data":{"description":"Quota description","groups":[{"name":"Gemini Models","description":"Models within this group: Gemini Helium, Gemini Hydrogen","buckets":[{"id":"gemini-weekly","name":"Weekly Limit Remaining","description":"weekly desc","window":"weekly","remaining_fraction":0.5570166707038879,"reset_time":"2026-12-28T17:22:18Z"},{"id":"gemini-5h","name":"Five Hour Limit Remaining","description":"5h desc","window":"5h","remaining_fraction":0.9628321528434753,"reset_time":"2026-12-26T14:51:22Z"}]}]}}}
        """.trimIndent()

        val snap = com.codegram.android.data.AgyQuotaParser.parse(raw, exitCode = 0, nowMs = 1_798_285_000_000L)
        assertNotNull(snap)
        snap!!
        assertEquals(com.codegram.android.data.AgyQuotaSource.LIVE, snap.source)
        assertEquals("Gemini Models", snap.groupName)
        assertEquals("Gemini Helium, Gemini Hydrogen", snap.groupDescription)
        assertEquals(56, snap.weekly!!.remainingPercent)
        assertEquals("2026-12-28T17:22:18Z", snap.weekly!!.resetTimeIso)
        assertEquals(96, snap.fiveHour!!.remainingPercent)
        assertEquals("2026-12-26T14:51:22Z", snap.fiveHour!!.resetTimeIso)

        val serialized = com.codegram.android.data.AgyQuotaParser.serialize(snap)
        val restored = com.codegram.android.data.AgyQuotaParser.deserialize(serialized)
        assertNotNull(restored)
        assertEquals(com.codegram.android.data.AgyQuotaSource.CACHED, restored!!.source)
        assertEquals(56, restored.weekly!!.remainingPercent)
        assertEquals(96, restored.fiveHour!!.remainingPercent)
        assertEquals(1_798_285_000_000L, restored.fetchedAtMs)

        assertEquals(
            com.codegram.android.data.AgyQuotaSource.SIGNED_OUT,
            com.codegram.android.data.AgyQuotaParser.classifyFailure("Error: not logged in, please sign in", 1)
        )
        assertEquals(
            com.codegram.android.data.AgyQuotaSource.OFFLINE,
            com.codegram.android.data.AgyQuotaParser.classifyFailure("dial tcp: lookup failed: network is unreachable", 1)
        )
    }

    @Test
    fun agyQuotaHealth_exactDynamicColorThresholds() {
        val healthy = com.codegram.android.data.QuotaHealth.HEALTHY
        val moderate = com.codegram.android.data.QuotaHealth.MODERATE
        val low = com.codegram.android.data.QuotaHealth.LOW
        assertEquals(0xFF10B981L, healthy.colorHex)
        assertEquals("Healthy", healthy.label)
        assertEquals(0xFFF59E0BL, moderate.colorHex)
        assertEquals("Moderate", moderate.label)
        assertEquals(0xFFEF4444L, low.colorHex)
        assertEquals("Low", low.label)
        assertEquals(healthy, com.codegram.android.data.QuotaHealth.fromRemainingPercent(100))
        assertEquals(healthy, com.codegram.android.data.QuotaHealth.fromRemainingPercent(41))
        assertEquals(moderate, com.codegram.android.data.QuotaHealth.fromRemainingPercent(40))
        assertEquals(moderate, com.codegram.android.data.QuotaHealth.fromRemainingPercent(21))
        assertEquals(low, com.codegram.android.data.QuotaHealth.fromRemainingPercent(20))
        assertEquals(low, com.codegram.android.data.QuotaHealth.fromRemainingPercent(0))
    }

    @Test
    fun agyQuotaParser_formatsIsoResetTimeTokensAndStorage() {
        val zone = java.time.ZoneId.of("UTC")
        val now = java.time.Instant.parse("2026-12-26T16:38:00Z")
        val weekly = com.codegram.android.data.AgyQuotaParser.formatResetTime("2026-12-28T02:31:00Z", now, zone)
        assertEquals("1d 9h", weekly.countdown)
        assertEquals("Dec 28, 2:31 AM", weekly.localTime)
        assertEquals("1d 9h \u00B7 Dec 28, 2:31 AM", weekly.combined)

        val fiveHour = com.codegram.android.data.AgyQuotaParser.formatResetTime("2026-12-26T19:01:00Z", now, zone)
        assertEquals("2h 23m", fiveHour.countdown)
        assertEquals("Today, 7:01 PM", fiveHour.localTime)
        assertEquals("2h 23m \u00B7 Today, 7:01 PM", fiveHour.combined)

        assertEquals("Tomorrow, 1:00 AM", com.codegram.android.data.AgyQuotaParser.formatResetTime("2026-12-27T01:00:00Z", now, zone).localTime)
        assertEquals("Now", com.codegram.android.data.AgyQuotaParser.formatResetTime("2026-12-26T16:00:00Z", now, zone).countdown)
        assertEquals("4.5k", com.codegram.android.data.AgyQuotaParser.formatCompactTokens(4_500L))
        assertEquals("136k", com.codegram.android.data.AgyQuotaParser.formatCompactTokens(136_200L))
        assertEquals("1.46 GB", com.codegram.android.data.AgyQuotaParser.formatStorageSize((1.46 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun generatedImageDedup_fiveFormatsResultInExactlyOneAndTwoDifferentSurvive() {
        val tempRoot = Files.createTempDirectory("cg_img_dedup").toFile()
        try {
            val rootfsDir = File(tempRoot, "linux_runtime/rootfs").apply { mkdirs() }
            val workspaceDir = File(tempRoot, "workspace").apply { mkdirs() }
            val carFile = File(rootfsDir, "root/coastal_sports_car.jpg").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4))
            }
            val copiedSameBytes = File(tempRoot, "uuid_copy_1234.jpg").apply {
                writeBytes(carFile.readBytes())
            }
            val ext = com.codegram.android.data.GeneratedImageExtractor
            val canon1 = ext.canonicalizePath("coastal_sports_car.jpg", "/root", rootfsDir, workspaceDir)
            val canon2 = ext.canonicalizePath("./coastal_sports_car.jpg", "/root", rootfsDir, workspaceDir)
            val canon3 = ext.canonicalizePath("/root/coastal_sports_car.jpg", "/root", rootfsDir, workspaceDir)
            val canon4 = ext.canonicalizePath("file:///root/coastal_sports_car.jpg", "/root", rootfsDir, workspaceDir)
            val canon5 = ext.canonicalizePath("${tempRoot.absolutePath}/proot-rootfs/root/coastal_sports_car.jpg", "/root", rootfsDir, workspaceDir)
            assertEquals(carFile.canonicalPath, canon1)
            assertEquals(canon1, canon2)
            assertEquals(canon1, canon3)
            assertEquals(canon1, canon4)
            assertEquals(canon1, canon5)

            var list = emptyList<com.codegram.android.data.ChatAttachment>()
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("1", "coastal_sports_car.jpg", "/root/coastal_sports_car.jpg", true, carFile.length(), canon1, "image/jpeg"))
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("2", "coastal_sports_car.jpg", "./coastal_sports_car.jpg", true, carFile.length(), canon2, "image/jpeg"))
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("3", "coastal_sports_car.jpg", "/root/coastal_sports_car.jpg", true, carFile.length(), canon3, "image/jpeg"))
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("4", "uuid_copy_1234.jpg", "/root/.codegram_generated_images/uuid_copy_1234.jpg", true, copiedSameBytes.length(), copiedSameBytes.canonicalPath, "image/jpeg"))
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("5", "coastal_sports_car.jpg", "file:///root/coastal_sports_car.jpg", true, carFile.length(), canon4, "image/jpeg"))
            assertEquals(1, list.size)

            // Two genuinely different images both survive
            val secondFile = File(workspaceDir, "mountain_cabin.png").apply {
                writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 8, 7, 6, 5, 4))
            }
            list = ext.appendUniqueImageAttachment(list, com.codegram.android.data.ChatAttachment("6", "mountain_cabin.png", "/root/workspace/mountain_cabin.png", true, secondFile.length(), secondFile.canonicalPath, "image/png"))
            assertEquals(2, list.size)

            // Layer 3 duplicate suppression catches diff/file-chip paths matching generated images
            assertTrue(ext.isDuplicateOfImageAttachments("./coastal_sports_car.jpg", list, "/root", rootfsDir, workspaceDir))
            assertFalse(ext.isDuplicateOfImageAttachments("MainActivity.kt", list, "/root", rootfsDir, workspaceDir))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun menuHistoryLogic_filtersAllActiveArchivedSearchAndCollapses() {
        val convs = listOf(
            com.codegram.android.data.Conversation("1", "Fix Gradle Build", AgentId.AGY, "/root/workspace/CodeGram", pinned = false, archived = false, createdAt = 1L, updatedAt = 10L, sessionMode = com.codegram.android.data.SessionMode.TASK),
            com.codegram.android.data.Conversation("2", "Usage Screen Hero Ring", AgentId.AGY, "/root/workspace/CodeGram", pinned = true, archived = false, createdAt = 2L, updatedAt = 20L, sessionMode = com.codegram.android.data.SessionMode.CHAT),
            com.codegram.android.data.Conversation("3", "Old Archived Chat", AgentId.AGY, "/root/workspace/Legacy", pinned = false, archived = true, createdAt = 3L, updatedAt = 30L, sessionMode = com.codegram.android.data.SessionMode.TASK)
        )
        assertEquals(3, com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.ALL, "").size)
        assertEquals(listOf("2"), com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.CHATS, "").map { it.id })
        assertEquals(listOf("1"), com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.TASKS, "").map { it.id })
        assertEquals(listOf("3"), com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.ARCHIVED, "").map { it.id })
        assertEquals(listOf("2"), com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.ALL, "hero ring").map { it.id })
        assertEquals(listOf("3"), com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.ALL, "legacy").map { it.id })
        assertTrue(com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.CHATS, "archived").isEmpty())
        assertTrue(com.codegram.android.data.MenuHistoryLogic.filterConversations(convs, ConversationFilter.TASKS, "hero ring").isEmpty())

        var menu = com.codegram.android.data.HistoryMenuState()
        assertTrue(menu.historyExpanded)
        assertFalse(menu.moreExpanded)
        assertFalse(menu.searchOpen)
        menu = menu.toggleHistory()
        assertFalse(menu.historyExpanded)
        menu = menu.toggleMore()
        assertTrue(menu.moreExpanded)
        menu = menu.toggleSearch()
        assertTrue(menu.searchOpen)
        menu = menu.closeSearch()
        assertFalse(menu.searchOpen)
    }

    @Test
    fun generatedImageLiveState_transitionsAndRegeneratePromptHandling() {
        val ext = com.codegram.android.data.GeneratedImageExtractor
        val userMsg = ChatMessage("u1", "c1", "user", "Draw a neon coastal sports car at dusk")

        // IDLE when no image tool step exists
        val emptyAssistant = ChatMessage("a1", "c1", "assistant", "")
        val idle = ext.resolveLiveImageState(emptyAssistant, isStreaming = true)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.IDLE, idle.phase)
        assertFalse(idle.showPlaceholder)

        // PREPARING when real image tool starts
        val preparingMsg = emptyAssistant.copy(
            toolSteps = listOf(ToolStep("t1", "Starting generate_image", StepStatus.RUNNING, kind = "other"))
        )
        val preparing = ext.resolveLiveImageState(preparingMsg, isStreaming = true)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.PREPARING, preparing.phase)
        assertTrue(preparing.showPlaceholder)
        assertEquals("Preparing request\u2026", preparing.statusText)

        // GENERATING driven strictly by real thought heading
        val genThoughtMsg = preparingMsg.copy(
            currentThoughtHeading = "Composing coastal reflections",
            toolSteps = listOf(ToolStep("t1", "generate_image", StepStatus.RUNNING))
        )
        val generating = ext.resolveLiveImageState(genThoughtMsg, isStreaming = true)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.GENERATING, generating.phase)
        assertEquals("Composing coastal reflections", generating.statusText)
        assertTrue(generating.showPlaceholder)

        // SAVING when real tool reports saving/writing
        val savingMsg = genThoughtMsg.copy(
            toolSteps = listOf(ToolStep("t1", "generate_image", StepStatus.RUNNING, detail = "Saving image to disk"))
        )
        val saving = ext.resolveLiveImageState(savingMsg, isStreaming = true)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.SAVING, saving.phase)
        assertEquals("Saving image\u2026", saving.statusText)
        assertTrue(saving.showPlaceholder)

        // READY hides live status line & shimmer placeholder immediately
        val readyMsg = savingMsg.copy(
            attachments = listOf(com.codegram.android.data.ChatAttachment("img1", "car.png", "/root/car.png", true, 1234L, "/files/generated_images/car.png"))
        )
        val ready = ext.resolveLiveImageState(readyMsg, isStreaming = true)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.READY, ready.phase)
        assertFalse(ready.showPlaceholder)
        assertFalse(ready.showErrorOrCancelled)

        // ERROR immediately clears shimmer and exposes real error message
        val errMsg = emptyAssistant.copy(
            toolSteps = listOf(ToolStep("t1", "generate_image", StepStatus.ERROR, output = "Rate limit reached"))
        )
        val err = ext.resolveLiveImageState(errMsg, isStreaming = false)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.ERROR, err.phase)
        assertFalse(err.showPlaceholder)
        assertTrue(err.showErrorOrCancelled)
        assertEquals("Rate limit reached", err.errorMessage)

        // CANCELLED immediately clears shimmer
        val stopMsg = emptyAssistant.copy(
            toolSteps = listOf(ToolStep("t1", "generate_image", StepStatus.STOPPED))
        )
        val stopped = ext.resolveLiveImageState(stopMsg, isStreaming = false)
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.CANCELLED, stopped.phase)
        assertFalse(stopped.showPlaceholder)
        assertTrue(stopped.showErrorOrCancelled)

        // Regenerate / Retry resolves the exact preceding user prompt
        assertEquals(
            "Draw a neon coastal sports car at dusk",
            ext.findPromptForRegenerate(listOf(userMsg, errMsg), errMsg)
        )
        assertEquals(
            "Draw a neon coastal sports car at dusk",
            ext.findPromptForRegenerate(listOf(userMsg, readyMsg), readyMsg)
        )
        assertEquals("", ext.findPromptForRegenerate(listOf(errMsg), errMsg))
    }

    @Test
    fun geminiImageIntent_englishHinglishZeroMsPlaceholderAndViewerInsets() {
        val ext = com.codegram.android.data.GeneratedImageExtractor

        // English + Hindi/Hinglish image generation intent detection
        assertTrue(ext.isImageGenerationIntent("create an image of a futuristic city"))
        assertTrue(ext.isImageGenerationIntent("Generate a portrait of a mountain climber"))
        assertTrue(ext.isImageGenerationIntent("draw a minimal logo for CodeGram"))
        assertTrue(ext.isImageGenerationIntent("make a dark AMOLED wallpaper"))
        assertTrue(ext.isImageGenerationIntent("image generate karo coastal sports car ka"))
        assertTrue(ext.isImageGenerationIntent("ek mast photo banao sunset beach ki"))
        assertTrue(ext.isImageGenerationIntent("tasveer bana do pahad ke upar"))
        assertTrue(ext.isImageGenerationIntent("banao ek cool wallpaper"))

        // Coding prompts must NOT falsely trigger the image placeholder
        assertFalse(ext.isImageGenerationIntent("create an image loader class in Kotlin"))
        assertFalse(ext.isImageGenerationIntent("fix ImageView logo bug in MainActivity"))
        assertFalse(ext.isImageGenerationIntent("generate image url endpoint in python"))
        assertFalse(ext.isImageGenerationIntent("hello how are you"))

        // 0ms instant placeholder BEFORE any tool_use event arrives
        val emptyAssistant = ChatMessage("a0", "c1", "assistant", "")
        val instant = ext.resolveLiveImageState(emptyAssistant, isStreaming = true, userPrompt = "photo banao sunset ki")
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.PREPARING, instant.phase)
        assertTrue(instant.showPlaceholder)

        // Clean text-only fallback: if CLI replies with prose instead of generating an image, hide placeholder smoothly
        val textOnly = emptyAssistant.copy(content = "Sure! Here is a description instead.")
        val fallback = ext.resolveLiveImageState(textOnly, isStreaming = true, userPrompt = "photo banao sunset ki")
        assertEquals(com.codegram.android.data.GeneratedImageExtractor.ImageGenLifecyclePhase.IDLE, fallback.phase)
        assertFalse(fallback.showPlaceholder)

        // Full-screen viewer bottom clearance: 40dp minimum when Dialog reports 0dp, otherwise inset + 28dp
        assertEquals(40, ext.computeViewerBottomClearanceDp(0))
        assertEquals(52, ext.computeViewerBottomClearanceDp(24))
        assertEquals(76, ext.computeViewerBottomClearanceDp(48))
    }

    @Test
    fun agyAccountInfo_parsesNonSecretEmailAndNeverExposesToken() {
        val raw = """{"token":{"access_token":"secret-value-xyz"},"auth_method":"oauth","unified":true,"id_token_email":"dev@example.com"}"""
        val info = com.codegram.android.data.AgyQuotaParser.parseAccountInfoFromJson(raw)
        assertNotNull(info)
        info!!
        assertTrue(info.isSignedIn)
        assertEquals("dev@example.com", info.email)
        assertEquals("dev@example.com", info.displayTitle)
        assertEquals("D", info.avatarInitial)
        assertTrue(info.displaySubtitle.contains("Google OAuth"))
        assertFalse(info.toString().contains("secret-value-xyz"))

        val signedOut = com.codegram.android.data.AgyAccountInfo()
        assertFalse(signedOut.isSignedIn)
        assertEquals("Not signed in", signedOut.displayTitle)
        assertEquals("", signedOut.avatarInitial)
    }

    @Test
    fun githubDeviceAuth_parsesDeviceCodeAndPollTransitions() {
        val mgr = com.codegram.android.data.GitHubDeviceAuthManager

        // Device code JSON parsing
        val deviceJson = """{"device_code":"dev_123","user_code":"4f8a-9c2e","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""
        val challenge = mgr.parseDeviceCodeJson(deviceJson)
        assertEquals("dev_123", challenge.deviceCode)
        assertEquals("4F8A-9C2E", challenge.userCode)
        assertEquals("https://github.com/login/device", challenge.verificationUri)
        assertEquals(900, challenge.expiresInSec)
        assertEquals(5, challenge.intervalSec)

        // Poll state transitions: authorization_pending -> slow_down (+5s) -> access_token
        val p1 = mgr.parsePollResponse("""{"error":"authorization_pending"}""", currentIntervalSec = 5)
        assertEquals(com.codegram.android.data.GitHubPollResult.Pending, p1)

        val p2 = mgr.parsePollResponse("""{"error":"slow_down"}""", currentIntervalSec = 5)
        assertTrue(p2 is com.codegram.android.data.GitHubPollResult.SlowDown)
        assertEquals(10, (p2 as com.codegram.android.data.GitHubPollResult.SlowDown).nextIntervalSec)

        val p2b = mgr.parsePollResponse("""{"error":"slow_down","interval":20}""", currentIntervalSec = 10)
        assertEquals(20, (p2b as com.codegram.android.data.GitHubPollResult.SlowDown).nextIntervalSec)

        val p3 = mgr.parsePollResponse("""{"access_token":"gho_sample_token","token_type":"bearer","scope":"repo"}""", currentIntervalSec = 10)
        assertTrue(p3 is com.codegram.android.data.GitHubPollResult.Authorized)
        assertEquals("gho_sample_token", (p3 as com.codegram.android.data.GitHubPollResult.Authorized).accessToken)

        // Terminal error states
        assertEquals(
            com.codegram.android.data.GitHubPollResult.Expired,
            mgr.parsePollResponse("""{"error":"expired_token"}""", currentIntervalSec = 5)
        )
        assertEquals(
            com.codegram.android.data.GitHubPollResult.Denied,
            mgr.parsePollResponse("""{"error":"access_denied"}""", currentIntervalSec = 5)
        )
        val failed = mgr.parsePollResponse("""{"error":"bad_verification_code","error_description":"Incorrect device code."}""", currentIntervalSec = 5)
        assertTrue(failed is com.codegram.android.data.GitHubPollResult.Failed)
        assertEquals("Incorrect device code.", (failed as com.codegram.android.data.GitHubPollResult.Failed).message)

        // Profile parsing + /user/emails fallback + serialization round-trip
        val userNoEmail = mgr.parseUserProfileJson(
            """{"login":"octodev","name":"Octo Dev","email":null,"avatar_url":"https://avatars.githubusercontent.com/u/1?v=4"}"""
        )
        assertEquals("octodev", userNoEmail.login)
        assertEquals("Octo Dev", userNoEmail.displayName)
        assertEquals("@octodev", userNoEmail.handle)
        assertEquals("", userNoEmail.email)

        val primaryEmail = mgr.parsePrimaryEmailJson(
            """[{"email":"alt@example.com","primary":false,"verified":true},{"email":"main@example.com","primary":true,"verified":true}]"""
        )
        assertEquals("main@example.com", primaryEmail)
        val hydrated = userNoEmail.copy(email = primaryEmail)
        val roundTripped = com.codegram.android.data.GitHubProfile.deserialize(hydrated.serialize())
        assertEquals(hydrated, roundTripped)

        // Countdown formatter
        assertEquals("15:00", mgr.formatCountdown(900))
        assertEquals("0:09", mgr.formatCountdown(9))
        assertEquals("0:00", mgr.formatCountdown(-3))
    }

    @Test
    fun githubDeviceAuth_gitCredentialsSyncAndWipe() {
        val mgr = com.codegram.android.data.GitHubDeviceAuthManager
        val tmpRoot = java.nio.file.Files.createTempDirectory("cg_gh_sync_test").toFile()
        try {
            val rootHome = File(tmpRoot, "root").apply { mkdirs() }
            val unrelatedFile = File(rootHome, "keep.txt").apply { writeText("keep") }
            val existingCfg = """
                [core]
                	autocrlf = input
                [user]
                	name = Old Name
                	email = old@example.com
                [alias]
                	st = status
            """.trimIndent() + "\n"
            File(rootHome, ".gitconfig").writeText(existingCfg)

            val profile = com.codegram.android.data.GitHubProfile(
                login = "coder",
                name = "Coder Name",
                email = "coder@example.com"
            )
            assertTrue(mgr.syncCredentialsToPRoot(tmpRoot, "gho_test_12345", profile))

            val credsFile = File(rootHome, ".git-credentials")
            assertTrue(credsFile.isFile)
            assertEquals("https://x-access-token:gho_test_12345@github.com\n", credsFile.readText())

            val cfgText = File(rootHome, ".gitconfig").readText()
            assertTrue(cfgText.contains("[core]"))
            assertTrue(cfgText.contains("[alias]"))
            assertTrue(cfgText.contains("helper = store"))
            assertTrue(cfgText.contains("name = Coder Name"))
            assertTrue(cfgText.contains("email = coder@example.com"))
            assertFalse(cfgText.contains("Old Name"))

            // Wipe removes ONLY .git-credentials
            assertTrue(mgr.wipeCredentialsFromPRoot(tmpRoot))
            assertFalse(credsFile.exists())
            assertTrue(unrelatedFile.exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun githubDeviceAuth_securityAndConfigWiring() {
        val gradleFile = File("build.gradle.kts").takeIf { it.exists() } ?: File("app/build.gradle.kts")
        val gradleSrc = gradleFile.readText()
        assertTrue(gradleSrc.contains("GITHUB_OAUTH_CLIENT_ID"))
        assertTrue(gradleSrc.contains("Ov23linfrrBmcK9iivW5"))

        val settingsStoreSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsStoreSrc.contains("TokenCipher.encrypt"))
        assertTrue(settingsStoreSrc.contains("TokenCipher.decrypt"))
        assertTrue(settingsStoreSrc.contains("fun clearGitHubAuthOnly()"))

        val gitCiSrc = resolveSource("com/codegram/android/ui/chat/GitCiAndMcpSheets.kt").readText()
        assertTrue(gitCiSrc.contains("GitHubAuthCard("))

        val settingsScreenSrc = resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText()
        assertTrue(settingsScreenSrc.contains("GitHubAuthCard("))

        val cardSrc = resolveSource("com/codegram/android/ui/components/GitHubAuthCard.kt").readText()
        assertTrue(cardSrc.contains("Copy Code & Open GitHub"))
        assertTrue(cardSrc.contains("Sign in with Personal Access Token"))
        assertTrue(cardSrc.contains("Disconnect"))
        assertFalse(cardSrc.contains("android.util.Log"))
    }

    @Test
    fun doubleBackExitController_windowAndTripleTapEdgeCases() {
        var nowMs = 1_000L
        val controller = com.codegram.android.navigation.DoubleBackExitController(
            windowMs = 2_000L,
            clock = { nowMs }
        )

        // 1st press warns
        assertEquals(
            com.codegram.android.navigation.BackExitDecision.ShouldWarn,
            controller.onBackPressed()
        )
        // 2nd press within 1999ms exits
        nowMs = 2_999L
        assertEquals(
            com.codegram.android.navigation.BackExitDecision.ShouldExit,
            controller.onBackPressed()
        )

        // Exact 2000ms boundary exits
        nowMs = 5_000L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())
        nowMs = 7_000L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldExit, controller.onBackPressed())

        // 2nd press at 2001ms warns again (window expired and reset)
        nowMs = 10_000L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())
        nowMs = 12_001L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())
        // Next press within 2000ms of the reset timestamp exits
        nowMs = 13_500L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldExit, controller.onBackPressed())

        // Rapid triple-tap: Warn -> Exit (resets state) -> Warn
        nowMs = 20_000L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())
        nowMs = 20_150L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldExit, controller.onBackPressed())
        nowMs = 20_300L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())

        // Explicit reset clears pending press
        controller.reset()
        nowMs = 20_400L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())

        // Backward clock jump starts fresh
        nowMs = 1_000L
        assertEquals(com.codegram.android.navigation.BackExitDecision.ShouldWarn, controller.onBackPressed())
    }

    @Test
    fun backNavigationResolver_andPredictiveBackWiring() {
        val r = com.codegram.android.navigation.BackNavigationResolver
        // Roots return null (double-back-to-exit)
        assertNull(r.resolveParentScreen(AppScreen.MAIN_CHAT))
        assertNull(r.resolveParentScreen(AppScreen.ONBOARDING_WELCOME))

        // Settings children return to SETTINGS
        listOf(
            AppScreen.SETTINGS_USAGE,
            AppScreen.SETTINGS_PLUGINS,
            AppScreen.SETTINGS_APPEARANCE,
            AppScreen.SETTINGS_SECURITY,
            AppScreen.AGENTS_MANAGER,
            AppScreen.PERMISSIONS
        ).forEach { screen ->
            assertEquals("Expected SETTINGS parent for $screen", AppScreen.SETTINGS, r.resolveParentScreen(screen))
        }

        // Top-level workspace & drawer screens return to MAIN_CHAT
        listOf(
            AppScreen.FILES,
            AppScreen.TERMINAL,
            AppScreen.GIT,
            AppScreen.PREVIEW,
            AppScreen.SETTINGS,
            AppScreen.GITHUB_BUILDER,
            AppScreen.MCP_PLUGINS
        ).forEach { screen ->
            assertEquals("Expected MAIN_CHAT parent for $screen", AppScreen.MAIN_CHAT, r.resolveParentScreen(screen))
        }

        // Onboarding chain
        assertEquals(AppScreen.ONBOARDING_WELCOME, r.resolveParentScreen(AppScreen.ONBOARDING_BASE_SETUP))
        assertEquals(AppScreen.ONBOARDING_BASE_SETUP, r.resolveParentScreen(AppScreen.ONBOARDING_AGENT_PICKER))
        assertEquals(AppScreen.ONBOARDING_AGENT_PICKER, r.resolveParentScreen(AppScreen.ONBOARDING_SIGN_IN))

        // Predictive back & BackHandler priority wiring
        val manifestFile = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue(manifestFile.readText().contains("android:enableOnBackInvokedCallback=\"true\""))

        val mainSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("DoubleBackExitController"))
        assertTrue(mainSrc.contains("BackNavigationResolver"))
        assertTrue(mainSrc.contains("finish()"))
        assertFalse(mainSrc.contains("moveTaskToBack("))
        assertTrue(mainSrc.contains("BackHandler(enabled = isMenuOpen)"))
        assertTrue(mainSrc.contains("viewModel.closeReviewChanges()"))
        assertTrue(mainSrc.contains("viewModel.closeFullFileViewer()"))

        val drawerSrc = resolveSource("com/codegram/android/ui/drawer/NavigationDrawerContent.kt").readText()
        assertTrue(drawerSrc.contains("BackHandler(enabled = menuState.searchOpen)"))

        val filesSrc = resolveSource("com/codegram/android/ui/workspace/FilesEditorScreen.kt").readText()
        assertTrue(filesSrc.contains("BackHandler(enabled = openFilePath != null)"))
        assertTrue(filesSrc.contains("BackHandler(enabled = showSearchPanel && openFilePath == null)"))
    }

    @Test
    fun sessionExecutionManager_parallelChatsDetachAndTargetedStop() = kotlinx.coroutines.runBlocking {
        val dbMessages = java.util.concurrent.ConcurrentHashMap<String, MutableList<ChatMessage>>()
        val activeCounts = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val finishedList = java.util.Collections.synchronizedList(mutableListOf<Triple<String, Boolean, Boolean>>())

        val persistence = object : com.codegram.android.pty.SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {
                dbMessages.putIfAbsent(conv.id, java.util.Collections.synchronizedList(mutableListOf()))
            }
            override suspend fun upsertMessage(message: ChatMessage) {
                val list = dbMessages.getOrPut(message.conversationId) { java.util.Collections.synchronizedList(mutableListOf()) }
                synchronized(list) {
                    val idx = list.indexOfFirst { it.id == message.id }
                    if (idx >= 0) list[idx] = message else list += message
                }
            }
            override suspend fun listMessages(chatId: String): List<ChatMessage> =
                dbMessages[chatId]?.let { synchronized(it) { it.toList() } } ?: emptyList()
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) = Unit
            override suspend fun recordUsage(chatId: String, event: com.codegram.android.pty.AgentEvent.Usage) = Unit
        }

        val gateA = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gateB = kotlinx.coroutines.CompletableDeferred<Unit>()
        val startedA = kotlinx.coroutines.CompletableDeferred<Unit>()
        val startedB = kotlinx.coroutines.CompletableDeferred<Unit>()
        val stoppedChats = java.util.Collections.synchronizedList(mutableListOf<String>())

        val runner = object : com.codegram.android.pty.SessionTurnRunner {
            override suspend fun runTurn(
                handle: com.codegram.android.pty.ActiveSessionHandle,
                request: com.codegram.android.pty.SessionTurnRequest,
                onEvent: suspend (com.codegram.android.pty.AgentEvent) -> Unit
            ) {
                onEvent(com.codegram.android.pty.AgentEvent.Token("Hello from ${handle.chatId}"))
                if (handle.chatId == "chat-A") {
                    startedA.complete(Unit)
                    gateA.await()
                } else {
                    startedB.complete(Unit)
                    gateB.await()
                }
                onEvent(com.codegram.android.pty.AgentEvent.Done("t-${handle.chatId}", ""))
            }
            override fun stop(chatId: String) {
                stoppedChats += chatId
                if (chatId == "chat-A") gateA.cancel()
            }
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        }

        val callbacks = object : com.codegram.android.pty.SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {
                activeCounts += activeCount
            }
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {
                finishedList += Triple(chatId, isError, wasStopped)
            }
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) = Unit
            override fun onToast(message: String) = Unit
        }

        val mgr = com.codegram.android.pty.SessionExecutionManager(
            persistence = persistence,
            turnRunner = runner,
            callbacks = callbacks,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            persistDebounceMs = 0L
        )

        mgr.startSession(
            com.codegram.android.pty.SessionTurnRequest("chat-A", "Build A", AgentId.AGY, "/root/w", promptText = "A", visibleUserText = "A"),
            isExistingConversation = false
        )
        mgr.startSession(
            com.codegram.android.pty.SessionTurnRequest("chat-B", "Build B", AgentId.AGY, "/root/w", promptText = "B", visibleUserText = "B"),
            isExistingConversation = false
        )

        startedA.await()
        startedB.await()
        assertEquals(setOf("chat-A", "chat-B"), mgr.runningChatIds.value)

        // Detach/re-attach returns live messages for chat-A without cancelling either chat
        val reopenedA = mgr.loadMessagesForChat("chat-A")
        assertTrue(reopenedA.any { it.role == "user" && it.content == "A" })
        assertTrue(reopenedA.any { it.role == "assistant" && it.content.contains("Hello from chat-A") })
        assertTrue(mgr.isRunning("chat-A"))
        assertTrue(mgr.isRunning("chat-B"))

        // Stop ONLY chat-A; chat-B must continue running
        mgr.stopSession("chat-A")
        mgr.getHandle("chat-A")?.job?.join()
        kotlinx.coroutines.delay(50)
        assertEquals(listOf("chat-A"), stoppedChats)
        assertFalse(mgr.isRunning("chat-A"))
        assertTrue(mgr.isRunning("chat-B"))

        // Now complete chat-B
        gateB.complete(Unit)
        mgr.getHandle("chat-B")?.job?.join()
        kotlinx.coroutines.delay(50)
        assertTrue(mgr.runningChatIds.value.isEmpty())
        assertEquals(0, activeCounts.last())
        assertTrue(finishedList.any { it.first == "chat-A" && it.third }) // wasStopped=true
        assertTrue(finishedList.any { it.first == "chat-B" && !it.second && !it.third }) // clean finish
    }

    @Test
    fun sessionExecutionManager_incrementalPersistenceAcrossReopen() = kotlinx.coroutines.runBlocking {
        val dbMessages = java.util.concurrent.ConcurrentHashMap<String, MutableList<ChatMessage>>()
        val midTurnCheckDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        var persistedUserBeforeFinish = false
        var persistedStreamBeforeFinish = false

        val persistence = object : com.codegram.android.pty.SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {
                dbMessages.putIfAbsent(conv.id, java.util.Collections.synchronizedList(mutableListOf()))
            }
            override suspend fun upsertMessage(message: ChatMessage) {
                val list = dbMessages.getOrPut(message.conversationId) { java.util.Collections.synchronizedList(mutableListOf()) }
                synchronized(list) {
                    val idx = list.indexOfFirst { it.id == message.id }
                    if (idx >= 0) list[idx] = message else list += message
                }
            }
            override suspend fun listMessages(chatId: String): List<ChatMessage> =
                dbMessages[chatId]?.let { synchronized(it) { it.toList() } } ?: emptyList()
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) = Unit
            override suspend fun recordUsage(chatId: String, event: com.codegram.android.pty.AgentEvent.Usage) = Unit
        }

        val mgr = com.codegram.android.pty.SessionExecutionManager(
            persistence = persistence,
            turnRunner = object : com.codegram.android.pty.SessionTurnRunner {
                override suspend fun runTurn(
                    handle: com.codegram.android.pty.ActiveSessionHandle,
                    request: com.codegram.android.pty.SessionTurnRequest,
                    onEvent: suspend (com.codegram.android.pty.AgentEvent) -> Unit
                ) {
                    // User row must already be persisted BEFORE first event
                    persistedUserBeforeFinish = persistence.listMessages(handle.chatId).any { it.role == "user" && it.content == "Ship feature" }
                    onEvent(com.codegram.android.pty.AgentEvent.Token("Working on feature..."))
                    onEvent(
                        com.codegram.android.pty.AgentEvent.ToolEnd(
                            callId = "tc-1",
                            tool = "run_command",
                            summary = "git status",
                            status = StepStatus.DONE
                        )
                    )
                    kotlinx.coroutines.delay(40)
                    persistedStreamBeforeFinish = persistence.listMessages(handle.chatId).any {
                        it.role == "assistant" && it.content.contains("Working on feature") && it.toolSteps.isNotEmpty()
                    }
                    midTurnCheckDone.complete(Unit)
                    onEvent(com.codegram.android.pty.AgentEvent.Done("t1", "ref1"))
                }
                override fun stop(chatId: String) = Unit
                override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
            },
            callbacks = object : com.codegram.android.pty.SessionLifecycleCallbacks {
                override fun onActiveCountChanged(activeCount: Int, latestTitle: String) = Unit
                override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) = Unit
                override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) = Unit
                override fun onToast(message: String) = Unit
            },
            persistDebounceMs = 0L
        )

        val h = mgr.startSession(
            com.codegram.android.pty.SessionTurnRequest("c-persist", "Feature", AgentId.AGY, "/root/w", promptText = "Ship feature", visibleUserText = "Ship feature"),
            isExistingConversation = false
        )
        midTurnCheckDone.await()
        h.job?.join()
        assertTrue(persistedUserBeforeFinish)
        assertTrue(persistedStreamBeforeFinish)
        val reloaded = mgr.loadMessagesForChat("c-persist")
        assertEquals(2, reloaded.size)
        assertEquals("ref1", reloaded.last().shadowGitRef)
    }

    @Test
    fun chatWorkspaceAutomation_isolatedPathsAndCloudCiContext() {
        val auto = com.codegram.android.runtime.ChatWorkspaceAutomation
        val p1 = auto.resolveChatWorkspaceGuestPath("/root", "chat-1", "firstcompile-ai/CodeGram")
        val p2 = auto.resolveChatWorkspaceGuestPath("/root", "chat-2", "firstcompile-ai/CodeGram")
        assertEquals("/root/workspaces/chat-1/CodeGram", p1)
        assertEquals("/root/workspaces/chat-2/CodeGram", p2)
        assertNotEquals(p1, p2)

        val cloneCmd = auto.buildCloneOrPullCommand(p1, "firstcompile-ai/CodeGram")
        assertTrue(cloneCmd.contains("git clone \"https://github.com/firstcompile-ai/CodeGram.git\" \"$p1\""))
        assertTrue(cloneCmd.contains("fetch --all --prune"))

        assertFalse(auto.isSignedReleaseRequested("fix the login screen and build apk"))
        assertTrue(auto.isSignedReleaseRequested("create a signed release apk and publish github release"))

        val ctx = auto.buildCloudCiContextBlock("firstcompile-ai/CodeGram", p1, "main", wantsSignedRelease = false)
        assertTrue(ctx.contains("firstcompile-ai/CodeGram"))
        assertTrue(ctx.contains(p1))
        assertTrue(ctx.contains("GitHub Actions"))
        assertTrue(ctx.contains("ZERO heavy local Gradle"))
    }

    @Test
    fun githubCiAutomation_apkNamingArtifactPickAndContinuousAutoFixLoop() = kotlinx.coroutines.runBlocking {
        val ci = com.codegram.android.data.GitHubCiAutomation
        assertEquals("CodeGram-debug-42.apk", ci.buildApkFileName("firstcompile-ai/CodeGram", "debug", 42))
        assertEquals("My-App-release-7.apk", ci.buildApkFileName("user/My-App.git", "release", 7))
        assertEquals("Download/CodeGram/apks", ci.buildDownloadsRelativePath())
        assertEquals("Downloads/CodeGram/apks/CodeGram-debug-42.apk", ci.buildDownloadsDisplayPath("CodeGram-debug-42.apk"))
        assertEquals("14.3 MB", ci.formatFileSize(14_994_637L))

        val artifacts = listOf(
            com.codegram.android.data.CiArtifact(1L, "old-debug-apk", 100L, "https://x/1", expired = true),
            com.codegram.android.data.CiArtifact(2L, "app-debug-apk", 200L, "https://x/2", expired = false),
            com.codegram.android.data.CiArtifact(3L, "app-release-apk", 300L, "https://x/3", expired = false)
        )
        assertEquals(2L, ci.pickBestApkArtifact(artifacts, wantsRelease = false)?.id)
        assertEquals(3L, ci.pickBestApkArtifact(artifacts, wantsRelease = true)?.id)

        // Simulate Failure #1 -> auto-fix #1 -> Failure #2 -> auto-fix #2 -> GREEN #3 (downloads APK)
        val runsQueue = ArrayDeque(
            listOf(
                com.codegram.android.data.WorkflowRunDetail(101, 1, "CI", "completed", "failure", "sha1", "main", "https://gh/1"),
                com.codegram.android.data.WorkflowRunDetail(102, 2, "CI", "completed", "failure", "sha2", "main", "https://gh/2"),
                com.codegram.android.data.WorkflowRunDetail(103, 3, "CI", "completed", "success", "sha3", "main", "https://gh/3")
            )
        )
        var downloadedCount = 0
        val fakeClient = object : com.codegram.android.data.CiAutomationClient {
            override suspend fun fetchLatestRun(repoSlug: String, branch: String, afterSha: String) =
                runsQueue.removeFirstOrNull()
            override suspend fun fetchFailedLog(repoSlug: String, runId: Long) =
                "e: compiler error in run $runId"
            override suspend fun downloadApk(repoSlug: String, run: com.codegram.android.data.WorkflowRunDetail, wantsRelease: Boolean): Result<com.codegram.android.data.DownloadedApkResult> {
                downloadedCount += 1
                val name = ci.buildApkFileName(repoSlug, "debug", run.runNumber)
                return Result.success(
                    com.codegram.android.data.DownloadedApkResult(
                        displayName = name,
                        relativePath = ci.buildDownloadsDisplayPath(name),
                        sizeBytes = 15_000_000L,
                        sourceUrl = run.htmlUrl,
                        runNumber = run.runNumber,
                        buildType = "debug"
                    )
                )
            }
        }
        val fixPrompts = mutableListOf<String>()
        val outcome = ci.runContinuousCiAutoFixLoop(
            repoSlug = "firstcompile-ai/CodeGram",
            branch = "main",
            initialSha = "sha1",
            wantsRelease = false,
            client = fakeClient,
            pollIntervalMs = 1L,
            onStatus = {},
            runFixTurn = { prompt, attempt ->
                fixPrompts += prompt
                "sha${attempt + 1}"
            },
            isStopped = { false }
        )
        assertTrue(outcome is com.codegram.android.data.CiLoopOutcome.Green)
        val green = outcome as com.codegram.android.data.CiLoopOutcome.Green
        assertEquals(3, green.attempts)
        assertEquals(1, downloadedCount)
        assertEquals("Downloads/CodeGram/apks/CodeGram-debug-3.apk", green.downloadedApk?.relativePath)
        assertEquals(2, fixPrompts.size)
        assertTrue(fixPrompts[0].contains("compiler error in run 101"))

        // Verify Stop immediately exits the loop
        val stoppedOutcome = ci.runContinuousCiAutoFixLoop(
            repoSlug = "firstcompile-ai/CodeGram",
            branch = "main",
            initialSha = "sha1",
            wantsRelease = false,
            client = fakeClient,
            pollIntervalMs = 1L,
            onStatus = {},
            runFixTurn = { _, _ -> null },
            isStopped = { true }
        )
        assertTrue(stoppedOutcome is com.codegram.android.data.CiLoopOutcome.Stopped)
    }

    @Test
    fun turnActivityAnimations_elapsedFormatterAndWiring() {
        assertEquals("0.0s", com.codegram.android.ui.chat.formatLiveElapsedTenths(0L))
        assertEquals("0.1s", com.codegram.android.ui.chat.formatLiveElapsedTenths(120L))
        assertEquals("1.4s", com.codegram.android.ui.chat.formatLiveElapsedTenths(1_420L))
        assertEquals("12.8s", com.codegram.android.ui.chat.formatLiveElapsedTenths(12_840L))

        val sheetSrc = resolveSource("com/codegram/android/ui/chat/Phase3SheetsAndViewers.kt").readText()
        assertTrue(sheetSrc.contains("rememberInfiniteTransition"))
        assertTrue(sheetSrc.contains("drawArc("))
        assertTrue(sheetSrc.contains("formatLiveElapsedTenths("))
        assertTrue(sheetSrc.contains("animateColorAsState("))
        assertTrue(sheetSrc.contains("animateScrollTo("))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("rotationZ = sparkleRotation"))
        assertTrue(chatSrc.contains("translationY = wave1"))
        assertTrue(chatSrc.contains("Building\\u2026"))
    }

    @Test
    fun liveThoughtPreview_parsingHeadingsHiddenAutoCollapseAndPersistence() {
        // 1. Parse real thought_delta and thought_done NDJSON events
        val deltaEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"thought_delta","text":"**Checking Gradle error**\nReading log...","heading":"Checking Gradle error","elapsed_ms":1400,"timestamp_ms":1700000001400}"""
        )
        assertTrue(deltaEv is com.codegram.android.pty.AgentEvent.ThoughtDelta)
        val td = deltaEv as com.codegram.android.pty.AgentEvent.ThoughtDelta
        assertTrue(td.text.contains("Checking Gradle error"))
        assertEquals("Checking Gradle error", td.heading)
        assertEquals(1400L, td.elapsedMs)
        assertEquals(1700000001400L, td.timestampMs)

        val doneEv = com.codegram.android.pty.StdioAgentBridge.parseEventLine(
            """{"type":"thought_done","duration_ms":2800,"timestamp_ms":1700000002800}"""
        )
        assertTrue(doneEv is com.codegram.android.pty.AgentEvent.ThoughtDone)
        assertEquals(2800L, (doneEv as com.codegram.android.pty.AgentEvent.ThoughtDone).durationMs)

        // 2. Real Markdown bold heading extraction (fallback to Thinking)
        val logic = com.codegram.android.data.ThoughtDisplayLogic
        assertEquals(
            "Checking Gradle error",
            logic.resolveHeaderLabel("First line\n**Checking Gradle error**\nDetails", "")
        )
        assertEquals("Thinking", logic.resolveHeaderLabel("Plain thought without heading", ""))

        // 3. Zero thoughts emitted -> HIDDEN (never renders fake/empty box)
        assertEquals(
            com.codegram.android.data.ThoughtDisplayMode.HIDDEN,
            logic.resolveMode(thoughtsText = "", answerContent = "", isStreaming = true)
        )
        assertEquals(
            com.codegram.android.data.ThoughtDisplayMode.HIDDEN,
            logic.resolveMode(thoughtsText = "   ", answerContent = "Hi!", isStreaming = false)
        )

        // 4. Live preview while streaming without answer -> auto-collapse when answer starts / finishes
        assertEquals(
            com.codegram.android.data.ThoughtDisplayMode.LIVE_PREVIEW,
            logic.resolveMode(thoughtsText = "Analyzing...", answerContent = "", isStreaming = true)
        )
        assertEquals(
            com.codegram.android.data.ThoughtDisplayMode.COLLAPSED,
            logic.resolveMode(thoughtsText = "Analyzing...", answerContent = "Here is the fix:", isStreaming = true)
        )
        assertEquals(
            com.codegram.android.data.ThoughtDisplayMode.COLLAPSED,
            logic.resolveMode(thoughtsText = "Analyzing...", answerContent = "Done.", isStreaming = false)
        )

        assertEquals("2.8s", logic.formatLiveTimer(2_800L))
        assertEquals("Thought for 3s", logic.formatThoughtToggleLabel(3_400L))
        assertEquals("Thought for 1m 12s", logic.formatThoughtToggleLabel(72_000L))

        // 5. SQLite columns & Python/UI wiring verification
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("put(\"thoughts_text\", msg.thoughtsText)"))
        assertTrue(dbSrc.contains("put(\"thought_heading\", msg.currentThoughtHeading)"))
        assertTrue(dbSrc.contains("put(\"thinking_duration_ms\", msg.thinkingDurationMs)"))

        val acpSrc = (File("src/main/assets/runtime/agy_acp_client.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agy_acp_client.py")).readText()
        assertTrue(acpSrc.contains("\"type\": \"thought_done\""))
        assertTrue(acpSrc.contains("\"timestamp_ms\""))

        val runnerSrc = (File("src/main/assets/runtime/agent_stdio_runner.py").takeIf { it.exists() }
            ?: File("app/src/main/assets/runtime/agent_stdio_runner.py")).readText()
        assertTrue(runnerSrc.contains("def _finalize_thought("))
        assertTrue(runnerSrc.contains("\"type\": \"thought_done\""))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("private fun LiveThoughtPreviewCard("))
        assertTrue(chatSrc.contains("heightIn(max = 36.dp)"))
        assertTrue(chatSrc.contains("Brush.verticalGradient("))
    }

    @Test
    fun interviewEngine_parseWizardProgressionSkipAndLockedCard() {
        val parser = com.codegram.android.data.InterviewParser
        val rawAssistant = """
            Let me gather a few quick details first.
            ```codegram-interview
            {
              "project_type": "android_app",
              "title": "Expense Tracker App",
              "language": "hinglish",
              "questions": [
                {"id": "q1", "text": "Kaunsa theme pasand hai?", "options": ["OLED Dark", "Light", "Both"], "multi_select": false},
                {"id": "q2", "text": "Kaunsa theme pasand hai?", "options": ["Duplicate"], "multi_select": false},
                {"id": "q3", "text": "Kaunse features chahiye?", "options": ["Charts", "CSV Export", "Budget Alert"], "multi_select": true}
              ]
            }
            ```
        """.trimIndent()

        val (spec, cleaned) = parser.extractInterviewBlock(rawAssistant)
        assertNotNull(spec)
        spec!!
        assertFalse(cleaned.contains("codegram-interview"))
        assertEquals("android_app", spec.projectType)
        assertEquals("hinglish", spec.language)
        // Duplicate question removed automatically
        assertEquals(2, spec.questions.size)

        // Adaptive wizard forward progression (no Back button)
        var wizard = com.codegram.android.data.InterviewWizardState(spec = spec, originalPrompt = "expense app banao")
        assertEquals("1 / 2", wizard.progressLabel)
        assertFalse(wizard.completed)
        wizard = wizard.submitCurrentAnswer(listOf("OLED Dark"), "")
        assertEquals("2 / 2", wizard.progressLabel)
        assertTrue(wizard.isLastQuestion)
        wizard = wizard.submitCurrentAnswer(listOf("Charts", "CSV Export"), "Monthly reminder")
        assertTrue(wizard.completed)
        assertFalse(wizard.skipped)

        // Locked Requirements Card + kickoff prompt with checklist instructions
        val lockedMd = parser.buildLockedRequirementsMarkdown(spec, wizard.answers, wizard.skipped)
        assertTrue(lockedMd.startsWith(parser.LOCKED_CARD_MARKER))
        assertTrue(lockedMd.contains("OLED Dark"))
        assertTrue(lockedMd.contains("Charts, CSV Export, Monthly reminder"))

        val kickoff = parser.buildKickoffPrompt("expense app banao", spec, wizard.answers, wizard.skipped)
        assertTrue(kickoff.contains("Do NOT emit another `codegram-interview` block"))
        assertTrue(kickoff.contains("Downloads/CodeGram/apks/"))
        assertTrue(kickoff.contains("| Test | Steps | Expected PASS |"))

        // Skip & Build Now completes immediately
        val skipped = com.codegram.android.data.InterviewWizardState(spec = spec).skipAndBuildNow()
        assertTrue(skipped.completed)
        assertTrue(skipped.skipped)

        // Auto-trigger skips simple greetings and fires on complex app/doc requests
        assertFalse(parser.shouldInjectInterviewGuidance("hi"))
        assertTrue(parser.shouldInjectInterviewGuidance("create an Android app for habit tracking"))
        assertTrue(parser.shouldInjectInterviewGuidance("ek master prompt likho YouTube script ke liye"))
    }

    @Test
    fun deliverableManager_routingExtractionDedupAndStickyService() {
        val dm = com.codegram.android.data.DeliverableManager
        val catApk = dm.classifyCategory("HabitTracker-debug-12.apk")
        val catPrompt = dm.classifyCategory("youtube_master_prompt.md")
        val catPdf = dm.classifyCategory("business_report.pdf")
        val catHtml = dm.classifyCategory("index.html")
        val catZip = dm.classifyCategory("source_bundle.zip")

        assertEquals(com.codegram.android.data.DeliverableCategory.APKS, catApk)
        assertEquals(com.codegram.android.data.DeliverableCategory.PROMPTS, catPrompt)
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, catPdf)
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, catHtml)
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, catZip)

        assertEquals("Downloads/CodeGram/apks/HabitTracker-debug-12.apk", dm.resolveDownloadsDisplayPath("HabitTracker-debug-12.apk", catApk))
        assertEquals("Downloads/CodeGram/prompts/youtube_master_prompt.md", dm.resolveDownloadsDisplayPath("youtube_master_prompt.md", catPrompt))
        assertEquals("Downloads/CodeGram/docs/business_report.pdf", dm.resolveDownloadsDisplayPath("business_report.pdf", catPdf))

        val paths = dm.extractDeliverablePaths(
            "Saved /root/workspace/business_report.pdf and /root/workspace/index.html and /root/workspace/.codegram_shadow/ignored.txt"
        )
        assertEquals(listOf("/root/workspace/business_report.pdf", "/root/workspace/index.html"), paths)

        // Strict deduplication: same file emitted twice -> 1 CardView
        val d1 = com.codegram.android.data.DeliverableFile("1", "report.pdf", "/root/report.pdf", "/h/report.pdf", 2048L, catPdf, "pdf", "Downloads/CodeGram/docs/report.pdf")
        val d2 = com.codegram.android.data.DeliverableFile("2", "report.pdf", "/tmp/report.pdf", "/h/other/report.pdf", 2048L, catPdf, "pdf", "Downloads/CodeGram/docs/report.pdf")
        val d3 = com.codegram.android.data.DeliverableFile("3", "index.html", "/root/index.html", "/h/index.html", 512L, catHtml, "html", "Downloads/CodeGram/docs/index.html", isHtmlPreviewable = true)
        assertEquals(2, dm.deduplicateDeliverables(listOf(d1, d2, d3)).size)

        // App-close-safe START_STICKY lifecycle invariant
        val svcSrc = resolveSource("com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertTrue(svcSrc.contains("return START_STICKY"))
        assertTrue(svcSrc.contains("IMPORTANCE_MIN"))
        assertTrue(svcSrc.contains("override fun onTaskRemoved("))
        assertTrue(svcSrc.contains("hasActiveWorkspaceWork()"))

        val uiSrc = resolveSource("com/codegram/android/ui/chat/InterviewAndDeliverableUi.kt").readText()
        assertTrue(uiSrc.contains("Skip all"))
        assertTrue(uiSrc.contains("Next Question"))
        assertTrue(uiSrc.contains("Confirm & Build"))
        assertTrue(uiSrc.contains("ic_chevron_left"))
        assertTrue(uiSrc.contains("Open Live Preview"))
        assertTrue(uiSrc.contains("fun DeliverableFileCardView("))
    }

    @Test
    fun editorialMarkdown_fileLinksTablesCodeBlocksAndActionStrip() {
        assertEquals(
            "/root/workspace/app/MainActivity.kt",
            MarkdownParser.sanitizeDisplayPath("file:///root/workspace/app/MainActivity.kt#L10-L25")
        )
        assertEquals(
            "MainActivity.kt",
            MarkdownParser.extractFileNameOnly("file:///root/workspace/app/MainActivity.kt#L10-L25")
        )

        val blocks = MarkdownParser.parseBlocks(
            """
            ## Summary
            Updated [MainActivity.kt](file:///root/workspace/MainActivity.kt#L10-L20) and `README.md`.

            > Real verified build output

            ```kotlin
            val ok = true
            ```

            | Test | Status |
            | --- | --- |
            | Unit | PASS |
            """.trimIndent()
        )
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 2 })
        assertTrue(blocks.any { it is MarkdownBlock.Paragraph })
        assertTrue(blocks.any { it is MarkdownBlock.Blockquote })
        assertTrue(blocks.any { it is MarkdownBlock.CodeBlock && it.language == "kotlin" })
        assertTrue(blocks.any { it is MarkdownBlock.TableBlock && it.headers == listOf("Test", "Status") })

        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertTrue(mdSrc.contains("FILE_LINK"))
        assertTrue(mdSrc.contains("14.5.sp"))
        assertTrue(mdSrc.contains("FontWeight.Normal"))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("ApkArtifactCard("))
        assertTrue(chatSrc.contains("\"CI Run\""))
        assertTrue(chatSrc.contains("\"Copy\""))
    }

    @Test
    fun apkArtifactCard_stateMachineZipExtractAndManifestVisibility() {
        val sm = com.codegram.android.data.ApkArtifactStateMachine

        assertEquals(com.codegram.android.data.ApkCardStatus.NOT_DOWNLOADED, sm.resolveStatus(isDownloading = false, stagedFileExists = false, apkVersionCode = 5, installedVersionCode = null))
        assertEquals(com.codegram.android.data.ApkCardStatus.DOWNLOADING, sm.resolveStatus(isDownloading = true, stagedFileExists = false, apkVersionCode = 5, installedVersionCode = null))
        assertEquals(com.codegram.android.data.ApkCardStatus.INSTALL, sm.resolveStatus(isDownloading = false, stagedFileExists = true, apkVersionCode = 5, installedVersionCode = null))
        assertEquals(com.codegram.android.data.ApkCardStatus.UPDATE, sm.resolveStatus(isDownloading = false, stagedFileExists = true, apkVersionCode = 6, installedVersionCode = 5))
        assertEquals(com.codegram.android.data.ApkCardStatus.OPEN_APP, sm.resolveStatus(isDownloading = false, stagedFileExists = true, apkVersionCode = 5, installedVersionCode = 5))
        assertEquals(com.codegram.android.data.ApkCardStatus.OPEN_APP, sm.resolveStatus(isDownloading = false, stagedFileExists = true, apkVersionCode = 4, installedVersionCode = 5))

        val ref = sm.extractCiRunRef(
            "GitHub Actions Build Passed (`firstcompile-ai/CodeGram`, run #42)\n- CI Run: https://github.com/firstcompile-ai/CodeGram/actions/runs/987654321"
        )
        assertNotNull(ref)
        ref!!
        assertEquals("firstcompile-ai/CodeGram", ref.repoSlug)
        assertEquals(987654321L, ref.runId)
        assertEquals(42, ref.runNumber)
        assertEquals("debug", ref.buildType)

        // Zip extraction verification
        val tmpZipBytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(tmpZipBytes).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("app-debug.apk"))
            zos.write("FAKE_APK_PAYLOAD_12345".toByteArray())
            zos.closeEntry()
        }
        val destApk = kotlin.io.path.createTempFile("cg_apk_test", ".apk").toFile()
        var lastPct = 0
        try {
            val extractedBytes = sm.extractApkFromZipStream(
                java.io.ByteArrayInputStream(tmpZipBytes.toByteArray()),
                destApk,
                expectedBytes = 22L,
                onProgress = { lastPct = it }
            )
            assertEquals(22L, extractedBytes)
            assertEquals(100, lastPct)
            assertEquals("FAKE_APK_PAYLOAD_12345", destApk.readText())
        } finally {
            destApk.delete()
        }

        // Manifest, FileProvider & broadcast receiver wiring
        val manifest = (File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")).readText()
        assertTrue(manifest.contains("REQUEST_INSTALL_PACKAGES"))
        assertTrue(manifest.contains("<queries>"))
        assertTrue(manifest.contains("android.intent.category.LAUNCHER"))

        val pathsXml = (File("src/main/res/xml/file_paths.xml").takeIf { it.exists() }
            ?: File("app/src/main/res/xml/file_paths.xml")).readText()
        assertTrue(pathsXml.contains("staged_apks/"))

        val mainSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(mainSrc.contains("canRequestPackageInstalls()"))
        assertTrue(mainSrc.contains("ACTION_MANAGE_UNKNOWN_APP_SOURCES"))
        assertTrue(mainSrc.contains("getLaunchIntentForPackage"))

        val cardSrc = resolveSource("com/codegram/android/ui/chat/ApkArtifactCard.kt").readText()
        assertTrue(cardSrc.contains("ACTION_PACKAGE_ADDED"))
        assertTrue(cardSrc.contains("ACTION_PACKAGE_REPLACED"))
        assertTrue(cardSrc.contains("ACTION_PACKAGE_REMOVED"))
        assertTrue(cardSrc.contains("ON_RESUME"))
    }

    @Test
    fun androidProductionStandards_promptInjectorAndDocs() {
        val ctx = com.codegram.android.runtime.ChatWorkspaceAutomation.buildCloudCiContextBlock(
            repoSlug = "owner/MyApp",
            guestWorkspacePath = "/root/workspaces/c1/MyApp",
            branch = "main",
            wantsSignedRelease = false
        )
        assertTrue(ctx.contains("Kotlin + Jetpack Compose + Material 3"))
        assertTrue(ctx.contains("statusBarsPadding"))
        assertTrue(ctx.contains("Dark Mode + Light Mode"))
        assertTrue(ctx.contains("AnimatedVisibility"))
        assertTrue(ctx.contains("res/drawable/ic_*.xml"))
        assertTrue(ctx.contains("ZERO fake data"))
        assertTrue(ctx.contains("ZERO `TODO()` stubs"))
        assertTrue(ctx.contains("README.md"))

        val agentsFile = File("AGENTS.md").takeIf { it.exists() } ?: File("../AGENTS.md")
        val readmeFile = File("README.md").takeIf { it.exists() } ?: File("../README.md")
        assertTrue(agentsFile.readText().contains("Kotlin + Jetpack Compose + Material 3"))
        assertTrue(agentsFile.readText().contains("README.md"))
        assertTrue(readmeFile.readText().contains("SessionExecutionManager"))
        assertTrue(readmeFile.readText().contains("Downloads/CodeGram/apks/"))
    }

    @Test
    fun githubLiveBuildMonitor_parsesRunsJobsStepsAndAutoFixes() = runBlocking {
        val m = com.codegram.android.data.GitHubLiveBuildMonitor

        // 1. Parse /actions/runs + /actions/runs/{id}/jobs JSON
        val runJson = """
            {"workflow_runs":[{"id":555001,"run_number":18,"name":"Android Debug Build","head_branch":"main","event":"push","created_at":"2026-12-26T15:00:00Z","status":"in_progress","conclusion":null,"head_sha":"abc123456","html_url":"https://github.com/owner/app/actions/runs/555001"}]}
        """.trimIndent()
        val parsedRun = m.parseLatestRunJson(runJson, "owner/app")
        assertNotNull(parsedRun)
        parsedRun!!
        assertEquals(555001L, parsedRun.runId)
        assertEquals(18, parsedRun.runNumber)
        assertEquals("main", parsedRun.branch)
        assertEquals(com.codegram.android.data.LiveBuildPhase.IN_PROGRESS, parsedRun.phase)

        val jobsJson = """
            {"jobs":[{"id":901,"name":"Build Signed Debug APK","status":"in_progress","conclusion":null,"steps":[
              {"number":1,"name":"Checkout","status":"completed","conclusion":"success","started_at":"2026-12-26T15:00:00Z","completed_at":"2026-12-26T15:00:04Z"},
              {"number":2,"name":"Gradle test","status":"in_progress","conclusion":null,"started_at":"2026-12-26T15:00:04Z","completed_at":null},
              {"number":3,"name":"Upload APK","status":"queued","conclusion":null,"started_at":null,"completed_at":null},
              {"number":4,"name":"Release","status":"completed","conclusion":"skipped","started_at":null,"completed_at":null},
              {"number":5,"name":"Post Check","status":"completed","conclusion":"failure","started_at":"2026-12-26T15:00:05Z","completed_at":"2026-12-26T15:00:07Z"}
            ]}]}
        """.trimIndent()
        val jobs = m.parseJobsAndStepsJson(jobsJson)
        assertEquals(1, jobs.size)
        val steps = jobs[0].steps
        assertEquals(5, steps.size)
        assertEquals(com.codegram.android.data.LiveStepStatus.SUCCESS, steps[0].status)
        assertEquals(4L, steps[0].durationSec)
        assertEquals(com.codegram.android.data.LiveStepStatus.IN_PROGRESS, steps[1].status)
        assertEquals(com.codegram.android.data.LiveStepStatus.QUEUED, steps[2].status)
        assertEquals(com.codegram.android.data.LiveStepStatus.SKIPPED, steps[3].status)
        assertEquals(com.codegram.android.data.LiveStepStatus.FAILED, steps[4].status)

        val fullSnap = parsedRun.copy(jobs = jobs)
        assertEquals(5, fullSnap.totalSteps)
        assertEquals(3, fullSnap.completedSteps)
        assertEquals("Building · 3/5", fullSnap.chipLabel)
        assertEquals("4s", m.formatStepDuration(4L))
        assertEquals("1m 12s", m.formatStepDuration(72L))

        // 2. 3-second polling constant + switch to newer run_id after fix push + clean stop
        assertEquals(3_000L, m.POLL_INTERVAL_MS)
        assertEquals(555002L, m.resolveActiveRunId(555001L, 555002L))

        val queue = ArrayDeque(
            listOf(
                com.codegram.android.data.LiveBuildSnapshot(repoSlug = "owner/app", runId = 100L, runNumber = 1, status = "completed", conclusion = "failure"),
                com.codegram.android.data.LiveBuildSnapshot(repoSlug = "owner/app", runId = 101L, runNumber = 2, status = "completed", conclusion = "success")
            )
        )
        val updates = mutableListOf<Long>()
        val fakeClient = object : com.codegram.android.data.LiveBuildApiClient {
            override suspend fun fetchLatestRun(repoSlug: String) = queue.removeFirstOrNull()
            override suspend fun fetchJobs(repoSlug: String, runId: Long) = listOf(
                com.codegram.android.data.LiveBuildJob(
                    id = runId + 10L,
                    name = "Build",
                    status = "completed",
                    conclusion = if (runId == 100L) "failure" else "success",
                    steps = listOf(
                        com.codegram.android.data.LiveBuildStep(1, "Compile Kotlin", if (runId == 100L) com.codegram.android.data.LiveStepStatus.FAILED else com.codegram.android.data.LiveStepStatus.SUCCESS, "completed", if (runId == 100L) "failure" else "success")
                    )
                )
            )
            override suspend fun fetchFailedJobLog(repoSlug: String, jobId: Long) = "e: Unresolved reference foo"
        }
        val pollJob = m.startPollingLoop(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            client = fakeClient,
            repoSlugProvider = { "owner/app" },
            isAutoFixingProvider = { false },
            shouldContinue = { snap -> snap != null && snap.runId == 100L },
            pollIntervalMs = 5L,
            onUpdate = { updates += it.runId }
        )
        pollJob.join()
        assertEquals(listOf(100L, 101L), updates)

        // 3. Auto-fix prompt carries failed job, failed step, and real error excerpt
        val failedSnap = m.pollSnapshotOnce(
            client = object : com.codegram.android.data.LiveBuildApiClient {
                override suspend fun fetchLatestRun(repoSlug: String) =
                    com.codegram.android.data.LiveBuildSnapshot(repoSlug = "owner/app", runId = 100L, runNumber = 1, branch = "main", status = "completed", conclusion = "failure", htmlUrl = "https://github.com/owner/app/actions/runs/100")
                override suspend fun fetchJobs(repoSlug: String, runId: Long) = listOf(
                    com.codegram.android.data.LiveBuildJob(
                        id = 110L,
                        name = "Build Debug",
                        status = "completed",
                        conclusion = "failure",
                        steps = listOf(
                            com.codegram.android.data.LiveBuildStep(1, "Compile Kotlin", com.codegram.android.data.LiveStepStatus.FAILED, "completed", "failure")
                        )
                    )
                )
                override suspend fun fetchFailedJobLog(repoSlug: String, jobId: Long) = "e: Unresolved reference foo"
            },
            repoSlug = "owner/app"
        )
        val fixPrompt = m.buildAutoFixPromptFromSnapshot(failedSnap)
        assertTrue(fixPrompt.contains("Build Debug"))
        assertTrue(fixPrompt.contains("Compile Kotlin"))
        assertTrue(fixPrompt.contains("Unresolved reference foo"))

        // UI replacement check: Preview ready chip replaced with Build Status chip
        val stripSrc = resolveSource("com/codegram/android/ui/workspace/ContextualWorkspaceStrip.kt").readText()
        assertFalse(stripSrc.contains("\"Preview ready\""))
        assertTrue(stripSrc.contains("BuildStatusChipStateMachine.resolve("))
        assertTrue(stripSrc.contains("onOpenBuildStatus"))

        val sheetSrc = resolveSource("com/codegram/android/ui/workspace/LiveBuildStatusSheet.kt").readText()
        assertTrue(sheetSrc.contains("Refreshing every 3s"))
        assertTrue(sheetSrc.contains("Fix with agy"))
        assertTrue(sheetSrc.contains("Open on GitHub"))
    }

    @Test
    fun streamingIndicator_mutuallyExclusiveStatesAndNoVerticalCursor() {
        val logic = com.codegram.android.ui.chat.StreamingIndicatorLogic
        val chatMode = com.codegram.android.data.SessionMode.CHAT
        val taskMode = com.codegram.android.data.SessionMode.TASK

        // Idle when neither streaming nor background build active
        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = chatMode,
                isStreaming = false,
                hasTextContent = true,
                isBackgroundBuildActive = false,
                activeCiLabel = "",
                activeToolLabel = ""
            )
        )
        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = taskMode,
                isStreaming = false,
                hasTextContent = true,
                isBackgroundBuildActive = false,
                activeCiLabel = "Build Signed Debug APK",
                activeToolLabel = "Running Gradle check"
            )
        )

        // Chat Mode -> ZERO fake "Writing response..." or "Thinking..." fallbacks (returns Idle when no real event)
        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = chatMode,
                isStreaming = true,
                hasTextContent = false,
                isBackgroundBuildActive = false,
                activeCiLabel = "",
                activeToolLabel = ""
            )
        )

        val chatImage = logic.resolve(
            sessionMode = chatMode,
            isStreaming = true,
            hasTextContent = false,
            isBackgroundBuildActive = false,
            activeCiLabel = "",
            activeToolLabel = "",
            imageStatusLabel = "Preparing request\u2026"
        ) as com.codegram.android.ui.chat.StreamingIndicatorState.LiquidShimmerIndicator
        assertEquals("Preparing request\u2026", chatImage.label)

        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = chatMode,
                isStreaming = true,
                hasTextContent = true,
                isBackgroundBuildActive = false,
                activeCiLabel = "",
                activeToolLabel = ""
            )
        )

        // Task background build never hijacks Chat mode once chat streaming stops
        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = chatMode,
                isStreaming = false,
                hasTextContent = true,
                isBackgroundBuildActive = true,
                activeCiLabel = "Build Signed Debug APK",
                activeToolLabel = ""
            )
        )

        // Task Mode -> Option 5: DotMatrixWaveIndicator (monospace uppercase live stage)
        val taskPrep = logic.resolve(
            sessionMode = taskMode,
            isStreaming = true,
            hasTextContent = false,
            isBackgroundBuildActive = false,
            activeCiLabel = "",
            activeToolLabel = ""
        ) as com.codegram.android.ui.chat.StreamingIndicatorState.DotMatrixWaveIndicator
        assertEquals("PREPARING WORKSPACE...", taskPrep.stageLabel)
        assertFalse(taskPrep.opensBuildStatus)

        val taskCi = logic.resolve(
            sessionMode = taskMode,
            isStreaming = false,
            hasTextContent = true,
            isBackgroundBuildActive = true,
            activeCiLabel = "Working in background \u00b7 Building APK (Run #1)",
            activeToolLabel = "",
            completedSteps = 3,
            totalSteps = 5
        ) as com.codegram.android.ui.chat.StreamingIndicatorState.DotMatrixWaveIndicator
        assertEquals("BUILDING APK (RUN #1) (3/5)...", taskCi.stageLabel)
        assertFalse(taskCi.stageLabel.contains("WORKING IN BACKGROUND"))
        assertEquals(0.6f, taskCi.progressFraction!!, 0.001f)
        assertTrue(taskCi.opensBuildStatus)

        // Suppresses duplicate indicator when real live thought card is actively streaming
        assertEquals(
            com.codegram.android.ui.chat.StreamingIndicatorState.Idle,
            logic.resolve(
                sessionMode = chatMode,
                isStreaming = true,
                hasTextContent = false,
                isBackgroundBuildActive = false,
                activeCiLabel = "",
                activeToolLabel = "",
                suppressForLiveThought = true
            )
        )

        // Old blinking vertical rectangle cursor & boxy Working-in-background card permanently deleted
        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertFalse(mdSrc.contains("streamCursor"))
        assertFalse(mdSrc.contains("cursorAlpha"))
        assertFalse(mdSrc.contains("width = 8.dp, height = 16.dp"))
        assertFalse(mdSrc.contains("fun LiveBackgroundProgressStrip("))
        assertTrue(mdSrc.contains("fun LiquidShimmerIndicatorRow("))
        assertTrue(mdSrc.contains("fun DotMatrixWaveIndicatorRow("))
        assertTrue(mdSrc.contains("Brush.linearGradient("))
        assertTrue(mdSrc.contains("2100"))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("StreamingIndicatorLogic.resolve("))
        assertTrue(chatSrc.contains("LiquidShimmerIndicatorRow("))
        assertTrue(chatSrc.contains("DotMatrixWaveIndicatorRow("))
        assertFalse(chatSrc.contains("LiveImageStatusLine(statusText ="))
        assertFalse(chatSrc.contains("ThinkingPill()"))
        assertTrue(chatSrc.contains("fadeOut(tween(180)) + shrinkVertically()"))
    }

    @Test
    fun dualMode_chatVsTaskSeparationAutoPromoteAndFilter() {
        val chatMode = com.codegram.android.data.SessionMode.CHAT
        val taskMode = com.codegram.android.data.SessionMode.TASK
        val logic = com.codegram.android.data.SessionModeLogic

        // Strict UI separation: repo/build chips hidden in Chat, shown in Task
        assertFalse(logic.shouldShowTaskChrome(chatMode))
        assertTrue(logic.shouldShowTaskChrome(taskMode))
        assertEquals(chatMode, com.codegram.android.data.SessionMode.fromValue(null))
        assertEquals(chatMode, com.codegram.android.data.SessionMode.fromValue("chat"))
        assertEquals(taskMode, com.codegram.android.data.SessionMode.fromValue("task"))

        // Auto-promotion permanently disabled: HTML websites, PDFs, MD, TXT & apps stay in Chat
        // until the user switches to Task manually.
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Build an Android app with notes"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Please create a full website for my cafe"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "ek android app banao"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "ek website banao"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "apk bana do bhai"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "website bana de portfolio"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Fix the failing GitHub CI build"))
        assertEquals(chatMode, logic.resolveModeForPrompt(chatMode, "Create a modern website"))
        assertEquals(chatMode, logic.resolveModeForPrompt(chatMode, "ek website banao"))

        // Normal chat, image gen, and master prompt requests stay in Chat mode
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "hi"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Explain coroutines in Kotlin"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Generate a concept image of a futuristic car"))
        assertFalse(logic.shouldAutoPromoteToTask(chatMode, "Create a master prompt (.md) for UI review"))
        assertEquals(chatMode, logic.resolveModeForPrompt(chatMode, "Explain how SQLite indexes work"))
        assertFalse(logic.shouldAutoPromoteToTask(taskMode, "build an android app"))

        // SQLite migration & session_mode persistence
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("session_mode TEXT NOT NULL DEFAULT 'chat'"))
        assertTrue(dbSrc.contains("fun updateConversationMode("))

        // History Menu filter options & Task badge
        assertEquals(listOf("All", "Chats", "Tasks", "Archived"), ConversationFilter.entries.map { it.label })
        val drawerSrc = resolveSource("com/codegram/android/ui/drawer/NavigationDrawerContent.kt").readText()
        assertTrue(drawerSrc.contains("SessionMode.TASK"))
        assertTrue(drawerSrc.contains("text = \"Task\""))

        // ChatScreen dual-mode rotating hero, placeholders, pill switcher & strict chrome gating
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("HomeHeroCopyProvider.pickNext("))
        assertTrue(com.codegram.android.data.HomeHeroCopyProvider.CHAT_PAIRS.any { it.headline == "Where should we start?" })
        assertTrue(com.codegram.android.data.HomeHeroCopyProvider.TASK_PAIRS.any { it.headline == "What are we shipping today?" })
        assertTrue(chatSrc.contains("Ask CodeGram"))
        assertTrue(chatSrc.contains("Describe a task..."))
        assertTrue(chatSrc.contains("ChatTaskSlidingPill("))
        assertTrue(chatSrc.contains("SessionModeLogic.shouldShowTaskChrome(sessionMode)"))

        // ModeSwitcherUi spring pill
        val modeUiSrc = resolveSource("com/codegram/android/ui/chat/ModeSwitcherUi.kt").readText()
        assertTrue(modeUiSrc.contains("animateDpAsState"))
        assertTrue(modeUiSrc.contains("spring("))
    }

    @Test
    fun canvasArtifact_detectionDedupTabsDownloadRoutingAndAiEdit() {
        val logic = com.codegram.android.data.CanvasArtifactLogic
        val htmlType = com.codegram.android.data.CanvasArtifactType.HTML
        val pdfType = com.codegram.android.data.CanvasArtifactType.PDF
        val mdType = com.codegram.android.data.CanvasArtifactType.MARKDOWN
        val txtType = com.codegram.android.data.CanvasArtifactType.TEXT

        // 1. Canvas file detection
        assertTrue(logic.isCanvasFile("landing_page.html"))
        assertTrue(logic.isCanvasFile("index.htm"))
        assertTrue(logic.isCanvasFile("report.pdf"))
        assertTrue(logic.isCanvasFile("master_prompt.md"))
        assertTrue(logic.isCanvasFile("notes.txt"))
        assertFalse(logic.isCanvasFile("app-debug.apk"))
        assertFalse(logic.isCanvasFile("archive.zip"))
        assertFalse(logic.isCanvasFile("data.json"))

        // 2. Code | Preview defaults per file type
        assertEquals(com.codegram.android.data.CanvasTab.PREVIEW, logic.defaultTabFor(htmlType))
        assertEquals(com.codegram.android.data.CanvasTab.PREVIEW, logic.defaultTabFor(pdfType))
        assertEquals(com.codegram.android.data.CanvasTab.PREVIEW, logic.defaultTabFor(mdType))
        assertEquals(com.codegram.android.data.CanvasTab.PREVIEW, logic.defaultTabFor(txtType))
        assertTrue(logic.canShowCodeTab(htmlType))
        assertTrue(logic.canShowCodeTab(mdType))
        assertTrue(logic.canShowCodeTab(txtType))
        assertFalse(logic.canShowCodeTab(pdfType))

        // 3. Human-readable title derivation & subtitle formatting
        assertEquals("Notes App Landing Page", logic.deriveHumanTitle("notes_app-landing_page.html"))
        assertEquals("Apex Gym Portal", logic.deriveHumanTitle("site.html", "<html><head><title>Apex Gym Portal</title></head></html>"))
        assertEquals("Launch Master Prompt", logic.deriveHumanTitle("p.md", "# Launch Master Prompt\n\nBody"))

        // 4. Download subfolder routing (docs/ vs prompts/)
        assertEquals(com.codegram.android.data.DeliverableCategory.PROMPTS, logic.downloadCategoryFor("master_prompt.md"))
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, logic.downloadCategoryFor("landing.html"))
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, logic.downloadCategoryFor("report.pdf"))
        assertEquals(com.codegram.android.data.DeliverableCategory.DOCS, logic.downloadCategoryFor("readme.txt"))
        assertEquals(
            "Downloads/CodeGram/prompts/master_prompt.md",
            com.codegram.android.data.DeliverableManager.resolveDownloadsDisplayPath(
                "master_prompt.md",
                logic.downloadCategoryFor("master_prompt.md")
            )
        )
        assertEquals(
            "Downloads/CodeGram/docs/report.pdf",
            com.codegram.android.data.DeliverableManager.resolveDownloadsDisplayPath(
                "report.pdf",
                logic.downloadCategoryFor("report.pdf")
            )
        )

        // 5. Strict 1:1 deduplication
        val a1 = com.codegram.android.data.CanvasArtifact(
            id = "1", messageId = "m1", title = "Landing Page", fileName = "landing.html",
            guestPath = "/root/workspace/landing.html", hostPath = "/files/root/landing.html",
            type = htmlType, sizeBytes = 14336L,
            category = com.codegram.android.data.DeliverableCategory.DOCS,
            savedDisplayPath = "Downloads/CodeGram/docs/landing.html"
        )
        val a1DupPath = a1.copy(id = "2", guestPath = "./landing.html")
        val a1DupSize = a1.copy(id = "3", hostPath = "/files/alt/landing.html")
        val a2Pdf = a1.copy(
            id = "4", title = "Annual Report", fileName = "report.pdf",
            guestPath = "/root/workspace/report.pdf", hostPath = "/files/root/report.pdf",
            type = pdfType, sizeBytes = 253952L
        )
        val deduped = logic.deduplicateArtifacts(listOf(a1, a1DupPath, a1DupSize, a2Pdf))
        assertEquals(2, deduped.size)
        assertEquals("HTML Website \u00b7 14 KB", logic.subtitleFor(a1))
        assertEquals("PDF Document \u00b7 248 KB", logic.subtitleFor(a2Pdf))

        // 6. Inline AI Edit prompt targeting exact file path in-place
        val editHtml = logic.buildAiEditPrompt(a1, "Switch hero gradient to midnight sapphire")
        assertTrue(editHtml.contains("/root/workspace/landing.html"))
        assertTrue(editHtml.contains("Switch hero gradient to midnight sapphire"))
        assertTrue(editHtml.contains("zero localhost server"))
        val editPdf = logic.buildAiEditPrompt(a2Pdf, "Add a summary table on page 2")
        assertTrue(editPdf.contains("/root/workspace/report.pdf"))
        assertTrue(editPdf.contains("ReportLab/WeasyPrint"))

        // 7. Source contracts: sandboxed WebViewAssetLoader, native PdfRenderer, menu, SQLite persistence, AI edit
        val uiSrc = resolveSource("com/codegram/android/ui/chat/CanvasArtifactUi.kt").readText()
        assertTrue(uiSrc.contains("fun CanvasArtifactCardView("))
        assertTrue(uiSrc.contains("fun CanvasViewerFullScreen("))
        assertTrue(uiSrc.contains("HtmlPreviewThumbnail("))
        assertTrue(uiSrc.contains("HtmlPreviewSandbox.configureSandboxWebView"))
        assertTrue(uiSrc.contains("loadDataWithBaseURL(HtmlPreviewLogic.ORIGIN_BASE_URL"))
        assertFalse(uiSrc.contains("allowFileAccess = baseDirUrl != null"))
        assertFalse(uiSrc.contains("file://\${parent.absolutePath}"))
        val sandboxSrc = resolveSource("com/codegram/android/ui/chat/HtmlPreviewSandbox.kt").readText()
        assertTrue(sandboxSrc.contains("allowFileAccess = false"))
        assertTrue(sandboxSrc.contains("allowUniversalAccessFromFileURLs = false"))
        assertTrue(sandboxSrc.contains("blockNetworkLoads = true"))
        assertTrue(sandboxSrc.contains("WebViewAssetLoader.Builder()"))
        assertTrue(uiSrc.contains("PdfRenderer("))
        assertTrue(uiSrc.contains("statusBarsPadding()"))
        assertTrue(uiSrc.contains("navigationBarsPadding()"))
        assertTrue(uiSrc.contains("Ask CodeGram to edit this"))
        assertTrue(uiSrc.contains("\"Download\""))
        assertTrue(uiSrc.contains("\"Undo\""))
        assertTrue(uiSrc.contains("\"Redo\""))
        assertTrue(uiSrc.contains("\"Share\""))
        assertTrue(uiSrc.contains("\"View code\""))
        assertTrue(uiSrc.contains("\"Copy code\""))

        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("CREATE TABLE IF NOT EXISTS canvas_artifacts"))
        assertTrue(dbSrc.contains("fun upsertCanvasArtifact("))

        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vmSrc.contains("fun openCanvasArtifact("))
        assertTrue(vmSrc.contains("fun submitCanvasAiEdit("))

        val interviewSrc = resolveSource("com/codegram/android/data/InterviewEngine.kt").readText()
        assertTrue(interviewSrc.contains("codegram-pdf-export"))
        assertTrue(interviewSrc.contains("DO NOT install/run WeasyPrint, ReportLab"))
        val pdfConvSrc = resolveSource("com/codegram/android/runtime/NativeHtmlToPdfConverter.kt").readText()
        assertTrue(pdfConvSrc.contains("PdfDocument()"))
    }

    @Test
    fun composerDraftRepository_savesRestoresDeletesAndResumesLastSession() {
        val backing = mutableMapOf<String, com.codegram.android.data.ComposerDraft>()
        val draftStore = object : com.codegram.android.data.ComposerDraftStore {
            override fun saveComposerDraft(draft: com.codegram.android.data.ComposerDraft) {
                if (draft.isEmpty) backing.remove(draft.draftKey) else backing[draft.draftKey] = draft
            }
            override fun getComposerDraft(draftKey: String) = backing[draftKey]
            override fun deleteComposerDraft(draftKey: String) { backing.remove(draftKey) }
        }
        val resumeStore = object : com.codegram.android.data.ResumeStateStore {
            override var lastActiveChatId: String? = null
            override var lastActiveMode: com.codegram.android.data.SessionMode = com.codegram.android.data.SessionMode.CHAT
        }
        val mgr = com.codegram.android.data.ComposerDraftManager(draftStore, resumeStore)

        val block = com.codegram.android.data.PastedPromptBlock("p1", "line1\nline2\nline3\nline4\nline5\nline6\nline7\nline8", 47, 8, 100L)
        val att = com.codegram.android.data.ChatAttachment("a1", "spec.png", "/root/.codegram_uploads/spec.png", true, 4096L, "/data/user/0/spec.png", "image/png")

        // Separate isolated drafts per key: __home_chat__, __home_task__, chatId
        mgr.saveDraft(com.codegram.android.data.ComposerDraft(com.codegram.android.data.ComposerDraftKeys.HOME_CHAT, com.codegram.android.data.SessionMode.CHAT, "chat home draft", listOf(block), emptyList(), 1L))
        mgr.saveDraft(com.codegram.android.data.ComposerDraft(com.codegram.android.data.ComposerDraftKeys.HOME_TASK, com.codegram.android.data.SessionMode.TASK, "task home draft", emptyList(), listOf(att), 2L))
        mgr.saveDraft(com.codegram.android.data.ComposerDraft("chat-42", com.codegram.android.data.SessionMode.TASK, "thread draft", listOf(block), listOf(att), 3L))

        assertEquals("chat home draft", mgr.loadDraft("__home_chat__", com.codegram.android.data.SessionMode.CHAT).inputText)
        assertEquals(1, mgr.loadDraft("__home_chat__", com.codegram.android.data.SessionMode.CHAT).pastedBlocks.size)
        assertEquals("task home draft", mgr.loadDraft("__home_task__", com.codegram.android.data.SessionMode.TASK).inputText)
        assertEquals(1, mgr.loadDraft("__home_task__", com.codegram.android.data.SessionMode.TASK).attachments.size)
        assertEquals("thread draft", mgr.loadDraft("chat-42", com.codegram.android.data.SessionMode.TASK).inputText)

        // JSON round-trip for PastedPromptBlock
        val encoded = com.codegram.android.data.PastedBlocksJson.encode(listOf(block))
        val decoded = com.codegram.android.data.PastedBlocksJson.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(block.id, decoded.first().id)
        assertEquals(block.content, decoded.first().content)
        assertEquals(8, decoded.first().lineCount)

        // Resume exact last active chat
        mgr.recordOpenChat("chat-42", com.codegram.android.data.SessionMode.TASK)
        val openChat = mgr.resolveLaunchTarget { id -> if (id == "chat-42") com.codegram.android.data.SessionMode.TASK else null }
        assertTrue(openChat is com.codegram.android.data.LaunchResumeTarget.OpenChat)
        assertEquals("chat-42", (openChat as com.codegram.android.data.LaunchResumeTarget.OpenChat).chatId)
        assertEquals("thread draft", openChat.draft?.inputText)

        // Deleted chat falls back cleanly to Home in saved mode with that tab's draft
        val fallback = mgr.resolveLaunchTarget { null }
        assertTrue(fallback is com.codegram.android.data.LaunchResumeTarget.OpenHome)
        assertEquals(com.codegram.android.data.SessionMode.TASK, (fallback as com.codegram.android.data.LaunchResumeTarget.OpenHome).mode)
        assertEquals("task home draft", fallback.draft?.inputText)

        // Atomic clear after send removes only that key
        mgr.clearAfterSend("chat-42")
        assertNull(draftStore.getComposerDraft("chat-42"))
        assertEquals("chat home draft", draftStore.getComposerDraft("__home_chat__")?.inputText)
    }

    @Test
    fun pasteDetection_bulkPasteTriggersCardWhileTypingAndShortPasteStayInInput() {
        val det = com.codegram.android.data.PasteDetectionLogic

        // Normal single-character typing stays in input
        assertNull(det.detectBulkPaste("Hello", "Hello "))
        assertNull(det.detectBulkPaste("Hello ", "Hello w"))

        // Short paste (< 400 chars and < 8 lines) stays in input
        assertNull(det.detectBulkPaste("", "Short pasted text\nLine 2\nLine 3"))
        assertNull(det.detectBulkPaste("", "a".repeat(399)))

        // Bulk paste >= 400 chars triggers PastedPromptBlock and preserves surrounding text
        val bigSingleLine = "x".repeat(420)
        val charRes = det.detectBulkPaste("Intro  end", "Intro $bigSingleLine end", nowMs = 55L, idFactory = { "b1" })
        assertNotNull(charRes)
        assertEquals("Intro  end", charRes!!.remainingText)
        assertEquals(6, charRes.newCursorPosition)
        assertEquals("b1", charRes.extractedBlock.id)
        assertEquals(420, charRes.extractedBlock.charCount)
        assertEquals(bigSingleLine, charRes.extractedBlock.content)

        // Bulk paste >= 8 lines (7 newlines) triggers PastedPromptBlock even if < 400 chars
        val eightLines = (1..8).joinToString("\n") { "item $it" }
        val lineRes = det.detectBulkPaste("", eightLines, nowMs = 99L, idFactory = { "b2" })
        assertNotNull(lineRes)
        assertEquals("", lineRes!!.remainingText)
        assertEquals(8, lineRes.extractedBlock.lineCount)
        assertEquals("PASTED \u00b7 8 lines", lineRes.extractedBlock.badgeLabel())
    }

    @Test
    fun sentPromptAssembly_sendsFullPayloadWhileUiKeepsCompactCards() {
        val p1 = com.codegram.android.data.PastedPromptBlock("1", "FIRST BLOCK\nDETAIL A", 20, 2, 1L)
        val p2 = com.codegram.android.data.PastedPromptBlock("2", "SECOND BLOCK\nDETAIL B", 21, 2, 2L)
        val combined = com.codegram.android.data.SentPromptAssembly.combineForCli("Please review:", listOf(p1, p2))
        assertEquals("Please review:\n\nFIRST BLOCK\nDETAIL A\n\nSECOND BLOCK\nDETAIL B", combined)

        // Pasted-only send with empty typed text
        val pastedOnly = com.codegram.android.data.SentPromptAssembly.combineForCli("", listOf(p1))
        assertEquals("FIRST BLOCK\nDETAIL A", pastedOnly)

        // Source contracts: SQLite composer_drafts + pasted_blocks_json + lifecycle flush + LazyRow cards
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("CREATE TABLE IF NOT EXISTS composer_drafts"))
        assertTrue(dbSrc.contains("pasted_blocks_json TEXT NOT NULL DEFAULT '[]'"))
        assertTrue(dbSrc.contains("fun saveComposerDraft("))

        val actSrc = resolveSource("com/codegram/android/MainActivity.kt").readText()
        assertTrue(actSrc.contains("override fun onPause()"))
        assertTrue(actSrc.contains("override fun onStop()"))
        assertTrue(actSrc.contains("viewModel.flushCurrentDraftNow()"))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("LazyRow("))
        assertTrue(chatSrc.contains("PastedPromptComposerCard("))
        assertTrue(chatSrc.contains("PastedPromptSentCard("))
        assertTrue(chatSrc.contains("PastedPromptPreviewSheet("))
        assertTrue(chatSrc.contains("PasteDetectionLogic.detectBulkPaste("))
    }

    private fun createInMemoryBrainStore(): com.codegram.android.data.BrainStore {
        val memories = linkedMapOf<String, com.codegram.android.data.BrainMemory>()
        val summaries = linkedMapOf<String, com.codegram.android.data.ChatRollingSummary>()
        return object : com.codegram.android.data.BrainStore {
            override fun upsertMemory(memory: com.codegram.android.data.BrainMemory) { memories[memory.id] = memory }
            override fun getMemory(id: String) = memories[id]
            override fun deleteMemory(id: String) { memories.remove(id) }
            override fun listMemories(includeArchived: Boolean) = memories.values
                .filter { includeArchived || !it.isArchived }
                .sortedWith(compareByDescending<com.codegram.android.data.BrainMemory> { it.isPinned }.thenByDescending { it.updatedAt })
            override fun searchMemories(query: String, includeArchived: Boolean, limit: Int): List<com.codegram.android.data.BrainMemory> {
                val q = query.lowercase()
                return listMemories(includeArchived)
                    .filter { it.title.lowercase().contains(q) || it.content.lowercase().contains(q) || it.keywords.lowercase().contains(q) || (it.repoKey?.lowercase()?.contains(q) == true) }
                    .take(limit)
            }
            override fun bumpMemoryAccess(ids: List<String>, accessedAtMs: Long) {
                ids.forEach { id -> memories[id]?.let { m -> memories[id] = m.copy(accessCount = m.accessCount + 1, lastAccessedAt = accessedAtMs) } }
            }
            override fun upsertRollingSummary(summary: com.codegram.android.data.ChatRollingSummary) { summaries[summary.chatId] = summary }
            override fun getRollingSummary(chatId: String) = summaries[chatId]
            override fun listRollingSummaries(excludeChatId: String?, limit: Int) = summaries.values
                .filter { excludeChatId.isNullOrBlank() || it.chatId != excludeChatId }
                .sortedByDescending { it.updatedAt }
                .take(limit)
            override fun rebuildFtsIndex() {}
        }
    }

    @Test
    fun brainRepositoryFts_twoLayerCrudSearchAndTokenBudgetRanking() {
        val store = createInMemoryBrainStore()
        val now = 1_700_000_000_000L
        val mGlobal = com.codegram.android.data.BrainMemory(
            id = "g1", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.PERSONAL,
            title = "Language preference", content = "User writes Hinglish and prefers concise Kotlin guidance", importance = 0.85, isPinned = true, updatedAt = now
        )
        val mRepo = com.codegram.android.data.BrainMemory(
            id = "r1", scope = com.codegram.android.data.BrainScope.REPO, repoKey = "firstcompile-ai/codegram", category = com.codegram.android.data.BrainCategory.PROJECT,
            title = "CodeGram stack", content = "Kotlin Jetpack Compose Material 3 SQLite FTS5", importance = 0.80, updatedAt = now
        )
        val mOtherRepo = com.codegram.android.data.BrainMemory(
            id = "r2", scope = com.codegram.android.data.BrainScope.REPO, repoKey = "other/unrelated", category = com.codegram.android.data.BrainCategory.PROJECT,
            title = "Other repo", content = "Python Flask server", importance = 0.70, updatedAt = now
        )
        val mRule = com.codegram.android.data.BrainMemory(
            id = "f1", scope = com.codegram.android.data.BrainScope.REPO, repoKey = "firstcompile-ai/codegram", category = com.codegram.android.data.BrainCategory.RULE_FIX,
            title = "No local Gradle", content = "Never run Gradle locally on phone; use GitHub Actions CI", importance = 0.96, updatedAt = now
        )
        store.upsertMemory(mGlobal)
        store.upsertMemory(mRepo)
        store.upsertMemory(mOtherRepo)
        store.upsertMemory(mRule)
        store.upsertRollingSummary(com.codegram.android.data.ChatRollingSummary("prev-chat", "firstcompile-ai/codegram", "Built Canvas Viewer with PdfRenderer and WebView", "m10", now))

        // Search finds FTS-style matches
        assertEquals(listOf("f1"), store.searchMemories("gradle").map { it.id })

        // Context builder enforces repo scoping + token cap + cross-chat recall
        val ctx = com.codegram.android.data.SmartBrainContextBuilder.buildContextEnvelope(
            store = store,
            userQuery = "Fix Gradle CI build on CodeGram",
            sessionMode = com.codegram.android.data.SessionMode.TASK,
            repoSlug = "firstcompile-ai/CodeGram",
            currentChatId = "new-chat",
            nowMs = now
        )
        assertTrue(ctx.envelope.contains("User Profile & Preferences"))
        assertTrue(ctx.envelope.contains("Active Project Brain"))
        assertTrue(ctx.envelope.contains("Mistake Guard"))
        assertTrue(ctx.envelope.contains("Cross-Chat Recall"))
        assertFalse("Unrelated repo must not leak", ctx.envelope.contains("Python Flask"))
        assertTrue(com.codegram.android.data.BrainTextUtils.estimateTokens(ctx.envelope) <= com.codegram.android.data.SmartBrainContextBuilder.MAX_TOKENS)
        assertTrue(ctx.retrievedMemoryIds.size <= com.codegram.android.data.SmartBrainContextBuilder.MAX_MEMORIES)
    }

    @Test
    fun brainConflictResolution_updatesContradictingRuleWithoutDuplicates() {
        val store = createInMemoryBrainStore()
        val oldRule = com.codegram.android.data.BrainMemory(
            id = "old-1", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.RULE_FIX,
            title = "Build target preference", content = "Build release APK by default on every push", importance = 0.90, updatedAt = 100L
        )
        store.upsertMemory(oldRule)

        val newRule = com.codegram.android.data.BrainMemory(
            id = "new-2", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.RULE_FIX,
            title = "Build target preference", content = "Build debug APK only on pushes; release on demand", importance = 0.95, updatedAt = 200L
        )
        com.codegram.android.data.BrainConflictResolver.applyAction(store, newRule, nowMs = 200L)

        val active = store.listMemories(includeArchived = false)
        assertEquals(1, active.size)
        assertEquals("old-1", active.first().id)
        assertTrue(active.first().content.contains("debug APK only"))
        assertEquals(0.95, active.first().importance, 0.001)
    }

    @Test
    fun brainOverflowArchive_protectsPinnedAndCoreRules() {
        val store = createInMemoryBrainStore()
        val pinned = com.codegram.android.data.BrainMemory(
            id = "pin", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.PERSONAL,
            title = "Pinned note", content = "Very important user preference", importance = 0.50, isPinned = true, lastAccessedAt = 1L
        )
        val ruleFix = com.codegram.android.data.BrainMemory(
            id = "rule", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.RULE_FIX,
            title = "Core CI fix", content = "Always sync git credentials chmod 600", importance = 0.90, lastAccessedAt = 1L
        )
        store.upsertMemory(pinned)
        store.upsertMemory(ruleFix)

        // Add 5 distinct low-importance stale memories -> total 7, cap = 4 -> 3 stale archived, protected untouched
        for (i in 1..5) {
            store.upsertMemory(
                com.codegram.android.data.BrainMemory(
                    id = "stale-$i", scope = com.codegram.android.data.BrainScope.GLOBAL, category = com.codegram.android.data.BrainCategory.PERSONAL,
                    title = "Topic alpha$i unique$i", content = "Random temporary chat note number $i xyz$i", importance = 0.30 + (i * 0.02),
                    accessCount = i, lastAccessedAt = i.toLong()
                )
            )
        }
        val (_, archivedCount) = com.codegram.android.data.BrainMaintenanceWorker.runMaintenance(store, softCap = 4, nowMs = 999L)
        assertTrue(archivedCount >= 3)
        assertFalse("Pinned memory must never be auto-archived", store.getMemory("pin")!!.isArchived)
        assertFalse("RULE_FIX memory must never be auto-archived", store.getMemory("rule")!!.isArchived)
        assertTrue(store.listMemories(includeArchived = false).size <= 4)
    }

    @Test
    fun brainBackupRoundTrip_preservesScopesPinsArchivesAndSummaries() {
        val src = createInMemoryBrainStore()
        src.upsertMemory(
            com.codegram.android.data.BrainMemory(
                id = "m1", scope = com.codegram.android.data.BrainScope.REPO, repoKey = "firstcompile-ai/codegram",
                category = com.codegram.android.data.BrainCategory.RULE_FIX, title = "No moveTaskToBack",
                content = "Use finish() on double back exit", isPinned = true, isArchived = false, importance = 0.95
            )
        )
        src.upsertMemory(
            com.codegram.android.data.BrainMemory(
                id = "m2", scope = com.codegram.android.data.BrainScope.GLOBAL,
                category = com.codegram.android.data.BrainCategory.PERSONAL, title = "Old archived note",
                content = "Temporary preference", isPinned = false, isArchived = true, importance = 0.35
            )
        )
        src.upsertRollingSummary(com.codegram.android.data.ChatRollingSummary("c1", "firstcompile-ai/codegram", "Built Dual Mode Chat | Task", "msg-24", 123L))

        val json = com.codegram.android.data.BrainBackupCodec.exportJson(src, 5000L)
        val dst = createInMemoryBrainStore()
        val res = com.codegram.android.data.BrainBackupCodec.importJson(dst, json).getOrThrow()

        assertEquals(2, res.imported)
        assertEquals(1, res.summariesImported)
        assertEquals(true, dst.getMemory("m1")?.isPinned)
        assertEquals("firstcompile-ai/codegram", dst.getMemory("m1")?.repoKey)
        assertEquals(true, dst.getMemory("m2")?.isArchived)
        assertEquals("Built Dual Mode Chat | Task", dst.getRollingSummary("c1")?.summaryText)
    }

    @Test
    fun chatCompaction_preservesSummaryAndRecentTurnsWithoutDeletingUiHistory() {
        val msgs = (1..30).map { i ->
            ChatMessage(id = "msg-$i", conversationId = "c1", role = if (i % 2 == 0) "assistant" else "user", content = "Turn message number $i details")
        }
        assertTrue(com.codegram.android.data.ChatCompactor.shouldCompact(msgs))
        val compacted = com.codegram.android.data.ChatCompactor.compact("c1", "firstcompile-ai/codegram", msgs, null, nowMs = 777L)
        assertNotNull(compacted)
        assertEquals(12, compacted!!.recentMessages.size)
        assertEquals("msg-30", compacted.recentMessages.last().id)
        assertEquals("msg-18", compacted.summary.lastCompactedMsgId)
        assertTrue(compacted.summary.summaryText.isNotBlank())
        assertEquals(30, msgs.size) // UI history stays completely intact

        // Source contracts
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("CREATE TABLE IF NOT EXISTS brain_memories"))
        assertTrue(dbSrc.contains("USING fts5("))
        assertTrue(dbSrc.contains("CREATE TABLE IF NOT EXISTS chat_rolling_summaries"))
        val uiSrc = resolveSource("com/codegram/android/ui/settings/CustomInstructionsScreen.kt").readText()
        assertTrue(uiSrc.contains("Enable Custom Instructions"))
        assertTrue(uiSrc.contains("Save"))
        assertFalse(uiSrc.contains("Hinglish"))
        val settingsSrc = resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText()
        assertTrue(settingsSrc.contains("Custom Instructions"))
        assertFalse(settingsSrc.contains("AI Brain & Memory"))
    }

    @Test
    fun homeHeroCopyProvider_distinctPoolsNonEmptyAndNonRepeating() {
        val provider = com.codegram.android.data.HomeHeroCopyProvider
        assertEquals(5, provider.CHAT_PAIRS.size)
        assertEquals(5, provider.TASK_PAIRS.size)
        assertTrue(provider.CHAT_PAIRS.all { it.headline.isNotBlank() && it.subtitle.isNotBlank() })
        assertTrue(provider.TASK_PAIRS.all { it.headline.isNotBlank() && it.subtitle.isNotBlank() })
        assertTrue(provider.CHAT_PAIRS.map { it.headline }.intersect(provider.TASK_PAIRS.map { it.headline }.toSet()).isEmpty())

        var prevChat: Int? = null
        var prevTask: Int? = null
        repeat(20) {
            val (cIdx, _) = provider.pickNext(com.codegram.android.data.SessionMode.CHAT, prevChat)
            val (tIdx, _) = provider.pickNext(com.codegram.android.data.SessionMode.TASK, prevTask)
            if (prevChat != null) assertNotEquals(prevChat, cIdx)
            if (prevTask != null) assertNotEquals(prevTask, tIdx)
            prevChat = cIdx
            prevTask = tIdx
        }

        // ChatScreen removed all bordered suggestion cards and uses left-aligned hero
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse(chatSrc.contains("ModeQuickSuggestionRow("))
        assertTrue(chatSrc.contains("HomeHeroCopyProvider.pickNext("))
        assertTrue(chatSrc.contains("Alignment.Start"))
    }

    @Test
    fun terminalExtraKeysLayout_menuDrawerAtIndex1AndSlashDashOnPage2() {
        val enc = com.codegram.android.pty.TerminalKeyEncoder
        assertEquals("ESC", enc.EXTRA_KEYS_PAGE_1[0][0].id)
        assertEquals("MENU_DRAWER", enc.EXTRA_KEYS_PAGE_1[0][1].id)
        assertEquals("SCROLL_TOGGLE", enc.EXTRA_KEYS_PAGE_1[0][2].id)
        assertEquals("TAB", enc.EXTRA_KEYS_PAGE_1[1][0].id)
        assertTrue(enc.EXTRA_KEYS_PAGE_2[0].map { it.id }.containsAll(listOf("/", "-")))

        val termSrc = resolveSource("com/codegram/android/ui/terminal/FullTerminalScreen.kt").readText()
        assertFalse("Floating top-right keyboard overlay must be removed", termSrc.contains("R.drawable.ic_keyboard"))
        assertTrue(termSrc.contains("R.drawable.ic_terminal_menu"))
        assertTrue(termSrc.contains("R.drawable.ic_terminal_scroll_toggle"))
        assertTrue(termSrc.contains("R.drawable.ic_terminal_tab"))
        assertTrue(termSrc.contains("R.drawable.ic_settings"))
        assertTrue(termSrc.contains("Terminal Settings"))
        assertTrue(termSrc.contains("KEYBOARD"))
        assertTrue(termSrc.contains("NEW SESSION"))
    }

    @Test
    fun liveThoughtTwoLineFormatter_tailWindowNormalizationEllipsisAndEmpty() {
        val fmt = com.codegram.android.ui.chat.LiveThoughtTwoLineFormatter

        // Empty / blank emits nothing (zero fake thoughts)
        assertEquals("", fmt.format(""))
        assertEquals("", fmt.format("   \n\n  "))
        assertFalse(fmt.shouldShowLiveThoughts(isStreaming = true, activeThoughtText = "", finalAnswerText = ""))

        // Strips markdown headers, bold, bullets, backticks, and appends trailing ...
        val raw = "## Checking Gradle\n\n- Inspecting **build.gradle.kts** and `settings.gradle.kts`\n\nNow verifying dependencies"
        val out = fmt.format(raw)
        assertFalse(out.contains("##"))
        assertFalse(out.contains("**"))
        assertFalse(out.contains("`"))
        assertFalse(out.contains("\n"))
        assertTrue(out.endsWith("..."))
        assertTrue(out.contains("Checking Gradle"))
        assertTrue(out.contains("verifying dependencies"))

        // Rolling tail window tracks latest reasoning instead of freezing on first sentence
        val longThought = "FIRST_SENTENCE_OLD_STUFF " + "analyzing modules and dependencies ".repeat(10) + "FINAL_ACTIVE_STEP"
        val tail = fmt.format(longThought, maxTailChars = 90)
        assertFalse("Must drop stale opening sentence", tail.contains("FIRST_SENTENCE_OLD_STUFF"))
        assertTrue("Must keep newest active thought", tail.contains("FINAL_ACTIVE_STEP"))
        assertTrue(tail.endsWith("..."))
        assertTrue(tail.length <= 95)

        // Visibility hides immediately once final answer starts or turn stops
        assertTrue(fmt.shouldShowLiveThoughts(isStreaming = true, activeThoughtText = "Checking files", finalAnswerText = ""))
        assertFalse(fmt.shouldShowLiveThoughts(isStreaming = true, activeThoughtText = "Checking files", finalAnswerText = "Here is the fix:"))
        assertFalse(fmt.shouldShowLiveThoughts(isStreaming = false, activeThoughtText = "Checking files", finalAnswerText = ""))
    }

    @Test
    fun thoughtStreamLifecycle_immediateBufferClearOnTextAndParallelIsolation() {
        val h1 = com.codegram.android.pty.ActiveSessionHandle("chat-1", "One", AgentId.AGY, "/root/workspace")
        val h2 = com.codegram.android.pty.ActiveSessionHandle("chat-2", "Two", AgentId.AGY, "/root/workspace")

        h1.activeThoughtBuffer.value += "Thinking about chat one"
        h2.activeThoughtBuffer.value += "Thinking about chat two"
        assertEquals("Thinking about chat one", h1.activeThoughtBuffer.value)
        assertEquals("Thinking about chat two", h2.activeThoughtBuffer.value)

        // Clearing h1 buffer (e.g. on first TextDelta) never affects h2
        h1.activeThoughtBuffer.value = ""
        assertEquals("", h1.activeThoughtBuffer.value)
        assertEquals("Thinking about chat two", h2.activeThoughtBuffer.value)

        // Runner & bridge parse thought_delta / thinking_delta / reasoning_delta without stdbuf
        val pySrc = File(resolveSource("com/codegram/android/CodeGramApp.kt").parentFile!!.parentFile!!.parentFile!!.parentFile!!.parentFile!!, "assets/runtime/agent_stdio_runner.py").readText()
        assertTrue(pySrc.contains("thought_delta"))
        assertTrue(pySrc.contains("thinking_delta"))
        assertTrue(pySrc.contains("reasoning_delta"))
        assertFalse(pySrc.contains("stdbuf"))

        val bridgeSrc = resolveSource("com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("\"thought_delta\", \"thinking_delta\", \"reasoning_delta\""))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("MatrixNeonGlintThoughtRow("))
        assertTrue(chatSrc.contains("RealThoughtHoldTracker.resolveDisplayedThought("))
        assertTrue(chatSrc.contains("fadeOut(tween(180)) + shrinkVertically(tween(180))"))
        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertTrue(mdSrc.contains("fun MatrixNeonGlintThoughtRow("))
        assertTrue(mdSrc.contains("Color(0xFF38BDF8)"))
        assertTrue(mdSrc.contains("Color(0xFF7E92B8)"))
    }

    @Test
    fun buildStatusChipStateMachine_visibilityRepoScopingFixingAndAutoHideOnPass() {
        val sm = com.codegram.android.data.BuildStatusChipStateMachine
        val taskMode = com.codegram.android.data.SessionMode.TASK
        val chatMode = com.codegram.android.data.SessionMode.CHAT
        val startIso = "2026-12-27T07:00:00Z"
        val nowMs = java.time.Instant.parse("2026-12-27T07:01:14Z").toEpochMilli()

        val runningSnap = com.codegram.android.data.LiveBuildSnapshot(
            repoSlug = "firstcompile-ai/CodeGram",
            runId = 123L,
            status = "in_progress",
            createdAt = startIso,
            jobs = listOf(
                com.codegram.android.data.LiveBuildJob(
                    id = 1L, name = "build", status = "in_progress", conclusion = "",
                    steps = listOf(
                        com.codegram.android.data.LiveBuildStep(1, "Set up Gradle", com.codegram.android.data.LiveStepStatus.SUCCESS, "completed", "success"),
                        com.codegram.android.data.LiveBuildStep(2, "Building APK", com.codegram.android.data.LiveStepStatus.IN_PROGRESS, "in_progress", "")
                    )
                )
            )
        )

        // Hidden in Chat mode, idle empty repo, and unrelated repo
        assertEquals(com.codegram.android.data.BuildStatusChipState.Hidden, sm.resolve(chatMode, "firstcompile-ai/CodeGram", runningSnap, nowMs))
        assertEquals(com.codegram.android.data.BuildStatusChipState.Hidden, sm.resolve(taskMode, "", runningSnap, nowMs))
        assertEquals(com.codegram.android.data.BuildStatusChipState.Hidden, sm.resolve(taskMode, "other/repo", runningSnap, nowMs))

        // Running strictly for matching active repo with live step + elapsed timer
        val runningState = sm.resolve(taskMode, "firstcompile-ai/codegram", runningSnap, nowMs) as com.codegram.android.data.BuildStatusChipState.Running
        assertEquals("Building APK", runningState.stepLabel)
        assertEquals("1m 14s", runningState.elapsedText)

        // Failure transitions cleanly to Fixing Build...
        val failedSnap = runningSnap.copy(status = "completed", conclusion = "failure")
        val fixingState = sm.resolve(taskMode, "firstcompile-ai/CodeGram", failedSnap, nowMs) as com.codegram.android.data.BuildStatusChipState.FailedAutoFixing
        assertEquals("Fixing Build...", fixingState.label)

        // Success immediately hides the chip
        val passedSnap = runningSnap.copy(status = "completed", conclusion = "success")
        assertEquals(com.codegram.android.data.BuildStatusChipState.Hidden, sm.resolve(taskMode, "firstcompile-ai/CodeGram", passedSnap, nowMs))
    }

    @Test
    fun buildMilestoneTracker_singleBlockUpdatesPersistenceAndAutoCollapse() {
        val tracker = com.codegram.android.data.BuildMilestoneTracker
        var list = emptyList<com.codegram.android.data.BuildMilestone>()
        list = tracker.appendUnique(list, "93/94 unit tests and `assembleDebug` passed on [29a6142](file:///x).", nowMs = 1L)
        // Identical duplicate suppressed
        list = tracker.appendUnique(list, "93/94 unit tests and `assembleDebug` passed on [29a6142](file:///x).", nowMs = 2L)
        list = tracker.appendUnique(list, "Pushed e3a0c63 and waiting for GitHub Actions Debug CI to complete.", nowMs = 3L)

        assertEquals(2, list.size)
        assertFalse(list.first().text.contains("file://"))
        assertFalse(list.first().text.contains("`"))
        assertEquals("Build updates \u00b7 2 steps", tracker.collapsedHeaderLabel(list.size))

        // JSON persistence round-trip
        val encoded = com.codegram.android.data.BuildMilestoneJson.encode(list)
        val decoded = com.codegram.android.data.BuildMilestoneJson.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals(list.last().text, decoded.last().text)

        // Auto-collapse on CI pass / turn completion
        assertFalse(tracker.shouldAutoCollapse(isStreaming = true, isBackgroundBuildActive = false))
        assertFalse(tracker.shouldAutoCollapse(isStreaming = false, isBackgroundBuildActive = true))
        assertTrue(tracker.shouldAutoCollapse(isStreaming = false, isBackgroundBuildActive = false))

        // DB & UI source contracts
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("build_milestones_json TEXT NOT NULL DEFAULT '[]'"))
        val stripSrc = resolveSource("com/codegram/android/ui/workspace/ContextualWorkspaceStrip.kt").readText()
        assertTrue(stripSrc.contains("BuildStatusChipStateMachine.resolve("))
        assertTrue(stripSrc.contains("shrinkHorizontally("))
    }

    @Test
    fun githubTokenResolver_sanitizesRecoversOn401AndSignalsReconnect() {
        val r = com.codegram.android.data.GitHubTokenResolver

        // Sanitization strips whitespace, CR/LF, and accidental Bearer/token prefixes
        assertEquals("gho_abc123", r.sanitizeToken("  Bearer token gho_abc123\r\n"))
        assertEquals("ghp_xyz", r.sanitizeToken("token ghp_xyz"))

        // PRoot credential extractors
        assertEquals(
            "gho_from_git_creds",
            r.extractTokenFromGitCredentials("https://x-access-token:gho_from_git_creds@github.com\n")
        )
        assertEquals(
            "gho_from_gh_cli",
            r.extractTokenFromGhHostsYml("github.com:\n    oauth_token: gho_from_gh_cli\n    user: dev\n")
        )

        // HTTP 401 auto-recovers silently from CLI credentials and retries successfully
        var recoveredToken = ""
        val retryOk = r.executeWith401Retry(
            storedToken = "Bearer stale_tok\n",
            cliCandidates = listOf("gho_valid_cli"),
            validator = { tok -> if (tok == "gho_valid_cli") "octocat" else null },
            onRecoveredToken = { tok, _ -> recoveredToken = tok },
            onNeedsReconnect = { throw AssertionError("Should not need reconnect when CLI token is valid") },
            call = { tok ->
                if (tok == "stale_tok") Result.failure(IllegalStateException("Failed to list repos (HTTP 401)"))
                else Result.success(listOf("firstcompile-ai/CodeGram"))
            }
        )
        assertTrue(retryOk.isSuccess)
        assertEquals("gho_valid_cli", recoveredToken)
        assertEquals(listOf("firstcompile-ai/CodeGram"), retryOk.getOrThrow())

        // Clean NeedsReconnect when all tokens fail
        var reconnectTriggered = false
        val failedAll = r.executeWith401Retry<List<String>>(
            storedToken = "bad_1",
            cliCandidates = listOf("bad_2"),
            validator = { null },
            onRecoveredToken = { _, _ -> throw AssertionError("Should not recover invalid token") },
            onNeedsReconnect = { reconnectTriggered = true },
            call = { Result.failure(IllegalStateException("Failed to list repos (HTTP 401)")) }
        )
        assertTrue(failedAll.isFailure)
        assertTrue(reconnectTriggered)
    }

    @Test
    fun createGitHubRepoFlow_fast3StepBoundedTimeoutAndPrepend() {
        val flow = com.codegram.android.data.CreateGitHubRepoFlow
        assertEquals("Creating on GitHub...", com.codegram.android.data.CreateRepoStep.CREATING.label)
        assertEquals("Syncing workspace...", com.codegram.android.data.CreateRepoStep.SYNCING.label)
        assertEquals("Ready", com.codegram.android.data.CreateRepoStep.READY.label)
        assertEquals(4, flow.FETCH_TIMEOUT_SEC)

        val cmd = flow.buildFastLocalInitCommand("/root/workspaces/c1/demo", "https://github.com/u/demo.git", "main")
        assertTrue(cmd.contains("git -C \"/root/workspaces/c1/demo\" init -b \"main\""))
        assertTrue(cmd.contains("timeout 4"))
        assertTrue(cmd.contains("--depth 1"))

        val oldRepo = com.codegram.android.data.GitHubRepo(1L, "old", "u/old", "main", true, "https://github.com/u/old.git", "")
        val newRepo = com.codegram.android.data.GitHubRepo(2L, "demo", "u/demo", "main", true, "https://github.com/u/demo.git", "")
        val prepended = flow.prependRepo(listOf(oldRepo, newRepo), newRepo)
        assertEquals(listOf("u/demo", "u/old"), prepended.map { it.fullName })

        // Verify auto_init = true and Reconnect GitHub card wired
        val restSrc = resolveSource("com/codegram/android/data/GitHubRestClient.kt").readText()
        assertTrue(restSrc.contains("auto_init"))
        assertTrue(restSrc.contains("X-GitHub-Api-Version"))
        val sheetSrc = resolveSource("com/codegram/android/ui/chat/ProjectBranchSheets.kt").readText()
        assertTrue(sheetSrc.contains("Reconnect GitHub"))
        assertTrue(sheetSrc.contains("GitHub session expired"))
    }

    @Test
    fun stopIntentDetector_enHiHinglishTruePositivesAndFeatureFalsePositiveGuards() {
        val det = com.codegram.android.data.StopIntentDetector

        // True positives (EN, Hinglish, Hindi Devanagari)
        assertEquals(com.codegram.android.data.StopLanguage.ENGLISH, det.detect("stop")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.ENGLISH, det.detect("Cancel this please")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.ENGLISH, det.detect("never mind")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINGLISH, det.detect("ruk ja")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINGLISH, det.detect("chal chhod de bhai ye kaam mat kar")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINGLISH, det.detect("band karo")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINDI, det.detect("\u0938\u094d\u091f\u0949\u092a")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINDI, det.detect("\u091b\u094b\u0921\u093c \u0926\u0947")?.language)
        assertEquals(com.codegram.android.data.StopLanguage.HINDI, det.detect("\u092c\u0902\u0926 \u0915\u0930\u094b")?.language)

        // Confirm polite localized messages
        assertEquals(det.CONFIRM_HI, det.detect("ruk ja")?.confirmationText)
        assertEquals(det.CONFIRM_EN, det.detect("stop now")?.confirmationText)

        // False-positive guards for normal feature/build prompts
        assertNull(det.detect("build a stopwatch app"))
        assertNull(det.detect("add a stop button"))
        assertNull(det.detect("handle cancel dialog"))
        assertNull(det.detect("create a quit confirmation screen"))
    }

    @Test
    fun sessionHardCancel_killsOnlyTargetPurgesQueueAndSuppressesAutoFix() {
        val mgr = com.codegram.android.pty.SessionExecutionManager(
            persistence = object : com.codegram.android.pty.SessionPersistence {
                override suspend fun ensureConversation(conv: com.codegram.android.data.Conversation, isExisting: Boolean) {}
                override suspend fun upsertMessage(message: com.codegram.android.data.ChatMessage) {}
                override suspend fun listMessages(chatId: String) = emptyList<com.codegram.android.data.ChatMessage>()
                override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
                override suspend fun recordUsage(chatId: String, usage: com.codegram.android.pty.AgentEvent.Usage) {}
            },
            turnRunner = object : com.codegram.android.pty.SessionTurnRunner {
                override suspend fun runTurn(handle: com.codegram.android.pty.ActiveSessionHandle, request: com.codegram.android.pty.SessionTurnRequest, onEvent: suspend (com.codegram.android.pty.AgentEvent) -> Unit) {}
                override fun stop(chatId: String) {}
                override fun sendApproval(chatId: String, requestId: String, decision: String) {}
            },
            callbacks = object : com.codegram.android.pty.SessionLifecycleCallbacks {
                override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
                override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, isStopped: Boolean) {}
                override fun onApprovalNeeded(chatId: String, request: com.codegram.android.data.ApprovalRequest) {}
                override fun onToast(message: String) {}
            }
        )
        assertFalse(mgr.isAutoFixSuppressed("chat-a"))
        mgr.hardCancelSession("chat-a", nowMs = 12_345L)
        assertTrue(mgr.isAutoFixSuppressed("chat-a"))
        assertEquals(12_345L, mgr.cancelledAtMs("chat-a"))
        assertFalse("Other parallel chats must never be suppressed", mgr.isAutoFixSuppressed("chat-b"))
        mgr.clearAutoFixSuppression("chat-a")
        assertFalse(mgr.isAutoFixSuppressed("chat-a"))
    }

    @Test
    fun chatTaskRepoIsolation_chatHasNullRepoAndScratchDirWhileTaskPreservesRepo() {
        val iso = com.codegram.android.data.ChatTaskIsolation
        val selectedRepo = "firstcompile-ai/CodeGram"
        val selectedBranch = "main"

        // Chat mode NEVER inherits repo or branch and runs in $HOME/chats/<chatId>
        assertNull(iso.resolveRepoForMode(com.codegram.android.data.SessionMode.CHAT, selectedRepo))
        assertNull(iso.resolveBranchForMode(com.codegram.android.data.SessionMode.CHAT, selectedBranch))
        assertEquals(
            "/root/chats/chat-99",
            iso.resolveWorkingDirectory("/root", com.codegram.android.data.SessionMode.CHAT, "chat-99", selectedRepo)
        )

        // Task mode preserves selected repo & uses isolated repo workspace
        assertEquals(selectedRepo, iso.resolveRepoForMode(com.codegram.android.data.SessionMode.TASK, selectedRepo))
        assertEquals(selectedBranch, iso.resolveBranchForMode(com.codegram.android.data.SessionMode.TASK, selectedBranch))
        assertEquals(
            "/root/workspaces/task-1/CodeGram",
            iso.resolveWorkingDirectory("/root", com.codegram.android.data.SessionMode.TASK, "task-1", selectedRepo)
        )

        // Chat top bar hides repo subtitle strictly in Chat mode
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("if (sessionMode == SessionMode.TASK)"))
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertTrue(dbSrc.contains("repo_full_name TEXT"))
        assertTrue(dbSrc.contains("last_stopped_by_user INTEGER NOT NULL DEFAULT 0"))
        assertTrue(dbSrc.contains("fun markConversationStopped("))
    }

    @Test
    fun interviewTriggerDetector_masterPromptAndAppRequestsTriggerAndSkipBypasses() {
        val det = com.codegram.android.data.InterviewTriggerDetector
        // Mandatory popup interview triggers (EN, Hinglish, Hindi Devanagari, verb-first & noun-first)
        assertTrue(det.shouldTriggerPopupInterview("mujhe master prompt banana hai ek notes app ka"))
        assertTrue(det.shouldTriggerPopupInterview("notes app ka prompt"))
        assertTrue(det.shouldTriggerPopupInterview("master prompt do"))
        assertTrue(det.shouldTriggerPopupInterview("create a master prompt for a todo app"))
        assertTrue(det.shouldTriggerPopupInterview("build a notes app"))
        assertTrue(det.shouldTriggerPopupInterview("ek website banana hai portfolio ke liye"))
        assertTrue(det.shouldTriggerPopupInterview("interview lo pehle"))
        assertTrue(det.shouldTriggerPopupInterview("मुझे एक नोट्स ऐप का मास्टर प्रॉम्प्ट बनाना है"))

        // Simple greetings & explicit skip phrases bypass cleanly
        assertFalse(det.shouldTriggerPopupInterview("hi"))
        assertFalse(det.shouldTriggerPopupInterview("thanks"))
        assertFalse(det.shouldTriggerPopupInterview("mujhe notes app ka master prompt do, skip interview"))
        assertFalse(det.shouldTriggerPopupInterview("without interview build a notes app"))
        assertFalse(det.shouldTriggerPopupInterview("interview mat lo seedhe prompt do"))

        // Confirmation replies for the post-interview summary gate
        assertTrue(det.isConfirmationReply("yes"))
        assertTrue(det.isConfirmationReply("haan"))
        assertTrue(det.isConfirmationReply("prompt do"))
        assertTrue(det.isConfirmationReply("Generate Master Prompt"))
        assertFalse(det.isConfirmationReply("actually add dark mode and cloud auth with Google login and offline sync"))

        // Kickoff prompt must NOT re-trigger Turn 1 interview gate and must forbid placeholders
        val spec = com.codegram.android.data.InterviewSpec(
            projectType = "master_prompt",
            title = "Notes App",
            language = "hinglish",
            questions = listOf(com.codegram.android.data.InterviewQuestion("q1", "Platform?", listOf("Android Kotlin")))
        )
        val answers = listOf(com.codegram.android.data.InterviewAnswer("q1", "Platform?", listOf("Android Kotlin"), ""))
        val kickoff = com.codegram.android.data.InterviewParser.buildKickoffPrompt(
            originalRequest = "mujhe master prompt banana hai ek notes app ka",
            spec = spec,
            answers = answers,
            skipped = false
        )
        assertFalse(det.shouldTriggerPopupInterview(kickoff))
        assertTrue(kickoff.contains("ZERO `[placeholder]` brackets"))
        assertTrue(kickoff.contains("Downloads/CodeGram/prompts/notes-app-master-prompt.md"))

        // Turn 1 guidance forbids generic placeholders & runs in both Chat and Task modes (not gated on repoSlug)
        val guidance = com.codegram.android.data.InterviewParser.buildInterviewGuidanceBlock("mujhe master prompt banana hai ek notes app ka")
        assertTrue(guidance.contains("[Web / Mobile / Desktop]"))
        assertTrue(guidance.contains("STRICTLY FORBIDDEN"))

        val lockedAwait = com.codegram.android.data.InterviewParser.buildLockedRequirementsMarkdown(
            spec = spec,
            answers = answers,
            skipped = false,
            awaitingConfirmation = true
        )
        assertTrue(lockedAwait.contains("Awaiting confirmation"))

        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertFalse(appSrc.contains("shouldInjectInterviewGuidance(request.promptText) && request.repoSlug.isNotBlank()"))
        assertTrue(appSrc.contains("confirmPendingInterviewAndGenerate"))
        val uiSrc = resolveSource("com/codegram/android/ui/chat/InterviewAndDeliverableUi.kt").readText()
        assertTrue(uiSrc.contains("Skip all"))
    }

    @Test
    fun checklistBarIsolation_neverScrapesMarkdownAndShowsForStructuredPlans() {
        val sampleItems = listOf(
            com.codegram.android.data.TaskChecklistItem("t1", "Cloud sync & user authentication", done = false, active = true)
        )
        // Hidden whenever no structured plan exists
        assertFalse(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.CHAT, true, emptyList()))
        assertFalse(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.TASK, true, emptyList()))
        assertFalse(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.TASK, false, emptyList()))
        // Visible in both Chat and Task modes whenever structured plan items exist
        assertTrue(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.CHAT, true, sampleItems))
        assertTrue(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.CHAT, false, sampleItems))
        assertTrue(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.TASK, true, sampleItems))
        assertTrue(com.codegram.android.data.ChecklistBarPolicy.shouldShow(com.codegram.android.data.SessionMode.TASK, false, sampleItems))

        // ChatScreen must NEVER scrape assistant Markdown checkboxes into the input-bar plan card
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse(chatSrc.contains("TaskChecklistParser.parseFromMarkdown("))
        assertTrue(chatSrc.contains("ChecklistBarPolicy.shouldShow(sessionMode, isGenerating, livePlanItems)"))
    }

    @Test
    fun interviewBlockSanitizer_stripsStreamingAndCompleteJsonPreservingNormalCode() {
        val san = com.codegram.android.data.InterviewBlockSanitizer

        // 1. Partial/unclosed streaming codegram-interview fence
        val streamingPartial = """
            Tailoring your PDF now.
            ```codegram-interview
            {"project_type":"pdf","title":"Custom PDF","questions":[{"id":"q1","text":"Topic?","allow_custom":true
        """.trimIndent()
        assertTrue(san.containsInProgressInterviewBlock(streamingPartial))
        val cleanedPartial = san.sanitizeForDisplay(streamingPartial)
        assertEquals("Tailoring your PDF now.", cleanedPartial)
        assertFalse(cleanedPartial.contains("project_type"))
        assertFalse(cleanedPartial.contains("codegram-interview"))

        // 2. Complete fenced codegram-interview block
        val completeFenced = """
            Quick questions first:
            ```codegram-interview
            {"project_type":"pdf","title":"Custom PDF","language":"en","questions":[{"id":"q1","text":"Audience?","options":["Students","Pros"],"allow_custom":true}]}
            ```
            Let me know!
        """.trimIndent()
        assertFalse(san.containsInProgressInterviewBlock(completeFenced))
        val cleanedFenced = san.sanitizeForDisplay(completeFenced)
        assertEquals("Quick questions first:\n\nLet me know!", cleanedFenced)
        assertFalse(cleanedFenced.contains("allow_custom"))

        // 3. Raw unfenced JSON is NOT matched: only codegram-interview/codegram_interview fences match
        val rawUnfenced = """
            Before generating:
            {"project_type":"master_prompt","title":"Notes App","questions":[{"id":"q1","text":"Theme?","allow_custom":true}]}
        """.trimIndent()
        val (fallbackSpec, cleanedRaw) = san.extractInterviewSpecFallback(rawUnfenced)
        assertNull(fallbackSpec)
        assertEquals(rawUnfenced, cleanedRaw)
        assertFalse(san.containsAnyInterviewSchema(rawUnfenced))
        assertFalse(san.containsInProgressInterviewBlock(rawUnfenced))

        // 4. Partial raw streaming JSON without fence stays untouched
        val partialRaw = """{"project_type":"pdf","questions":[{"id":"q1","text":"Style?","allow_custom":true"""
        assertFalse(san.containsInProgressInterviewBlock(partialRaw))
        assertEquals(partialRaw, san.sanitizeForDisplay(partialRaw))

        // 4b. Case-insensitive codegram fences incl. mid-stream before closing fence
        val upperPartial = "Working...\n```CODEGRAM_INTERVIEW\n{\"project_type\":\"pdf\",\"questions\":[{\"text\":\"Theme?\""
        assertTrue(san.containsInProgressInterviewBlock(upperPartial))
        assertEquals("Working...", san.sanitizeForDisplay(upperPartial))
        val upperComplete = "Intro\n```CodeGram-Interview\n{\"project_type\":\"pdf\",\"title\":\"X\",\"questions\":[{\"id\":\"q1\",\"text\":\"Theme?\",\"options\":[\"Dark\"]}]}\n```\nDone"
        val (upperSpec, upperCleaned) = san.extractInterviewSpecFallback(upperComplete)
        assertNotNull(upperSpec)
        assertEquals("Theme?", upperSpec!!.questions[0].text)
        assertEquals("Intro\n\nDone", upperCleaned)
        assertFalse(san.containsUnparsedInterviewBlock(upperComplete))

        // 5. Normal kotlin, python, and JSON blocks (even with questions schema keys) remain 100% untouched
        val normalCode = """
            ```kotlin
            fun hello() = "world"
            ```
            ```python
            print({"status": "ok"})
            ```
            ```json
            {"name": "CodeGram", "version": "1.0", "private": true, "questions": [{"text": "Q?", "options": ["A"]}]}
            ```
            {"project_type":"pdf","questions":[{"id":"q1","text":"Theme?","allow_custom":true}]}
        """.trimIndent()
        assertFalse(san.containsInProgressInterviewBlock(normalCode))
        assertFalse(san.containsAnyInterviewSchema(normalCode))
        assertEquals(normalCode, san.sanitizeForDisplay(normalCode))
        val (normalSpec, _) = san.extractInterviewSpecFallback(normalCode)
        assertNull(normalSpec)

        // 6. Invalid codegram-interview JSON is sanitized (hidden) and flagged for inline Retry error
        val invalidBlock = "Intro\n```codegram-interview\n{ \"questions\": [ ] }\n```"
        assertTrue(san.containsUnparsedInterviewBlock(invalidBlock))
        assertEquals("Intro", san.sanitizeForDisplay(invalidBlock))

        // ChatScreen uses InterviewBlockSanitizer (always sanitized, never raw JSON), shows Preparing questions...
        // and inline Retry error card wired to retryInvalidInterview.
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("InterviewBlockSanitizer.sanitizeForDisplay"))
        assertTrue(chatSrc.contains("PREPARING_QUESTIONS_LABEL"))
        assertFalse(chatSrc.contains("if (hasUnparsedInterview) {\n            strippedImages"))
        assertTrue(chatSrc.contains("onRetryInterviewFallback"))
        val interviewUiSrc = resolveSource("com/codegram/android/ui/chat/InterviewAndDeliverableUi.kt").readText()
        assertTrue(interviewUiSrc.contains("text = \"Retry\""))
        assertTrue(interviewUiSrc.contains("Questions could not be loaded"))
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("fun retryInvalidInterview("))
        assertTrue(appSrc.contains("Interview JSON Retry"))
        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vmSrc.contains("fun retryInvalidInterview("))
    }

    @Test
    fun interviewDispatchGuard_singleCardZeroLeakAtomicAndBypassGate() {
        val guard = com.codegram.android.data.InterviewDispatchGuard()
        val spec = com.codegram.android.data.InterviewSpec(
            projectType = "pdf",
            title = "Custom PDF Specification",
            language = "en",
            questions = listOf(com.codegram.android.data.InterviewQuestion("q1", "Pages?", listOf("5 pages"), allowCustom = true))
        )
        val skippedState = com.codegram.android.data.InterviewWizardState(
            spec = spec,
            originalPrompt = "create a pdf file"
        ).skipAndBuildNow()

        // Atomic single-fire guard blocks rapid duplicate taps
        assertTrue(guard.tryAcquire())
        assertFalse(guard.tryAcquire())
        assertTrue(guard.isLocked())

        val payload = guard.buildPayload(skippedState)
        assertTrue(payload.bypassInterviewGate)
        assertTrue(payload.skipUserMessageInsert)
        assertTrue(payload.visibleSummaryCard.startsWith(com.codegram.android.data.InterviewParser.LOCKED_CARD_MARKER))
        assertTrue(payload.visibleSummaryCard.contains("Custom PDF Specification"))
        assertTrue(payload.visibleSummaryCard.contains("Skipped remaining"))
        assertFalse(payload.visibleSummaryCard.contains("Execution requirements:"))
        assertFalse(payload.visibleSummaryCard.contains("Do NOT emit another"))
        assertTrue(payload.hiddenBackendPrompt.contains("Do NOT emit another `codegram-interview` block"))

        // Guard resets cleanly for next interview
        guard.reset()
        assertFalse(guard.isLocked())
        assertTrue(guard.tryAcquire())

        // Verify SessionExecutionManager supports hiddenBackendPrompt + bypassInterviewGate + skipUserMessageInsert
        val semSrc = resolveSource("com/codegram/android/pty/SessionExecutionManager.kt").readText()
        assertTrue(semSrc.contains("val hiddenBackendPrompt: String? = null"))
        assertTrue(semSrc.contains("val bypassInterviewGate: Boolean = false"))
        assertTrue(semSrc.contains("val skipUserMessageInsert: Boolean = false"))
        assertTrue(semSrc.contains("if (!request.skipUserMessageInsert)"))

        // Verify CodeGramApp uses atomic dispatch guard, bypass directive, and self-healing retry
        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(appSrc.contains("if (request.bypassInterviewGate)"))
        assertTrue(appSrc.contains("BYPASS_EXECUTION_DIRECTIVE"))
        assertTrue(appSrc.contains("allowInterviewAutoRetry"))
        assertTrue(appSrc.contains("if (bypassInterviewGate && hasLeakedSchema)"))
        assertTrue(appSrc.contains("skipUserMessageInsert = payload.skipUserMessageInsert"))
        assertTrue(appSrc.contains("hiddenBackendPrompt = payload.hiddenBackendPrompt"))
    }

    @Test
    fun assistantStreamDeduplication_neverDuplicatesDeltasOrFinalResult() {
        val acc = com.codegram.android.data.AssistantStreamAccumulator

        // 1. Incremental deltas + final full TurnResult replace instead of appending 2x/3x
        var buf = ""
        buf = acc.mergeToken(buf, "Your coding guide PDF ")
        buf = acc.mergeToken(buf, "is ready to open right now.")
        assertEquals("Your coding guide PDF is ready to open right now.", buf)

        val afterFinalReplay = acc.mergeFinalText(buf, "Your coding guide PDF is ready to open right now.")
        assertEquals("Your coding guide PDF is ready to open right now.", afterFinalReplay)

        // 2. Cumulative snapshot arriving as a Token replaces instead of doubling
        val afterSnapshot = acc.mergeToken(
            "Your coding guide PDF ",
            "Your coding guide PDF is ready to open right now."
        )
        assertEquals("Your coding guide PDF is ready to open right now.", afterSnapshot)

        // 3. Repeated full response 3x back-to-back collapses to 1x
        val sentence = "Your detailed coding handbook PDF is ready! Tap Open to read it."
        val triple = "$sentence\n\n$sentence\n\n$sentence"
        assertEquals(sentence, acc.deduplicateRepeatedBlocks(triple))

        // 4. Duplicate paragraph block inside final text collapses cleanly
        val dupPara = "Intro line.\n\nThis is a detailed paragraph that should only ever appear once.\n\nThis is a detailed paragraph that should only ever appear once."
        assertEquals(
            "Intro line.\n\nThis is a detailed paragraph that should only ever appear once.",
            acc.deduplicateRepeatedBlocks(dupPara)
        )

        // 5. SessionExecutionManager wires AssistantStreamAccumulator instead of raw concatenation
        val semSrc = resolveSource("com/codegram/android/pty/SessionExecutionManager.kt").readText()
        assertTrue(semSrc.contains("AssistantStreamAccumulator.mergeToken"))
        assertTrue(semSrc.contains("AssistantStreamAccumulator.deduplicateRepeatedBlocks"))
    }

    @Test
    fun chatModeClutterFilter_hidesCodingClutterAndEngineeringEssayInChatMode() {
        val filter = com.codegram.android.data.ChatModeClutterFilter
        val chat = com.codegram.android.data.SessionMode.CHAT
        val task = com.codegram.android.data.SessionMode.TASK

        // Collapsed activity header, diffs, Undo, raw file chips & engineering report strictly hidden in Chat
        assertFalse(filter.shouldShowCollapsedActivityHeader(chat, hasActivitySteps = true, isStreaming = false))
        assertTrue(filter.shouldShowCollapsedActivityHeader(task, hasActivitySteps = true, isStreaming = false))
        assertFalse(filter.shouldShowDiffCard(chat, 3))
        assertTrue(filter.shouldShowDiffCard(task, 3))
        assertFalse(filter.shouldShowUndoButton(chat, true, "abc123"))
        assertTrue(filter.shouldShowUndoButton(task, true, "abc123"))
        assertFalse(filter.shouldShowRawFileChips(chat))
        assertTrue(filter.shouldShowRawFileChips(task))
        assertFalse(filter.shouldIncludeEngineeringReport(chat))
        assertTrue(filter.shouldIncludeEngineeringReport(task))

        // Helper .py/.sh scripts filtered from Chat deliverables while real PDF/HTML stay
        val mixed = listOf(
            "/root/chats/c1/generate_resume_pdf.py",
            "/root/chats/c1/coding-guide.pdf",
            "/root/chats/c1/build.sh"
        )
        assertEquals(listOf("/root/chats/c1/coding-guide.pdf"), filter.filterDeliverableCandidates(mixed, chat))
        assertEquals(mixed, filter.filterDeliverableCandidates(mixed, task))

        // Noisy paths & 4-section engineering report stripped in Chat mode
        val noisy = """
            Your coding guide is ready! Let me know if you want extra examples.
            Generated via generate_resume_pdf.py
            Saved to /root/chats/c1/coding-guide.pdf

            ### 1. What Was Built
            Huge engineering essay here.
        """.trimIndent()
        val clean = filter.stripChatModePathsAndNoise(noisy, chat)
        assertTrue(clean.contains("Your coding guide is ready!"))
        assertFalse(clean.contains("generate_resume_pdf.py"))
        assertFalse(clean.contains("/root/chats/c1/"))
        assertFalse(clean.contains("What Was Built"))

        // Chat-mode kickoff prompt omits 4-section engineering essay
        val spec = com.codegram.android.data.InterviewSpec(projectType = "pdf", title = "Coding Guide")
        val chatKickoff = com.codegram.android.data.InterviewParser.buildKickoffPrompt(
            "ek pdf file bana",
            spec,
            emptyList(),
            skipped = true,
            sessionMode = chat
        )
        assertFalse(chatKickoff.contains("What Was Built"))
        assertTrue(chatKickoff.contains("1 to 2 line summary"))

        // Hinglish Turn-1 "ek pdf file bana" auto-triggers interview gate
        assertTrue(com.codegram.android.data.InterviewTriggerDetector.shouldTriggerPopupInterview("ek pdf file bana"))
        assertTrue(com.codegram.android.data.InterviewTriggerDetector.shouldTriggerPopupInterview("ek html website bana"))
    }

    @Test
    fun deliverableCardTransition_creatingToReadyUpdatesInPlace() {
        val logic = com.codegram.android.data.DeliverableCardTransitionLogic
        val chat = com.codegram.android.data.SessionMode.CHAT

        // Prompt keywords alone NEVER create a fake card (even while streaming)
        val noFake = logic.resolveCardState(
            sessionMode = chat,
            isStreaming = true,
            userPrompt = "ek pdf file bana coding guide par",
            toolSteps = emptyList(),
            readyArtifact = null
        )
        assertEquals(com.codegram.android.data.DeliverableCardState.Hidden, noFake)

        // Real active write tool step -> CreatingDocument card derived from actual tool target
        val writingStep = com.codegram.android.data.ToolStep(
            id = "t1",
            label = "Writing coding-guide.pdf",
            status = com.codegram.android.data.StepStatus.RUNNING,
            kind = "edit",
            command = "/root/workspace/coding-guide.pdf"
        )
        val creating = logic.resolveCardState(
            sessionMode = chat,
            isStreaming = true,
            userPrompt = "user prompt ignored by card logic",
            toolSteps = listOf(writingStep),
            readyArtifact = null
        )
        assertTrue(creating is com.codegram.android.data.DeliverableCardState.CreatingDocument)
        val cDoc = creating as com.codegram.android.data.DeliverableCardState.CreatingDocument
        assertEquals("PDF", cDoc.badgeText)
        assertEquals("Generating PDF...", cDoc.statusText)

        // Failed/stopped tool step -> NO card
        val failedStep = writingStep.copy(id = "t2", status = com.codegram.android.data.StepStatus.ERROR)
        val afterFail = logic.resolveCardState(
            sessionMode = chat,
            isStreaming = true,
            userPrompt = "ek pdf file bana",
            toolSteps = listOf(failedStep),
            readyArtifact = null
        )
        assertEquals(com.codegram.android.data.DeliverableCardState.Hidden, afterFail)

        // Real file written on disk -> transitions in-place to Ready with timestamp · size
        val artifact = com.codegram.android.data.CanvasArtifact(
            id = "a1",
            messageId = "m1",
            title = "Coding Guide",
            fileName = "coding-guide.pdf",
            guestPath = "/root/chats/c1/coding-guide.pdf",
            hostPath = "/host/coding-guide.pdf",
            type = com.codegram.android.data.CanvasArtifactType.PDF,
            sizeBytes = 26 * 1024L,
            category = com.codegram.android.data.DeliverableCategory.DOCS,
            savedDisplayPath = "Downloads/CodeGram/docs/coding-guide.pdf",
            updatedAt = 1798358400000L
        )
        val ready = logic.resolveCardState(
            sessionMode = chat,
            isStreaming = false,
            userPrompt = "ek pdf file bana coding guide par",
            toolSteps = emptyList(),
            readyArtifact = artifact
        )
        assertTrue(ready is com.codegram.android.data.DeliverableCardState.Ready)
        val rDoc = ready as com.codegram.android.data.DeliverableCardState.Ready
        assertEquals("Coding Guide", rDoc.artifact.title)
        assertTrue(rDoc.subtitle.contains("26 KB"))

        // Idle with no artifact -> Hidden
        val hidden = logic.resolveCardState(chat, isStreaming = false, userPrompt = "hi", toolSteps = emptyList(), readyArtifact = null)
        assertEquals(com.codegram.android.data.DeliverableCardState.Hidden, hidden)
    }

    @Test
    fun deliverableDetection_realDiskDiffIgnoredNoiseAndExactMimeBadges() {
        val det = com.codegram.android.data.DeliverableDetectionLogic

        // Ignored VCS/build/cache/dependency/temp paths are strictly excluded
        assertTrue(det.isIgnoredPath("/root/workspace/.git/config"))
        assertTrue(det.isIgnoredPath("/root/workspace/build/out.pdf"))
        assertTrue(det.isIgnoredPath("/root/workspace/.gradle/tmp.md"))
        assertTrue(det.isIgnoredPath("/root/workspace/node_modules/pkg/readme.md"))
        assertTrue(det.isIgnoredPath("/root/workspace/.cache/page.html"))
        assertTrue(det.isIgnoredPath("/root/workspace/tmp/output.png"))
        assertTrue(det.isIgnoredPath("/root/workspace/debug.log"))
        assertTrue(det.isIgnoredPath("/root/workspace/.hidden.md"))
        assertFalse(det.isIgnoredPath("/root/workspace/index.html"))
        assertFalse(det.isIgnoredPath("/root/workspace/docs/report.pdf"))
        assertFalse(det.isIgnoredPath("/root/.codegram_generated_images/abc.png"))

        // Snapshot + before/after diff detects ONLY real non-empty supported files
        val root = java.io.File(System.getProperty("java.io.tmpdir") ?: "/tmp", "cg-deliv-${System.nanoTime()}").apply { mkdirs() }
        try {
            val before = det.snapshotDirectory(root)
            java.io.File(root, ".git").apply { mkdirs() }.let { g ->
                java.io.File(g, "config").writeText("secret")
            }
            java.io.File(root, "build").apply { mkdirs() }.let { b ->
                java.io.File(b, "junk.txt").writeText("junk")
            }
            java.io.File(root, "index.html").writeText("<!doctype html><html><title>Real Page</title></html>")
            java.io.File(root, "report.pdf").writeBytes("%PDF-1.4\n%real-pdf".toByteArray())
            java.io.File(root, "pic.png").writeBytes(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
            )
            java.io.File(root, "empty.md").writeText("")
            val changed = det.detectChangedFiles(before, root)
            val rels = changed.map { it.name }.toSet()
            assertTrue("index.html" in rels)
            assertTrue("report.pdf" in rels)
            assertTrue("pic.png" in rels)
            assertFalse("junk.txt" in rels)
            assertFalse("config" in rels)
            assertFalse("empty.md" in rels)

            // Second diff with no changes yields nothing
            val after = det.snapshotDirectory(root)
            assertTrue(det.detectChangedFiles(after, root).isEmpty())

            // Disk MIME sniffing + exact badge mapping
            assertEquals("application/pdf", det.probeMimeType(java.io.File(root, "report.pdf")))
            assertEquals("image/png", det.probeMimeType(java.io.File(root, "pic.png")))
            assertEquals("IMG", det.badgeForFileName("pic.png", "image/png"))
            assertEquals("PDF", det.badgeForFileName("report.pdf", "application/pdf"))
            assertEquals("HTML", det.badgeForFileName("index.html", "text/html"))
            assertEquals("MD", det.badgeForFileName("notes.md", "text/markdown"))
            assertEquals("TXT", det.badgeForFileName("notes.txt", "text/plain"))
            assertEquals("IMG", det.badgeForFile(java.io.File(root, "pic.png")))
        } finally {
            root.deleteRecursively()
        }

        // Failed / stopped / cancelled tool calls never count as successful deliverables
        assertTrue(det.isSuccessfulToolResult(true, com.codegram.android.data.StepStatus.DONE, 0))
        assertTrue(det.isSuccessfulToolResult(true, com.codegram.android.data.StepStatus.DONE, null))
        assertFalse(det.isSuccessfulToolResult(false, com.codegram.android.data.StepStatus.ERROR, 1))
        assertFalse(det.isSuccessfulToolResult(true, com.codegram.android.data.StepStatus.STOPPED, null))
        assertFalse(det.isSuccessfulToolResult(true, com.codegram.android.data.StepStatus.ERROR, null))

        // Native PDF export detector never guesses from user prompt keywords
        val pdfDet = com.codegram.android.data.NativePdfExportDetector
        assertFalse(pdfDet.isHtmlPdfExportSource("index.html", "<html><body>Site</body></html>", "make a pdf report"))
        assertTrue(pdfDet.isHtmlPdfExportSource("report-pdf.html", "<html></html>", ""))
        assertTrue(pdfDet.isHtmlPdfExportSource("page.html", "<!-- codegram-pdf-export --><html></html>", ""))

        // Prompt engine strict delivery + honest image unavailability rules
        val sysPrompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/workspace"
        )
        assertTrue(sysPrompt.contains("Exact Requested Deliverable Only"))
        assertTrue(sysPrompt.contains("NEVER substitute Markdown"))
        assertTrue(sysPrompt.contains("image generation tool is unavailable"))
        assertTrue(com.codegram.android.agents.CodingAgentSystemPromptEngine.PROMPT_VERSION == "3.1")
    }

    @Test
    fun zeroDuplicateTurn_freshBufferNoOldPrependAndCanonicalDedup() {
        val h = com.codegram.android.pty.ActiveSessionHandle(
            chatId = "c1",
            title = "PDF Chat",
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/chats/c1"
        )
        // Layer 2: fresh empty turnBuffer & turnArtifacts per turn_id (zero old-turn prepend)
        h.turnBuffer.append("Perfect! Aapka PDF bana deta hoon.")
        h.resetTurnState("turn-2")
        assertEquals("turn-2", h.activeTurnId)
        assertEquals("", h.turnBuffer.toString())
        assertTrue(h.turnArtifacts.isEmpty())

        // Duplicate canonical file artifact collapses strictly to 1 entry
        val a1 = com.codegram.android.data.CanvasArtifact(
            id = "1", messageId = "m2", title = "Guide", fileName = "guide.pdf",
            guestPath = "/root/chats/c1/guide.pdf", hostPath = "/host/guide.pdf",
            type = com.codegram.android.data.CanvasArtifactType.PDF, sizeBytes = 1024L,
            category = com.codegram.android.data.DeliverableCategory.DOCS, savedDisplayPath = "Downloads/CodeGram/docs/guide.pdf"
        )
        val a2 = a1.copy(id = "2")
        h.recordTurnArtifact(a1)
        h.recordTurnArtifact(a2)
        assertEquals(1, h.turnArtifacts.size)

        // Streaming + Final TurnResult replaces idempotently (zero 2x/3x duplication)
        val acc = com.codegram.android.data.AssistantStreamAccumulator
        val merged = acc.mergeToken("Guide ready. ", "Guide ready. Tap Open.")
        assertEquals("Guide ready. Tap Open.", merged)
        assertEquals("Guide ready. Tap Open.", acc.mergeFinalText(merged, "Guide ready. Tap Open."))

        // Layer 1 (runner turn_id) & Layer 3 (LazyColumn distinctBy id)
        val pySrc = File(resolveSource("com/codegram/android/CodeGramApp.kt").parentFile!!.parentFile!!.parentFile!!.parentFile!!.parentFile!!, "assets/runtime/agent_stdio_runner.py").readText()
        assertTrue(pySrc.contains("\"turn_id\": turn_id"))
        assertTrue(pySrc.contains("ev_turn_id != cur_turn_id"))
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("messages.distinctBy { it.id }"))
    }

    @Test
    fun realThoughtHoldState_noFakeWritingFallbackAndHoldsUntilNextRealThought() {
        val tracker = com.codegram.android.data.RealThoughtHoldTracker

        // Before any real thought arrives -> empty (renders ONLY 3x3 sapphire dot matrix)
        assertEquals("", tracker.resolveDisplayedThought(true, false, false, "", ""))

        // Real thought arrives -> shown cleanly with trailing ...
        val t1 = tracker.resolveDisplayedThought(true, false, false, "**Structuring PDF layout**", "")
        assertEquals("Structuring PDF layout...", t1)

        // Pause between tool calls with no new thought -> HOLDS exact previous real thought
        val held = tracker.resolveDisplayedThought(true, false, false, "", t1)
        assertEquals(t1, held)

        // Next real thought arrives -> replaces smoothly
        val t2 = tracker.resolveDisplayedThought(true, false, false, "Generating styled HTML tables", held)
        assertEquals("Generating styled HTML tables...", t2)

        // Final answer or Deliverable CardView begins -> hides cleanly
        assertEquals("", tracker.resolveDisplayedThought(true, true, false, "Still thinking", t2))
        assertEquals("", tracker.resolveDisplayedThought(true, false, true, "Still thinking", t2))
        assertEquals("", tracker.resolveDisplayedThought(false, false, false, "Done", t2))

        // Zero fake "Writing response..." fallback anywhere in MarkdownRenderer.kt
        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertFalse(mdSrc.contains("\"Writing response\\u2026\""))
        assertTrue(mdSrc.contains("Brush.linearGradient("))
        assertTrue(mdSrc.contains("fun MatrixNeonGlintThoughtRow("))
    }

    @Test
    fun interviewPopupLifecycle_turn1PopupAutoCancelAndRespondedCard() {
        val det = com.codegram.android.data.InterviewTriggerDetector
        assertTrue(det.shouldTriggerPopupInterview("ek pdf file bana"))
        assertTrue(det.shouldTriggerPopupInterview("ek html website bana"))
        assertTrue(det.shouldTriggerPopupInterview("create a resume pdf"))
        assertTrue(det.shouldTriggerPopupInterview("notes app ka master prompt banana hai"))
        assertTrue(det.shouldTriggerPopupInterview("write a .md guide"))

        // Auto-cancel pending interview on direct user reply OR deliverable already created
        val guard = com.codegram.android.data.InterviewDispatchGuard()
        assertTrue(guard.shouldAutoCancelPendingInterview(true, hasDirectUserReply = true, hasDeliverableCreated = false))
        assertTrue(guard.shouldAutoCancelPendingInterview(true, hasDirectUserReply = false, hasDeliverableCreated = true))
        assertFalse(guard.shouldAutoCancelPendingInterview(false, hasDirectUserReply = true, hasDeliverableCreated = true))
        assertFalse(guard.shouldAutoCancelPendingInterview(true, hasDirectUserReply = false, hasDeliverableCreated = false))

        // Native-popup-only contract forbids plain-text numbered / A) B) C) questions
        val guidance = com.codegram.android.data.InterviewParser.buildInterviewGuidanceBlock("ek pdf file bana")
        assertTrue(guidance.contains("HARD NATIVE-POPUP-ONLY CONTRACT"))
        assertTrue(guidance.contains("Native") || guidance.contains("codegram-interview"))

        // Native HTML-to-PDF detector recognizes export sources
        val pdfDet = com.codegram.android.data.NativePdfExportDetector
        assertTrue(pdfDet.isHtmlPdfExportSource("guide-pdf.html", "<html></html>"))
        assertTrue(pdfDet.isHtmlPdfExportSource("report.html", "<!-- codegram-pdf-export --><html></html>"))
        assertEquals("guide.pdf", pdfDet.targetPdfFileName("guide-pdf.html"))
        assertFalse(pdfDet.isHtmlPdfExportSource("portfolio.html", "<html></html>", "build a portfolio website"))

        // Gemini-style Responded to N questions expandable card
        val uiSrc = resolveSource("com/codegram/android/ui/chat/InterviewAndDeliverableUi.kt").readText()
        assertTrue(uiSrc.contains("Responded to \$count"))
        assertTrue(uiSrc.contains("ic_chevron_up"))
        assertTrue(uiSrc.contains("ic_chevron_down"))
    }

    @Test
    fun chatNoRedirectAndUiGuards_staysInChatCopyRulesLinksPencilAndColdHomeDraft() {
        val chatMode = com.codegram.android.data.SessionMode.CHAT
        // Zero Chat -> Task auto-redirect
        assertEquals(chatMode, com.codegram.android.data.SessionModeLogic.resolveModeForPrompt(chatMode, "ek website banao"))
        assertEquals(chatMode, com.codegram.android.data.SessionModeLogic.resolveModeForPrompt(chatMode, "create an HTML page"))
        assertEquals(chatMode, com.codegram.android.data.SessionModeLogic.resolveModeForPrompt(chatMode, "build a notes app"))

        // Smart Copy button policy: message-level Copy removed from ALL regular replies (long-press copies single msg)
        val copy = com.codegram.android.data.ChatCopyButtonPolicy
        assertFalse(copy.shouldShowCopyButton("Bas yeh details bata dijiye.", hasDeliverableCard = false, isStreaming = false))
        assertFalse(copy.shouldShowCopyButton("Stopped.", hasDeliverableCard = false, isStreaming = false))
        assertFalse(copy.shouldShowCopyButton("Aapka PDF ready hai! Batayein agar koi edit chahiye.", hasDeliverableCard = true, isStreaming = false))
        assertFalse(copy.shouldShowCopyButton("Hello! How can I help you today?", hasDeliverableCard = false, isStreaming = false))
        assertFalse(copy.shouldShowCopyButton("Kotlin coroutines use structured concurrency so every launched child job cancels cleanly with its parent scope.\n\nUse viewModelScope for UI work and Dispatchers.IO for disk or network operations.\nAlways handle CancellationException cleanly and avoid blocking main threads during file I/O or network calls.\nKeep repositories stateless and testable with injected coroutine dispatchers.", hasDeliverableCard = false, isStreaming = false))

        // Clean broken (file:///) link sanitizer
        assertEquals(
            "Saved CodeGram_Sample_Test_Report.pdf successfully.",
            com.codegram.android.data.LinkSanitizer.stripBrokenFileLinks("Saved [CodeGram_Sample_Test_Report.pdf](file:///) successfully.")
        )

        // Context-aware Pencil icon hidden on Home, visible inside open conversations
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("HIDDEN on Home (activeChatId == null)"))
        assertTrue(chatSrc.contains("object UserBubbleTokens"))
        assertTrue(chatSrc.contains("MaterialTheme.colorScheme.onSurface"))
        assertTrue(chatSrc.contains("LinkSanitizer.stripBrokenFileLinks("))
        assertTrue(chatSrc.contains("SelectionContainer {"))
        val themeSrc = resolveSource("com/codegram/android/ui/theme/CodeGramTheme.kt").readText()
        assertTrue(themeSrc.contains("LocalTextSelectionColors provides selectionColors"))
        assertTrue(themeSrc.contains("0xFF4C8BF5"))

        // Cold launch lands cleanly on Chat Home while History menu shows Draft badge & restores per-chat SQLite draft
        val vmSrc = resolveSource("com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vmSrc.contains("activeConversationId = null"))
        assertTrue(vmSrc.contains("db.listDraftChatIds()"))
        val drawerSrc = resolveSource("com/codegram/android/ui/drawer/NavigationDrawerContent.kt").readText()
        assertTrue(drawerSrc.contains("draftChatIds: Set<String>"))
        assertTrue(drawerSrc.contains("text = \"Draft\""))
    }

    @Test
    fun htmlDeliverableLivePreviewCard_cachedSandboxSnapshotAndPreviewNavigation() {
        val logic = com.codegram.android.data.HtmlPreviewLogic
        val htmlArt = com.codegram.android.data.CanvasArtifact(
            id = "h1", messageId = "m1", title = "Landing Page", fileName = "index.html",
            guestPath = "/root/workspace/index.html", hostPath = "/files/workspace/index.html",
            type = com.codegram.android.data.CanvasArtifactType.HTML, sizeBytes = 2048L,
            category = com.codegram.android.data.DeliverableCategory.DOCS,
            savedDisplayPath = "Downloads/CodeGram/docs/index.html"
        )
        val htmArt = htmlArt.copy(
            id = "h2", fileName = "landing.htm", type = com.codegram.android.data.CanvasArtifactType.TEXT,
            guestPath = "/root/workspace/landing.htm", hostPath = "/files/workspace/landing.htm"
        )
        val pdfArt = htmlArt.copy(
            id = "h3", fileName = "guide.pdf", type = com.codegram.android.data.CanvasArtifactType.PDF,
            guestPath = "/root/workspace/guide.pdf", hostPath = "/files/workspace/guide.pdf"
        )

        // Any .html/.htm/index.html deliverable gets HTML preview card; others keep Open
        assertTrue(logic.isHtmlArtifact(htmlArt))
        assertTrue(logic.isHtmlArtifact(htmArt))
        assertFalse(logic.isHtmlArtifact(pdfArt))
        assertEquals("Preview", logic.cardActionLabel(htmlArt))
        assertEquals("Open", logic.cardActionLabel(pdfArt))
        assertEquals(com.codegram.android.data.CanvasTab.PREVIEW, com.codegram.android.data.CanvasArtifactLogic.defaultTabFor(htmlArt.type))

        // Ephemeral asset-loader origin only (no file://, no external hosts, https only)
        assertEquals(
            "https://appassets.androidplatform.net/codegram-preview/index.html",
            logic.previewUrl("/root/workspace/index.html")
        )
        assertTrue(logic.isAllowedPreviewUrl("https://appassets.androidplatform.net/codegram-preview/index.html?v=3"))
        assertTrue(logic.isAllowedPreviewUrl("https://appassets.androidplatform.net/codegram-preview/css/site.css"))
        assertFalse(logic.isAllowedPreviewUrl("http://appassets.androidplatform.net/codegram-preview/index.html"))
        assertFalse(logic.isAllowedPreviewUrl("file:///etc/passwd"))
        assertFalse(logic.isAllowedPreviewUrl("https://example.com/codegram-preview/index.html"))
        assertFalse(logic.isAllowedPreviewUrl("https://appassets.androidplatform.net/other/index.html"))

        // Strict on-disk containment for local CSS/JS/images via PathHandler
        val dir = Files.createTempDirectory("cg-html-preview").toFile()
        val htmlFile = File(dir, "index.html").apply { writeText("<!doctype html><html><body>Hello</body></html>") }
        val cssDir = File(dir, "css").apply { mkdirs() }
        val cssFile = File(cssDir, "site.css").apply { writeText("body{color:#000}") }
        assertEquals(htmlFile.canonicalFile, logic.resolveAllowedFile(dir, "index.html"))
        assertEquals(cssFile.canonicalFile, logic.resolveAllowedFile(dir, "css/site.css"))
        assertEquals(htmlFile.canonicalFile, logic.resolveAllowedFile(dir, "/codegram-preview/index.html"))
        assertNull(logic.resolveAllowedFile(dir, "../outside.txt"))
        assertNull(logic.resolveAllowedFile(dir, "..%2Foutside.txt"))
        assertNull(logic.resolveAllowedFile(dir, "css/../../outside.txt"))
        assertNull(logic.resolveAllowedFile(dir, "missing.css"))
        val outside = Files.createTempDirectory("cg-html-outside").toFile()
        val secret = File(outside, "secret.txt").apply { writeText("nope") }
        runCatching { Files.createSymbolicLink(File(dir, "escape.txt").toPath(), secret.toPath()) }
        assertNull(logic.resolveAllowedFile(dir, "escape.txt"))
        assertNull(logic.resolveAllowedFile(dir, "index\u0000.html"))

        // Local asset MIME types
        assertEquals("text/html", logic.mimeTypeForFile(File("index.html")))
        assertEquals("text/css", logic.mimeTypeForFile(File("site.css")))
        assertEquals("application/javascript", logic.mimeTypeForFile(File("app.js")))
        assertEquals("image/svg+xml", logic.mimeTypeForFile(File("logo.svg")))
        assertEquals("image/png", logic.mimeTypeForFile(File("hero.png")))

        // Snapshot cache key/state is derived from real disk metadata and stored as PNG cache files
        val k1 = logic.snapshotCacheKey("/files/index.html", 100L, 500L)
        val k2 = logic.snapshotCacheKey("/files/index.html", 101L, 500L)
        val k3 = logic.snapshotCacheKey("/files/index.html", 100L, 501L)
        assertNotEquals(k1, k2)
        assertNotEquals(k1, k3)
        val cacheFile = logic.snapshotCacheFile(File("/cache"), "/files/index.html", 100L, 500L)
        assertEquals("html_preview_snapshots", cacheFile.parentFile.name)
        assertTrue(cacheFile.name.endsWith(".png"))

        // Security + architecture source contracts
        val gradleFile = File("build.gradle.kts").takeIf { it.exists() } ?: File("app/build.gradle.kts")
        assertTrue(gradleFile.readText().contains("androidx.webkit:webkit:"))
        val sandboxSrc = resolveSource("com/codegram/android/ui/chat/HtmlPreviewSandbox.kt").readText()
        assertTrue(sandboxSrc.contains("WebViewAssetLoader.Builder()"))
        assertTrue(sandboxSrc.contains("addPathHandler(HtmlPreviewLogic.PREVIEW_PATH_PREFIX"))
        assertTrue(sandboxSrc.contains("blockNetworkLoads = true"))
        assertTrue(sandboxSrc.contains("allowFileAccess = false"))
        assertTrue(sandboxSrc.contains("allowContentAccess = false"))
        assertTrue(sandboxSrc.contains("allowUniversalAccessFromFileURLs = false"))
        assertTrue(sandboxSrc.contains("override fun shouldInterceptRequest("))
        assertTrue(sandboxSrc.contains("shouldOverrideUrlLoading"))
        assertTrue(sandboxSrc.contains("blockedResponse()"))
        assertFalse(sandboxSrc.contains("addJavascriptInterface"))
        assertFalse(sandboxSrc.contains("file://"))
        assertFalse(sandboxSrc.contains("loadUrl(\"http"))

        val snapSrc = resolveSource("com/codegram/android/ui/chat/HtmlPreviewSnapshot.kt").readText()
        assertTrue(snapSrc.contains("LruCache"))
        assertTrue(snapSrc.contains("HtmlPreviewSnapshotRenderer"))
        assertTrue(snapSrc.contains("HtmlPreviewLogic.snapshotCacheFile("))
        assertTrue(snapSrc.contains("renderMutex"))
        assertTrue(snapSrc.contains("webView?.destroy()"))
        assertTrue(snapSrc.contains("Image("))
        assertFalse(snapSrc.contains("AndroidView("))
        assertFalse(snapSrc.contains("addJavascriptInterface"))
        val thumbStart = snapSrc.indexOf("fun HtmlPreviewThumbnail(")
        assertTrue(thumbStart >= 0)
        val thumbSrc = snapSrc.substring(thumbStart)
        assertFalse(thumbSrc.contains("AndroidView("))
        assertFalse(thumbSrc.contains("WebView("))

        val uiSrc = resolveSource("com/codegram/android/ui/chat/CanvasArtifactUi.kt").readText()
        assertTrue(uiSrc.contains("initialTab: CanvasTab = CanvasTab.PREVIEW"))
        assertTrue(uiSrc.contains("HtmlPreviewLogic.cardActionLabel(artifact)"))
        assertTrue(uiSrc.contains("HtmlPreviewLogic.previewUrl("))
        assertTrue(uiSrc.contains("HtmlPreviewLogic.ORIGIN_BASE_URL"))
        assertFalse(uiSrc.contains("addJavascriptInterface"))
        assertFalse(uiSrc.contains("allowFileAccess = baseDirUrl != null"))
        val cardStart = uiSrc.indexOf("fun CanvasArtifactCardView(")
        val cardEnd = uiSrc.indexOf("fun CanvasViewerFullScreen(")
        assertTrue(cardStart >= 0 && cardEnd > cardStart)
        val cardSrc = uiSrc.substring(cardStart, cardEnd)
        assertTrue(cardSrc.contains("HtmlPreviewThumbnail("))
        assertFalse(cardSrc.contains("AndroidView("))
        assertFalse(cardSrc.contains("WebView("))

        val logicSrc = resolveSource("com/codegram/android/data/HtmlPreviewLogic.kt").readText()
        assertTrue(logicSrc.contains("\"Preview\""))
        assertTrue(logicSrc.contains("\"Open\""))
    }

    private fun resolveSource(relJavaPath: String): File {
        val fromApp = File("src/main/java/$relJavaPath")
        if (fromApp.exists()) return fromApp
        val fromRoot = File("app/src/main/java/$relJavaPath")
        assertTrue("Expected source file not found: $relJavaPath", fromRoot.exists())
        return fromRoot
    }
}
