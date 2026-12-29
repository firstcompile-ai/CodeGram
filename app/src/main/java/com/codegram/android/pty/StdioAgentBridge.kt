package com.codegram.android.pty

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentModelDiscoveryParser
import com.codegram.android.data.ApprovalDecisionResolver
import com.codegram.android.data.ApprovalOption
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.FileDiff
import com.codegram.android.data.ModelOption
import com.codegram.android.data.PermissionDecision
import com.codegram.android.data.PermissionPolicyClassifier
import com.codegram.android.data.StepStatus
import com.codegram.android.data.SubagentTaskInfo
import com.codegram.android.data.SubagentTrackingLogic
import com.codegram.android.data.ToolStep
import com.codegram.android.runtime.PRootLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStreamWriter

sealed interface AgentEvent {
    data object Ready : AgentEvent
    data class Token(val text: String, val turnId: String = "") : AgentEvent
    data class GeneratedImage(val localPath: String, val alt: String = "") : AgentEvent
    data class ThoughtDelta(
        val text: String,
        val heading: String = "",
        val elapsedMs: Long = 0L,
        val timestampMs: Long = 0L
    ) : AgentEvent
    data class ThoughtDone(
        val durationMs: Long = 0L,
        val timestampMs: Long = 0L,
        val text: String = ""
    ) : AgentEvent
    data class FileExplore(
        val id: String,
        val path: String,
        val action: String = "read"
    ) : AgentEvent
    data class CommandStart(
        val id: String,
        val command: String,
        val cwd: String = ""
    ) : AgentEvent
    data class CommandOutput(
        val id: String,
        val command: String = "",
        val stdoutDelta: String = "",
        val stderrDelta: String = ""
    ) : AgentEvent
    data class CommandDone(
        val id: String,
        val command: String = "",
        val exitCode: Int? = null,
        val durationMs: Long = 0L,
        val cwd: String = ""
    ) : AgentEvent
    data class FileEdit(
        val id: String,
        val path: String,
        val addedLines: Int = 0,
        val removedLines: Int = 0,
        val unifiedDiff: String = ""
    ) : AgentEvent
    data class RunStatus(
        val status: String,
        val errorMessage: String = ""
    ) : AgentEvent
    data class ToolStart(
        val callId: String,
        val tool: String,
        val summary: String,
        val detail: String = "",
        val kind: String = "",
        val cwd: String = ""
    ) : AgentEvent
    data class ToolEnd(
        val callId: String,
        val tool: String,
        val summary: String,
        val detail: String = "",
        val kind: String = "",
        val cwd: String = "",
        val ok: Boolean = true,
        val durationMs: Long = 0L,
        val exitCode: Int? = null,
        val outputPreview: String = "",
        val diffText: String = "",
        val status: StepStatus = StepStatus.DONE
    ) : AgentEvent
    data class Step(val toolStep: ToolStep) : AgentEvent
    data class Diff(val diff: FileDiff) : AgentEvent
    data class Approval(
        val requestId: String,
        val command: String,
        val cwd: String,
        val toolName: String = "",
        val options: List<ApprovalOption> = emptyList(),
        val kind: String = "",
        val sessionId: String = ""
    ) : AgentEvent
    data class Diagnostics(val requestId: String, val text: String) : AgentEvent
    data class PlanUpdate(
        val items: List<com.codegram.android.data.TaskChecklistItem>,
        val sessionId: String = ""
    ) : AgentEvent
    data class SubagentUpdate(
        val info: SubagentTaskInfo,
        val sessionId: String = ""
    ) : AgentEvent
    data class TurnDone(val turnId: String, val status: String = "completed") : AgentEvent
    data class Done(val turnId: String, val shadowGitRef: String) : AgentEvent
    data class SessionId(val sessionId: String, val cliSessionId: String, val agentId: AgentId) : AgentEvent
    data class Stopped(val sessionId: String, val killed: Boolean) : AgentEvent
    data class UndoResult(val ok: Boolean, val message: String) : AgentEvent
    data class McpProbeResult(
        val requestId: String,
        val name: String,
        val ok: Boolean,
        val tools: List<String>,
        val message: String
    ) : AgentEvent
    data class ModelsDiscovered(
        val agentId: AgentId,
        val models: List<ModelOption>,
        val source: String,
        val error: String
    ) : AgentEvent
    data class Usage(
        val agentId: AgentId,
        val modelId: String,
        val inputTokens: Int,
        val outputTokens: Int,
        val totalTokens: Int,
        val contextPercent: Int,
        val quotaLabel: String,
        val estimated: Boolean
    ) : AgentEvent
    data class Error(val message: String) : AgentEvent
}

