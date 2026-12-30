package com.codegram.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class LiveStepStatus {
    SUCCESS,
    IN_PROGRESS,
    QUEUED,
    SKIPPED,
    FAILED
}

enum class LiveBuildPhase {
    IDLE,
    QUEUED,
    IN_PROGRESS,
    PASSED,
    FAILED,
    FIXING
}

data class LiveBuildStep(
    val number: Int,
    val name: String,
    val status: LiveStepStatus,
    val rawStatus: String,
    val conclusion: String,
    val durationSec: Long = 0L,
    val startedAtMs: Long = 0L,
    val completedAtMs: Long = 0L
)

data class LiveBuildJob(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val steps: List<LiveBuildStep> = emptyList(),
    val startedAtMs: Long = 0L,
    val completedAtMs: Long = 0L,
    val durationSec: Long = 0L
)

data class LiveBuildSnapshot(
    val repoSlug: String = "",
    val runId: Long = 0L,
    val runNumber: Int = 0,
    val workflowName: String = "",
    val branch: String = "",
    val event: String = "",
    val createdAt: String = "",
    val status: String = "",
    val conclusion: String = "",
    val htmlUrl: String = "",
    val headSha: String = "",
    val jobs: List<LiveBuildJob> = emptyList(),
    val failedJobName: String = "",
    val failedStepName: String = "",
    val failedLogExcerpt: String = "",
    val isAutoFixing: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val errorMessage: String = ""
) {
    val allSteps: List<LiveBuildStep> get() = jobs.flatMap { it.steps }
    val totalSteps: Int get() = allSteps.size
    val completedSteps: Int
        get() = allSteps.count {
            it.status == LiveStepStatus.SUCCESS || it.status == LiveStepStatus.SKIPPED || it.status == LiveStepStatus.FAILED
        }

    val isActiveRun: Boolean
        get() = runId > 0L && !status.equals("completed", ignoreCase = true)

    val phase: LiveBuildPhase
        get() = when {
            isAutoFixing -> LiveBuildPhase.FIXING
            runId <= 0L -> LiveBuildPhase.IDLE
            !status.equals("completed", ignoreCase = true) -> {
                if (status.equals("queued", ignoreCase = true) || status.equals("waiting", ignoreCase = true)) {
                    LiveBuildPhase.QUEUED
                } else {
                    LiveBuildPhase.IN_PROGRESS
                }
            }
            conclusion.equals("success", ignoreCase = true) -> LiveBuildPhase.PASSED
            conclusion.lowercase(Locale.US) in setOf("failure", "timed_out", "action_required", "startup_failure") -> LiveBuildPhase.FAILED
            else -> LiveBuildPhase.IDLE
        }

    val chipLabel: String
        get() = when (phase) {
            LiveBuildPhase.FIXING -> "Fixing Build..."
            LiveBuildPhase.QUEUED, LiveBuildPhase.IN_PROGRESS ->
                if (totalSteps > 0) "Building \u00b7 $completedSteps/$totalSteps" else "Building"
            LiveBuildPhase.PASSED -> "Build Passed"
            LiveBuildPhase.FAILED -> "Build Failed"
            LiveBuildPhase.IDLE -> "Build Status"
        }
}

sealed interface BuildStatusChipState {
    data object Hidden : BuildStatusChipState
    data class Running(
        val stepLabel: String,
        val elapsedText: String,
        val startedAtMs: Long,
        val isQueued: Boolean
    ) : BuildStatusChipState
    data class FailedAutoFixing(
        val label: String = "Fixing Build...",
        val elapsedText: String,
        val startedAtMs: Long
    ) : BuildStatusChipState
}

/**
 * Pure JVM-testable visibility & label state machine for the Smart Context-Aware `Build Status` chip.
 * - Hidden on idle Task Home, in Chat mode, for non-matching repos, or once the build PASSES.
 * - Shown strictly while the active working repo has a queued/running build or failure being auto-fixed.
 */
object BuildStatusChipStateMachine {
    fun formatElapsed(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        return if (s < 60L) "${s}s" else "${s / 60L}m ${s % 60L}s"
    }

    fun parseRunStartMs(snapshot: LiveBuildSnapshot, fallbackMs: Long): Long {
        if (snapshot.createdAt.isNotBlank()) {
            runCatching { return Instant.parse(snapshot.createdAt).toEpochMilli() }
        }
        return if (snapshot.lastUpdatedMs > 0L) snapshot.lastUpdatedMs else fallbackMs
    }

