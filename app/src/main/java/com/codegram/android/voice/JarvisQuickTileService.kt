package com.codegram.android.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.codegram.android.CodeGramApp
import com.codegram.android.R

/**
 * Quick Settings Tile (`TileService`) for 1-tap Jarvis start/stop from the notification shade.
 * Uses Android Vector Drawable icon (`R.drawable.ic_jarvis_wave`).
 */
class JarvisQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CodeGramApp ?: return
        val controller = app.jarvisLiveController

        if (controller.isSessionActive()) {
            controller.stopSession(keepTranscripts = true)
            refreshTile()
            return
        }

        val hasKey = app.settings.geminiApiKey.isNotBlank()
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasKey || !hasMic) {
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                label = "Jarvis"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    subtitle = if (!hasKey) "Set key in app" else "Allow mic in app"
                }
                icon = Icon.createWithResource(this@JarvisQuickTileService, R.drawable.ic_jarvis_wave)
                updateTile()
            }
            return
        }

        JarvisLiveService.startOrUpdate(this, isMuted = false, statusText = "Connecting...")
        controller.startSession()
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = application as? CodeGramApp
        val st = app?.jarvisLiveController?.state?.value
        val active = app?.jarvisLiveController?.isSessionActive() == true

        tile.icon = Icon.createWithResource(this, R.drawable.ic_jarvis_wave)
        tile.label = "Jarvis"
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active && st?.isMuted == true -> "Muted"
                active -> st?.connectionState?.label ?: "Live"
                else -> "Off"
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, JarvisQuickTileService::class.java)
                )
            }
        }
    }
}