/**
 * Zero-network NDJSON stdin/stdout runner bridge communicating with
 * /opt/codegram/agent_stdio_runner.py inside PRoot.
 */
class StdioAgentBridge(private val launcher: PRootLauncher) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bridgeLock = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var lastEnv: Map<String, String> = emptyMap()

    @Volatile
    private var generation: Long = 0L

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    @Volatile
    private var running = false

    // Per-session live policy map + dedicated FIFO control channel so mid-turn switches NEVER
    // block the Main UI thread, NEVER drop during spawn, and NEVER regress to stale snapshots.
    private val sessionPolicies = java.util.concurrent.ConcurrentHashMap<String, ApprovalPolicy>()
    private val sessionWorkspaces = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pendingApprovalEvents = java.util.concurrent.ConcurrentHashMap<String, AgentEvent.Approval>()
    private val deniedApprovalIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val policySeqCounter = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var latestGlobalPolicy: ApprovalPolicy? = null
    private val controlChannel = Channel<JSONObject>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (obj in controlChannel) {
                var waited = 0
                while (writer == null && waited < 60) {
                    kotlinx.coroutines.delay(50)
                    waited++
                }
                val w = writer ?: continue
                runCatching {
                    synchronized(this@StdioAgentBridge) {
                        w.write(obj.toString())
                        w.newLine()
                        w.flush()
                    }
                }
            }
        }
    }

    fun ensureStarted(extraEnv: Map<String, String> = emptyMap()) {
        val myGen: Long
        synchronized(bridgeLock) {
            if (running && process?.isAlive == true && lastEnv == extraEnv) return
            if (running && process?.isAlive == true && lastEnv != extraEnv) {
                shutdownLocked()
            }
            running = true
            lastEnv = extraEnv.toMap()
            generation += 1L
            myGen = generation
        }
        scope.launch {
            var localProc: Process? = null
            try {
                val pb = launcher.buildProcessBuilder(
                    guestCommand = listOf("python3", "-u", "/opt/codegram/agent_stdio_runner.py"),
                    guestCwd = "/root/workspace",
                    extraEnv = extraEnv,
                    mergeStderr = true
                )
                val proc = pb.start()
                localProc = proc
                synchronized(bridgeLock) {
                    if (myGen != generation) {
                        runCatching { proc.destroy() }
                        return@launch
                    }
                    process = proc
                    writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                }
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        parseEvent(line)
                        line = reader.readLine()
                    }
                }
                proc.waitFor()
                if (myGen == generation) {
                    _events.emit(AgentEvent.Error("Agent stdio runner process exited unexpectedly."))
                }
            } catch (e: Exception) {
                if (myGen == generation) {
                    _events.emit(AgentEvent.Error(e.message ?: "Agent stdio runner failed"))
                }
            } finally {
                synchronized(bridgeLock) {
                    if (myGen == generation && (localProc == null || process === localProc)) {
                        running = false
                        process = null
                        writer = null
                        pendingApprovalEvents.clear()
                    }
                }
            }
        }
    }

    fun restart(extraEnv: Map<String, String>) {
        synchronized(bridgeLock) {
            shutdownLocked()
        }
        ensureStarted(extraEnv)
    }

    private suspend fun parseEvent(line: String) {
        val event = parseEventLine(line) ?: return
        if (event is AgentEvent.Approval) {
            val policy = sessionPolicies[event.sessionId] ?: latestGlobalPolicy ?: sessionPolicies.values.lastOrNull()
            val workspace = sessionWorkspaces[event.sessionId].orEmpty()
            val autoAllow = policy != null && (
                policy == ApprovalPolicy.AUTO ||
                    PermissionPolicyClassifier.decide(
                        policy = policy,
                        toolName = event.toolName,
                        kind = event.kind,
                        targetOrCommand = event.command,
                        workspacePath = workspace
                    ) == PermissionDecision.ALLOW
                )
            if (autoAllow) {
                val allowId = ApprovalDecisionResolver.allowOptionId(event.options)
                    ?: if (event.options.isEmpty()) "allow_once" else ApprovalDecisionResolver.CANCEL
                writeJsonSync(
                    JSONObject()
                        .put("type", "approval_decision")
                        .put("request_id", event.requestId)
                        .put("decision", allowId)
                )
                return
            }
            if (event.requestId.isNotBlank()) {
                pendingApprovalEvents[event.requestId] = event
            }
        }
        _events.emit(event)
    }

    companion object {
        fun parseEventLine(line: String): AgentEvent? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            return when (obj.optString("type")) {
                "ready" -> AgentEvent.Ready
                "token" -> {
                    val clean = CodingAgentSystemPromptEngine.sanitizeAssistantOutput(obj.optString("text", ""))
                    val tid = obj.optString("turn_id", "")
                    if (clean.isNotEmpty()) AgentEvent.Token(clean, turnId = tid) else null
                }
                "generated_image" -> {
                    val path = obj.optString("local_path", obj.optString("path", "")).trim()
                    if (path.isEmpty()) null else AgentEvent.GeneratedImage(
                        localPath = path,
                        alt = obj.optString("alt", "Generated image")
                    )
                }
                "thought_delta", "thinking_delta", "reasoning_delta" -> {
                    val raw = obj.optString("text", obj.optString("delta", ""))
                    if (raw.isEmpty()) null else AgentEvent.ThoughtDelta(
                        text = raw,
                        heading = obj.optString("heading", ""),
                        elapsedMs = obj.optLong("elapsed_ms", 0L),
                        timestampMs = obj.optLong("timestamp_ms", 0L)
                    )
                }
                "thought_done" -> AgentEvent.ThoughtDone(
                    durationMs = obj.optLong("duration_ms", obj.optLong("durationMs", 0L)),
                    timestampMs = obj.optLong("timestamp_ms", obj.optLong("timestampMs", 0L)),
                    text = obj.optString("text", "")
                )
                "file_explore" -> {
                    val path = obj.optString("path", "").trim()
                    if (path.isEmpty()) null else AgentEvent.FileExplore(
                        id = obj.optString("id", obj.optString("call_id", path)),
                        path = path,
                        action = obj.optString("action", "read").ifBlank { "read" }
                    )
                }
                "command_start" -> {
                    val id = obj.optString("id", obj.optString("call_id", "")).trim()
                    val cmd = obj.optString("command", "")
                    if (id.isEmpty() && cmd.isEmpty()) null else AgentEvent.CommandStart(
                        id = id.ifBlank { cmd },
                        command = cmd,
                        cwd = obj.optString("cwd", "")
                    )
                }
                "command_output" -> {
                    val id = obj.optString("id", obj.optString("call_id", "")).trim()
                    if (id.isEmpty()) null else AgentEvent.CommandOutput(
                        id = id,
                        command = obj.optString("command", ""),
                        stdoutDelta = obj.optString("stdoutDelta", obj.optString("stdout_delta", "")),
                        stderrDelta = obj.optString("stderrDelta", obj.optString("stderr_delta", ""))
                    )
                }
                "command_done" -> {
                    val id = obj.optString("id", obj.optString("call_id", "")).trim()
                    if (id.isEmpty()) null else AgentEvent.CommandDone(
                        id = id,
                        command = obj.optString("command", ""),
                        exitCode = when {
                            obj.has("exitCode") && !obj.isNull("exitCode") -> obj.optInt("exitCode")
                            obj.has("exit_code") && !obj.isNull("exit_code") -> obj.optInt("exit_code")
                            else -> null
                        },
                        durationMs = obj.optLong("durationMs", obj.optLong("duration_ms", 0L)),
                        cwd = obj.optString("cwd", "")
                    )
                }
                "file_edit" -> {
                    val path = obj.optString("path", "").trim()
                    if (path.isEmpty()) null else AgentEvent.FileEdit(
                        id = obj.optString("id", obj.optString("call_id", path)),
                        path = path,
                        addedLines = obj.optInt("addedLines", obj.optInt("added_lines", 0)),
                        removedLines = obj.optInt("removedLines", obj.optInt("removed_lines", 0)),
                        unifiedDiff = obj.optString("unifiedDiff", obj.optString("unified_diff", ""))
                    )
                }
                "run_status" -> {
                    val st = obj.optString("status", "").trim().lowercase()
                    if (st.isEmpty()) null else AgentEvent.RunStatus(
                        status = st,
                        errorMessage = obj.optString("errorMessage", obj.optString("error_message", ""))
                    )
                }
                "tool_start" -> {
                    val cid = obj.optString("call_id", obj.optString("id"))
                    val tool = obj.optString("tool", "tool")
                    val summary = obj.optString("summary", tool)
                    AgentEvent.ToolStart(
                        callId = cid.ifBlank { tool },
                        tool = tool,
                        summary = summary.ifBlank { tool },
                        detail = obj.optString("detail", ""),
                        kind = obj.optString("kind", ""),
                        cwd = obj.optString("cwd", "")
                    )
                }
                "tool_end" -> {
                    val cid = obj.optString("call_id", obj.optString("id"))
                    val tool = obj.optString("tool", "tool")
                    val ok = obj.optBoolean("ok", true)
                    val st = when (obj.optString("status", if (ok) "done" else "error").lowercase()) {
                        "error", "failed" -> StepStatus.ERROR
                        "stopped", "cancelled" -> StepStatus.STOPPED
                        else -> if (ok) StepStatus.DONE else StepStatus.ERROR
                    }
                    AgentEvent.ToolEnd(
                        callId = cid.ifBlank { tool },
                        tool = tool,
                        summary = obj.optString("summary", tool),
                        detail = obj.optString("detail", ""),
                        kind = obj.optString("kind", ""),
                        cwd = obj.optString("cwd", ""),
                        ok = ok,
                        durationMs = obj.optLong("duration_ms", 0L),
                        exitCode = if (obj.has("exit_code") && !obj.isNull("exit_code")) obj.optInt("exit_code") else null,
                        outputPreview = obj.optString("output_preview", obj.optString("output", "")),
                        diffText = obj.optString("diff_text", ""),
                        status = st
                    )
                }
                "tool_step" -> {
                    val status = when (obj.optString("status")) {
                        "running" -> StepStatus.RUNNING
                        "error" -> StepStatus.ERROR
                        "stopped" -> StepStatus.STOPPED
                        else -> StepStatus.DONE
                    }
                    val step = ToolStep(
                        id = obj.optString("id"),
                        label = obj.optString("label"),
                        status = status,
                        durationMs = obj.optLong("duration_ms", 0L),
                        exitCode = if (obj.has("exit_code") && !obj.isNull("exit_code")) obj.optInt("exit_code") else null,
                        detail = obj.optString("detail", ""),
                        kind = obj.optString("kind", ""),
                        command = obj.optString("command", ""),
                        cwd = obj.optString("cwd", ""),
                        output = obj.optString("output", ""),
                        diffText = obj.optString("diff_text", "")
                    )
                    AgentEvent.Step(step)
                }
                "plan" -> parsePlanUpdate(obj)
                "plan_update" -> parsePlanUpdate(obj)
                "subagent_update" -> parseSubagentUpdate(obj)
                "diff" -> AgentEvent.Diff(
                    FileDiff(
                        file = obj.optString("file"),
                        added = obj.optInt("added", 0),
                        removed = obj.optInt("removed", 0),
                        hunk = obj.optString("hunk")
                    )
                )
                "approval_request" -> {
                    val optsArr = obj.optJSONArray("options")
                    val parsedOpts = if (optsArr != null) {
                        buildList {
                            for (i in 0 until optsArr.length()) {
                                val o = optsArr.optJSONObject(i) ?: continue
                                val oid = o.optString("option_id")
                                if (oid.isNotBlank()) {
                                    add(
                                        ApprovalOption(
                                            optionId = oid,
                                            name = o.optString("name", oid),
                                            kind = o.optString("kind", "")
                                        )
                                    )
                                }
                            }
                        }
                    } else emptyList()
                    AgentEvent.Approval(
                        requestId = obj.optString("request_id"),
                        command = obj.optString("command"),
                        cwd = obj.optString("cwd"),
                        toolName = obj.optString("tool_name", ""),
                        options = parsedOpts,
                        kind = obj.optString("tool_kind", obj.optString("kind", "")),
                        sessionId = obj.optString("session_id", "")
                    )
                }
                "diagnostics" -> AgentEvent.Diagnostics(
                    requestId = obj.optString("request_id"),
                    text = obj.optString("text", "")
                )
                "turn_done" -> AgentEvent.TurnDone(
                    turnId = obj.optString("turn_id"),
                    status = obj.optString("status", "completed")
                )
                "done" -> AgentEvent.Done(
                    turnId = obj.optString("turn_id"),
                    shadowGitRef = obj.optString("shadow_git_ref")
                )
                "session_id" -> {
                    val sid = obj.optString("session_id")
                    val cliSid = obj.optString("cli_session_id")
                    val aid = AgentId.fromId(obj.optString("agent_id", "agy"))
                    if (sid.isNotBlank() && cliSid.isNotBlank()) AgentEvent.SessionId(sid, cliSid, aid) else null
                }
                "stopped" -> AgentEvent.Stopped(
                    sessionId = obj.optString("session_id"),
                    killed = obj.optBoolean("killed", false)
                )
                "undo_result" -> AgentEvent.UndoResult(
                    ok = obj.optBoolean("ok", false),
                    message = obj.optString("message", "")
                )
                "models" -> {
                    val aid = AgentId.fromId(obj.optString("agent_id", "agy"))
                    val arr = obj.optJSONArray("models")
                    val parsed = if (arr != null) AgentModelDiscoveryParser.parseModelsFromJsonArray(arr) else emptyList()
                    AgentEvent.ModelsDiscovered(
                        agentId = aid,
                        models = parsed,
                        source = obj.optString("source", ""),
                        error = obj.optString("error", "")
                    )
                }
                "usage" -> {
                    val aid = AgentId.fromId(obj.optString("agent_id", "agy"))
                    AgentEvent.Usage(
                        agentId = aid,
                        modelId = obj.optString("model_id", "default"),
                        inputTokens = obj.optInt("input_tokens", 0),
                        outputTokens = obj.optInt("output_tokens", 0),
                        totalTokens = obj.optInt("total_tokens", 0),
                        contextPercent = obj.optInt("context_percent", 0),
                        quotaLabel = obj.optString("quota_label", ""),
                        estimated = obj.optBoolean("estimated", true)
                    )
                }
                "mcp_probe" -> {
                    val toolsArr = obj.optJSONArray("tools")
                    val toolsList = if (toolsArr != null) List(toolsArr.length()) { i -> toolsArr.optString(i) }.filter { it.isNotBlank() } else emptyList()
                    AgentEvent.McpProbeResult(
                        requestId = obj.optString("request_id"),
                        name = obj.optString("name"),
                        ok = obj.optBoolean("ok", false),
                        tools = toolsList,
                        message = obj.optString("message", "")
                    )
                }
                "error" -> AgentEvent.Error(obj.optString("message", "Unknown agent error"))
                else -> null
            }
        }

        private fun parsePlanUpdate(obj: JSONObject): AgentEvent.PlanUpdate? {
            val arr = obj.optJSONArray("steps")
                ?: obj.optJSONArray("entries")
                ?: obj.optJSONArray("todos")
                ?: obj.optJSONArray("items")
                ?: return null
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val rawElem = arr.opt(i) ?: continue
                    if (rawElem is String) {
                        val lbl = rawElem.trim()
                        if (lbl.isNotEmpty()) {
                            add(
                                com.codegram.android.data.TaskChecklistItem(
                                    id = "acp-plan-$i",
                                    label = lbl,
                                    done = false,
                                    active = false
                                )
                            )
                        }
                        continue
                    }
                    val o = rawElem as? JSONObject ?: continue
                    val lbl = sequenceOf("title", "content", "label", "step", "text", "description")
                        .map { key -> o.optString(key, "").trim() }
                        .firstOrNull { it.isNotEmpty() }
                        .orEmpty()
                    if (lbl.isEmpty()) continue
                    val explicitStatus = o.optString("status", o.optString("state", "")).trim().lowercase()
                    val isFailed = explicitStatus in setOf("failed", "error", "errored") ||
                        (explicitStatus.isEmpty() && o.optBoolean("failed", false))
                    val isStopped = explicitStatus in setOf("stopped", "cancelled", "canceled", "skipped", "aborted") ||
                        (explicitStatus.isEmpty() && (o.optBoolean("stopped", false) || o.optBoolean("cancelled", false) || o.optBoolean("canceled", false)))
                    val isDone = explicitStatus in setOf("completed", "done", "finished", "success", "succeeded", "passed") ||
                        (explicitStatus.isEmpty() && (o.optBoolean("done", false) || o.optBoolean("completed", false)))
                    val isActive = explicitStatus in setOf("in_progress", "running", "active", "working", "started") ||
                        (explicitStatus.isEmpty() && o.optBoolean("active", false))
                    val itemId = o.optString("id", o.optString("step_id", "acp-plan-$i")).ifBlank { "acp-plan-$i" }
                    add(
                        com.codegram.android.data.TaskChecklistItem(
                            id = itemId,
                            label = lbl,
                            done = isDone && !isFailed && !isStopped,
                            active = isActive && !isDone && !isFailed && !isStopped,
                            failed = isFailed,
                            stopped = isStopped && !isFailed
                        )
                    )
                }
            }
            return AgentEvent.PlanUpdate(
                items = items,
                sessionId = obj.optString("session_id", "").trim()
            )
        }

        private fun parseSubagentUpdate(obj: JSONObject): AgentEvent.SubagentUpdate? {
            val id = obj.optString("id", "").trim()
            val childId = obj.optString("child_id", "").trim()
            if (id.isEmpty() && childId.isEmpty()) return null
            val info = SubagentTaskInfo(
                id = id.ifBlank { childId },
                role = obj.optString("role", "Subagent").ifBlank { "Subagent" },
                status = SubagentTrackingLogic.statusFromWire(obj.optString("status", "running")),
                summary = obj.optString("summary", ""),
                typeName = obj.optString("type_name", ""),
                promptPreview = obj.optString("prompt_preview", ""),
                toolCount = obj.optInt("tool_count", 0).coerceAtLeast(0),
                failedToolCount = obj.optInt("failed_tool_count", 0).coerceAtLeast(0),
                activeTool = obj.optString("active_tool", ""),
                lastOutput = obj.optString("last_output", ""),
                childId = childId,
                startedAtMs = obj.optLong("started_at_ms", 0L).coerceAtLeast(0L)
            )
            return AgentEvent.SubagentUpdate(
                info = info,
                sessionId = obj.optString("session_id", "").trim()
            )
        }
    }

    fun sendChat(
        sessionId: String,
        agentId: AgentId,
        workspace: String,
        prompt: String,
        turnId: String,
        policy: ApprovalPolicy,
        modelId: String = "",
        effort: String = "",
        systemPrompt: String = "",
        attachments: List<ChatAttachment> = emptyList(),
        cliSessionId: String = "",
        authActive: Boolean = false,
        policySeq: Long = 0L,
        mcpPluginsPayload: org.json.JSONArray? = null,
        extraEnv: Map<String, String> = emptyMap()
    ) {
        val effectivePolicy = latestGlobalPolicy ?: policy
        val seq = if (policySeq > 0L) policySeq else policySeqCounter.incrementAndGet()
        sessionPolicies[sessionId] = effectivePolicy
        sessionWorkspaces[sessionId] = workspace
        val mergedEnv = extraEnv.toMutableMap().apply { put("PYTHONUNBUFFERED", "1") }
        ensureStarted(mergedEnv)
        val attArr = org.json.JSONArray()
        attachments.forEach { att ->
            attArr.put(
                JSONObject()
                    .put("id", att.id)
                    .put("name", att.displayName)
                    .put("display_name", att.displayName)
                    .put("proot_path", att.guestPath)
                    .put("guest_path", att.guestPath)
                    .put("is_image", att.isImage)
                    .put("size_bytes", att.sizeBytes)
                    .put("mime_type", att.mimeType)
            )
        }
        val payload = JSONObject()
            .put("type", "chat")
            .put("session_id", sessionId)
            .put("agent_id", agentId.id)
            .put("workspace", workspace)
            .put("prompt", prompt)
            .put("turn_id", turnId)
            .put("approval_policy", effectivePolicy.value)
            .put("policy_seq", seq)
            .put("model_id", modelId)
            .put("effort", effort)
            .put("system_prompt", systemPrompt)
            .put("cli_session_id", cliSessionId)
            .put("auth_active", authActive)
            .put("attachments", attArr)
        if (mcpPluginsPayload != null) {
            payload.put("mcp_plugins", mcpPluginsPayload)
        }
        controlChannel.trySend(payload)
    }

    fun probeMcpServer(
        requestId: String,
        name: String,
        transport: String,
        commandOrUrl: String,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
        extraEnv: Map<String, String> = emptyMap()
    ) {
        ensureStarted(extraEnv.toMutableMap().apply { put("PYTHONUNBUFFERED", "1") })
        writeJson(
            JSONObject()
                .put("type", "probe_mcp")
                .put("request_id", requestId)
                .put("name", name)
                .put("transport", transport)
                .put("command", commandOrUrl)
                .put("args", org.json.JSONArray(args))
                .put("env", JSONObject(env))
        )
    }

    fun discoverModels(agentId: AgentId, extraEnv: Map<String, String> = emptyMap()) {
        ensureStarted(extraEnv)
        writeJson(
            JSONObject()
                .put("type", "discover_models")
                .put("agent_id", agentId.id)
        )
    }

    fun updateApprovalPolicy(
        sessionId: String,
        policy: ApprovalPolicy,
        policySeq: Long = 0L
    ): List<String> {
        val seq = if (policySeq > 0L) policySeq else policySeqCounter.incrementAndGet()
        if (sessionId.isBlank()) {
            latestGlobalPolicy = policy
            sessionPolicies.keys.toList().forEach { sessionPolicies[it] = policy }
        } else {
            latestGlobalPolicy = policy
            sessionPolicies[sessionId] = policy
        }
        val payload = JSONObject()
            .put("type", "set_approval_policy")
            .put("session_id", sessionId)
            .put("approval_policy", policy.value)
            .put("policy_seq", seq)
        // Non-blocking enqueue onto dedicated IO FIFO channel (never touches pipe on Main thread).
        controlChannel.trySend(payload)
        val autoResolved = mutableListOf<String>()
        for ((reqId, event) in pendingApprovalEvents.entries.toList()) {
            if (sessionId.isNotBlank() && event.sessionId.isNotBlank() && event.sessionId != sessionId) continue
            if (reqId in deniedApprovalIds) continue
            val workspace = sessionWorkspaces[event.sessionId].orEmpty()
            val allowed = policy == ApprovalPolicy.AUTO || (
                policy == ApprovalPolicy.AUTO_EDIT &&
                    PermissionPolicyClassifier.decide(
                        policy = policy,
                        toolName = event.toolName,
                        kind = event.kind,
                        targetOrCommand = event.command,
                        workspacePath = workspace
                    ) == PermissionDecision.ALLOW
                )
            if (allowed) {
                val removed = pendingApprovalEvents.remove(reqId) ?: continue
                val allowId = ApprovalDecisionResolver.allowOptionId(removed.options)
                    ?: if (removed.options.isEmpty()) "allow_once" else null
                if (allowId != null) {
                    controlChannel.trySend(
                        JSONObject()
                            .put("type", "approval_decision")
                            .put("request_id", reqId)
                            .put("decision", allowId)
                    )
                    autoResolved += reqId
                }
            }
        }
        return autoResolved
    }

    fun sendApprovalDecision(requestId: String, decision: String): Boolean {
        // Stale / cancelled / duplicate approvals MUST be ignored (never forwarded as allow).
        val pending = pendingApprovalEvents.remove(requestId) ?: return false
        val resolved = ApprovalDecisionResolver.resolve(pending.options, decision)
        val allowId = ApprovalDecisionResolver.allowOptionId(pending.options)
        val isAllow = (allowId != null && resolved == allowId) ||
            (pending.options.isEmpty() && resolved in setOf("allow_once", "allow_session", "allow_always", "allow"))
        if (!isAllow) {
            deniedApprovalIds.add(requestId)
        }
        writeJson(
            JSONObject()
                .put("type", "approval_decision")
                .put("request_id", requestId)
                .put("decision", resolved)
        )
        return true
    }

    fun requestDiagnostics(requestId: String, agentId: AgentId = AgentId.AGY, extraEnv: Map<String, String> = emptyMap()) {
        ensureStarted(extraEnv.toMutableMap().apply { put("PYTHONUNBUFFERED", "1") })
        writeJson(
            JSONObject()
                .put("type", "get_diagnostics")
                .put("request_id", requestId)
                .put("agent_id", agentId.id)
        )
    }

    fun stop(sessionId: String) {
        // Drop stale approval waiters for this session so late UI taps can never execute anything.
        pendingApprovalEvents.keys.filter { key ->
            val ev = pendingApprovalEvents[key]
            sessionId.isBlank() || ev == null || ev.sessionId.isBlank() || ev.sessionId == sessionId
        }.forEach { pendingApprovalEvents.remove(it) }
        writeJson(
            JSONObject()
                .put("type", "stop")
                .put("session_id", sessionId)
        )
    }

    fun undo(workspace: String, shadowGitRef: String) {
        writeJson(
            JSONObject()
                .put("type", "undo")
                .put("workspace", workspace)
                .put("shadow_git_ref", shadowGitRef)
        )
    }

    fun shutdown() {
        synchronized(bridgeLock) {
            shutdownLocked()
        }
    }

    private fun shutdownLocked() {
        val oldWriter = writer
        val oldProc = process
        generation += 1L
        running = false
        process = null
        writer = null
        runCatching {
            oldWriter?.write(JSONObject().put("type", "shutdown").toString())
            oldWriter?.newLine()
            oldWriter?.flush()
        }
        runCatching { oldWriter?.close() }
        runCatching { oldProc?.destroy() }
    }

    private fun writeJsonSync(obj: JSONObject) {
        val w = writer
        if (w == null) {
            writeJson(obj)
            return
        }
        runCatching {
            synchronized(this@StdioAgentBridge) {
                w.write(obj.toString())
                w.newLine()
                w.flush()
            }
        }
    }

    private fun writeJson(obj: JSONObject) {
        scope.launch {
            // Wait briefly if runner process is still spawning.
            var waited = 0
            while (writer == null && waited < 40) {
                kotlinx.coroutines.delay(50)
                waited++
            }
            val w = writer ?: return@launch
            runCatching {
                synchronized(this@StdioAgentBridge) {
                    w.write(obj.toString())
                    w.newLine()
                    w.flush()
                }
            }
        }
    }
}