    fun resolveActiveStepLabel(snapshot: LiveBuildSnapshot): String {
        val active = snapshot.allSteps.firstOrNull { it.status == LiveStepStatus.IN_PROGRESS }?.name
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        val base = when {
            active != null -> active
            snapshot.phase == LiveBuildPhase.QUEUED -> "Queued"
            else -> "Building"
        }
        return if (base.length > 22) base.take(21).trimEnd() + "\u2026" else base
    }

    fun resolve(
        sessionMode: SessionMode,
        activeRepoFullName: String,
        snapshot: LiveBuildSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ): BuildStatusChipState {
        if (sessionMode != SessionMode.TASK) return BuildStatusChipState.Hidden
        val cleanRepo = activeRepoFullName.trim()
        if (cleanRepo.isEmpty()) return BuildStatusChipState.Hidden
        if (snapshot.repoSlug.isBlank() || !snapshot.repoSlug.trim().equals(cleanRepo, ignoreCase = true)) {
            return BuildStatusChipState.Hidden
        }
        if (snapshot.runId <= 0L) return BuildStatusChipState.Hidden

        val startedMs = parseRunStartMs(snapshot, nowMs)
        val elapsedText = formatElapsed(((nowMs - startedMs) / 1000L).coerceAtLeast(0L))
        val conclusionLower = snapshot.conclusion.lowercase(Locale.US)

        return when {
            snapshot.phase == LiveBuildPhase.PASSED -> BuildStatusChipState.Hidden
            snapshot.phase == LiveBuildPhase.FIXING ||
                snapshot.phase == LiveBuildPhase.FAILED ||
                conclusionLower in setOf("failure", "timed_out", "cancelled", "startup_failure", "action_required") -> {
                BuildStatusChipState.FailedAutoFixing(
                    label = "Fixing Build...",
                    elapsedText = elapsedText,
                    startedAtMs = startedMs
                )
            }
            snapshot.phase == LiveBuildPhase.QUEUED || snapshot.phase == LiveBuildPhase.IN_PROGRESS -> {
                BuildStatusChipState.Running(
                    stepLabel = resolveActiveStepLabel(snapshot),
                    elapsedText = elapsedText,
                    startedAtMs = startedMs,
                    isQueued = snapshot.phase == LiveBuildPhase.QUEUED
                )
            }
            else -> BuildStatusChipState.Hidden
        }
    }
}

interface LiveBuildApiClient {
    suspend fun fetchLatestRun(repoSlug: String): LiveBuildSnapshot?
    suspend fun fetchJobs(repoSlug: String, runId: Long): List<LiveBuildJob>
    suspend fun fetchFailedJobLog(repoSlug: String, jobId: Long): String
    suspend fun fetchFullJobLog(repoSlug: String, jobId: Long): String = fetchFailedJobLog(repoSlug, jobId)
    suspend fun rerunWorkflowRun(repoSlug: String, runId: Long): Result<Unit> =
        Result.failure(UnsupportedOperationException("Re-run not supported"))
}

/**
 * Pure JVM-testable helper for detecting GitHub repos & push/CI triggers from live Task output
 * and keeping the 3-second poller alive during active turns and post-push grace windows.
 */
object LiveBuildRepoDetector {
    const val POST_PUSH_GRACE_WINDOW_MS = 60_000L

