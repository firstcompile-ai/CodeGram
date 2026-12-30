package com.codegram.android.runtime

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Pure JVM policy & math helpers for CodeGram Jarvis Device & Hardware Control Gateway.
 * Original MIT code — zero Android framework dependencies so unit tests run fast in CI.
 */
object JarvisHardwarePolicy {
    val SUPPORTED_ACTIONS: Set<String> = linkedSetOf(
        "get_time",
        "get_battery",
        "get_network_info",
        "set_torch",
        "get_volume",
        "set_volume",
        "mute_vibrate",
        "get_brightness",
        "set_brightness",
        "get_wifi_status",
        "set_wifi",
        "get_bluetooth_status",
        "set_bluetooth",
        "get_dnd_status",
        "set_dnd",
        "open_settings_panel",
        "audio_routing_info",
        "whatsapp_message",
        "play_youtube"
    )

    private val DIRECT_TOOL_ALIASES: Map<String, String> = mapOf(
        "get_time" to "get_time",
        "get_date_time" to "get_time",
        "get_battery" to "get_battery",
        "battery_status" to "get_battery",
        "get_network_info" to "get_network_info",
        "set_torch" to "set_torch",
        "toggle_flashlight" to "set_torch",
        "set_flashlight" to "set_torch",
        "get_volume" to "get_volume",
        "set_volume" to "set_volume",
        "set_stream_volume" to "set_volume",
        "mute_volume" to "mute_vibrate",
        "set_ringer_mode" to "mute_vibrate",
        "mute_vibrate" to "mute_vibrate",
        "get_brightness" to "get_brightness",
        "set_brightness" to "set_brightness",
        "get_wifi_status" to "get_wifi_status",
        "set_wifi" to "set_wifi",
        "toggle_wifi" to "set_wifi",
        "get_bluetooth_status" to "get_bluetooth_status",
        "set_bluetooth" to "set_bluetooth",
        "toggle_bluetooth" to "set_bluetooth",
        "get_dnd_status" to "get_dnd_status",
        "set_dnd" to "set_dnd",
        "open_system_settings_panel" to "open_settings_panel",
        "open_settings_panel" to "open_settings_panel",
        "audio_routing_and_bt_info" to "audio_routing_info",
        "audio_routing_info" to "audio_routing_info",
        "whatsapp_message" to "whatsapp_message",
        "send_whatsapp" to "whatsapp_message",
        "play_youtube" to "play_youtube",
        "youtube_play" to "play_youtube"
    )

    fun resolveAliasAction(toolName: String): String? =
        DIRECT_TOOL_ALIASES[toolName.trim().lowercase(Locale.US)]

    fun normalizeAction(raw: String?): String? {
        val clean = raw?.trim()?.lowercase(Locale.US)
            ?.replace(Regex("""[\s-]+"""), "_")
            .orEmpty()
        if (clean.isEmpty()) return null
        if (clean in SUPPORTED_ACTIONS) return clean
        return when (clean) {
            "time", "clock", "date" -> "get_time"
            "battery", "charge", "charging" -> "get_battery"
            "network", "internet", "signal" -> "get_network_info"
            "torch", "flashlight", "flash", "light" -> "set_torch"
            "volume", "vol" -> "set_volume"
            "mute", "vibrate", "silent", "ringer" -> "mute_vibrate"
            "brightness", "screen_brightness" -> "set_brightness"
            "wifi", "wi_fi" -> "get_wifi_status"
            "bluetooth", "bt" -> "get_bluetooth_status"
            "dnd", "do_not_disturb" -> "get_dnd_status"
            "settings", "panel", "settings_panel" -> "open_settings_panel"
            "audio", "audio_routing", "headphones", "bt_audio" -> "audio_routing_info"
            "whatsapp", "wa_message", "wa" -> "whatsapp_message"
            "youtube", "yt", "play_song" -> "play_youtube"
            else -> DIRECT_TOOL_ALIASES[clean]
        }
    }

    fun percentToStreamIndex(percent: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        return ((percent.coerceIn(0, 100) / 100.0) * maxIndex).roundToInt().coerceIn(0, maxIndex)
    }

    fun streamIndexToPercent(index: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        return ((index.coerceIn(0, maxIndex) * 100.0) / maxIndex).roundToInt().coerceIn(0, 100)
    }

    fun percentToBrightnessByte(percent: Int): Int =
        ((percent.coerceIn(0, 100) / 100.0) * 255.0).roundToInt().coerceIn(1, 255)

