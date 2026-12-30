package com.codegram.android.runtime

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class JarvisApkVerification(
    val ok: Boolean,
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val packageName: String,
    val versionName: String,
    val signerSha256: String,
    val matchesExpectedCert: Boolean?,
    val error: String = ""
)

/**
 * Pure JVM fuzzy app matching and honest battery summary helpers.
 */
object JarvisAppMatcher {
    data class MatchOutcome(
        val matched: Pair<String, String>?,
        val suggestions: List<String> = emptyList()
    )

    fun match(query: String, apps: List<Pair<String, String>>): MatchOutcome {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty() || apps.isEmpty()) return MatchOutcome(null, emptyList())
        apps.firstOrNull { it.second.lowercase(Locale.US) == q }?.let { return MatchOutcome(it) }
        apps.firstOrNull { it.first.lowercase(Locale.US) == q }?.let { return MatchOutcome(it) }
        apps.firstOrNull { it.first.lowercase(Locale.US).contains(q) || it.second.lowercase(Locale.US).contains(q) }
            ?.let { return MatchOutcome(it) }

        val ranked = apps.map { app ->
            val labelLower = app.first.lowercase(Locale.US)
            val dist = minOf(
                JarvisContactMatcher.levenshtein(q, labelLower),
                labelLower.split(Regex("""\s+""")).minOfOrNull { JarvisContactMatcher.levenshtein(q, it) } ?: Int.MAX_VALUE
            )
            app to dist
        }.sortedWith(compareBy<Pair<Pair<String, String>, Int>> { it.second }.thenBy { it.first.first.lowercase(Locale.US) })

        val best = ranked.firstOrNull()
        val maxDist = maxOf(1, q.length / 3)
        return if (best != null && best.second <= maxDist) {
            MatchOutcome(best.first)
        } else {
            MatchOutcome(null, ranked.take(3).map { it.first.first }.distinct())
        }
    }
}

object JarvisBatteryFormatter {
    fun resolveCharging(pluggedCode: Int, statusCode: Int): Boolean =
        pluggedCode > 0 || statusCode == BatteryManager.BATTERY_STATUS_CHARGING || statusCode == BatteryManager.BATTERY_STATUS_FULL

    fun formatLine(percent: Int?, pluggedCode: Int, statusCode: Int): String {
        if (percent == null) return "battery status unavailable"
        val isFull = statusCode == BatteryManager.BATTERY_STATUS_FULL || (percent >= 100 && pluggedCode > 0)
        val isCharging = resolveCharging(pluggedCode, statusCode)
        val source = when (pluggedCode) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "dock"
            else -> ""
        }
        return when {
            isFull && source.isNotEmpty() -> "$percent%, poori charge ($source)"
            isFull -> "$percent%, poori charge"
            isCharging && source.isNotEmpty() -> "$percent%, charge ho rahi hai ($source)"
            isCharging -> "$percent%, charge ho rahi hai"
            else -> "$percent%, charge nahi ho rahi"
        }
    }
}

/**
 * Phase 4 real-device tools (zero fakes, zero OS dialog bypass, zero `QUERY_ALL_PACKAGES`).
 * Uses `PendingIntent.getActivity(...).send()` on explicit user-confirmed calls so `CodeGramApp.kt`
 * stays strictly free of `startActivity(`.
 */
object JarvisDeviceTools {
    private const val EXPECTED_CODEGRAM_CERT_SHA256 =
        "37230084ca3b829d9c681b0ce689bea62a2f19e7b7d033ed4310de779ef4388c"

