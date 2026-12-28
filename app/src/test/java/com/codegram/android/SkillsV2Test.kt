package com.codegram.android

import com.codegram.android.data.CuratedOfficialSkills
import com.codegram.android.data.DiscoveredSkillEntry
import com.codegram.android.data.GitHubSkillTarget
import com.codegram.android.data.GitHubSkillUrlParser
import com.codegram.android.data.MultiSkillRepoScanner
import com.codegram.android.data.SkillConflictResolver
import com.codegram.android.data.SkillHashUtil
import com.codegram.android.data.SkillItem
import com.codegram.android.data.SkillUpdateStatus
import com.codegram.android.data.SkillYamlValidator
import com.codegram.android.data.SkillsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillsV2Test {

    @Test
    fun parsesValidGitHubTargetsAndRejectsUnsafeUrls() {
        val repo = GitHubSkillUrlParser.parse("https://github.com/example-org/agent-skills").getOrThrow()
        assertTrue(repo is GitHubSkillTarget.Repo)
        repo as GitHubSkillTarget.Repo
        assertEquals("example-org", repo.owner)
        assertEquals("agent-skills", repo.repo)
        assertEquals("https://github.com/example-org/agent-skills.git", repo.canonicalCloneUrl)

        val repoGit = GitHubSkillUrlParser.parse("https://github.com/obra/superpowers.git/").getOrThrow()
        assertTrue(repoGit is GitHubSkillTarget.Repo)
        assertEquals("superpowers", repoGit.repo)

        val blob = GitHubSkillUrlParser.parse(
            "https://github.com/firebase/agent-skills/blob/main/skills/firebase-basics/SKILL.md"
        ).getOrThrow()
        assertTrue(blob is GitHubSkillTarget.SingleFile)
        blob as GitHubSkillTarget.SingleFile
        assertTrue(blob.isBlobUrl)
        assertEquals(
            "https://raw.githubusercontent.com/firebase/agent-skills/main/skills/firebase-basics/SKILL.md",
            blob.rawUrl
        )

        val raw = GitHubSkillUrlParser.parse(
            "https://raw.githubusercontent.com/obra/superpowers/main/skills/brainstorming/SKILL.md"
        ).getOrThrow()
        assertTrue(raw is GitHubSkillTarget.SingleFile)
        assertFalse((raw as GitHubSkillTarget.SingleFile).isBlobUrl)

        val rejected = listOf(
            "",
            "http://github.com/owner/repo",
            "https://user:pass@github.com/owner/repo",
            "https://github.com:8443/owner/repo",
            "https://127.0.0.1/owner/repo",
            "https://evil.example/owner/repo",
            "https://github.com/owner/repo?token=abc",
            "https://github.com/owner/repo#readme",
            "https://github.com/owner/../repo",
            "https://github.com/owner/repo%2f..%2fsecret",
            "https://github.com/owner/repo\\evil",
            "https://github.com/owner/repo/blob/main/README.md"
        )
        rejected.forEach { bad ->
            assertTrue("Expected failure for: $bad", GitHubSkillUrlParser.parse(bad).isFailure)
        }

        val cloneCmd = GitHubSkillUrlParser.buildShallowCloneCommand(repo, "/tmp/dest")
        assertTrue(cloneCmd.contains("--depth"))
        assertTrue(cloneCmd.contains("1"))
        assertTrue(cloneCmd.contains("--no-recurse-submodules"))
        assertTrue(cloneCmd.contains("core.hooksPath=/dev/null"))
        assertTrue(cloneCmd.contains("core.symlinks=false"))
        assertTrue(cloneCmd.contains("protocol.allow=never"))
        assertFalse(cloneCmd.contains("sh"))
        assertFalse(cloneCmd.contains("bash"))
        assertEquals("0", GitHubSkillUrlParser.nonInteractiveGitEnv()["GIT_TERMINAL_PROMPT"])
        assertEquals("1", GitHubSkillUrlParser.nonInteractiveGitEnv()["GIT_LFS_SKIP_SMUDGE"])
    }

    @Test
    fun scansMultiSkillRepoSkipsFixturesAndDefaultsUnselectedWhenLarge() {
        val root = Files.createTempDirectory("multi_skill_repo_").toFile()
        try {
            // Multiple skills (fixes old first-skill-only bug)
            File(root, "skills/alpha").mkdirs()
            File(root, "skills/alpha/SKILL.md").writeText("---\nname: alpha\ndescription: Alpha skill\n---\nUse alpha.")
            File(root, "skills/alpha/references").mkdirs()
            File(root, "skills/alpha/references/guide.md").writeText("ref")

            File(root, "skills/zeta").mkdirs()
            File(root, "skills/zeta/SKILL.md").writeText("---\nname: zeta\ndescription: Zeta skill\n---\nUse zeta.")
            File(root, "skills/zeta/scripts").mkdirs()
            File(root, "skills/zeta/scripts/run.sh").writeText("echo hi")

            // Should keep fixture inside skills/
            File(root, "skills/tests/nested-ok").mkdirs()
            File(root, "skills/tests/nested-ok/SKILL.md").writeText("---\nname: nested-ok\ndescription: Inside skills\n---\nOk.")

            // Should skip .git, node_modules, and top-level test/eval fixtures
            listOf(".git/fake", "node_modules/pkg", "tests/mock", "evals/case1").forEach { rel ->
                File(root, rel).mkdirs()
                File(root, "$rel/SKILL.md").writeText("---\nname: skip\ndescription: Skip\n---\nIgnore.")
            }

            val scanned = MultiSkillRepoScanner.scan(root, "demo").getOrThrow()
            assertEquals(listOf("alpha", "nested-ok", "zeta"), scanned.map { it.suggestedId })
            assertTrue(scanned.first { it.suggestedId == "alpha" }.hasReferences)
            assertFalse(scanned.first { it.suggestedId == "alpha" }.hasScripts)
            assertTrue(scanned.first { it.suggestedId == "zeta" }.hasScripts)

            // <= 10 defaults selected
            assertEquals(3, MultiSkillRepoScanner.defaultSelectedIds(scanned).size)

            // > 10 defaults UNSELECTED to protect 4 GB RAM phones
            val huge = (1..15).map { idx ->
                DiscoveredSkillEntry("s-$idx", "Skill $idx", "Desc $idx", "skills/s-$idx/SKILL.md", "skills/s-$idx", false, false, "")
            }
            assertTrue(MultiSkillRepoScanner.defaultSelectedIds(huge).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsZipSlipPathTraversalAndTruncatesBoundedBundleRead() {
        val dest = Files.createTempDirectory("skills_sec_").toFile()
        val outside = Files.createTempFile("skills_outside_", ".txt").toFile()
        try {
            outside.writeText("secret")
            assertFalse(SkillsLogic.isSafeZipEntryPath("..\\escape\\SKILL.md"))
            assertFalse(SkillsLogic.isSafeZipEntryPath("C:\\Windows\\system32\\evil"))
            assertFalse(SkillsLogic.isSafeZipEntryPath("ok/name\u0000.md"))

            val zipBytes = ByteArrayOutputStream().also { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("sub/../../escape/SKILL.md"))
                    zos.write("bad".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()
            assertTrue(SkillsLogic.extractZipSkills(ByteArrayInputStream(zipBytes), dest).isFailure)

            // Symlink escaping root (skip gracefully if OS forbids symlink creation)
            val linkFile = File(dest, "escape_link.txt")
            val linkCreated = runCatching {
                Files.createSymbolicLink(linkFile.toPath(), outside.toPath())
                true
            }.getOrDefault(false)
            if (linkCreated) {
                assertFalse(MultiSkillRepoScanner.isInsideRoot(linkFile, dest.canonicalPath))
                assertTrue(SkillsLogic.safeReadUtf8Bounded(linkFile, dest.canonicalPath, 1024).isFailure)
            }

            // Safe copy skips .git and bounded read truncates large files
            val src = File(dest, "src").apply { mkdirs() }
            File(src, ".git").mkdirs()
            File(src, ".git/config").writeText("ignored")
            File(src, "SKILL.md").writeText("# Safe\nBody.")
            val copied = File(dest, "copied").apply { mkdirs() }
            SkillsLogic.copyDirSafely(src, copied, normalizeSkillMdName = true)
            assertTrue(File(copied, "SKILL.md").isFile)
            assertFalse(File(copied, ".git").exists())

            val bigFile = File(copied, "big.txt")
            bigFile.writeText("a".repeat(2500))
            val readRes = SkillsLogic.safeReadUtf8Bounded(bigFile, copied.canonicalPath, maxBytes = 1024).getOrThrow()
            assertTrue(readRes.contains("truncated"))
        } finally {
            dest.deleteRecursively()
            outside.delete()
        }
    }

    @Test
    fun validatesYamlFrontmatterMultilineAndOversizedTokens() {
        val folded = """
            ---
            name: debug-pro
            description: >-
              First line of description
              continued on second line.
            ---
            # Body
            Follow steps carefully.
        """.trimIndent()
        val foldedReport = SkillYamlValidator.validate(folded, "fallback")
        assertTrue(foldedReport.isValid)
        assertTrue(foldedReport.hasValidName)
        assertTrue(foldedReport.hasValidDescription)
        assertEquals("debug-pro", foldedReport.name)
        assertEquals("First line of description continued on second line.", foldedReport.description)
        assertTrue(foldedReport.approxTokens > 0)

        val literal = """
            ---
            name: lit-skill
            description: |
              Line A
              Line B
            ---
            Instructions.
        """.trimIndent()
        val litReport = SkillYamlValidator.validate(literal, "lit")
        assertTrue(litReport.isValid)
        assertTrue(litReport.description.contains("Line A"))
        assertTrue(litReport.description.contains("Line B"))

        val unclosed = "---\nname: broken\ndescription: oops\nNo closing fence"
        assertFalse(SkillYamlValidator.validate(unclosed, "b").isValid)

        val huge = "---\nname: huge\ndescription: big\n---\n" + "x".repeat(22_000)
        val hugeReport = SkillYamlValidator.validate(huge, "huge")
        assertTrue(hugeReport.approxTokens > SkillYamlValidator.OVERSIZED_TOKEN_WARNING_THRESHOLD)
        assertTrue(hugeReport.warnings.any { it.contains("Large skill") })

        val missing = "# Only Heading\nPlain body."
        val missingReport = SkillYamlValidator.validate(missing, "only")
        assertTrue(missingReport.warnings.any { it.contains("Missing YAML frontmatter") })
    }

    @Test
    fun resolvesConflictsEvaluatesUpdatesAndHashesDeterministically() {
        assertEquals("demo", SkillConflictResolver.findUniqueSlug("demo", setOf("other")))
        assertEquals("demo-2", SkillConflictResolver.findUniqueSlug("demo", setOf("demo")))
        assertEquals("demo-3", SkillConflictResolver.findUniqueSlug("demo", setOf("demo", "demo-2")))

        val h1 = SkillHashUtil.sha256Text("hello")
        val h2 = SkillHashUtil.sha256Text("hello-v2")
        assertEquals(64, h1.length)
        assertEquals(h1, SkillHashUtil.sha256Text("hello"))

        val clean = SkillItem("s", "S", "D", sourceRef = "abc123", contentHash = h1, isLocallyEdited = false)
        assertEquals(SkillUpdateStatus.UP_TO_DATE, SkillConflictResolver.evaluateUpdate(clean, "abc123", h2))
        assertEquals(SkillUpdateStatus.UP_TO_DATE, SkillConflictResolver.evaluateUpdate(clean, "zzz999", h1))
        assertEquals(SkillUpdateStatus.UPDATE_AVAILABLE, SkillConflictResolver.evaluateUpdate(clean, "zzz999", h2))
        assertEquals(SkillUpdateStatus.UNKNOWN, SkillConflictResolver.evaluateUpdate(clean, "", ""))

        val edited = clean.copy(isLocallyEdited = true)
        assertEquals(SkillUpdateStatus.LOCAL_EDITS_WITH_UPDATE, SkillConflictResolver.evaluateUpdate(edited, "zzz999", h2))
    }

    @Test
    fun fuzzySlashOrderingProgressiveCapPinnedDirectiveAndPluginOwnership() {
        val skills = listOf(
            SkillItem("alpha-tool", "Alpha Tool", "General helper", enabled = true, lastUsedMs = 100L),
            SkillItem("compose-cards", "Compose Cards", "OLED cards", enabled = true, pinned = true, lastUsedMs = 50L),
            SkillItem("debugger-pro", "Debugger Pro", "Root cause tracing", enabled = true, lastUsedMs = 500L, hasScripts = true)
        )
        // Recently used comes first
        val allSlash = SkillsLogic.matchSlashQuery("/", skills)
        assertNotNull(allSlash)
        assertEquals(listOf("debugger-pro", "alpha-tool", "compose-cards"), allSlash!!.second.map { it.id })

        // Fuzzy subsequence match
        val fuzzy = SkillsLogic.matchSlashQuery("fix /dbp", skills)
        assertNotNull(fuzzy)
        assertEquals(listOf("debugger-pro"), fuzzy!!.second.map { it.id })
        assertEquals("fix ", SkillsLogic.stripTrailingSlashToken("fix /dbp"))
        assertNull(SkillsLogic.matchSlashQuery("https://github.com/a/b", skills))

        // Filter chips
        assertEquals(1, SkillsLogic.filterSkills(skills, "", "Pinned").size)
        assertEquals(1, SkillsLogic.filterSkills(skills, "root cause", "All").size)

        // Progressive index cap + excludes pinned + precedence & untrusted scripts warning
        val many = (1..80).map { i ->
            SkillItem("skill-$i", "Skill $i", "Short desc $i ".repeat(8), enabled = true)
        } + skills
        val idx = SkillsLogic.buildProgressiveIndex(many)
        assertTrue(idx.contains("Precedence:"))
        assertTrue(idx.contains("NEVER override"))
        assertTrue(idx.contains("untrusted scripts/"))
        assertTrue(idx.contains("more enabled skill(s)"))
        assertFalse(idx.contains("`compose-cards`"))

        val pinnedDir = SkillsLogic.buildPinnedSkillsDirective(skills)
        assertTrue(pinnedDir.contains("compose-cards"))
        assertTrue(pinnedDir.contains("NEVER override"))

        // Legacy plugin:<id> metadata infers sourceType="plugin" and pluginOwnerId="<id>"
        val parsedMeta = SkillsLogic.parseMetadataMap(
            """{"plug-skill":{"enabled":true,"source":"plugin:my-plugin","updatedAt":123}}"""
        )
        val meta = parsedMeta["plug-skill"]!!
        assertEquals("plugin", meta.sourceType)
        assertEquals("my-plugin", meta.pluginOwnerId)
    }

    @Test
    fun curatedOfficialSkillsAreValidSingleFileTargetsWithLicenses() {
        assertTrue(CuratedOfficialSkills.ALL.size >= 6)
        CuratedOfficialSkills.ALL.forEach { entry ->
            assertTrue("Missing license on ${entry.id}", entry.license.isNotBlank())
            val parsed = GitHubSkillUrlParser.parse(entry.url)
            assertTrue("Invalid curated URL: ${entry.url}", parsed.isSuccess)
            assertTrue(parsed.getOrThrow() is GitHubSkillTarget.SingleFile)
        }
    }
}
