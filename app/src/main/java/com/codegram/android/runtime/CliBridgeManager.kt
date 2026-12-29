package com.codegram.android.runtime

import android.content.Context
import android.os.FileObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Application-scoped watcher for the zero-port file control bridge.
 *
 * Host filesDir/cli_bridge is bind-mounted into PRoot as /run/codegram. Guest CLI
 * helpers atomically rename JSON spool files into /run/codegram/urls; this manager
 * consumes and deletes them, then forwards validated URLs to the app dispatcher.
 * Uses only inotify + lightweight polling: zero sockets, zero HTTP ports.
 */
class CliBridgeManager(
    context: Context,
    private val onAutoOpenUrl: (url: String, attemptId: String?) -> Unit
) {
    private val appContext = context.applicationContext
    val bridgeDir: File get() = File(appContext.filesDir, CliBridgeProtocol.HOST_BRIDGE_DIR_NAME)
    val urlSpoolDir: File get() = File(bridgeDir, CliBridgeProtocol.HOST_URL_SPOOL_DIR_NAME)

    private val started = AtomicBoolean(false)
    private val scanLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var observer: FileObserver? = null
    @Volatile
    private var pollJob: Job? = null

    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        runCatching {
            bridgeDir.mkdirs()
            urlSpoolDir.mkdirs()
        }
        startObserver()
        pollJob = scope.launch {
            while (isActive) {
                processPendingFiles()
                delay(POLL_INTERVAL_MS)
            }
        }
        processPendingFiles()
    }

    @Suppress("DEPRECATION")
    private fun startObserver() {
        runCatching {
            val obs = object : FileObserver(
                urlSpoolDir.absolutePath,
                FileObserver.CREATE or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
            ) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && path.endsWith(".json")) {
                        scope.launch { processPendingFiles() }
                    }
                }
            }
            obs.startWatching()
            observer = obs
        }
    }

    /** Processes pending spool files; returns number of valid requests dispatched. */
    fun processPendingFiles(): Int {
        synchronized(scanLock) {
            val dir = urlSpoolDir
            if (!dir.isDirectory) return 0
            val files = dir.listFiles().orEmpty()
                .filter { it.isFile && !it.name.startsWith(".") && it.name.endsWith(".json") }
                .sortedBy { it.name }
                .take(CliBridgeProtocol.MAX_FILES_PER_SCAN)
            var handled = 0
            for (file in files) {
                val text = runCatching {
                    if (file.length() > CliBridgeProtocol.MAX_SPOOL_FILE_BYTES) {
                        null
                    } else {
                        file.readText(Charsets.UTF_8)
                    }
                }.getOrNull()
                // Guest helpers use atomic rename, so any visible .json file is complete.
                runCatching { file.delete() }
                if (text.isNullOrBlank()) continue
                val request = CliBridgeProtocol.parseUrlRequest(text) ?: continue
                handled++
                runCatching { onAutoOpenUrl(request.url, request.attemptId) }
            }
            return handled
        }
    }

    fun stop() {
        runCatching { observer?.stopWatching() }
        observer = null
        runCatching { pollJob?.cancel() }
        pollJob = null
        started.set(false)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 750L
    }
}
