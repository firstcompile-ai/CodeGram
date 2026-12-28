package com.codegram.android

import com.codegram.android.data.ThreadScopedApkRegistry
import com.codegram.android.runtime.BuiltApkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadScopedBannerIsolationTest {

    @Test
    fun apkBannerAndWorkspaceChipNeverBleedAcrossThreadsOrNewChat() {
        val reg = ThreadScopedApkRegistry()
        val apkA = BuiltApkInfo(
            fileName = "QuickCounter-debug.apk",
            hostPath = "/files/staged_apks/QuickCounter-debug.apk",
            guestPath = "/root/workspace/QuickCounter/app/build/outputs/apk/debug/QuickCounter-debug.apk",
            sizeBytes = 4_200_000L,
            lastModified = 1000L,
            sha256 = "abc123",
            displaySavedPath = "Downloads/CodeGram/apks/QuickCounter-debug.apk"
        )
        reg.recordForThread("thread-a", listOf(apkA))

        // Thread A owns its APK banner
        assertEquals(listOf("QuickCounter-debug.apk"), reg.apksForThread("thread-a").map { it.fileName })
        // Thread B and new No-project thread (null/blank) see ZERO banners from Thread A
        assertTrue(reg.apksForThread("thread-b").isEmpty())
        assertTrue(reg.apksForThread(null).isEmpty())
        assertTrue(reg.apksForThread("").isEmpty())
        // Background build finishing for Thread A while user is on Thread B must NOT publish
        assertFalse(reg.shouldPublishToActiveView(ownerChatId = "thread-a", activeChatId = "thread-b"))
        assertFalse(reg.shouldPublishToActiveView(ownerChatId = "thread-a", activeChatId = null))
        assertTrue(reg.shouldPublishToActiveView(ownerChatId = "thread-a", activeChatId = "thread-a"))

        // Round-trip persistence keeps strict per-thread isolation
        val reloaded = ThreadScopedApkRegistry().apply { loadFromJson(reg.toJson()) }
        assertEquals(1, reloaded.apksForThread("thread-a").size)
        assertTrue(reloaded.apksForThread("thread-b").isEmpty())

        // Workspace/repo pill scoping
        val (newRepo, newWs) = ThreadScopedApkRegistry.resolveScopedWorkspace(
            activeChatId = null,
            convRepoSlug = "owner/ek-chhota-3-file-static-website-ind",
            convWorkspacePath = "/root/workspace/ek-chhota-3-file-static-website-ind"
        )
        assertEquals("", newRepo)
        assertEquals("/root/workspace", newWs)

        val (bRepo, bWs) = ThreadScopedApkRegistry.resolveScopedWorkspace(
            activeChatId = "thread-b",
            convRepoSlug = "",
            convWorkspacePath = "/root/chats/thread-b"
        )
        assertEquals("", bRepo)
        assertEquals("/root/chats/thread-b", bWs)

        // Dismissing Thread B does not erase Thread A's banner
        reloaded.dismissForThread("thread-b")
        assertEquals(1, reloaded.apksForThread("thread-a").size)
        reloaded.dismissForThread("thread-a")
        assertTrue(reloaded.apksForThread("thread-a").isEmpty())
    }
}
