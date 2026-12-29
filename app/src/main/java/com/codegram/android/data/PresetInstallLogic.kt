package com.codegram.android.data

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure parsing, phase, log-retention, error and MCP verification helpers for
 * official plugin preset installers. Kept free of Android process APIs so the
 * behavior is unit-testable on the JVM.
 */
object PresetInstallLogic {
    const val MAX_LOG_LINES = 300
    const val MAX_LOG_LINE_CHARS = 500
    const val PHASE_DOWNLOADING = "Downloading packages..."
    const val PHASE_RESOLVING = "Resolving packages..."
    const val PHASE_LINKING = "Linking binary..."
    const val PHASE_VERIFY_MCP = "Verifying MCP..."

    private val ANSI_OSC = Regex("\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)")
    private val ANSI_CSI = Regex("\\u001B\\[[0-?]*[ -/]*[@-~]")
    private val ANSI_OTHER = Regex("\\u001B[@-_]")
    private val BRAILLE_SPINNER = Regex("[\\u2800-\\u28FF]")
    private val CONTROL_CHARS = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val MULTI_SPACE = Regex("[\\t ]+")

    /** Strips ANSI CSI/OSC escapes, carriage returns, control chars and Braille spinners. */
    fun sanitizeLogLine(raw: String): String {
        var s = raw.replace(ANSI_OSC, "")
            .replace(ANSI_CSI, "")
            .replace(ANSI_OTHER, "")
        s = BRAILLE_SPINNER.replace(s, " ")
        s = s.replace("\r", " ").replace("\n", " ")
        s = CONTROL_CHARS.replace(s, "")
        s = MULTI_SPACE.replace(s, " ").trim()
        return if (s.length > MAX_LOG_LINE_CHARS) {
            s.take(MAX_LOG_LINE_CHARS - 3) + "..."
        } else {
            s
        }
    }

    /** Splits a raw chunk on LF/CR and returns cleaned non-empty lines. */
    fun splitCleanLines(raw: String): List<String> =
        raw.split('\n', '\r')
            .map { sanitizeLogLine(it) }
            .filter { it.isNotEmpty() }

    /**
     * Reads stdout/stderr incrementally, treating both LF and CR (npm spinner updates)
     * as line delimiters and emitting sanitized lines immediately.
     */
    fun readCleanLines(input: InputStream, onLine: (String) -> Unit) {
        val reader = InputStreamReader(input, Charsets.UTF_8)
        val chunk = CharArray(2048)
        val current = StringBuilder()
        fun flush() {
            if (current.isEmpty()) return
            val clean = sanitizeLogLine(current.toString())
            current.setLength(0)
            if (clean.isNotEmpty()) onLine(clean)
        }
        try {
            while (true) {
                val n = reader.read(chunk)
                if (n <= 0) break
                for (i in 0 until n) {
                    val ch = chunk[i]
                    if (ch == '\n' || ch == '\r') {
                        flush()
                    } else if (current.length < 8192) {
                        current.append(ch)
                    }
                }
            }
            flush()
        } catch (_: Exception) {
            // Stream closed/cancelled; flush whatever was buffered cleanly.
            flush()
        }
    }

    fun appendLogLine(logLines: MutableList<String>, rawLine: String) {
        val clean = sanitizeLogLine(rawLine)
        if (clean.isEmpty()) return
        logLines.add(clean)
        while (logLines.size > MAX_LOG_LINES) {
            logLines.removeAt(0)
        }
    }

    fun tailLogs(logLines: Collection<String>): List<String> =
        logLines.toList().takeLast(MAX_LOG_LINES).map { sanitizeLogLine(it) }.filter { it.isNotEmpty() }

    /** Maps real process output to concise phase text shown on the installing card. */
    fun phaseForLogLine(line: String, fallback: String): String {
        val low = line.lowercase(Locale.US)
        if (low.isBlank()) return fallback
        return when {
            low.contains("npm error") || low.contains("npm err!") || low.contains(" err!") -> fallback
            low.startsWith("added ") && low.contains("package") -> PHASE_LINKING
            low.contains("changed ") && low.contains("package") -> PHASE_LINKING
            low.contains("linking") || low.contains("link bin") || low.contains("creating binary") -> PHASE_LINKING
            low.contains("verif") || low.contains("initialize") || low.contains("tools/list") -> PHASE_VERIFY_MCP
            low.contains("npm http fetch") || low.contains("http fetch") || low.contains("downloading") ||
                low.contains("downloaded") || low.contains("fetching") || low.contains("download ") -> PHASE_DOWNLOADING
            low.contains("npm http cache") || low.contains("cache hit") || low.contains("resolved") ||
                low.contains("resolving") || low.contains("warn deprecated") -> PHASE_RESOLVING
            else -> fallback
        }
    }

