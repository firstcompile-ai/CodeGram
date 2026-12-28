package com.codegram.android.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class EncryptedPayload(
    val ivB64: String,
    val cipherTextB64: String
)

enum class SecretLoadStatus {
    OK,
    EMPTY,
    KEY_MISSING_OR_INVALID,
    CORRUPTED_CIPHERTEXT
}

data class SecretLoadResult(
    val status: SecretLoadStatus,
    val secrets: Map<String, String> = emptyMap(),
    val message: String = ""
)

/**
 * Abstraction enabling pure JVM unit tests while production uses real AndroidKeyStore
 * AES-256-GCM with non-exportable per-plugin key aliases.
 */
interface PluginKeyCipherBackend {
    fun encrypt(alias: String, plaintext: ByteArray): EncryptedPayload
    fun decrypt(alias: String, payload: EncryptedPayload): ByteArray
    fun hasKey(alias: String): Boolean
    fun deleteKey(alias: String)
}

class AndroidKeyStorePluginCipherBackend : PluginKeyCipherBackend {
    private val keyStoreName = "AndroidKeyStore"
    private val transformation = "AES/GCM/NoPadding"
    private val tagBits = 128

    private fun getOrCreateKey(alias: String): SecretKey {
        val ks = KeyStore.getInstance(keyStoreName).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keyStoreName)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    override fun encrypt(alias: String, plaintext: ByteArray): EncryptedPayload {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
        val iv = cipher.iv
        val enc = cipher.doFinal(plaintext)
        return EncryptedPayload(
            ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            cipherTextB64 = Base64.encodeToString(enc, Base64.NO_WRAP)
        )
    }

    override fun decrypt(alias: String, payload: EncryptedPayload): ByteArray {
        val ks = KeyStore.getInstance(keyStoreName).apply { load(null) }
        val key = (ks.getKey(alias, null) as? SecretKey)
            ?: throw IllegalStateException("Keystore key missing for alias '$alias'.")
        val iv = Base64.decode(payload.ivB64, Base64.NO_WRAP)
        val enc = Base64.decode(payload.cipherTextB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(tagBits, iv))
        return cipher.doFinal(enc)
    }

    override fun hasKey(alias: String): Boolean = runCatching {
        val ks = KeyStore.getInstance(keyStoreName).apply { load(null) }
        ks.containsAlias(alias)
    }.getOrDefault(false)

    override fun deleteKey(alias: String) {
        runCatching {
            val ks = KeyStore.getInstance(keyStoreName).apply { load(null) }
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
        }
    }
}

/**
 * Dedicated per-plugin encrypted secret store backed by Android Keystore AES-256-GCM.
 *  - Unique non-exportable Keystore key alias per plugin.
 *  - Stores ONLY ciphertext, IV, and env key names in private app storage.
 *  - Never writes plaintext secrets to SharedPreferences, JSON configs, PRoot files, or logs.
 *  - UI receives only key names (never stored plaintext values).
 */
