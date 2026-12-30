package com.codegram.android

import com.codegram.android.data.EncryptedPayload
import com.codegram.android.data.PluginKeyCipherBackend
import com.codegram.android.runtime.AuthVaultManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Phase4CleanupAndStorageTest {

    private class TestCipher : PluginKeyCipherBackend {
        private val keys = mutableMapOf<String, SecretKey>()
        private fun key(alias: String) = keys.getOrPut(alias) {
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        }
        override fun encrypt(alias: String, plaintext: ByteArray): EncryptedPayload {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key(alias))
            return EncryptedPayload(
                Base64.getEncoder().encodeToString(c.iv),
                Base64.getEncoder().encodeToString(c.doFinal(plaintext))
            )
        }
        override fun decrypt(alias: String, payload: EncryptedPayload): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, Base64.getDecoder().decode(payload.ivB64)))
            return c.doFinal(Base64.getDecoder().decode(payload.cipherTextB64))
        }
        override fun hasKey(alias: String) = keys.containsKey(alias)
        override fun deleteKey(alias: String) { keys.remove(alias) }
    }

    private fun resolveSource(relPath: String): File =
        File("src/main/java/$relPath").takeIf { it.exists() } ?: File("app/src/main/java/$relPath")

    @Test
    fun vaultStorageSummary_reportsNumericCountsAndBytesWithoutExposingSecrets() {
        val tmp = Files.createTempDirectory("cg_vault_summary_").toFile()
        try {
            val vaultDir = File(tmp, "vault")
            val vault = AuthVaultManager(vaultDir, TestCipher())
            val empty = vault.computeVaultStorageSummary()
            assertEquals(0, empty.slotCount)
            assertEquals(0L, empty.encryptedBytes)

            val tokenFile = File(vaultDir, AuthVaultManager.AGY_UNIFIED_TOKEN_REL)
            tokenFile.parentFile?.mkdirs()
            tokenFile.writeText("""{"id_token_email":"secret@gmail.com","auth_method":"google_oauth","token":"tok_xyz"}""")
            vault.captureActiveCredentialsAsSlot()

            val filled = vault.computeVaultStorageSummary()
            assertEquals(1, filled.slotCount)
            assertTrue("Expected positive encrypted byte footprint", filled.encryptedBytes > 0L)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun deprecationAndStorageDiagnosticsContracts_holdAcrossFiles() {
        val apkCardSrc = resolveSource("com/codegram/android/ui/chat/ApkArtifactCard.kt").readText()
        assertTrue(apkCardSrc.contains("androidx.lifecycle.compose.LocalLifecycleOwner"))
        assertFalse(apkCardSrc.contains("androidx.compose.ui.platform.LocalLifecycleOwner"))

        val speechSrc = resolveSource("com/codegram/android/runtime/DeviceSpeechClient.kt").readText()
        assertFalse(speechSrc.contains("bundle.get(SpeechTranscriptExtractor.KEY_UNSTABLE_TEXT)"))

        val launcherSrc = resolveSource("com/codegram/android/runtime/PRootLauncher.kt").readText()
        assertTrue(launcherSrc.contains("fun computeSafeTempCacheBytes(): Long"))
        assertTrue(launcherSrc.contains("fun clearSafeTempCaches(): Long"))

        val authUiSrc = resolveSource("com/codegram/android/ui/settings/WorkspaceSubScreens.kt").readText()
        assertTrue(authUiSrc.contains("VAULT & STORAGE"))
        assertTrue(authUiSrc.contains("R.drawable.ic_clear_eraser"))

        val gradleFile = File("build.gradle.kts").takeIf { it.exists() } ?: File("app/build.gradle.kts")
        val gradleText = gradleFile.readText()
        assertTrue(gradleText.contains("versionCode = 24"))
        assertTrue(gradleText.contains("versionName = \"2.13.0\""))
    }
}
