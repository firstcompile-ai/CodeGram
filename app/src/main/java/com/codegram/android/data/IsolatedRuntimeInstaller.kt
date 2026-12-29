package com.codegram.android.data

import com.codegram.android.runtime.RuntimeEnvironment
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

sealed interface PresetInstallState {
    data object Idle : PresetInstallState
    data class Installing(
        val progressText: String,
        val percent: Int? = null,
        val logLines: List<String> = emptyList()
    ) : PresetInstallState
    data class Failed(
        val errorMessage: String,
        val logLines: List<String> = emptyList()
    ) : PresetInstallState
}

/**
 * Isolated on-demand runtime installer specs & direct binary resolvers.
 * Downloads official HTTPS releases with mandatory SHA-256 verification into
 * ~/.codegram/runtimes/ — never modifies system Node 22 or agy, and adds zero APK bloat.
 */
object IsolatedRuntimes {
    const val RUNTIMES_GUEST_ROOT = "/root/.codegram/runtimes"
    const val CACHE_GUEST_ROOT = "/root/.codegram/cache"
    const val NPM_CACHE_GUEST_DIR = "$CACHE_GUEST_ROOT/npm"
    const val UV_CACHE_GUEST_DIR = "$CACHE_GUEST_ROOT/uv"
    const val DEFAULT_INSTALL_PATH =
        "/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    const val INSTALL_RUN_MARKER_ENV = "CODEGRAM_INSTALL_RUN_ID"

    // Official Astral uv ARM64 Linux static musl release (verified via api.github.com 2026-12-28).
    const val UV_VERSION = "0.14.0"
    const val UV_ARCHIVE_NAME = "uv-aarch64-unknown-linux-musl.tar.gz"
    const val UV_TARBALL_URL =
        "https://github.com/astral-sh/uv/releases/download/$UV_VERSION/$UV_ARCHIVE_NAME"
    const val UV_SHA256_URL =
        "https://github.com/astral-sh/uv/releases/download/$UV_VERSION/$UV_ARCHIVE_NAME.sha256"
    const val UV_GUEST_DIR = "$RUNTIMES_GUEST_ROOT/uv"
    const val UVX_GUEST_BIN = "$UV_GUEST_DIR/uvx"

    // Official Node.js 24 LTS ARM64 Linux release (verified via nodejs.org/dist/latest-v24.x/SHASUMS256.txt).
    const val NODE24_VERSION = "24.24.0"
    const val NODE24_ARCHIVE_NAME = "node-v$NODE24_VERSION-linux-arm64.tar.xz"
    const val NODE24_TARBALL_URL =
        "https://nodejs.org/dist/v$NODE24_VERSION/$NODE24_ARCHIVE_NAME"
    const val NODE24_SHASUMS_URL =
        "https://nodejs.org/dist/v$NODE24_VERSION/SHASUMS256.txt"
    const val NODE24_GUEST_DIR = "$RUNTIMES_GUEST_ROOT/node24"
    const val NODE24_GUEST_BIN = "$NODE24_GUEST_DIR/bin/node"
    const val NODE24_NPM_GUEST_BIN = "$NODE24_GUEST_DIR/bin/npm"
    const val NODE24_NPX_GUEST_BIN = "$NODE24_GUEST_DIR/bin/npx"

    // Cached direct npm installs so Health Check & turns skip slow `npx -y` resolution.
    const val FIREBASE_RUNTIME_GUEST_DIR = "$RUNTIMES_GUEST_ROOT/firebase"
    const val FIREBASE_JS_GUEST_PATH =
        "$FIREBASE_RUNTIME_GUEST_DIR/node_modules/firebase-tools/lib/bin/firebase.js"
    const val FIREBASE_WRAPPER_GUEST_PATH = "/usr/local/bin/firebase"
    const val DEFAULT_INSTALL_PATH = RuntimeEnvironment.GUEST_PATH
    const val MEMORY_RUNTIME_GUEST_DIR = "$RUNTIMES_GUEST_ROOT/memory"
    const val MEMORY_JS_GUEST_PATH =
        "$MEMORY_RUNTIME_GUEST_DIR/node_modules/@modelcontextprotocol/server-memory/dist/index.js"

