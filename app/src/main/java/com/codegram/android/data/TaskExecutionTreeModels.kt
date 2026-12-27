package com.codegram.android.data

import com.codegram.android.pty.AnsiParser
import org.json.JSONArray
import org.json.JSONObject

enum class TaskRunStatus(val wireValue: String) {
    RUNNING("running"),
    COMPLETED("completed"),
    STOPPED("stopped"),
    FAILED("failed");

    val isTerminal: Boolean get() = this != RUNNING

    companion object {
        fun fromWire(value: String): TaskRunStatus =
            entries.firstOrNull { it.wireValue.equals(value.trim(), ignoreCase = true) } ?: RUNNING
    }
}

enum class PlanStepStatus(val wireValue: String) {
    COMPLETED("completed"),
    IN_PROGRESS("in_progress"),
    PENDING("pending"),
    FAILED("failed"),
    STOPPED("stopped");

    companion object {
        fun fromWire(value: String): PlanStepStatus = when (value.trim().lowercase()) {
            "completed", "done", "finished", "success", "succeeded", "passed" -> COMPLETED
            "in_progress", "running", "active", "working", "started" -> IN_PROGRESS
            "failed", "error", "errored" -> FAILED
            "stopped", "cancelled", "canceled", "skipped", "aborted" -> STOPPED
            else -> PENDING
        }
    }
}

/**
 * Pure Kotlin helper that extracts a clean 1-line thought preview starting from the
 * latest sentence boundary (`.`, `?`, `!`, or `\n`) or a safe word boundary.
 * Never slices mid-word or leaves dangling fragments like `turely...` or `(me. Planning...`.
 */
object ThoughtPreviewFormatter {
    private val SENTENCE_SPLIT_RE = Regex("(?<=[.!?])\\s+")
    private val LEADING_NOISE_RE = Regex("^[\\s.,;:!?\\-\\u2013\\u2014)\"'>\\]}]+")
    private val HEADING_PREFIX_RE = Regex("^#{1,6}\\s*")
    private val BULLET_PREFIX_RE = Regex("^\\s*(?:[-*+]|\\d+[.)])\\s+")
    private val MD_INLINE_RE = Regex("[*`~]+|__+")

    fun latestCleanPreview(rawText: String, heading: String = "", maxChars: Int = 140): String {
        val cleanLines = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .lines()
            .map { line ->
                line.replace(HEADING_PREFIX_RE, "")
                    .replace(BULLET_PREFIX_RE, "")
                    .replace(MD_INLINE_RE, "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            .filter { it.isNotEmpty() }

        val latestLine = cleanLines.lastOrNull().orEmpty()
        if (latestLine.isEmpty()) return heading.trim()

        val sentences = latestLine
            .split(SENTENCE_SPLIT_RE)
            .map { sanitizeFragment(it) }
            .filter { it.isNotEmpty() }

        val candidate = when {
            sentences.isEmpty() -> sanitizeFragment(latestLine)
            sentences.size == 1 -> sentences.last()
            else -> {
                val tail = sentences.last()
                if (tail.length >= 10 || sentences.size < 2) {
                    tail
                } else {
                    val prev = sentences[sentences.size - 2]
                    val combined = "$prev $tail".trim()
                    if (combined.length <= maxChars) combined else prev
                }
            }
        }

        val bounded = truncateAtSafeWordBoundaryFromTail(candidate, maxChars)
        return sanitizeFragment(bounded).ifBlank { heading.trim() }
    }

    fun truncatePrefixAtWordBoundary(text: String, maxChars: Int = 96): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= maxChars) return clean
        val budget = (maxChars - 3).coerceAtLeast(1)
        val cut = clean.lastIndexOf(' ', startIndex = budget)
        return if (cut > 0) {
            clean.substring(0, cut).trimEnd() + "..."
        } else {
            clean.take(budget) + "..."
        }
    }