    fun brightnessByteToPercent(value: Int): Int =
        ((value.coerceIn(0, 255) * 100.0) / 255.0).roundToInt().coerceIn(0, 100)

    fun parseBooleanToggle(raw: String?): Boolean? = when (raw?.trim()?.lowercase(Locale.US)) {
        "true", "on", "enable", "enabled", "1", "start", "chalu", "khulo" -> true
        "false", "off", "disable", "disabled", "0", "stop", "band", "bujhao" -> false
        else -> null
    }

    fun parsePercent(raw: String?): Int? {
        val clean = raw?.trim().orEmpty()
        val m = Regex("""(\d{1,3})""").find(clean) ?: return null
        return m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
    }

    fun resolveStreamKey(raw: String?): String = when (raw?.trim()?.lowercase(Locale.US)) {
        "ring", "ringer", "ringtone" -> "ring"
        "alarm", "alarms" -> "alarm"
        "notif", "notification", "notifications" -> "notification"
        "call", "voice", "voice_call" -> "call"
        else -> "media"
    }

    fun resolveSettingsPanelKey(raw: String?): String = when (raw?.trim()?.lowercase(Locale.US)) {
        "wifi", "wi-fi", "wi_fi" -> "wifi"
        "internet", "mobile_data", "data" -> "internet"
        "volume", "vol" -> "volume"
        "sound", "audio" -> "sound"
        "nfc" -> "nfc"
        "display", "brightness", "screen" -> "display"
        "bluetooth", "bt" -> "bluetooth"
        "dnd", "do_not_disturb", "zen" -> "dnd"
        "battery", "power" -> "battery"
        "apps", "applications" -> "apps"
        "storage", "space" -> "storage"
        "date", "time", "clock" -> "date"
        "location", "gps" -> "location"
        "accessibility" -> "accessibility"
        "developer", "dev" -> "developer"
        "overlay", "draw_over_apps" -> "overlay"
        else -> "settings"
    }
}

/**
 * Direct native Android Device & Hardware Control Gateway for CodeGram Jarvis.
 * Uses `PendingIntent.getActivity(...).send()` so `CodeGramApp.kt` stays free of `startActivity(`.
 * Zero cloud backends, zero root required, honest permission/OS-restriction fallbacks.
 */
object JarvisHardwareTools {
    @Volatile
    private var lastTorchEnabled: Boolean = false

    suspend fun executeAction(
        context: Context,
        rawAction: String?,
        args: Map<String, String>,
        onRequestContactsPermission: () -> Unit = {}
    ): Map<String, Any?> {
        val action = JarvisHardwarePolicy.normalizeAction(rawAction)
            ?: return mapOf(
                "ok" to false,
                "error" to "Unsupported device action '${rawAction.orEmpty()}'. Supported: ${JarvisHardwarePolicy.SUPPORTED_ACTIONS.joinToString(", ")}."
            )
        val appCtx = context.applicationContext
        return runCatching {
            when (action) {
                "get_time" -> getTimeMap()
                "get_battery" -> JarvisDeviceTools.getBatterySummaryMap(appCtx)
                "get_network_info" -> getNetworkInfoMap(appCtx)
                "set_torch" -> setTorchMap(appCtx, args["value"] ?: args["on"] ?: args["enabled"] ?: args["state"])
                "get_volume" -> getVolumeMap(appCtx, args["stream"])
                "set_volume" -> setVolumeMap(appCtx, args["stream"], args["value"] ?: args["percent"] ?: args["level"])
                "mute_vibrate" -> setRingerModeMap(appCtx, args["value"] ?: args["mode"])
                "get_brightness" -> getBrightnessMap(appCtx)
                "set_brightness" -> setBrightnessMap(appCtx, args["value"] ?: args["level"])
                "get_wifi_status" -> getWifiStatusMap(appCtx)
                "set_wifi" -> setWifiMap(appCtx)
                "get_bluetooth_status" -> getBluetoothStatusMap(appCtx)
                "set_bluetooth" -> setBluetoothMap(appCtx)
                "get_dnd_status" -> getDndStatusMap(appCtx)
                "set_dnd" -> setDndMap(appCtx, args["value"] ?: args["enabled"] ?: args["mode"])
                "open_settings_panel" -> openSettingsPanelMap(appCtx, args["panel"] ?: args["value"])
                "audio_routing_info" -> getAudioRoutingInfoMap(appCtx)
                "whatsapp_message" -> JarvisAutomationTools.sendWhatsAppMessage(
                    context = appCtx,
                    rawName = args["name"] ?: args["contact"] ?: args["recipient"],
                    rawMessage = args["message"] ?: args["text"] ?: args["value"],
                    onRequestContactsPermission = onRequestContactsPermission
                )
                "play_youtube" -> JarvisAutomationTools.playYouTube(
                    context = appCtx,
                    rawQuery = args["query"] ?: args["song"] ?: args["video"] ?: args["value"] ?: args["name"]
                )
                else -> mapOf("ok" to false, "error" to "Unhandled action: $action")
            }
        }.getOrElse { err ->
            mapOf("ok" to false, "action" to action, "error" to (err.message ?: "Hardware action failed"))
        }
    }