    val APPROVED_ISOLATED_BINARIES: Set<String> = setOf(
        NODE24_GUEST_BIN,
        NODE24_NPX_GUEST_BIN,
        UVX_GUEST_BIN
    )

    private val SHA256_HEX_RE = Regex("^[0-9a-fA-F]{64}$")

    fun isApprovedDownloadUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        if (uri.rawUserInfo != null || uri.port != -1) return false
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        return host == "github.com" ||
            host == "objects.githubusercontent.com" ||
            host == "nodejs.org"
    }

    /**
     * Parses a SHA-256 checksum from either Node.js SHASUMS256.txt or a single-file `.sha256`.
     * Rejects missing filenames, invalid hex lengths, or ambiguous empty outputs.
     */
    fun parseExpectedSha256(checksumText: String, targetFilename: String): Result<String> = runCatching {
        val lines = checksumText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        require(lines.isNotEmpty()) { "Checksum file is empty." }

        val targetLower = targetFilename.lowercase(Locale.US)
        for (line in lines) {
            val parts = line.split(Regex("\\s+"), limit = 2)
            val hash = parts[0].trim()
            if (!SHA256_HEX_RE.matches(hash)) continue
            if (parts.size == 2) {
                val fname = parts[1].trim().removePrefix("*").substringAfterLast('/').lowercase(Locale.US)
                if (fname == targetLower) return@runCatching hash.lowercase(Locale.US)
            } else if (lines.size == 1) {
                return@runCatching hash.lowercase(Locale.US)
            }
        }
        error("No valid SHA-256 checksum found for $targetFilename.")
    }

    fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(16 * 1024)
            var n = inp.read(buf)
            while (n > 0) {
                md.update(buf, 0, n)
                n = inp.read(buf)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileSha256(file: File, expectedHex: String): Boolean {
        val clean = expectedHex.trim().lowercase(Locale.US)
        if (!SHA256_HEX_RE.matches(clean) || !file.isFile) return false
        return computeSha256Hex(file).equals(clean, ignoreCase = true)
    }

    /** Builds the exact POSIX wrapper that exposes cached firebase-tools on PATH. */
    fun buildFirebaseWrapperScript(jsPath: String = FIREBASE_JS_GUEST_PATH): String =
        "#!/bin/sh\nexec node $jsPath \"\$@\"\n"

    /**
     * Writes `/usr/local/bin/firebase` inside the PRoot rootfs and marks it executable (0755),
     * so a fresh preset install exposes the firebase-tools CLI directly on PATH with zero manual commands.
     * Never overwrites a foreign non-CodeGram binary or symlink.
     */
    fun writeFirebaseWrapper(rootfsDir: File, jsPath: String = FIREBASE_JS_GUEST_PATH): File {
        val wrapper = File(rootfsDir, FIREBASE_WRAPPER_GUEST_PATH.removePrefix("/"))
        val expected = buildFirebaseWrapperScript(jsPath)
        if (java.nio.file.Files.isSymbolicLink(wrapper.toPath())) return wrapper
        if (wrapper.exists() && !wrapper.isFile) return wrapper
        if (wrapper.isFile) {
            val existing = runCatching { wrapper.readText(Charsets.UTF_8) }.getOrDefault("")
            val managed = existing == expected ||
                existing.contains(CliWrapperManager.WRAPPER_MARKER)
            if (!managed) return wrapper
        }
        CliWrapperManager.writeExecutableFile(wrapper, expected)
        check(wrapper.isFile && wrapper.canExecute()) {
            "Failed to create executable firebase wrapper at $FIREBASE_WRAPPER_GUEST_PATH"
        }
        return wrapper
    }

    /**
     * Refreshes all runtime-installed CLI wrappers under `/usr/local/bin` and ensures the
     * cached firebase-tools entrypoint is exposed as `/usr/local/bin/firebase`.
     */
    fun refreshCliWrappers(rootfsDir: File): List<CliWrapperManager.WrapperResult> {
        val results = CliWrapperManager.refresh(rootfsDir).toMutableList()
        val jsPath = findCachedFirebaseJsGuestPath(rootfsDir)
        if (jsPath != null) {
            val wrapper = writeFirebaseWrapper(rootfsDir, jsPath)
            val name = FIREBASE_WRAPPER_GUEST_PATH.substringAfterLast('/')
            results.removeAll { it.name == name }
            results += CliWrapperManager.WrapperResult(
                name = name,
                targetGuestPath = jsPath,
                created = wrapper.isFile,
                updated = false
            )
        }
        return results
    }
    /** Looks for cached firebase-tools JS entrypoint inside isolated runtime or npm npx cache. */
    fun findCachedFirebaseJsGuestPath(rootfsDir: File): String? {
        val primary = File(rootfsDir, FIREBASE_JS_GUEST_PATH.removePrefix("/"))
        if (primary.isFile) return FIREBASE_JS_GUEST_PATH
        val npxCache = File(rootfsDir, "root/.npm/_npx")
        if (npxCache.isDirectory) {
            val hit = npxCache.listFiles().orEmpty()
                .filter { it.isDirectory }
                .map { File(it, "node_modules/firebase-tools/lib/bin/firebase.js") }
                .firstOrNull { it.isFile }
            if (hit != null) {
                val rel = hit.relativeTo(rootfsDir).path.replace('\\', '/')
                return "/$rel"
            }
        }
        return null
    }

    fun findCachedMemoryJsGuestPath(rootfsDir: File): String? {
        val primary = File(rootfsDir, MEMORY_JS_GUEST_PATH.removePrefix("/"))
        return if (primary.isFile) MEMORY_JS_GUEST_PATH else null
    }

    fun hasIsolatedUvx(rootfsDir: File): Boolean =
        File(rootfsDir, UVX_GUEST_BIN.removePrefix("/")).isFile

    /** Ensures durable shared cache directories exist inside PRoot before package downloads. */
    fun ensureInstallCacheDirs(rootfsDir: File) {
        File(rootfsDir, NPM_CACHE_GUEST_DIR.removePrefix("/")).mkdirs()
        File(rootfsDir, UV_CACHE_GUEST_DIR.removePrefix("/")).mkdirs()
        File(rootfsDir, "root/.config").mkdirs()
    }

    /**
     * Clean shared environment for all preset installers: single HOME, durable NPM/UV caches,
     * deterministic non-interactive output and explicit PATH.
     */
    fun buildSharedInstallEnv(pathPrefix: String = DEFAULT_INSTALL_PATH): Map<String, String> =
        linkedMapOf(
            "HOME" to "/root",
            "XDG_CONFIG_HOME" to "/root/.config",
            "XDG_CACHE_HOME" to "/root/.cache",
            "PATH" to pathPrefix,
            "npm_config_cache" to NPM_CACHE_GUEST_DIR,
            "npm_config_update_notifier" to "false",
            "npm_config_audit" to "false",
            "npm_config_fund" to "false",
            "npm_config_progress" to "false",
            "NO_COLOR" to "1",
            "FORCE_COLOR" to "0",
            "UV_CACHE_DIR" to UV_CACHE_GUEST_DIR
        )

    /** Non-interactive, script-safe npm install inside a durable prefix directory. */
    fun buildNpmInstallCommand(
        npmCmd: String,
        prefixGuestDir: String,
        packageSpec: String
    ): List<String> = listOf(
        npmCmd,
        "install",
        "--prefix",
        prefixGuestDir,
        "--no-audit",
        "--no-fund",
        "--ignore-scripts",
        "--omit=dev",
        "--loglevel=http",
        packageSpec
    )

    /** Prewarms the exact pinned Fetch MCP package in the shared durable uvx cache. */
    fun buildFetchPrewarmCommand(
        uvxCmd: String,
        version: String = OfficialPluginPresets.FETCH_SERVER_VERSION
    ): List<String> = listOf(
        uvxCmd,
        "--from",
        "mcp-server-fetch==$version",
        "mcp-server-fetch",
        "--help"
    )

    /** Short readable label so scoped packages like server-memory never clip to a tiny ellipsis. */
    fun compactPackageLabel(packageName: String): String {
        val clean = packageName.trim()
        return if (clean.startsWith("@") && clean.contains('/')) clean.substringAfterLast('/') else clean
    }

    fun hasIsolatedNode24(rootfsDir: File): Boolean =
        File(rootfsDir, NODE24_GUEST_BIN.removePrefix("/")).isFile

    /**
     * Resolves direct cached binary command + args for a plugin/preset so Health Check
     * and live agy turns skip slow `npx -y` lookup and strictly use isolated runtimes.
     */
    fun resolveDirectLaunch(
        presetId: String,
        fallbackCommand: String,
        fallbackArgs: List<String>,
        rootfsDir: File,
        runtimeInfo: RuntimeToolchainInfo = RuntimeToolchainInfo()
    ): Pair<String, List<String>> = when (presetId) {
        "firebase-mcp" -> {
            val cachedJs = findCachedFirebaseJsGuestPath(rootfsDir)
                ?: runtimeInfo.firebaseCachedJs.takeIf { it.isNotBlank() }
            if (cachedJs != null) {
                "node" to listOf(
                    cachedJs,
                    "mcp",
                    "--only",
                    "auth,firestore,database,crashlytics"
                )
            } else {
                fallbackCommand to fallbackArgs
            }
        }
        "mcp-server-fetch" -> {
            val uvxCmd = if (hasIsolatedUvx(rootfsDir) || runtimeInfo.hasIsolatedUvx) {
                UVX_GUEST_BIN
            } else {
                "uvx"
            }
            uvxCmd to listOf(
                "--from",
                "mcp-server-fetch==${OfficialPluginPresets.FETCH_SERVER_VERSION}",
                "mcp-server-fetch"
            )
        }
        "mcp-server-memory" -> {
            val sysMajor = RuntimeCompatibilityChecker.parseMajorVersion(runtimeInfo.nodeVersion) ?: 0
            val useIsoNode = hasIsolatedNode24(rootfsDir) || runtimeInfo.isolatedNode24Version.isNotBlank()
            val nodeCmd = if (useIsoNode || sysMajor < 24) NODE24_GUEST_BIN else "node"
            val npxCmd = if (useIsoNode || sysMajor < 24) NODE24_NPX_GUEST_BIN else "npx"
            val cachedJs = findCachedMemoryJsGuestPath(rootfsDir)
                ?: runtimeInfo.memoryCachedJs.takeIf { it.isNotBlank() }
            if (cachedJs != null) {
                nodeCmd to listOf(cachedJs)
            } else if (useIsoNode) {
                npxCmd to listOf("-y", "@modelcontextprotocol/server-memory@${OfficialPluginPresets.MEMORY_SERVER_VERSION}")
            } else {
                fallbackCommand to fallbackArgs
            }
        }
        else -> fallbackCommand to fallbackArgs
    }

    fun buildFirebaseLoginCommand(rootfsDir: File): String {
        val cachedJs = findCachedFirebaseJsGuestPath(rootfsDir)
        return if (cachedJs != null) {
            "node $cachedJs login --no-localhost"
        } else {
            "npx -y firebase-tools@${OfficialPluginPresets.FIREBASE_TOOLS_VERSION} login --no-localhost"
        }
    }
}
