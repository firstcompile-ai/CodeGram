package com.codegram.android.data

import com.codegram.android.agents.SecretMasker
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure offline local backup serializer/deserializer (zero cloud, zero secrets).
 * Exports conversations, messages, approval rules, and non-secret preferences to JSON.
 */
object BackupManager {
    private const val BACKUP_SCHEMA_VERSION = 1

    fun exportJson(db: CodeGramDatabase, settings: SettingsStore): String {
        val root = JSONObject()
        root.put("schema_version", BACKUP_SCHEMA_VERSION)
        root.put("exported_at", System.currentTimeMillis())

        val prefsObj = JSONObject().apply {
            put("is_dark_theme", settings.isDarkTheme)
            put("approval_policy", settings.approvalPolicy.value)
            put("active_agent_id", settings.activeAgentId.id)
            put("workspace_path", settings.activeWorkspacePath)
            put("github_repo_slug", settings.githubRepoSlug)
            put("keep_screen_awake", settings.keepScreenAwake)
            put("terminal_font_size_sp", settings.terminalFontSizeSp.toDouble())
        }
        root.put("preferences", prefsObj)

        val convsArr = JSONArray()
        val conversations = db.listConversations("")
        for (conv in conversations) {
            val cObj = JSONObject().apply {
                put("id", conv.id)
                put("title", SecretMasker.mask(conv.title))
                put("agent_id", conv.agentId.id)
                put("workspace_path", conv.workspacePath)
                put("pinned", conv.pinned)
                put("created_at", conv.createdAt)
                put("updated_at", conv.updatedAt)
            }
            val msgsArr = JSONArray()
            for (msg in db.listMessages(conv.id)) {
                msgsArr.put(
                    JSONObject().apply {
                        put("id", msg.id)
                        put("role", msg.role)
                        put("content", SecretMasker.mask(msg.content))
                        put("shadow_git_ref", msg.shadowGitRef)
                        put("created_at", msg.createdAt)
                    }
                )
            }
            cObj.put("messages", msgsArr)
            convsArr.put(cObj)
        }
        root.put("conversations", convsArr)

        val rulesArr = JSONArray()
        for (rule in db.listApprovalRules()) {
            rulesArr.put(
                JSONObject().apply {
                    put("pattern", SecretMasker.mask(rule.pattern))
                    put("scope", rule.scope)
                    put("created_at", rule.createdAt)
                }
            )
        }
        root.put("approval_rules", rulesArr)
        return root.toString(2)
    }

    data class ImportSummary(val conversations: Int, val messages: Int, val rules: Int)

    fun importJson(rawJson: String, db: CodeGramDatabase, settings: SettingsStore): ImportSummary {
        val root = JSONObject(rawJson)
        root.optJSONObject("preferences")?.let { p ->
            if (p.has("is_dark_theme")) settings.isDarkTheme = p.optBoolean("is_dark_theme", true)
            if (p.has("approval_policy")) {
                settings.approvalPolicy = ApprovalPolicy.fromValue(p.optString("approval_policy", "ask"))
            }
            if (p.has("active_agent_id")) {
                settings.activeAgentId = AgentId.fromId(p.optString("active_agent_id", "agy"))
            }
            if (p.has("workspace_path")) {
                settings.activeWorkspacePath = p.optString("workspace_path", "/root/workspace")
            }
            if (p.has("github_repo_slug")) {
                settings.githubRepoSlug = p.optString("github_repo_slug", "")
            }
            if (p.has("keep_screen_awake")) {
                settings.keepScreenAwake = p.optBoolean("keep_screen_awake", false)
            }
            if (p.has("terminal_font_size_sp")) {
                settings.terminalFontSizeSp = p.optDouble("terminal_font_size_sp", 13.0).toFloat()
            }
        }

        var convCount = 0
        var msgCount = 0
        val convsArr = root.optJSONArray("conversations") ?: JSONArray()
        for (i in 0 until convsArr.length()) {
            val cObj = convsArr.optJSONObject(i) ?: continue
            val convId = cObj.optString("id")
            if (convId.isBlank()) continue
            val conv = Conversation(
                id = convId,
                title = cObj.optString("title", "Imported chat"),
                agentId = AgentId.fromId(cObj.optString("agent_id", "agy")),
                workspacePath = cObj.optString("workspace_path", "/root/workspace"),
                pinned = cObj.optBoolean("pinned", false),
                createdAt = cObj.optLong("created_at", System.currentTimeMillis()),
                updatedAt = cObj.optLong("updated_at", System.currentTimeMillis())
            )
            db.upsertConversation(conv)
            convCount++

            val msgsArr = cObj.optJSONArray("messages") ?: JSONArray()
            for (j in 0 until msgsArr.length()) {
                val mObj = msgsArr.optJSONObject(j) ?: continue
                val msgId = mObj.optString("id")
                if (msgId.isBlank()) continue
                db.upsertMessage(
                    ChatMessage(
                        id = msgId,
                        conversationId = convId,
                        role = mObj.optString("role", "user"),
                        content = mObj.optString("content", ""),
                        shadowGitRef = mObj.optString("shadow_git_ref", ""),
                        createdAt = mObj.optLong("created_at", System.currentTimeMillis())
                    )
                )
                msgCount++
            }
        }

        var ruleCount = 0
        val existingRules = db.listApprovalRules().map { it.pattern }.toSet()
        val rulesArr = root.optJSONArray("approval_rules") ?: JSONArray()
        for (i in 0 until rulesArr.length()) {
            val rObj = rulesArr.optJSONObject(i) ?: continue
            val pattern = rObj.optString("pattern")
            if (pattern.isBlank()) continue
            if (pattern !in existingRules) {
                db.addApprovalRule(pattern, rObj.optString("scope", "session"))
                ruleCount++
            }
        }
        return ImportSummary(convCount, msgCount, ruleCount)
    }
}