class PluginSecretStore(
    private val secretsDir: File,
    private val backend: PluginKeyCipherBackend = AndroidKeyStorePluginCipherBackend()
) {
    private val lock = Any()
    private val envKeyRe = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")

    fun keyAliasFor(pluginId: String): String {
        val safe = pluginId.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "_").take(48)
        return "codegram_plugin_secret_${safe}_v1"
    }

    private fun recordFileFor(pluginId: String): File {
        val safe = pluginId.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "_").take(48)
        return File(secretsDir, "$safe.enc.json")
    }

    fun isValidEnvKey(key: String): Boolean = envKeyRe.matches(key.trim())

    fun listSecretKeys(pluginId: String): List<String> = synchronized(lock) {
        val file = recordFileFor(pluginId)
        if (!file.isFile) return emptyList()
        return runCatching {
            val o = JSONObject(file.readText(Charsets.UTF_8))
            val arr = o.optJSONArray("keys") ?: JSONArray()
            (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { k -> k.isNotBlank() } }.sorted()
        }.getOrDefault(emptyList())
    }

    fun loadForSpawn(pluginId: String): SecretLoadResult = synchronized(lock) {
        val file = recordFileFor(pluginId)
        if (!file.isFile) return SecretLoadResult(SecretLoadStatus.EMPTY)
        val alias = keyAliasFor(pluginId)
        val meta = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse {
            return SecretLoadResult(
                SecretLoadStatus.CORRUPTED_CIPHERTEXT,
                message = "Encrypted secret metadata is unreadable. Re-enter replacement values."
            )
        }
        val ivB64 = meta.optString("iv", "")
        val ctB64 = meta.optString("ct", "")
        if (ivB64.isBlank() || ctB64.isBlank()) {
            return SecretLoadResult(
                SecretLoadStatus.CORRUPTED_CIPHERTEXT,
                message = "Encrypted secret record is incomplete. Re-enter replacement values."
            )
        }
        if (!backend.hasKey(alias)) {
            return SecretLoadResult(
                SecretLoadStatus.KEY_MISSING_OR_INVALID,
                message = "Keystore key missing for plugin '$pluginId'. Re-enter secrets to recreate."
            )
        }
        return try {
            val plainBytes = backend.decrypt(alias, EncryptedPayload(ivB64, ctB64))
            val obj = JSONObject(String(plainBytes, Charsets.UTF_8))
            val map = linkedMapOf<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next() ?: continue
                map[k] = obj.optString(k, "")
            }
            SecretLoadResult(SecretLoadStatus.OK, secrets = map)
        } catch (_: Exception) {
            SecretLoadResult(
                SecretLoadStatus.CORRUPTED_CIPHERTEXT,
                message = "Failed to decrypt secrets for '$pluginId'. Re-enter replacement values."
            )
        }
    }

    fun upsertSecret(pluginId: String, key: String, value: String): Result<Unit> = synchronized(lock) {
        runCatching {
            val cleanKey = key.trim()
            require(isValidEnvKey(cleanKey)) {
                "Invalid environment variable name '$cleanKey'. Use letters, digits, and '_'."
            }
            require(value.none { it == '\u0000' }) { "Secret value cannot contain null bytes." }
            val current = when (val loaded = loadForSpawn(pluginId)) {
                else -> loaded.secrets.toMutableMap()
            }
            current[cleanKey] = value
            persistMap(pluginId, current)
        }
    }

    fun removeSecret(pluginId: String, key: String): Result<Unit> = synchronized(lock) {
        runCatching {
            val loaded = loadForSpawn(pluginId)
            val current = loaded.secrets.toMutableMap()
            current.remove(key.trim())
            if (current.isEmpty()) {
                deletePluginSecrets(pluginId)
            } else {
                persistMap(pluginId, current)
            }
        }
    }

    fun deletePluginSecrets(pluginId: String) = synchronized(lock) {
        val file = recordFileFor(pluginId)
        if (file.exists()) {
            runCatching { file.delete() }
        }
        backend.deleteKey(keyAliasFor(pluginId))
    }

    private fun persistMap(pluginId: String, map: Map<String, String>) {
        secretsDir.mkdirs()
        val alias = keyAliasFor(pluginId)
        val payloadObj = JSONObject()
        val keysArr = JSONArray()
        map.toSortedMap().forEach { (k, v) ->
            payloadObj.put(k, v)
            keysArr.put(k)
        }
        val enc = backend.encrypt(alias, payloadObj.toString().toByteArray(Charsets.UTF_8))
        val wrapper = JSONObject()
            .put("v", 1)
            .put("alias", alias)
            .put("iv", enc.ivB64)
            .put("ct", enc.cipherTextB64)
            .put("keys", keysArr)
            .put("updatedAt", System.currentTimeMillis())
        val outFile = recordFileFor(pluginId)
        val tmp = File(secretsDir, "${outFile.name}.tmp")
        tmp.writeText(wrapper.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(outFile)) {
            outFile.writeText(wrapper.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun redactSecrets(text: String, secretValues: Collection<String>): String {
            if (text.isEmpty() || secretValues.isEmpty()) return text
            var out = text
            secretValues
                .filter { it.length >= 4 }
                .sortedByDescending { it.length }
                .forEach { secret ->
                    out = out.replace(secret, "[REDACTED]")
                }
            return out
        }
    }
}
