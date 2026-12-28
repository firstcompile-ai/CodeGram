package com.codegram.android

import com.codegram.android.data.CommandSafetyValidator
import com.codegram.android.data.EncryptedPayload
import com.codegram.android.data.GitHubPluginAutoDetector
import com.codegram.android.data.GitHubRepoUrlValidator
import com.codegram.android.data.InstalledPlugin
import com.codegram.android.data.OfficialPluginPresets
import com.codegram.android.data.PluginKeyCipherBackend
import com.codegram.android.data.PluginManifest
import com.codegram.android.data.PluginSecretStore
import com.codegram.android.data.PluginsLogic
import com.codegram.android.data.RuntimeCompatibilityChecker
import com.codegram.android.data.RuntimeToolchainInfo
import com.codegram.android.data.SecretLoadStatus
import com.codegram.android.data.SecurityVerdict
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TomlMiniParser
import com.codegram.android.data.ZeroPortSecurityScanner
import com.codegram.android.pty.McpStdioClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class PluginsV2SecurityTest {

    private class InMemoryAesCipherBackend : PluginKeyCipherBackend {
        val keys = mutableMapOf<String, SecretKey>()

        private fun getOrCreate(alias: String): SecretKey = keys.getOrPut(alias) {
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        }

        override fun encrypt(alias: String, plaintext: ByteArray): EncryptedPayload {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreate(alias))
            return EncryptedPayload(
                ivB64 = Base64.getEncoder().encodeToString(cipher.iv),
                cipherTextB64 = Base64.getEncoder().encodeToString(cipher.doFinal(plaintext))
            )
        }

        override fun decrypt(alias: String, payload: EncryptedPayload): ByteArray {
            val key = keys[alias] ?: throw IllegalStateException("Key missing")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = Base64.getDecoder().decode(payload.ivB64)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(Base64.getDecoder().decode(payload.cipherTextB64))
        }

        override fun hasKey(alias: String): Boolean = keys.containsKey(alias)
        override fun deleteKey(alias: String) { keys.remove(alias) }
    }

    @Test
    fun githubUrlValidator_strictHttpsOnly() {
        val ok1 = GitHubRepoUrlValidator.validate("https://github.com/modelcontextprotocol/servers").getOrThrow()
        assertEquals("modelcontextprotocol", ok1.owner)
        assertEquals("servers", ok1.repo)
        assertEquals("https://github.com/modelcontextprotocol/servers.git", ok1.canonicalCloneUrl)

        val ok2 = GitHubRepoUrlValidator.validate("https://github.com/foo-bar/my.repo.git/").getOrThrow()
        assertEquals("foo-bar", ok2.owner)
        assertEquals("my.repo", ok2.repo)

        val rejected = listOf(
            "http://github.com/owner/repo",
            "https://user:pass@github.com/owner/repo",
            "https://github.com:443/owner/repo",
            "https://github.com/owner/repo?tab=readme",
            "https://github.com/owner/repo#top",
            "https://evil.com/owner/repo",
            "https://127.0.0.1/owner/repo",
            "https://github.com/owner/repo/tree/main",
            "https://github.com/owner/repo%2f..%2fevil",
            "https://github.com/owner/..",
            "git@github.com:owner/repo.git",
            "https://github.com/onlyowner"
        )
        rejected.forEach { bad ->
            assertTrue("Should reject $bad", GitHubRepoUrlValidator.validate(bad).isFailure)
        }

        val cloneCmd = GitHubRepoUrlValidator.buildShallowCloneCommand(ok1, "/root/.codegram/plugins/.stage")
        assertTrue(cloneCmd.contains("--depth"))
        assertTrue(cloneCmd.contains("1"))
        assertTrue(cloneCmd.contains("--no-recurse-submodules"))
        assertTrue(cloneCmd.contains("core.hooksPath=/dev/null"))
    }

    @Test
    fun commandSafety_rejectsShellInjectionEvalAndPorts() {
        assertTrue(CommandSafetyValidator.validate("npx", listOf("-y", "some-pkg@1.2.3")).allowed)
        assertTrue(CommandSafetyValidator.validate("uvx", listOf("--from", "mcp-server-fetch==2026.12.25", "mcp-server-fetch")).allowed)

        assertFalse(CommandSafetyValidator.validate("sh", listOf("-c", "id")).allowed)
        assertFalse(CommandSafetyValidator.validate("bash", listOf("-c", "echo hi")).allowed)
        assertFalse(CommandSafetyValidator.validate("node", listOf("-e", "console.log(1)")).allowed)
        assertFalse(CommandSafetyValidator.validate("python3", listOf("-c", "print(1)")).allowed)
        assertFalse(CommandSafetyValidator.validate("python3", listOf("-m", "http.server", "8080")).allowed)
        assertFalse(CommandSafetyValidator.validate("uvx", listOf("--allow-private-ips", "mcp-server-fetch")).allowed)
        assertFalse(CommandSafetyValidator.validate("uvx", listOf("--transport", "streamable-http", "x")).allowed)
        assertFalse(CommandSafetyValidator.validate("node", listOf("--port", "3000", "index.js")).allowed)
        assertFalse(CommandSafetyValidator.validate("node", listOf("../escape.js")).allowed)
        assertFalse(CommandSafetyValidator.validate("node", listOf("http://localhost:9000")).allowed)
    }

    @Test
    fun zeroPortScanner_blocksHttpSseAndListeners() {
        val cfgBad = JSONObject("""{"mcpServers":{"x":{"url":"http://127.0.0.1:4000/sse","transport":"sse"}}}""")
        assertEquals(SecurityVerdict.BLOCKED_HTTP_ONLY, ZeroPortSecurityScanner.scanConfigObject(cfgBad).verdict)

        val srcHits = listOf(
            "const s = http.createServer((req,res)=>{});",
            "new ServerSocket(9999)",
            "new SSEServerTransport('/msg', res)",
            "new StreamableHTTPServerTransport()",
            "uvicorn.run(app, host='0.0.0.0', port=8000)",
            "const ep = 'http://localhost:3123/mcp'"
        )
        srcHits.forEach { src ->
            assertEquals("Should block: $src", SecurityVerdict.BLOCKED_HTTP_ONLY, ZeroPortSecurityScanner.scanText(src).verdict)
        }
        assertEquals(SecurityVerdict.SAFE_STDIO, ZeroPortSecurityScanner.scanText("console.log('stdio ready');").verdict)
    }

    @Test
    fun autoDetector_priorityManifestMcpPackagePyProjectAndSkills() {
        val tmp = Files.createTempDirectory("cg_detect_").toFile()
        try {
            // 1. pyproject.toml via TomlMiniParser (inline table + multiline array + comments)
            val pyRepo = File(tmp, "pyrepo").apply { mkdirs() }
            File(pyRepo, "pyproject.toml").writeText(
                """
                # Sample pyproject
                [build-system]
                requires = [
                    "hatchling>=1.25", # comment
                ]
                build-backend = "hatchling.build"

                [project]
                name = "sample-py-mcp"
                version = "0.4.2"
                description = "Sample python server"
                requires-python = ">=3.11.5"
                license = { text = "MIT" }

                [project.scripts]
                sample-py-mcp = "sample_py_mcp:main"
                """.trimIndent()
            )
            val doc = TomlMiniParser.parse(File(pyRepo, "pyproject.toml").readText()).getOrThrow()
            assertEquals("hatchling.build", doc.table("build-system")["build-backend"])
            val pyPlan = GitHubPluginAutoDetector.inspect(pyRepo, "pyrepo").getOrThrow()
            assertEquals("pyproject.toml", pyPlan.entrypointSource)
            assertEquals("MIT", pyPlan.license)
            assertEquals(SecurityVerdict.MANUAL_REVIEW_REQUIRED, pyPlan.verdict)
            assertTrue(pyPlan.pythonBuildBackendWarning.contains("hatchling.build"))

            // 2. package.json with lifecycle script (never executed) and bundled skill
            val nodeRepo = File(tmp, "noderepo").apply { mkdirs() }
            File(nodeRepo, "dist").mkdirs()
            File(nodeRepo, "dist/index.js").writeText("console.log('ok');\n")
            File(nodeRepo, "package.json").writeText(
                """{"name":"@org/sample-node","version":"1.3.0","license":"Apache-2.0","bin":{"sample":"dist/index.js"},"scripts":{"postinstall":"echo bad"}}"""
            )
            File(nodeRepo, "skills/helper").mkdirs()
            File(nodeRepo, "skills/helper/SKILL.md").writeText("---\nname: helper\n---\nbody\n")
            val nodePlan = GitHubPluginAutoDetector.inspect(nodeRepo, "noderepo").getOrThrow()
            assertEquals("package.json", nodePlan.entrypointSource)
            assertEquals("Apache-2.0", nodePlan.license)
            assertEquals(SecurityVerdict.SAFE_STDIO, nodePlan.verdict)
            assertTrue(nodePlan.securityFindings.any { it.contains("postinstall") })
            assertEquals(listOf("skills/helper"), nodePlan.discoveredSkillRelPaths)

            // 3. mcp.json takes priority over package.json
            File(nodeRepo, "mcp.json").writeText(
                """{"mcpServers":{"sample":{"command":"node","args":["dist/index.js"]}}}"""
            )
            val mcpPlan = GitHubPluginAutoDetector.inspect(nodeRepo, "noderepo").getOrThrow()
            assertEquals("mcp.json", mcpPlan.entrypointSource)

            // 4. manifest.json takes priority over mcp.json
            File(nodeRepo, "manifest.json").writeText(
                """{"id":"sample","name":"Sample","version":"2.0.0","runtime":"node","entry":"dist/index.js","license":"MIT"}"""
            )
            val mPlan = GitHubPluginAutoDetector.inspect(nodeRepo, "noderepo").getOrThrow()
            assertEquals("manifest.json", mPlan.entrypointSource)
            assertEquals("2.0.0", mPlan.version)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun mcpClient_framingModernDiscoverLegacyFallbackPaginationAndRedaction() {
        // Strict framing checks
        assertTrue(McpStdioClient.parseJsonRpcFrame("Content-Length: 42").isFailure)
        assertTrue(McpStdioClient.parseJsonRpcFrame("{broken json").isFailure)
        assertTrue(McpStdioClient.parseJsonRpcFrame("""{"jsonrpc":"1.0","id":1}""").isFailure)
        assertTrue(McpStdioClient.responseMatchesId(JSONObject("""{"jsonrpc":"2.0","id":2}"""), 2))
        assertFalse(McpStdioClient.responseMatchesId(JSONObject("""{"jsonrpc":"2.0","id":3}"""), 2))

        // Modern 2026-07-28 server/discover + 2-page tools/list pagination + secret redaction
        val clientToServerIn = PipedInputStream()
        val clientToServerOut = PipedOutputStream(clientToServerIn)
        val serverToClientIn = PipedInputStream()
        val serverToClientOut = PipedOutputStream(serverToClientIn)
        val serverThread = Thread {
            val reader = clientToServerIn.bufferedReader(Charsets.UTF_8)
            val writer = serverToClientOut.bufferedWriter(Charsets.UTF_8)
            val req1 = JSONObject(reader.readLine())
            assertEquals("server/discover", req1.getString("method"))
            assertEquals("2026-07-28", req1.getJSONObject("params").getJSONObject("_meta").getString("io.modelcontextprotocol/protocolVersion"))
            // Emit notification first (client must skip cleanly)
            writer.write("""{"jsonrpc":"2.0","method":"notifications/log","params":{"msg":"boot"}}""" + "\n")
            writer.write(
                """{"jsonrpc":"2.0","id":${req1.getInt("id")},"result":{"supportedVersions":["2026-07-28"],"_meta":{"io.modelcontextprotocol/serverInfo":{"name":"modern-srv","version":"1.0"}}}}""" + "\n"
            )
            writer.flush()
            val req2 = JSONObject(reader.readLine())
            assertEquals("tools/list", req2.getString("method"))
            writer.write("""{"jsonrpc":"2.0","id":${req2.getInt("id")},"result":{"tools":[{"name":"t1","description":"uses SECRET_TOKEN_123"}],"nextCursor":"p2"}}""" + "\n")
            writer.flush()
            val req3 = JSONObject(reader.readLine())
            assertEquals("p2", req3.getJSONObject("params").getString("cursor"))
            writer.write("""{"jsonrpc":"2.0","id":${req3.getInt("id")},"result":{"tools":[{"name":"t2","description":"second"}]}}""" + "\n")
            writer.flush()
        }.apply { isDaemon = true; start() }

        val modernRes = McpStdioClient.performHealthCheck(
            stdout = serverToClientIn,
            stdin = clientToServerOut,
            stderr = "boot stderr with SECRET_TOKEN_123".byteInputStream(Charsets.UTF_8),
            secretValuesToRedact = listOf("SECRET_TOKEN_123"),
            startupTimeoutMs = 3_000L,
            responseTimeoutMs = 3_000L,
            totalTimeoutMs = 6_000L
        )
        serverThread.join(1_000L)
        assertTrue(modernRes.connected)
        assertEquals("2026-07-28", modernRes.protocolVersion)
        assertEquals("modern-srv", modernRes.serverName)
        assertEquals(2, modernRes.toolCount)
        assertFalse(modernRes.tools[0].description.contains("SECRET_TOKEN_123"))
        assertTrue(modernRes.tools[0].description.contains("[REDACTED]"))
        assertFalse(modernRes.sanitizedStderr.contains("SECRET_TOKEN_123"))

        // Legacy 2025-11-25 fallback when server/discover returns -32601
        val lcIn = PipedInputStream(); val lcOut = PipedOutputStream(lcIn)
        val lsIn = PipedInputStream(); val lsOut = PipedOutputStream(lsIn)
        val legacyThread = Thread {
            val r = lcIn.bufferedReader(Charsets.UTF_8)
            val w = lsOut.bufferedWriter(Charsets.UTF_8)
            val r1 = JSONObject(r.readLine()) // server/discover -> method not found
            w.write("""{"jsonrpc":"2.0","id":${r1.getInt("id")},"error":{"code":-32601,"message":"Method not found"}}""" + "\n")
            w.flush()
            val r2 = JSONObject(r.readLine()) // initialize
            assertEquals("initialize", r2.getString("method"))
            w.write("""{"jsonrpc":"2.0","id":${r2.getInt("id")},"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{}},"serverInfo":{"name":"legacy-srv","version":"0.9"}}}""" + "\n")
            w.flush()
            val n1 = JSONObject(r.readLine()) // notifications/initialized
            assertEquals("notifications/initialized", n1.getString("method"))
            val r3 = JSONObject(r.readLine()) // tools/list
            w.write("""{"jsonrpc":"2.0","id":${r3.getInt("id")},"result":{"tools":[{"name":"only_tool"}]}}""" + "\n")
            w.flush()
        }.apply { isDaemon = true; start() }

        val legacyRes = McpStdioClient.performHealthCheck(
            stdout = lsIn,
            stdin = lcOut,
            startupTimeoutMs = 3_000L,
            responseTimeoutMs = 3_000L,
            totalTimeoutMs = 6_000L
        )
        legacyThread.join(1_000L)
        assertTrue(legacyRes.connected)
        assertEquals("2025-11-25", legacyRes.protocolVersion)
        assertEquals("legacy-srv", legacyRes.serverName)
        assertEquals(1, legacyRes.toolCount)
    }

    @Test
    fun secretStore_perPluginAliasesNoPlaintextCorruptAndMissingKey() {
        val tmp = Files.createTempDirectory("cg_secrets_").toFile()
        try {
            val backend = InMemoryAesCipherBackend()
            val store = PluginSecretStore(tmp, backend)
            assertNotEquals(store.keyAliasFor("alpha"), store.keyAliasFor("beta"))

            assertTrue(store.upsertSecret("alpha", "API_KEY", "sk-super-secret-value").isSuccess)
            assertEquals(listOf("API_KEY"), store.listSecretKeys("alpha"))
            val diskRaw = File(tmp, "alpha.enc.json").readText(Charsets.UTF_8)
            assertFalse("Plaintext must never touch disk", diskRaw.contains("sk-super-secret-value"))
            assertEquals("sk-super-secret-value", store.loadForSpawn("alpha").secrets["API_KEY"])

            // Corrupted ciphertext handled gracefully
            val corruptObj = JSONObject(diskRaw).put("ct", Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4)))
            File(tmp, "alpha.enc.json").writeText(corruptObj.toString(), Charsets.UTF_8)
            assertEquals(SecretLoadStatus.CORRUPTED_CIPHERTEXT, store.loadForSpawn("alpha").status)

            // Missing keystore alias handled gracefully
            backend.deleteKey(store.keyAliasFor("alpha"))
            assertEquals(SecretLoadStatus.KEY_MISSING_OR_INVALID, store.loadForSpawn("alpha").status)

            // Uninstall deletes record & alias
            store.upsertSecret("beta", "TOKEN", "tok-987654").getOrThrow()
            assertTrue(backend.hasKey(store.keyAliasFor("beta")))
            store.deletePluginSecrets("beta")
            assertFalse(backend.hasKey(store.keyAliasFor("beta")))
            assertFalse(File(tmp, "beta.enc.json").exists())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun scopeFilteringNamespacingAndPresetCompatibility() {
        val pChat = InstalledPlugin(
            manifest = PluginManifest("chat-only", "Chat", "1.0.0", runtime = "node", entry = "a.js"),
            enabled = true, chatEnabled = true, taskEnabled = false
        )
        val pTask = InstalledPlugin(
            manifest = PluginManifest("task-only", "Task", "1.0.0", runtime = "python3", entry = "b.py"),
            enabled = true, chatEnabled = false, taskEnabled = true
        )
        val pOff = InstalledPlugin(
            manifest = PluginManifest("disabled", "Off", "1.0.0", runtime = "node", entry = "c.js"),
            enabled = false, chatEnabled = true, taskEnabled = true
        )
        val pReview = InstalledPlugin(
            manifest = PluginManifest("rev", "Rev", "1.0.0", runtime = "node", entry = "d.js"),
            enabled = true, manualReviewRequired = true
        )
        val pPort = InstalledPlugin(
            manifest = PluginManifest("port", "Port", "1.0.0", runtime = "node", entry = "e.js"),
            enabled = true, healthStatus = "blocked_port"
        )
        val all = listOf(pChat, pTask, pOff, pReview, pPort)
        assertEquals(listOf("chat-only"), PluginsLogic.filterActiveForTurn(all, SessionMode.CHAT).map { it.manifest.id })
        assertEquals(listOf("task-only"), PluginsLogic.filterActiveForTurn(all, SessionMode.TASK).map { it.manifest.id })
        assertEquals("mcp__chat-only__search", PluginsLogic.namespaceToolName("chat-only", "search"))

        // Verified preset compatibility on current PRoot Node 22 / Python 3.12 without uvx
        val node22Info = RuntimeToolchainInfo(nodeVersion = "v22.14.0", pythonVersion = "3.12.3", hasNpx = true, hasUvx = false, probed = true)
        val fbPreset = OfficialPluginPresets.byId("firebase-mcp")!!
        assertTrue(fbPreset.args.contains("auth,firestore,database,crashlytics"))
        assertTrue(RuntimeCompatibilityChecker.checkPreset(fbPreset, node22Info).compatible)

        val memPreset = OfficialPluginPresets.byId("mcp-server-memory")!!
        val memCheck = RuntimeCompatibilityChecker.checkPreset(memPreset, node22Info)
        assertFalse(memCheck.compatible)
        assertTrue(memCheck.statusBadge.contains("Node 24+"))

        val fetchPreset = OfficialPluginPresets.byId("mcp-server-fetch")!!
        val fetchCheck = RuntimeCompatibilityChecker.checkPreset(fetchPreset, node22Info)
        assertFalse(fetchCheck.compatible)
        assertTrue(fetchCheck.warningMessage.contains("uvx"))

        // Update warning when installed version differs from pinned preset
        assertTrue(RuntimeCompatibilityChecker.buildUpdateWarning("15.0.0", fbPreset.pinnedVersion).contains("Update available"))
        assertEquals("", RuntimeCompatibilityChecker.buildUpdateWarning(fbPreset.pinnedVersion, fbPreset.pinnedVersion))

        // Static skill-ownership & uninstall contract check
        val pmFile = listOf(
            File("src/main/java/com/codegram/android/data/PluginsManager.kt"),
            File("app/src/main/java/com/codegram/android/data/PluginsManager.kt")
        ).first { it.exists() }.readText()
        assertTrue(pmFile.contains("if (skillMeta[sid]?.source == ownerTag)"))
        assertTrue(pmFile.contains("existingOwner != ownerTag"))
        assertTrue(pmFile.contains("secretStore?.deletePluginSecrets(pluginId)"))
    }
}
