package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

data class PlanCardSummary(
    val steps: List<TaskChecklistItem>,
    val doneCount: Int,
    val totalCount: Int,
    val currentStepIndex: Int,
    val currentStepLabel: String,
    val progressFraction: Float,
    val allDone: Boolean,
    val hasActive: Boolean,
    val hasFailed: Boolean,
    val hasStopped: Boolean
) {
    val countLabel: String
        get() = if (allDone) "$totalCount/$totalCount steps" else "$doneCount/$totalCount steps"
}

/**
 * Pure Kotlin state & persistence logic for the input-bar plan checklist card.
 * Reuses [TaskChecklistItem] and [PlanStepRecord] with no fixed step cap.
 */
object InputBarPlanCardLogic {
    const val MAX_PERSISTED_CHATS = 30

    fun summarize(items: List<TaskChecklistItem>): PlanCardSummary? {
        if (items.isEmpty()) return null
        val total = items.size
        val done = items.count { it.done }
        val allDone = done == total
        val hasActive = items.any { it.active && !it.done && !it.failed && !it.stopped }
        val hasFailed = items.any { it.failed }
        val hasStopped = items.any { it.stopped }

        val currentIdx = when {
            items.any { it.active && !it.done } -> items.indexOfFirst { it.active && !it.done }
            items.any { it.failed } -> items.indexOfFirst { it.failed }
            items.any { it.stopped } -> items.indexOfFirst { it.stopped }
            items.any { !it.done } -> items.indexOfFirst { !it.done }
            else -> items.lastIndex
        }.coerceIn(0, items.lastIndex)

        val currentLabel = items[currentIdx].label.trim().ifBlank {
            if (allDone) "All steps complete" else "Step ${currentIdx + 1}"
        }
        val fraction = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

        return PlanCardSummary(
            steps = items,
            doneCount = done,
            totalCount = total,
            currentStepIndex = currentIdx,
            currentStepLabel = currentLabel,
            progressFraction = fraction,
            allDone = allDone,
            hasActive = hasActive,
            hasFailed = hasFailed,
            hasStopped = hasStopped
        )
    }

    fun finalizeForStopped(items: List<TaskChecklistItem>): List<TaskChecklistItem> =
        items.map { item ->
            if (item.active && !item.done && !item.failed) {
                item.copy(active = false, stopped = true)
            } else {
                item
            }
        }

    fun finalizeForFailed(items: List<TaskChecklistItem>): List<TaskChecklistItem> =
        items.map { item ->
            if (item.active && !item.done) {
                item.copy(active = false, failed = true, stopped = false)
            } else {
                item
            }
        }

    /** After an app restart or process death, never leave a dead turn showing an active step. */
    fun finalizeDeadTurnAfterRestart(items: List<TaskChecklistItem>): List<TaskChecklistItem> =
        finalizeForStopped(items)

    /**
     * Determines whether a step row should display the live spinning sapphire ring.
     * Handles both explicit `in_progress` steps and running turns where the agent
     * momentarily leaves remaining steps as `pending` between updates.
     * Never returns true when the turn is idle, stopped, failed, or restored after restart.
     */
    fun isRowVisuallyActive(
        item: TaskChecklistItem,
        isCurrent: Boolean,
        summary: PlanCardSummary,
        isRunning: Boolean
    ): Boolean {
        if (item.done || item.failed || item.stopped) return false
        if (item.active) return true
        return isRunning &&
            isCurrent &&
            !summary.hasActive &&
            !summary.hasFailed &&
            !summary.hasStopped
    }

    fun fromPlanStepRecords(
        records: List<PlanStepRecord>,
        finalizeDeadTurn: Boolean
    ): List<TaskChecklistItem> {
        val mapped = records.mapIndexed { idx, rec ->
            TaskChecklistItem(
                id = rec.id.ifBlank { "step-$idx" },
                label = rec.title.trim(),
                done = rec.status == PlanStepStatus.COMPLETED,
                active = rec.status == PlanStepStatus.IN_PROGRESS,
                failed = rec.status == PlanStepStatus.FAILED,
                stopped = rec.status == PlanStepStatus.STOPPED
            )
        }
        return if (finalizeDeadTurn) finalizeDeadTurnAfterRestart(mapped) else mapped
    }

    fun extractLatestPlanForChat(
        trees: Map<String, TaskExecutionTreeState>,
        finalizeDeadTurn: Boolean
    ): List<TaskChecklistItem> {
        val latest = trees.values
            .filter { it.planSteps.isNotEmpty() }
            .maxByOrNull { it.finishedAtMs ?: it.startedAtMs }
            ?: return emptyList()
        return fromPlanStepRecords(latest.planSteps, finalizeDeadTurn = finalizeDeadTurn)
    }

    /**
     * Single source of truth for rehydrating the Input-Bar Plan Card (`X/Y steps`)
     * on cold start, swipe-away reopen, or thread switch.
     */
    fun restorePlanForChat(
        rawSavedPlansJson: String,
        chatId: String?,
        trees: Map<String, TaskExecutionTreeState>,
        finalizeDeadTurn: Boolean
    ): List<TaskChecklistItem> {
        val cleanId = chatId?.trim().orEmpty()
        if (cleanId.isNotEmpty()) {
            val saved = decodePlansByChat(rawSavedPlansJson)[cleanId]
            if (!saved.isNullOrEmpty()) {
                return if (finalizeDeadTurn) finalizeDeadTurnAfterRestart(saved) else saved
            }
        }
        return if (trees.isNotEmpty()) {
            extractLatestPlanForChat(trees, finalizeDeadTurn = finalizeDeadTurn)
        } else {
            emptyList()
        }
    }

    fun encodePlansByChat(map: Map<String, List<TaskChecklistItem>>): String {
        val root = JSONObject()
        val entries = map.entries
            .filter { it.key.isNotBlank() && it.value.isNotEmpty() }
            .toList()
            .takeLast(MAX_PERSISTED_CHATS)
        entries.forEach { (chatId, items) ->
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("label", item.label)
                        .put("done", item.done)
                        .put("active", item.active)
                        .put("failed", item.failed)
                        .put("stopped", item.stopped)
                )
            }
            root.put(chatId, arr)
        }
        return root.toString()
    }

    fun decodePlansByChat(rawJson: String): MutableMap<String, List<TaskChecklistItem>> {
        val out = linkedMapOf<String, List<TaskChecklistItem>>()
        if (rawJson.isBlank()) return out
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val chatId = keys.next()?.trim().orEmpty()
                if (chatId.isEmpty()) continue
                val arr = root.optJSONArray(chatId) ?: continue
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val label = o.optString("label", "").trim()
                        if (label.isEmpty()) continue
                        add(
                            TaskChecklistItem(
                                id = o.optString("id", "step-$i").ifBlank { "step-$i" },
                                label = label,
                                done = o.optBoolean("done", false),
                                active = o.optBoolean("active", false),
                                failed = o.optBoolean("failed", false),
                                stopped = o.optBoolean("stopped", false)
                            )
                        )
                    }
                }
                if (items.isNotEmpty()) {
                    out[chatId] = items
                }
            }
        }
        return out
    }
}
