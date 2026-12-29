package com.codegram.android

import com.codegram.android.data.CliWrapperManager
import com.codegram.android.data.CommandSafetyValidator
import com.codegram.android.data.EncryptedPayload
import com.codegram.android.data.GitHubPluginAutoDetector
import com.codegram.android.data.GitHubRepoUrlValidator
import com.codegram.android.data.InstalledPlugin
import com.codegram.android.data.IsolatedRuntimes
import com.codegram.android.data.OfficialPluginPresets
import com.codegram.android.data.PluginKeyCipherBackend
import com.codegram.android.data.PluginManifest
import com.codegram.android.data.PluginSecretStore
import com.codegram.android.data.PluginsLogic
import com.codegram.android.data.PresetInstallLogic
import com.codegram.android.data.PresetInstallState
import com.codegram.android.data.PresetInstallTransitions
import com.codegram.android.data.RuntimeCompatibilityChecker
import com.codegram.android.data.RuntimeToolchainInfo
import com.codegram.android.data.SecretLoadStatus
import com.codegram.android.data.SecurityVerdict
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TomlMiniParser
import com.codegram.android.data.ZeroPortSecurityScanner
import com.codegram.android.pty.McpStdioClient
import com.codegram.android.runtime.RuntimeEnvironment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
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

    private fun killTestProcessTree(p: Process, marker: String) {
        val ppidByPid = mutableMapOf<Int, Int>()
        val roots = mutableSetOf<Int>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val cmdline = runCatching { File(dir, "cmdline").readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
            if (marker.isNotBlank() && cmdline.contains(marker)) roots.add(pid)
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val rp = stat.lastIndexOf(')')
            if (rp >= 0) {
                val parts = stat.substring(rp + 2).trim().split(Regex("\\s+"))
                parts.getOrNull(1)?.toIntOrNull()?.let { ppidByPid[pid] = it }
            }
        }
        val killSet = roots.toMutableSet()
        var changed = true
        while (changed) {
            changed = false
            ppidByPid.forEach { (pid, ppid) ->
                if (ppid in killSet && killSet.add(pid)) changed = true
            }
        }
        if (killSet.isNotEmpty()) {
            val cmd = "kill -9 " + killSet.joinToString(" ")
            runCatching { ProcessBuilder("sh", "-c", cmd).start().waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
        }
        runCatching { p.destroyForcibly() }
    }

    private fun isTestPidAlive(pid: Int): Boolean {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return false
        val rp = stat.lastIndexOf(')')
        if (rp < 0) return false
        val state = stat.substring(rp + 2).trim().split(Regex("\\s+")).firstOrNull()
        return state != null && state != "Z"
    }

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

    @Test
    fun directBinaryInvocationExtendedTimeoutsAndSharedAuthEnv() {
        assertEquals(15_000L, McpStdioClient.STARTUP_TIMEOUT_MS)
        assertEquals(15_000L, McpStdioClient.RESPONSE_TIMEOUT_MS)
        assertEquals(35_000L, McpStdioClient.TOTAL_TIMEOUT_MS)

        val rootfs = Files.createTempDirectory("cg_rt_").toFile()
        try {
            // Isolated runtime binaries are approved; arbitrary paths remain rejected
            assertTrue(CommandSafetyValidator.validate(IsolatedRuntimes.NODE24_GUEST_BIN, listOf(IsolatedRuntimes.MEMORY_JS_GUEST_PATH)).allowed)
            assertTrue(CommandSafetyValidator.validate(IsolatedRuntimes.UVX_GUEST_BIN, listOf("--from", "mcp-server-fetch==2026.12.25", "mcp-server-fetch")).allowed)
            assertFalse(CommandSafetyValidator.validate("/tmp/evil-node", listOf("x.js")).allowed)

            // Fallback to npx before cached JS exists
            val fbFallback = IsolatedRuntimes.resolveDirectLaunch(
                presetId = "firebase-mcp",
                fallbackCommand = "npx",
                fallbackArgs = listOf("-y", "firebase-tools@16.0.1", "mcp", "--only", "auth,firestore,database,crashlytics"),
                rootfsDir = rootfs
            )
            assertEquals("npx", fbFallback.first)
            assertTrue(IsolatedRuntimes.buildFirebaseLoginCommand(rootfs).contains("login --no-localhost"))

            // Direct cached firebase.js invocation once installed
            val fbJs = File(rootfs, IsolatedRuntimes.FIREBASE_JS_GUEST_PATH.removePrefix("/"))
            fbJs.parentFile?.mkdirs()
            fbJs.writeText("// stub")
            val fbDirect = IsolatedRuntimes.resolveDirectLaunch(
                presetId = "firebase-mcp",
                fallbackCommand = "npx",
                fallbackArgs = listOf("-y", "firebase-tools@16.0.1"),
                rootfsDir = rootfs
            )
            assertEquals("node", fbDirect.first)
            assertEquals(IsolatedRuntimes.FIREBASE_JS_GUEST_PATH, fbDirect.second[0])
            assertTrue(fbDirect.second.contains("auth,firestore,database,crashlytics"))
            assertTrue(IsolatedRuntimes.buildFirebaseLoginCommand(rootfs).startsWith("node "))

            // Isolated uvx & Node 24 direct resolution
            val uvxFile = File(rootfs, IsolatedRuntimes.UVX_GUEST_BIN.removePrefix("/"))
            uvxFile.parentFile?.mkdirs(); uvxFile.writeText("#!/bin/sh")
            val fetchDirect = IsolatedRuntimes.resolveDirectLaunch(
                presetId = "mcp-server-fetch",
                fallbackCommand = "uvx",
                fallbackArgs = emptyList(),
                rootfsDir = rootfs
            )
            assertEquals(IsolatedRuntimes.UVX_GUEST_BIN, fetchDirect.first)
            assertFalse(fetchDirect.second.contains("--allow-private-ips"))

            val node24File = File(rootfs, IsolatedRuntimes.NODE24_GUEST_BIN.removePrefix("/"))
            node24File.parentFile?.mkdirs(); node24File.writeText("")
            val memJsFile = File(rootfs, IsolatedRuntimes.MEMORY_JS_GUEST_PATH.removePrefix("/"))
            memJsFile.parentFile?.mkdirs(); memJsFile.writeText("// mem")
            val memDirect = IsolatedRuntimes.resolveDirectLaunch(
                presetId = "mcp-server-memory",
                fallbackCommand = "npx",
                fallbackArgs = emptyList(),
                rootfsDir = rootfs,
                runtimeInfo = RuntimeToolchainInfo(nodeVersion = "v22.14.0", probed = true)
            )
            assertEquals(IsolatedRuntimes.NODE24_GUEST_BIN, memDirect.first)
            assertEquals(listOf(IsolatedRuntimes.MEMORY_JS_GUEST_PATH), memDirect.second)

            // Live turn MCP payload always includes HOME + XDG_CONFIG_HOME + MEMORY_FILE_PATH
            val memPlugin = InstalledPlugin(
                manifest = PluginManifest("mcp-server-memory", "Memory MCP", "2.2.4", runtime = "node", entry = "preset_entry.json"),
                enabled = true,
                chatEnabled = true,
                taskEnabled = true,
                command = IsolatedRuntimes.NODE24_GUEST_BIN,
                args = listOf(IsolatedRuntimes.MEMORY_JS_GUEST_PATH),
                persistentDataDir = OfficialPluginPresets.MEMORY_DATA_GUEST_PATH
            )
            val payload = PluginsLogic.buildTurnMcpPayload(
                plugins = listOf(memPlugin),
                sessionMode = SessionMode.CHAT,
                secretProvider = { emptyMap() }
            )
            assertEquals(1, payload.length())
            val envArr = payload.getJSONObject(0).getJSONArray("env")
            val envMap = (0 until envArr.length()).associate {
                val o = envArr.getJSONObject(it)
                o.getString("name") to o.getString("value")
            }
            assertEquals("/root", envMap["HOME"])
            assertEquals("/root/.config", envMap["XDG_CONFIG_HOME"])
            assertEquals(OfficialPluginPresets.MEMORY_DATA_GUEST_PATH, envMap["MEMORY_FILE_PATH"])
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun presetInstaller_createsExecutableRuntimeWrapperOnPath() {
        val rootfs = Files.createTempDirectory("cg_fbwrap_").toFile()
        try {
            val jsPath = IsolatedRuntimes.FIREBASE_JS_GUEST_PATH
            val expected = "#!/bin/sh\nexec node $jsPath \"\$@\"\n"
            assertEquals(expected, IsolatedRuntimes.buildFirebaseWrapperScript(jsPath))
            val wrapper = IsolatedRuntimes.writeFirebaseWrapper(rootfs, jsPath)
            assertEquals(
                File(rootfs, IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH.removePrefix("/")),
                wrapper
            )
            assertTrue(wrapper.isFile)
            assertTrue(wrapper.canExecute())
            assertEquals(expected, wrapper.readText())
            assertTrue(IsolatedRuntimes.DEFAULT_INSTALL_PATH.split(":").contains("/usr/local/bin"))
            assertEquals("/usr/local/bin/firebase", IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH)

            // Cached entrypoint on disk is discovered and refreshed idempotently.
            val jsFile = File(rootfs, jsPath.removePrefix("/"))
            jsFile.parentFile?.mkdirs()
            jsFile.writeText("// stub", Charsets.UTF_8)
            val refreshed = IsolatedRuntimes.refreshCliWrappers(rootfs)
            assertTrue(
                refreshed.any {
                    it.name == IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH.substringAfterLast('/')
                }
            )
            assertTrue(wrapper.canExecute())
            assertEquals(expected, wrapper.readText())
            IsolatedRuntimes.refreshCliWrappers(rootfs)
            assertTrue(wrapper.canExecute())
            assertEquals(expected, wrapper.readText())
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun genericRuntimeCliWrappers_areExecutableAndNeverClobberForeignBins() {
        val rootfs = Files.createTempDirectory("cg_cliwrap_").toFile()
        try {
            val runtimeBin = File(rootfs, "root/.codegram/runtimes/vercel/node_modules/.bin/vercel")
            runtimeBin.parentFile?.mkdirs()
            runtimeBin.writeText("#!/usr/bin/env node\nconsole.log('vercel')\n", Charsets.UTF_8)
            runtimeBin.setExecutable(true, false)

            val localBin = File(rootfs, "root/.local/bin/gh")
            localBin.parentFile?.mkdirs()
            localBin.writeText("#!/bin/sh\necho gh\n", Charsets.UTF_8)
            localBin.setExecutable(true, false)

            val usrLocal = File(rootfs, "usr/local/bin").apply { mkdirs() }
            val foreign = File(usrLocal, "netlify")
            foreign.writeText("#!/bin/sh\necho real-netlify\n", Charsets.UTF_8)
            foreign.setExecutable(true, false)

            val results = CliWrapperManager.refresh(rootfs)
            val vercelWrapper = File(usrLocal, "vercel")
            assertTrue(vercelWrapper.isFile && vercelWrapper.canExecute())
            assertTrue(vercelWrapper.readText().contains(CliWrapperManager.WRAPPER_MARKER))
            assertTrue(vercelWrapper.readText().contains("exec node '/root/.codegram/runtimes/vercel/node_modules/.bin/vercel'"))
            assertTrue(results.any { it.name == "vercel" })

            val ghWrapper = File(usrLocal, "gh")
            assertTrue(ghWrapper.isFile && ghWrapper.canExecute())
            assertTrue(ghWrapper.readText().contains("exec '/root/.local/bin/gh'"))

            // Foreign binary is preserved byte-for-byte and never marked as managed.
            assertEquals("#!/bin/sh\necho real-netlify\n", foreign.readText())
            assertFalse(foreign.readText().contains(CliWrapperManager.WRAPPER_MARKER))

            // Idempotent refresh leaves managed shims executable and does not duplicate work.
            val second = CliWrapperManager.refresh(rootfs)
            assertTrue(second.none { it.created || it.updated })
            assertTrue(vercelWrapper.canExecute())
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun sharedRuntimeEnvironment_matchesAcrossTerminalAgentAndMcp() {
        val shared = RuntimeEnvironment.sharedGuestEnv()
        assertEquals("/root", shared["HOME"])
        assertEquals("/root/.config", shared["XDG_CONFIG_HOME"])
        assertEquals("/root/.cache", shared["XDG_CACHE_HOME"])
        assertEquals("/root/.npm", shared["npm_config_cache"])
        assertEquals("/root/.npm", shared["NPM_CONFIG_CACHE"])
        assertEquals("/root/.cache/uv", shared["UV_CACHE_DIR"])
        assertEquals("/root/.cache/pip", shared["PIP_CACHE_DIR"])
        assertTrue(shared["PATH"]!!.split(":").contains("/usr/local/bin"))
        assertTrue(shared["PATH"]!!.split(":").contains("/root/.local/bin"))
        assertEquals(RuntimeEnvironment.GUEST_PATH, IsolatedRuntimes.DEFAULT_INSTALL_PATH)

        val memPlugin = InstalledPlugin(
            manifest = PluginManifest("mcp-server-memory", "Memory MCP", "2.2.4", runtime = "node", entry = "preset_entry.json"),
            enabled = true,
            command = IsolatedRuntimes.NODE24_GUEST_BIN,
            args = listOf(IsolatedRuntimes.MEMORY_JS_GUEST_PATH)
        )
        val payload = PluginsLogic.buildTurnMcpPayload(
            plugins = listOf(memPlugin),
            sessionMode = SessionMode.CHAT,
            secretProvider = { emptyMap() }
        )
        val envArr = payload.getJSONObject(0).getJSONArray("env")
        val envMap = (0 until envArr.length()).associate {
            val o = envArr.getJSONObject(it)
            o.getString("name") to o.getString("value")
        }
        shared.forEach { (k, v) -> assertEquals("MCP env mismatch for $k", v, envMap[k]) }

        val stdioConfig = org.json.JSONArray(
            PluginsLogic.buildEnabledStdioMcpConfigJson(
                plugins = listOf(memPlugin),
                launchResolver = { IsolatedRuntimes.NODE24_GUEST_BIN to listOf(IsolatedRuntimes.MEMORY_JS_GUEST_PATH) }
            )
        )
        val cfgEnv = stdioConfig.getJSONObject(0).getJSONArray("env")
        val cfgMap = (0 until cfgEnv.length()).associate {
            val o = cfgEnv.getJSONObject(it)
            o.getString("name") to o.getString("value")
        }
        shared.forEach { (k, v) -> assertEquals("stdio MCP env mismatch for $k", v, cfgMap[k]) }

        fun asset(name: String): String =
            listOf(File("src/main/assets/runtime/$name"), File("app/src/main/assets/runtime/$name"))
                .first { it.exists() }
                .readText()

        assertTrue(asset("codegram_env.py").contains("SHARED_GUEST_ENV"))
        assertTrue(asset("pty_shell.py").contains("apply_shared_env"))
        assertTrue(asset("agent_stdio_runner.py").contains("apply_shared_env"))
        assertTrue(asset("agy_acp_client.py").contains("shared_env_for_mcp"))
        assertTrue(asset("plugin_mcp_supervisor.py").contains("apply_shared_env"))
        assertTrue(asset("codegram-open-url").isNotBlank())
        assertTrue(asset("termux-open-url").contains("codegram-open-url"))
        val prootSrc = listOf(
            File("src/main/java/com/codegram/android/runtime/PRootLauncher.kt"),
            File("app/src/main/java/com/codegram/android/runtime/PRootLauncher.kt")
        ).first { it.exists() }.readText()
        assertTrue(prootSrc.contains("RuntimeEnvironment.sharedGuestEnv()"))
        assertTrue(prootSrc.contains("IsolatedRuntimes.refreshCliWrappers(rootfsDir)"))
        assertTrue(prootSrc.contains("codegram_env.py"))
        assertTrue(prootSrc.contains("codegram-open-url"))
    }

    @Test
    fun runtimeChecksumsUrlsPresetStatesAndPermissionContracts() {
        // Strict HTTPS host allowlist
        assertTrue(IsolatedRuntimes.isApprovedDownloadUrl(IsolatedRuntimes.UV_TARBALL_URL))
        assertTrue(IsolatedRuntimes.isApprovedDownloadUrl(IsolatedRuntimes.NODE24_TARBALL_URL))
        assertFalse(IsolatedRuntimes.isApprovedDownloadUrl("http://nodejs.org/dist/v24.24.0/node.tar.xz"))
        assertFalse(IsolatedRuntimes.isApprovedDownloadUrl("https://evil.example/uv.tar.gz"))

        // Checksum parsing & mismatch rejection
        val validSha = "1d72b6c0f94bed300f455af7a57c373b1b899cf6768c51176b336a200db5de31"
        val nodeSums = """
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  node-v24.24.0-linux-x64.tar.xz
            $validSha  node-v24.24.0-linux-arm64.tar.xz
        """.trimIndent()
        assertEquals(
            validSha,
            IsolatedRuntimes.parseExpectedSha256(nodeSums, IsolatedRuntimes.NODE24_ARCHIVE_NAME).getOrThrow()
        )
        assertEquals(
            validSha,
            IsolatedRuntimes.parseExpectedSha256("$validSha *${IsolatedRuntimes.UV_ARCHIVE_NAME}", IsolatedRuntimes.UV_ARCHIVE_NAME).getOrThrow()
        )
        assertTrue(IsolatedRuntimes.parseExpectedSha256("not-a-hash file.tar.gz", "file.tar.gz").isFailure)
        assertTrue(IsolatedRuntimes.parseExpectedSha256(nodeSums, "missing-file.tar.xz").isFailure)

        val tmpFile = Files.createTempFile("cg_sha_", ".bin").toFile()
        try {
            tmpFile.writeText("hello-checksum")
            val realHash = IsolatedRuntimes.computeSha256Hex(tmpFile)
            assertTrue(IsolatedRuntimes.verifyFileSha256(tmpFile, realHash))
            assertFalse(IsolatedRuntimes.verifyFileSha256(tmpFile, "0".repeat(64)))
        } finally {
            tmpFile.delete()
        }

        // PresetInstallState model checks
        assertTrue(PresetInstallState.Idle is PresetInstallState)
        assertEquals(45, PresetInstallState.Installing("Downloading...", 45).percent)
        assertEquals("HTTP 404", PresetInstallState.Failed("HTTP 404").errorMessage)

        // ACP permission routing & factual denial contract checks
        val acpPy = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }.readText()
        assertTrue(acpPy.contains("def is_safe_skill_read_path"))
        assertTrue(acpPy.contains("def is_mcp_tool_call"))
        assertTrue(acpPy.contains("def format_permission_denied_message"))
        assertTrue(acpPy.contains("XDG_CONFIG_HOME"))
        assertFalse(acpPy.contains("Permission denied — the command or action was not executed."))

        // Clean preset card contract: 48dp vector icon buttons, zero dead disabled Install text
        val screenKt = listOf(
            File("src/main/java/com/codegram/android/ui/settings/PluginsManagerScreen.kt"),
            File("app/src/main/java/com/codegram/android/ui/settings/PluginsManagerScreen.kt")
        ).first { it.exists() }.readText()
        assertTrue(screenKt.contains("R.drawable.ic_download"))
        assertTrue(screenKt.contains("R.drawable.ic_refresh"))
        assertTrue(screenKt.contains("R.drawable.ic_login"))
        assertTrue(screenKt.contains("Modifier.size(48.dp)"))
        assertFalse(screenKt.contains("compat.warningMessage"))
    }

    @Test
    fun presetInstaller_createsExecutableFirebaseWrapperOnPath() {
        val rootfs = Files.createTempDirectory("cg_fbwrap_").toFile()
        try {
            val jsPath = IsolatedRuntimes.FIREBASE_JS_GUEST_PATH
            val expected = "#!/bin/sh\nexec node $jsPath \"\$@\"\n"
            assertEquals(expected, IsolatedRuntimes.buildFirebaseWrapperScript(jsPath))
            val wrapper = IsolatedRuntimes.writeFirebaseWrapper(rootfs, jsPath)
            assertEquals(
                File(rootfs, IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH.removePrefix("/")),
                wrapper
            )
            assertTrue(wrapper.isFile)
            assertTrue(wrapper.canExecute())
            assertEquals(expected, wrapper.readText())
            assertTrue(IsolatedRuntimes.DEFAULT_INSTALL_PATH.split(":").contains("/usr/local/bin"))
            assertEquals("/usr/local/bin/firebase", IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH)
            // Re-writing is idempotent and keeps the executable bit.
            val again = IsolatedRuntimes.writeFirebaseWrapper(rootfs, jsPath)
            assertTrue(again.canExecute())
            assertEquals(expected, again.readText())
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun presetInstaller_parsesAnsiCarriageReturnsAndBrailleSpinners() {
        val raw = "\u001B[32m\u280B\u001B[0m npm http fetch GET 200 https://registry.npmjs.org/firebase-tools 123ms\r"
        assertEquals(
            "npm http fetch GET 200 https://registry.npmjs.org/firebase-tools 123ms",
            PresetInstallLogic.sanitizeLogLine(raw)
        )
        val split = PresetInstallLogic.splitCleanLines(
            "\u280B\u001B[2Kprogress 10%\rprogress 50%\r\n\u001B[31mERR\u001B[0m"
        )
        assertEquals(listOf("progress 10%", "progress 50%", "ERR"), split)

        val streamed = mutableListOf<String>()
        val input = ByteArrayInputStream(
            "\u001B[33m\u28FF\u001B[0mDownloading packages...\r\n\u001B[32madded 580 packages\u001B[0m\n"
                .toByteArray(Charsets.UTF_8)
        )
        PresetInstallLogic.readCleanLines(input) { streamed.add(it) }
        assertEquals(listOf("Downloading packages...", "added 580 packages"), streamed)

        val logs = mutableListOf<String>()
        repeat(PresetInstallLogic.MAX_LOG_LINES + 5) { i ->
            PresetInstallLogic.appendLogLine(logs, "line $i")
        }
        assertEquals(PresetInstallLogic.MAX_LOG_LINES, logs.size)
        assertEquals("line ${PresetInstallLogic.MAX_LOG_LINES + 4}", logs.last())

        // Shared clean env, non-interactive npm flags and short package label.
        val env = IsolatedRuntimes.buildSharedInstallEnv()
        assertEquals("/root", env["HOME"])
        assertEquals(IsolatedRuntimes.NPM_CACHE_GUEST_DIR, env["npm_config_cache"])
        assertEquals(IsolatedRuntimes.DEFAULT_INSTALL_PATH, env["PATH"])
        assertEquals("1", env["NO_COLOR"])
        assertEquals("false", env["npm_config_progress"])
        assertEquals(IsolatedRuntimes.UV_CACHE_GUEST_DIR, env["UV_CACHE_DIR"])
        val cmd = IsolatedRuntimes.buildNpmInstallCommand("npm", "/root/.codegram/runtimes/firebase", "firebase-tools@16.0.1")
        assertTrue(cmd.containsAll(listOf("install", "--prefix", "--no-audit", "--no-fund", "--ignore-scripts", "--omit=dev")))
        assertTrue(cmd.contains("firebase-tools@16.0.1"))
        assertEquals("server-memory", IsolatedRuntimes.compactPackageLabel("@modelcontextprotocol/server-memory"))
        assertEquals("firebase-tools", IsolatedRuntimes.compactPackageLabel("firebase-tools"))
        assertTrue(IsolatedRuntimes.buildFetchPrewarmCommand("uvx").contains("mcp-server-fetch==2026.12.25"))
    }

    @Test
    fun presetInstaller_timeoutAndNonZeroFailToRetryWhilePreservingLog() {
        val marker1 = "cg-preset-test-${System.nanoTime()}-1"
        val killTree1: (Process) -> Unit = { p -> killTestProcessTree(p, marker1) }

        // Non-zero exit with npm-style DNS error: concise actionable error + full log preserved.
        val failedRun = PresetInstallLogic.runProcess(
            startProcess = {
                ProcessBuilder(
                    "sh",
                    "-c",
                    "echo 'npm error code EAI_AGAIN'; echo 'npm error errno EAI_AGAIN'; " +
                        "echo 'npm error request to https://registry.npmjs.org/firebase-tools failed, reason: getaddrinfo EAI_AGAIN'; " +
                        "echo 'npm error A complete log of this run can be found in: /root/.codegram/cache/npm/_logs/debug.log'; exit 3; # $marker1"
                ).start()
            },
            timeoutMs = 10_000L,
            idleTimeoutMs = 10_000L,
            killProcessTree = killTree1
        )
        assertEquals(3, failedRun.exitCode)
        assertFalse(failedRun.timedOut)
        assertFalse(failedRun.cancelled)
        val failedState = PresetInstallTransitions.failed(
            error = null,
            logLines = failedRun.lines,
            exitCode = failedRun.exitCode
        )
        assertTrue(failedState is PresetInstallState.Failed)
        val failed = failedState as PresetInstallState.Failed
        assertTrue(failed.errorMessage.contains("getaddrinfo EAI_AGAIN"))
        assertTrue(failed.errorMessage.contains("exit 3"))
        assertFalse(failed.errorMessage.contains("complete log"))
        assertTrue(failed.logLines.any { it.contains("EAI_AGAIN") })
        assertTrue(failed.logLines.any { it.contains("request to https://registry.npmjs.org/firebase-tools failed") })

        // Stalled/timed-out process is killed, spinner state transitions to Failed with logs retained.
        val marker2 = "cg-preset-test-${System.nanoTime()}-2"
        val killTree2: (Process) -> Unit = { p -> killTestProcessTree(p, marker2) }
        val started = System.currentTimeMillis()
        val timedOutRun = PresetInstallLogic.runProcess(
            startProcess = {
                ProcessBuilder("sh", "-c", "echo 'npm http fetch GET 200 https://registry.npmjs.org/pkg'; sleep 10; # $marker2").start()
            },
            timeoutMs = 500L,
            idleTimeoutMs = 10_000L,
            killProcessTree = killTree2
        )
        val elapsed = System.currentTimeMillis() - started
        assertTrue("timeout must kill child promptly, took ${elapsed}ms", elapsed < 4_000L)
        assertTrue(timedOutRun.timedOut)
        assertTrue(timedOutRun.exitCode != 0)
        val timeoutState = PresetInstallTransitions.failed(
            error = "Install timed out after 0s. Tap Retry.",
            logLines = timedOutRun.lines,
            exitCode = timedOutRun.exitCode
        )
        assertTrue(timeoutState is PresetInstallState.Failed)
        val timedOut = timeoutState as PresetInstallState.Failed
        assertTrue(timedOut.errorMessage.contains("timed out"))
        assertTrue(timedOut.logLines.any { it.contains("npm http fetch GET 200") })
        // UI exposes Retry + View Log and 20dp/2dp spinner beside Cancel.
        val screenKt = listOf(
            File("src/main/java/com/codegram/android/ui/settings/PluginsManagerScreen.kt"),
            File("app/src/main/java/com/codegram/android/ui/settings/PluginsManagerScreen.kt")
        ).first { it.exists() }.readText()
        assertTrue(screenKt.contains("View Log"))
        assertTrue(screenKt.contains("Retry"))
        assertTrue(screenKt.contains("size(20.dp)"))
        assertTrue(screenKt.contains("strokeWidth = 2.dp"))
        assertTrue(screenKt.contains("compactPackageLabel"))
    }

    @Test
    fun presetInstaller_cancelKillsProcessTreeClearsActiveStateAndPreservesLog() {
        val activeState = java.util.concurrent.atomic.AtomicReference<PresetInstallState>(
            PresetInstallState.Installing("Installing...", null, listOf("start"))
        )
        val activeProc = java.util.concurrent.atomic.AtomicReference<Process?>()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val childPid = java.util.concurrent.atomic.AtomicInteger(-1)
        val marker = "cg-preset-test-${System.nanoTime()}-cancel"
        val killTree: (Process) -> Unit = { p -> killTestProcessTree(p, marker) }
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<PresetInstallState> {
                val res = PresetInstallLogic.runProcess(
                    startProcess = {
                        ProcessBuilder("sh", "-c", "echo started; sleep 30 & echo CHILD:\$!; wait; # $marker").start()
                    },
                    timeoutMs = 30_000L,
                    idleTimeoutMs = 30_000L,
                    killProcessTree = killTree,
                    onProcessStarted = { p -> activeProc.set(p) },
                    isCancelled = { cancelled.get() },
                    onLine = { line ->
                        if (line.startsWith("CHILD:")) {
                            childPid.set(line.removePrefix("CHILD:").trim().toIntOrNull() ?: -1)
                        }
                    }
                )
                when {
                    res.cancelled -> PresetInstallTransitions.cancelled()
                    res.timedOut -> PresetInstallTransitions.failed("timed out", res.lines)
                    res.exitCode != 0 -> PresetInstallTransitions.failed(null, res.lines, res.exitCode)
                    else -> PresetInstallState.Idle
                }
            }
            val deadline = System.currentTimeMillis() + 5_000L
            while (childPid.get() <= 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L)
            }
            val child = childPid.get()
            assertTrue("child process must spawn before cancel", child > 0)
            // Simulate real Cancel: kill entire process tree, clear active proc and reset card to Idle.
            cancelled.set(true)
            activeProc.get()?.let { p -> killTree(p) }
            activeProc.set(null)
            activeState.set(PresetInstallTransitions.cancelled())
            val finalState = future.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(finalState is PresetInstallState.Idle)
            assertTrue(activeState.get() is PresetInstallState.Idle)
            assertEquals(null, activeProc.get())
            var childAlive = true
            val childDeadline = System.currentTimeMillis() + 3_000L
            while (childAlive && System.currentTimeMillis() < childDeadline) {
                childAlive = isTestPidAlive(child)
                if (childAlive) Thread.sleep(50L)
            }
            assertFalse("cancel must kill descendants, not just UI state", childAlive)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun presetInstaller_verifiesMcpInitializeId1AndToolsListId2WithLongPayload() {
        val serverIn = PipedInputStream()
        val clientOut = PipedOutputStream(serverIn)
        val clientIn = PipedInputStream()
        val serverOut = PipedOutputStream(clientIn)
        var sawInitialize = false
        var sawToolsList = false
        val serverThread = Thread {
            try {
                val reader = serverIn.bufferedReader(Charsets.UTF_8)
                val writer = serverOut.bufferedWriter(Charsets.UTF_8)
                while (true) {
                    val line = reader.readLine() ?: break
                    val req = JSONObject(line)
                    if (req.optInt("id") == 1 && req.optString("method") == "initialize") {
                        sawInitialize = true
                        writer.write(
                            JSONObject()
                                .put("jsonrpc", "2.0")
                                .put("id", 1)
                                .put(
                                    "result",
                                    JSONObject()
                                        .put("protocolVersion", "2025-11-25")
                                        .put("serverInfo", JSONObject().put("name", "firebase-mcp").put("version", "0.3.0"))
                                )
                                .toString()
                        )
                        writer.write("\n")
                        writer.flush()
                    } else if (req.optInt("id") == 2 && req.optString("method") == "tools/list") {
                        sawToolsList = true
                        val tools = org.json.JSONArray()
                        repeat(60) { i ->
                            tools.put(
                                JSONObject()
                                    .put("name", "firestore_tool_$i")
                                    .put("description", "x".repeat(400))
                                    .put("inputSchema", JSONObject().put("type", "object"))
                            )
                        }
                        writer.write(
                            JSONObject()
                                .put("jsonrpc", "2.0")
                                .put("id", 2)
                                .put("result", JSONObject().put("tools", tools))
                                .toString()
                        )
                        writer.write("\n")
                        writer.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val result = PresetInstallLogic.verifyMcpInitializeAndToolsList(
                stdout = clientIn,
                stdin = clientOut,
                responseTimeoutMs = 3_000L,
                totalTimeoutMs = 6_000L
            )
            assertTrue(result.ok)
            assertEquals("firebase-mcp", result.serverName)
            assertEquals("0.3.0", result.serverVersion)
            assertEquals("2025-11-25", result.protocolVersion)
            assertEquals(60, result.toolCount)
            assertTrue(sawInitialize)
            assertTrue(sawToolsList)
        } finally {
            runCatching { clientOut.close() }
            runCatching { serverOut.close() }
            serverThread.join(500L)
        }
    }

}
