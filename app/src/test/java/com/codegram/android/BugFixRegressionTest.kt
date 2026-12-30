package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatTaskIsolation
import com.codegram.android.data.Conversation
import com.codegram.android.data.LiveBuildRepoDetector
import com.codegram.android.data.ProjectPillFormatter
import com.codegram.android.data.RepoBindingPolicy
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TerminalUrlBridge
import com.codegram.android.pty.TermuxOscInterceptor
import com.codegram.android.runtime.ChatWorkspaceAutomation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BugFixRegressionTest {

    private fun repoFile(relFromApp: String): File =
        listOf(File(relFromApp), File("app/$relFromApp")).first { it.exists() }

    @Test
    fun threadHydration_isAtomicAndGatesEmptyStatesUntilLoaded() {
        val vm = repoFile("src/main/java/com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vm.contains("val isLoadingMessages: Boolean = false"))
        assertTrue(vm.contains("fun selectThread(threadId: String, conversationOverride: Conversation? = null)"))
        val selectStart = vm.indexOf("fun selectThread(")
        val selectBlock = vm.substring(selectStart, minOf(vm.length, selectStart + 5600))
        assertTrue("Loading flag must be set before async hydration", selectBlock.contains("isLoadingMessages = true"))
        assertTrue(selectBlock.contains("Dispatchers.IO"))
        assertTrue(selectBlock.contains("db.getConversation(cleanId)"))
        assertTrue(selectBlock.contains("db.listMessages(conv.id)"))
        assertTrue(selectBlock.contains("db.listTaskExecutionTreesForChat(conv.id)"))
        assertTrue(selectBlock.contains("db.getComposerDraft(conv.id)"))
        assertTrue(selectBlock.contains("LiveBuildRepoDetector.normalizeRepoSlug(conv.repoFullName)"))
        assertTrue(selectBlock.contains("applyThreadHydration(hydration)"))
        assertTrue(vm.contains("app.openConversationHydrated(conv, h.messages, h.taskTrees)"))
        val applyStart = vm.indexOf("private fun applyThreadHydration(")
        val applyBlock = vm.substring(applyStart, applyStart + 2600)
        assertTrue(applyBlock.contains("activeConversationId = conv.id"))
        assertTrue(applyBlock.contains("messages = h.messages"))
        assertTrue(applyBlock.contains("isLoadingMessages = false"))
        assertTrue(applyBlock.contains("githubRepoSlug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(conv.repoFullName)"))
        assertTrue(applyBlock.contains("repoLocked = h.repoLocked"))
        assertTrue(applyBlock.contains("currentScreen = AppScreen.MAIN_CHAT"))

        val chat = repoFile("src/main/java/com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chat.contains("isLoadingMessages && messages.isEmpty()"))
        assertTrue(chat.contains("else if (messages.isEmpty())"))
        val main = repoFile("src/main/java/com/codegram/android/MainActivity.kt").readText()
        assertTrue(main.contains("isLoadingMessages = state.isLoadingMessages"))

        val app = repoFile("src/main/java/com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(app.contains("fun openConversationHydrated("))
        assertTrue(app.contains("preloadedMessages"))
        assertTrue(app.contains("if (preloadedMessages != null)"))
    }

    @Test
    fun coldKillStartsAtHomeAndLoadsResumeMessagesForAliveOrSavedState() {
        val vm = repoFile("src/main/java/com/codegram/android/CodeGramViewModel.kt").readText()
        assertFalse(
            "Cold start must not unconditionally resurrect stale lastActiveChatId",
            vm.contains("!settings.explicitExitToHome -> settings.lastActiveChatId")
        )
        assertTrue(vm.contains("hasLiveWork -> settings.lastActiveChatId"))
        assertTrue(vm.contains("else -> null"))
        // Startup preloads SQLite/live messages + task trees before publishing state.
        val startupIdx = vm.indexOf("val resumeLiveHandle = resumeChatId?.let")
        val stateIdx = vm.indexOf("val startupState = MainUiState(", startupIdx)
        assertTrue(startupIdx > 0 && stateIdx > startupIdx)
        val startupBlock = vm.substring(startupIdx, stateIdx)
        assertTrue(startupBlock.contains("db.listMessages(resumeChatId)"))
        assertTrue(startupBlock.contains("db.listTaskExecutionTreesForChat(resumeChatId)"))
        assertTrue(vm.contains("app.openConversationHydrated(conv, loaded.resumeMessages, loaded.resumeTrees)"))
        assertTrue(vm.contains("messages = resumeMessages"))
        assertTrue(vm.contains("isLoadingMessages = false"))
        // Cold kill with no live work and no pending OAuth route resolves to Home.
        assertEquals(
            com.codegram.android.data.AppScreen.MAIN_CHAT,
            com.codegram.android.data.ResumeRoutingResolver.resolveRouteAfterStartup(
                savedInstanceRoute = null,
                lastPersistedRoute = com.codegram.android.data.AppScreen.TERMINAL.name,
                hasLiveWork = false,
                hasPendingOAuth = false,
                hasResumeChatId = false
            )
        )
    }

    @Test
    fun repoBindingPolicy_canonicalizesWorkspaceBranchAndRejectsBogusOrConflictingRepos() {
        assertEquals(
            "/sdcard/CodeGramProjects/CodeGram",
            RepoBindingPolicy.canonicalWorkspace("/sdcard/CodeGramProjects", "firstcompile-ai/CodeGram")
        )
        assertEquals(
            "/sdcard/CodeGramProjects/CodeGram",
            RepoBindingPolicy.canonicalWorkspace("/sdcard/CodeGramProjects/", "firstcompile-ai/CodeGram.git")
        )
        assertEquals(
            "/root/workspace/My_App",
            RepoBindingPolicy.canonicalWorkspace("/root/workspace", "owner/My App")
        )
        assertEquals("main", RepoBindingPolicy.resolveBranch(null, "Default"))
        assertEquals("feature/login", RepoBindingPolicy.resolveBranch("dev", "feature/login"))
        assertEquals("dev", RepoBindingPolicy.resolveBranch("dev", "fatal: not a git repository"))
        assertEquals("main", RepoBindingPolicy.resolveBranch(null, "HEAD"))

        val locked = Conversation(
            id = "task-a",
            title = "App A",
            agentId = AgentId.AGY,
            workspacePath = "/sdcard/CodeGramProjects/app-a",
            pinned = false,
            createdAt = 1L,
            updatedAt = 2L,
            sessionMode = SessionMode.TASK,
            repoFullName = "firstcompile-ai/app-a",
            repoBranch = "main",
            repoLocked = true
        )
        assertNull(
            "Locked thread must never switch to another repo",
            RepoBindingPolicy.planCanonicalBinding(
                existing = locked,
                detectedRepoSlug = "firstcompile-ai/other-app",
                reposRootGuestPath = "/sdcard/CodeGramProjects"
            )
        )
        val same = RepoBindingPolicy.planCanonicalBinding(
            existing = locked,
            detectedRepoSlug = "firstcompile-ai/app-a",
            reposRootGuestPath = "/sdcard/CodeGramProjects",
            branchHint = "release"
        )
        assertNotNull(same)
        assertEquals("firstcompile-ai/app-a", same!!.repoSlug)
        assertEquals("/sdcard/CodeGramProjects/app-a", same.workspacePath)
        assertEquals("release", same.branch)

        val bogus = locked.copy(repoFullName = "user/repos", repoBranch = "Default")
        val rebound = RepoBindingPolicy.planCanonicalBinding(
            existing = bogus,
            detectedRepoSlug = "firstcompile-ai/RealApp",
            reposRootGuestPath = "/sdcard/CodeGramProjects",
            branchHint = "main"
        )
        assertNotNull("Legacy user/repos row must be replaceable", rebound)
        assertEquals("firstcompile-ai/RealApp", rebound!!.repoSlug)
        assertEquals("/sdcard/CodeGramProjects/RealApp", rebound.workspacePath)
        assertEquals("main", rebound.branch)
    }

    @Test
    fun liveBuildDetector_andLockChipNeverSurfaceRestApiPaths() {
        assertFalse(LiveBuildRepoDetector.isValidRepoSlug("user/repos"))
        assertEquals("", LiveBuildRepoDetector.normalizeRepoSlug("user/repos"))
        assertEquals("", LiveBuildRepoDetector.normalizeRepoSlug("https://api.github.com/user/repos"))
        assertNull(LiveBuildRepoDetector.extractRepoSlug("POST https://api.github.com/user/repos"))
        assertEquals(
            "firstcompile-ai/CodeGram",
            LiveBuildRepoDetector.extractRepoSlug("https://api.github.com/repos/firstcompile-ai/CodeGram")
        )
        assertEquals(
            "firstcompile-ai/CodeGram",
            LiveBuildRepoDetector.extractRepoSlug("https://github.com/firstcompile-ai/CodeGram/actions/runs/123")
        )
        assertEquals(
            "firstcompile-ai/CodeGram",
            LiveBuildRepoDetector.extractRepoSlug("git@github.com:firstcompile-ai/CodeGram.git")
        )
        assertEquals("firstcompile-ai/CodeGram", LiveBuildRepoDetector.normalizeRepoSlug("firstcompile-ai/CodeGram.git"))

        val bogusChip = ProjectPillFormatter.formatLabel(
            workspacePath = "/sdcard/CodeGramProjects/CodeGram",
            repoSlug = "user/repos",
            branch = "Default"
        )
        assertFalse(bogusChip.contains("user/repos"))
        assertEquals(
            "firstcompile-ai/CodeGram · main",
            ProjectPillFormatter.formatLabel("/sdcard/CodeGramProjects/CodeGram", "firstcompile-ai/CodeGram", "main")
        )
    }

    @Test
    fun taskBinding_usesCanonicalRepoRootForNewTurnsAndPreservesLockedLocalWorkspace() {
        val fresh = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-new",
            existingConv = null,
            selectedGlobalRepo = "firstcompile-ai/CodeGram",
            selectedGlobalBranch = "main",
            reposRootGuestPath = "/sdcard/CodeGramProjects"
        )
        assertEquals("firstcompile-ai/CodeGram", fresh.repoSlug)
        assertEquals("main", fresh.branch)
        assertEquals("/sdcard/CodeGramProjects/CodeGram", fresh.workspacePath)
        assertFalse(fresh.isExistingLockedProject)

        // Legacy bogus repo row never leaks API path back into agy context.
        val bogus = Conversation(
            id = "task-legacy",
            title = "Legacy",
            agentId = AgentId.AGY,
            workspacePath = "/root/workspace",
            pinned = false,
            createdAt = 1L,
            updatedAt = 2L,
            sessionMode = SessionMode.TASK,
            repoFullName = "user/repos",
            repoBranch = "Default",
            repoLocked = true
        )
        val legacy = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-legacy",
            existingConv = bogus,
            selectedGlobalRepo = "firstcompile-ai/CodeGram",
            selectedGlobalBranch = "main",
            reposRootGuestPath = "/sdcard/CodeGramProjects"
        )
        assertEquals("", legacy.repoSlug)
        assertEquals("main", legacy.branch)
        assertTrue(legacy.isExistingLockedProject)

        // Legacy custom local project workspace remains untouched.
        val local = bogus.copy(
            repoFullName = null,
            workspacePath = "/root/projects/notes-app"
        )
        val localBinding = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-local",
            existingConv = local,
            selectedGlobalRepo = "firstcompile-ai/CodeGram",
            selectedGlobalBranch = "main",
            reposRootGuestPath = "/sdcard/CodeGramProjects"
        )
        assertEquals("/root/projects/notes-app", localBinding.workspacePath)
        assertEquals("", localBinding.repoSlug)
    }

    @Test
    fun repoCreationCloneAndDetectionSourceContractsBindCanonicalWorkspaceAtomically() {
        val app = repoFile("src/main/java/com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(app.contains("fun bindDetectedRepoAndEmit("))
        assertTrue(app.contains("fun ensureCanonicalRepoWorkspace("))
        assertTrue(app.contains("pendingNewThreadBinding"))
        assertTrue(app.contains("notifyConversationsUpdated()"))
        assertTrue(app.contains("database.updateConversationRepoLock("))
        assertTrue(app.contains("resolveCanonicalRepoWorkspace(reposRoot, repo.fullName)"))
        assertTrue(app.contains("resolveTaskBindingForTurn("))
        assertTrue(app.contains("reposRootGuestPath = prootLauncher.projectsRootGuestPath()"))
        assertFalse(app.contains("resolveChatWorkspaceGuestPath(\"/root\", convId, repo.fullName)"))
        assertFalse(app.contains("/root/projects/"))

        val vm = repoFile("src/main/java/com/codegram/android/CodeGramViewModel.kt").readText()
        assertTrue(vm.contains("RepoBindingPolicy.canonicalWorkspace("))
        assertTrue(vm.contains("db.updateConversationRepoLock("))
        assertTrue(vm.contains("app.notifyConversationsUpdated()"))
        assertTrue(vm.contains("repoLocked = st.repoLocked || taskThreadBinding"))
        assertTrue(vm.contains("repoFullName = slug"))
        assertTrue(vm.contains("workspacePath = workspace"))
        assertTrue(vm.contains("settings.activeWorkspacePath = workspace"))

        val auto = ChatWorkspaceAutomation
        assertEquals(
            "/sdcard/CodeGramProjects/DemoRepo",
            auto.resolveCanonicalRepoWorkspace("/sdcard/CodeGramProjects", "firstcompile-ai/DemoRepo")
        )
        val ctx = auto.buildCloudCiContextBlock(
            repoSlug = "firstcompile-ai/DemoRepo",
            guestWorkspacePath = "/sdcard/CodeGramProjects/DemoRepo",
            branch = "main"
        )
        assertTrue(ctx.contains("Repository: firstcompile-ai/DemoRepo"))
        assertTrue(ctx.contains("Isolated local workspace: /sdcard/CodeGramProjects/DemoRepo"))
        assertTrue(ctx.contains("branch: main"))
    }

    @Test
    fun terminalUrlBridge_validatesParsesAndExtractsOnlyHttpUrls() {
        assertEquals("https://example.com/a?b=1", TerminalUrlBridge.normalizeHttpUrl("  https://example.com/a?b=1  "))
        assertEquals("http://example.com", TerminalUrlBridge.normalizeHttpUrl("http://example.com"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl(null))
        assertNull(TerminalUrlBridge.normalizeHttpUrl(""))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("ftp://example.com/file"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("javascript:alert(1)"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("file:///etc/passwd"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("https://example.com/has space"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("https://example.com/\u0007bell"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("https://"))
        assertNull(TerminalUrlBridge.normalizeHttpUrl("https://example.com/" + "a".repeat(5000)))

        assertEquals(
            "https://example.com/from-file",
            TerminalUrlBridge.extractFromBridgeFile("\nnot-a-url\nhttps://example.com/from-file\n")
        )
        assertNull(TerminalUrlBridge.extractFromBridgeFile(""))
        assertNull(TerminalUrlBridge.extractFromBridgeFile("javascript:alert(1)"))
        assertEquals(
            "https://github.com/login/device",
            TerminalUrlBridge.parseOscOpenUrlPayload(" https://github.com/login/device ")
        )
        assertNull(TerminalUrlBridge.parseOscOpenUrlPayload("ftp://evil.example"))
    }

    @Test
    fun termuxOpenUrlBridge_isAtomicValidatedAndWorksWithoutInteractiveTty() {
        val script = repoFile("src/main/assets/runtime/termux-open-url").readText()
        assertTrue(script.contains("spool=\"/tmp/codegram-open-url\""))
        assertTrue(script.contains("http://*|https://*"))
        assertTrue(script.contains("grep -q '[[:cntrl:][:space:]]'"))
        assertTrue(script.contains("mv -f \"\$tmpfile\" \"\$final\""))
        assertTrue(script.contains("exit 0"))
        assertTrue(script.contains("\\033]777;codegram-open-url;"))
        assertTrue(script.contains("/dev/tty"))
        assertFalse("Zero localhost ports", script.contains("localhost"))
        assertFalse("Zero network ports", script.contains("127.0.0.1"))

        val launcher = repoFile("src/main/java/com/codegram/android/runtime/ExternalUrlLauncher.kt").readText()
        assertTrue(launcher.contains("Intent(Intent.ACTION_VIEW"))
        assertTrue(launcher.contains("Intent.FLAG_ACTIVITY_NEW_TASK"))
        assertTrue(launcher.contains("TerminalUrlBridge.normalizeHttpUrl(rawUrl)"))
        assertFalse(launcher.contains("CustomTabsIntent"))

        val app = repoFile("src/main/java/com/codegram/android/CodeGramApp.kt").readText()
        assertTrue(app.contains("fun ensureUrlBridgePollerStarted()"))
        assertTrue(app.contains("pollUrlBridgeRequestsOnce()"))
        assertTrue(app.contains("TerminalUrlBridge.RELATIVE_SPOOL_PATH"))
        assertTrue(app.contains("TerminalUrlBridge.extractFromBridgeFile(raw)"))
        assertTrue(app.contains("ExternalUrlLauncher.launch(this, url)"))
        assertTrue(app.contains("_pendingOpenUrl.value = url"))

        val service = repoFile("src/main/java/com/codegram/android/pty/CodeGramWorkspaceService.kt").readText()
        assertTrue(service.contains("ensureUrlBridgePollerStarted()"))
        val main = repoFile("src/main/java/com/codegram/android/MainActivity.kt").readText()
        assertTrue(main.contains("ensureUrlBridgePollerStarted()"))
        assertTrue(main.contains("ExternalUrlDispatcher.openManual(this, url)"))

        var openedUrl = ""
        val osc = TermuxOscInterceptor(
            onClipboardSet = {},
            onClipboardGet = {},
            onOpenUrl = { openedUrl = it }
        )
        osc.filter("\u001B]777;codegram-open-url;https://example.com/ok\u0007")
        assertEquals("https://example.com/ok", openedUrl)
        openedUrl = ""
        osc.filter("\u001B]777;codegram-open-url;javascript:alert(1)\u0007")
        assertTrue(openedUrl.isEmpty())
    }

    @Test
    fun forbiddenPatternsAreAbsentFromChangedProductionSources() {
        val sourceRoot = repoFile("src/main").walkTopDown().filter { it.isFile }.toList()
        for (file in sourceRoot) {
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            assertFalse("CustomTabsIntent must be absent in ${file.name}", text.contains("CustomTabsIntent"))
            assertFalse("moveTaskToBack( must be absent in ${file.name}", text.contains("moveTaskToBack("))
            if (file.extension == "kt") {
                assertFalse("stdbuf must be absent in ${file.name}", text.contains("stdbuf"))
            }
        }
    }
}