    private fun truncateAtSafeWordBoundaryFromTail(text: String, maxChars: Int): String {
        val clean = text.trim()
        if (clean.length <= maxChars) return clean
        val startMin = clean.length - maxChars
        // Walk forward from startMin to the first whitespace boundary so the leading word is intact.
        val spaceIdx = clean.indexOf(' ', startIndex = startMin)
        if (spaceIdx in startMin until clean.lastIndex) {
            val tail = clean.substring(spaceIdx + 1).trimStart()
            if (tail.isNotEmpty()) return tail
        }
        // Fallback: no space inside the tail window — cut on the last word boundary within maxChars from start.
        val headSpace = clean.lastIndexOf(' ', startIndex = maxChars)
        if (headSpace > 0) {
            return clean.substring(0, headSpace).trimEnd()
        }
        return clean.take(maxChars)
    }

    private fun sanitizeFragment(raw: String): String {
        var s = raw.trim().replace(LEADING_NOISE_RE, "")
        // Drop an unbalanced leading opening paren/bracket left over from a mid-clause split (e.g. "(me").
        while (s.isNotEmpty() && (s.first() == '(' || s.first() == '[')) {
            val open = s.first()
            val close = if (open == '(') ')' else ']'
            if (!s.contains(close)) {
                s = s.substring(1).replace(LEADING_NOISE_RE, "")
            } else {
                break
            }
        }
        return s.trim()
    }
}

data class ThoughtRecord(
    val text: String = "",
    val heading: String = "",
    val durationMs: Long = 0L
) {
    val firstLinePreview: String
        get() = text.lines()
            .map { it.replace(Regex("^#+\\s*"), "").replace("**", "").trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
            .ifBlank { heading }

    /**
     * Latest real streamed thought line starting cleanly at a sentence or word boundary.
     * Used by the live Task HUD header + active Thought row so they never freeze on the first line
     * and never slice mid-word.
     */
    val latestLinePreview: String
        get() = ThoughtPreviewFormatter.latestCleanPreview(text, heading, maxChars = 140)
}

data class ExploredFileRecord(
    val id: String,
    val path: String,
    val action: String = "read"
) {
    val displayName: String get() = path.substringAfterLast('/').ifBlank { path }
}

data class CommandRunRecord(
    val id: String,
    val command: String,
    val cwd: String = "",
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int? = null,
    val durationMs: Long = 0L,
    val isRunning: Boolean = true,
    val isTruncated: Boolean = false
) {
    val shortLabel: String
        get() {
            val clean = command.trim().replace(Regex("\\s+"), " ")
            return if (clean.length <= 28) clean else clean.take(25) + "..."
        }

    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout)
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(stderr)
            }
        }
}

data class FileEditRecord(
    val id: String,
    val path: String,
    val addedLines: Int = 0,
    val removedLines: Int = 0,
    val unifiedDiff: String = ""
) {
    val displayName: String get() = path.substringAfterLast('/').ifBlank { path }
}

data class PlanStepRecord(
    val id: String,
    val title: String,
    val status: PlanStepStatus = PlanStepStatus.PENDING
)

sealed interface ExecutionTimelineEntry {
    val stableId: String
    data class Explore(val record: ExploredFileRecord) : ExecutionTimelineEntry {
        override val stableId: String get() = record.id
    }
    data class Command(val record: CommandRunRecord) : ExecutionTimelineEntry {
        override val stableId: String get() = record.id
    }
    data class Edit(val record: FileEditRecord) : ExecutionTimelineEntry {
        override val stableId: String get() = record.id
    }
}

sealed interface ExecutionEventGroup {
    val key: String

    data class ExploredFiles(
        override val key: String,
        val files: List<ExploredFileRecord>
    ) : ExecutionEventGroup {
        val summaryLabel: String get() = TaskExecutionFormatters.formatExploredSummary(files)
    }

    data class RanCommands(
        override val key: String,
        val commands: List<CommandRunRecord>
    ) : ExecutionEventGroup {
        val summaryLabel: String get() = TaskExecutionFormatters.formatRanSummary(commands)
    }

