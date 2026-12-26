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
import java.util.concurrent.Executors

sealed interface PtyEvent {
    data class Ready(val pid: Int) : PtyEvent
    data class Output(val data: String) : PtyEvent
    data class Exited(val code: Int) : PtyEvent
    data class Error(val message: String) : PtyEvent
}

interface PtySessionHandle {
    val events: SharedFlow<PtyEvent>
    val isRunning: Boolean
    val isStarting: Boolean
    fun start(cols: Int = 80, rows: Int = 24)
    fun sendInputAndFlush(data: String): Boolean
    fun sendInput(data: String)
    fun resize(cols: Int, rows: Int)
    fun sendSignal(sig: Int)
    fun close()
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
) : PtySessionHandle {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "codegram-pty-stdin").apply { isDaemon = true }
    }
    private val writeLock = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var _runningFlag: Boolean = false

    @Volatile
    private var _starting: Boolean = false

    private val _events = MutableSharedFlow<PtyEvent>(extraBufferCapacity = 256)
    override val events: SharedFlow<PtyEvent> = _events.asSharedFlow()

    override val isStarting: Boolean
        get() = _starting

    override val isRunning: Boolean
        get() = _runningFlag && (process?.isAlive == true)

    override fun start(cols: Int, rows: Int) {
        if (isRunning || _starting) return
        _starting = true
        scope.launch {
            var localProc: Process? = null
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
                localProc = proc
                synchronized(writeLock) {
                    process = proc
                    writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                    _runningFlag = proc.isAlive
                    _starting = false
                }

                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        handleFrame(line)
                        line = reader.readLine()
                    }
                }
                val code = proc.waitFor()
                synchronized(writeLock) {
                    if (process === proc) {
                        _runningFlag = false
                        _starting = false
                    }
                }
                _events.emit(PtyEvent.Exited(code))
            } catch (e: Exception) {
                synchronized(writeLock) {
                    if (localProc == null || process === localProc) {
                        _runningFlag = false
                        _starting = false
                    }
                }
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

    override fun sendInputAndFlush(data: String): Boolean {
        val payload = JSONObject().put("type", "input").put("data", data)
        return writeJsonSync(payload)
    }

    override fun sendInput(data: String) {
        val payload = JSONObject().put("type", "input").put("data", data)
        writeExecutor.execute { writeJsonSync(payload) }
    }

    override fun resize(cols: Int, rows: Int) {
        val payload = JSONObject().put("type", "resize").put("cols", cols).put("rows", rows)
        writeExecutor.execute { writeJsonSync(payload) }
    }

    override fun sendSignal(sig: Int) {
        val payload = JSONObject().put("type", "signal").put("sig", sig)
        writeExecutor.execute { writeJsonSync(payload) }
    }

    override fun close() {
        val oldProc: Process?
        val oldWriter: BufferedWriter?
        synchronized(writeLock) {
            oldProc = process
            oldWriter = writer
            if (oldProc == null && oldWriter == null && !_runningFlag && !_starting) return
            runCatching {
                oldWriter?.write(JSONObject().put("type", "close").toString())
                oldWriter?.newLine()
                oldWriter?.flush()
            }
            _runningFlag = false
            _starting = false
            process = null
            writer = null
        }
        scope.launch {
            runCatching { oldWriter?.close() }
            runCatching { oldProc?.destroy() }
        }
    }

    private fun writeJsonSync(obj: JSONObject): Boolean {
        return synchronized(writeLock) {
            val proc = process
            val w = writer
            if (proc == null || w == null || !proc.isAlive) {
                false
            } else {
                runCatching {
                    w.write(obj.toString())
                    w.newLine()
                    w.flush()
                    true
                }.getOrDefault(false)
            }
        }
    }
}
