package com.codegram.android.pty

import com.codegram.android.data.PluginSecretStore
import com.codegram.android.data.PluginToolSchema
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class McpHealthCheckResult(
    val connected: Boolean,
    val protocolVersion: String,
    val serverName: String,
    val serverVersion: String,
    val tools: List<PluginToolSchema>,
    val toolCount: Int,
    val errorMessage: String = "",
    val sanitizedStderr: String = "",
    val blockedListeningPort: Boolean = false,
    val paginationTruncated: Boolean = false
)

/**
 * Genuine newline-delimited UTF-8 JSON-RPC MCP client for stdio servers.
 *  - Supports Modern MCP 2026-07-28 (server/discover + _meta)
 *  - Falls back cleanly to Legacy MCP 2025-11-25 (initialize + notifications/initialized)
 *  - Rejects Content-Length framing (not MCP stdio framing)
 *  - Follows tools/list pagination to compute genuine total tool count
 *  - Independent bounded stderr drain (64 KB) + secret redaction + strict timeouts
 */
object McpStdioClient {
    const val PROTOCOL_MODERN = "2026-07-28"
    const val PROTOCOL_LEGACY = "2025-11-25"
    const val STARTUP_TIMEOUT_MS = 15_000L
    const val RESPONSE_TIMEOUT_MS = 15_000L
    const val TOTAL_TIMEOUT_MS = 35_000L
    const val MAX_FRAME_BYTES = 1024 * 1024 // 1 MB
    const val MAX_STDERR_BYTES = 64 * 1024 // 64 KB
    const val MAX_PAGES = 50
    const val PORT_BLOCK_EXIT_CODE = 97
    const val PORT_BLOCK_MARKER = "[CODEGRAM_SUPERVISOR_PORT_BLOCK]"

    fun buildDiscoverRequest(id: Int): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("method", "server/discover")
        .put(
            "params",
            JSONObject().put(
                "_meta",
                JSONObject()
                    .put("io.modelcontextprotocol/protocolVersion", PROTOCOL_MODERN)
                    .put(
                        "io.modelcontextprotocol/clientInfo",
                        JSONObject().put("name", "CodeGram").put("version", "2.2.0")
                    )
                    .put("io.modelcontextprotocol/clientCapabilities", JSONObject())
            )
        )

    fun buildInitializeRequest(id: Int): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("method", "initialize")
        .put(
            "params",
            JSONObject()
                .put("protocolVersion", PROTOCOL_LEGACY)
                .put("capabilities", JSONObject())
                .put("clientInfo", JSONObject().put("name", "CodeGram").put("version", "2.2.0"))
        )

    fun buildInitializedNotification(): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("method", "notifications/initialized")

    fun buildToolsListRequest(id: Int, protocolVersion: String, cursor: String? = null): JSONObject {
        val params = JSONObject()
        if (!cursor.isNullOrBlank()) params.put("cursor", cursor)
        if (protocolVersion == PROTOCOL_MODERN) {
            params.put(
                "_meta",
                JSONObject().put("io.modelcontextprotocol/protocolVersion", PROTOCOL_MODERN)
            )
        }
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", "tools/list")
            .put("params", params)
    }

    /** Strictly parses one newline-delimited UTF-8 JSON-RPC frame. Rejects Content-Length headers. */
    fun parseJsonRpcFrame(rawLine: String): Result<JSONObject> = runCatching {
        require(rawLine.toByteArray(Charsets.UTF_8).size <= MAX_FRAME_BYTES) {
            "MCP frame exceeds $MAX_FRAME_BYTES byte limit."
        }
        val trimmed = rawLine.trim()
        require(trimmed.isNotEmpty()) { "Empty MCP frame." }
        require(!trimmed.startsWith("Content-Length:", ignoreCase = true)) {
            "Invalid Content-Length framing; MCP stdio uses newline-delimited JSON-RPC only."
        }
        require(trimmed.startsWith("{")) { "Malformed MCP JSON-RPC frame (expected JSON object)." }
        val obj = JSONObject(trimmed)
        require(obj.optString("jsonrpc") == "2.0") {
            "Invalid JSON-RPC version (expected '2.0')."
        }
        obj
    }

