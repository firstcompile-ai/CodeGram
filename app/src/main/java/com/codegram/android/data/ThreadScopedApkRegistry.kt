package com.codegram.android.data

import com.codegram.android.runtime.BuiltApkInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Strictly scopes built APK install banners, dismissal state, and workspace/repo chips
 * to their owning `chatId` so an APK built in another thread (or sitting on disk in
 * `/root/workspace` or `Downloads/CodeGram/apks/`) NEVER leaks into unrelated or new threads.
 */
class ThreadScopedApkRegistry(
    private val maxThreads: Int = 20,
    private val maxApksPerThread: Int = 8,
    private val maxDismissedPerThread: Int = 24
) {
    private val byThread = linkedMapOf<String, List<BuiltApkInfo>>()
    private val dismissedByThread = linkedMapOf<String, MutableSet<String>>()

    @Synchronized
    fun loadFromJson(rawJson: String) {
        byThread.clear()
        dismissedByThread.clear()
        if (rawJson.isBlank()) return
        runCatching {
            val root = JSONObject(rawJson)
            val threadsObj = root.optJSONObject(KEY_THREADS) ?: root
            val keys = threadsObj.keys()
            while (keys.hasNext()) {
                val chatId = keys.next()?.trim().orEmpty()
                if (chatId.isEmpty() || chatId == KEY_DISMISSED || chatId == KEY_THREADS) continue
                val arr = threadsObj.optJSONArray(chatId) ?: continue
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val fileName = o.optString("fileName", "").trim()
                        val hostPath = o.optString("hostPath", "").trim()
                        if (fileName.isEmpty() || hostPath.isEmpty()) continue
                        add(
                            BuiltApkInfo(
                                fileName = fileName,
                                hostPath = hostPath,
                                guestPath = o.optString("guestPath", ""),
                                sizeBytes = o.optLong("sizeBytes", 0L),
                                lastModified = o.optLong("lastModified", 0L),
                                sha256 = o.optString("sha256", ""),
                                displaySavedPath = o.optString("displaySavedPath", "")
                            )
                        )
                    }
                }.take(maxApksPerThread)
                if (list.isNotEmpty()) {
                    byThread[chatId] = list
                }
            }
            val dismissedObj = root.optJSONObject(KEY_DISMISSED)
            if (dismissedObj != null) {
                val dKeys = dismissedObj.keys()
                while (dKeys.hasNext()) {
                    val chatId = dKeys.next()?.trim().orEmpty()
                    if (chatId.isEmpty()) continue
                    val arr = dismissedObj.optJSONArray(chatId) ?: continue
                    val set = linkedSetOf<String>()
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set += it }
                    }
                    if (set.isNotEmpty()) {
                        dismissedByThread[chatId] = set
                    }
                }
            }
            trimLocked()
        }
    }

    @Synchronized
    fun toJson(): String {
        val threadsObj = JSONObject()
        byThread.forEach { (chatId, list) ->
            if (list.isEmpty()) return@forEach
            val arr = JSONArray()
            list.forEach { apk ->
                arr.put(
                    JSONObject().apply {
                        put("fileName", apk.fileName)
                        put("hostPath", apk.hostPath)
                        put("guestPath", apk.guestPath)
                        put("sizeBytes", apk.sizeBytes)
                        put("lastModified", apk.lastModified)
                        put("sha256", apk.sha256)
                        put("displaySavedPath", apk.displaySavedPath)
                    }
                )
            }
            threadsObj.put(chatId, arr)
        }
        val dismissedObj = JSONObject()
        dismissedByThread.forEach { (chatId, keys) ->
            if (keys.isEmpty()) return@forEach
            val arr = JSONArray()
            keys.forEach { arr.put(it) }
            dismissedObj.put(chatId, arr)
        }
        return JSONObject().apply {
            put(KEY_THREADS, threadsObj)
            put(KEY_DISMISSED, dismissedObj)
        }.toString()
    }

    @Synchronized
    fun recordForThread(chatId: String?, apks: List<BuiltApkInfo>) {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return
        val dismissed = dismissedByThread[key].orEmpty()
        val visible = apks.filterNot { isDismissedLocked(it, dismissed) }.take(maxApksPerThread)
        byThread.remove(key)
        if (visible.isNotEmpty()) {
            byThread[key] = visible
            trimLocked()
        }
    }

    @Synchronized
    fun apksForThread(chatId: String?): List<BuiltApkInfo> {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return emptyList()
        val dismissed = dismissedByThread[key].orEmpty()
        return byThread[key].orEmpty().filterNot { isDismissedLocked(it, dismissed) }
    }

    /**
     * Dismisses strictly `(chatId, apkPath)` (plus hash when present) so the banner does not
     * resurrect on re-scan or reopen, while a genuinely rebuilt APK (new hash) can still surface.
     */
    @Synchronized
    fun dismissForThread(chatId: String?, apk: BuiltApkInfo? = null) {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return
        val set = dismissedByThread.getOrPut(key) { linkedSetOf() }
        val targets = if (apk != null) listOf(apk) else byThread[key].orEmpty()
        targets.forEach { item ->
            set += dismissalKey(item)
        }
        while (set.size > maxDismissedPerThread) {
            val first = set.firstOrNull() ?: break
            set.remove(first)
        }
        if (apk == null) {
            byThread.remove(key)
        } else {
            val remaining = byThread[key].orEmpty().filterNot { isDismissedLocked(it, set) }
            if (remaining.isEmpty()) byThread.remove(key) else byThread[key] = remaining
        }
    }

    @Synchronized
    fun isDismissedForThread(chatId: String?, apk: BuiltApkInfo): Boolean {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return false
        return isDismissedLocked(apk, dismissedByThread[key].orEmpty())
    }

    @Synchronized
    fun shouldPublishToActiveView(ownerChatId: String?, activeChatId: String?): Boolean {
        val owner = ownerChatId?.trim().orEmpty()
        val active = activeChatId?.trim().orEmpty()
        return owner.isNotEmpty() && owner == active
    }

    /**
     * Filters scanned APK candidates so ONLY APKs actually built/referenced by `ownerChatId`
     * during its own run can ever attach to `ownerChatId`. Pre-existing files in shared
     * `/root/workspace` or `Downloads/CodeGram/apks/` are rejected completely.
     */
    @Synchronized
    fun filterCandidatesForThread(
        ownerChatId: String?,
        candidates: List<BuiltApkInfo>,
        turnStartedAtMs: Long,
        hasBuildActivity: Boolean,
        explicitApkGuestPaths: Set<String>
    ): List<BuiltApkInfo> {
        val key = ownerChatId?.trim().orEmpty()
        if (key.isEmpty()) return emptyList()
        val dismissed = dismissedByThread[key].orEmpty()
        val normalizedExplicit = explicitApkGuestPaths
            .map { it.trim().replace('\\', '/').lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
        val privateDirPrefix = "/root/chats/${key.lowercase(Locale.US)}/"
        return candidates.filter { apk ->
            if (isDismissedLocked(apk, dismissed)) return@filter false
            val guestNorm = apk.guestPath.trim().replace('\\', '/').lowercase(Locale.US)
            val hostNorm = apk.hostPath.trim().replace('\\', '/').lowercase(Locale.US)
            // Never surface a banner sourced directly from public phone Downloads.
            if (hostNorm.contains("/download/codegram/apks/") || guestNorm.contains("/download/codegram/apks/")) {
                return@filter false
            }
            val explicitlyBuiltByThread = guestNorm.isNotEmpty() && guestNorm in normalizedExplicit
            val insidePrivateChatDir = guestNorm.startsWith(privateDirPrefix)
            val builtDuringActiveTurn = hasBuildActivity &&
                turnStartedAtMs > 0L &&
                apk.lastModified >= (turnStartedAtMs - 2_000L)
            explicitlyBuiltByThread || insidePrivateChatDir || builtDuringActiveTurn
        }
    }

    private fun dismissalKey(apk: BuiltApkInfo): String {
        val pathPart = apk.guestPath.ifBlank { apk.hostPath }.trim().replace('\\', '/').lowercase(Locale.US)
        val hashPart = apk.sha256.trim().lowercase(Locale.US)
        return if (hashPart.isNotEmpty()) "$pathPart::$hashPart" else pathPart
    }

    private fun isDismissedLocked(apk: BuiltApkInfo, dismissed: Set<String>): Boolean {
        if (dismissed.isEmpty()) return false
        val fullKey = dismissalKey(apk)
        val pathOnly = apk.guestPath.ifBlank { apk.hostPath }.trim().replace('\\', '/').lowercase(Locale.US)
        return fullKey in dismissed || (apk.sha256.isBlank() && pathOnly in dismissed)
    }

    private fun trimLocked() {
        while (byThread.size > maxThreads) {
            val oldest = byThread.entries.firstOrNull()?.key ?: break
            byThread.remove(oldest)
        }
        while (dismissedByThread.size > maxThreads) {
            val oldest = dismissedByThread.entries.firstOrNull()?.key ?: break
            dismissedByThread.remove(oldest)
        }
    }

    companion object {
        private const val KEY_THREADS = "threads"
        private const val KEY_DISMISSED = "dismissed"
        const val DEFAULT_WORKSPACE = "/root/workspace"

        fun isSharedRootWorkspace(guestPath: String): Boolean {
            val clean = guestPath.trim().trimEnd('/').lowercase(Locale.US)
            return clean.isEmpty() || clean == DEFAULT_WORKSPACE || clean == "/root"
        }

        /**
         * Resolves the `(repoSlug, workspacePath)` strictly for the active thread.
         * A brand-new (`activeChatId == null`) thread always starts clean with no leaked repo/workspace.
         */
        fun resolveScopedWorkspace(
            activeChatId: String?,
            convRepoSlug: String?,
            convWorkspacePath: String?
        ): Pair<String, String> {
            if (activeChatId.isNullOrBlank()) {
                return "" to DEFAULT_WORKSPACE
            }
            val repo = LiveBuildRepoDetector.normalizeRepoSlug(convRepoSlug)
            val workspace = convWorkspacePath?.trim()?.takeIf { it.isNotBlank() } ?: DEFAULT_WORKSPACE
            return repo to workspace
        }
    }
}