    data class EditedFiles(
        override val key: String,
        val edits: List<FileEditRecord>
    ) : ExecutionEventGroup {
        val summaryLabel: String get() = TaskExecutionFormatters.formatEditedSummary(edits)
    }
}

/**
 * Single immutable source of truth for a Task-tab turn's real-time and persisted execution HUD.
 * Bound strictly by (chatId, messageId). NEVER populated or rendered in Chat mode.
 */
data class TaskExecutionTreeState(
    val chatId: String,
    val messageId: String,
    val status: TaskRunStatus = TaskRunStatus.RUNNING,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null,
    val errorMessage: String = "",
    val thought: ThoughtRecord = ThoughtRecord(),
    val entries: List<ExecutionTimelineEntry> = emptyList(),
    val planSteps: List<PlanStepRecord> = emptyList(),
    val liveStatusText: String = "",
    val interimUpdates: List<String> = emptyList()
) {
    val hasAnyRealData: Boolean
        get() = thought.text.isNotBlank() ||
            thought.heading.isNotBlank() ||
            entries.isNotEmpty() ||
            planSteps.isNotEmpty() ||
            liveStatusText.isNotBlank() ||
            interimUpdates.isNotEmpty() ||
            errorMessage.isNotBlank()

    val completedSteps: Int get() = planSteps.count { it.status == PlanStepStatus.COMPLETED }
    val totalSteps: Int get() = planSteps.size

    fun elapsedMs(nowMs: Long = System.currentTimeMillis()): Long {
        val end = finishedAtMs ?: if (status.isTerminal) startedAtMs else nowMs
        return (end - startedAtMs).coerceAtLeast(0L)
    }

    /** Active real tool step preview (running command or in-progress plan step). */
    val activeToolStepPreview: String
        get() {
            val activeCmd = entries.filterIsInstance<ExecutionTimelineEntry.Command>()
                .lastOrNull { it.record.isRunning }?.record
            if (activeCmd != null) {
                val clean = activeCmd.command.trim().replace(Regex("\\s+"), " ")
                if (clean.isNotEmpty()) {
                    return ThoughtPreviewFormatter.truncatePrefixAtWordBoundary(clean, maxChars = 96)
                }
            }
            val activeStep = planSteps.firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }
            if (activeStep != null && activeStep.title.isNotBlank()) return activeStep.title.trim()
            return ""
        }

    /**
     * Continuously updating live activity line: active tool step first, then latest real thought
     * line (never frozen on the first thought line), then last explored/edited file.
     */
    val livePreviewText: String
        get() {
            activeToolStepPreview.takeIf { it.isNotBlank() }?.let { return it }
            liveStatusText.takeIf { it.isNotBlank() }?.let { return ThoughtPreviewFormatter.latestCleanPreview(it, maxChars = 140) }
            thought.latestLinePreview.takeIf { it.isNotBlank() }?.let { return it }
            val lastExplore = entries.filterIsInstance<ExecutionTimelineEntry.Explore>().lastOrNull()?.record
            if (lastExplore != null) return "Exploring ${lastExplore.displayName}"
            val lastEdit = entries.filterIsInstance<ExecutionTimelineEntry.Edit>().lastOrNull()?.record
            if (lastEdit != null) return "Edited ${lastEdit.displayName}"
            return ""
        }

    fun groupedRows(): List<ExecutionEventGroup> = TaskExecutionTreeReducer.groupConsecutive(entries)
}

object TaskExecutionFormatters {
    fun formatElapsed(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        return when {
            clamped < 10_000L -> "${(clamped / 1000L)}s"
            clamped < 60_000L -> String.format("%.1fs", clamped / 1000.0)
            else -> {
                val totalSec = clamped / 1000L
                val min = totalSec / 60L
                val sec = totalSec % 60L
                "${min}m ${sec}s"
            }
        }
    }

