package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin state reducer and persistence logic for live `agy` subagents.
 * Strictly zero fake data; tracks real `invoke_subagent` calls and scoped child tools.
 */
object SubagentTrackingLogic {
    const val MAX_PERSISTED_CHATS = 30

    fun upsert(
        existing: List<SubagentTaskInfo>,
        incoming: SubagentTaskInfo
    ): List<SubagentTaskInfo> {
        if (incoming.id.isBlank() && incoming.childId.isBlank()) return existing
        val idx = existing.indexOfFirst { cur ->
            (incoming.id.isNotBlank() && cur.id == incoming.id) ||
                (incoming.childId.isNotBlank() && (cur.childId == incoming.childId || cur.id == incoming.childId)) ||
                (incoming.id.isNotBlank() && cur.childId.isNotBlank() && cur.childId == incoming.id)
        }
        if (idx < 0) {
            return existing + incoming
        }
        val prev = existing[idx]
        val merged = prev.copy(
            role = if (incoming.role.isNotBlank() && !incoming.role.startsWith("Subagent ")) incoming.role
                else prev.role.ifBlank { incoming.role },
            status = incoming.status,
            summary = incoming.summary.ifBlank { prev.summary },
            typeName = incoming.typeName.ifBlank { prev.typeName },
            promptPreview = incoming.promptPreview.ifBlank { prev.promptPreview },
            toolCount = maxOf(prev.toolCount, incoming.toolCount),
            failedToolCount = maxOf(prev.failedToolCount, incoming.failedToolCount),
            activeTool = if (incoming.status == StepStatus.RUNNING) incoming.activeTool else "",
            lastOutput = incoming.lastOutput.ifBlank { prev.lastOutput },
            childId = incoming.childId.ifBlank { prev.childId },
            startedAtMs = if (prev.startedAtMs > 0L) prev.startedAtMs else incoming.startedAtMs
        )
        return existing.toMutableList().apply { set(idx, merged) }
    }

    fun finalizeForCompleted(items: List<SubagentTaskInfo>): List<SubagentTaskInfo> =
        items.map { item ->
            if (item.status == StepStatus.RUNNING) {
                item.copy(status = StepStatus.DONE, activeTool = "")
            } else {
                item
            }
        }

    fun finalizeForStopped(items: List<SubagentTaskInfo>): List<SubagentTaskInfo> =
        items.map { item ->
            if (item.status == StepStatus.RUNNING) {
                item.copy(status = StepStatus.STOPPED, activeTool = "")
            } else {
                item
            }
        }

    fun finalizeForFailed(items: List<SubagentTaskInfo>): List<SubagentTaskInfo> =
        items.map { item ->
            if (item.status == StepStatus.RUNNING) {
                item.copy(status = StepStatus.ERROR, activeTool = "")
            } else {
                item
            }
        }

    /** Never leave dead subagents spinning after an app restart or process death. */
    fun finalizeDeadTurnAfterRestart(items: List<SubagentTaskInfo>): List<SubagentTaskInfo> =
        finalizeForStopped(items)

    fun activeCount(items: List<SubagentTaskInfo>): Int =
        items.count { it.status == StepStatus.RUNNING }

    fun pillLabel(items: List<SubagentTaskInfo>): String {
        val total = items.size
        val running = activeCount(items)
        return when {
            running == 1 -> "1 subagent running"
            running > 1 -> "$running subagents running"
            total == 1 -> "1 subagent"
            else -> "$total subagents"
        }
    }

    fun statusFromWire(raw: String): StepStatus = when (raw.trim().lowercase()) {
        "done", "completed", "complete", "finished", "success", "succeeded", "ok" -> StepStatus.DONE
        "failed", "error", "errored" -> StepStatus.ERROR
        "stopped", "cancelled", "canceled", "aborted", "skipped" -> StepStatus.STOPPED
        else -> StepStatus.RUNNING
    }

    fun encodeByChat(map: Map<String, List<SubagentTaskInfo>>): String {
        val root = JSONObject()
        val entries = map.entries
            .filter { it.key.isNotBlank() && it.value.isNotEmpty() }
            .toList()
            .takeLast(MAX_PERSISTED_CHATS)
        entries.forEach { (chatId, list) ->
            val arr = JSONArray()
            list.forEach { s ->
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("role", s.role)
                        .put("status", s.status.name)
                        .put("summary", s.summary)
                        .put("type_name", s.typeName)
                        .put("prompt_preview", s.promptPreview)
                        .put("tool_count", s.toolCount)
                        .put("failed_tool_count", s.failedToolCount)
                        .put("active_tool", s.activeTool)
                        .put("last_output", s.lastOutput)
                        .put("child_id", s.childId)
                        .put("started_at_ms", s.startedAtMs)
                )
            }
            root.put(chatId, arr)
        }
        return root.toString()
    }

    fun decodeByChat(rawJson: String): MutableMap<String, List<SubagentTaskInfo>> {
        val out = linkedMapOf<String, List<SubagentTaskInfo>>()
        if (rawJson.isBlank()) return out
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val chatId = keys.next()?.trim().orEmpty()
                if (chatId.isEmpty()) continue
                val arr = root.optJSONArray(chatId) ?: continue
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "").trim()
                        if (id.isEmpty()) continue
                        val statusStr = o.optString("status", StepStatus.STOPPED.name)
                        val parsedStatus = runCatching { StepStatus.valueOf(statusStr) }
                            .getOrElse { statusFromWire(statusStr) }
                        add(
                            SubagentTaskInfo(
                                id = id,
                                role = o.optString("role", "Subagent").ifBlank { "Subagent" },
                                status = parsedStatus,
                                summary = o.optString("summary", ""),
                                typeName = o.optString("type_name", ""),
                                promptPreview = o.optString("prompt_preview", ""),
                                toolCount = o.optInt("tool_count", 0).coerceAtLeast(0),
                                failedToolCount = o.optInt("failed_tool_count", 0).coerceAtLeast(0),
                                activeTool = o.optString("active_tool", ""),
                                lastOutput = o.optString("last_output", ""),
                                childId = o.optString("child_id", ""),
                                startedAtMs = o.optLong("started_at_ms", 0L).coerceAtLeast(0L)
                            )
                        )
                    }
                }
                if (list.isNotEmpty()) {
                    out[chatId] = list
                }
            }
        }
        return out
    }
}
