package com.codegram.android.runtime

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

data class BuiltApkInfo(
    val fileName: String,
    val hostPath: String,
    val guestPath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val sha256: String = "",
    val displaySavedPath: String = ""
) {
    fun formattedSize(): String {
        if (sizeBytes <= 0L) return "0 B"
        return when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
        }
    }
}

/**
 * Pure helpers + Android FileProvider installer for on-device ARM64 Android APK builds.
 */
object AndroidBuildHelper {
    const val SDK_INSTALLER_GUEST_PATH = "/usr/local/bin/codegram-install-android-sdk"
    const val DEFAULT_GRADLE_JVMARGS = "-Xmx1536m -XX:MaxMetaspaceSize=512m"
    const val DEFAULT_ANDROID_SDK_ROOT = "/opt/android-sdk"
    const val MAX_AUTO_FIX_ATTEMPTS = 4
    const val PHONE_DOWNLOADS_APK_RELATIVE_DIR = "Download/CodeGram/apks"
    private const val APK_SIG_BLOCK_MAGIC = "APK Sig Block 42"

    /**
     * Returns true for build junk that must NEVER appear as deliverable chips or APK cards:
     * `.idsig`, `debug.keystore`, `*.keystore`, `*.jks`, and `*-unaligned.apk`.
     */
    fun isJunkApkArtifact(fileNameOrPath: String): Boolean {
        val name = fileNameOrPath.substringAfterLast('/').substringAfterLast('\\').trim().lowercase(Locale.US)
        if (name.isEmpty()) return false
        return name.endsWith(".idsig") ||
            name == "debug.keystore" ||
            name.endsWith(".keystore") ||
            name.endsWith(".jks") ||
            name.endsWith("-unaligned.apk") ||
            name.endsWith("_unaligned.apk")
    }

    fun computeSha256(file: File): String {
        if (!file.isFile || !file.canRead()) return ""
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(16 * 1024)
                var n = inp.read(buf)
                while (n > 0) {
                    md.update(buf, 0, n)
                    n = inp.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    /**
     * Verifies that [file] is a real, non-empty, non-unaligned APK archive containing
     * AndroidManifest.xml and either a V1 signature (`.RSA`, `.DSA`, `.EC`, or `.SF` under `META-INF/`)
     * or an Android APK Signature Scheme v2/v3 block (`APK Sig Block 42`).
     */
    fun isValidSignedApkFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (!file.name.endsWith(".apk", ignoreCase = true)) return false
        if (isJunkApkArtifact(file.name)) return false
        val hasV1AndManifest = runCatching {
            ZipFile(file).use { zip ->
                val hasManifest = zip.getEntry("AndroidManifest.xml") != null
                if (!hasManifest) return@use false to false
                var hasV1 = false
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entryName = entries.nextElement().name.uppercase(Locale.US)
                    if (entryName.startsWith("META-INF/") && (
                            entryName.endsWith(".RSA") ||
                                entryName.endsWith(".DSA") ||
                                entryName.endsWith(".EC") ||
                                entryName.endsWith(".SF")
                            )
                    ) {
                        hasV1 = true
                        break
                    }
                }
                true to hasV1
            }
        }.getOrDefault(false to false)
        if (!hasV1AndManifest.first) return false
        if (hasV1AndManifest.second) return true
        return hasApkV2SignatureBlock(file)
    }

