package com.codegram.android.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class JarvisProjectPipeline(val id: String, val label: String, val stackSummary: String) {
    ANDROID("android", "Android App", "Kotlin / Jetpack Compose · GitHub CI APK · verify & confirm install"),
    WEB("web", "Web App", "HTML / React · in-app WebPreview · optional confirmed deploy"),
    BACKEND("backend", "Backend / API / Bot", "Node / Python · unit tests · repo push & deploy guide");

    companion object {
        fun fromQuery(raw: String?): JarvisProjectPipeline {
            val clean = raw.orEmpty().trim().lowercase(Locale.US)
            return when {
                clean.contains("android") || clean.contains("apk") || clean.contains("compose") || clean.contains("kotlin") -> ANDROID
                clean.contains("web") || clean.contains("html") || clean.contains("react") || clean.contains("site") || clean.contains("landing") -> WEB
                clean.contains("back") || clean.contains("api") || clean.contains("bot") || clean.contains("node") || clean.contains("python") || clean.contains("server") -> BACKEND
                else -> ANDROID
            }
        }
    }
}

enum class JarvisDirectorPhase(val id: String, val label: String) {
    IDLE("idle", "Idle"),
    DISCOVERY("discovery", "Discovery"),
    AWAITING_PLAN_APPROVAL("awaiting_approval", "Awaiting Approval"),
    EXECUTING("executing", "Executing"),
    PAUSED("paused", "Paused"),
    COMPLETED("completed", "Completed"),
    FAILED("failed", "Failed");

    companion object {
        fun fromId(raw: String?): JarvisDirectorPhase =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
    }
}

data class JarvisDiscoveryBrief(
    val projectName: String = "",
    val projectTypeRaw: String = "",
    val style: String = "",
    val keyFeatures: String = ""
) {
    val pipeline: JarvisProjectPipeline get() = JarvisProjectPipeline.fromQuery(projectTypeRaw)

    fun missingQuestions(): List<String> = buildList {
        if (projectName.isBlank()) add("What should we name the project?")
        if (projectTypeRaw.isBlank()) add("Should this be an Android app, a Web app, or a Backend/API/bot?")
        if (style.isBlank()) add("What visual style do you want (e.g., OLED dark, minimal light, playful)?")
        if (keyFeatures.isBlank()) add("What are the 2 or 3 must-have key features?")
    }

    val isComplete: Boolean get() = missingQuestions().isEmpty()
}

data class JarvisDirectorStep(
    val id: String,
    val title: String,
    val acceptanceCriteria: String,
    val status: String = "pending" // pending | running | done | failed
)

data class JarvisProjectPlan(
    val planId: String,
    val brief: JarvisDiscoveryBrief,
    val pipeline: JarvisProjectPipeline,
    val phase: JarvisDirectorPhase,
    val steps: List<JarvisDirectorStep>,
    val currentStepIndex: Int = 0,
    val spokenApproved: Boolean = false,
    val onScreenApproved: Boolean = false,
    val activeTaskId: String = "",
    val conversationId: String = "",
    val steerHistory: List<String> = emptyList(),
    val assignedWorkers: Int = 0,
    val statusMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val approvedAtMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val isApproved: Boolean get() = spokenApproved && onScreenApproved
}

data class JarvisSubagentAssignment(
    val workerIndex: Int,
    val taskTitle: String,
    val worktreeBranch: String,
    val ownedPathScope: String
)

data class JarvisToolSpec(
    val name: String,
    val inputs: List<String>,
    val output: String,
    val timeoutMs: Long,
    val errorMessage: String,
    val requiresConfirmation: Boolean,
    val isLongRunning: Boolean = false
)

/**
 * Full metadata contract registry for every Jarvis tool (inputs, output, timeout, error, confirmation).
 */
