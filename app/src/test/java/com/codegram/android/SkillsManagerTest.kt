package com.codegram.android

import com.codegram.android.data.SkillFrontmatterParser
import com.codegram.android.data.SkillItem
import com.codegram.android.data.SkillsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillsManagerTest {

    @Test
    fun parsesFrontmatterAndFallbackHeadings() {
        val md = """
            ---
            name: "Android Compose Expert"
            description: "Concise Jetpack Compose OLED design guidelines."
            ---
            # Ignored Heading
            Body text here.
        """.trimIndent()
        val parsed = SkillFrontmatterParser.parse(md, "compose")
        assertEquals("Android Compose Expert", parsed.name)
        assertEquals("Concise Jetpack Compose OLED design guidelines.", parsed.description)

        val fallback = SkillFrontmatterParser.parse("# SQLite Helper\nWrites safe Room queries.", "sql-helper")
        assertEquals("SQLite Helper", fallback.name)
        assertEquals("Writes safe Room queries.", fallback.description)
    }

    @Test
    fun blocksZipSlipAndExtractsValidSkillZip() {
        assertFalse(SkillsLogic.isSafeZipEntryPath("../evil/SKILL.md"))
        assertFalse(SkillsLogic.isSafeZipEntryPath("/etc/passwd"))
        assertFalse(SkillsLogic.isSafeZipEntryPath("foo/../../bar"))
        assertTrue(SkillsLogic.isSafeZipEntryPath("my-skill/SKILL.md"))

        val badZipBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("../escape/SKILL.md"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        val dest = Files.createTempDirectory("skills_test_").toFile()
        try {
            val badRes = SkillsLogic.extractZipSkills(ByteArrayInputStream(badZipBytes), dest)
            assertTrue(badRes.isFailure)

            val goodZipBytes = ByteArrayOutputStream().also { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("Compose-UI/SKILL.md"))
                    zos.write("# Compose UI\nBuild sleek Material 3 layouts.".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()
            val goodRes = SkillsLogic.extractZipSkills(ByteArrayInputStream(goodZipBytes), dest)
            assertTrue(goodRes.isSuccess)
            assertEquals(listOf("compose-ui"), goodRes.getOrNull())
            assertTrue(dest.resolve("compose-ui/SKILL.md").isFile)
        } finally {
            dest.deleteRecursively()
        }
    }

    @Test
    fun formatsProgressiveIndexAndSlashPickerAccurately() {
        val skills = listOf(
            SkillItem("compose-ui", "Compose UI", "Sleek OLED components", enabled = true),
            SkillItem("disabled-one", "Disabled", "Must stay hidden", enabled = false)
        )
        val idx = SkillsLogic.buildProgressiveIndex(skills)
        assertTrue(idx.contains("compose-ui"))
        assertTrue(idx.contains("/root/.codegram/skills/compose-ui/SKILL.md"))
        assertFalse(idx.contains("disabled-one"))

        val enabled = skills.filter { it.enabled }
        assertNull(SkillsLogic.matchSlashQuery("http://example.com/path", enabled))
        val m = SkillsLogic.matchSlashQuery("Build screen /com", enabled)
        assertNotNull(m)
        assertEquals(listOf("compose-ui"), m!!.second.map { it.id })
        assertEquals("Build screen /compose-ui ", SkillsLogic.applySlashPick("Build screen /com", "compose-ui"))
        assertEquals(listOf("compose-ui"), SkillsLogic.detectReferencedSkills("Use /compose-ui please", enabled).map { it.id })

        assertTrue(SkillsLogic.buildGitHubImportShellCommand("https://evil.com/a/b;rm -rf /").isFailure)
        assertTrue(SkillsLogic.buildGitHubImportShellCommand("https://github.com/octocat/hello-skill").isSuccess)
    }
}
