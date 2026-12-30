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
), BrainStore {
    companion object {
        const val DB_NAME = "codegram.db"
        const val DB_VERSION = 7

        private const val TABLE_CONVERSATIONS = "conversations"
        private const val TABLE_MESSAGES = "messages"
        private const val TABLE_INSTALLED_AGENTS = "installed_agents"
        private const val TABLE_APPROVAL_RULES = "approval_rules"
        private const val TABLE_AGENT_USAGE = "agent_usage"

        fun encodeAttachments(list: List<ChatAttachment>): String {
            val deduped = GeneratedImageExtractor.deduplicateImageAttachments(list)
            val arr = JSONArray()
            for (att in deduped) {
                arr.put(
                    JSONObject().apply {
                        put("id", att.id)
                        put("display_name", att.displayName)
                        put("proot_path", att.guestPath)
                        put("local_file_path", att.hostPath)
                        put("mime_type", att.mimeType)
                        put("size_bytes", att.sizeBytes)
                        put("is_image", att.isImage)
                        put("width", att.width)
                        put("height", att.height)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeAttachments(json: String): List<ChatAttachment> {
            if (json.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                val raw = List(arr.length()) { idx ->
                    val o = arr.getJSONObject(idx)
                    ChatAttachment(
                        id = o.optString("id"),
                        displayName = o.optString("display_name"),
                        guestPath = o.optString("proot_path", o.optString("guest_path")),
                        isImage = o.optBoolean("is_image", false),
                        sizeBytes = o.optLong("size_bytes", 0L),
                        hostPath = o.optString("local_file_path", o.optString("host_path")),
                        mimeType = o.optString("mime_type", ""),
                        width = o.optInt("width", 0),
                        height = o.optInt("height", 0)
                    )
                }
                GeneratedImageExtractor.deduplicateImageAttachments(raw)
            } catch (_: Exception) {
                emptyList()
            }
        }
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
                cli_session_id TEXT NOT NULL DEFAULT '',
                session_mode TEXT NOT NULL DEFAULT 'chat',
                repo_full_name TEXT,
                repo_branch TEXT,
                repo_locked INTEGER NOT NULL DEFAULT 0,
                last_stopped_by_user INTEGER NOT NULL DEFAULT 0,
                cancelled_at_ms INTEGER NOT NULL DEFAULT 0,
                title_user_renamed INTEGER NOT NULL DEFAULT 0,
                browser_enabled INTEGER NOT NULL DEFAULT 0,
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
                attachments_json TEXT NOT NULL DEFAULT '[]',
                pasted_blocks_json TEXT NOT NULL DEFAULT '[]',
                build_milestones_json TEXT NOT NULL DEFAULT '[]',
                deliverables_json TEXT NOT NULL DEFAULT '[]',
                thoughts_text TEXT NOT NULL DEFAULT '',
                thought_heading TEXT NOT NULL DEFAULT '',
                thinking_duration_ms INTEGER NOT NULL DEFAULT 0,
                browser_trace_json TEXT NOT NULL DEFAULT '',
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
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_AGENT_USAGE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                agent_id TEXT NOT NULL,
                model_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                input_tokens INTEGER NOT NULL DEFAULT 0,
                output_tokens INTEGER NOT NULL DEFAULT 0,
                total_tokens INTEGER NOT NULL DEFAULT 0,
                context_percent INTEGER NOT NULL DEFAULT 0,
                quota_label TEXT NOT NULL DEFAULT '',
                is_estimated INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_conv ON $TABLE_MESSAGES(conversation_id, created_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_convs_updated ON $TABLE_CONVERSATIONS(pinned DESC, updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_usage_agent_time ON $TABLE_AGENT_USAGE(agent_id, created_at DESC)")
        ensureTaskExecutionTreesTable(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // Non-destructive column/table upgrade for existing installs.
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN attachments_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN cli_session_id TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thoughts_text TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thought_heading TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thinking_duration_ms INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN deliverables_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN session_mode TEXT NOT NULL DEFAULT 'chat'")
            db.execSQL("UPDATE $TABLE_CONVERSATIONS SET session_mode = 'task' WHERE workspace_path LIKE '%/workspaces/%' OR workspace_path != '/root/workspace'")
        }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_full_name TEXT") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_branch TEXT") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_locked INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN last_stopped_by_user INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN cancelled_at_ms INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN title_user_renamed INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN browser_enabled INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN browser_trace_json TEXT NOT NULL DEFAULT ''") }
        ensureUsageTable(db)
        ensureApkArtifactsTable(db)
        ensureCanvasArtifactsTable(db)
        ensureComposerDraftsTable(db)
        ensureBrainTables(db)
        ensureTaskExecutionTreesTable(db)
        ensureArtifactRevisionsTable(db)
        ensureInterruptedCheckpointsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN attachments_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN cli_session_id TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thoughts_text TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thought_heading TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN thinking_duration_ms INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN deliverables_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN session_mode TEXT NOT NULL DEFAULT 'chat'")
            db.execSQL("UPDATE $TABLE_CONVERSATIONS SET session_mode = 'task' WHERE workspace_path LIKE '%/workspaces/%' OR workspace_path != '/root/workspace'")
        }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_full_name TEXT") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_branch TEXT") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN repo_locked INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN last_stopped_by_user INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN cancelled_at_ms INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN title_user_renamed INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN browser_enabled INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN browser_trace_json TEXT NOT NULL DEFAULT ''") }
        ensureUsageTable(db)
        ensureApkArtifactsTable(db)
        ensureCanvasArtifactsTable(db)
        ensureComposerDraftsTable(db)
        ensureBrainTables(db)
        ensureTaskExecutionTreesTable(db)
        ensureArtifactRevisionsTable(db)
        ensureInterruptedCheckpointsTable(db)
    }

    private fun ensureInterruptedCheckpointsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS interrupted_checkpoints (
                    chat_id TEXT PRIMARY KEY NOT NULL,
                    payload_json TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {
        if (checkpoint.chatId.isBlank()) return
        val db = writableDatabase
        ensureInterruptedCheckpointsTable(db)
        val cv = ContentValues().apply {
            put("chat_id", checkpoint.chatId)
            put("payload_json", InterruptedCheckpointJson.encode(checkpoint))
            put("updated_at", System.currentTimeMillis())
        }
        val updated = db.update("interrupted_checkpoints", cv, "chat_id = ?", arrayOf(checkpoint.chatId))
        if (updated == 0) {
            db.insert("interrupted_checkpoints", null, cv)
        }
    }

    fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? {
        if (chatId.isBlank()) return null
        val db = readableDatabase
        ensureInterruptedCheckpointsTable(db)
        db.rawQuery(
            "SELECT payload_json FROM interrupted_checkpoints WHERE chat_id = ? LIMIT 1",
            arrayOf(chatId)
        ).use { c ->
            if (c.moveToFirst()) return InterruptedCheckpointJson.decode(c.getString(0))
        }
        return null
    }

    fun clearInterruptedCheckpoint(chatId: String) {
        if (chatId.isBlank()) return
        val db = writableDatabase
        ensureInterruptedCheckpointsTable(db)
        db.delete("interrupted_checkpoints", "chat_id = ?", arrayOf(chatId))
    }

    private fun ensureArtifactRevisionsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS artifact_revisions (
                    artifact_key TEXT NOT NULL,
                    rev_index INTEGER NOT NULL,
                    content_bytes BLOB NOT NULL,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY (artifact_key, rev_index)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS artifact_revision_cursor (
                    artifact_key TEXT PRIMARY KEY NOT NULL,
                    current_index INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    fun saveArtifactRevisions(artifactKey: String, stack: ArtifactRevisionStack) {
        if (artifactKey.isBlank()) return
        val db = writableDatabase
        ensureArtifactRevisionsTable(db)
        db.beginTransaction()
        try {
            db.delete("artifact_revisions", "artifact_key = ?", arrayOf(artifactKey))
            stack.allRevisions.forEach { rev ->
                val cv = ContentValues().apply {
                    put("artifact_key", artifactKey)
                    put("rev_index", rev.index)
                    put("content_bytes", rev.contentBytes)
                    put("created_at", rev.createdAt)
                }
                db.insert("artifact_revisions", null, cv)
            }
            val cursorCv = ContentValues().apply {
                put("artifact_key", artifactKey)
                put("current_index", stack.currentIndex.coerceAtLeast(0))
                put("updated_at", System.currentTimeMillis())
            }
            val updated = db.update("artifact_revision_cursor", cursorCv, "artifact_key = ?", arrayOf(artifactKey))
            if (updated == 0) {
                db.insert("artifact_revision_cursor", null, cursorCv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadArtifactRevisions(artifactKey: String): Pair<List<ArtifactRevision>, Int> {
        if (artifactKey.isBlank()) return emptyList<ArtifactRevision>() to -1
        val db = readableDatabase
        ensureArtifactRevisionsTable(db)
        val revs = mutableListOf<ArtifactRevision>()
        db.rawQuery(
            "SELECT rev_index, content_bytes, created_at FROM artifact_revisions WHERE artifact_key = ? ORDER BY rev_index ASC",
            arrayOf(artifactKey)
        ).use { c ->
            while (c.moveToNext()) {
                revs += ArtifactRevision(
                    index = c.getInt(0),
                    contentBytes = c.getBlob(1) ?: ByteArray(0),
                    createdAt = c.getLong(2)
                )
            }
        }
        var cursorIdx = revs.lastIndex
        db.rawQuery(
            "SELECT current_index FROM artifact_revision_cursor WHERE artifact_key = ? LIMIT 1",
            arrayOf(artifactKey)
        ).use { c ->
            if (c.moveToFirst()) cursorIdx = c.getInt(0)
        }
        return revs to cursorIdx
    }

    private fun ensureTaskExecutionTreesTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS task_execution_trees (
                    chat_id TEXT NOT NULL,
                    message_id TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'completed',
                    payload_json TEXT NOT NULL,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (chat_id, message_id)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_task_trees_chat ON task_execution_trees(chat_id, updated_at DESC)")
        }
    }

    fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {
        if (tree.chatId.isBlank() || tree.messageId.isBlank()) return
        val db = writableDatabase
        ensureTaskExecutionTreesTable(db)
        val json = TaskExecutionTreeJson.encode(tree)
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("chat_id", tree.chatId)
            put("message_id", tree.messageId)
            put("status", tree.status.wireValue)
            put("payload_json", json)
            put("updated_at", now)
        }
        val updated = db.update(
            "task_execution_trees",
            cv,
            "chat_id = ? AND message_id = ?",
            arrayOf(tree.chatId, tree.messageId)
        )
        if (updated == 0) {
            db.insert("task_execution_trees", null, cv)
        }
    }

    fun getTaskExecutionTree(chatId: String, messageId: String): TaskExecutionTreeState? {
        if (chatId.isBlank() || messageId.isBlank()) return null
        val db = readableDatabase
        ensureTaskExecutionTreesTable(db)
        db.rawQuery(
            "SELECT payload_json FROM task_execution_trees WHERE chat_id = ? AND message_id = ? LIMIT 1",
            arrayOf(chatId, messageId)
        ).use { c ->
            if (c.moveToFirst()) {
                return TaskExecutionTreeJson.decode(c.getString(0))
            }
        }
        return null
    }

    fun listTaskExecutionTreesForChat(chatId: String): Map<String, TaskExecutionTreeState> {
        if (chatId.isBlank()) return emptyMap()
        val db = readableDatabase
        ensureTaskExecutionTreesTable(db)
        val out = linkedMapOf<String, TaskExecutionTreeState>()
        db.rawQuery(
            "SELECT message_id, payload_json FROM task_execution_trees WHERE chat_id = ? ORDER BY updated_at ASC",
            arrayOf(chatId)
        ).use { c ->
            while (c.moveToNext()) {
                val msgId = c.getString(0)
                val decoded = TaskExecutionTreeJson.decode(c.getString(1))
                if (decoded != null) out[msgId] = decoded
            }
        }
        return out
    }

    fun deleteTaskExecutionTreesForChat(chatId: String) {
        if (chatId.isBlank()) return
        val db = writableDatabase
        ensureTaskExecutionTreesTable(db)
        db.delete("task_execution_trees", "chat_id = ?", arrayOf(chatId))
    }

    @Volatile
    private var detectedFtsMode: BrainFtsMode = BrainFtsMode.LIKE

    @Volatile
    private var brainTablesInitialized: Boolean = false

    override val ftsMode: BrainFtsMode
        get() = detectedFtsMode

    private val brainSelectColumns =
        "id, scope, repo_key, category, title, content, keywords, importance, is_pinned, is_archived, supersedes_id, is_manual, source_chat_id, source_turn_id, access_count, created_at, updated_at, last_accessed_at"

    private fun ensureBrainTables(db: SQLiteDatabase) {
        if (brainTablesInitialized) return
        synchronized(this) {
            if (brainTablesInitialized) return
            runCatching {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS brain_memories (
                        id TEXT PRIMARY KEY NOT NULL,
                        scope TEXT NOT NULL,
                        repo_key TEXT,
                        category TEXT NOT NULL,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        keywords TEXT NOT NULL DEFAULT '',
                        importance REAL NOT NULL DEFAULT 0.6,
                        is_pinned INTEGER NOT NULL DEFAULT 0,
                        is_archived INTEGER NOT NULL DEFAULT 0,
                        supersedes_id TEXT,
                        is_manual INTEGER NOT NULL DEFAULT 0,
                        source_chat_id TEXT,
                        source_turn_id TEXT,
                        access_count INTEGER NOT NULL DEFAULT 0,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL,
                        last_accessed_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                runCatching { db.execSQL("ALTER TABLE brain_memories ADD COLUMN supersedes_id TEXT") }
                runCatching { db.execSQL("ALTER TABLE brain_memories ADD COLUMN is_manual INTEGER NOT NULL DEFAULT 0") }
                runCatching { db.execSQL("ALTER TABLE brain_memories ADD COLUMN source_turn_id TEXT") }
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_brain_scope_cat ON brain_memories(scope, category, is_archived)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_brain_turn_id ON brain_memories(source_turn_id)")
            }
            detectedFtsMode = detectAndEnsureBrainFts(db)
            runCatching {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS chat_rolling_summaries (
                        chat_id TEXT PRIMARY KEY NOT NULL,
                        repo_key TEXT,
                        summary_text TEXT NOT NULL,
                        last_compacted_msg_id TEXT NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
            brainTablesInitialized = true
        }
    }

    private fun detectAndEnsureBrainFts(db: SQLiteDatabase): BrainFtsMode {
        val existingSql = runCatching {
            db.rawQuery(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='brain_memories_fts' LIMIT 1",
                null
            ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }
        }.getOrDefault("")
        if (existingSql.isNotBlank()) {
            val existingMode = when {
                existingSql.contains("fts5", ignoreCase = true) -> BrainFtsMode.FTS5
                existingSql.contains("fts4", ignoreCase = true) -> BrainFtsMode.FTS4
                else -> BrainFtsMode.LIKE
            }
            val probeOk = existingMode != BrainFtsMode.LIKE && runCatching {
                db.rawQuery("SELECT memory_id FROM brain_memories_fts LIMIT 0", null).use { }
                true
            }.getOrDefault(false)
            if (probeOk) return existingMode
            runCatching { db.execSQL("DROP TABLE IF EXISTS brain_memories_fts") }
        }
        val fts5Ok = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS brain_memories_fts USING fts5(
                    memory_id UNINDEXED,
                    title,
                    content,
                    keywords,
                    repo_key,
                    tokenize='unicode61'
                )
                """.trimIndent()
            )
            db.rawQuery("SELECT memory_id FROM brain_memories_fts LIMIT 0", null).use { }
            true
        }.getOrDefault(false)
        if (fts5Ok) {
            populateBrainFtsFromBase(db)
            return BrainFtsMode.FTS5
        }
        val fts4UnicodeOk = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS brain_memories_fts USING fts4(
                    memory_id,
                    title,
                    content,
                    keywords,
                    repo_key,
                    tokenize=unicode61
                )
                """.trimIndent()
            )
            db.rawQuery("SELECT memory_id FROM brain_memories_fts LIMIT 0", null).use { }
            true
        }.getOrDefault(false)
        if (fts4UnicodeOk) {
            populateBrainFtsFromBase(db)
            return BrainFtsMode.FTS4
        }
        val fts4PlainOk = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS brain_memories_fts USING fts4(
                    memory_id,
                    title,
                    content,
                    keywords,
                    repo_key
                )
                """.trimIndent()
            )
            db.rawQuery("SELECT memory_id FROM brain_memories_fts LIMIT 0", null).use { }
            true
        }.getOrDefault(false)
        if (fts4PlainOk) {
            populateBrainFtsFromBase(db)
            return BrainFtsMode.FTS4
        }
        return BrainFtsMode.LIKE
    }

    private fun populateBrainFtsFromBase(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("DELETE FROM brain_memories_fts")
            db.rawQuery("SELECT id, title, content, keywords, repo_key FROM brain_memories", null).use { c ->
                while (c.moveToNext()) {
                    val fts = ContentValues().apply {
                        put("memory_id", c.getString(0))
                        put("title", c.getString(1) ?: "")
                        put("content", c.getString(2) ?: "")
                        put("keywords", c.getString(3) ?: "")
                        put("repo_key", c.getString(4) ?: "")
                    }
                    db.insert("brain_memories_fts", null, fts)
                }
            }
        }
    }

    override fun runInTransaction(block: () -> Unit) {
        val db = writableDatabase
        ensureBrainTables(db)
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun hasSavedTurnId(turnId: String): Boolean {
        if (turnId.isBlank()) return false
        val db = readableDatabase
        ensureBrainTables(db)
        return runCatching {
            db.rawQuery(
                "SELECT 1 FROM brain_memories WHERE source_turn_id = ? LIMIT 1",
                arrayOf(turnId)
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
    }

    override fun upsertMemory(memory: BrainMemory) {
        val db = writableDatabase
        ensureBrainTables(db)
        val normRepo = BrainTextUtils.normalizeRepoKey(memory.repoKey)
        val resolvedScope = if (memory.scope == BrainScope.REPO && !normRepo.isNullOrBlank()) {
            BrainScope.REPO
        } else {
            BrainScope.GLOBAL
        }
        val finalRepo = if (resolvedScope == BrainScope.REPO) normRepo else null
        val cv = ContentValues().apply {
            put("id", memory.id)
            put("scope", resolvedScope.value)
            if (finalRepo.isNullOrBlank()) putNull("repo_key") else put("repo_key", finalRepo)
            put("category", memory.category.value)
            put("title", memory.title)
            put("content", memory.content)
            put("keywords", memory.keywords)
            put("importance", memory.importance.coerceIn(0.1, 1.0))
            put("is_pinned", if (memory.isPinned) 1 else 0)
            put("is_archived", if (memory.isArchived) 1 else 0)
            if (memory.supersedesId.isNullOrBlank()) putNull("supersedes_id") else put("supersedes_id", memory.supersedesId)
            put("is_manual", if (memory.isManual) 1 else 0)
            if (memory.sourceChatId.isNullOrBlank()) putNull("source_chat_id") else put("source_chat_id", memory.sourceChatId)
            if (memory.sourceTurnId.isNullOrBlank()) putNull("source_turn_id") else put("source_turn_id", memory.sourceTurnId)
            put("access_count", memory.accessCount.coerceAtLeast(0))
            put("created_at", memory.createdAt)
            put("updated_at", memory.updatedAt)
            put("last_accessed_at", memory.lastAccessedAt)
        }
        db.insertWithOnConflict("brain_memories", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        if (detectedFtsMode != BrainFtsMode.LIKE) {
            runCatching {
                db.delete("brain_memories_fts", "memory_id = ?", arrayOf(memory.id))
                val fts = ContentValues().apply {
                    put("memory_id", memory.id)
                    put("title", memory.title)
                    put("content", memory.content)
                    put("keywords", memory.keywords)
                    put("repo_key", finalRepo ?: "")
                }
                db.insert("brain_memories_fts", null, fts)
            }
        }
    }

    override fun getMemory(id: String): BrainMemory? {
        val db = readableDatabase
        ensureBrainTables(db)
        runCatching {
            db.rawQuery(
                "SELECT $brainSelectColumns FROM brain_memories WHERE id = ? LIMIT 1",
                arrayOf(id)
            ).use { c ->
                if (c.moveToFirst()) return readBrainMemoryRow(c)
            }
        }
        return null
    }

    override fun deleteMemory(id: String) {
        val db = writableDatabase
        ensureBrainTables(db)
        db.delete("brain_memories", "id = ?", arrayOf(id))
        if (detectedFtsMode != BrainFtsMode.LIKE) {
            runCatching { db.delete("brain_memories_fts", "memory_id = ?", arrayOf(id)) }
        }
    }

    override fun listMemories(includeArchived: Boolean): List<BrainMemory> {
        val db = readableDatabase
        ensureBrainTables(db)
        val out = mutableListOf<BrainMemory>()
        val sql = if (includeArchived) {
            "SELECT $brainSelectColumns FROM brain_memories ORDER BY is_pinned DESC, updated_at DESC"
        } else {
            "SELECT $brainSelectColumns FROM brain_memories WHERE is_archived = 0 ORDER BY is_pinned DESC, updated_at DESC"
        }
        runCatching {
            db.rawQuery(sql, null).use { c ->
                while (c.moveToNext()) out += readBrainMemoryRow(c)
            }
        }
        return out
    }

    /**
     * Strictly scoped per-repo query over `brain_memories` (NO cross-project reads).
     */
    fun listMemoriesForProject(
        repoKey: String?,
        includeGlobal: Boolean = true,
        includeArchived: Boolean = false
    ): List<BrainMemory> {
        val db = readableDatabase
        ensureBrainTables(db)
        val normKey = repoKey?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        val archClause = if (includeArchived) "" else "AND is_archived = 0"
        val out = mutableListOf<BrainMemory>()
        runCatching {
            val (sql, args) = when {
                normKey.isNotEmpty() && includeGlobal ->
                    "SELECT $brainSelectColumns FROM brain_memories WHERE (LOWER(COALESCE(repo_key,'')) = ? OR scope = 'GLOBAL') $archClause ORDER BY is_pinned DESC, updated_at DESC" to arrayOf(normKey)
                normKey.isNotEmpty() ->
                    "SELECT $brainSelectColumns FROM brain_memories WHERE scope = 'REPO' AND LOWER(COALESCE(repo_key,'')) = ? $archClause ORDER BY is_pinned DESC, updated_at DESC" to arrayOf(normKey)
                includeGlobal ->
                    "SELECT $brainSelectColumns FROM brain_memories WHERE scope = 'GLOBAL' $archClause ORDER BY is_pinned DESC, updated_at DESC" to emptyArray()
                else -> return emptyList()
            }
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) out += readBrainMemoryRow(c)
            }
        }
        return out
    }

    fun searchMemoriesForProject(
        query: String,
        repoKey: String?,
        includeGlobal: Boolean = true,
        limit: Int = 50
    ): List<BrainMemory> {
        val normKey = repoKey?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        val base = if (query.trim().isEmpty()) {
            listMemoriesForProject(normKey, includeGlobal)
        } else {
            searchMemories(query, includeArchived = false, limit = limit * 2)
                .filter { row ->
                    when (row.scope) {
                        BrainScope.GLOBAL -> includeGlobal
                        BrainScope.REPO -> normKey.isNotEmpty() && row.repoKey?.trim()?.lowercase(java.util.Locale.US) == normKey
                    }
                }
        }
        return base.take(limit)
    }

    fun listMemoriesPaged(
        category: BrainCategory?,
        archivedOnly: Boolean,
        offset: Int,
        limit: Int
    ): List<BrainMemory> {
        val db = readableDatabase
        ensureBrainTables(db)
        val out = mutableListOf<BrainMemory>()
        val (where, args) = if (archivedOnly) {
            "WHERE is_archived = 1" to arrayOf(limit.toString(), offset.coerceAtLeast(0).toString())
        } else if (category != null) {
            "WHERE is_archived = 0 AND category = ?" to arrayOf(category.value, limit.toString(), offset.coerceAtLeast(0).toString())
        } else {
            "WHERE is_archived = 0" to arrayOf(limit.toString(), offset.coerceAtLeast(0).toString())
        }
        runCatching {
            db.rawQuery(
                "SELECT $brainSelectColumns FROM brain_memories $where ORDER BY is_pinned DESC, updated_at DESC LIMIT ? OFFSET ?",
                args
            ).use { c ->
                while (c.moveToNext()) out += readBrainMemoryRow(c)
            }
        }
        return out
    }

    override fun searchMemories(query: String, includeArchived: Boolean, limit: Int): List<BrainMemory> {
        val clean = query.trim()
        if (clean.isEmpty()) return listMemories(includeArchived).take(limit)
        val db = readableDatabase
        ensureBrainTables(db)
        val archClause = if (includeArchived) "" else "AND is_archived = 0"
        val results = linkedMapOf<String, BrainMemory>()

        if (detectedFtsMode != BrainFtsMode.LIKE) {
            val ftsQuery = BrainTextUtils.sanitizeFtsQuery(clean, detectedFtsMode)
            if (ftsQuery.isNotBlank()) {
                val matchedIds = linkedSetOf<String>()
                runCatching {
                    db.rawQuery(
                        "SELECT memory_id FROM brain_memories_fts WHERE brain_memories_fts MATCH ? LIMIT ?",
                        arrayOf(ftsQuery, limit.toString())
                    ).use { c ->
                        while (c.moveToNext()) matchedIds += c.getString(0)
                    }
                }
                if (matchedIds.isNotEmpty()) {
                    val placeholders = matchedIds.joinToString(",") { "?" }
                    runCatching {
                        db.rawQuery(
                            "SELECT $brainSelectColumns FROM brain_memories WHERE id IN ($placeholders) $archClause ORDER BY is_pinned DESC, updated_at DESC",
                            matchedIds.toTypedArray()
                        ).use { c ->
                            while (c.moveToNext()) {
                                val row = readBrainMemoryRow(c)
                                results[row.id] = row
                            }
                        }
                    }
                }
            }
        }

        // Always fall back to (or supplement for non-ASCII/Hindi queries with) parameterized LIKE.
        if (results.isEmpty() || (BrainTextUtils.containsNonAscii(clean) && results.size < limit)) {
            val escaped = BrainTextUtils.escapeLikePattern(clean)
            val like = "%$escaped%"
            runCatching {
                db.rawQuery(
                    "SELECT $brainSelectColumns FROM brain_memories WHERE (title LIKE ? ESCAPE '\\' OR content LIKE ? ESCAPE '\\' OR keywords LIKE ? ESCAPE '\\' OR COALESCE(repo_key,'') LIKE ? ESCAPE '\\') $archClause ORDER BY is_pinned DESC, updated_at DESC LIMIT ?",
                    arrayOf(like, like, like, like, limit.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val row = readBrainMemoryRow(c)
                        results.putIfAbsent(row.id, row)
                    }
                }
            }
        }
        return results.values.take(limit)
    }

    override fun bumpMemoryAccess(ids: List<String>, accessedAtMs: Long) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        ensureBrainTables(db)
        runCatching {
            val placeholders = ids.joinToString(",") { "?" }
            val args = Array<Any>(ids.size + 1) { idx -> if (idx == 0) accessedAtMs else ids[idx - 1] }
            db.execSQL(
                "UPDATE brain_memories SET access_count = access_count + 1, last_accessed_at = ? WHERE id IN ($placeholders)",
                args
            )
        }
    }

    override fun upsertRollingSummary(summary: ChatRollingSummary) {
        val db = writableDatabase
        ensureBrainTables(db)
        val cv = ContentValues().apply {
            put("chat_id", summary.chatId)
            if (summary.repoKey.isNullOrBlank()) putNull("repo_key") else put("repo_key", BrainTextUtils.normalizeRepoKey(summary.repoKey))
            put("summary_text", summary.summaryText)
            put("last_compacted_msg_id", summary.lastCompactedMsgId)
            put("updated_at", summary.updatedAt)
        }
        db.insertWithOnConflict("chat_rolling_summaries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getRollingSummary(chatId: String): ChatRollingSummary? {
        val db = readableDatabase
        ensureBrainTables(db)
        runCatching {
            db.rawQuery(
                "SELECT chat_id, repo_key, summary_text, last_compacted_msg_id, updated_at FROM chat_rolling_summaries WHERE chat_id = ? LIMIT 1",
                arrayOf(chatId)
            ).use { c ->
                if (c.moveToFirst()) {
                    return ChatRollingSummary(
                        chatId = c.getString(0),
                        repoKey = c.getString(1),
                        summaryText = c.getString(2),
                        lastCompactedMsgId = c.getString(3),
                        updatedAt = c.getLong(4)
                    )
                }
            }
        }
        return null
    }

    override fun listRollingSummaries(excludeChatId: String?, limit: Int): List<ChatRollingSummary> {
        val db = readableDatabase
        ensureBrainTables(db)
        val out = mutableListOf<ChatRollingSummary>()
        val sql = if (excludeChatId.isNullOrBlank()) {
            "SELECT chat_id, repo_key, summary_text, last_compacted_msg_id, updated_at FROM chat_rolling_summaries ORDER BY updated_at DESC LIMIT ?"
        } else {
            "SELECT chat_id, repo_key, summary_text, last_compacted_msg_id, updated_at FROM chat_rolling_summaries WHERE chat_id != ? ORDER BY updated_at DESC LIMIT ?"
        }
        val args = if (excludeChatId.isNullOrBlank()) arrayOf(limit.toString()) else arrayOf(excludeChatId, limit.toString())
        runCatching {
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    out += ChatRollingSummary(
                        chatId = c.getString(0),
                        repoKey = c.getString(1),
                        summaryText = c.getString(2),
                        lastCompactedMsgId = c.getString(3),
                        updatedAt = c.getLong(4)
                    )
                }
            }
        }
        return out
    }

    override fun rebuildFtsIndex() {
        val db = writableDatabase
        ensureBrainTables(db)
        if (detectedFtsMode == BrainFtsMode.LIKE) return
        populateBrainFtsFromBase(db)
    }

    fun getBrainStats(): BrainStats {
        val db = readableDatabase
        ensureBrainTables(db)
        val all = listMemories(includeArchived = true)
        val active = all.count { !it.isArchived }
        val archived = all.count { it.isArchived }
        val sumBytes = listRollingSummaries(null, 500).sumOf { it.summaryText.length.toLong() + 64L }
        val memBytes = all.sumOf { (it.title.length + it.content.length + it.keywords.length + 128).toLong() }
        return BrainStats(activeCount = active, archivedCount = archived, approxBytes = memBytes + sumBytes)
    }

    private fun readBrainMemoryRow(c: android.database.Cursor): BrainMemory = BrainMemory(
        id = c.getString(0),
        scope = BrainScope.fromValue(c.getString(1)),
        repoKey = c.getString(2),
        category = BrainCategory.fromValue(c.getString(3)),
        title = c.getString(4) ?: "",
        content = c.getString(5) ?: "",
        keywords = c.getString(6) ?: "",
        importance = c.getDouble(7),
        isPinned = c.getInt(8) == 1,
        isArchived = c.getInt(9) == 1,
        supersedesId = c.getString(10),
        isManual = c.getInt(11) == 1,
        sourceChatId = c.getString(12),
        sourceTurnId = c.getString(13),
        accessCount = c.getInt(14),
        createdAt = c.getLong(15),
        updatedAt = c.getLong(16),
        lastAccessedAt = c.getLong(17)
    )

    private fun ensureComposerDraftsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN pasted_blocks_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN build_milestones_json TEXT NOT NULL DEFAULT '[]'")
        }
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS composer_drafts (
                    draft_key TEXT PRIMARY KEY NOT NULL,
                    mode TEXT NOT NULL DEFAULT 'chat',
                    input_text TEXT NOT NULL DEFAULT '',
                    pasted_blocks_json TEXT NOT NULL DEFAULT '[]',
                    attachments_json TEXT NOT NULL DEFAULT '[]',
                    updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
        }
    }

    fun saveComposerDraft(draft: ComposerDraft) {
        val db = writableDatabase
        ensureComposerDraftsTable(db)
        if (draft.isEmpty) {
            db.delete("composer_drafts", "draft_key = ?", arrayOf(draft.draftKey))
            return
        }
        val cv = ContentValues().apply {
            put("draft_key", draft.draftKey)
            put("mode", draft.mode.value)
            put("input_text", draft.inputText)
            put("pasted_blocks_json", PastedBlocksJson.encode(draft.pastedBlocks))
            put("attachments_json", encodeAttachments(draft.attachments))
            put("updated_at", draft.updatedAt)
        }
        db.insertWithOnConflict("composer_drafts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getComposerDraft(draftKey: String): ComposerDraft? {
        val db = readableDatabase
        ensureComposerDraftsTable(db)
        runCatching {
            db.rawQuery(
                "SELECT draft_key, mode, input_text, pasted_blocks_json, attachments_json, updated_at FROM composer_drafts WHERE draft_key = ? LIMIT 1",
                arrayOf(draftKey)
            ).use { c ->
                if (c.moveToFirst()) {
                    return ComposerDraft(
                        draftKey = c.getString(0),
                        mode = SessionMode.fromValue(c.getString(1)),
                        inputText = c.getString(2) ?: "",
                        pastedBlocks = PastedBlocksJson.decode(c.getString(3)),
                        attachments = decodeAttachments(c.getString(4)),
                        updatedAt = c.getLong(5)
                    )
                }
            }
        }
        return null
    }

    fun deleteComposerDraft(draftKey: String) {
        val db = writableDatabase
        ensureComposerDraftsTable(db)
        db.delete("composer_drafts", "draft_key = ?", arrayOf(draftKey))
    }

    /** Returns all draft_keys that currently hold non-empty unsent text, pasted cards, or attachments. */
    fun listDraftChatIds(): Set<String> {
        val db = readableDatabase
        ensureComposerDraftsTable(db)
        val out = mutableSetOf<String>()
        runCatching {
            db.rawQuery(
                "SELECT draft_key, input_text, pasted_blocks_json, attachments_json FROM composer_drafts",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0) ?: continue
                    val txt = c.getString(1)?.trim().orEmpty()
                    val pasted = c.getString(2)?.trim().orEmpty()
                    val atts = c.getString(3)?.trim().orEmpty()
                    val hasContent = txt.isNotEmpty() ||
                        (pasted.isNotEmpty() && pasted != "[]") ||
                        (atts.isNotEmpty() && atts != "[]")
                    if (hasContent) out += key
                }
            }
        }
        return out
    }

    private fun ensureCanvasArtifactsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS canvas_artifacts (
                    id TEXT PRIMARY KEY NOT NULL,
                    message_id TEXT NOT NULL DEFAULT '',
                    title TEXT NOT NULL,
                    file_name TEXT NOT NULL,
                    guest_path TEXT NOT NULL,
                    host_path TEXT NOT NULL,
                    artifact_type TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL DEFAULT 0,
                    category TEXT NOT NULL DEFAULT 'docs',
                    saved_display_path TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL DEFAULT 0,
                    extension TEXT NOT NULL DEFAULT '',
                    mime_type TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent()
            )
            runCatching { db.execSQL("ALTER TABLE canvas_artifacts ADD COLUMN extension TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE canvas_artifacts ADD COLUMN mime_type TEXT NOT NULL DEFAULT ''") }
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_canvas_msg_path ON canvas_artifacts(message_id, host_path)")
        }
    }

    fun upsertCanvasArtifact(artifact: CanvasArtifact) {
        val db = writableDatabase
        ensureCanvasArtifactsTable(db)
        val cv = ContentValues().apply {
            put("id", artifact.id)
            put("message_id", artifact.messageId)
            put("title", artifact.title)
            put("file_name", artifact.fileName)
            put("guest_path", artifact.guestPath)
            put("host_path", artifact.hostPath)
            put("artifact_type", artifact.type.value)
            put("size_bytes", artifact.sizeBytes)
            put("category", artifact.category.subdir)
            put("saved_display_path", artifact.savedDisplayPath)
            put("updated_at", artifact.updatedAt)
            put("extension", artifact.extension)
            put("mime_type", artifact.mimeType)
        }
        db.insertWithOnConflict("canvas_artifacts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listCanvasArtifacts(): List<CanvasArtifact> {
        val db = readableDatabase
        ensureCanvasArtifactsTable(db)
        val out = mutableListOf<CanvasArtifact>()
        runCatching {
            db.rawQuery(
                "SELECT id, message_id, title, file_name, guest_path, host_path, artifact_type, size_bytes, category, saved_display_path, updated_at, extension, mime_type FROM canvas_artifacts ORDER BY updated_at DESC LIMIT 200",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val catSub = c.getString(8) ?: "docs"
                    val cat = if (catSub == DeliverableCategory.PROMPTS.subdir) {
                        DeliverableCategory.PROMPTS
                    } else DeliverableCategory.DOCS
                    out += CanvasArtifact(
                        id = c.getString(0),
                        messageId = c.getString(1) ?: "",
                        title = c.getString(2) ?: "",
                        fileName = c.getString(3) ?: "",
                        guestPath = c.getString(4) ?: "",
                        hostPath = c.getString(5) ?: "",
                        type = CanvasArtifactType.fromValue(c.getString(6)),
                        sizeBytes = c.getLong(7),
                        category = cat,
                        savedDisplayPath = c.getString(9) ?: "",
                        updatedAt = c.getLong(10),
                        extension = c.getString(11) ?: "",
                        mimeType = c.getString(12) ?: ""
                    )
                }
            }
        }
        return out
    }

    private fun ensureApkArtifactsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS apk_artifacts (
                    id TEXT PRIMARY KEY NOT NULL,
                    message_id TEXT NOT NULL DEFAULT '',
                    repo_slug TEXT NOT NULL,
                    branch TEXT NOT NULL DEFAULT 'main',
                    run_id INTEGER NOT NULL DEFAULT 0,
                    run_number INTEGER NOT NULL DEFAULT 1,
                    build_type TEXT NOT NULL DEFAULT 'debug',
                    file_name TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL DEFAULT 0,
                    html_url TEXT NOT NULL DEFAULT '',
                    staged_path TEXT NOT NULL DEFAULT '',
                    saved_display_path TEXT NOT NULL DEFAULT '',
                    package_name TEXT NOT NULL DEFAULT '',
                    apk_version_code INTEGER NOT NULL DEFAULT 0,
                    is_release INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
        }
    }

    fun upsertApkArtifact(meta: ApkArtifactMeta) {
        val db = writableDatabase
        ensureApkArtifactsTable(db)
        val cv = ContentValues().apply {
            put("id", meta.id)
            put("message_id", meta.messageId)
            put("repo_slug", meta.repoSlug)
            put("branch", meta.branch)
            put("run_id", meta.runId)
            put("run_number", meta.runNumber)
            put("build_type", meta.buildType)
            put("file_name", meta.fileName)
            put("size_bytes", meta.sizeBytes)
            put("html_url", meta.htmlUrl)
            put("staged_path", meta.stagedPath)
            put("saved_display_path", meta.savedDisplayPath)
            put("package_name", meta.packageName)
            put("apk_version_code", meta.apkVersionCode)
            put("is_release", if (meta.isRelease) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("apk_artifacts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listApkArtifacts(): Map<String, ApkArtifactMeta> {
        val db = readableDatabase
        ensureApkArtifactsTable(db)
        val out = linkedMapOf<String, ApkArtifactMeta>()
        runCatching {
            db.rawQuery(
                "SELECT id, message_id, repo_slug, branch, run_id, run_number, build_type, file_name, size_bytes, html_url, staged_path, saved_display_path, package_name, apk_version_code, is_release FROM apk_artifacts",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val m = ApkArtifactMeta(
                        id = c.getString(0),
                        messageId = c.getString(1) ?: "",
                        repoSlug = c.getString(2),
                        branch = c.getString(3) ?: "main",
                        runId = c.getLong(4),
                        runNumber = c.getInt(5),
                        buildType = c.getString(6) ?: "debug",
                        fileName = c.getString(7),
                        sizeBytes = c.getLong(8),
                        htmlUrl = c.getString(9) ?: "",
                        stagedPath = c.getString(10) ?: "",
                        savedDisplayPath = c.getString(11) ?: "",
                        packageName = c.getString(12) ?: "",
                        apkVersionCode = c.getLong(13),
                        isRelease = c.getInt(14) == 1
                    )
                    out[m.id] = m
                }
            }
        }
        return out
    }

    private fun ensureUsageTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_AGENT_USAGE (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    agent_id TEXT NOT NULL,
                    model_id TEXT NOT NULL,
                    conversation_id TEXT NOT NULL,
                    input_tokens INTEGER NOT NULL DEFAULT 0,
                    output_tokens INTEGER NOT NULL DEFAULT 0,
                    total_tokens INTEGER NOT NULL DEFAULT 0,
                    context_percent INTEGER NOT NULL DEFAULT 0,
                    quota_label TEXT NOT NULL DEFAULT '',
                    is_estimated INTEGER NOT NULL DEFAULT 1,
                    created_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_usage_agent_time ON $TABLE_AGENT_USAGE(agent_id, created_at DESC)")
        }
    }

    // --- Conversations ---

    fun getConversation(id: String): Conversation? {
        readableDatabase.rawQuery(
            "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at, cli_session_id, session_mode, repo_full_name, repo_branch, last_stopped_by_user, cancelled_at_ms, repo_locked, title_user_renamed, browser_enabled " +
                "FROM $TABLE_CONVERSATIONS WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return Conversation(
                id = c.getString(0),
                title = c.getString(1),
                agentId = AgentId.fromId(c.getString(2)),
                workspacePath = c.getString(3),
                pinned = c.getInt(4) == 1,
                archived = c.getInt(5) == 1,
                createdAt = c.getLong(6),
                updatedAt = c.getLong(7),
                cliSessionId = c.getString(8) ?: "",
                sessionMode = SessionMode.fromValue(c.getString(9)),
                repoFullName = c.getString(10),
                repoBranch = c.getString(11),
                lastStoppedByUser = c.getInt(12) == 1,
                cancelledAtMs = c.getLong(13),
                repoLocked = c.getInt(14) == 1,
                titleUserRenamed = c.getInt(15) == 1,
                browserEnabled = c.getInt(16) == 1
            )
        }
    }

    /**
     * Non-destructive upsert: executes UPDATE first and only INSERTs when the row does not exist.
     * NEVER uses CONFLICT_REPLACE because SQLite implements REPLACE as DELETE + INSERT, which
     * triggers FOREIGN KEY ON DELETE CASCADE and wipes all messages in the conversation!
     */
    fun upsertConversation(conv: Conversation) {
        val values = ContentValues().apply {
            put("id", conv.id)
            put("title", conv.title)
            put("agent_id", conv.agentId.id)
            put("workspace_path", conv.workspacePath)
            put("pinned", if (conv.pinned) 1 else 0)
            put("archived", if (conv.archived) 1 else 0)
            if (conv.cliSessionId.isNotBlank()) put("cli_session_id", conv.cliSessionId)
            put("session_mode", conv.sessionMode.value)
            if (conv.repoFullName.isNullOrBlank()) putNull("repo_full_name") else put("repo_full_name", conv.repoFullName)
            if (conv.repoBranch.isNullOrBlank()) putNull("repo_branch") else put("repo_branch", conv.repoBranch)
            put("repo_locked", if (conv.repoLocked) 1 else 0)
            put("last_stopped_by_user", if (conv.lastStoppedByUser) 1 else 0)
            put("cancelled_at_ms", conv.cancelledAtMs)
            put("browser_enabled", if (conv.browserEnabled) 1 else 0)
            put("created_at", conv.createdAt)
            put("updated_at", conv.updatedAt)
        }
        val db = writableDatabase
        val updated = db.update(TABLE_CONVERSATIONS, values, "id = ?", arrayOf(conv.id))
        if (updated == 0) {
            db.insertWithOnConflict(TABLE_CONVERSATIONS, null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun updateConversationBrowserEnabled(id: String, enabled: Boolean) {
        if (id.isBlank()) return
        runCatching {
            writableDatabase.update(
                TABLE_CONVERSATIONS,
                ContentValues().apply { put("browser_enabled", if (enabled) 1 else 0) },
                "id = ?",
                arrayOf(id)
            )
        }
    }

    fun updateConversationMode(id: String, mode: SessionMode) {
        if (id.isBlank()) return
        writableDatabase.update(
            TABLE_CONVERSATIONS,
            ContentValues().apply { put("session_mode", mode.value) },
            "id = ?",
            arrayOf(id)
        )
    }

    fun updateConversationRepoLock(
        id: String,
        repoFullName: String?,
        branch: String?,
        workspacePath: String,
        locked: Boolean
    ) {
        if (id.isBlank()) return
        val cv = ContentValues().apply {
            if (repoFullName.isNullOrBlank()) putNull("repo_full_name") else put("repo_full_name", repoFullName.trim())
            if (branch.isNullOrBlank()) putNull("repo_branch") else put("repo_branch", branch.trim())
            if (workspacePath.isNotBlank()) put("workspace_path", workspacePath.trim())
            put("repo_locked", if (locked) 1 else 0)
        }
        writableDatabase.update(TABLE_CONVERSATIONS, cv, "id = ?", arrayOf(id))
    }

    fun markConversationStopped(id: String, stopped: Boolean, cancelledAtMs: Long) {
        if (id.isBlank()) return
        writableDatabase.update(
            TABLE_CONVERSATIONS,
            ContentValues().apply {
                put("last_stopped_by_user", if (stopped) 1 else 0)
                put("cancelled_at_ms", cancelledAtMs)
            },
            "id = ?",
            arrayOf(id)
        )
    }

    fun touchConversation(id: String, agentId: AgentId, updatedAt: Long) {
        val values = ContentValues().apply {
            put("agent_id", agentId.id)
            put("updated_at", updatedAt)
        }
        writableDatabase.update(TABLE_CONVERSATIONS, values, "id = ?", arrayOf(id))
    }

    fun updateConversationCliSessionId(id: String, cliSessionId: String) {
        val clean = cliSessionId.trim()
        if (id.isBlank() || clean.isBlank()) return
        writableDatabase.update(
            TABLE_CONVERSATIONS,
            ContentValues().apply { put("cli_session_id", clean) },
            "id = ?",
            arrayOf(id)
        )
    }

    fun renameConversation(id: String, newTitle: String) {
        val values = ContentValues().apply {
            put("title", newTitle.trim())
            put("title_user_renamed", 1)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE_CONVERSATIONS, values, "id = ?", arrayOf(id))
    }

    /** Updates a conversation title from Turn-1 AI marker ONLY if the user has never renamed it. */
    fun updateAutoTitleIfNotUserRenamed(id: String, smartTitle: String): Boolean {
        val clean = ChatTitleMarkerLogic.sanitizeTitle(smartTitle) ?: return false
        if (id.isBlank()) return false
        val values = ContentValues().apply { put("title", clean) }
        return writableDatabase.update(
            TABLE_CONVERSATIONS,
            values,
            "id = ? AND title_user_renamed = 0",
            arrayOf(id)
        ) > 0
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
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at, cli_session_id, session_mode, repo_full_name, repo_branch, last_stopped_by_user, cancelled_at_ms, repo_locked, title_user_renamed, browser_enabled " +
                    "FROM $TABLE_CONVERSATIONS ORDER BY pinned DESC, updated_at DESC LIMIT 100",
                null
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at, cli_session_id, session_mode, repo_full_name, repo_branch, last_stopped_by_user, cancelled_at_ms, repo_locked, title_user_renamed, browser_enabled " +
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
                    updatedAt = c.getLong(7),
                    cliSessionId = c.getString(8) ?: "",
                    sessionMode = SessionMode.fromValue(c.getString(9)),
                    repoFullName = c.getString(10),
                    repoBranch = c.getString(11),
                    lastStoppedByUser = c.getInt(12) == 1,
                    cancelledAtMs = c.getLong(13),
                    repoLocked = c.getInt(14) == 1,
                    titleUserRenamed = c.getInt(15) == 1,
                    browserEnabled = c.getInt(16) == 1
                )
            }
        }
        return result
    }

    fun deleteConversation(id: String) {
        writableDatabase.delete(TABLE_CONVERSATIONS, "id = ?", arrayOf(id))
        deleteTaskExecutionTreesForChat(id)
        clearInterruptedCheckpoint(id)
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
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at, cli_session_id, session_mode, repo_full_name, repo_branch, last_stopped_by_user, cancelled_at_ms, repo_locked, title_user_renamed, browser_enabled " +
                    "FROM $TABLE_CONVERSATIONS ORDER BY pinned DESC, updated_at DESC LIMIT ? OFFSET ?",
                arrayOf(limit.toString(), offset.toString())
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, agent_id, workspace_path, pinned, archived, created_at, updated_at, cli_session_id, session_mode, repo_full_name, repo_branch, last_stopped_by_user, cancelled_at_ms, repo_locked, title_user_renamed, browser_enabled " +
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
                    updatedAt = c.getLong(7),
                    cliSessionId = c.getString(8) ?: "",
                    sessionMode = SessionMode.fromValue(c.getString(9)),
                    repoFullName = c.getString(10),
                    repoBranch = c.getString(11),
                    lastStoppedByUser = c.getInt(12) == 1,
                    cancelledAtMs = c.getLong(13),
                    repoLocked = c.getInt(14) == 1,
                    titleUserRenamed = c.getInt(15) == 1,
                    browserEnabled = c.getInt(16) == 1
                )
            }
        }
        return result
    }

    fun listMessagesPage(conversationId: String, limit: Int = 60, offset: Int = 0): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, conversation_id, role, content, tool_steps_json, diffs_json, shadow_git_ref, created_at, attachments_json, thoughts_text, thought_heading, thinking_duration_ms, pasted_blocks_json, build_milestones_json, deliverables_json, browser_trace_json " +
                "FROM $TABLE_MESSAGES WHERE conversation_id = ? ORDER BY created_at ASC, rowid ASC LIMIT ? OFFSET ?",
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
                    createdAt = c.getLong(7),
                    attachments = decodeAttachments(c.getString(8)),
                    thoughtsText = c.getString(9) ?: "",
                    currentThoughtHeading = c.getString(10) ?: "",
                    thinkingDurationMs = c.getLong(11),
                    pastedBlocks = PastedBlocksJson.decode(c.getString(12)),
                    buildMilestones = BuildMilestoneJson.decode(c.getString(13)),
                    deliverables = decodeDeliverables(c.getString(14)),
                    browserTrace = BrowserTurnTrace.fromJsonString(c.getString(15))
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

    fun countConversationsForAgent(agentId: AgentId): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_CONVERSATIONS WHERE agent_id = ?",
            arrayOf(agentId.id)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun recordAgentUsage(
        agentId: AgentId,
        modelId: String,
        conversationId: String,
        inputTokens: Int,
        outputTokens: Int,
        totalTokens: Int,
        contextPercent: Int,
        quotaLabel: String,
        isEstimated: Boolean,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val values = ContentValues().apply {
            put("agent_id", agentId.id)
            put("model_id", modelId.ifBlank { "default" })
            put("conversation_id", conversationId)
            put("input_tokens", inputTokens.coerceAtLeast(0))
            put("output_tokens", outputTokens.coerceAtLeast(0))
            put("total_tokens", totalTokens.coerceAtLeast(0))
            put("context_percent", contextPercent.coerceIn(0, 100))
            put("quota_label", quotaLabel.take(64))
            put("is_estimated", if (isEstimated) 1 else 0)
            put("created_at", timestampMs)
        }
        writableDatabase.insert(TABLE_AGENT_USAGE, null, values)
    }

    fun getProviderUsageRollup(agentId: AgentId, dayStartMs: Long): AgentUsageRollup {
        var turns = 0
        var inp = 0L
        var out = 0L
        var tot = 0L
        var ctx = 0
        var quota = ""
        var estimated = true

        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(output_tokens), 0), COALESCE(SUM(total_tokens), 0) " +
                "FROM $TABLE_AGENT_USAGE WHERE agent_id = ? AND created_at >= ?",
            arrayOf(agentId.id, dayStartMs.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                turns = c.getInt(0)
                inp = c.getLong(1)
                out = c.getLong(2)
                tot = c.getLong(3)
            }
        }
        readableDatabase.rawQuery(
            "SELECT context_percent, quota_label, is_estimated FROM $TABLE_AGENT_USAGE " +
                "WHERE agent_id = ? ORDER BY created_at DESC LIMIT 1",
            arrayOf(agentId.id)
        ).use { c ->
            if (c.moveToFirst()) {
                ctx = c.getInt(0)
                quota = c.getString(1) ?: ""
                estimated = c.getInt(2) == 1
            }
        }
        return AgentUsageRollup(
            todayTurns = turns,
            inputTokens = inp,
            outputTokens = out,
            totalTokens = tot,
            lastContextPercent = ctx,
            quotaLabel = quota,
            isEstimated = estimated
        )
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
            put("attachments_json", encodeAttachments(msg.attachments))
            put("pasted_blocks_json", PastedBlocksJson.encode(msg.pastedBlocks))
            put("build_milestones_json", BuildMilestoneJson.encode(msg.buildMilestones))
            put("deliverables_json", encodeDeliverables(msg.deliverables))
            put("thoughts_text", msg.thoughtsText)
            put("thought_heading", msg.currentThoughtHeading)
            put("thinking_duration_ms", msg.thinkingDurationMs)
            put("browser_trace_json", msg.browserTrace?.toJsonString().orEmpty())
            put("created_at", msg.createdAt)
        }
        val db = writableDatabase
        val updated = db.update(TABLE_MESSAGES, values, "id = ?", arrayOf(msg.id))
        if (updated == 0) {
            db.insertWithOnConflict(TABLE_MESSAGES, null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun updateMessageBrowserTrace(messageId: String, trace: BrowserTurnTrace) {
        if (messageId.isBlank()) return
        runCatching {
            writableDatabase.update(
                TABLE_MESSAGES,
                ContentValues().apply { put("browser_trace_json", trace.toJsonString()) },
                "id = ?",
                arrayOf(messageId)
            )
        }
    }

    fun listMessages(conversationId: String): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, conversation_id, role, content, tool_steps_json, diffs_json, shadow_git_ref, created_at, attachments_json, pasted_blocks_json, build_milestones_json, deliverables_json, browser_trace_json " +
                "FROM $TABLE_MESSAGES WHERE conversation_id = ? ORDER BY created_at ASC, rowid ASC",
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
                    createdAt = c.getLong(7),
                    attachments = decodeAttachments(c.getString(8)),
                    pastedBlocks = PastedBlocksJson.decode(c.getString(9)),
                    buildMilestones = BuildMilestoneJson.decode(c.getString(10)),
                    deliverables = decodeDeliverables(c.getString(11)),
                    browserTrace = BrowserTurnTrace.fromJsonString(c.getString(12))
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
                    if (s.detail.isNotEmpty()) put("detail", s.detail)
                    if (s.kind.isNotEmpty()) put("kind", s.kind)
                    if (s.command.isNotEmpty()) put("command", s.command)
                    if (s.cwd.isNotEmpty()) put("cwd", s.cwd)
                    if (s.output.isNotEmpty()) put("output", s.output)
                    if (s.diffText.isNotEmpty()) put("diff_text", s.diffText)
                }
            )
        }
        return arr.toString()
    }

    private fun encodeDeliverables(list: List<CanvasArtifact>): String {
        val arr = JSONArray()
        for (a in list) {
            arr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("message_id", a.messageId)
                    put("title", a.title)
                    put("file_name", a.fileName)
                    put("guest_path", a.guestPath)
                    put("host_path", a.hostPath)
                    put("artifact_type", a.type.value)
                    put("size_bytes", a.sizeBytes)
                    put("category", a.category.subdir)
                    put("saved_display_path", a.savedDisplayPath)
                    put("updated_at", a.updatedAt)
                    put("extension", a.extension)
                    put("mime_type", a.mimeType)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeDeliverables(json: String): List<CanvasArtifact> {
        if (json.isBlank() || json == "[]") return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val catSub = obj.optString("category", "docs")
                CanvasArtifact(
                    id = obj.optString("id"),
                    messageId = obj.optString("message_id"),
                    title = obj.optString("title"),
                    fileName = obj.optString("file_name"),
                    guestPath = obj.optString("guest_path"),
                    hostPath = obj.optString("host_path"),
                    type = CanvasArtifactType.fromValue(obj.optString("artifact_type")),
                    sizeBytes = obj.optLong("size_bytes", 0L),
                    category = if (catSub == DeliverableCategory.PROMPTS.subdir) {
                        DeliverableCategory.PROMPTS
                    } else DeliverableCategory.DOCS,
                    savedDisplayPath = obj.optString("saved_display_path"),
                    updatedAt = obj.optLong("updated_at", 0L),
                    extension = obj.optString("extension", ""),
                    mimeType = obj.optString("mime_type", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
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
                    removed = obj.optInt("removed", 0),
                    detail = obj.optString("detail", ""),
                    kind = obj.optString("kind", ""),
                    command = obj.optString("command", ""),
                    cwd = obj.optString("cwd", ""),
                    output = obj.optString("output", ""),
                    diffText = obj.optString("diff_text", "")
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
