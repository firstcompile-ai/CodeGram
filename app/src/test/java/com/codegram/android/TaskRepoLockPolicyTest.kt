package com.codegram.android

import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskRepoLockPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRepoLockPolicyTest {

    @Test
    fun freshTaskStartsUnlockedWithNoProjectAndLocksOnceWorkStarts() {
        // Fresh cold start / new chat resets to No project
        assertTrue(TaskRepoLockPolicy.shouldResetToNoProject(activeChatId = null, isNewTaskSession = true))
        assertTrue(TaskRepoLockPolicy.shouldResetToNoProject(activeChatId = "", isNewTaskSession = false))
        assertTrue(TaskRepoLockPolicy.shouldResetToNoProject(activeChatId = "conv-1", isNewTaskSession = true))
        assertFalse(TaskRepoLockPolicy.shouldResetToNoProject(activeChatId = "conv-1", isNewTaskSession = false))

        // Locking rules on dispatch
        assertFalse(TaskRepoLockPolicy.shouldLockOnPromptDispatch(SessionMode.CHAT, "org/repo", "/root/workspace"))
        assertFalse(TaskRepoLockPolicy.shouldLockOnPromptDispatch(SessionMode.TASK, null, "/root/workspace"))
        assertFalse(TaskRepoLockPolicy.shouldLockOnPromptDispatch(SessionMode.TASK, "", "/root/chats/abc"))
        assertTrue(TaskRepoLockPolicy.shouldLockOnPromptDispatch(SessionMode.TASK, "firstcompile-ai/CodeGram", "/root/workspace"))
        assertTrue(TaskRepoLockPolicy.shouldLockOnPromptDispatch(SessionMode.TASK, null, "/root/projects/my-app"))

        // Restore from History drawer always restores repo locked in Task mode
        assertTrue(TaskRepoLockPolicy.resolveLockedOnRestore(SessionMode.TASK, storedLocked = true, repoFullName = null))
        assertTrue(TaskRepoLockPolicy.resolveLockedOnRestore(SessionMode.TASK, storedLocked = false, repoFullName = "org/app"))
        assertFalse(TaskRepoLockPolicy.resolveLockedOnRestore(SessionMode.TASK, storedLocked = false, repoFullName = null))
        assertFalse(TaskRepoLockPolicy.resolveLockedOnRestore(SessionMode.CHAT, storedLocked = true, repoFullName = "org/app"))

        assertEquals("my-awesome-app", TaskRepoLockPolicy.sanitizeAppSlug("My Awesome App!!"))
        assertEquals("new-codegram-app", TaskRepoLockPolicy.sanitizeAppSlug("   "))
    }
}