    fun formatDurationFixed(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        return if (clamped < 60_000L) {
            String.format("%.1fs", clamped / 1000.0)
        } else {
            val totalSec = clamped / 1000L
            "${totalSec / 60L}m ${totalSec % 60L}s"
        }
    }

    fun formatExploredSummary(files: List<ExploredFileRecord>): String {
        val count = files.size
        val noun = if (count == 1) "file" else "files"
        val names = files.map { it.displayName }.distinct()
        val shown = names.take(2).joinToString(", ")
        val extra = (names.size - 2).coerceAtLeast(0)
        return when {
            shown.isEmpty() -> "Explored $count $noun"
            extra > 0 -> "Explored $count $noun ($shown, +$extra)"
            else -> "Explored $count $noun ($shown)"
        }
    }

    fun formatRanSummary(commands: List<CommandRunRecord>): String {
        val count = commands.size
        val noun = if (count == 1) "command" else "commands"
        val labels = commands.map { it.shortLabel }.filter { it.isNotBlank() }.take(2).joinToString(" · ")
        val extra = (count - 2).coerceAtLeast(0)
        return when {
            labels.isEmpty() -> "Ran $count $noun"
            extra > 0 -> "Ran $count $noun ($labels · +$extra)"
            else -> "Ran $count $noun ($labels)"
        }
    }

    fun formatEditedSummary(edits: List<FileEditRecord>): String {
        val count = edits.size
        val noun = if (count == 1) "file" else "files"
        val names = edits.map { it.displayName }.distinct()
        val shown = names.take(2).joinToString(", ")
        val extra = (names.size - 2).coerceAtLeast(0)
        return when {
            shown.isEmpty() -> "Edited $count $noun"
            extra > 0 -> "Edited $count $noun ($shown, +$extra)"
            else -> "Edited $count $noun ($shown)"
        }
    }
}

/**
 * Pure, unit-testable reducer handling ANSI stripping, ring-buffer output capping,
 * ID-based deduplication/upsert, and consecutive same-category grouping.
 */
object TaskExecutionTreeReducer {
    const val MAX_STREAM_OUTPUT_CHARS = 24_000
    const val HEAD_KEEP_CHARS = 4_000
    const val TAIL_KEEP_CHARS = 18_000
    const val COMPACT_PREVIEW_CHARS = 2_400

    fun capOutput(raw: String, maxChars: Int = MAX_STREAM_OUTPUT_CHARS): Pair<String, Boolean> {
        val clean = AnsiParser.stripAnsi(raw)
        if (clean.length <= maxChars) return clean to false
        val head = clean.take(HEAD_KEEP_CHARS.coerceAtMost(maxChars / 3))
        val tail = clean.takeLast(TAIL_KEEP_CHARS.coerceAtMost(maxChars - head.length))
        return "$head\n... [output truncated] ...\n$tail" to true
    }

    fun applyThoughtDelta(
        state: TaskExecutionTreeState,
        delta: String,
        heading: String = "",
        elapsedMs: Long = 0L
    ): TaskExecutionTreeState {
        val clean = AnsiParser.stripAnsi(delta)
        if (clean.isEmpty()) return state
        val nextText = state.thought.text + clean
        val nextHeading = heading.ifBlank { state.thought.heading }
        return state.copy(
            thought = ThoughtRecord(
                text = nextText,
                heading = nextHeading,
                durationMs = maxOf(state.thought.durationMs, elapsedMs)
            )
        )
    }

    fun applyThoughtDone(
        state: TaskExecutionTreeState,
        durationMs: Long,
        fullText: String = ""
    ): TaskExecutionTreeState {
        val nextText = if (fullText.isNotBlank() && fullText.length >= state.thought.text.length) {
            AnsiParser.stripAnsi(fullText)
        } else {
            state.thought.text
        }
        return state.copy(
            thought = state.thought.copy(
                text = nextText,
                durationMs = maxOf(state.thought.durationMs, durationMs)
            )
        )
    }

