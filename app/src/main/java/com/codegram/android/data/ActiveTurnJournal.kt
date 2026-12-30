package com.codegram.android.data

import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class ActiveTurnStatus(val id: String) {
    RUNNING("running"),
    COMPLETED("completed"),
    FAILED("failed"),
    STOPPED("stopped"),
    PAUSED_BY_SYSTEM("paused_by_system");

    companion object {
        fun fromId(raw: String?): ActiveTurnStatus =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PAUSED_BY_SYSTEM
    }
}

enum class TurnRecoveryOutcome {
    REATTACH_LIVE,
    SYNC_FINAL,
    MARK_PAUSED_BY_SYSTEM,
    NONE
}

data class ActiveTurnRecord(
    val chatId: String,
    val threadTitle: String,
    val turnStartedAtMs: Long,
    val pid: Long,
    val status: ActiveTurnStatus,
    val latestStatusLabel: String,
    val logFilePath: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

object WorkspaceServicePolicy {
    /**
     * Active builds, PRoot PTY sessions, and streaming turns must survive Recents swipe-away.
     */
    fun shouldKillOnTaskRemoved(hasActiveTurn: Boolean): Boolean = !hasActiveTurn
}

/**
 * Pure JVM atomic disk journal & cold-start recovery logic for active `agy` turns.
 * Never leaves a dead OS-killed turn displaying an infinite spinner.
 */
object ActiveTurnJournalLogic {
    const val PAUSED_BY_SYSTEM_LABEL = "Paused by system (tap to resume)"

    fun encode(record: ActiveTurnRecord): String = JSONObject()
        .put("chatId", record.chatId)
        .put("threadTitle", record.threadTitle.take(120))
        .put("turnStartedAtMs", record.turnStartedAtMs)
        .put("pid", record.pid)
        .put("status", record.status.id)
        .put("latestStatusLabel", record.latestStatusLabel.take(200))
        .put("logFilePath", record.logFilePath.take(400))
        .put("updatedAtMs", record.updatedAtMs)
        .toString()

    fun decode(rawJson: String): ActiveTurnRecord? = runCatching {
        if (rawJson.isBlank()) return null
        val o = JSONObject(rawJson)
        val chatId = o.optString("chatId", "").trim()
        if (chatId.isEmpty()) return null
        ActiveTurnRecord(
            chatId = chatId,
            threadTitle = o.optString("threadTitle", "").trim(),
            turnStartedAtMs = o.optLong("turnStartedAtMs", 0L),
            pid = o.optLong("pid", 0L),
            status = ActiveTurnStatus.fromId(o.optString("status")),
            latestStatusLabel = o.optString("latestStatusLabel", "").trim(),
            logFilePath = o.optString("logFilePath", "").trim(),
            updatedAtMs = o.optLong("updatedAtMs", 0L)
        )
    }.getOrNull()

    fun writeAtomically(targetFile: File, record: ActiveTurnRecord): Boolean = runCatching {
        targetFile.parentFile?.mkdirs()
        val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
        tmp.writeText(encode(record))
        if (!tmp.renameTo(targetFile)) {
            targetFile.writeText(encode(record))
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun readFromFile(targetFile: File): ActiveTurnRecord? = runCatching {
        if (!targetFile.exists() || !targetFile.isFile) return null
        decode(targetFile.readText())
    }.getOrNull()

    fun isPidAlive(pid: Long): Boolean {
        if (pid <= 0L) return false
        return runCatching {
            val statFile = File("/proc/$pid/stat")
            if (!statFile.exists()) return false
            val txt = statFile.readText()
            // Check process state after last ')' — zombie ('Z') counts as dead
            val rparen = txt.lastIndexOf(')')
            if (rparen <= 0 || rparen + 2 >= txt.length) return true
            val stateChar = txt[rparen + 2].uppercaseChar()
            stateChar != 'Z' && stateChar != 'X'
        }.getOrDefault(false)
    }

    fun evaluateRecovery(
        record: ActiveTurnRecord?,
        isPidAlive: Boolean,
        hasLiveHandle: Boolean,
        hasCompletedAssistantInDb: Boolean
    ): TurnRecoveryOutcome {
        if (record == null) return TurnRecoveryOutcome.NONE
        if (hasLiveHandle) return TurnRecoveryOutcome.REATTACH_LIVE
        return when (record.status) {
            ActiveTurnStatus.COMPLETED -> TurnRecoveryOutcome.SYNC_FINAL
            ActiveTurnStatus.RUNNING -> when {
                isPidAlive -> TurnRecoveryOutcome.REATTACH_LIVE
                hasCompletedAssistantInDb -> TurnRecoveryOutcome.SYNC_FINAL
                else -> TurnRecoveryOutcome.MARK_PAUSED_BY_SYSTEM
            }
            ActiveTurnStatus.PAUSED_BY_SYSTEM -> TurnRecoveryOutcome.MARK_PAUSED_BY_SYSTEM
            ActiveTurnStatus.FAILED, ActiveTurnStatus.STOPPED -> TurnRecoveryOutcome.SYNC_FINAL
        }
    }

    fun formatNotificationDetail(statusLabel: String, wakeLockHeld: Boolean): String {
        val clean = statusLabel.trim()
        return if (clean.isNotEmpty()) clean.take(120) else if (wakeLockHeld) "WakeLock: ON" else "WakeLock: OFF"
    }

    fun normalizeStatusLabel(raw: String): String =
        raw.trim().replace(Regex("""\s+"""), " ").take(160)
}
