package com.codegram.android.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import com.codegram.android.data.BrowserBridgeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Per-turn zero-port IPC server bridging `codegram_browser_mcp.py` inside PRoot
 * to `LiveBrowserController` on Android.
 *
 * Transport priority:
 *  1. Abstract Unix domain socket (`android.net.LocalServerSocket`) verifying
 *     `peerCredentials.uid == Process.myUid()` AND constant-time session token.
 *  2. Atomic file queue under `<cliBridgeDir>/browser/<sessionId>/{req,res}/`
 *     (automatically active concurrently so PRoot fallback works seamlessly).
 *
 * ZERO TCP or HTTP ports.
 */
class BrowserBridgeServer(
    private val cliBridgeDir: File,
    val sessionId: String,
    val sessionToken: String,
    private val onRequest: suspend (BrowserBridgeProtocol.Request, sendHeartbeat: () -> Unit) -> BrowserBridgeProtocol.Response
) {
    val socketName: String = BrowserBridgeProtocol.generateSocketName(sessionToken)
    val sessionDir: File = File(cliBridgeDir, "${BrowserBridgeProtocol.HOST_BROWSER_DIR_NAME}/$sessionId")
    val reqDir: File = File(sessionDir, BrowserBridgeProtocol.REQ_DIR_NAME)
    val resDir: File = File(sessionDir, BrowserBridgeProtocol.RES_DIR_NAME)
    val guestSessionDir: String = "${BrowserBridgeProtocol.GUEST_BROWSER_ROOT}/$sessionId"
    private val browserRootDir: File = File(cliBridgeDir, BrowserBridgeProtocol.HOST_BROWSER_DIR_NAME)
    private val activeSessionFile: File = File(browserRootDir, "active_session.json")

    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var serverSocket: LocalServerSocket? = null
    @Volatile
    private var acceptJob: Job? = null
    @Volatile
    private var filePollJob: Job? = null
    private val myUid: Int = Process.myUid()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        runCatching {
            browserRootDir.mkdirs()
            reqDir.mkdirs()
            resDir.mkdirs()
            chmodOwnerDir(browserRootDir)
            chmodOwnerDir(sessionDir)
            chmodOwnerDir(reqDir)
            chmodOwnerDir(resDir)
        }
        writeActiveSessionFile()
        startUnixSocketListener()
        startFileQueueFallback()
    }

    private fun startUnixSocketListener() {
        acceptJob = scope.launch {
            val server = runCatching { LocalServerSocket(socketName) }.getOrNull()
            if (server == null) {
                return@launch
            }
            serverSocket = server
            while (isActive && running.get()) {
                val client: LocalSocket = runCatching { server.accept() }.getOrNull() ?: break
                launch { handleSocketClient(client) }
            }
        }
    }

    private suspend fun handleSocketClient(client: LocalSocket) {
        try {
            val peerUid = runCatching { client.peerCredentials.uid }.getOrDefault(-1)
            if (peerUid != myUid) {
                return
            }
            val reader = BufferedReader(InputStreamReader(client.inputStream, Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.outputStream, Charsets.UTF_8))
            val writeLock = Any()
            val sendLine: (String) -> Unit = { line ->
                synchronized(writeLock) {
                    runCatching {
                        writer.write(line)
                        writer.newLine()
                        writer.flush()
                    }
                }
            }
            val line = reader.readLine() ?: return
            val (req, errResp) = BrowserBridgeProtocol.parseRequest(line, sessionToken, sessionId)
            if (errResp != null || req == null) {
                sendLine((errResp ?: BrowserBridgeProtocol.Response("", false, errorCode = "bad_request")).toJsonLine())
                return
            }
            val heartbeat = {
                sendLine(JSONObject().put("event", "heartbeat").put("id", req.id).toString())
            }
            val response = try {
                onRequest(req, heartbeat)
            } catch (t: Throwable) {
                BrowserBridgeProtocol.Response(
                    id = req.id,
                    ok = false,
                    errorCode = "internal_error",
                    errorMessage = t.message ?: "Browser tool failed"
                )
            }
            sendLine(response.toJsonLine())
        } finally {
            runCatching { client.close() }
        }
    }

    private fun startFileQueueFallback() {
        filePollJob = scope.launch {
            while (isActive && running.get()) {
                processPendingSpoolFiles()
                delay(FILE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun processPendingSpoolFiles() {
        val files = reqDir.listFiles().orEmpty()
            .filter { it.isFile && !it.name.startsWith(".") && it.name.endsWith(".json") }
            .sortedBy { it.name }
            .take(8)
        for (file in files) {
            val raw = runCatching {
                if (file.length() > BrowserBridgeProtocol.MAX_SPOOL_FILE_BYTES) null
                else file.readText(Charsets.UTF_8)
            }.getOrNull()
            runCatching { file.delete() }
            if (raw.isNullOrBlank()) continue
            scope.launch {
                val (req, errResp) = BrowserBridgeProtocol.parseRequest(raw, sessionToken, sessionId)
                if (errResp != null || req == null) {
                    val out = errResp ?: return@launch
                    if (BrowserBridgeProtocol.isSafeId(out.id)) writeSpoolResponse(out)
                    return@launch
                }
                val heartbeatFile = File(resDir, "${req.id}.hb")
                val heartbeat = {
                    runCatching { heartbeatFile.writeText(System.currentTimeMillis().toString()) }
                    Unit
                }
                val response = try {
                    onRequest(req, heartbeat)
                } catch (t: Throwable) {
                    BrowserBridgeProtocol.Response(
                        id = req.id,
                        ok = false,
                        errorCode = "internal_error",
                        errorMessage = t.message ?: "Browser tool failed"
                    )
                } finally {
                    runCatching { heartbeatFile.delete() }
                }
                writeSpoolResponse(response)
            }
        }
    }

    private fun writeSpoolResponse(response: BrowserBridgeProtocol.Response) {
        if (!BrowserBridgeProtocol.isSafeId(response.id)) return
        runCatching {
            val tmp = File(resDir, ".${response.id}.tmp")
            val finalFile = File(resDir, "${response.id}.json")
            tmp.writeText(response.toJsonLine(), Charsets.UTF_8)
            runCatching { android.system.Os.chmod(tmp.absolutePath, 0b110_100_100) }
                .onFailure { tmp.setReadable(true, false) }
            if (!tmp.renameTo(finalFile)) {
                tmp.copyTo(finalFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun chmodOwnerDir(dir: File) {
        runCatching { android.system.Os.chmod(dir.absolutePath, 0b111_000_000) }
    }

    fun isActiveSessionFilePresent(): Boolean =
        activeSessionFile.isFile && activeSessionFile.length() > 0L

    private fun writeActiveSessionFile() {
        runCatching {
            browserRootDir.mkdirs()
            val obj = JSONObject()
                .put("active", true)
                .put("socket", socketName)
                .put("dir", guestSessionDir)
                .put("session_id", sessionId)
                .put("token", sessionToken)
            val payload = obj.toString()
            val tmp = File(browserRootDir, ".active_session_${sessionId}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            runCatching { android.system.Os.chmod(tmp.absolutePath, 0b110_000_000) }
            if (!tmp.renameTo(activeSessionFile)) {
                activeSessionFile.writeText(payload, Charsets.UTF_8)
                runCatching { android.system.Os.chmod(activeSessionFile.absolutePath, 0b110_000_000) }
                tmp.delete()
            }
        }
    }

    private fun clearActiveSessionFile() {
        runCatching {
            if (activeSessionFile.exists()) {
                val raw = runCatching { activeSessionFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                if (raw.isBlank() || raw.contains(sessionId)) {
                    activeSessionFile.delete()
                }
            }
        }
    }

    fun cleanupTempFiles() {
        clearActiveSessionFile()
        runCatching { sessionDir.deleteRecursively() }
    }

    fun stop(wipeFiles: Boolean = true) {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptJob?.cancel() }
        runCatching { filePollJob?.cancel() }
        acceptJob = null
        filePollJob = null
        if (wipeFiles) {
            cleanupTempFiles()
        }
    }

    companion object {
        private const val FILE_POLL_INTERVAL_MS = 180L
    }
}
