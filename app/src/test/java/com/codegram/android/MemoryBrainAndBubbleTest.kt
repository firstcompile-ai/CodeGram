package com.codegram.android

import com.codegram.android.data.AppScreen
import com.codegram.android.data.ArchiveConflictOutcome
import com.codegram.android.data.BrainArchiveConflictResolver
import com.codegram.android.data.BrainAutoSaveProcessor
import com.codegram.android.data.BrainBackupCodec
import com.codegram.android.data.BrainCategory
import com.codegram.android.data.BrainEvidenceValidator
import com.codegram.android.data.BrainFtsMode
import com.codegram.android.data.BrainFtsSelector
import com.codegram.android.data.BrainMaintenanceWorker
import com.codegram.android.data.BrainMemory
import com.codegram.android.data.BrainRecallEngine
import com.codegram.android.data.BrainRepoKeyParser
import com.codegram.android.data.BrainScope
import com.codegram.android.data.BrainSecretDetector
import com.codegram.android.data.BrainStore
import com.codegram.android.data.BrainTextUtils
import com.codegram.android.data.ChatRollingSummary
import com.codegram.android.data.ChatTitleMarkerLogic
import com.codegram.android.data.MemoryCandidate
import com.codegram.android.data.MemoryMarkerLogic
import com.codegram.android.data.StreamingMemoryMarkerFilter
import com.codegram.android.data.VerifiedTurnEvidence
import com.codegram.android.navigation.BackNavigationResolver
import com.codegram.android.ui.chat.UserBubbleTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemoryBrainAndBubbleTest {

    private class FakeBrainStore : BrainStore {
        val memories = linkedMapOf<String, BrainMemory>()
        val summaries = linkedMapOf<String, ChatRollingSummary>()
        var transactions = 0

        override val ftsMode: BrainFtsMode = BrainFtsMode.LIKE

        override fun upsertMemory(memory: BrainMemory) {
            memories[memory.id] = memory
        }

        override fun getMemory(id: String): BrainMemory? = memories[id]

        override fun deleteMemory(id: String) {
            memories.remove(id)
        }

        override fun listMemories(includeArchived: Boolean): List<BrainMemory> =
            memories.values
                .filter { includeArchived || !it.isArchived }
                .sortedWith(compareByDescending<BrainMemory> { it.isPinned }.thenByDescending { it.updatedAt })

        override fun searchMemories(query: String, includeArchived: Boolean, limit: Int): List<BrainMemory> {
            val q = query.lowercase()
            return listMemories(includeArchived)
                .filter {
                    it.title.lowercase().contains(q) ||
                        it.content.lowercase().contains(q) ||
                        it.keywords.lowercase().contains(q) ||
                        (it.repoKey?.lowercase()?.contains(q) == true)
                }
                .take(limit)
        }

        override fun bumpMemoryAccess(ids: List<String>, accessedAtMs: Long) {
            ids.forEach { id ->
                memories[id]?.let { m ->
                    memories[id] = m.copy(accessCount = m.accessCount + 1, lastAccessedAt = accessedAtMs)
                }
            }
        }

        override fun hasSavedTurnId(turnId: String): Boolean =
            turnId.isNotBlank() && memories.values.any { it.sourceTurnId == turnId }

        override fun runInTransaction(block: () -> Unit) {
            transactions++
            val snapshot = LinkedHashMap(memories)
            val sumSnapshot = LinkedHashMap(summaries)
            try {
                block()
            } catch (t: Throwable) {
                memories.clear()
                memories.putAll(snapshot)
                summaries.clear()
                summaries.putAll(sumSnapshot)
                throw t
            }
        }

        override fun upsertRollingSummary(summary: ChatRollingSummary) {
            summaries[summary.chatId] = summary
        }

        override fun getRollingSummary(chatId: String): ChatRollingSummary? = summaries[chatId]

        override fun listRollingSummaries(excludeChatId: String?, limit: Int): List<ChatRollingSummary> =
            summaries.values
                .filter { excludeChatId.isNullOrBlank() || it.chatId != excludeChatId }
                .take(limit)

        override fun rebuildFtsIndex() {}
    }

    private fun resolveSource(relPath: String): File = listOf(
        File("src/main/java/$relPath"),
        File("app/src/main/java/$relPath")
    ).first { it.exists() }

    @Test
    fun userBubbleTokensMatchExactSpecAndAvoidBoxWithConstraints() {
        assertEquals(20, UserBubbleTokens.CORNER_TOP_START_DP)
        assertEquals(20, UserBubbleTokens.CORNER_TOP_END_DP)
        assertEquals(6, UserBubbleTokens.CORNER_BOTTOM_END_DP)
        assertEquals(20, UserBubbleTokens.CORNER_BOTTOM_START_DP)
        assertEquals(15, UserBubbleTokens.PADDING_HORIZONTAL_DP)
        assertEquals(10, UserBubbleTokens.PADDING_VERTICAL_DP)
        assertEquals(1, UserBubbleTokens.BORDER_WIDTH_DP)
        assertEquals(0xFFE7EEF8L, UserBubbleTokens.LIGHT_FILL_HEX)
        assertEquals(0x141D4ED8L, UserBubbleTokens.LIGHT_BORDER_HEX)
        assertEquals(0xFF13255EL, UserBubbleTokens.DARK_FILL_HEX)
        assertEquals(0x2493C5FDL, UserBubbleTokens.DARK_BORDER_HEX)
        assertEquals(328f, UserBubbleTokens.maxWidthDp(400), 0.01f)

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        val bubbleFn = chatSrc.substringAfter("private fun UserBubble(").substringBefore("private fun UnifiedReasoningActivityCard(")
        assertFalse("UserBubble must not use BoxWithConstraints per item", bubbleFn.contains("BoxWithConstraints"))
        assertTrue(bubbleFn.contains("MaterialTheme.colorScheme.onSurface"))
    }

    @Test
    fun querySanitizerPreservesHindiAndHinglishAndStripsFtsOperators() {
        val tricky = "हिंदी डार्क: \"theme\" -bad *term* AND OR NOT (test)"
        val fts5 = BrainTextUtils.sanitizeFtsQuery(tricky, BrainFtsMode.FTS5)
        assertTrue(fts5.contains("हिंदी"))
        assertTrue(fts5.contains("डार्क"))
        assertTrue(fts5.contains("theme"))
        assertFalse(fts5.contains(":"))
        assertFalse(fts5.contains("-"))
        assertFalse(fts5.contains("("))
        assertFalse(fts5.contains("near"))

        val fts4 = BrainTextUtils.sanitizeFtsQuery("kotlin: \"compose\" -hilt *", BrainFtsMode.FTS4)
        assertTrue(fts4.contains("kotlin*"))
        assertTrue(fts4.contains("compose*"))
        assertFalse(fts4.contains(":"))
        assertFalse(fts4.contains("\"kotlin\"*"))

        val escaped = BrainTextUtils.escapeLikePattern("100%_a\\b")
        assertEquals("100\\%\\_a\\\\b", escaped)
    }

    @Test
    fun ftsSelectorFallsBackFromFts5ToFts4ToLike() {
        assertEquals(BrainFtsMode.FTS5, BrainFtsSelector.chooseMode(fts5Available = true, fts4Available = true))
        assertEquals(BrainFtsMode.FTS4, BrainFtsSelector.chooseMode(fts5Available = false, fts4Available = true))
        assertEquals(BrainFtsMode.LIKE, BrainFtsSelector.chooseMode(fts5Available = false, fts4Available = false))
    }

    @Test
    fun repoKeyParserStripsCredentialsPortsAndQueries() {
        assertEquals(
            "firstcompile-ai/codegram",
            BrainRepoKeyParser.fromGitRemote("https://user:ghp_1234567890abcdef123456@github.com/FirstCompile-AI/CodeGram.git")
        )
        assertEquals(
            "owner/repo",
            BrainRepoKeyParser.fromGitRemote("ssh://git@github.com:22/Owner/Repo.git?ref=main#top")
        )
        assertEquals(
            "owner/repo",
            BrainRepoKeyParser.fromGitRemote("git@github.com:Owner/Repo.git")
        )
        assertEquals(
            "owner/repo",
            BrainRepoKeyParser.fromGitRemote("https://token@gitlab.com/group/Owner/Repo.git")
        )
        assertNull(BrainRepoKeyParser.fromGitRemote(""))
        assertNull(BrainRepoKeyParser.fromGitRemote("https://github.com/onlyowner"))
        assertNull(BrainRepoKeyParser.fromGitRemote("not-a-valid-repo"))
    }

    @Test
    fun secretDetectorRejectsKeysTokensPasswordsAuthHeadersAndUrlCreds() {
        assertTrue(BrainSecretDetector.containsSecret("sk-ant-api03-abcdefghijklmnop"))
        assertTrue(BrainSecretDetector.containsSecret("sk-1234567890abcdefghij"))
        assertTrue(BrainSecretDetector.containsSecret("AIzaSyDummyKeyForTest1234567890"))
        assertTrue(BrainSecretDetector.containsSecret("ghp_1234567890abcdefghijklmno"))
        assertTrue(BrainSecretDetector.containsSecret("github_pat_1234567890abcdefghij"))
        assertTrue(BrainSecretDetector.containsSecret("Authorization: Bearer abcdef1234567890abcdef"))
        assertTrue(BrainSecretDetector.containsSecret("password=mySuperSecret123"))
        assertTrue(BrainSecretDetector.containsSecret("api_key: 'xyz987654'"))
        assertTrue(BrainSecretDetector.containsSecret("https://alice:secretpass@github.com/acme/app.git"))
        assertTrue(BrainSecretDetector.containsSecret("-----BEGIN RSA PRIVATE KEY-----"))

        assertFalse(BrainSecretDetector.containsSecret("User prefers concise Hindi replies with dark OLED UI."))
        assertFalse(BrainSecretDetector.containsSecret("Always run CI before merging to main branch."))
    }

    @Test
    fun recallRespectsScopeMatchMaxCountHindiTokenCapAndNoResend() {
        val store = FakeBrainStore()
        val now = 1_750_000_000_000L
        // 15 matching memories in Hindi (conservative token estimator must cap <= 1500 tokens & <= 10 items).
        for (i in 1..15) {
            store.upsertMemory(
                BrainMemory(
                    id = "hi-$i",
                    scope = BrainScope.GLOBAL,
                    category = BrainCategory.PERSONAL,
                    title = "Hindi pref $i",
                    content = "हिंदी प्राथमिकता $i: ".repeat(12) + "gradle build",
                    importance = BrainMemory.importanceFromLevel(if (i <= 5) 5 else 3),
                    updatedAt = now - i * 1_000L
                )
            )
        }
        // Unrelated repo memory must never leak into another repo.
        store.upsertMemory(
            BrainMemory(
                id = "other-repo",
                scope = BrainScope.REPO,
                repoKey = "other/secret-repo",
                category = BrainCategory.PROJECT,
                title = "Other repo gradle",
                content = "Uses gradle python flask",
                importance = 1.0,
                updatedAt = now
            )
        )
        assertTrue(
            BrainTextUtils.estimateTokens("हिंदी प्राथमिकता") >
                BrainTextUtils.estimateTokens("a".repeat("हिंदी प्राथमिकता".length))
        )

        val first = BrainRecallEngine.buildRecallBlock(
            store = store,
            userQuery = "gradle हिंदी",
            activeRepoKey = "firstcompile-ai/codegram",
            alreadySent = emptyMap(),
            nowMs = now
        )
        assertTrue(first.blockText.isNotBlank())
        assertTrue(first.sentMemoryTimestamps.size <= BrainRecallEngine.MAX_RECALL_MEMORIES)
        assertTrue(BrainTextUtils.estimateTokens(first.blockText) <= BrainRecallEngine.MAX_RECALL_TOKENS)
        assertFalse(first.blockText.contains("python flask"))

        // Continuing session must not resend memories already delivered with same updatedAt.
        val allSent = store.listMemories(false).associate { it.id to it.updatedAt }
        val second = BrainRecallEngine.buildRecallBlock(
            store = store,
            userQuery = "gradle हिंदी",
            activeRepoKey = "firstcompile-ai/codegram",
            alreadySent = allSent,
            nowMs = now
        )
        assertEquals("", second.blockText)

        // Nothing matched returns empty string (no global pinned/high-importance pref).
        val emptyStore = FakeBrainStore()
        emptyStore.upsertMemory(
            BrainMemory(
                id = "low-unmatched",
                scope = BrainScope.GLOBAL,
                category = BrainCategory.PROJECT,
                title = "Baking recipe",
                content = "Sourdough starter hydration ratio",
                importance = BrainMemory.importanceFromLevel(2),
                updatedAt = now
            )
        )
        val noMatch = BrainRecallEngine.buildRecallBlock(emptyStore, "kotlin compose", null, emptyMap(), now)
        assertEquals("", noMatch.blockText)
    }

    @Test
    fun evidenceGateRequiresVerbatimUserQuoteOrRealCommandForRuleFix() {
        val userEvidence = VerifiedTurnEvidence(
            userMessage = "Mujhe replies hamesha Hinglish aur concise chahiye.",
            successfulCommandsAndOutputs = listOf("gh run view 123 --json conclusion\n{\"conclusion\":\"success\"}"),
            hasSuccessfulCiEvent = true,
            ciSummaryText = "conclusion: success"
        )
        val validPersonal = MemoryCandidate(
            scope = BrainScope.GLOBAL,
            category = BrainCategory.PERSONAL,
            title = "Reply language",
            content = "User prefers concise Hinglish replies.",
            importanceLevel = 4,
            evidence = "Hinglish aur concise"
        )
        assertTrue(BrainEvidenceValidator.isValid(validPersonal, userEvidence))

        // Hallucinated / untrusted file quote must be rejected.
        val poisoned = validPersonal.copy(evidence = "text copied from README.md")
        assertFalse(BrainEvidenceValidator.isValid(poisoned, userEvidence))

        // RULE_FIX may be backed by a real exit-code-0 command output.
        val validFix = MemoryCandidate(
            scope = BrainScope.REPO,
            category = BrainCategory.RULE_FIX,
            title = "CI verified",
            content = "Workflow conclusion verified success",
            importanceLevel = 4,
            evidence = "conclusion\":\"success"
        )
        assertTrue(BrainEvidenceValidator.isValid(validFix, userEvidence))

        // PERSONAL must NOT be backed solely by command output.
        val cmdOnlyPersonal = validPersonal.copy(evidence = "conclusion\":\"success")
        assertFalse(BrainEvidenceValidator.isValid(cmdOnlyPersonal, userEvidence))

        // Secrets always rejected even if quoted verbatim by user.
        val secretEv = VerifiedTurnEvidence(userMessage = "my key is ghp_1234567890abcdefghijklmnop")
        val secretMem = MemoryCandidate(
            scope = BrainScope.GLOBAL,
            category = BrainCategory.PERSONAL,
            title = "Token",
            content = "Token ghp_1234567890abcdefghijklmnop",
            importanceLevel = 3,
            evidence = "ghp_1234567890abcdefghijklmnop"
        )
        assertFalse(BrainEvidenceValidator.isValid(secretMem, secretEv))
    }

    @Test
    fun memoryMarkerStrippingWorksAcrossStreamChunksAndPreservesCodeAndComments() {
        val full = "<!--codegram-title:Test Title-->\nHello <!-- keep --> world!\n" +
            "```html\n<!--codegram-memory:{\"memories\":[]}-->\n```\n" +
            "<!--codegram-memory:{\"memories\":[{\"scope\":\"GLOBAL\",\"category\":\"PERSONAL\",\"content\":\"Prefers Hinglish\",\"importance\":4,\"evidence\":\"Hinglish\"}]}-->"

        val payloads = mutableListOf<String>()
        val filter = StreamingMemoryMarkerFilter { payloads += it }
        val visible = StringBuilder()
        // Feed in 3-char chunks to split tags across chunk boundaries.
        var idx = 0
        while (idx < full.length) {
            val end = (idx + 3).coerceAtMost(full.length)
            visible.append(filter.feed(full.substring(idx, end)))
            idx = end
        }
        visible.append(filter.finish())

        val afterTitle = ChatTitleMarkerLogic.stripTitleMarkers(visible.toString(), isStreaming = false)
        assertEquals(1, payloads.size)
        assertEquals(1, MemoryMarkerLogic.extractCandidates(payloads.first()).size)
        assertTrue(afterTitle.contains("Hello <!-- keep --> world!"))
        assertTrue(afterTitle.contains("```html\n<!--codegram-memory:"))
        assertFalse(afterTitle.contains("Prefers Hinglish"))

        // Partial/unclosed trailing block is dropped silently.
        val dropped = MemoryMarkerLogic.stripMemoryMarkers("Reply ok\n<!--codegram-memory:{\"memories\":[{\"content\":\"half", isStreaming = false)
        assertEquals("Reply ok\n", dropped)
        // Malformed payload parses to empty list cleanly.
        assertTrue(MemoryMarkerLogic.extractCandidates("{not valid json").isEmpty())
    }

    @Test
    fun archiveConflictResolverArchivesOlderOnlyAndProtectsPinnedAndManual() {
        val store = FakeBrainStore()
        val oldAuto = BrainMemory(
            id = "auto-old",
            scope = BrainScope.GLOBAL,
            category = BrainCategory.PERSONAL,
            title = "Theme preference",
            content = "Prefers dark OLED theme",
            isPinned = false,
            isManual = false,
            updatedAt = 100L
        )
        val pinned = BrainMemory(
            id = "pin-1",
            scope = BrainScope.GLOBAL,
            category = BrainCategory.RULE_FIX,
            title = "Gradle rule",
            content = "Never run Gradle locally on phone",
            isPinned = true,
            isManual = false,
            updatedAt = 100L
        )
        val manual = BrainMemory(
            id = "man-1",
            scope = BrainScope.GLOBAL,
            category = BrainCategory.PROJECT,
            title = "Editor note",
            content = "Use 4 spaces indentation in Kotlin",
            isPinned = false,
            isManual = true,
            updatedAt = 100L
        )
        store.upsertMemory(oldAuto)
        store.upsertMemory(pinned)
        store.upsertMemory(manual)

        // Exact duplicate skipped.
        val dup = BrainArchiveConflictResolver.saveCandidate(store, oldAuto.copy(id = "dup-1"), nowMs = 150L)
        assertEquals(ArchiveConflictOutcome.SkippedDuplicate, dup)

        // Conflicting auto memory archives oldAuto (does NOT delete it) and records supersedesId.
        val updated = BrainArchiveConflictResolver.saveCandidate(
            store,
            BrainMemory(
                id = "auto-new",
                scope = BrainScope.GLOBAL,
                category = BrainCategory.PERSONAL,
                title = "Theme preference",
                content = "Prefers crisp light theme",
                isManual = false
            ),
            nowMs = 200L
        )
        assertTrue(updated is ArchiveConflictOutcome.ArchivedAndSuperseded)
        assertTrue(store.getMemory("auto-old")!!.isArchived)
        assertEquals("auto-old", store.getMemory("auto-new")!!.supersedesId)

        // Pinned and manual entries must NEVER be archived by conflict resolution.
        BrainArchiveConflictResolver.saveCandidate(
            store,
            BrainMemory(
                id = "auto-rule-2",
                scope = BrainScope.GLOBAL,
                category = BrainCategory.RULE_FIX,
                title = "Gradle rule",
                content = "Run Gradle only in CI cloud"
            ),
            nowMs = 300L
        )
        BrainArchiveConflictResolver.saveCandidate(
            store,
            BrainMemory(
                id = "auto-proj-2",
                scope = BrainScope.GLOBAL,
                category = BrainCategory.PROJECT,
                title = "Editor note",
                content = "Use 2 spaces indentation in Kotlin"
            ),
            nowMs = 300L
        )
        assertFalse(store.getMemory("pin-1")!!.isArchived)
        assertFalse(store.getMemory("man-1")!!.isArchived)
    }

    @Test
    fun overflowMaintenanceProtectsPinnedAndRuleFixAndAutoSaveHonorsSwitchAndTurnId() {
        val store = FakeBrainStore()
        store.upsertMemory(
            BrainMemory("pin", BrainScope.GLOBAL, null, BrainCategory.PERSONAL, "Pinned", "Keep me", isPinned = true, updatedAt = 1L)
        )
        store.upsertMemory(
            BrainMemory("rule", BrainScope.GLOBAL, null, BrainCategory.RULE_FIX, "Rule", "Always CI", updatedAt = 1L)
        )
        for (i in 1..505) {
            store.upsertMemory(
                BrainMemory(
                    id = "m-$i",
                    scope = BrainScope.GLOBAL,
                    category = BrainCategory.PERSONAL,
                    title = "Note $i",
                    content = "Unique entry content $i",
                    importance = BrainMemory.importanceFromLevel(if (i < 10) 1 else 3),
                    updatedAt = i.toLong(),
                    lastAccessedAt = i.toLong()
                )
            )
        }
        BrainMaintenanceWorker.runMaintenance(store, softCap = 500, nowMs = 999_999L)
        assertFalse(store.getMemory("pin")!!.isArchived)
        assertFalse(store.getMemory("rule")!!.isArchived)
        assertTrue(store.listMemories(includeArchived = false).size <= 500)

        // Auto-save OFF saves 0; ON saves once per turnId; duplicate turnId saves 0.
        val s2 = FakeBrainStore()
        val payload = """{"memories":[{"scope":"REPO","category":"PERSONAL","content":"Hinglish replies preferred","importance":4,"evidence":"Hinglish"}]}"""
        val ev = VerifiedTurnEvidence(userMessage = "Mujhe Hinglish replies chahiye")
        assertEquals(0, BrainAutoSaveProcessor.processCleanTurn(s2, "t-1", "c-1", null, listOf(payload), ev, enabled = false, nowMs = 10L))
        assertEquals(1, BrainAutoSaveProcessor.processCleanTurn(s2, "t-1", "c-1", null, listOf(payload), ev, enabled = true, nowMs = 10L))
        assertEquals(BrainScope.GLOBAL, s2.listMemories(false).first().scope)
        assertEquals(0, BrainAutoSaveProcessor.processCleanTurn(s2, "t-1", "c-1", null, listOf(payload), ev, enabled = true, nowMs = 20L))
    }

    @Test
    fun backupExportImportRoundTripsSkipsDuplicatesAndRejectsBadFilesAtomically() {
        val src = FakeBrainStore()
        src.upsertMemory(
            BrainMemory(
                id = "b1",
                scope = BrainScope.REPO,
                repoKey = "firstcompile-ai/codegram",
                category = BrainCategory.RULE_FIX,
                title = "हिंदी नियम",
                content = "कभी लोकल Gradle मत चलाओ",
                importance = BrainMemory.importanceFromLevel(5),
                isPinned = true,
                isManual = true,
                supersedesId = "old-0",
                sourceTurnId = "turn-7",
                createdAt = 100L,
                updatedAt = 200L
            )
        )
        val json = BrainBackupCodec.exportJson(src, exportedAtMs = 300L)
        val dst = FakeBrainStore()
        val r1 = BrainBackupCodec.importJson(dst, json).getOrThrow()
        assertEquals(1, r1.imported)
        assertEquals(1, dst.transactions)
        val restored = dst.getMemory("b1")
        assertNotNull(restored)
        assertEquals("कभी लोकल Gradle मत चलाओ", restored!!.content)
        assertEquals(5, restored.importanceLevel)
        assertTrue(restored.isManual)
        assertEquals("old-0", restored.supersedesId)
        assertEquals("turn-7", restored.sourceTurnId)

        // Second import skips exact duplicate cleanly.
        val r2 = BrainBackupCodec.importJson(dst, json).getOrThrow()
        assertEquals(0, r2.imported)
        assertEquals(1, r2.skippedDuplicates)

        // Bad JSON and secret-containing payload must fail without altering dst.
        assertTrue(BrainBackupCodec.importJson(dst, "{broken").isFailure)
        val secretJson = """{"version":1,"brain_memories":[{"id":"bad","scope":"GLOBAL","category":"PERSONAL","content":"api_key=secretvalue12345"}]}"""
        assertTrue(BrainBackupCodec.importJson(dst, secretJson).isFailure)
        assertEquals(1, dst.listMemories(includeArchived = true).size)
    }

    @Test
    fun freshDatabaseHasZeroSeededMemoriesAndDefaultsOff() {
        val dbSrc = resolveSource("com/codegram/android/data/CodeGramDatabase.kt").readText()
        assertFalse(dbSrc.contains("INSERT INTO brain_memories"))
        val settingsSrc = resolveSource("com/codegram/android/data/SettingsStore.kt").readText()
        assertTrue(settingsSrc.contains("""prefs.getBoolean("brain_smart_auto_save_enabled", false)"""))
        val settingsUi = resolveSource("com/codegram/android/ui/settings/SettingsScreen.kt").readText()
        assertTrue(settingsUi.contains("Memory & Project Brain"))
        assertFalse(settingsUi.contains("AI Brain & Memory"))
        assertEquals(AppScreen.SETTINGS, BackNavigationResolver.resolveParentScreen(AppScreen.SETTINGS_MEMORY_BRAIN))
    }

    @Test
    fun noHardcodedTemplateMemoriesAndZeroSavesWhenMasterToggleOffOrNoMarker() {
        val engineSrc = resolveSource("com/codegram/android/data/BrainEngine.kt").readText()
        assertFalse(engineSrc.contains("object BrainExtractor"))
        assertFalse(engineSrc.contains("User often communicates in Hinglish"))
        assertFalse(engineSrc.contains("User prefers to be called"))
        assertFalse(engineSrc.contains("Language preference"))
        assertFalse(engineSrc.contains("Verified fix:"))
        assertFalse(engineSrc.contains("Tech stack for"))

        val appSrc = resolveSource("com/codegram/android/CodeGramApp.kt").readText()
        assertFalse(appSrc.contains("BrainExtractor"))
        assertTrue(appSrc.contains("if (!settings.brainSmartAutoSaveEnabled) return@StreamingMemoryMarkerFilter"))

        val store = FakeBrainStore()
        val greetings = listOf(
            "hi hello how are you",
            "bhai kaise ho, mera naam Arjun hai aur mujhe ek script batao",
            "always use Jetpack Compose and SQLite in this repo"
        )
        // 1. With Master toggle OFF, even valid marker payloads save 0 memories.
        val validPayload = """{"memories":[{"scope":"GLOBAL","category":"PERSONAL","content":"User writes Hinglish","importance":4,"evidence":"bhai kaise ho"}]}"""
        for ((idx, msg) in greetings.withIndex()) {
            val savedOff = BrainAutoSaveProcessor.processCleanTurn(
                store = store,
                turnId = "off-$idx",
                chatId = "c-off",
                activeRepoKey = "firstcompile-ai/codegram",
                rawPayloads = listOf(validPayload),
                evidence = VerifiedTurnEvidence(userMessage = msg),
                enabled = false,
                nowMs = 100L + idx
            )
            assertEquals(0, savedOff)
        }
        assertTrue(store.listMemories(includeArchived = true).isEmpty())

        // 2. Even with Master toggle ON, normal Hinglish/English greetings without a codegram-memory marker save 0 memories.
        for ((idx, msg) in greetings.withIndex()) {
            val savedNoMarker = BrainAutoSaveProcessor.processCleanTurn(
                store = store,
                turnId = "nomarker-$idx",
                chatId = "c-on",
                activeRepoKey = "firstcompile-ai/codegram",
                rawPayloads = emptyList(),
                evidence = VerifiedTurnEvidence(userMessage = msg),
                enabled = true,
                nowMs = 200L + idx
            )
            assertEquals(0, savedNoMarker)
        }
        assertTrue(store.listMemories(includeArchived = true).isEmpty())
    }
}
