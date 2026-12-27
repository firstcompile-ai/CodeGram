package com.codegram.android

import com.codegram.android.data.DeliverableDetectionLogic
import com.codegram.android.data.TurnReplayDedupLogic
import com.codegram.android.runtime.AndroidBuildHelper
import com.codegram.android.runtime.BuiltApkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkAutoDetectAndFilterTest {

    @Test
    fun filtersJunkArtifactsFromChipsAndDeliverables() {
        val junk = listOf(
            "/root/app/app-debug.apk.idsig",
            "/root/app/debug.keystore",
            "/root/app/release.jks",
            "/root/app/app-debug-unaligned.apk",
            "/root/app/app_unaligned.apk"
        )
        junk.forEach { path ->
            assertTrue("Expected junk: $path", AndroidBuildHelper.isJunkApkArtifact(path))
            assertTrue("DeliverableDetectionLogic must ignore: $path", DeliverableDetectionLogic.isIgnoredPath(path))
        }
        assertFalse(AndroidBuildHelper.isJunkApkArtifact("/root/app/app-debug.apk"))

        val chips = TurnReplayDedupLogic.filterCurrentTurnFileChips(
            diffPaths = junk + "/root/app/app-debug.apk",
            editedTreePaths = emptyList(),
            turnStartedAtMillis = 0L,
            resolveLastModifiedMs = { null }
        )
        assertEquals(listOf("/root/app/app-debug.apk"), chips)
    }

    @Test
    fun verifiesSignedApkAndDeduplicatesByNameSizeOrHash() {
        val dir = kotlin.io.path.createTempDirectory("cg_signed_apk_test").toFile()
        try {
            // Unaligned APK must be rejected.
            val unaligned = File(dir, "app-debug-unaligned.apk")
            writeFakeZip(unaligned, includeManifest = true, includeV1Sig = true)
            assertFalse(AndroidBuildHelper.isValidSignedApkFile(unaligned))

            // Unsigned APK (missing META-INF signature & v2 block) must be rejected.
            val unsigned = File(dir, "unsigned.apk")
            writeFakeZip(unsigned, includeManifest = true, includeV1Sig = false)
            assertFalse(AndroidBuildHelper.isValidSignedApkFile(unsigned))

            // Valid V1-signed APK with AndroidManifest.xml must be accepted.
            val signed = File(dir, "app-release.apk")
            writeFakeZip(signed, includeManifest = true, includeV1Sig = true)
            assertTrue(AndroidBuildHelper.isValidSignedApkFile(signed))

            // Duplicate copy in another subdirectory must be deduplicated by SHA-256 (newest wins).
            val sub = File(dir, "copy").apply { mkdirs() }
            val signedCopy = File(sub, "renamed-copy.apk")
            signed.copyTo(signedCopy, overwrite = true)
            signed.setLastModified(2_000L)
            signedCopy.setLastModified(1_000L)

            val detected = AndroidBuildHelper.detectVerifiedSignedApks(dir, "/root/workspace/MyApp")
            assertEquals(1, detected.size)
            assertEquals("app-release.apk", detected[0].fileName)
            assertTrue(detected[0].sha256.isNotBlank())

            // Explicit dedup helper checks both (name, size) and hash (newest wins).
            val dupList = listOf(
                BuiltApkInfo("a.apk", "/1/a.apk", "/g/1/a.apk", 100L, 30L, sha256 = "h1"),
                BuiltApkInfo("a.apk", "/2/a.apk", "/g/2/a.apk", 100L, 20L, sha256 = "h2"),
                BuiltApkInfo("b.apk", "/3/b.apk", "/g/3/b.apk", 200L, 15L, sha256 = "h1")
            )
            assertEquals(listOf("a.apk"), AndroidBuildHelper.deduplicateApks(dupList).map { it.fileName })

            val distinctHashes = listOf(
                BuiltApkInfo("a.apk", "/2/a.apk", "/g/2/a.apk", 100L, 20L, sha256 = "h2"),
                BuiltApkInfo("b.apk", "/3/b.apk", "/g/3/b.apk", 200L, 15L, sha256 = "h1"),
                BuiltApkInfo("a.apk", "/1/a.apk", "/g/1/a.apk", 100L, 10L, sha256 = "h1")
            )
            assertEquals(listOf("a.apk", "b.apk"), AndroidBuildHelper.deduplicateApks(distinctHashes).map { it.fileName })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectsShellBuiltApkInsideDeepNoProjectChatDirectory() {
        val root = kotlin.io.path.createTempDirectory("cg_noproj_apk").toFile()
        try {
            val deepOut = File(root, "chats/thread-1/MyDemoApp/app/build/outputs/apk/debug").apply { mkdirs() }
            val signed = File(deepOut, "app-debug.apk")
            writeFakeZip(signed, includeManifest = true, includeV1Sig = true)
            File(deepOut, "app-debug-unaligned.apk").also { writeFakeZip(it, true, true) }
            File(deepOut, "app-debug.apk.idsig").writeBytes(ByteArray(32))

            val found = AndroidBuildHelper.detectVerifiedSignedApks(root, "/root")
            assertEquals(1, found.size)
            assertEquals("app-debug.apk", found[0].fileName)
            assertTrue(found[0].guestPath.endsWith("/chats/thread-1/MyDemoApp/app/build/outputs/apk/debug/app-debug.apk"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun writeFakeZip(target: File, includeManifest: Boolean, includeV1Sig: Boolean) {
        ZipOutputStream(target.outputStream()).use { zos ->
            if (includeManifest) {
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write("<manifest/>".toByteArray())
                zos.closeEntry()
            }
            if (includeV1Sig) {
                zos.putNextEntry(ZipEntry("META-INF/CERT.SF"))
                zos.write("Signature-Version: 1.0\n".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
                zos.write(ByteArray(32) { 0x01 })
                zos.closeEntry()
            }
        }
    }
}
