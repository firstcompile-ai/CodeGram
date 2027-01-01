package com.codegram.android

import com.codegram.android.workspace.WebPreviewAssetResolver
import com.codegram.android.workspace.WebPreviewAssetResolver.AssetLookupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WebPreviewAssetResolverTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun mapsProotGuestPathsToRealHostFilesAndRejectsTraversal() {
        val workspaceDir = tempDir.newFolder("workspace")
        val rootfsDir = tempDir.newFolder("rootfs")
        val distDir = File(workspaceDir, "TestProject/dist").apply { mkdirs() }
        val indexFile = File(distDir, "index.html").apply { writeText("<html></html>") }
        val rootfsFile = File(rootfsDir, "root/demo/index.html").apply {
            parentFile?.mkdirs()
            writeText("<html>demo</html>")
        }

        // Standard /root/workspace/... mapping
        val resolved1 = WebPreviewAssetResolver.resolveGuestPathToHostFile(
            rawGuestPath = "/root/workspace/TestProject/dist/index.html",
            workspaceDir = workspaceDir,
            rootfsDir = rootfsDir
        )
        assertNotNull(resolved1)
        assertEquals(indexFile.canonicalPath, resolved1!!.canonicalPath)
        assertTrue(resolved1.isFile)

        // Alias /workspace/... mapping
        val resolved2 = WebPreviewAssetResolver.resolveGuestPathToHostFile(
            rawGuestPath = "/workspace/TestProject/dist/index.html",
            workspaceDir = workspaceDir,
            rootfsDir = rootfsDir
        )
        assertNotNull(resolved2)
        assertEquals(indexFile.canonicalPath, resolved2!!.canonicalPath)

        // Non-workspace /root/... mapping resolves inside rootfs
        val resolved3 = WebPreviewAssetResolver.resolveGuestPathToHostFile(
            rawGuestPath = "/root/demo/index.html",
            workspaceDir = workspaceDir,
            rootfsDir = rootfsDir
        )
        assertNotNull(resolved3)
        assertEquals(rootfsFile.canonicalPath, resolved3!!.canonicalPath)

        // Traversal attempts MUST be rejected
        assertNull(
            WebPreviewAssetResolver.resolveGuestPathToHostFile(
                "/root/workspace/../secret.txt",
                workspaceDir,
                rootfsDir
            )
        )
        assertNull(
            WebPreviewAssetResolver.resolveGuestPathToHostFile(
                "/root/workspace/%2e%2e/secret.txt",
                workspaceDir,
                rootfsDir
            )
        )
        assertNull(
            WebPreviewAssetResolver.resolveGuestPathToHostFile(
                "/root/workspace/TestProject/dist/index.html\u0000.png",
                workspaceDir,
                rootfsDir
            )
        )
    }

    @Test
    fun mapsEsModuleAndAssetMimeTypesProperly() {
        assertEquals("text/javascript", WebPreviewAssetResolver.mimeTypeForPath("/assets/app.js"))
        assertEquals("text/javascript", WebPreviewAssetResolver.mimeTypeForPath("./assets/chunk.mjs"))
        assertEquals("text/javascript", WebPreviewAssetResolver.mimeTypeForPath("lib.cjs"))
        assertEquals("text/css", WebPreviewAssetResolver.mimeTypeForPath("/assets/style.css"))
        assertEquals("text/html", WebPreviewAssetResolver.mimeTypeForPath("index.html"))
        assertEquals("image/svg+xml", WebPreviewAssetResolver.mimeTypeForPath("logo.svg"))
        assertEquals("font/woff2", WebPreviewAssetResolver.mimeTypeForPath("/fonts/inter.woff2"))
        assertEquals("application/wasm", WebPreviewAssetResolver.mimeTypeForPath("engine.wasm"))
        assertEquals("application/json", WebPreviewAssetResolver.mimeTypeForPath("manifest.json"))

        assertEquals("UTF-8", WebPreviewAssetResolver.charsetForMime("text/javascript"))
        assertEquals("UTF-8", WebPreviewAssetResolver.charsetForMime("text/css"))
        assertNull(WebPreviewAssetResolver.charsetForMime("font/woff2"))
        assertNull(WebPreviewAssetResolver.charsetForMime("application/wasm"))

        assertEquals("*", WebPreviewAssetResolver.responseHeaders()["Access-Control-Allow-Origin"])
    }

    @Test
    fun resolvesRootRelativeDotRelativeSpaFallbackAndRejectsMissingAssetsAndTraversal() {
        val distDir = tempDir.newFolder("dist")
        val assetsDir = File(distDir, "assets").apply { mkdirs() }
        val indexFile = File(distDir, "index.html").apply { writeText("<html><script type='module' src='/assets/app.js'></script></html>") }
        val jsFile = File(assetsDir, "app.js").apply { writeText("export const ok = true;") }
        val cssFile = File(assetsDir, "main.css").apply { writeText("body{margin:0}") }
        File(distDir.parentFile, "outside.txt").writeText("secret")

        // Entry URL for index.html uses synthetic HTTPS root (never file://)
        val entryUrl = WebPreviewAssetResolver.buildEntryUrl("index.html")
        assertEquals("https://preview.codegram.local/", entryUrl)
        assertFalse(entryUrl.startsWith("file://"))

        // Root request -> index.html
        val rootRes = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/")
        assertTrue(rootRes is AssetLookupResult.Found)
        assertEquals(indexFile.canonicalPath, (rootRes as AssetLookupResult.Found).file.canonicalPath)
        assertEquals("text/html", rootRes.mimeType)

        // Root-relative /assets/app.js
        val jsRes = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/assets/app.js")
        assertTrue(jsRes is AssetLookupResult.Found)
        assertEquals(jsFile.canonicalPath, (jsRes as AssetLookupResult.Found).file.canonicalPath)
        assertEquals("text/javascript", jsRes.mimeType)

        // Dot-relative ./assets/main.css (URI resolves or raw path carries './')
        val cssRes = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/./assets/main.css?v=2")
        assertTrue(cssRes is AssetLookupResult.Found)
        assertEquals(cssFile.canonicalPath, (cssRes as AssetLookupResult.Found).file.canonicalPath)
        assertEquals("text/css", cssRes.mimeType)

        // Extensionless SPA route -> index.html fallback
        val spaRes = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/projects/42")
        assertTrue(spaRes is AssetLookupResult.Found)
        assertEquals(indexFile.canonicalPath, (spaRes as AssetLookupResult.Found).file.canonicalPath)

        // Missing extensioned asset -> NotFound (never returns index.html for missing JS!)
        val missingJs = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/assets/missing.js")
        assertTrue(missingJs is AssetLookupResult.NotFound)

        // Traversal attempt -> NotFound
        val trav = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/../outside.txt")
        assertTrue(trav is AssetLookupResult.NotFound)
        val encTrav = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://preview.codegram.local/%2e%2e/outside.txt")
        assertTrue(encTrav is AssetLookupResult.NotFound)

        // External CDN URL -> IgnoreExternal
        val ext = WebPreviewAssetResolver.resolveInterceptedRequest(distDir, "index.html", "https://fonts.googleapis.com/css2?family=Inter")
        assertEquals(AssetLookupResult.IgnoreExternal, ext)
    }

    @Test
    fun previewScreenUsesSyntheticHttpsOriginAndNeverFileScheme() {
        val base = listOf(File("app/src/main/java"), File("src/main/java")).first { it.exists() }
        val src = File(base, "com/codegram/android/ui/workspace/WebPreviewScreen.kt").readText()
        assertTrue(src.contains("shouldInterceptRequest"))
        assertTrue(src.contains("WebPreviewAssetResolver"))
        assertFalse("WebPreviewScreen must not load file:// URLs directly", src.contains("""loadUrl("file://"""))
        assertTrue("WebPreviewScreen must disable file access", src.contains("allowFileAccess = false"))
    }
}