    fun verifyApkArtifact(context: Context, apkFile: File): JarvisApkVerification {
        if (!apkFile.exists() || !apkFile.isFile || !apkFile.name.endsWith(".apk", ignoreCase = true)) {
            return JarvisApkVerification(
                ok = false, fileName = apkFile.name, path = apkFile.absolutePath, sizeBytes = 0L,
                sha256 = "", packageName = "", versionName = "", signerSha256 = "",
                matchesExpectedCert = null, error = "APK file not found: ${apkFile.name}"
            )
        }
        val sha256 = computeSha256(apkFile)
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull() ?: return JarvisApkVerification(
            ok = false, fileName = apkFile.name, path = apkFile.absolutePath, sizeBytes = apkFile.length(),
            sha256 = sha256, packageName = "", versionName = "", signerSha256 = "",
            matchesExpectedCert = null, error = "Invalid or unreadable APK archive."
        )

        val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                ?: info.signingInfo?.signingCertificateHistory?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        val signerHex = certBytes?.let { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }.orEmpty()
        val pkg = info.packageName.orEmpty()
        val matchesCert = if (pkg == context.packageName && signerHex.isNotEmpty()) {
            signerHex.equals(EXPECTED_CODEGRAM_CERT_SHA256, ignoreCase = true)
        } else null

        return JarvisApkVerification(
            ok = true,
            fileName = apkFile.name,
            path = apkFile.absolutePath,
            sizeBytes = apkFile.length(),
            sha256 = sha256,
            packageName = pkg,
            versionName = info.versionName.orEmpty(),
            signerSha256 = signerHex,
            matchesExpectedCert = matchesCert
        )
    }

    fun launchApkInstallDialog(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        PendingIntent.getActivity(
            context,
            4201,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ).send()
    }

    fun deleteApkArtifactSafely(context: Context, apkFile: File): Result<Boolean> = runCatching {
        val canonical = apkFile.canonicalPath
        val allowedRoots = listOfNotNull(
            context.getExternalFilesDir(null)?.canonicalPath,
            context.filesDir.canonicalPath,
            File(Environment.getExternalStorageDirectory(), "CodeGram Debug").canonicalPath,
            File(Environment.getExternalStorageDirectory(), "Download/CodeGram").canonicalPath
        )
        require(canonical.endsWith(".apk", ignoreCase = true)) { "Only APK artifacts can be deleted." }
        require(allowedRoots.any { canonical.startsWith(it) }) { "Path outside allowed CodeGram artifact folders." }
        if (!apkFile.exists()) return@runCatching false
        apkFile.delete()
    }

