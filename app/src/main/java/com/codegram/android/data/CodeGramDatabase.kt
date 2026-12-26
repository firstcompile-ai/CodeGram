package com.codegram.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class CodeGramDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    companion object {
        const val DB_NAME = "codegram.db"
        const val DB_VERSION = 1

        private const val TABLE_CONVERSATIONS = "conversations"
        private const val TABLE_MESSAGES = "messages"
        private const val TABLE_INSTALLED_AGENTS = "installed_agents"
        private const val TABLE_APPROVAL_RULES = "approval_rules"
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CONVERSATIONS (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                agent_id TEXT NOT NULL,
                workspace_path TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                archived INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MESSAGES (
                id TEXT PRIMARY KEY NOT NULL,
                conversation_id TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                tool_steps_json TEXT NOT NULL DEFAULT '[]',
                diffs_json TEXT NOT NULL DEFAULT '[]',
                shadow_git_ref TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(conversation_id) REFERENCES $TABLE_CONVERSATIONS(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_INSTALLED_AGENTS (
                agent_id TEXT PRIMARY KEY NOT NULL,
                version TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 0,
                auth_status TEXT NOT NULL DEFAULT 'signed_out',
                installed_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_APPROVAL_RULES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pattern TEXT NOT NULL,
                scope TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_conv ON $TABLE_MESSAGES(conversation_id, created_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_convs_updated ON $TABLE_CONVERSATIONS(pinned DESC, updated_at DESC)")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // Non-destructive column upgrade for existing installs.
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        }
    }

    // --- Conversations ---

    fun upsertConversation(conv: Conversation) {
        val values = ContentValues().apply {
            put("id", conv.id)
            put("title", conv.title)
            put("agent_id", conv.agentId.id)
            put("workspace_path", conv.workspacePath)
            put("pinned", if (conv.pinned) 1 else 0)
            put("archived", if (conv.archived) 1 else 0)
            put("created_at", conv.createdAt)
            put("updated_at", conv.updatedAt)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_CONVERSATIONS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun renameConversation(id: String, newTitle: String) {
        val values = ContentValues().apply {
            put("title", newTitle.trim())
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE_CONVERSATIONS, values, "id = ?", arrayOf(id))
    }

    fun setConversationPinned(id: String, pinned: Boolean) {
        writableDatabase.update(
            TABLE_CONVERSATIONS,
            ContentValues().apply { put("pinned", if (pinned) 1 else 0) },
            "id = ?",
            arrayOf(id)
        )
    }

    fun setConversationArchived(id: String, archived: Boolean) {
        writableDatabase.update(
            TABLE_CONVERSATIONS,
            ContentValues().apply { put("archived", if (archived) 1 else 0) },
            "id = ?",
            arrayOf(id)
        )
    }

    fun listConversations(searchQuery: String = ""): List<Conversation> {
        val result = mutableListOf<Conversation>()
        val trimmed = searchQuery.trim()
        val cursor = if (trimmed.isEmpty()) {
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at " +
                    "FROM $TABLE_CONVERSATIONS ORDER BY pinned DESC, updated_at DESC LIMIT 100",
                null
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at " +
                    "FROM $TABLE_CONVERSATIONS WHERE title LIKE ? OR agent_id LIKE ? " +
                    "ORDER BY pinned DESC, updated_at DESC LIMIT 100",
                arrayOf(like, like)
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                result += Conversation(
                    id = c.getString(0),
                    title = c.getString(1),
                    agentId = AgentId.fromId(c.getString(2)),
                    workspacePath = c.getString(3),
                    pinned = c.getInt(4) == 1,
                    archived = c.getInt(5) == 1,
                    createdAt = c.getLong(6),
                    updatedAt = c.getLong(7)
                )
            }
        }
        return result
    }

    fun deleteConversation(id: String) {
        writableDatabase.delete(TABLE_CONVERSATIONS, "id = ?", arrayOf(id))
    }

    fun deleteMessage(id: String) {
        writableDatabase.delete(TABLE_MESSAGES, "id = ?", arrayOf(id))
    }

    fun countConversations(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_CONVERSATIONS", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun listConversationsPage(searchQuery: String = "", limit: Int = 50, offset: Int = 0): List<Conversation> {
        val result = mutableListOf<Conversation>()
        val trimmed = searchQuery.trim()
        val cursor = if (trimmed.isEmpty()) {
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at " +
                    "FROM $TABLE_CONVERSATIONS ORDER BY pinned DESC, updated_at DESC LIMIT ? OFFSET ?",
                arrayOf(limit.toString(), offset.toString())
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at " +
                    "FROM $TABLE_CONVERSATIONS WHERE title LIKE ? OR agent_id LIKE ? " +
                    "ORDER BY pinned DESC, updated_at DESC LIMIT ? OFFSET ?",
                arrayOf(like, like, limit.toString(), offset.toString())
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                result += Conversation(
                    id = c.getString(0),
                    title = c.getString(1),
                    agentId = AgentId.fromId(c.getString(2)),
                    workspacePath = c.getString(3),
                    pinned = c.getInt(4) == 1,
                    archived = c.getInt(5) == 1,
                    createdAt = c.getLong(6),
                    updatedAt = c.getLong(7)
                )
            }
        }
        return result
    }

    fun listMessagesPage(conversationId: String, limit: Int = 60, offset: Int = 0): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, conversation_id, role, content, tool_steps_json, diffs_json, shadow_git_ref, created_at " +
                "FROM $TABLE_MESSAGES WHERE conversation_id = ? ORDER BY created_at ASC LIMIT ? OFFSET ?",
            arrayOf(conversationId, limit.toString(), offset.toString())
        ).use { c ->
            while (c.moveToNext()) {
                result += ChatMessage(
                    id = c.getString(0),
                    conversationId = c.getString(1),
                    role = c.getString(2),
                    content = c.getString(3),
                    toolSteps = decodeToolSteps(c.getString(4)),
                    diffs = decodeDiffs(c.getString(5)),
                    shadowGitRef = c.getString(6),
                    createdAt = c.getLong(7)
                )
            }
        }
        return result
    }

    fun countTodayUserTurns(dayStartMs: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_MESSAGES WHERE role = 'user' AND created_at >= ?",
            arrayOf(dayStartMs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun sumTodayChars(dayStartMs: Long): Long {
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(LENGTH(content)), 0) FROM $TABLE_MESSAGES WHERE created_at >= ?",
            arrayOf(dayStartMs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    // --- Messages ---

    fun upsertMessage(msg: ChatMessage) {
        val values = ContentValues().apply {
            put("id", msg.id)
            put("conversation_id", msg.conversationId)
            put("role", msg.role)
            put("content", msg.content)
            put("tool_steps_json", encodeToolSteps(msg.toolSteps))
            put("diffs_json", encodeDiffs(msg.diffs))
            put("shadow_git_ref", msg.shadowGitRef)
            put("created_at", msg.createdAt)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_MESSAGES,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun listMessages(conversationId: String): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, conversation_id, role, content, tool_steps_json, diffs_json, shadow_git_ref, created_at " +
                "FROM $TABLE_MESSAGES WHERE conversation_id = ? ORDER BY created_at ASC",
            arrayOf(conversationId)
        ).use { c ->
            while (c.moveToNext()) {
                result += ChatMessage(
                    id = c.getString(0),
                    conversationId = c.getString(1),
                    role = c.getString(2),
                    content = c.getString(3),
                    toolSteps = decodeToolSteps(c.getString(4)),
                    diffs = decodeDiffs(c.getString(5)),
                    shadowGitRef = c.getString(6),
                    createdAt = c.getLong(7)
                )
            }
        }
        return result
    }

    // --- Installed Agents ---

    fun upsertInstalledAgent(agent: InstalledAgent) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (agent.isActive) {
                val clearValues = ContentValues().apply { put("is_active", 0) }
                db.update(TABLE_INSTALLED_AGENTS, clearValues, null, null)
            }
            val values = ContentValues().apply {
                put("agent_id", agent.agentId.id)
                put("version", agent.version)
                put("is_active", if (agent.isActive) 1 else 0)
                put("auth_status", agent.authStatus.value)
                put("installed_at", agent.installedAt)
            }
            db.insertWithOnConflict(
                TABLE_INSTALLED_AGENTS,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setActiveAgent(agentId: AgentId) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.update(TABLE_INSTALLED_AGENTS, ContentValues().apply { put("is_active", 0) }, null, null)
            db.update(
                TABLE_INSTALLED_AGENTS,
                ContentValues().apply { put("is_active", 1) },
                "agent_id = ?",
                arrayOf(agentId.id)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateAgentAuthStatus(agentId: AgentId, status: AuthStatus) {
        writableDatabase.update(
            TABLE_INSTALLED_AGENTS,
            ContentValues().apply { put("auth_status", status.value) },
            "agent_id = ?",
            arrayOf(agentId.id)
        )
    }

    fun deleteInstalledAgent(agentId: AgentId) {
        writableDatabase.delete(TABLE_INSTALLED_AGENTS, "agent_id = ?", arrayOf(agentId.id))
    }

    fun listInstalledAgents(): List<InstalledAgent> {
        val list = mutableListOf<InstalledAgent>()
        readableDatabase.rawQuery(
            "SELECT agent_id, version, is_active, auth_status, installed_at FROM $TABLE_INSTALLED_AGENTS ORDER BY installed_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += InstalledAgent(
                    agentId = AgentId.fromId(c.getString(0)),
                    version = c.getString(1),
                    isActive = c.getInt(2) == 1,
                    authStatus = AuthStatus.fromValue(c.getString(3)),
                    installedAt = c.getLong(4)
                )
            }
        }
        return list
    }

    // --- Approval Rules ---

    fun addApprovalRule(pattern: String, scope: String): Long {
        val values = ContentValues().apply {
            put("pattern", pattern)
            put("scope", scope)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert(TABLE_APPROVAL_RULES, null, values)
    }

    fun listApprovalRules(): List<ApprovalRule> {
        val list = mutableListOf<ApprovalRule>()
        readableDatabase.rawQuery(
            "SELECT id, pattern, scope, created_at FROM $TABLE_APPROVAL_RULES ORDER BY created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list += ApprovalRule(
                    id = c.getLong(0),
                    pattern = c.getString(1),
                    scope = c.getString(2),
                    createdAt = c.getLong(3)
                )
            }
        }
        return list
    }

    fun deleteApprovalRule(id: Long) {
        writableDatabase.delete(TABLE_APPROVAL_RULES, "id = ?", arrayOf(id.toString()))
    }

    private fun encodeToolSteps(steps: List<ToolStep>): String {
        val arr = JSONArray()
        for (s in steps) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("label", s.label)
                    put("status", s.status.name)
                    put("duration_ms", s.durationMs)
                    if (s.exitCode != null) put("exit_code", s.exitCode)
                    put("added", s.added)
                    put("removed", s.removed)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeToolSteps(json: String): List<ToolStep> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                ToolStep(
                    id = obj.optString("id"),
                    label = obj.optString("label"),
                    status = runCatching { StepStatus.valueOf(obj.optString("status", "DONE")) }
                        .getOrDefault(StepStatus.DONE),
                    durationMs = obj.optLong("duration_ms", 0L),
                    exitCode = if (obj.has("exit_code") && !obj.isNull("exit_code")) obj.optInt("exit_code") else null,
                    added = obj.optInt("added", 0),
                    removed = obj.optInt("removed", 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeDiffs(diffs: List<FileDiff>): String {
        val arr = JSONArray()
        for (d in diffs) {
            arr.put(
                JSONObject().apply {
                    put("file", d.file)
                    put("added", d.added)
                    put("removed", d.removed)
                    put("hunk", d.hunk)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeDiffs(json: String): List<FileDiff> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                FileDiff(
                    file = obj.optString("file"),
                    added = obj.optInt("added", 0),
                    removed = obj.optInt("removed", 0),
                    hunk = obj.optString("hunk")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
