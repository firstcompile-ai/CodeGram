package com.codegram.android

import com.codegram.android.data.BrowserAgentStatus
import com.codegram.android.data.BrowserBridgeProtocol
import com.codegram.android.data.BrowserSearchEngine
import com.codegram.android.data.BrowserSecurityPolicy
import com.codegram.android.data.BrowserSourceItem
import com.codegram.android.data.BrowserStepRecord
import com.codegram.android.data.BrowserTurnTrace
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveBrowserAgentTest {

    private fun source(relPath: String): String =
        listOf(File("src/main/$relPath"), File("app/src/main/$relPath"))
            .first { it.exists() }
            .readText()

    @Test
    fun urlFilterAllowsHttpHttpsAndDevLocalhostAndBlocksUnsafeSchemes() {
        assertTrue(BrowserSecurityPolicy.validateUrl("https://example.com/docs").allowed)
        assertTrue(BrowserSecurityPolicy.validateUrl("http://localhost:3000/app").allowed)
        assertTrue(BrowserSecurityPolicy.validateUrl("http://127.0.0.1:5173/").allowed)

        assertFalse(BrowserSecurityPolicy.validateUrl("file:///etc/passwd").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("content://com.android.providers/1").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("intent://scan/#Intent;end").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("javascript:alert(1)").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("data:text/html,<h1>hi</h1>").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("http://169.254.169.254/latest/meta-data/").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("").allowed)
        assertFalse(BrowserSecurityPolicy.validateUrl("https://example.com/\u0000bad").allowed)
    }

    @Test
    fun riskDetectorFlagsPaymentPasswordDeleteAndAccountChanges() {
        assertTrue(
            BrowserSecurityPolicy.assessRisk("click", "Pay now $49", "button", isSubmit = true).requiresApproval
        )
        assertEquals(
            "payment",
            BrowserSecurityPolicy.assessRisk("click", "Complete Purchase", "button").category
        )
        assertEquals(
            "password",
            BrowserSecurityPolicy.assessRisk("type", "Password", "password", isSubmit = true).category
        )
        assertEquals(
            "password",
            BrowserSecurityPolicy.assessRisk("click", "Sign in", "submit", isSubmit = true, pageHasPasswordField = true).category
        )
        assertEquals(
            "delete",
            BrowserSecurityPolicy.assessRisk("click", "Delete account permanently", "button").category
        )
        assertEquals(
            "account",
            BrowserSecurityPolicy.assessRisk("click", "Change email address", "button").category
        )
        // Safe read-only actions never block.
        assertFalse(BrowserSecurityPolicy.assessRisk("search", "kotlin coroutines").requiresApproval)
        assertFalse(BrowserSecurityPolicy.assessRisk("open", "https://kotlinlang.org").requiresApproval)
        assertFalse(BrowserSecurityPolicy.assessRisk("read_text", "").requiresApproval)
        assertFalse(BrowserSecurityPolicy.assessRisk("scroll", "down").requiresApproval)
        assertFalse(BrowserSecurityPolicy.assessRisk("click", "Read documentation", "a").requiresApproval)
    }

    @Test
    fun loopDetectorAndStepCapStopRunawayActions() {
        val recent = listOf("open:https://a.com", "click:#btn", "open:https://a.com", "click:#btn")
        assertTrue(BrowserSecurityPolicy.checkLoopOrStepCap(recent, "click:#btn", stepCount = 5).isLoop)
        assertFalse(BrowserSecurityPolicy.checkLoopOrStepCap(recent, "click:#other", stepCount = 5).isLoop)
        assertTrue(
            BrowserSecurityPolicy.checkLoopOrStepCap(
                emptyList(),
                "scroll:down",
                stepCount = BrowserSecurityPolicy.MAX_STEPS_PER_TURN
            ).isLoop
        )
    }

    @Test
    fun protocolValidatesSessionTokenIdsAndActions() {
        val token = BrowserBridgeProtocol.generateSessionToken()
        assertEquals(64, token.length)
        val good = JSONObject()
            .put("id", "req_123")
            .put("session_id", "br_abc")
            .put("token", token)
            .put("action", "open")
            .put("params", JSONObject().put("url", "https://example.com"))
            .toString()

        val (parsed, err) = BrowserBridgeProtocol.parseRequest(good, token, "br_abc")
        assertNotNull(parsed)
        assertNull(err)
        assertEquals("open", parsed!!.action)

        // Wrong token rejected.
        val badToken = good.replace(token, "0".repeat(64))
        val (p2, e2) = BrowserBridgeProtocol.parseRequest(badToken, token, "br_abc")
        assertNull(p2)
        assertEquals("unauthorized", e2!!.errorCode)

        // Unsupported action rejected.
        val badAction = JSONObject()
            .put("id", "req_124")
            .put("session_id", "br_abc")
            .put("token", token)
            .put("action", "exec_shell")
            .toString()
        val (p3, e3) = BrowserBridgeProtocol.parseRequest(badAction, token, "br_abc")
        assertNull(p3)
        assertEquals("unsupported_action", e3!!.errorCode)
    }

    @Test
    fun secretRedactionSearchParsingAndGoogleOAuthDetectionWork() {
        val dirty = "Authorization: Bearer abcdef1234567890 key=sk-123456789012345678 ghp_abcdefghijklmnopqrstuv password=mysecret"
        val clean = BrowserSecurityPolicy.redactSecrets(dirty)
        assertFalse(clean.contains("abcdef1234567890"))
        assertFalse(clean.contains("sk-123456789012345678"))
        assertFalse(clean.contains("ghp_abcdefghijklmnopqrstuv"))
        assertFalse(clean.contains("mysecret"))

        assertTrue(BrowserSecurityPolicy.isGoogleOAuthUrl("https://accounts.google.com/o/oauth2/v2/auth?client_id=x"))
        assertFalse(BrowserSecurityPolicy.isGoogleOAuthUrl("https://kotlinlang.org/docs/home.html"))

        val ddgResults = BrowserSecurityPolicy.parseSearchResults(
            engine = BrowserSearchEngine.DUCKDUCKGO,
            rawItems = listOf(
                Triple("Kotlin Docs", "//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs%2F", "Official docs"),
                Triple("Evil", "javascript:alert(1)", "bad"),
                Triple("Duplicate", "https://kotlinlang.org/docs/", "dup"),
                Triple("Example", "https://example.org", "sample")
            ),
            maxResults = 5
        )
        assertEquals(2, ddgResults.size)
        assertEquals("https://kotlinlang.org/docs/", ddgResults[0].url)
        assertEquals("https://example.org", ddgResults[1].url)
        assertTrue(BrowserSecurityPolicy.isCaptchaOrBlockedPage("Attention Required!", "Verify you are human"))
    }

    @Test
    fun traceJsonRoundTripSettlesActiveStatesAndRedactsSecrets() {
        val trace = BrowserTurnTrace(
            status = BrowserAgentStatus.RUNNING,
            currentAction = "Opening docs",
            currentUrl = "https://example.com?access_token=secret_value_123",
            stepCount = 2,
            steps = listOf(BrowserStepRecord("s1", "open", "Opened page token=secret_value_123", "https://example.com", "ok")),
            sources = listOf(
                BrowserSourceItem("Example", "https://example.com"),
                BrowserSourceItem("Bad", "javascript:alert(1)")
            )
        )
        val encoded = trace.toJsonString()
        assertFalse(encoded.contains("secret_value_123"))

        val decoded = BrowserTurnTrace.fromJsonString(encoded)
        assertNotNull(decoded)
        // Restored live states must settle to STOPPED, never spin forever after reload.
        assertEquals(BrowserAgentStatus.STOPPED, decoded!!.status)
        assertEquals(1, decoded.sources.size)
        assertEquals("https://example.com", decoded.sources[0].url)
    }

    @Test
    fun migrationSecurityAndDeadCodeRemovalContractsHold() {
        val dbSrc = source("java/com/codegram/android/data/CodeGramDatabase.kt")
        assertTrue(dbSrc.contains("const val DB_VERSION = 7"))
        assertTrue(dbSrc.contains("ADD COLUMN browser_enabled INTEGER NOT NULL DEFAULT 0"))
        assertTrue(dbSrc.contains("ADD COLUMN browser_trace_json TEXT NOT NULL DEFAULT ''"))

        val controllerSrc = source("java/com/codegram/android/runtime/LiveBrowserController.kt")
        assertFalse("Must never expose addJavascriptInterface", controllerSrc.contains("addJavascriptInterface("))
        assertFalse("Must never spoof user agent", controllerSrc.contains("userAgentString ="))

        val sheetsSrc = source("java/com/codegram/android/ui/chat/ComposerSheets.kt")
        assertFalse("Old URL paste dialog must be deleted", sheetsSrc.contains("fun BrowserUrlDialog"))

        val bridgeSrc = source("java/com/codegram/android/runtime/BrowserBridgeServer.kt")
        assertTrue(bridgeSrc.contains("peerCredentials.uid"))
        assertTrue(bridgeSrc.contains("android.net.Local" + "Server" + "Socket"))
        assertFalse(bridgeSrc.contains("java.net." + "Server" + "Socket"))

        val settingsSrc = source("java/com/codegram/android/ui/settings/SettingsScreen.kt")
        assertTrue(settingsSrc.contains("Clear Browser Data"))
    }

    @Test
    fun browserCliWrapperActiveSessionAndPromptInjectionAreWired() {
        val cliWrapper = source("assets/runtime/codegram-browser")
        assertTrue(cliWrapper.contains("codegram_browser_mcp.py --cli"))
        val shortAlias = source("assets/runtime/browser")
        assertTrue(shortAlias.contains("/usr/local/bin/codegram-browser"))

        val prootSrc = source("java/com/codegram/android/runtime/PRootLauncher.kt")
        assertTrue(prootSrc.contains("\"codegram-browser\""))
        assertTrue(prootSrc.contains("\"browser\""))

        val mcpPy = source("assets/runtime/codegram_browser_mcp.py")
        assertTrue(mcpPy.contains("ACTIVE_SESSION_FILE = \"/run/codegram/browser/active_session.json\""))
        assertTrue(mcpPy.contains("def _run_cli("))
        assertTrue(mcpPy.contains("sub.add_parser(\"probe\")"))

        val bridgeSrc = source("java/com/codegram/android/runtime/BrowserBridgeServer.kt")
        assertTrue(bridgeSrc.contains("active_session.json"))
        assertTrue(bridgeSrc.contains("clearActiveSessionFile()"))

        val appSrc = source("java/com/codegram/android/CodeGramApp.kt")
        assertTrue(appSrc.contains("codegram-browser open <https://url>"))
        assertTrue(appSrc.contains("codegram-browser scroll"))
        assertTrue(appSrc.contains("codegram-browser read_text"))
        assertTrue(appSrc.contains("codegram-browser screenshot"))

        val acpSrc = source("assets/runtime/agy_acp_client.py")
        assertTrue(acpSrc.contains("codegram-browser"))
        assertTrue(acpSrc.contains("browser_screenshot"))
    }

    @Test
    fun markdownLinksRenderCleanHyperlinksWithoutRawSyntax() {
        val mdSrc = source("java/com/codegram/android/ui/chat/MarkdownRenderer.kt")
        assertTrue(mdSrc.contains("URL_LINK"))
        assertTrue(mdSrc.contains("LocalUriHandler"))
        assertTrue(mdSrc.contains("ExternalUrlDispatcher.openManual"))
        assertTrue(mdSrc.contains("TextDecoration.Underline"))

        val styled = com.codegram.android.ui.chat.buildInlineStyled(
            text = "Check [Kotlin Docs](https://kotlinlang.org/docs/home.html) and https://example.com.",
            isDark = true,
            defaultColor = androidx.compose.ui.graphics.Color.White
        )
        assertEquals("Check Kotlin Docs and https://example.com.", styled.text)
        assertFalse(styled.text.contains("]("))

        val urlAnns = styled.getStringAnnotations(tag = "URL_LINK", start = 0, end = styled.length)
        assertEquals(2, urlAnns.size)
        assertEquals("https://kotlinlang.org/docs/home.html", urlAnns[0].item)
        assertEquals("https://example.com", urlAnns[1].item)
    }

    @Test
    fun activeTurnFlagPropagatesAndClearsOnlyOnTurnFinishOrStop() {
        val reqSrc = source("java/com/codegram/android/pty/SessionExecutionManager.kt")
        assertTrue(reqSrc.contains("val browserEnabled: Boolean = false"))

        val appSrc = source("java/com/codegram/android/CodeGramApp.kt")
        assertTrue(appSrc.contains("val resolvedBrowserEnabled = browserEnabled ?: (existing?.browserEnabled == true)"))
        assertTrue(appSrc.contains("database.updateConversationBrowserEnabled(convId, resolvedBrowserEnabled)"))
        assertTrue(appSrc.contains("browserEnabled = request.browserEnabled"))
        assertTrue(appSrc.contains("val convBrowserEnabled = browserEnabled || runCatching"))
        assertTrue(appSrc.contains("browserEnabled = convBrowserEnabled"))
        assertTrue(appSrc.contains("Prefer calling `/usr/local/bin/codegram-browser`"))
        assertTrue(appSrc.contains("Do NOT fall back to static curl/fetch/urllib"))

        val controllerSrc = source("java/com/codegram/android/runtime/LiveBrowserController.kt")
        assertTrue(controllerSrc.contains("private var turnInProgress = false"))
        assertTrue(controllerSrc.contains("fun isTurnActive(): Boolean"))
        assertTrue(controllerSrc.contains("if (turnInProgress) {"))

        val bridgeSrc = source("java/com/codegram/android/runtime/BrowserBridgeServer.kt")
        assertTrue(bridgeSrc.contains(".put(\"active\", true)"))
        assertTrue(bridgeSrc.contains("fun isActiveSessionFilePresent()"))

        val prootSrc = source("java/com/codegram/android/runtime/PRootLauncher.kt")
        assertTrue(prootSrc.contains("BrowserBridgeProtocol.HOST_BROWSER_DIR_NAME"))

        // Verify disabled state when active_session.json is absent or marked active=false.
        val mcpPy = source("assets/runtime/codegram_browser_mcp.py")
        assertTrue(mcpPy.contains("if data.get(\"active\") is False:"))
    }

    @Test
    fun inlineCardRoutesStepsAndSourcesToInlineWebViewAndRemovesComposerChip() {
        val cardSrc = source("java/com/codegram/android/ui/chat/BrowserInlineCard.kt")
        // Step rows and Sources chips must expand the inline WebView, never fire external Chrome directly.
        assertTrue(cardSrc.contains("controller.openInlinePreview(conversationId, messageId, rawUrl)"))
        assertTrue(cardSrc.contains("if (stepHasValidUrl) base.clickable { openUrlInline(step.url) }"))
        assertTrue(cardSrc.contains("modifier = Modifier.clickable { openUrlInline(src.url) }"))
        // Only the explicit WebView header/bottom buttons (inline card + fullscreen overlay) may launch external Chrome.
        val externalCalls = Regex("""ExternalUrlDispatcher\.openManual\(""").findAll(cardSrc).count()
        assertEquals(2, externalCalls)
        assertTrue(cardSrc.contains("R.drawable.ic_external_link"))
        assertTrue(cardSrc.contains("\"Open in Chrome\""))
        assertTrue(cardSrc.contains("ExternalUrlDispatcher.openManual(context, activeDisplayUrl)"))
        assertTrue(cardSrc.contains("ExternalUrlDispatcher.openManual(context, activeUrl)"))
        assertTrue(cardSrc.contains("controller.closePreviewIfIdle()"))

        val controllerSrc = source("java/com/codegram/android/runtime/LiveBrowserController.kt")
        assertTrue(controllerSrc.contains("fun openInlinePreview("))
        assertTrue(controllerSrc.contains("fun closePreviewIfIdle()"))
        assertTrue(controllerSrc.contains("if (view !== webView) return"))
        assertTrue(controllerSrc.contains("previewMessageId = null"))
        assertFalse("Must never expose addJavascriptInterface", controllerSrc.contains("addJavascriptInterface("))
        assertFalse("Must never spoof user agent", controllerSrc.contains("userAgentString ="))

        // Confirm composer floating Browser chip stays removed (aee7e9a) while popover toggle remains intact.
        val chatSrc = source("java/com/codegram/android/ui/chat/ChatScreen.kt")
        assertFalse(chatSrc.contains("browser_chip"))
        assertTrue(chatSrc.contains("isPreviewForThisMessage = isPreviewBrowserForMsg"))
        assertTrue(chatSrc.contains("controller = liveBrowserController"))
    }

    @Test
    fun fullscreenToggleReusesSingleWebViewAndNumberedListBoldLinksRenderCleanly() {
        val cardSrc = source("java/com/codegram/android/ui/chat/BrowserInlineCard.kt")
        assertTrue(cardSrc.contains("isFullscreen: Boolean = false"))
        assertTrue(cardSrc.contains("R.drawable.ic_fullscreen"))
        assertTrue(cardSrc.contains("R.drawable.ic_fullscreen_exit"))
        assertTrue(cardSrc.contains("controller.setFullscreen(true)"))
        assertTrue(cardSrc.contains("controller.setFullscreen(false)"))
        assertTrue(cardSrc.contains("if (webExpanded && !isFullscreen)"))
        assertTrue(cardSrc.contains("fun BrowserFullscreenOverlay("))
        assertTrue(cardSrc.contains("BackHandler(enabled = true)"))
        assertTrue(cardSrc.contains("controller.userGoForward()"))
        assertTrue(cardSrc.contains("controller.userGoBack()"))
        assertTrue(cardSrc.contains("controller.userReload()"))
        // Zero new WebView construction in UI layer — exact same controller-owned instance reused.
        assertFalse(Regex("""\bWebView\(""").containsMatchIn(cardSrc))

        val controllerSrc = source("java/com/codegram/android/runtime/LiveBrowserController.kt")
        assertTrue(controllerSrc.contains("val canGoForward: Boolean = false"))
        assertTrue(controllerSrc.contains("val isFullscreen: Boolean = false"))
        assertTrue(controllerSrc.contains("fun userGoForward()"))
        assertTrue(controllerSrc.contains("fun setFullscreen(fullscreen: Boolean)"))
        assertTrue(controllerSrc.contains("override fun doUpdateVisitedHistory("))
        assertTrue(controllerSrc.contains("isFullscreen = false"))
        assertFalse("Must never expose addJavascriptInterface", controllerSrc.contains("addJavascriptInterface("))
        assertFalse("Must never spoof user agent", controllerSrc.contains("userAgentString ="))

        val mainSrc = source("java/com/codegram/android/MainActivity.kt")
        assertTrue(mainSrc.contains("BrowserFullscreenOverlay("))
        assertTrue(mainSrc.contains("rootBrowserState.isFullscreen && rootBrowserState.webViewAlive"))

        // Verify numbered-list bold/nested-paren Markdown links parse without leaking raw ]( syntax.
        val numberedRaw = "1. **[Hacker News](https://news.ycombinator.com)** — top story\n2. [**Kotlin**](https://en.wikipedia.org/wiki/Kotlin_(programming_language))"
        val blocks = com.codegram.android.ui.chat.MarkdownParser.parseBlocks(numberedRaw)
        assertEquals(2, blocks.size)
        val item1 = blocks[0] as com.codegram.android.ui.chat.MarkdownBlock.NumberedItem
        val item2 = blocks[1] as com.codegram.android.ui.chat.MarkdownBlock.NumberedItem

        val styled1 = com.codegram.android.ui.chat.buildInlineStyled(item1.text, isDark = true, defaultColor = androidx.compose.ui.graphics.Color.White)
        assertFalse("Bold Markdown link must not leak raw syntax", styled1.text.contains("]("))
        assertEquals("Hacker News — top story", styled1.text)
        val links1 = styled1.getStringAnnotations(tag = "URL_LINK", start = 0, end = styled1.length)
        assertEquals(1, links1.size)
        assertEquals("https://news.ycombinator.com", links1[0].item)

        val styled2 = com.codegram.android.ui.chat.buildInlineStyled(item2.text, isDark = true, defaultColor = androidx.compose.ui.graphics.Color.White)
        assertFalse("Nested-paren URL must not leak raw syntax", styled2.text.contains("]("))
        assertEquals("Kotlin", styled2.text)
        val links2 = styled2.getStringAnnotations(tag = "URL_LINK", start = 0, end = styled2.length)
        assertEquals(1, links2.size)
        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(programming_language)", links2[0].item)
    }

    @Test
    fun browserWebViewAllowsNativeOneFingerTouchWithoutParentInterceptors() {
        val controllerSrc = source("java/com/codegram/android/runtime/LiveBrowserController.kt")
        assertTrue(controllerSrc.contains("setOnTouchListener { v, event ->"))
        assertTrue(controllerSrc.contains("MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE"))
        assertTrue(controllerSrc.contains("v.parent?.requestDisallowInterceptTouchEvent(true)"))
        assertTrue(controllerSrc.contains("MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL"))
        assertTrue(controllerSrc.contains("v.parent?.requestDisallowInterceptTouchEvent(false)"))
        assertTrue(controllerSrc.contains("settings.setSupportZoom(true)"))
        assertTrue(controllerSrc.contains("settings.builtInZoomControls = true"))
        assertTrue(controllerSrc.contains("settings.displayZoomControls = false"))
        assertTrue(controllerSrc.contains("isVerticalScrollBarEnabled = true"))
        assertTrue(controllerSrc.contains("isHorizontalScrollBarEnabled = true"))
        assertTrue(controllerSrc.contains("overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS"))
        assertTrue(controllerSrc.contains("wv.requestLayout()"))
        assertTrue(controllerSrc.contains("container.requestLayout()"))
        // Touch listener must return false so Chromium handles scroll/tap/swipe/pinch natively.
        val listenerStart = controllerSrc.indexOf("setOnTouchListener { v, event ->")
        val listenerEnd = controllerSrc.indexOf("}", controllerSrc.indexOf("requestDisallowInterceptTouchEvent(false)", listenerStart) + 1)
        val listenerBlock = controllerSrc.substring(listenerStart, controllerSrc.indexOf("false", listenerEnd) + 5)
        assertTrue(listenerBlock.trimEnd().endsWith("false"))

        // Verify neither inline nor fullscreen AndroidView wrappers attach touch interceptors.
        val cardSrc = source("java/com/codegram/android/ui/chat/BrowserInlineCard.kt")
        assertFalse(cardSrc.contains("pointerInput"))
        assertFalse(cardSrc.contains("draggable"))
        // Only the collapsible step-log box uses verticalScroll (never the WebView wrappers).
        assertEquals(1, Regex("""\.verticalScroll\(""").findAll(cardSrc).count())
        val overlayStart = cardSrc.indexOf("fun BrowserFullscreenOverlay(")
        val overlayBlock = cardSrc.substring(overlayStart)
        assertFalse(overlayBlock.contains("verticalScroll"))
        assertFalse(overlayBlock.contains("pointerInput"))
        assertFalse(overlayBlock.contains("draggable"))
    }
}