    // `api.github.com/repos/owner/name` REST URLs are unwrapped explicitly first.
    private val API_REPO_URL_RE = Regex(
        """api\.github\.com/repos/([A-Za-z0-9._-]+)/([A-Za-z0-9._-]+)""",
        RegexOption.IGNORE_CASE
    )
    // Never match `api.github.com/user/repos` or similar REST endpoints as repositories.
    private val ACTIONS_RUN_URL_RE = Regex(
        """(?<!api\.)(?:https?://)?(?:www\.)?github\.com/([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)/actions/runs/(\d+)""",
        RegexOption.IGNORE_CASE
    )
    private val GITHUB_URL_RE = Regex(
        """(?<!api\.)(?:https?://)?(?:www\.)?github\.com[:/]([A-Za-z0-9._-]+/[A-Za-z0-9._-]+?)(?:\.git)?(?:[\s/'")\]>,]|$)""",
        RegexOption.IGNORE_CASE
    )
    private val GH_REPO_CREATE_RE = Regex(
        """\bgh\s+repo\s+create\s+(?:--?[A-Za-z0-9-]+(?:\s+[^\s-]+)?\s+)*([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val PUSH_OR_CI_RE = Regex(
        """(\bgit\s+push\b|\bgh\s+repo\s+create\b|\bgh\s+workflow\s+run\b|github\.com/[^/\s]+/[^/\s]+/actions/runs/|To\s+https?://github\.com/|To\s+git@github\.com:)""",
        RegexOption.IGNORE_CASE
    )

    private val INVALID_REPO_SEGMENTS = setOf(
        "settings", "marketplace", "explore", "features", "topics", "orgs",
        "users", "login", "apps", "new", "repos", "notifications", "pulls", "issues"
    )

    /**
     * Validates a canonical `owner/repo` slug and rejects GitHub REST endpoint paths
     * such as the historical bogus `user/repos` lock value.
     */
    fun isValidRepoSlug(raw: String?): Boolean {
        val clean = raw?.trim()?.trim('/')?.removeSuffix(".git").orEmpty()
        val parts = clean.split('/')
        if (parts.size != 2) return false
        val owner = parts[0].trim()
        val repo = parts[1].trim()
        if (owner.isEmpty() || repo.isEmpty()) return false
        if (owner == "." || owner == ".." || repo == "." || repo == "..") return false
        if (owner.startsWith("-") || repo.startsWith("-")) return false
        val lowerOwner = owner.lowercase(Locale.US)
        if (lowerOwner in INVALID_REPO_SEGMENTS) return false
        if (lowerOwner == "user" && repo.lowercase(Locale.US) == "repos") return false
        return true
    }

    fun normalizeRepoSlug(raw: String?): String {
        val clean = raw?.trim()?.trim('/')?.removeSuffix(".git").orEmpty()
        return if (isValidRepoSlug(clean)) clean else ""
    }

    fun extractRepoSlug(text: String): String? {
        if (text.isBlank()) return null
        API_REPO_URL_RE.find(text)?.let { m ->
            val clean = sanitizeSlug("${m.groupValues[1]}/${m.groupValues[2]}")
            if (clean != null) return clean
        }
        ACTIONS_RUN_URL_RE.find(text)?.groupValues?.getOrNull(1)?.let { slug ->
            val clean = sanitizeSlug(slug)
            if (clean != null) return clean
        }
        GH_REPO_CREATE_RE.find(text)?.groupValues?.getOrNull(1)?.let { slug ->
            val clean = sanitizeSlug(slug)
            if (clean != null) return clean
        }
        for (match in GITHUB_URL_RE.findAll(text)) {
            val clean = sanitizeSlug(match.groupValues.getOrNull(1).orEmpty())
            if (clean != null) return clean
        }
        return null
    }

    fun isPushOrCiEvent(text: String): Boolean {
        if (text.isBlank()) return false
        return PUSH_OR_CI_RE.containsMatchIn(text)
    }

    private fun sanitizeSlug(raw: String): String? {
        val cleaned = raw.trim().trim('/').removeSuffix(".git")
        val parts = cleaned.split('/')
        if (parts.size != 2) return null
        if (!isValidRepoSlug(cleaned)) return null
        val owner = parts[0].trim()
        val repo = parts[1].trim()
        return "$owner/$repo"
    }

    fun shouldContinuePolling(
        repoSlug: String,
        latest: LiveBuildSnapshot?,
        isSheetOpen: Boolean,
        isTaskTurnActive: Boolean,
        isAutoFixing: Boolean,
        postPushGraceUntilMs: Long,
        graceBaselineRunId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (repoSlug.isBlank()) return false
        if (isSheetOpen || isTaskTurnActive || isAutoFixing) return true
        if (latest?.isActiveRun == true) return true
        val inGraceWindow = postPushGraceUntilMs > nowMs
        if (inGraceWindow) {
            if (latest == null || latest.runId <= 0L) return true
            if (latest.phase != LiveBuildPhase.PASSED) return true
            if (graceBaselineRunId > 0L && latest.runId == graceBaselineRunId) return true
        }
        return false
    }
}

/**
 * Real-time `gh run watch`-style GitHub Actions Live Build Monitor (3-second polling cadence).
 * Strictly zero fake data, zero localhost ports, never logs tokens.
 */
object GitHubLiveBuildMonitor {
    const val POLL_INTERVAL_MS = 3_000L
    const val MAX_FULL_LOG_CHARS = 1_500_000