    fun recordInterimProgress(
        state: TaskExecutionTreeState,
        rawText: String,
        maxEntries: Int = 24
    ): TaskExecutionTreeState {
        val clean = AnsiParser.stripAnsi(rawText).trim()
        if (clean.isEmpty()) return state
        val summary = ThoughtPreviewFormatter.latestCleanPreview(clean, maxChars = 140)
        val nextUpdates = if (state.interimUpdates.lastOrNull() == clean) {
            state.interimUpdates
        } else {
            (state.interimUpdates + clean).takeLast(maxEntries)
        }
        return state.copy(
            liveStatusText = summary.ifBlank { state.liveStatusText },
            interimUpdates = nextUpdates
        )
    }

    fun clearLiveStatusText(state: TaskExecutionTreeState): TaskExecutionTreeState {
        return if (state.liveStatusText.isEmpty()) state else state.copy(liveStatusText = "")
    }

    fun upsertExplore(state: TaskExecutionTreeState, record: ExploredFileRecord): TaskExecutionTreeState {
        val idx = state.entries.indexOfFirst { it is ExecutionTimelineEntry.Explore && it.record.id == record.id }
        val next = state.entries.toMutableList()
        if (idx >= 0) {
            next[idx] = ExecutionTimelineEntry.Explore(record)
        } else {
            next += ExecutionTimelineEntry.Explore(record)
        }
        return state.copy(entries = next)
    }

    fun upsertCommandStart(
        state: TaskExecutionTreeState,
        id: String,
        command: String,
        cwd: String
    ): TaskExecutionTreeState {
        val cleanCmd = AnsiParser.stripAnsi(command)
        val idx = state.entries.indexOfFirst { it is ExecutionTimelineEntry.Command && it.record.id == id }
        val next = state.entries.toMutableList()
        if (idx >= 0) {
            val prev = (next[idx] as ExecutionTimelineEntry.Command).record
            next[idx] = ExecutionTimelineEntry.Command(
                prev.copy(
                    command = cleanCmd.ifBlank { prev.command },
                    cwd = cwd.ifBlank { prev.cwd },
                    isRunning = true
                )
            )
        } else {
            next += ExecutionTimelineEntry.Command(
                CommandRunRecord(
                    id = id,
                    command = cleanCmd,
                    cwd = cwd,
                    isRunning = true
                )
            )
        }
        return state.copy(entries = next)
    }

    fun appendCommandOutput(
        state: TaskExecutionTreeState,
        id: String,
        commandFallback: String,
        stdoutDelta: String,
        stderrDelta: String
    ): TaskExecutionTreeState {
        val cleanOut = AnsiParser.stripAnsi(stdoutDelta)
        val cleanErr = AnsiParser.stripAnsi(stderrDelta)
        val idx = state.entries.indexOfFirst { it is ExecutionTimelineEntry.Command && it.record.id == id }
        val next = state.entries.toMutableList()
        if (idx >= 0) {
            val prev = (next[idx] as ExecutionTimelineEntry.Command).record
            val (cappedOut, truncOut) = capOutput(prev.stdout + cleanOut)
            val (cappedErr, truncErr) = capOutput(prev.stderr + cleanErr)
            next[idx] = ExecutionTimelineEntry.Command(
                prev.copy(
                    command = prev.command.ifBlank { AnsiParser.stripAnsi(commandFallback) },
                    stdout = cappedOut,
                    stderr = cappedErr,
                    isTruncated = prev.isTruncated || truncOut || truncErr
                )
            )
        } else {
            val (cappedOut, truncOut) = capOutput(cleanOut)
            val (cappedErr, truncErr) = capOutput(cleanErr)
            next += ExecutionTimelineEntry.Command(
                CommandRunRecord(
                    id = id,
                    command = AnsiParser.stripAnsi(commandFallback),
                    stdout = cappedOut,
                    stderr = cappedErr,
                    isRunning = true,
                    isTruncated = truncOut || truncErr
                )
            )
        }
        return state.copy(entries = next)
    }