    data class ProcessRunResult(
        val exitCode: Int,
        val lines: List<String>,
        val timedOut: Boolean = false,
        val stalled: Boolean = false,
        val cancelled: Boolean = false
    )

    /**
     * Runs a process to completion while streaming sanitized stdout+stderr lines live.
     * Enforces both an overall timeout and an idle/stall timeout, and delegates full
     * process-tree termination to [killProcessTree] on cancel/timeout/stall.
     */
    fun runProcess(
        startProcess: () -> Process,
        timeoutMs: Long,
        idleTimeoutMs: Long,
        killProcessTree: (Process) -> Unit,
        onProcessStarted: (Process) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        onLine: (String) -> Unit = {}
    ): ProcessRunResult {
        val startedMs = System.currentTimeMillis()
        val lastActivityMs = java.util.concurrent.atomic.AtomicLong(startedMs)
        val finished = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val stalled = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val captured = java.util.Collections.synchronizedList(mutableListOf<String>())

        fun record(line: String) {
            lastActivityMs.set(System.currentTimeMillis())
            synchronized(captured) {
                captured.add(line)
                while (captured.size > MAX_LOG_LINES) captured.removeAt(0)
            }
            onLine(line)
        }

        val proc = startProcess()
        onProcessStarted(proc)
        val outThread = Thread({
            readCleanLines(proc.inputStream) { line -> record(line) }
        }, "codegram-preset-stdout").apply {
            isDaemon = true
            start()
        }
        val errThread = Thread({
            readCleanLines(proc.errorStream) { line -> record(line) }
        }, "codegram-preset-stderr").apply {
            isDaemon = true
            start()
        }

        fun triggerKill() {
            runCatching { killProcessTree(proc) }
        }

        try {
            var killFirstAtMs = 0L
            while (proc.isAlive) {
                val now = System.currentTimeMillis()
                if (!cancelled.get() && isCancelled()) {
                    cancelled.set(true)
                    killFirstAtMs = now
                    triggerKill()
                    runCatching { proc.destroyForcibly() }
                } else if (!cancelled.get() && !stalled.get() && !timedOut.get() &&
                    now - lastActivityMs.get() > idleTimeoutMs
                ) {
                    stalled.set(true)
                    killFirstAtMs = now
                    triggerKill()
                    runCatching { proc.destroyForcibly() }
                } else if (!cancelled.get() && !timedOut.get() && now - startedMs > timeoutMs) {
                    timedOut.set(true)
                    killFirstAtMs = now
                    triggerKill()
                    runCatching { proc.destroyForcibly() }
                }
                if (killFirstAtMs > 0L && proc.isAlive && now - killFirstAtMs > 3_000L) {
                    runCatching { proc.destroyForcibly() }
                    break
                }
                proc.waitFor(100L, TimeUnit.MILLISECONDS)
            }
            val cancelledAfterExit = isCancelled() && !finished.get()
            if (cancelledAfterExit) cancelled.set(true)
            outThread.join(1_500L)
            errThread.join(1_500L)
            val exit = runCatching { proc.exitValue() }.getOrDefault(-1)
            finishProcessTree(killProcessTree, proc)
            val snapshot = synchronized(captured) { captured.toList() }
            return ProcessRunResult(
                exitCode = exit,
                lines = snapshot,
                timedOut = timedOut.get(),
                stalled = stalled.get(),
                cancelled = cancelled.get()
            )
        } finally {
            finished.set(true)
            if (proc.isAlive || cancelled.get() || stalled.get() || timedOut.get()) {
                triggerKill()
                runCatching { if (proc.isAlive) proc.destroyForcibly() }
            }
        }
    }

    private fun finishProcessTree(killProcessTree: (Process) -> Unit, proc: Process) {
        runCatching { killProcessTree(proc) }
    }