    private fun hasApkV2SignatureBlock(file: File): Boolean {
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                if (len < 64L) return@use false
                // Search backwards up to 64 KB for ZIP EOCD signature (0x06054b50).
                val scanLen = minOf(len, 65557L).toInt()
                val tail = ByteArray(scanLen)
                raf.seek(len - scanLen)
                raf.readFully(tail)
                var eocdOffset = -1
                for (i in scanLen - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() &&
                        tail[i + 1] == 0x4B.toByte() &&
                        tail[i + 2] == 0x05.toByte() &&
                        tail[i + 3] == 0x06.toByte()
                    ) {
                        eocdOffset = i
                        break
                    }
                }
                if (eocdOffset < 0) return@use false
                // Little-endian uint32 Central Directory offset sits at EOCD + 16.
                val cdOffset = (
                    (tail[eocdOffset + 16].toLong() and 0xFFL) or
                        ((tail[eocdOffset + 17].toLong() and 0xFFL) shl 8) or
                        ((tail[eocdOffset + 18].toLong() and 0xFFL) shl 16) or
                        ((tail[eocdOffset + 19].toLong() and 0xFFL) shl 24)
                    )
                if (cdOffset < 24L || cdOffset > len) return@use false
                val magicBuf = ByteArray(16)
                raf.seek(cdOffset - 16L)
                raf.readFully(magicBuf)
                String(magicBuf, Charsets.US_ASCII) == APK_SIG_BLOCK_MAGIC
            }
        }.getOrDefault(false)
    }

    /**
     * Deduplicates APK entries by `(fileName, sizeBytes)` and SHA-256 content hash,
     * preserving newest-first order.
     */
    fun deduplicateApks(items: List<BuiltApkInfo>): List<BuiltApkInfo> {
        val out = mutableListOf<BuiltApkInfo>()
        val seenNameSize = mutableSetOf<Pair<String, Long>>()
        val seenHashes = mutableSetOf<String>()
        for (item in items.sortedByDescending { it.lastModified }) {
            if (isJunkApkArtifact(item.fileName)) continue
            val nameSizeKey = item.fileName.lowercase(Locale.US) to item.sizeBytes
            if (!seenNameSize.add(nameSizeKey)) continue
            if (item.sha256.isNotBlank() && !seenHashes.add(item.sha256)) continue
            out += item
        }
        return out
    }

    /**
     * Idempotently configures ~/.gradle/gradle.properties for low-memory ARM64 PRoot builds
     * without x86_64 aapt2 exec-format failures. Preserves unrelated keys cleanly.
     */
    fun configureGradleProperties(existing: String, aapt2Path: String): String {
        val managedKeys = setOf(
            "org.gradle.jvmargs",
            "org.gradle.daemon",
            "android.aapt2FromMavenOverride"
        )
        val preserved = existing
            .replace("\r\n", "\n")
            .lines()
            .filterNot { line ->
                val trimmed = line.trim()
                managedKeys.any { key -> trimmed.startsWith("$key=") }
            }
            .dropLastWhile { it.isBlank() }

        return buildString {
            preserved.forEach { appendLine(it) }
            appendLine("org.gradle.jvmargs=$DEFAULT_GRADLE_JVMARGS")
            appendLine("org.gradle.daemon=false")
            val cleanAapt2 = aapt2Path.trim()
            if (cleanAapt2.isNotEmpty()) {
                appendLine("android.aapt2FromMavenOverride=$cleanAapt2")
            }
        }
    }

    /** Returns true if [dir] looks like a real Android/Gradle project. */
    fun isAndroidProject(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return File(dir, "build.gradle").exists() ||
            File(dir, "build.gradle.kts").exists() ||
            File(dir, "settings.gradle").exists() ||
            File(dir, "settings.gradle.kts").exists() ||
            File(dir, "app/src/main/AndroidManifest.xml").exists()
    }

    /**
     * Scans a project directory for built `.apk` outputs (newest first).
     * Excludes androidTest APKs when regular app APKs exist, skips junk/unaligned APKs,
     * and deduplicates by filename + size/hash.
     */
    fun detectBuiltApks(projectHostDir: File, guestProjectPath: String): List<BuiltApkInfo> =
        scanApks(projectHostDir, guestProjectPath, requireVerifiedSignature = false)

    /**
     * Strict runtime scan returning ONLY verified signed `.apk` archives (skipping
     * `*-unaligned.apk`, unsigned zips, and junk artifacts) deduplicated by filename + size/hash.
     */
    fun detectVerifiedSignedApks(projectHostDir: File, guestProjectPath: String): List<BuiltApkInfo> =
        scanApks(projectHostDir, guestProjectPath, requireVerifiedSignature = true)

    private fun scanApks(
        projectHostDir: File,
        guestProjectPath: String,
        requireVerifiedSignature: Boolean
    ): List<BuiltApkInfo> {
        if (!projectHostDir.isDirectory) return emptyList()
        val found = mutableListOf<File>()
        runCatching {
            projectHostDir.walkTopDown()
                .maxDepth(10)
                .onEnter { d ->
                    d.name !in setOf(".git", ".gradle", ".codegram_shadow", "node_modules", ".codegram_uploads")
                }
                .filter {
                    it.isFile &&
                        it.name.endsWith(".apk", ignoreCase = true) &&
                        it.length() > 0L &&
                        !isJunkApkArtifact(it.name) &&
                        (!requireVerifiedSignature || isValidSignedApkFile(it))
                }
                .forEach { found += it }
        }
        val cleanGuestRoot = guestProjectPath.trimEnd('/')
        val nonTest = found.filterNot { it.name.contains("androidTest", ignoreCase = true) }
        val candidates = if (nonTest.isNotEmpty()) nonTest else found
        val mapped = candidates
            .sortedByDescending { it.lastModified() }
            .map { file ->
                val rel = file.relativeTo(projectHostDir).path.replace('\\', '/')
                BuiltApkInfo(
                    fileName = file.name,
                    hostPath = file.absolutePath,
                    guestPath = "$cleanGuestRoot/$rel",
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                    sha256 = computeSha256(file)
                )
            }
        return deduplicateApks(mapped).take(8)
    }

    /**
     * Copies a verified signed `.apk` on the Android host side into real
     * `/storage/emulated/0/Download/CodeGram/apks/<fileName>` (handling Android 10+ Scoped Storage
     * cleanly via MediaStore), triggers `MediaScannerConnection.scanFile`, and stages a private
     * copy in `filesDir/staged_apks/` so `FileProvider` 1-tap install always succeeds.
     */
    fun copyVerifiedApkToPhoneDownloads(context: Context, apk: BuiltApkInfo): Result<BuiltApkInfo> = runCatching {
        val srcFile = File(apk.hostPath)
        require(isValidSignedApkFile(srcFile)) { "Not a valid signed APK: ${apk.fileName}" }
        val digest = apk.sha256.ifBlank { computeSha256(srcFile) }
        val targetName = srcFile.name

        // 1. Always maintain a deduplicated host copy inside filesDir/staged_apks/ for FileProvider.
        val stagedDir = File(context.filesDir, "staged_apks").apply { mkdirs() }
        val stagedFile = File(stagedDir, targetName)
        val sameStaged = stagedFile.isFile &&
            stagedFile.length() == srcFile.length() &&
            (digest.isBlank() || computeSha256(stagedFile) == digest)
        if (!sameStaged) {
            srcFile.inputStream().use { inp ->
                stagedFile.outputStream().use { out ->
                    inp.copyTo(out, bufferSize = 32 * 1024)
                    out.flush()
                }
            }
        }

        // 2. Copy to public /storage/emulated/0/Download/CodeGram/apks/ with dedup + MediaScanner.
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "CodeGram/apks"
        )
        val publicFile = File(publicDir, targetName)
        val alreadyCopiedDirect = publicFile.isFile &&
            publicFile.length() == srcFile.length() &&
            (digest.isBlank() || computeSha256(publicFile) == digest)

        var scannedPath: String? = if (alreadyCopiedDirect) publicFile.absolutePath else null
        if (!alreadyCopiedDirect) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val alreadyInMediaStore = runCatching {
                    val proj = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE)
                    val sel = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
                    val args = arrayOf(targetName, "$PHONE_DOWNLOADS_APK_RELATIVE_DIR%")
                    resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, sel, args, null)?.use { c ->
                        c.moveToFirst() && c.getLong(1) == srcFile.length()
                    } ?: false
                }.getOrDefault(false)
                if (!alreadyInMediaStore) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, targetName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                        put(MediaStore.Downloads.RELATIVE_PATH, PHONE_DOWNLOADS_APK_RELATIVE_DIR)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Could not create Downloads/CodeGram/apks entry.")
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            srcFile.inputStream().use { inp ->
                                inp.copyTo(out, bufferSize = 32 * 1024)
                                out.flush()
                            }
                        } ?: error("Could not open MediaStore stream for APK.")
                        resolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                            null,
                            null
                        )
                    } catch (t: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        throw t
                    }
                }
                if (publicFile.exists()) scannedPath = publicFile.absolutePath
            } else {
                publicDir.mkdirs()
                srcFile.inputStream().use { inp ->
                    publicFile.outputStream().use { out ->
                        inp.copyTo(out, bufferSize = 32 * 1024)
                        out.flush()
                    }
                }
                scannedPath = publicFile.absolutePath
            }
        }

        val scanTarget = scannedPath ?: publicFile.absolutePath
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(scanTarget),
                arrayOf("application/vnd.android.package-archive"),
                null
            )
        }

        apk.copy(
            hostPath = stagedFile.absolutePath,
            sizeBytes = stagedFile.length(),
            sha256 = digest,
            displaySavedPath = "Downloads/CodeGram/apks/$targetName"
        )
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }

    fun createUnknownSourcesIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Launches the Android system package installer for [apkFile] using FileProvider.
     * Returns true if launched, false if permission is missing or file cannot be served.
     */
    fun installApkWithFileProvider(context: Context, apkFile: File): Result<Boolean> {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return Result.failure(IllegalArgumentException("APK file not found: ${apkFile.name}"))
        }
        if (!canInstallPackages(context)) {
            return runCatching {
                context.startActivity(createUnknownSourcesIntent(context))
                false
            }
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }
    }
}