    fun finishCommand(
        state: TaskExecutionTreeState,
        id: String,
        commandFallback: String,
        exitCode: Int?,
        durationMs: Long,
        cwd: String
    ): TaskExecutionTreeState {
        val idx = state.entries.indexOfFirst { it is ExecutionTimelineEntry.Command && it.record.id == id }
        val next = state.entries.toMutableList()
        if (idx >= 0) {
            val prev = (next[idx] as ExecutionTimelineEntry.Command).record
            next[idx] = ExecutionTimelineEntry.Command(
                prev.copy(
                    command = prev.command.ifBlank { AnsiParser.stripAnsi(commandFallback) },
                    cwd = cwd.ifBlank { prev.cwd },
                    exitCode = exitCode ?: prev.exitCode,
                    durationMs = maxOf(prev.durationMs, durationMs),
                    isRunning = false
                )
            )
        } else {
            next += ExecutionTimelineEntry.Command(
                CommandRunRecord(
                    id = id,
                    command = AnsiParser.stripAnsi(commandFallback),
                    cwd = cwd,
                    exitCode = exitCode,
                    durationMs = durationMs,
                    isRunning = false
                )
            )
        }
        return state.copy(entries = next)
    }

    fun upsertFileEdit(state: TaskExecutionTreeState, edit: FileEditRecord): TaskExecutionTreeState {
        val cleanDiff = AnsiParser.stripAnsi(edit.unifiedDiff)
        val idx = state.entries.indexOfFirst { it is ExecutionTimelineEntry.Edit && it.record.id == edit.id }
        val next = state.entries.toMutableList()
        val normalized = edit.copy(unifiedDiff = cleanDiff)
        if (idx >= 0) {
            val prev = (next[idx] as ExecutionTimelineEntry.Edit).record
            next[idx] = ExecutionTimelineEntry.Edit(
                prev.copy(
                    path = normalized.path.ifBlank { prev.path },
                    addedLines = if (normalized.addedLines > 0) normalized.addedLines else prev.addedLines,
                    removedLines = if (normalized.removedLines > 0) normalized.removedLines else prev.removedLines,
                    unifiedDiff = normalized.unifiedDiff.ifBlank { prev.unifiedDiff }
                )
            )
        } else {
            next += ExecutionTimelineEntry.Edit(normalized)
        }
        return state.copy(entries = next)
    }

    fun applyPlan(state: TaskExecutionTreeState, items: List<TaskChecklistItem>): TaskExecutionTreeState {
        val deduped = linkedMapOf<String, PlanStepRecord>()
        items.forEachIndexed { idx, item ->
            val key = item.id.ifBlank { "plan-$idx" }
            val status = when {
                item.failed -> PlanStepStatus.FAILED
                item.stopped -> PlanStepStatus.STOPPED
                item.done -> PlanStepStatus.COMPLETED
                item.active -> PlanStepStatus.IN_PROGRESS
                else -> PlanStepStatus.PENDING
            }
            deduped[key] = PlanStepRecord(id = key, title = item.label.trim(), status = status)
        }
        return state.copy(planSteps = deduped.values.toList())
    }

    fun applyRunStatus(
        state: TaskExecutionTreeState,
        status: TaskRunStatus,
        errorMessage: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): TaskExecutionTreeState {
        val finalizedEntries = if (status.isTerminal) {
            state.entries.map { entry ->
                if (entry is ExecutionTimelineEntry.Command && entry.record.isRunning) {
                    ExecutionTimelineEntry.Command(entry.record.copy(isRunning = false))
                } else entry
            }
        } else state.entries
        val finalizedPlanSteps = when (status) {
            TaskRunStatus.STOPPED -> state.planSteps.map { step ->
                if (step.status == PlanStepStatus.IN_PROGRESS) step.copy(status = PlanStepStatus.STOPPED) else step
            }
            TaskRunStatus.FAILED -> state.planSteps.map { step ->
                if (step.status == PlanStepStatus.IN_PROGRESS) step.copy(status = PlanStepStatus.FAILED) else step
            }
            else -> state.planSteps
        }
        return state.copy(
            status = status,
            finishedAtMs = if (status.isTerminal) (state.finishedAtMs ?: nowMs) else null,
            errorMessage = errorMessage.ifBlank { state.errorMessage },
            entries = finalizedEntries,
            planSteps = finalizedPlanSteps
        )
    }

