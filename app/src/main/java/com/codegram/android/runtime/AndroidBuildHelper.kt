package com.codegram.android.runtime

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

data class BuiltApkInfo(
    val fileName: String,
    val hostPath: String,
    val guestPath: String,
    val sizeBytes: Long,
    val lastModified: Long
) {
    fun formattedSize(): String {
        if (sizeBytes <= 0L) return "0 B"
        return when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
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
     * Excludes androidTest APKs when regular app APKs exist.
     */
    fun detectBuiltApks(projectHostDir: File, guestProjectPath: String): List<BuiltApkInfo> {
        if (!projectHostDir.isDirectory) return emptyList()
        val found = mutableListOf<File>()
        runCatching {
            projectHostDir.walkTopDown()
                .maxDepth(6)
                .onEnter { d ->
                    d.name !in setOf(".git", ".gradle", ".codegram_shadow", "node_modules", ".codegram_uploads")
                }
                .filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) && it.length() > 0L }
                .forEach { found += it }
        }
        val cleanGuestRoot = guestProjectPath.trimEnd('/')
        val nonTest = found.filterNot { it.name.contains("androidTest", ignoreCase = true) }
        val candidates = if (nonTest.isNotEmpty()) nonTest else found
        return candidates
            .sortedByDescending { it.lastModified() }
            .take(8)
            .map { file ->
                val rel = file.relativeTo(projectHostDir).path.replace('\\', '/')
                BuiltApkInfo(
                    fileName = file.name,
                    hostPath = file.absolutePath,
                    guestPath = "$cleanGuestRoot/$rel",
                    sizeBytes = file.length(),
                    lastModified = file.lastModified()
                )
            }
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
