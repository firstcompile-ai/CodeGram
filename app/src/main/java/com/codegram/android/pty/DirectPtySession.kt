package com.codegram.android.pty

import com.codegram.android.runtime.PRootLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStreamWriter

sealed interface PtyEvent {
    data class Ready(val pid: Int) : PtyEvent
    data class Output(val data: String) : PtyEvent
    data class Exited(val code: Int) : PtyEvent
    data class Error(val message: String) : PtyEvent
}

/**
 * Direct interactive PTY bridge via pty_shell.py (--framed NDJSON).
 * Runs directly over ProcessBuilder stdin/stdout OS pipes (zero TCP ports).
 */
class DirectPtySession(
    private val launcher: PRootLauncher,
    private val mode: String = "shell",
    private val command: String = "",
    private val cwd: String = "/root/workspace",
    private val extraEnv: Map<String, String> = emptyMap()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var process: Process? = null
    private var writer: BufferedWriter? = null

    private val _events = MutableSharedFlow<PtyEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<PtyEvent> = _events.asSharedFlow()

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start(cols: Int = 80, rows: Int = 24) {
        if (isRunning) return
        scope.launch {
            try {
                val guestCmd = mutableListOf(
                    "python3",
                    "/opt/codegram/pty_shell.py",
                    "--framed",
                    "--mode", mode,
                    "--cwd", cwd,
                    "--cols", cols.toString(),
                    "--rows", rows.toString()
                )
                if (mode == "exec" && command.isNotBlank()) {
                    guestCmd += listOf("--cmd", command)
                }

                val pb = launcher.buildProcessBuilder(
                    guestCommand = guestCmd,
                    guestCwd = cwd,
                    extraEnv = extraEnv,
                    mergeStderr = true
                )
                val proc = pb.start()
                process = proc
                writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                isRunning = true

                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        handleFrame(line)
                        line = reader.readLine()
                    }
                }
                val code = proc.waitFor()
                isRunning = false
                _events.emit(PtyEvent.Exited(code))
            } catch (e: Exception) {
                isRunning = false
                _events.emit(PtyEvent.Error(e.message ?: "PTY session failed to start"))
            }
        }
    }

    private suspend fun handleFrame(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        try {
            val json = JSONObject(trimmed)
            when (json.optString("type")) {
                "ready" -> _events.emit(PtyEvent.Ready(json.optInt("pid", -1)))
                "output" -> _events.emit(PtyEvent.Output(json.optString("data", "")))
                "exit" -> _events.emit(PtyEvent.Exited(json.optInt("code", 0)))
            }
        } catch (_: Exception) {
            // Raw diagnostic output emitted before framing began (e.g. PRoot stderr).
            _events.emit(PtyEvent.Output(trimmed + "\n"))
        }
    }

    fun sendInput(data: String) {
        sendJson(JSONObject().put("type", "input").put("data", data))
    }

    fun resize(cols: Int, rows: Int) {
        sendJson(JSONObject().put("type", "resize").put("cols", cols).put("rows", rows))
    }

    fun sendSignal(sig: Int) {
        sendJson(JSONObject().put("type", "signal").put("sig", sig))
    }

    fun close() {
        if (!isRunning && process == null) return
        sendJson(JSONObject().put("type", "close"))
        scope.launch {
            runCatching {
                writer?.close()
                process?.destroy()
            }
            isRunning = false
            process = null
            writer = null
        }
    }

    private fun sendJson(obj: JSONObject) {
        val w = writer ?: return
        scope.launch {
            runCatching {
                synchronized(this@DirectPtySession) {
                    w.write(obj.toString())
                    w.newLine()
                    w.flush()
                }
            }
        }
    }
}
