package com.codegram.android

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatTaskIsolation
import com.codegram.android.data.Conversation
import com.codegram.android.data.SessionMode
import com.codegram.android.runtime.ChatWorkspaceAutomation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExistingRepoLockFollowUpTest {

    @Test
    fun lockedRepoThreadIgnoresGlobalSettingsFromOtherChats() {
        val conv = Conversation(
            id = "task-a",
            title = "App A",
            agentId = AgentId.AGY,
            workspacePath = "/root/workspaces/task-a/app-a",
            pinned = false,
            createdAt = 100L,
            updatedAt = 200L,
            sessionMode = SessionMode.TASK,
            repoFullName = "firstcompile-ai/app-a",
            repoBranch = "main",
            repoLocked = true
        )

        val binding = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-a",
            existingConv = conv,
            selectedGlobalRepo = "firstcompile-ai/other-app",
            selectedGlobalBranch = "dev"
        )
        assertEquals("firstcompile-ai/app-a", binding.repoSlug)
        assertEquals("main", binding.branch)
        assertEquals("/root/workspaces/task-a/app-a", binding.workspacePath)
        assertTrue(binding.isExistingLockedProject)

        // Even when global repo is cleared (""), locked thread stays locked
        val bindingEmptyGlobal = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-a",
            existingConv = conv,
            selectedGlobalRepo = "",
            selectedGlobalBranch = ""
        )
        assertEquals("firstcompile-ai/app-a", bindingEmptyGlobal.repoSlug)
        assertEquals("/root/workspaces/task-a/app-a", bindingEmptyGlobal.workspacePath)
    }

    @Test
    fun localOnlyProjectsStayLockedToCustomDirectoryAndChatModeStaysIsolated() {
        val localConv = Conversation(
            id = "task-local",
            title = "Local App",
            agentId = AgentId.AGY,
            workspacePath = "/root/projects/notes-app",
            pinned = false,
            createdAt = 100L,
            updatedAt = 200L,
            sessionMode = SessionMode.TASK,
            repoFullName = null,
            repoBranch = "main",
            repoLocked = true
        )

        val localBinding = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.TASK,
            chatId = "task-local",
            existingConv = localConv,
            selectedGlobalRepo = "firstcompile-ai/other-app",
            selectedGlobalBranch = "main"
        )
        assertEquals("", localBinding.repoSlug)
        assertEquals("/root/projects/notes-app", localBinding.workspacePath)
        assertTrue(localBinding.isExistingLockedProject)

        val chatBinding = ChatTaskIsolation.resolveTaskBindingForTurn(
            mode = SessionMode.CHAT,
            chatId = "chat-1",
            existingConv = localConv,
            selectedGlobalRepo = "firstcompile-ai/other-app",
            selectedGlobalBranch = "main"
        )
        assertEquals("", chatBinding.repoSlug)
        assertEquals("/root/chats/chat-1", chatBinding.workspacePath)
        assertFalse(chatBinding.isExistingLockedProject)
    }

    @Test
    fun promptDirectivesAndPullWarningEnforceSurgicalFollowUpWorkflow() {
        val sysPrompt = CodingAgentSystemPromptEngine.buildSystemPrompt(AgentId.AGY, "/root/workspaces/t1/app")
        assertTrue(sysPrompt.contains("Existing Locked Project Follow-Up Rule"))
        assertTrue(sysPrompt.contains("NEVER run `gh repo create`"))
        assertTrue(sysPrompt.contains("Run #2+"))

        val ctx = ChatWorkspaceAutomation.buildCloudCiContextBlock(
            repoSlug = "firstcompile-ai/app-a",
            guestWorkspacePath = "/root/workspaces/t1/app-a",
            branch = "main",
            isExistingLockedProject = true
        )
        assertTrue(ctx.contains("[Existing Locked Project"))
        assertTrue(ctx.contains("minimal surgical edits"))
        assertTrue(ctx.contains("NEVER run `gh repo create`"))

        val pullCmd = ChatWorkspaceAutomation.buildCloneOrPullCommand("/root/workspaces/t1/app-a", "firstcompile-ai/app-a")
        assertFalse(pullCmd.contains("pull --ff-only || true"))
        assertTrue(pullCmd.contains("CODEGRAM_PULL_WARNING:"))

        val appSrc = listOf(
            File("src/main/java/com/codegram/android/CodeGramApp.kt"),
            File("app/src/main/java/com/codegram/android/CodeGramApp.kt")
        ).first { it.exists() }.readText()
        assertTrue(appSrc.contains("resolveTaskBindingForTurn"))
        val discoverStart = appSrc.indexOf("private fun discoverRemoteSlugAndEmit(")
        val discoverBlock = appSrc.substring(discoverStart, discoverStart + 1400)
        assertFalse("discoverRemoteSlugAndEmit must never fall back to global settings.githubRepoSlug", discoverBlock.contains("settings.githubRepoSlug"))
        assertTrue(discoverBlock.contains("git remote get-url origin"))
        assertFalse(
            "onBuildFinished must pass guest workspace path to refreshDetectedApks, not host rootfsDir",
            appSrc.contains("refreshDetectedApks(prootLauncher.rootfsDir.absolutePath)")
        )
    }
}
