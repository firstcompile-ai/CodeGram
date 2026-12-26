package com.codegram.android.runtime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Android 11-15+ All Files Access (MANAGE_EXTERNAL_STORAGE) helper with
 * clean fallback for Android 8-10 and denied permission states.
 */
object StoragePermissionHelper {
    const val SHARED_PROJECTS_HOST_PATH = "/storage/emulated/0/CodeGramProjects"
    const val SHARED_PROJECTS_GUEST_PATH = "/sdcard/CodeGramProjects"
    const val INTERNAL_WORKSPACE_GUEST_PATH = "/root/workspace"

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            val readOk = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val writeOk = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            readOk && writeOk
        }
    }

    fun createAllFilesAccessIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    fun createFallbackAllFilesIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        } else {
            Intent(Settings.ACTION_SETTINGS)
        }
    }

    fun storageBindMountArgs(allFilesGranted: Boolean): List<String> {
        return if (allFilesGranted) {
            listOf("-b", "/storage/emulated/0:/sdcard")
        } else {
            emptyList()
        }
    }

    fun preferredProjectsRootGuest(allFilesGranted: Boolean): String {
        return if (allFilesGranted) SHARED_PROJECTS_GUEST_PATH else INTERNAL_WORKSPACE_GUEST_PATH
    }

    fun preferredProjectsRootHost(allFilesGranted: Boolean, internalWorkspaceDir: File): File {
        return if (allFilesGranted) {
            File(SHARED_PROJECTS_HOST_PATH).apply { runCatching { mkdirs() } }
        } else {
            internalWorkspaceDir.apply { runCatching { mkdirs() } }
        }
    }
}