object JarvisToolRegistry {
    val ALL_SPECS: List<JarvisToolSpec> = listOf(
        JarvisToolSpec(JarvisLiveProtocol.TOOL_SEND_TO_AGY, listOf("prompt", "mode?"), "Dispatched turn status", 15_000L, "Failed to dispatch prompt to agy", requiresConfirmation = false, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_STOP_ACTIVE_TURN, emptyList(), "Stop confirmation", 5_000L, "Failed to stop active turn", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_GET_APP_STATUS, emptyList(), "Screen, mode, turn, account, repo, branch, quota", 5_000L, "Unable to read app status", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_LIST_SAVED_ACCOUNTS, emptyList(), "Saved Auth Vault account labels", 5_000L, "Unable to list saved accounts", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT, listOf("account_query"), "Switched account confirmation", 10_000L, "Cannot switch account right now", requiresConfirmation = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_OPEN_SCREEN, listOf("screen"), "Navigated screen name", 3_000L, "Unknown screen target", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_REMEMBER_MEMORY, listOf("content", "category?", "importance?"), "Saved SQLite memory ID", 5_000L, "Memory rejected (empty or secret)", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_RECALL_MEMORY, listOf("query"), "Project-scoped memory matches", 5_000L, "Memory recall failed", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_FORGET_MEMORY, listOf("query"), "Removed memory entry", 5_000L, "No matching memory found", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_READ_TERMINAL_TAIL, emptyList(), "Last 40 ANSI-stripped redacted terminal lines", 5_000L, "No active terminal session", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_GET_GIT_STATUS_AND_DIFF, listOf("path?"), "Branch, file statuses, redacted diff", 20_000L, "Not a Git repository or diff failed", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_READ_ACTIVE_FILE, emptyList(), "Open editor path and bounded redacted content", 5_000L, "No file open in editor", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_RUN_BUILD_CHECK, emptyList(), "Live build/CI run status and APK count", 10_000L, "Build check unavailable", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_TRIGGER_CI, listOf("reason"), "CI trigger or rerun status", 20_000L, "CI trigger denied or failed", requiresConfirmation = true, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_START_PROJECT_DISCOVERY, listOf("name?", "type?", "style?", "features?"), "Missing questions or generated plan", 5_000L, "Failed to update project discovery", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN, listOf("plan_id"), "Started task ID and pipeline status", 15_000L, "Plan must be approved on-screen and by voice first", requiresConfirmation = true, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_GET_DIRECTOR_STATUS, emptyList(), "Phase, pipeline, steps, task ID", 5_000L, "No active director plan", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_STEER_ACTIVE_TURN, listOf("instruction"), "Cancel-and-resume confirmation keeping completed work", 15_000L, "No active turn to steer", requiresConfirmation = false, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_DISPATCH_PARALLEL_SUBAGENTS, listOf("tasks_csv"), "Worker count and isolated worktree assignments", 15_000L, "Invalid or empty subagent task list", requiresConfirmation = false, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_REQUEST_MASTER_PROMPT_SHEET, listOf("note?"), "Opens root Master Prompt bottom sheet", 3_000L, "Unable to open Master Prompt sheet", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_NARRATE_GIT_DIFF, listOf("path?"), "Changed files, +/- counts, and risky lines", 20_000L, "Git diff unavailable", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_READ_BUILD_OR_CRASH_LOG, emptyList(), "Exact error line and plain-language fix", 5_000L, "No build or crash log available", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_REVIEW_PR_DIFF, emptyList(), "Short PR diff narration", 20_000L, "PR diff unavailable", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_MERGE_PR, listOf("target"), "Merge request (on-screen tap required)", 20_000L, "Merge requires on-screen approval", requiresConfirmation = true, isLongRunning = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_BROWSER_CONTROL, listOf("action", "url?"), "Browser state or action result", 15_000L, "Browser action failed", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_LIST_MCP_TOOLS, emptyList(), "Connected stdio MCP plugins summary", 5_000L, "Unable to list MCP tools", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_COMPARE_ACCOUNTS_QUOTA, emptyList(), "Saved accounts and quota comparison", 5_000L, "No saved accounts found", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_VERIFY_AND_INSTALL_APK, listOf("apk_path?"), "APK SHA-256/cert verification and system install dialog", 15_000L, "APK verification or install failed", requiresConfirmation = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_DELETE_APK_ARTIFACT, listOf("apk_path"), "Deletion status inside allowed folders", 5_000L, "APK delete refused or failed", requiresConfirmation = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_LIST_INSTALLED_APPS, emptyList(), "Launcher-visible installed apps list", 5_000L, "Unable to list installed apps", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_GET_APP_INFO, listOf("app_query"), "Package name and version", 5_000L, "App not visible", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_LAUNCH_APP, listOf("app_query"), "Launch status", 5_000L, "Unable to launch app", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_UNINSTALL_APP, listOf("app_query"), "System uninstall dialog opened", 5_000L, "Unable to open uninstall dialog", requiresConfirmation = true),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_GET_SYSTEM_STATS, emptyList(), "Direct native Android device info, battery, charging, voltage, thermal, storage, RAM, swap & loadavg (never delegated)", 5_000L, "Unable to read system stats", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY, listOf("action"), "Direct native Android hardware gateway (time, network, torch, volume, mute/vibrate, brightness, wifi/bt/dnd, settings panel, audio routing)", 5_000L, "Unable to run device control action", requiresConfirmation = false),
        JarvisToolSpec(JarvisLiveProtocol.TOOL_RESOLVE_PENDING_CONFIRMATION, listOf("decision"), "Executes or cancels the exact pending action based on natural user intent", 15_000L, "No active pending confirmation", requiresConfirmation = false)
    )

    fun specFor(toolName: String): JarvisToolSpec? =
        ALL_SPECS.firstOrNull { it.name == toolName }

    /**
     * Long tools run NON_BLOCKING only when the model supports async function calling.
     * Otherwise callers return a task ID immediately and report progress via alert queue events.
     */
    fun supportsAsyncNonBlocking(model: JarvisLiveModel): Boolean =
        model in setOf(
            JarvisLiveModel.GEMINI_LIVE_1,
            JarvisLiveModel.GEMINI_LIVE_DUPLEX_1,
            JarvisLiveModel.GEMINI_4_LIVE,
            JarvisLiveModel.GEMINI_3_8_LIVE,
            JarvisLiveModel.GEMINI_3_1_FLASH_LIVE
        )
}