    fun groupConsecutive(entries: List<ExecutionTimelineEntry>): List<ExecutionEventGroup> {
        if (entries.isEmpty()) return emptyList()
        val groups = mutableListOf<ExecutionEventGroup>()
        var i = 0
        while (i < entries.size) {
            when (val cur = entries[i]) {
                is ExecutionTimelineEntry.Explore -> {
                    val bucket = mutableListOf<ExploredFileRecord>()
                    val key = "exp-${cur.record.id}"
                    while (i < entries.size && entries[i] is ExecutionTimelineEntry.Explore) {
                        bucket += (entries[i] as ExecutionTimelineEntry.Explore).record
                        i++
                    }
                    groups += ExecutionEventGroup.ExploredFiles(key, bucket)
                }
                is ExecutionTimelineEntry.Command -> {
                    val bucket = mutableListOf<CommandRunRecord>()
                    val key = "cmd-${cur.record.id}"
                    while (i < entries.size && entries[i] is ExecutionTimelineEntry.Command) {
                        bucket += (entries[i] as ExecutionTimelineEntry.Command).record
                        i++
                    }
                    groups += ExecutionEventGroup.RanCommands(key, bucket)
                }
                is ExecutionTimelineEntry.Edit -> {
                    val bucket = mutableListOf<FileEditRecord>()
                    val key = "edit-${cur.record.id}"
                    while (i < entries.size && entries[i] is ExecutionTimelineEntry.Edit) {
                        bucket += (entries[i] as ExecutionTimelineEntry.Edit).record
                        i++
                    }
                    groups += ExecutionEventGroup.EditedFiles(key, bucket)
                }
            }
        }
        return groups
    }
}

