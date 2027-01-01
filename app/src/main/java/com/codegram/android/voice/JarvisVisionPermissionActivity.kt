package com.codegram.android.voice

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.codegram.android.CodeGramApp
import com.codegram.android.runtime.JarvisVisionState

/**
 * Tiny transparent single-shot Activity launched via `PendingIntent` when the user
 * double-taps the floating bubble (or speaks a screen-look command) while eyes are closed.
 *
 * NOTE: Must NOT use `android:noHistory="true"`, otherwise Android destroys this Activity
 * the instant the system screen-capture dialog appears and `ActivityResult` never fires!
 */
class JarvisVisionPermissionActivity : ComponentActivity() {

    private var oneShot: Boolean = false
    private var launchedPrompt: Boolean = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val app = application as? CodeGramApp
        val data = result.data
        app?.jarvisLiveController?.logVisionDebug(
            "Permission result: code=${result.resultCode} hasData=${data != null} oneShot=$oneShot"
        )
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            JarvisVisionService.start(this, result.resultCode, data, oneShot = oneShot)
        } else {
            app?.jarvisLiveController?.onVisionStateChanged(
                JarvisVisionState.OFF,
                note = "Screen permission denied or cancelled"
            )
        }
        finishNoAnim()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(false)
        oneShot = intent?.getBooleanExtra(EXTRA_ONE_SHOT, false) == true
        launchedPrompt = savedInstanceState?.getBoolean(KEY_LAUNCHED, false) == true
        if (launchedPrompt) return

        val app = application as? CodeGramApp
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm == null) {
            app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.OFF, note = "Screen capture unsupported")
            finishNoAnim()
            return
        }
        launchedPrompt = true
        app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.REQUESTING_PERMISSION, note = "Approve screen share dialog")
        runCatching {
            captureLauncher.launch(mpm.createScreenCaptureIntent())
        }.onFailure { err ->
            app?.jarvisLiveController?.onVisionStateChanged(
                JarvisVisionState.OFF,
                note = "Permission prompt failed: ${err.message?.take(60) ?: err::class.java.simpleName}"
            )
            finishNoAnim()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LAUNCHED, launchedPrompt)
    }

    private fun finishNoAnim() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_ONE_SHOT = "extra_one_shot"
        private const val KEY_LAUNCHED = "key_vision_prompt_launched"

        fun launchViaPendingIntent(context: Context, oneShot: Boolean = false) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, JarvisVisionPermissionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                putExtra(EXTRA_ONE_SHOT, oneShot)
            }
            val pi = PendingIntent.getActivity(
                appCtx,
                4115,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val optionsBundle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
            } else {
                null
            }
            runCatching {
                pi.send(appCtx, 0, null, null, null, null, optionsBundle)
            }.onFailure { err ->
                (appCtx as? CodeGramApp)?.jarvisLiveController?.onVisionStateChanged(
                    JarvisVisionState.OFF,
                    note = "Unable to open permission dialog: ${err.message?.take(60) ?: "blocked"}"
                )
            }
        }
    }
}
