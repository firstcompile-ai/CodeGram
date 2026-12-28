package com.codegram.android

import com.codegram.android.data.InstalledPlugin
import com.codegram.android.data.PluginManifestParser
import com.codegram.android.data.PluginVersionComparator
import com.codegram.android.data.PluginsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginsManagerTest {

    @Test
    fun validatesManifestsAndComparesVersionsCorrectly() {
        val valid = """
            {
              "id": "sqlite-helper",
              "name": "SQLite Helper",
              "version": "1.2.10",
              "runtime": "node",
              "entry": "dist/index.js",
              "mcp_tools": [{"name": "query_db", "description": "Run read query", "inputSchema": {"type": "object"}}]
            }
        """.trimIndent()
        val parsed = PluginManifestParser.parse(valid)
        assertTrue(parsed.isSuccess)
        assertEquals("sqlite-helper", parsed.getOrThrow().id)
        assertEquals(1, parsed.getOrThrow().mcpTools.size)

        // Reject forbidden HTTP/shell runtimes and traversal entries
        assertTrue(PluginManifestParser.parse("""{"id":"bad","name":"Bad","version":"1.0.0","runtime":"http","entry":"x.js"}""").isFailure)
        assertTrue(PluginManifestParser.parse("""{"id":"bad","name":"Bad","version":"1.0.0","runtime":"python3","entry":"../evil.py"}""").isFailure)

        assertTrue(PluginVersionComparator.compare("1.2.2", "1.2.10") < 0)
        assertEquals(0, PluginVersionComparator.compare("v1.0.0", "1.0.0"))
        assertTrue(PluginVersionComparator.compare("2.0.0", "1.9.9") > 0)
    }

    @Test
    fun rejectsTraversalAndRegistersBundledSkillsAndBuildsEnabledOnlyStdioConfig() {
        val tempRoot = Files.createTempDirectory("plugins_test_").toFile()
        try {
            val badZip = ByteArrayOutputStream().also { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("../manifest.json"))
                    zos.write("{}".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()
            assertTrue(PluginsLogic.extractAndInstallZip(ByteArrayInputStream(badZip), tempRoot).isFailure)

            val goodZip = ByteArrayOutputStream().also { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("manifest.json"))
                    zos.write("""{"id":"demo-mcp","name":"Demo MCP","version":"1.1.0","runtime":"python3","entry":"server.py","mcp_tools":[{"name":"ping"}]}""".toByteArray())
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("server.py"))
                    zos.write("print('ok')".toByteArray())
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("skills/helper/SKILL.md"))
                    zos.write("# Demo Helper\nHelps use Demo MCP.".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()

            val registered = mutableListOf<String>()
            val outcome = PluginsLogic.extractAndInstallZip(
                zipInput = ByteArrayInputStream(goodZip),
                pluginsRootHostDir = tempRoot,
                existingVersionProvider = { "1.0.0" },
                onRegisterSkillDir = { dir, pid ->
                    val id = "$pid-${dir.name}"
                    registered += id
                    id
                }
            ).getOrThrow()
            assertEquals("updated", outcome.action)
            assertEquals("1.0.0", outcome.previousVersion)
            assertEquals(listOf("demo-mcp-helper"), registered)

            val m = PluginManifestParser.parse(tempRoot.resolve("demo-mcp/manifest.json").readText()).getOrThrow()
            val disabledJson = PluginsLogic.buildEnabledStdioMcpConfigJson(listOf(InstalledPlugin(m, enabled = false)))
            assertEquals("[]", disabledJson.trim())
            val enabledJson = PluginsLogic.buildEnabledStdioMcpConfigJson(listOf(InstalledPlugin(m, enabled = true)))
            assertTrue(enabledJson.contains("\"command\": \"python3\""))
            assertTrue(enabledJson.contains("/root/.codegram/plugins/demo-mcp/server.py"))
            assertFalse(enabledJson.contains("http://"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