    private val apiHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val noRedirectHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val cdnHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    // --- Pure JVM Unit-Testable Parsers & Formatters ---

    fun parseLatestRunJson(rawJson: String, repoSlug: String): LiveBuildSnapshot? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("workflow_runs") ?: return@runCatching null
            if (arr.length() == 0) return@runCatching null
            // Prioritize any actively queued or in_progress run so parallel/newer completed workflows never hide a live build
            var chosen = arr.getJSONObject(0)
            for (i in 0 until arr.length()) {
                val cand = arr.optJSONObject(i) ?: continue
                val st = cand.optString("status", "").lowercase(Locale.US)
                if (st == "in_progress" || st == "queued" || st == "waiting" || st == "requested") {
                    chosen = cand
                    break
                }
            }
            val o = chosen
            val id = o.optLong("id", 0L)
            if (id <= 0L) return@runCatching null
            LiveBuildSnapshot(
                repoSlug = repoSlug.trim().trim('/'),
                runId = id,
                runNumber = o.optInt("run_number", 1),
                workflowName = o.optString("name", "Workflow"),
                branch = o.optString("head_branch", "main"),
                event = o.optString("event", "push"),
                createdAt = o.optString("created_at", ""),
                status = o.optString("status", "queued"),
                conclusion = if (o.isNull("conclusion")) "" else o.optString("conclusion", ""),
                htmlUrl = o.optString("html_url", ""),
                headSha = o.optString("head_sha", "")
            )
        }.getOrNull()
    }

    fun parseJobsAndStepsJson(rawJson: String): List<LiveBuildJob> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("jobs") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val jo = arr.optJSONObject(i) ?: continue
                    val jid = jo.optLong("id", 0L)
                    val jName = jo.optString("name", "Job")
                    val jStatus = jo.optString("status", "queued")
                    val jConclusion = if (jo.isNull("conclusion")) "" else jo.optString("conclusion", "")
                    val jStartStr = if (jo.isNull("started_at")) "" else jo.optString("started_at", "")
                    val jEndStr = if (jo.isNull("completed_at")) "" else jo.optString("completed_at", "")
                    val jStartMs = parseIsoMs(jStartStr)
                    val jEndMs = parseIsoMs(jEndStr)
                    val jDurSec = if (jStartMs > 0L && jEndMs >= jStartMs) ((jEndMs - jStartMs) / 1000L) else 0L
                    val stepsArr = jo.optJSONArray("steps")
                    val parsedSteps = if (stepsArr != null) {
                        buildList {
                            for (s in 0 until stepsArr.length()) {
                                val so = stepsArr.optJSONObject(s) ?: continue
                                val rawSt = so.optString("status", "queued")
                                val rawConc = if (so.isNull("conclusion")) "" else so.optString("conclusion", "")
                                val startStr = if (so.isNull("started_at")) "" else so.optString("started_at", "")
                                val endStr = if (so.isNull("completed_at")) "" else so.optString("completed_at", "")
                                val startMs = parseIsoMs(startStr)
                                val endMs = parseIsoMs(endStr)
                                val durSec = if (startMs > 0L && endMs >= startMs) ((endMs - startMs) / 1000L) else 0L
                                add(
                                    LiveBuildStep(
                                        number = so.optInt("number", s + 1),
                                        name = so.optString("name", "Step ${s + 1}"),
                                        status = mapStepStatus(rawSt, rawConc),
                                        rawStatus = rawSt,
                                        conclusion = rawConc,
                                        durationSec = durSec,
                                        startedAtMs = startMs,
                                        completedAtMs = endMs
                                    )
                                )
                            }
                        }
                    } else emptyList()
                    add(
                        LiveBuildJob(
                            id = jid,
                            name = jName,
                            status = jStatus,
                            conclusion = jConclusion,
                            steps = parsedSteps,
                            startedAtMs = jStartMs,
                            completedAtMs = jEndMs,
                            durationSec = jDurSec
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun mapStepStatus(rawStatus: String, conclusion: String): LiveStepStatus {
        val st = rawStatus.trim().lowercase(Locale.US)
        val conc = conclusion.trim().lowercase(Locale.US)
        if (st == "completed") {
            return when (conc) {
                "success" -> LiveStepStatus.SUCCESS
                "skipped", "cancelled", "neutral" -> LiveStepStatus.SKIPPED
                else -> LiveStepStatus.FAILED
            }
        }
        return when (st) {
            "in_progress" -> LiveStepStatus.IN_PROGRESS
            else -> LiveStepStatus.QUEUED
        }
    }

    private fun parseIsoMs(iso: String): Long {
        if (iso.isBlank()) return 0L
        return runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrDefault(0L)
    }

    fun formatStepDuration(durationSec: Long): String {
        val s = durationSec.coerceAtLeast(0L)
        return when {
            s >= 60L -> "${s / 60L}m ${s % 60L}s"
            else -> "${s}s"
        }
    }

    fun formatRelativeTime(isoTimestamp: String, nowMs: Long = System.currentTimeMillis()): String {
        val t = parseIsoMs(isoTimestamp)
        if (t <= 0L) return ""
        val diffSec = ((nowMs - t) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 45L -> "just now"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86_400L -> "${diffSec / 3600L}h ago"
            else -> "${diffSec / 86_400L}d ago"
        }
    }

    fun resolveActiveRunId(previousRunId: Long, fetchedRunId: Long): Long {
        if (fetchedRunId <= 0L) return previousRunId
        return if (fetchedRunId != previousRunId) fetchedRunId else previousRunId
    }

    fun buildAutoFixPromptFromSnapshot(snap: LiveBuildSnapshot): String {
        val cleanLog = snap.failedLogExcerpt.trim().take(10_000)
            .ifBlank { "No log output returned by GitHub Actions API." }
        return buildString {
            appendLine("GitHub Actions build FAILED for ${snap.repoSlug} (run #${snap.runNumber}, ID ${snap.runId}, branch `${snap.branch}`).")
            if (snap.failedJobName.isNotBlank()) appendLine("- Failed job: ${snap.failedJobName}")
            if (snap.failedStepName.isNotBlank()) appendLine("- Failed step: ${snap.failedStepName}")
            if (snap.htmlUrl.isNotBlank()) appendLine("- Run URL: ${snap.htmlUrl}")
            appendLine()
            appendLine("Diagnose the exact root cause from the failed log below, fix the code/workflow, commit and push to `${snap.branch.ifBlank { "main" }}` so CI re-runs automatically.")
            appendLine()
            appendLine("```text")
            appendLine(cleanLog)
            appendLine("```")
        }.trim()
    }

    // --- Real-Time 3-Second Polling Engine ---

    suspend fun pollSnapshotOnce(
        client: LiveBuildApiClient,
        repoSlug: String,
        previousSnapshot: LiveBuildSnapshot? = null,
        isAutoFixing: Boolean = false
    ): LiveBuildSnapshot {
        val cleanSlug = repoSlug.trim().trim('/')
        if (cleanSlug.isBlank() || !cleanSlug.contains("/")) {
            return LiveBuildSnapshot(repoSlug = cleanSlug, errorMessage = "Attach a GitHub repository first.")
        }
        val latest = client.fetchLatestRun(cleanSlug)
            ?: return LiveBuildSnapshot(
                repoSlug = cleanSlug,
                lastUpdatedMs = System.currentTimeMillis(),
                errorMessage = "No GitHub Actions runs found yet."
            )
        val activeRunId = resolveActiveRunId(previousSnapshot?.runId ?: 0L, latest.runId)
        val jobs = client.fetchJobs(cleanSlug, activeRunId)
        var failedJobName = ""
        var failedStepName = ""
        var failedLog = ""

        val failedJob = jobs.firstOrNull {
            it.conclusion.lowercase(Locale.US) in setOf("failure", "timed_out")
        }
        if (failedJob != null) {
            failedJobName = failedJob.name
            failedStepName = failedJob.steps.firstOrNull { it.status == LiveStepStatus.FAILED }?.name.orEmpty()
            // Reuse cached failed log if polling the exact same finished failed run
            failedLog = if (previousSnapshot?.runId == activeRunId && previousSnapshot.failedLogExcerpt.isNotBlank()) {
                previousSnapshot.failedLogExcerpt
            } else {
                client.fetchFailedJobLog(cleanSlug, failedJob.id)
            }
        }

        return latest.copy(
            runId = activeRunId,
            jobs = jobs,
            failedJobName = failedJobName,
            failedStepName = failedStepName,
            failedLogExcerpt = failedLog,
            isAutoFixing = isAutoFixing,
            lastUpdatedMs = System.currentTimeMillis(),
            errorMessage = ""
        )
    }

    fun startPollingLoop(
        scope: CoroutineScope,
        client: LiveBuildApiClient,
        repoSlugProvider: () -> String,
        isAutoFixingProvider: () -> Boolean,
        shouldContinue: (LiveBuildSnapshot?) -> Boolean,
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        onUpdate: (LiveBuildSnapshot) -> Unit
    ): Job = scope.launch {
        var latest: LiveBuildSnapshot? = null
        while (isActive) {
            val slug = repoSlugProvider()
            if (slug.isBlank()) break
            latest = runCatching {
                pollSnapshotOnce(
                    client = client,
                    repoSlug = slug,
                    previousSnapshot = latest,
                    isAutoFixing = isAutoFixingProvider()
                )
            }.getOrElse { err ->
                (latest ?: LiveBuildSnapshot(repoSlug = slug)).copy(
                    errorMessage = err.message ?: "Failed to poll GitHub Actions",
                    lastUpdatedMs = System.currentTimeMillis()
                )
            }
            onUpdate(latest)
            if (!shouldContinue(latest)) break
            delay(pollIntervalMs)
        }
    }

    fun createRealClient(tokenProvider: () -> String): LiveBuildApiClient = object : LiveBuildApiClient {
        override suspend fun fetchLatestRun(repoSlug: String): LiveBuildSnapshot? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoSlug/actions/runs?per_page=5")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CodeGram-Android")
                .apply { tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
                .build()
            apiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GitHub Actions API HTTP ${resp.code}")
                parseLatestRunJson(resp.body?.string().orEmpty(), repoSlug)
            }
        }

        override suspend fun fetchJobs(repoSlug: String, runId: Long): List<LiveBuildJob> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoSlug/actions/runs/$runId/jobs")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CodeGram-Android")
                .apply { tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
                .build()
            apiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseJobsAndStepsJson(resp.body?.string().orEmpty())
            }
        }

        override suspend fun fetchFailedJobLog(repoSlug: String, jobId: Long): String {
            val body = fetchRawJobLog(repoSlug, jobId)
            // Keep concise tail where Gradle / Kotlin errors live
            return if (body.length > 10_000) body.takeLast(10_000) else body
        }

        override suspend fun fetchFullJobLog(repoSlug: String, jobId: Long): String {
            val body = fetchRawJobLog(repoSlug, jobId)
            return if (body.length > MAX_FULL_LOG_CHARS) {
                "[Showing last $MAX_FULL_LOG_CHARS characters of ${body.length}]\n" + body.takeLast(MAX_FULL_LOG_CHARS)
            } else body
        }

        override suspend fun rerunWorkflowRun(repoSlug: String, runId: Long): Result<Unit> =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val emptyBody = "".toRequestBody("application/json".toMediaType())
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/$repoSlug/actions/runs/$runId/rerun")
                        .post(emptyBody)
                        .header("Accept", "application/vnd.github+json")
                        .header("X-GitHub-Api-Version", "2022-11-28")
                        .header("User-Agent", "CodeGram-Android")
                        .apply { tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
                        .build()
                    apiHttp.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            error("Re-run failed (HTTP ${resp.code})")
                        }
                    }
                }
            }

        private suspend fun fetchRawJobLog(repoSlug: String, jobId: Long): String =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val req = Request.Builder()
                    .url("https://api.github.com/repos/$repoSlug/actions/jobs/$jobId/logs")
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "CodeGram-Android")
                    .apply { tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
                    .build()
                noRedirectHttp.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location")
                    when {
                        resp.code in 300..399 && !loc.isNullOrBlank() -> {
                            // Never forward GitHub Authorization header to signed S3/CDN redirect URL
                            cdnHttp.newCall(Request.Builder().url(loc).build()).execute().use { s3 ->
                                if (s3.isSuccessful) s3.body?.string().orEmpty()
                                else error("Log download failed (HTTP ${s3.code})")
                            }
                        }
                        resp.isSuccessful -> resp.body?.string().orEmpty()
                        else -> error("GitHub job logs API HTTP ${resp.code}")
                    }
                }
            }
    }
}