object TaskExecutionTreeJson {
    fun encode(state: TaskExecutionTreeState): String {
        val root = JSONObject()
            .put("chatId", state.chatId)
            .put("messageId", state.messageId)
            .put("status", state.status.wireValue)
            .put("startedAtMs", state.startedAtMs)
            .put("finishedAtMs", state.finishedAtMs ?: JSONObject.NULL)
            .put("errorMessage", state.errorMessage)
            .put(
                "thought",
                JSONObject()
                    .put("text", state.thought.text)
                    .put("heading", state.thought.heading)
                    .put("durationMs", state.thought.durationMs)
            )
        val entriesArr = JSONArray()
        state.entries.forEach { entry ->
            when (entry) {
                is ExecutionTimelineEntry.Explore -> entriesArr.put(
                    JSONObject()
                        .put("kind", "explore")
                        .put("id", entry.record.id)
                        .put("path", entry.record.path)
                        .put("action", entry.record.action)
                )
                is ExecutionTimelineEntry.Command -> entriesArr.put(
                    JSONObject()
                        .put("kind", "command")
                        .put("id", entry.record.id)
                        .put("command", entry.record.command)
                        .put("cwd", entry.record.cwd)
                        .put("stdout", entry.record.stdout)
                        .put("stderr", entry.record.stderr)
                        .put("exitCode", entry.record.exitCode ?: JSONObject.NULL)
                        .put("durationMs", entry.record.durationMs)
                        .put("isRunning", entry.record.isRunning)
                        .put("isTruncated", entry.record.isTruncated)
                )
                is ExecutionTimelineEntry.Edit -> entriesArr.put(
                    JSONObject()
                        .put("kind", "edit")
                        .put("id", entry.record.id)
                        .put("path", entry.record.path)
                        .put("addedLines", entry.record.addedLines)
                        .put("removedLines", entry.record.removedLines)
                        .put("unifiedDiff", entry.record.unifiedDiff)
                )
            }
        }
        root.put("entries", entriesArr)
        val planArr = JSONArray()
        state.planSteps.forEach { p ->
            planArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("title", p.title)
                    .put("status", p.status.wireValue)
            )
        }
        root.put("planSteps", planArr)
        root.put("liveStatusText", state.liveStatusText)
        val interimArr = JSONArray()
        state.interimUpdates.forEach { interimArr.put(it) }
        root.put("interimUpdates", interimArr)
        return root.toString()
    }

    fun decode(rawJson: String): TaskExecutionTreeState? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val thoughtObj = root.optJSONObject("thought")
            val thought = ThoughtRecord(
                text = thoughtObj?.optString("text", "").orEmpty(),
                heading = thoughtObj?.optString("heading", "").orEmpty(),
                durationMs = thoughtObj?.optLong("durationMs", 0L) ?: 0L
            )
            val entries = mutableListOf<ExecutionTimelineEntry>()
            val entriesArr = root.optJSONArray("entries")
            if (entriesArr != null) {
                for (i in 0 until entriesArr.length()) {
                    val o = entriesArr.optJSONObject(i) ?: continue
                    when (o.optString("kind")) {
                        "explore" -> entries += ExecutionTimelineEntry.Explore(
                            ExploredFileRecord(
                                id = o.optString("id"),
                                path = o.optString("path"),
                                action = o.optString("action", "read")
                            )
                        )
                        "command" -> entries += ExecutionTimelineEntry.Command(
                            CommandRunRecord(
                                id = o.optString("id"),
                                command = o.optString("command"),
                                cwd = o.optString("cwd"),
                                stdout = o.optString("stdout"),
                                stderr = o.optString("stderr"),
                                exitCode = if (o.has("exitCode") && !o.isNull("exitCode")) o.optInt("exitCode") else null,
                                durationMs = o.optLong("durationMs", 0L),
                                isRunning = o.optBoolean("isRunning", false),
                                isTruncated = o.optBoolean("isTruncated", false)
                            )
                        )
                        "edit" -> entries += ExecutionTimelineEntry.Edit(
                            FileEditRecord(
                                id = o.optString("id"),
                                path = o.optString("path"),
                                addedLines = o.optInt("addedLines", 0),
                                removedLines = o.optInt("removedLines", 0),
                                unifiedDiff = o.optString("unifiedDiff")
                            )
                        )
                    }
                }
            }
            val plans = mutableListOf<PlanStepRecord>()
            val planArr = root.optJSONArray("planSteps")
            if (planArr != null) {
                for (i in 0 until planArr.length()) {
                    val o = planArr.optJSONObject(i) ?: continue
                    plans += PlanStepRecord(
                        id = o.optString("id", "plan-$i"),
                        title = o.optString("title"),
                        status = PlanStepStatus.fromWire(o.optString("status"))
                    )
                }
            }
            val interimList = mutableListOf<String>()
            val interimArr = root.optJSONArray("interimUpdates")
            if (interimArr != null) {
                for (i in 0 until interimArr.length()) {
                    val s = interimArr.optString(i).trim()
                    if (s.isNotEmpty()) interimList += s
                }
            }
            TaskExecutionTreeState(
                chatId = root.optString("chatId"),
                messageId = root.optString("messageId"),
                status = TaskRunStatus.fromWire(root.optString("status")),
                startedAtMs = root.optLong("startedAtMs", 0L),
                finishedAtMs = if (root.has("finishedAtMs") && !root.isNull("finishedAtMs")) root.optLong("finishedAtMs") else null,
                errorMessage = root.optString("errorMessage"),
                thought = thought,
                entries = entries,
                planSteps = plans,
                liveStatusText = root.optString("liveStatusText", ""),
                interimUpdates = interimList
            )
        }.getOrNull()
    }
}
