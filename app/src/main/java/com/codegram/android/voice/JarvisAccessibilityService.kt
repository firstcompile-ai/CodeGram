package com.codegram.android.voice

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.codegram.android.runtime.JarvisAccessibilityPolicy
import com.codegram.android.runtime.JarvisYouTubeNodeFilter
import kotlinx.coroutines.CompletableDeferred

/**
 * Scoped AccessibilityService for Jarvis (`com.whatsapp` and `com.google.android.youtube` ONLY).
 * Safety contract: NEVER clicks anything unless explicitly armed with a short TTL flag by
 * `JarvisAutomationTools`, and disarms immediately after a single click or timeout.
 */
class JarvisAccessibilityService : AccessibilityService() {

    data class ActionResult(val succeeded: Boolean, val detail: String = "")

    private val handler = Handler(Looper.getMainLooper())
    private val ytPollRunnable = object : Runnable {
        override fun run() {
            if (!activeArm.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, System.currentTimeMillis())) {
                disarm()
                return
            }
            if (tryClickFirstRealYouTubeVideo()) {
                return
            }
            handler.postDelayed(this, JarvisAccessibilityPolicy.YOUTUBE_POLL_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        val now = System.currentTimeMillis()
        if (activeArm.isExpired(now)) {
            disarm()
            return
        }
        when {
            pkg == WHATSAPP_PKG && activeArm.isActive(JarvisAccessibilityPolicy.ArmedMode.WHATSAPP_SEND, now) -> {
                tryClickWhatsAppSend()
            }
            pkg == YOUTUBE_PKG && activeArm.isActive(JarvisAccessibilityPolicy.ArmedMode.YOUTUBE_PLAY, now) -> {
                tryClickFirstRealYouTubeVideo()
            }
        }
    }

    override fun onInterrupt() {
        disarm()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ytPollRunnable)
        if (instance === this) instance = null
        disarm()
        super.onDestroy()
    }

    private fun startYouTubePolling() {
        handler.removeCallbacks(ytPollRunnable)
        handler.postDelayed(ytPollRunnable, JarvisAccessibilityPolicy.YOUTUBE_POLL_INTERVAL_MS)
    }

    private fun tryClickWhatsAppSend(): Boolean {
        val root = rootInActiveWindow ?: return false
        val byId = runCatching { root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send") }.getOrNull().orEmpty()
        val target = byId.firstOrNull { it.isClickable && it.isEnabled }
            ?: findNodeByDescription(root) { desc ->
                desc.equals("send", ignoreCase = true) || desc.equals("send message", ignoreCase = true)
            }
        if (target != null && clickSelfOrParent(target)) {
            val done = pendingResult
            disarm()
            done?.complete(ActionResult(succeeded = true, detail = "sent"))
            return true
        }
        return false
    }

    private fun tryClickFirstRealYouTubeVideo(): Boolean {
        val root = rootInActiveWindow ?: return false
        val match = findFirstRealYouTubeVideo(root) ?: return false
        val title = JarvisYouTubeNodeFilter.extractTitle(match.text?.toString(), match.contentDescription?.toString())
        if (clickSelfOrParent(match)) {
            val done = pendingResult
            handler.removeCallbacks(ytPollRunnable)
            disarm()
            done?.complete(ActionResult(succeeded = true, detail = title))
            return true
        }
        return false
    }

    private fun findFirstRealYouTubeVideo(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        if (JarvisYouTubeNodeFilter.isRealVideo(text, desc) && hasClickableAncestor(node)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findFirstRealYouTubeVideo(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun findNodeByDescription(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
        predicate: (String) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 12) return null
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (desc.isNotEmpty() && predicate(desc) && hasClickableAncestor(node)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByDescription(node.getChild(i), depth + 1, predicate)
            if (found != null) return found
        }
        return null
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo?): Boolean {
        var cur = node
        var hops = 0
        while (cur != null && hops < 4) {
            if (cur.isClickable && cur.isEnabled) return true
            cur = cur.parent
            hops++
        }
        return false
    }

    private fun clickSelfOrParent(node: AccessibilityNodeInfo?): Boolean {
        var cur = node
        var hops = 0
        while (cur != null && hops < 4) {
            if (cur.isClickable && cur.isEnabled) {
                return runCatching { cur.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            }
            cur = cur.parent
            hops++
        }
        return false
    }

    companion object {
        const val WHATSAPP_PKG = "com.whatsapp"
        const val YOUTUBE_PKG = "com.google.android.youtube"

        @Volatile
        private var instance: JarvisAccessibilityService? = null
        @Volatile
        private var activeArm: JarvisAccessibilityPolicy.ArmState = JarvisAccessibilityPolicy.disarmed()
        @Volatile
        private var pendingResult: CompletableDeferred<ActionResult>? = null

        fun armWhatsAppSend(contactName: String, last4: String): CompletableDeferred<ActionResult> {
            val deferred = CompletableDeferred<ActionResult>()
            pendingResult = deferred
            activeArm = JarvisAccessibilityPolicy.armWhatsApp(contactName, last4, System.currentTimeMillis())
            return deferred
        }

        fun armYouTubePlay(query: String): CompletableDeferred<ActionResult> {
            val deferred = CompletableDeferred<ActionResult>()
            pendingResult = deferred
            activeArm = JarvisAccessibilityPolicy.armYouTube(query, System.currentTimeMillis())
            instance?.startYouTubePolling()
            return deferred
        }

        fun disarm() {
            activeArm = JarvisAccessibilityPolicy.disarmed()
            pendingResult = null
            val svc = instance
            svc?.handler?.removeCallbacks(svc.ytPollRunnable)
        }

        fun isEnabled(context: Context): Boolean = runCatching {
            val enabledRaw = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val expected = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
            val shortName = ComponentName(context, JarvisAccessibilityService::class.java).flattenToShortString()
            enabledRaw.split(':').any { it.equals(expected, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
        }.getOrDefault(false)

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                PendingIntent.getActivity(
                    context,
                    4410,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ).send()
            }
        }
    }
}