    fun conciseErrorMessage(
        explicitError: String? = null,
        logLines: List<String> = emptyList(),
        exitCode: Int? = null,
        fallback: String = "Installation failed."
    ): String {
        val explicit = explicitError?.lineSequence()
            ?.map { sanitizeLogLine(it) }
            ?.firstOrNull { it.isNotEmpty() }
        if (!explicit.isNullOrBlank()) {
            var clean = explicit
                .replace(Regex("^npm\\s+(error|ERR!)\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^\\[codegram]\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
            if (exitCode != null && exitCode != 0 && !clean.contains("exit", ignoreCase = true)) {
                clean = "$clean (exit $exitCode)"
            }
            if (clean.isNotBlank()) {
                return if (clean.length > 260) clean.take(257) + "..." else clean
            }
        }
        val causePattern = Regex(
            "(getaddrinfo|eai_again|enotfound|econnreset|econnrefused|etimedout|eacces|eperm|" +
                "self.signed|certificate|unable to verify|\\bssl\\b|\\btls\\b|404|403|401|" +
                "no matching version|integrity|checksum|network request|reason:|timed out|timeout|" +
                "permission denied|not found)",
            RegexOption.IGNORE_CASE
        )
        val errorPattern = Regex(
            "(npm error|npm err!|failed|error|unknown option|unexpected)",
            RegexOption.IGNORE_CASE
        )
        val ignored = Regex(
            "^(npm http (cache|fetch)|npm warn deprecated|npm notice|" +
                "(npm\\s+error\\s+)?(A complete log of this run|Log files were not written|For a full error log|at\\s))",
            RegexOption.IGNORE_CASE
        )
        val candidates = logLines.asReversed()
            .map { sanitizeLogLine(it) }
            .filter { it.isNotEmpty() && !ignored.containsMatchIn(it) }
        val picked = candidates.firstOrNull { causePattern.containsMatchIn(it) }
            ?: candidates.firstOrNull { errorPattern.containsMatchIn(it) }
            ?: candidates.firstOrNull()
            ?: fallback

        var clean = picked
            .replace(Regex("^npm\\s+(error|ERR!)\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\[codegram]\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
        if (exitCode != null && exitCode != 0 && !clean.contains("exit", ignoreCase = true)) {
            clean = "$clean (exit $exitCode)"
        }
        if (clean.isBlank()) clean = fallback
        return if (clean.length > 260) clean.take(257) + "..." else clean
    }

    data class McpHandshakeResult(
        val ok: Boolean,
        val protocolVersion: String = "",
        val serverName: String = "",
        val serverVersion: String = "",
        val toolCount: Int = 0,
        val errorMessage: String = ""
    )

    /**
     * Sends legacy MCP initialize (id=1), notifications/initialized, then tools/list (id=2)
     * and requires valid JSON-RPC responses for both ids. Used to prove the cached preset
     * MCP server genuinely serves JSON-RPC over stdio after installation.
     */
    fun verifyMcpInitializeAndToolsList(
        stdout: InputStream,
        stdin: OutputStream,
        stderr: InputStream? = null,
        onLogLine: (String) -> Unit = {},
        responseTimeoutMs: Long = 60_000L,
        totalTimeoutMs: Long = 120_000L,
        cancelCheck: () -> Boolean = { false }
    ): McpHandshakeResult {
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + totalTimeoutMs
        val incoming = LinkedBlockingQueue<String>()
        val stdoutEof = AtomicBoolean(false)
        val stop = AtomicBoolean(false)

        val stdoutThread = Thread({
            try {
                val reader = BufferedReader(InputStreamReader(stdout, Charsets.UTF_8))
                while (!stop.get()) {
                    val line = reader.readLine() ?: break
                    if (!stop.get()) incoming.offer(line.trimEnd('\r'))
                }
            } catch (_: Exception) {
                // Stream closed/cancelled.
            }
            stdoutEof.set(true)
        }, "codegram-preset-mcp-stdout").apply {
            isDaemon = true
            start()
        }
        val stderrThread = stderr?.let { err ->
            Thread({
                readCleanLines(err) { line ->
                    if (!stop.get()) onLogLine("[mcp] $line")
                }
            }, "codegram-preset-mcp-stderr").apply {
                isDaemon = true
                start()
            }
        }
        val writer = BufferedWriter(OutputStreamWriter(stdin, Charsets.UTF_8))

        fun send(obj: JSONObject): Boolean = runCatching {
            writer.write(obj.toString())
            writer.write("\n")
            writer.flush()
            true
        }.getOrDefault(false)

        fun awaitId(expectedId: Int, budgetMs: Long): Pair<JSONObject?, String?> {
            val end = minOf(deadline, System.currentTimeMillis() + budgetMs)
            while (System.currentTimeMillis() < end) {
                if (cancelCheck()) return null to "Cancelled."
                val waitMs = (end - System.currentTimeMillis()).coerceIn(10L, 120L)
                val line = incoming.poll(waitMs, TimeUnit.MILLISECONDS)
                if (line == null) {
                    if (stdoutEof.get()) {
                        return null to "MCP process exited before responding (id=$expectedId)."
                    }
                    continue
                }
                if (!line.startsWith("{")) continue
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                if (obj.optString("jsonrpc") != "2.0") continue
                if (!obj.has("id") || obj.isNull("id")) continue
                val idVal = obj.opt("id")
                val matches = when (idVal) {
                    is Number -> idVal.toInt() == expectedId
                    is String -> idVal == expectedId.toString()
                    else -> false
                }
                if (!matches) continue
                return obj to null
            }
            return null to "Timed out waiting for MCP response (id=$expectedId)."
        }

        try {
            val initReq = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "initialize")
                .put(
                    "params",
                    JSONObject()
                        .put("protocolVersion", "2025-11-25")
                        .put("capabilities", JSONObject())
                        .put("clientInfo", JSONObject().put("name", "CodeGram").put("version", "2.2.0"))
                )
            if (!send(initReq)) {
                return McpHandshakeResult(false, errorMessage = "Failed to send MCP initialize (stdin closed).")
            }
            val (initResp, initErr) = awaitId(1, responseTimeoutMs)
            if (initResp == null) {
                return McpHandshakeResult(false, errorMessage = initErr ?: "MCP initialize failed.")
            }
            val initRpcErr = initResp.optJSONObject("error")
            if (initRpcErr != null) {
                return McpHandshakeResult(
                    false,
                    errorMessage = initRpcErr.optString("message").ifBlank { "MCP initialize rejected." }
                )
            }
            val initRes = initResp.optJSONObject("result")
                ?: return McpHandshakeResult(false, errorMessage = "Missing MCP initialize result.")
            val protocol = initRes.optString("protocolVersion", "2025-11-25").ifBlank { "2025-11-25" }
            val serverInfo = initRes.optJSONObject("serverInfo")
            val serverName = serverInfo?.optString("name", "").orEmpty()
            val serverVersion = serverInfo?.optString("version", "").orEmpty()

            if (!send(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"))) {
                return McpHandshakeResult(false, errorMessage = "Failed to send MCP initialized notification.")
            }
            val toolsReq = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "tools/list")
                .put("params", JSONObject())
            if (!send(toolsReq)) {
                return McpHandshakeResult(false, errorMessage = "Failed to send MCP tools/list (stdin closed).")
            }
            val (toolsResp, toolsErr) = awaitId(2, responseTimeoutMs)
            if (toolsResp == null) {
                return McpHandshakeResult(false, errorMessage = toolsErr ?: "MCP tools/list failed.")
            }
            val toolsRpcErr = toolsResp.optJSONObject("error")
            if (toolsRpcErr != null) {
                return McpHandshakeResult(
                    false,
                    errorMessage = toolsRpcErr.optString("message").ifBlank { "MCP tools/list rejected." }
                )
            }
            val toolsRes = toolsResp.optJSONObject("result")
                ?: return McpHandshakeResult(false, errorMessage = "Missing MCP tools/list result.")
            val tools = toolsRes.optJSONArray("tools")
                ?: return McpHandshakeResult(false, errorMessage = "MCP tools/list response is missing tools array.")
            if (tools.length() <= 0) {
                return McpHandshakeResult(false, errorMessage = "MCP tools/list returned zero tools.")
            }
            return McpHandshakeResult(
                ok = true,
                protocolVersion = protocol,
                serverName = serverName,
                serverVersion = serverVersion,
                toolCount = tools.length()
            )
        } catch (e: Exception) {
            return McpHandshakeResult(false, errorMessage = e.message ?: "MCP verification failed.")
        } finally {
            stop.set(true)
            runCatching { writer.close() }
            stdoutThread.interrupt()
            stderrThread?.interrupt()
            runCatching { stdoutThread.join(200L) }
            runCatching { stderrThread?.join(200L) }
        }
    }
}

object PresetInstallTransitions {
    fun installing(
        phase: String,
        logLines: List<String> = emptyList(),
        percent: Int? = null
    ): PresetInstallState.Installing =
        PresetInstallState.Installing(phase, percent, PresetInstallLogic.tailLogs(logLines))

    fun failed(
        error: String?,
        logLines: List<String> = emptyList(),
        exitCode: Int? = null,
        fallback: String = "Installation failed."
    ): PresetInstallState.Failed {
        val concise = PresetInstallLogic.conciseErrorMessage(
            explicitError = error,
            logLines = logLines,
            exitCode = exitCode,
            fallback = fallback
        )
        return PresetInstallState.Failed(concise, PresetInstallLogic.tailLogs(logLines))
    }

    fun cancelled(): PresetInstallState = PresetInstallState.Idle
}