    private fun getTimeMap(): Map<String, Any?> {
        val now = Date()
        val tz = TimeZone.getDefault()
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = tz }
        val time24Fmt = SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = tz }
        val dateFmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).apply { timeZone = tz }
        val formattedLine = "${dateFmt.format(now)}, ${timeFmt.format(now)}"
        return mapOf(
            "ok" to true,
            "action" to "get_time",
            "summary" to formattedLine,
            "message" to formattedLine,
            "time_12h" to timeFmt.format(now),
            "time_24h" to time24Fmt.format(now),
            "date" to dateFmt.format(now),
            "timezone" to tz.id
        )
    }

    private fun getNetworkInfoMap(context: Context): Map<String, Any?> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return mapOf("ok" to false, "error" to "ConnectivityManager unavailable")
        val net = cm.activeNetwork
            ?: return mapOf("ok" to true, "action" to "get_network_info", "connected" to false, "transport" to "Offline")
        val caps = cm.getNetworkCapabilities(net)
            ?: return mapOf("ok" to true, "action" to "get_network_info", "connected" to false, "transport" to "Unknown")
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Other"
        }
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val downMbps = caps.linkDownstreamBandwidthKbps / 1000.0
        val upMbps = caps.linkUpstreamBandwidthKbps / 1000.0
        return mapOf(
            "ok" to true,
            "action" to "get_network_info",
            "connected" to true,
            "transport" to transport,
            "internet_validated" to validated,
            "metered" to metered,
            "down_est_mbps" to String.format(Locale.US, "%.1f", downMbps),
            "up_est_mbps" to String.format(Locale.US, "%.1f", upMbps)
        )
    }

    private fun setTorchMap(context: Context, rawValue: String?): Map<String, Any?> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return mapOf("ok" to false, "error" to "CameraManager unavailable")
        val camId = cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return mapOf("ok" to false, "error" to "No flashlight hardware found on this device.")

        val target = JarvisHardwarePolicy.parseBooleanToggle(rawValue) ?: !lastTorchEnabled
        cm.setTorchMode(camId, target)
        lastTorchEnabled = target
        val stateLabel = if (target) "torch on" else "torch off"
        return mapOf("ok" to true, "action" to "set_torch", "torch_enabled" to target, "message" to stateLabel)
    }

    private fun streamConstant(key: String): Int = when (key) {
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        "call" -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    private fun getVolumeMap(context: Context, rawStream: String?): Map<String, Any?> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return mapOf("ok" to false, "error" to "AudioManager unavailable")
        val key = JarvisHardwarePolicy.resolveStreamKey(rawStream)
        val stream = streamConstant(key)
        val cur = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream)
        val pct = JarvisHardwarePolicy.streamIndexToPercent(cur, max)
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        return mapOf(
            "ok" to true,
            "action" to "get_volume",
            "stream" to key,
            "percent" to pct,
            "index" to "$cur/$max",
            "ringer_mode" to ringer
        )
    }

    private fun setVolumeMap(context: Context, rawStream: String?, rawValue: String?): Map<String, Any?> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return mapOf("ok" to false, "error" to "AudioManager unavailable")
        val key = JarvisHardwarePolicy.resolveStreamKey(rawStream)
        val stream = streamConstant(key)
        val max = am.getStreamMaxVolume(stream)
        val cur = am.getStreamVolume(stream)
        val valNorm = rawValue?.trim()?.lowercase(Locale.US).orEmpty()
        val targetIndex = when {
            valNorm in setOf("up", "increase", "badhao", "high", "zyada") -> (cur + maxOf(1, max / 10)).coerceAtMost(max)
            valNorm in setOf("down", "decrease", "kam", "low") -> (cur - maxOf(1, max / 10)).coerceAtLeast(0)
            valNorm in setOf("max", "full") -> max
            valNorm in setOf("min", "mute", "zero", "off") -> 0
            else -> {
                val pct = JarvisHardwarePolicy.parsePercent(valNorm)
                    ?: return mapOf("ok" to false, "error" to "Provide volume 0-100, up, down, max, or mute.")
                JarvisHardwarePolicy.percentToStreamIndex(pct, max)
            }
        }
        return runCatching {
            val targetPct = JarvisHardwarePolicy.streamIndexToPercent(targetIndex, max)
            am.setStreamVolume(stream, targetIndex, 0)
            var voiceCallPct: Int? = null
            // Keep STREAM_VOICE_CALL in sync when adjusting default/media volume during MODE_IN_COMMUNICATION
            if (key == "media") {
                val callMax = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
                val callIdx = JarvisHardwarePolicy.percentToStreamIndex(targetPct, callMax)
                runCatching {
                    am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, callIdx, 0)
                    voiceCallPct = JarvisHardwarePolicy.streamIndexToPercent(am.getStreamVolume(AudioManager.STREAM_VOICE_CALL), callMax)
                }
            }
            val newPct = JarvisHardwarePolicy.streamIndexToPercent(am.getStreamVolume(stream), max)
            val result = linkedMapOf<String, Any?>(
                "ok" to true,
                "action" to "set_volume",
                "stream" to key,
                "percent" to newPct,
                "index" to "${am.getStreamVolume(stream)}/$max",
                "message" to "volume $newPct%"
            )
            if (voiceCallPct != null) {
                result["voice_call_percent"] = voiceCallPct
            }
            result
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to (err.message ?: "Unable to change $key volume (DND policy may be required)."))
        }
    }

    private fun setRingerModeMap(context: Context, rawMode: String?): Map<String, Any?> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return mapOf("ok" to false, "error" to "AudioManager unavailable")
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val modeKey = rawMode?.trim()?.lowercase(Locale.US).orEmpty()
        val target = when {
            modeKey.contains("vibrate") || modeKey.contains("vibe") -> AudioManager.RINGER_MODE_VIBRATE
            modeKey.contains("silent") || modeKey.contains("mute") || modeKey == "off" -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        if (target == AudioManager.RINGER_MODE_SILENT && nm != null && !nm.isNotificationPolicyAccessGranted) {
            launchSettingsIntent(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), 4302)
            return mapOf(
                "ok" to false,
                "status" to "permission_required",
                "error" to "Grant Do Not Disturb access in the opened screen to enable silent mode."
            )
        }
        am.ringerMode = target
        val label = when (target) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        return mapOf("ok" to true, "action" to "mute_vibrate", "ringer_mode" to label)
    }

    private fun getBrightnessMap(context: Context): Map<String, Any?> {
        val cr = context.contentResolver
        val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1)
        val autoMode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
        return mapOf(
            "ok" to true,
            "action" to "get_brightness",
            "percent" to if (cur >= 0) JarvisHardwarePolicy.brightnessByteToPercent(cur) else "unavailable",
            "auto_brightness" to (autoMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        )
    }

    private fun setBrightnessMap(context: Context, rawValue: String?): Map<String, Any?> {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
            launchSettingsIntent(context, intent, 4303)
            return mapOf(
                "ok" to false,
                "status" to "permission_required",
                "error" to "Allow 'Modify system settings' in the opened screen to control brightness."
            )
        }
        val norm = rawValue?.trim()?.lowercase(Locale.US).orEmpty()
        val cr = context.contentResolver
        if (norm == "auto" || norm == "automatic") {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            return mapOf("ok" to true, "action" to "set_brightness", "auto_brightness" to true)
        }
        val pct = when {
            norm in setOf("max", "full") -> 100
            norm in setOf("min", "dim") -> 10
            else -> JarvisHardwarePolicy.parsePercent(norm)
                ?: return mapOf("ok" to false, "error" to "Provide brightness 0-100, auto, max, or dim.")
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, JarvisHardwarePolicy.percentToBrightnessByte(pct))
        return mapOf("ok" to true, "action" to "set_brightness", "percent" to pct, "auto_brightness" to false)
    }

    @Suppress("DEPRECATION")
    private fun getWifiStatusMap(context: Context): Map<String, Any?> {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wifiEnabled = runCatching { wm?.isWifiEnabled }.getOrNull()
        val connectedWifi = runCatching {
            val net = cm?.activeNetwork ?: return@runCatching false
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.getOrDefault(false)
        return mapOf(
            "ok" to true,
            "action" to "get_wifi_status",
            "wifi_enabled" to (wifiEnabled ?: "unavailable"),
            "wifi_connected" to connectedWifi
        )
    }

    private fun setWifiMap(context: Context): Map<String, Any?> {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        launchSettingsIntent(context, intent, 4304)
        return mapOf(
            "ok" to true,
            "action" to "set_wifi",
            "status" to "system_panel_opened",
            "note" to "Android 10+ requires toggling Wi-Fi in the opened system panel."
        )
    }

    private fun getBluetoothStatusMap(context: Context): Map<String, Any?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return mapOf(
                "ok" to true,
                "action" to "get_bluetooth_status",
                "bluetooth_enabled" to "permission_required",
                "note" to "BLUETOOTH_CONNECT permission not granted; ask to open Bluetooth settings."
            )
        }
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return mapOf("ok" to false, "error" to "Bluetooth unavailable on this device.")
        return mapOf(
            "ok" to true,
            "action" to "get_bluetooth_status",
            "bluetooth_enabled" to runCatching { adapter.isEnabled }.getOrDefault(false)
        )
    }

    private fun setBluetoothMap(context: Context): Map<String, Any?> {
        launchSettingsIntent(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), 4305)
        return mapOf(
            "ok" to true,
            "action" to "set_bluetooth",
            "status" to "system_settings_opened",
            "note" to "Android restricts silent Bluetooth toggling; opened Bluetooth settings."
        )
    }

    private fun getDndStatusMap(context: Context): Map<String, Any?> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return mapOf("ok" to false, "error" to "NotificationManager unavailable")
        val filter = when (nm.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms_only"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "total_silence"
            else -> "unknown"
        }
        return mapOf(
            "ok" to true,
            "action" to "get_dnd_status",
            "dnd_mode" to filter,
            "policy_access_granted" to nm.isNotificationPolicyAccessGranted
        )
    }

    private fun setDndMap(context: Context, rawValue: String?): Map<String, Any?> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return mapOf("ok" to false, "error" to "NotificationManager unavailable")
        if (!nm.isNotificationPolicyAccessGranted) {
            launchSettingsIntent(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), 4306)
            return mapOf(
                "ok" to false,
                "status" to "permission_required",
                "error" to "Grant Do Not Disturb access in the opened screen first."
            )
        }
        val norm = rawValue?.trim()?.lowercase(Locale.US).orEmpty()
        val filter = when {
            norm in setOf("off", "false", "all", "disable", "band", "0") -> NotificationManager.INTERRUPTION_FILTER_ALL
            norm.contains("alarm") -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            norm.contains("none") || norm.contains("total") -> NotificationManager.INTERRUPTION_FILTER_NONE
            else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
        }
        nm.setInterruptionFilter(filter)
        val label = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms_only"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "total_silence"
            else -> "priority"
        }
        return mapOf("ok" to true, "action" to "set_dnd", "dnd_mode" to label)
    }

    private fun openSettingsPanelMap(context: Context, rawPanel: String?): Map<String, Any?> {
        val key = JarvisHardwarePolicy.resolveSettingsPanelKey(rawPanel)
        val intent = when (key) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
            "internet" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_WIRELESS_SETTINGS)
            "volume" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_VOLUME) else Intent(Settings.ACTION_SOUND_SETTINGS)
            "nfc" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_NFC) else Intent(Settings.ACTION_NFC_SETTINGS)
            "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "dnd" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            "apps" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            "storage" -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "date" -> Intent(Settings.ACTION_DATE_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "developer" -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        launchSettingsIntent(context, intent, 4307)
        return mapOf("ok" to true, "action" to "open_settings_panel", "panel" to key, "status" to "opened")
    }

    @Suppress("DEPRECATION")
    private fun getAudioRoutingInfoMap(context: Context): Map<String, Any?> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return mapOf("ok" to false, "error" to "AudioManager unavailable")
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { dev ->
            when (dev.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired Headphones"
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    "Bluetooth LE Headset"
                } else {
                    "Audio(${dev.type})"
                }
            }
        }.distinct()
        return mapOf(
            "ok" to true,
            "action" to "audio_routing_info",
            "outputs" to outputs.joinToString(", "),
            "speakerphone_on" to am.isSpeakerphoneOn,
            "bluetooth_sco_on" to am.isBluetoothScoOn
        )
    }

    private fun launchSettingsIntent(context: Context, intent: Intent, requestCode: Int) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ).send()
    }
}
