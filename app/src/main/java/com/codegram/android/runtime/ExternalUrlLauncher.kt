package com.codegram.android.runtime

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.codegram.android.data.TerminalUrlBridge

/**
 * Single validated external-browser launcher (codegram external `ACTION_VIEW`,
 * never Custom Tabs) usable from Activity, Service, or Application scope.
 */
object ExternalUrlLauncher {
    fun launch(context: Context, rawUrl: String): Boolean {
        val clean = TerminalUrlBridge.normalizeHttpUrl(rawUrl) ?: return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
