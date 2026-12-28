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
        reloaded.dismissForThread("thread-a", apkA)
        assertTrue(reloaded.apksForThread("thread-a").isEmpty())
    }

    @Test
    fun existingWorkspaceOrDownloadsApksNeverSurfaceInNewNoProjectThreadAndDismissPersists() {
        val reg = ThreadScopedApkRegistry()
        val oldWorkspaceApk = BuiltApkInfo(
            fileName = "QuickCounter-debug.apk",
            hostPath = "/files/staged_apks/QuickCounter-debug.apk",
            guestPath = "/root/workspace/QuickCounter/app/build/outputs/apk/debug/QuickCounter-debug.apk",
            sizeBytes = 12_288L,
            lastModified = 10_000L,
            sha256 = "hash-old"
        )
        val downloadsDiskApk = BuiltApkInfo(
            fileName = "QuickCounter-debug.apk",
            hostPath = "/storage/emulated/0/Download/CodeGram/apks/QuickCounter-debug.apk",
            guestPath = "/root/chats/basic-add/QuickCounter-debug.apk",
            sizeBytes = 12_288L,
            lastModified = 90_000L,
            sha256 = "hash-dl"
        )
        val privateNewApk = BuiltApkInfo(
            fileName = "FreshApp-debug.apk",
            hostPath = "/files/staged_apks/FreshApp-debug.apk",
            guestPath = "/root/chats/builder-thread/FreshApp/app/build/outputs/apk/debug/FreshApp-debug.apk",
            sizeBytes = 250_000L,
            lastModified = 55_000L,
            sha256 = "hash-new-1"
        )

        // (a) Brand-new "Basic Addition Question" ("What is 2 + 2?") at t=50_000 sees ZERO APKs
        val basicAddFiltered = reg.filterCandidatesForThread(
            ownerChatId = "basic-add",
            candidates = listOf(oldWorkspaceApk, downloadsDiskApk),
            turnStartedAtMs = 50_000L,
            hasBuildActivity = false,
            explicitApkGuestPaths = emptySet()
        )
        assertTrue(basicAddFiltered.isEmpty())

        // Even if a new thread runs a command mentioning gradle, an older APK from /root/workspace is blocked
        val staleEvenWithGradle = reg.filterCandidatesForThread(
            ownerChatId = "other-thread",
            candidates = listOf(oldWorkspaceApk),
            turnStartedAtMs = 50_000L,
            hasBuildActivity = true,
            explicitApkGuestPaths = emptySet()
        )
        assertTrue(staleEvenWithGradle.isEmpty())

        // (b) Builder thread genuinely gets its own newly built APK; Thread B never sees it
        val builderFiltered = reg.filterCandidatesForThread(
            ownerChatId = "builder-thread",
            candidates = listOf(oldWorkspaceApk, privateNewApk),
            turnStartedAtMs = 50_000L,
            hasBuildActivity = true,
            explicitApkGuestPaths = emptySet()
        )
        assertEquals(listOf("FreshApp-debug.apk"), builderFiltered.map { it.fileName })
        reg.recordForThread("builder-thread", builderFiltered)
        assertTrue(reg.apksForThread("basic-add").isEmpty())

        // Dismiss [X] persists per (threadId, apkPath::hash) across reload
        reg.dismissForThread("builder-thread", privateNewApk)
        val reloaded = ThreadScopedApkRegistry().apply { loadFromJson(reg.toJson()) }
        assertTrue(reloaded.isDismissedForThread("builder-thread", privateNewApk))
        assertTrue(reloaded.apksForThread("builder-thread").isEmpty())
        assertTrue(
            reloaded.filterCandidatesForThread(
                ownerChatId = "builder-thread",
                candidates = listOf(privateNewApk),
                turnStartedAtMs = 50_000L,
                hasBuildActivity = true,
                explicitApkGuestPaths = setOf(privateNewApk.guestPath)
            ).isEmpty()
        )

        // A genuinely rebuilt APK (new hash) still surfaces cleanly
        val rebuiltApk = privateNewApk.copy(sha256 = "hash-new-2", lastModified = 65_000L)
        assertFalse(reloaded.isDismissedForThread("builder-thread", rebuiltApk))
        assertEquals(
            1,
            reloaded.filterCandidatesForThread(
                ownerChatId = "builder-thread",
                candidates = listOf(rebuiltApk),
                turnStartedAtMs = 60_000L,
                hasBuildActivity = true,
                explicitApkGuestPaths = setOf(rebuiltApk.guestPath)
            ).size
        )
    }
}