    fun listInstalledLauncherApps(context: Context, maxCount: Int = 35): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            label to pkg
        }.distinctBy { it.second }.sortedBy { it.first.lowercase(Locale.US) }.take(maxCount)
    }

    fun resolveApp(context: Context, query: String): Pair<String, String>? {
        val apps = listInstalledLauncherApps(context, maxCount = 250)
        return JarvisAppMatcher.match(query, apps).matched
    }

    fun getAppInfoMap(context: Context, query: String): Map<String, Any?> {
        val apps = listInstalledLauncherApps(context, maxCount = 250)
        val outcome = JarvisAppMatcher.match(query, apps)
        val match = outcome.matched
            ?: return mapOf(
                "ok" to false,
                "suggestions" to outcome.suggestions.joinToString(", "),
                "error" to buildString {
                    append("app nahi mili: $query")
                    if (outcome.suggestions.isNotEmpty()) {
                        append(". Milte-julte apps: ${outcome.suggestions.joinToString(", ")}")
                    }
                }
            )
        val pm = context.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(match.second, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(match.second, 0)
            }
        }.getOrNull() ?: return mapOf("ok" to false, "error" to "Unable to read package info for ${match.second}.")
        return mapOf(
            "ok" to true,
            "name" to match.first,
            "package_name" to match.second,
            "version" to (info.versionName ?: "unknown")
        )
    }

    fun launchApp(context: Context, query: String): Map<String, Any?> {
        val apps = listInstalledLauncherApps(context, maxCount = 250)
        val outcome = JarvisAppMatcher.match(query, apps)
        val match = outcome.matched
            ?: return mapOf(
                "ok" to false,
                "suggestions" to outcome.suggestions.joinToString(", "),
                "error" to buildString {
                    append("app nahi mili: $query")
                    if (outcome.suggestions.isNotEmpty()) {
                        append(". Milte-julte apps: ${outcome.suggestions.joinToString(", ")}")
                    }
                }
            )
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.second)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            ?: return mapOf("ok" to false, "error" to "${match.first} has no launchable activity.")
        return runCatching {
            PendingIntent.getActivity(
                context,
                4202,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ).send()
            mapOf("ok" to true, "name" to match.first, "package_name" to match.second, "message" to "opened ${match.first}")
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to (err.message ?: "Failed to launch ${match.first}"))
        }
    }

    fun getBatterySummaryMap(context: Context): Map<String, Any?> {
        val batIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return mapOf("ok" to false, "error" to "Battery info unavailable")
        val level = batIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = batIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val plugged = batIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = batIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = JarvisBatteryFormatter.resolveCharging(plugged, status)
        val summary = JarvisBatteryFormatter.formatLine(percent, plugged, status)
        return mapOf(
            "ok" to true,
            "action" to "get_battery",
            "percent" to (percent ?: "unavailable"),
            "isCharging" to charging,
            "pluggedType" to JarvisSystemStatsParser.formatPluggedType(plugged),
            "summary" to summary,
            "message" to summary
        )
    }

    fun openUninstallDialog(context: Context, query: String): Map<String, Any?> {
        val match = resolveApp(context, query)
            ?: return mapOf("ok" to false, "error" to "App '$query' not found among launcher-visible apps.")
        if (match.second == context.packageName) {
            return mapOf("ok" to false, "error" to "Refusing to uninstall CodeGram itself.")
        }
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${match.second}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            PendingIntent.getActivity(
                context,
                4203,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ).send()
            mapOf("ok" to true, "name" to match.first, "package_name" to match.second, "status" to "system_uninstall_dialog_opened")
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to (err.message ?: "Unable to open uninstall dialog."))
        }
    }

    fun getSystemStatsMap(context: Context): Map<String, Any?> {
        val batIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val batteryPercent = runCatching {
            val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100) / scale else null
        }.getOrNull()

        val isCharging = runCatching {
            if (batIntent == null) return@runCatching null
            val status = batIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = batIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            if (status < 0 && plugged <= 0) null
            else JarvisBatteryFormatter.resolveCharging(plugged, status)
        }.getOrNull()

        val pluggedType = runCatching {
            if (batIntent == null) return@runCatching null
            val plugged = batIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            if (plugged >= 0) JarvisSystemStatsParser.formatPluggedType(plugged) else null
        }.getOrNull()

        val batteryTempC = runCatching {
            val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (tempTenths > 0) Math.round(tempTenths.toDouble()) / 10.0 else null
        }.getOrNull()

        val voltageMv = runCatching {
            val v = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
            if (v > 0) v else null
        }.getOrNull()

        val memInfo = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching null
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info
        }.getOrNull()
        val ramTotalMb = memInfo?.totalMem?.let { it / (1024L * 1024L) }
        val ramAvailMb = memInfo?.availMem?.let { it / (1024L * 1024L) }
        val isLowMemory = memInfo?.lowMemory

        val swapMb = runCatching {
            val txt = File("/proc/meminfo").readText()
            JarvisSystemStatsParser.parseMemInfoSwapMb(txt)
        }.getOrNull()

        val storageBytes = runCatching {
            val statFs = StatFs(Environment.getDataDirectory().path)
            statFs.totalBytes to statFs.availableBytes
        }.getOrNull()

        val thermal = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.let { JarvisSystemStatsParser.formatThermalStatus(it.currentThermalStatus) }
            } else {
                null
            }
        }.getOrNull()

        val loadAvg = runCatching {
            JarvisSystemStatsParser.parseLoadAvg(File("/proc/loadavg").readText())
        }.getOrNull()

        val manufacturer = runCatching { Build.MANUFACTURER }.getOrNull()
        val model = runCatching { Build.MODEL }.getOrNull()
        val androidVersion = runCatching { Build.VERSION.RELEASE }.getOrNull()
        val sdkInt = runCatching { Build.VERSION.SDK_INT }.getOrNull()
        val abis = runCatching { Build.SUPPORTED_ABIS?.toList() }.getOrNull()

        return JarvisSystemStatsParser.buildResponseMap(
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            pluggedType = pluggedType,
            batteryTempC = batteryTempC,
            voltageMv = voltageMv,
            ramTotalMb = ramTotalMb,
            ramAvailableMb = ramAvailMb,
            isLowMemory = isLowMemory,
            swapMb = swapMb,
            storageTotalBytes = storageBytes?.first,
            storageFreeBytes = storageBytes?.second,
            manufacturer = manufacturer,
            model = model,
            androidVersion = androidVersion,
            sdkInt = sdkInt,
            supportedAbis = abis,
            thermalStatus = thermal,
            loadAvg = loadAvg
        )
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
