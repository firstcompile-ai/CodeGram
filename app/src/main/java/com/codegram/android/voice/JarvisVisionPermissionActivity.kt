package com.codegram.android.voice

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.codegram.android.CodeGramApp
import com.codegram.android.runtime.JarvisVisionState

/**
 * Tiny transparent single-shot Activity launched via `PendingIntent` when the user
 * double-taps the floating bubble (or speaks a screen-look command) while eyes are closed.
 * Requests Android's official `MediaProjection` permission cleanly over any active app.
 */
class JarvisVisionPermissionActivity : ComponentActivity() {

    private var oneShot: Boolean = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val app = application as? CodeGramApp
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            JarvisVisionService.start(this, result.resultCode, data, oneShot = oneShot)
        } else {
            app?.jarvisLiveController?.onVisionStateChanged(
                JarvisVisionState.OFF,
                note = "Screen permission denied"
            )
        }
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        oneShot = intent?.getBooleanExtra(EXTRA_ONE_SHOT, false) == true
        val app = application as? CodeGramApp
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm == null) {
            app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.OFF, note = "Screen capture unsupported")
            finish()
            return
        }
        app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.REQUESTING_PERMISSION, note = "Approve screen share")
        runCatching {
            captureLauncher.launch(mpm.createScreenCaptureIntent())
        }.onFailure {
            app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.OFF, note = "Permission prompt failed")
            finish()
        }
    }

    companion object {
        const val EXTRA_ONE_SHOT = "extra_one_shot"

        fun launchViaPendingIntent(context: Context, oneShot: Boolean = false) {
            val intent = Intent(context.applicationContext, JarvisVisionPermissionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                putExtra(EXTRA_ONE_SHOT, oneShot)
            }
            val pi = PendingIntent.getActivity(
                context.applicationContext,
                4115,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            runCatching { pi.send() }
        }
    }
}