    fun responseMatchesId(obj: JSONObject, expectedId: Int): Boolean {
        if (!obj.has("id") || obj.isNull("id")) return false
        val raw = obj.opt("id")
        return when (raw) {
            is Number -> raw.toInt() == expectedId && raw.toDouble() == expectedId.toDouble()
            is String -> raw == expectedId.toString()
            else -> false
        }
    }

    /**
     * Runs the full real MCP health check against an already-spawned stdio stream pair.
     * Supports both Modern (2026-07-28) and Legacy (2025-11-25) servers plus tools/list pagination.
     */
    fun performHealthCheck(
        stdout: InputStream,
        stdin: OutputStream,
        stderr: InputStream? = null,
        processExitCodeProvider: () -> Int? = { null },
        secretValuesToRedact: Collection<String> = emptyList(),
        startupTimeoutMs: Long = STARTUP_TIMEOUT_MS,
        responseTimeoutMs: Long = RESPONSE_TIMEOUT_MS,
        totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
        onProgress: (String) -> Unit = {}
    ): McpHealthCheckResult {
        val startedAt = System.currentTimeMillis()
        val deadlineMs = startedAt + totalTimeoutMs
        val incomingLines = LinkedBlockingQueue<String>()
        val stdoutEof = AtomicBoolean(false)
        val stdoutOversized = AtomicBoolean(false)
        val stderrBuffer = ByteArrayOutputStream()
        val stderrTruncated = AtomicBoolean(false)
        val stopReaders = AtomicBoolean(false)

        val stdoutThread = Thread({
            readBoundedLines(stdout, incomingLines, stdoutEof, stdoutOversized, stopReaders)
        }, "codegram-mcp-stdout").apply {
            isDaemon = true
            start()
        }

        val stderrThread = stderr?.let { errStream ->
            Thread({
                val buf = ByteArray(4096)
                try {
                    while (!stopReaders.get()) {
                        val n = errStream.read(buf)
                        if (n <= 0) break
                        synchronized(stderrBuffer) {
                            val remaining = MAX_STDERR_BYTES - stderrBuffer.size()
                            if (remaining > 0) {
                                stderrBuffer.write(buf, 0, minOf(n, remaining))
                                if (n > remaining) stderrTruncated.set(true)
                            } else {
                                stderrTruncated.set(true)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }, "codegram-mcp-stderr").apply {
                isDaemon = true
                start()
            }
        }

        val writer = BufferedWriter(OutputStreamWriter(stdin, Charsets.UTF_8))

        fun redactedStderr(): String {
            val raw = synchronized(stderrBuffer) { stderrBuffer.toString(Charsets.UTF_8.name()) }
            val truncated = if (stderrTruncated.get()) "$raw\n...[stderr truncated at 64 KB]" else raw
            return PluginSecretStore.redactSecrets(truncated.trim(), secretValuesToRedact)
        }

        fun sendFrame(obj: JSONObject): Boolean = runCatching {
            writer.write(obj.toString())
            writer.write("\n")
            writer.flush()
            true
        }.getOrDefault(false)

        fun fail(msg: String, portBlocked: Boolean = false): McpHealthCheckResult {
            val errTxt = redactedStderr()
            val blocked = portBlocked || errTxt.contains(PORT_BLOCK_MARKER) || processExitCodeProvider() == PORT_BLOCK_EXIT_CODE
            return McpHealthCheckResult(
                connected = false,
                protocolVersion = "",
                serverName = "",
                serverVersion = "",
                tools = emptyList(),
                toolCount = 0,
                errorMessage = PluginSecretStore.redactSecrets(msg, secretValuesToRedact),
                sanitizedStderr = errTxt,
                blockedListeningPort = blocked
            )
        }

        fun awaitResponse(expectedId: Int, budgetMs: Long): Pair<JSONObject?, String?> {
            val end = minOf(deadlineMs, System.currentTimeMillis() + budgetMs)
            while (System.currentTimeMillis() < end) {
                if (stdoutOversized.get()) {
                    return null to "MCP server sent an oversized frame (>1 MB)."
                }
                val errTxt = redactedStderr()
                if (errTxt.contains(PORT_BLOCK_MARKER)) {
                    return null to "Blocked: plugin opened a listening TCP port."
                }
                val waitMs = (end - System.currentTimeMillis()).coerceIn(10L, 120L)
                val line = incomingLines.poll(waitMs, TimeUnit.MILLISECONDS)
                if (line == null) {
                    if (stdoutEof.get()) {
                        val exitCode = processExitCodeProvider()
                        return null to if (exitCode == PORT_BLOCK_EXIT_CODE) {
                            "Blocked: plugin opened a listening TCP port."
                        } else {
                            "MCP process exited before responding${exitCode?.let { " (exit $it)" }.orEmpty()}."
                        }
                    }
                    continue
                }
                val parsed = parseJsonRpcFrame(line)
                if (parsed.isFailure) {
                    return null to (parsed.exceptionOrNull()?.message ?: "Malformed JSON-RPC response.")
                }
                val obj = parsed.getOrThrow()
                // Ignore server notifications (no id) and unmatched stale responses safely.
                if (!obj.has("id") || obj.isNull("id")) continue
                if (!responseMatchesId(obj, expectedId)) continue
                return obj to null
            }
            return null to "Timed out waiting for MCP response (id=$expectedId)."
        }

        try {
            var nextId = 1
            // 1) Try Modern MCP (2026-07-28) server/discover first.
            val discoverId = nextId++
            onProgress("Discovering MCP protocol (id=$discoverId)...")
            if (!sendFrame(buildDiscoverRequest(discoverId))) {
                return fail("Failed to send server/discover (stdin closed).")
            }
            val (discoverResp, discoverErr) = awaitResponse(discoverId, startupTimeoutMs)

            val negotiatedProtocol: String
            var serverName = ""
            var serverVersion = ""
            val hasDiscoverResult = discoverResp != null && discoverResp.has("result") && !discoverResp.has("error")

            if (hasDiscoverResult) {
                val res = discoverResp!!.optJSONObject("result") ?: JSONObject()
                val supportedArr = res.optJSONArray("supportedVersions") ?: JSONArray()
                val supported = (0 until supportedArr.length()).mapNotNull { supportedArr.optString(it, "").takeIf { s -> s.isNotEmpty() } }
                negotiatedProtocol = when {
                    PROTOCOL_MODERN in supported || supported.isEmpty() -> PROTOCOL_MODERN
                    PROTOCOL_LEGACY in supported -> PROTOCOL_LEGACY
                    else -> return fail("Unsupported MCP protocol versions advertised: ${supported.joinToString()}")
                }
                val serverInfo = res.optJSONObject("_meta")?.optJSONObject("io.modelcontextprotocol/serverInfo")
                serverName = serverInfo?.optString("name", "").orEmpty()
                serverVersion = serverInfo?.optString("version", "").orEmpty()
            } else {
                // If process died or opened a port, do not mask with fallback.
                if (stdoutEof.get() || redactedStderr().contains(PORT_BLOCK_MARKER) || processExitCodeProvider() == PORT_BLOCK_EXIT_CODE) {
                    return fail(discoverErr ?: "MCP server exited during discovery.")
                }
                // Fall back to Legacy MCP (2025-11-25) initialize handshake.
                val initId = nextId++
                onProgress("Initializing stdio MCP server (id=$initId)...")
                if (!sendFrame(buildInitializeRequest(initId))) {
                    return fail("Failed to send initialize fallback (stdin closed).")
                }
                val (initResp, initErr) = awaitResponse(initId, responseTimeoutMs)
                if (initResp == null || initResp.has("error")) {
                    val rpcErr = initResp?.optJSONObject("error")?.optString("message").orEmpty()
                    return fail(rpcErr.ifBlank { initErr ?: discoverErr ?: "MCP initialize failed." })
                }
                val res = initResp.optJSONObject("result") ?: return fail("Missing initialize result object.")
                val pv = res.optString("protocolVersion", PROTOCOL_LEGACY).ifBlank { PROTOCOL_LEGACY }
                val serverInfo = res.optJSONObject("serverInfo")
                serverName = serverInfo?.optString("name", "").orEmpty()
                serverVersion = serverInfo?.optString("version", "").orEmpty()
                negotiatedProtocol = pv
                sendFrame(buildInitializedNotification())
            }

            // 2) Paginate tools/list to obtain genuine tool schemas and total count.
            val tools = mutableListOf<PluginToolSchema>()
            val seenCursors = mutableSetOf<String>()
            var cursor: String? = null
            var pages = 0
            var paginationTruncated = false

            while (true) {
                pages++
                if (pages > MAX_PAGES) {
                    paginationTruncated = true
                    break
                }
                val reqId = nextId++
                onProgress("Listing MCP tools (page $pages, id=$reqId)...")
                if (!sendFrame(buildToolsListRequest(reqId, negotiatedProtocol, cursor))) {
                    return fail("Failed to send tools/list request.")
                }
                val (toolsResp, toolsErr) = awaitResponse(reqId, responseTimeoutMs)
                if (toolsResp == null || toolsResp.has("error")) {
                    val rpcErr = toolsResp?.optJSONObject("error")?.optString("message").orEmpty()
                    return fail(rpcErr.ifBlank { toolsErr ?: "tools/list failed." })
                }
                val res = toolsResp.optJSONObject("result") ?: return fail("Missing tools/list result object.")
                val arr = res.optJSONArray("tools")
                    ?: return fail("tools/list response is missing 'tools' array.")
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val name = t.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val schemaObj = t.opt("inputSchema")
                    val schemaStr = when (schemaObj) {
                        is JSONObject -> schemaObj.toString(2)
                        is String -> schemaObj.ifBlank { "{}" }
                        else -> "{}"
                    }
                    tools += PluginToolSchema(
                        name = name,
                        description = PluginSecretStore.redactSecrets(t.optString("description", "").trim(), secretValuesToRedact),
                        inputSchemaJson = PluginSecretStore.redactSecrets(schemaStr, secretValuesToRedact)
                    )
                }
                val nextCursor = res.optString("nextCursor", "").takeIf { it.isNotBlank() }
                if (nextCursor == null) break
                if (!seenCursors.add(nextCursor)) {
                    paginationTruncated = true
                    break
                }
                cursor = nextCursor
            }

            // Final runtime port check before declaring success.
            val stderrNow = redactedStderr()
            if (stderrNow.contains(PORT_BLOCK_MARKER) || processExitCodeProvider() == PORT_BLOCK_EXIT_CODE) {
                return fail("Blocked: plugin opened a listening TCP port.", portBlocked = true)
            }

            return McpHealthCheckResult(
                connected = true,
                protocolVersion = negotiatedProtocol,
                serverName = serverName,
                serverVersion = serverVersion,
                tools = tools,
                toolCount = tools.size,
                sanitizedStderr = stderrNow,
                paginationTruncated = paginationTruncated
            )
        } finally {
            stopReaders.set(true)
            stdoutThread.interrupt()
            stderrThread?.interrupt()
            runCatching { stdoutThread.join(150L) }
            runCatching { stderrThread?.join(150L) }
        }
    }

    private fun readBoundedLines(
        stream: InputStream,
        queue: LinkedBlockingQueue<String>,
        eofFlag: AtomicBoolean,
        oversizedFlag: AtomicBoolean,
        stopFlag: AtomicBoolean
    ) {
        val buffered = BufferedInputStream(stream, 8192)
        val lineBuf = ByteArrayOutputStream(1024)
        try {
            while (!stopFlag.get()) {
                val b = buffered.read()
                if (b == -1) {
                    if (lineBuf.size() > 0) {
                        queue.offer(lineBuf.toString(Charsets.UTF_8.name()))
                    }
                    break
                }
                if (b == '\n'.code) {
                    queue.offer(lineBuf.toString(Charsets.UTF_8.name()))
                    lineBuf.reset()
                } else {
                    if (lineBuf.size() >= MAX_FRAME_BYTES) {
                        oversizedFlag.set(true)
                        break
                    }
                    if (b != '\r'.code) {
                        lineBuf.write(b)
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            eofFlag.set(true)
        }
    }
}
