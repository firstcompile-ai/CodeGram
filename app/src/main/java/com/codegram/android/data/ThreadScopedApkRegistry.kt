package com.codegram.android.data

import com.codegram.android.runtime.BuiltApkInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Strictly scopes built APK install banners and workspace/repo chips to their owning `chatId`
 * so a previous thread's APK banner or repo pill never leaks into a new or unrelated thread.
 */
class ThreadScopedApkRegistry(
    private val maxThreads: Int = 20,
    private val maxApksPerThread: Int = 8
) {
    private val byThread = linkedMapOf<String, List<BuiltApkInfo>>()

    @Synchronized
    fun loadFromJson(rawJson: String) {
        byThread.clear()
        if (rawJson.isBlank()) return
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val chatId = keys.next()?.trim().orEmpty()
                if (chatId.isEmpty()) continue
                val arr = root.optJSONArray(chatId) ?: continue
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
            trimLocked()
        }
    }

    @Synchronized
    fun toJson(): String {
        val root = JSONObject()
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
            root.put(chatId, arr)
        }
        return root.toString()
    }

    @Synchronized
    fun recordForThread(chatId: String?, apks: List<BuiltApkInfo>) {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return
        byThread.remove(key)
        val clean = apks.take(maxApksPerThread)
        if (clean.isNotEmpty()) {
            byThread[key] = clean
            trimLocked()
        }
    }

    @Synchronized
    fun apksForThread(chatId: String?): List<BuiltApkInfo> {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return emptyList()
        return byThread[key].orEmpty()
    }

    @Synchronized
    fun dismissForThread(chatId: String?) {
        val key = chatId?.trim().orEmpty()
        if (key.isEmpty()) return
        byThread.remove(key)
    }

    @Synchronized
    fun shouldPublishToActiveView(ownerChatId: String?, activeChatId: String?): Boolean {
        val owner = ownerChatId?.trim().orEmpty()
        val active = activeChatId?.trim().orEmpty()
        return owner.isNotEmpty() && owner == active
    }

    private fun trimLocked() {
        while (byThread.size > maxThreads) {
            val oldest = byThread.entries.firstOrNull()?.key ?: break
            byThread.remove(oldest)
        }
    }

    companion object {
        const val DEFAULT_WORKSPACE = "/root/workspace"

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
            val repo = convRepoSlug?.trim().orEmpty()
            val workspace = convWorkspacePath?.trim()?.takeIf { it.isNotBlank() } ?: DEFAULT_WORKSPACE
            return repo to workspace
        }
    }
}