/**
 * Pure JVM Autonomous Project Director engine (Phase 2).
 * Handles 4-question discovery, 3 pipelines (Android, Web, Backend/API/Bot),
 * single plan-start approval, safe cancel+resume steering, RAM-aware parallel subagents,
 * and lossless persistence across app restarts.
 */
object JarvisDirectorEngine {
    const val LOW_RAM_THRESHOLD_MB = 4_608L // ~4 GB physical RAM devices (Android reports ~3.6–4.0 GB usable)
    const val MAX_WORKERS_4GB = 2
    const val MAX_WORKERS_LARGE = 3

    fun maxWorkersForRamMb(totalRamMb: Long): Int =
        if (totalRamMb <= LOW_RAM_THRESHOLD_MB) MAX_WORKERS_4GB else MAX_WORKERS_LARGE

    fun slugify(raw: String): String =
        raw.trim().lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "-")
            .trim('-')
            .take(28)
            .ifBlank { "project" }

    fun createPlan(brief: JarvisDiscoveryBrief, nowMs: Long = System.currentTimeMillis()): JarvisProjectPlan {
        val pipeline = brief.pipeline
        val steps = when (pipeline) {
            JarvisProjectPipeline.ANDROID -> listOf(
                JarvisDirectorStep("s1", "Scaffold Kotlin/Compose app", "Project compiles cleanly with Material3 theme"),
                JarvisDirectorStep("s2", "Implement core features", "Key features built: ${brief.keyFeatures.ifBlank { "MVP" }}"),
                JarvisDirectorStep("s3", "Add unit tests & GitHub push", "Unit tests added and pushed to GitHub repo"),
                JarvisDirectorStep("s4", "Run CI APK build & verify", "CI GREEN, APK downloaded, SHA-256 & cert verified"),
                JarvisDirectorStep("s5", "Confirm-gated install", "User confirms before FileProvider installer launches")
            )
            JarvisProjectPipeline.WEB -> listOf(
                JarvisDirectorStep("s1", "Scaffold HTML/React project", "Clean responsive entry and assets created"),
                JarvisDirectorStep("s2", "Build UI & features", "Style (${brief.style.ifBlank { "modern" }}) & features ready"),
                JarvisDirectorStep("s3", "Verify in-app WebPreview", "Zero JS console errors in CodeGram Preview"),
                JarvisDirectorStep("s4", "Commit & push repo", "All checks pass and branch pushed cleanly"),
                JarvisDirectorStep("s5", "Optional confirmed deploy", "Only deploy after explicit on-screen confirmation")
            )
            JarvisProjectPipeline.BACKEND -> listOf(
                JarvisDirectorStep("s1", "Scaffold Node/Python service", "Entrypoint, config, and README created"),
                JarvisDirectorStep("s2", "Implement endpoints / bot logic", "Requested features implemented cleanly with zero secrets"),
                JarvisDirectorStep("s3", "Write & pass tests", "Automated tests pass with redacted error handling"),
                JarvisDirectorStep("s4", "Commit & push repo", "Clean git history pushed to remote"),
                JarvisDirectorStep("s5", "Write deploy guide", "Clear deployment & env-var guide delivered")
            )
        }
        return JarvisProjectPlan(
            planId = "plan_${UUID.randomUUID().toString().take(8)}",
            brief = brief,
            pipeline = pipeline,
            phase = if (brief.isComplete) JarvisDirectorPhase.AWAITING_PLAN_APPROVAL else JarvisDirectorPhase.DISCOVERY,
            steps = steps,
            statusMessage = if (brief.isComplete) {
                "Plan ready. Approve on-screen and say confirm to start."
            } else {
                brief.missingQuestions().first()
            },
            createdAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }

    fun buildAgyExecutionPrompt(plan: JarvisProjectPlan): String {
        val b = plan.brief
        val stepLines = plan.steps.mapIndexed { idx, s ->
            "${idx + 1}. ${s.title} — Acceptance: ${s.acceptanceCriteria}"
        }.joinToString("\n")
        return buildString {
            appendLine("[JARVIS APPROVED PROJECT PLAN: ${plan.planId}]")
            appendLine("Project: ${b.projectName}")
            appendLine("Pipeline: ${plan.pipeline.label} (${plan.pipeline.stackSummary})")
            appendLine("Style: ${b.style}")
            appendLine("Key Features: ${b.keyFeatures}")
            appendLine()
            appendLine("Steps:")
            appendLine(stepLines)
            appendLine()
            appendLine("Autonomous execution rules:")
            appendLine("- Proceed through build, tests, fixes, and CI without stopping for routine steps.")
            appendLine("- Respect the active CodeGram Permission Mode at all times (never bypass Ask mode).")
            appendLine("- NEVER perform merge, deploy, delete, uninstall, force-push, or APK install without explicit user confirmation.")
            appendLine("- Never delete or skip tests to pass CI. Never commit secrets.")
        }.trim()
    }

    /**
     * Since `agy 1.6.5` does not accept mid-turn stdin during an active `session/prompt`,
     * steering cancels safely and resumes with this prompt preserving completed work.
     */
    fun buildSteeringPrompt(plan: JarvisProjectPlan?, instruction: String): String {
        val clean = instruction.trim()
        val projectLine = plan?.let { "Active project: ${it.brief.projectName} (${it.pipeline.label}).\n" }.orEmpty()
        return buildString {
            appendLine("[VOICE STEERING UPDATE — KEEP COMPLETED WORK]")
            append(projectLine)
            appendLine("The previous running turn was safely cancelled to redirect the task.")
            appendLine("Keep all already-completed edits and passing files intact — do NOT revert or restart from scratch.")
            appendLine("Apply this updated user direction now:")
            appendLine(clean)
        }.trim()
    }

    fun assignParallelSubagents(
        rawTasks: List<String>,
        totalRamMb: Long,
        projectSlug: String
    ): List<JarvisSubagentAssignment> {
        val cap = maxWorkersForRamMb(totalRamMb)
        val cleanSlug = slugify(projectSlug)
        return rawTasks
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(cap)
            .mapIndexed { idx, task ->
                val num = idx + 1
                JarvisSubagentAssignment(
                    workerIndex = num,
                    taskTitle = task.take(120),
                    worktreeBranch = "wt/$cleanSlug-w$num",
                    ownedPathScope = "worker-$num-isolated"
                )
            }
    }

    fun buildParallelSubagentsPrompt(
        assignments: List<JarvisSubagentAssignment>,
        plan: JarvisProjectPlan?
    ): String {
        val projectName = plan?.brief?.projectName?.ifBlank { "current project" } ?: "current project"
        val workerLines = assignments.joinToString("\n") { a ->
            "- Worker ${a.workerIndex}: ${a.taskTitle} (branch/worktree: ${a.worktreeBranch}, non-overlapping scope: ${a.ownedPathScope})"
        }
        return buildString {
            appendLine("[DISPATCH ${assignments.size} PARALLEL SUBAGENTS FOR $projectName]")
            appendLine("Use invoke_subagent in parallel with strictly non-overlapping files (or separate git worktrees):")
            appendLine(workerLines)
            appendLine("Report one concise line per worker completion. Never overwrite another worker's files.")
        }.trim()
    }

    fun serializePlan(plan: JarvisProjectPlan?): String {
        if (plan == null) return ""
        val stepsArr = JSONArray()
        plan.steps.forEach { s ->
            stepsArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("acceptanceCriteria", s.acceptanceCriteria)
                    .put("status", s.status)
            )
        }
        return JSONObject()
            .put("planId", plan.planId)
            .put(
                "brief",
                JSONObject()
                    .put("projectName", plan.brief.projectName)
                    .put("projectTypeRaw", plan.brief.projectTypeRaw)
                    .put("style", plan.brief.style)
                    .put("keyFeatures", plan.brief.keyFeatures)
            )
            .put("pipeline", plan.pipeline.id)
            .put("phase", plan.phase.id)
            .put("steps", stepsArr)
            .put("currentStepIndex", plan.currentStepIndex)
            .put("spokenApproved", plan.spokenApproved)
            .put("onScreenApproved", plan.onScreenApproved)
            .put("activeTaskId", plan.activeTaskId)
            .put("conversationId", plan.conversationId)
            .put("steerHistory", JSONArray(plan.steerHistory.takeLast(12)))
            .put("assignedWorkers", plan.assignedWorkers)
            .put("statusMessage", plan.statusMessage)
            .put("createdAtMs", plan.createdAtMs)
            .put("approvedAtMs", plan.approvedAtMs)
            .put("updatedAtMs", plan.updatedAtMs)
            .toString()
    }

    fun deserializePlan(rawJson: String): JarvisProjectPlan? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val bObj = obj.optJSONObject("brief") ?: JSONObject()
            val brief = JarvisDiscoveryBrief(
                projectName = bObj.optString("projectName", ""),
                projectTypeRaw = bObj.optString("projectTypeRaw", ""),
                style = bObj.optString("style", ""),
                keyFeatures = bObj.optString("keyFeatures", "")
            )
            val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
            val steps = mutableListOf<JarvisDirectorStep>()
            for (i in 0 until stepsArr.length()) {
                val s = stepsArr.optJSONObject(i) ?: continue
                steps += JarvisDirectorStep(
                    id = s.optString("id", "s${i + 1}"),
                    title = s.optString("title", ""),
                    acceptanceCriteria = s.optString("acceptanceCriteria", ""),
                    status = s.optString("status", "pending")
                )
            }
            val steerArr = obj.optJSONArray("steerHistory") ?: JSONArray()
            val steers = (0 until steerArr.length()).mapNotNull { steerArr.optString(it).takeIf(String::isNotBlank) }
            JarvisProjectPlan(
                planId = obj.optString("planId", ""),
                brief = brief,
                pipeline = JarvisProjectPipeline.fromQuery(obj.optString("pipeline")),
                phase = JarvisDirectorPhase.fromId(obj.optString("phase")),
                steps = steps,
                currentStepIndex = obj.optInt("currentStepIndex", 0),
                spokenApproved = obj.optBoolean("spokenApproved", false),
                onScreenApproved = obj.optBoolean("onScreenApproved", false),
                activeTaskId = obj.optString("activeTaskId", ""),
                conversationId = obj.optString("conversationId", ""),
                steerHistory = steers,
                assignedWorkers = obj.optInt("assignedWorkers", 0),
                statusMessage = obj.optString("statusMessage", ""),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                approvedAtMs = obj.optLong("approvedAtMs", 0L),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            ).takeIf { it.planId.isNotBlank() }
        }.getOrNull()
    }
}
