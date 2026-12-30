package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.codegram.android.data.BrowserAgentStatus
import com.codegram.android.data.BrowserApprovalRequest
import com.codegram.android.data.BrowserBridgeProtocol
import com.codegram.android.data.BrowserSearchEngine
import com.codegram.android.data.BrowserSecurityPolicy
import com.codegram.android.data.BrowserSourceItem
import com.codegram.android.data.BrowserStepRecord
import com.codegram.android.data.BrowserTurnTrace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Application-scoped Live Browser Agent controller owning ONE lazily-created,
 * recycled Android WebView (never owned by a Composable).
 *
 * - Keeps working when the inline WebView preview is collapsed (detach only).
 * - Never exposes Kotlin JS bridges to untrusted web pages.
 * - Never spoofs User-Agent for Google OAuth (shows honest notice instead).
 * - Enforces URL allowlist, Kotlin risk approvals (60s timeout -> deny),
 *   step cap (20), loop detection, and secret redaction.
 * - Destroys the WebView cleanly on TurnDone, Stop, or 120s idle timeout.
 */
class LiveBrowserController(
    context: Context,
    private val cliBridgeDir: File,
    private val onTracePersist: (conversationId: String, messageId: String, trace: BrowserTurnTrace) -> Unit = { _, _, _ -> }
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val actionMutex = Mutex()

    data class SessionCredentials(
        val sessionId: String,
        val token: String,
        val socketName: String,
        val guestDir: String
    )

    data class LiveUiState(
        val activeConversationId: String? = null,
        val activeMessageId: String? = null,
        val trace: BrowserTurnTrace = BrowserTurnTrace(),
        val pendingApproval: BrowserApprovalRequest? = null,
        val canGoBack: Boolean = false,
        val canGoForward: Boolean = false,
        val webViewAlive: Boolean = false,
        val isExpanded: Boolean = true,
        val isFullscreen: Boolean = false,
        val previewMessageId: String? = null,
        val previewUrl: String = "",
        val previewTitle: String = "",
        val previewOauthNotice: String = "",
        val previewError: String = ""
    )

    private val _uiState = MutableStateFlow(LiveUiState())
    val uiState: StateFlow<LiveUiState> = _uiState.asStateFlow()

    @Volatile
    private var webView: WebView? = null
    @Volatile
    private var bridgeServer: BrowserBridgeServer? = null
    @Volatile
    private var activeCreds: SessionCredentials? = null
    @Volatile
    private var pageLoadWaiter: CompletableDeferred<Boolean>? = null
    @Volatile
    private var approvalWaiter: CompletableDeferred<Boolean>? = null
    @Volatile
    private var takeOverWaiter: CompletableDeferred<Unit>? = null
    @Volatile
    private var idleJob: Job? = null
    @Volatile
    private var sessionCancelled = false
    @Volatile
    private var turnInProgress = false

    fun isTurnActive(): Boolean = turnInProgress && activeCreds != null && !sessionCancelled

    private val recentSignatures = mutableListOf<String>()
    private val readSources = mutableListOf<BrowserSourceItem>()
    private val steps = mutableListOf<BrowserStepRecord>()
    private var stepCounter = 0
    private var startedAtMs = 0L

    fun startTurnSession(conversationId: String, messageId: String): SessionCredentials {
        stopActiveSession(markStatus = BrowserAgentStatus.STOPPED, persist = false)
        sessionCancelled = false
        turnInProgress = true
        recentSignatures.clear()
        readSources.clear()
        steps.clear()
        stepCounter = 0
        startedAtMs = System.currentTimeMillis()

        val sid = "br_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val token = BrowserBridgeProtocol.generateSessionToken()
        val server = BrowserBridgeServer(
            cliBridgeDir = cliBridgeDir,
            sessionId = sid,
            sessionToken = token,
            onRequest = { req, heartbeat -> handleBridgeRequest(req, heartbeat) }
        )
        server.start()
        bridgeServer = server

        val creds = SessionCredentials(
            sessionId = sid,
            token = token,
            socketName = server.socketName,
            guestDir = server.guestSessionDir
        )
        activeCreds = creds
        _uiState.value = LiveUiState(
            activeConversationId = conversationId,
            activeMessageId = messageId,
            trace = BrowserTurnTrace(
                status = BrowserAgentStatus.RUNNING,
                currentAction = "Ready",
                startedAtMs = startedAtMs
            ),
            isExpanded = true
        )
        // Never arm idle destruction while a Browser-ON turn is actively running.
        // active_session.json clears strictly on TurnDone / Stop / Error / Exit.
        idleJob?.cancel()
        idleJob = null
        return creds
    }

    fun finishTurn(conversationId: String, status: BrowserAgentStatus = BrowserAgentStatus.COMPLETED, summary: String = "") {
        val current = _uiState.value
        if (current.activeConversationId != conversationId) return
        turnInProgress = false
        stopActiveSession(markStatus = status, summary = summary, persist = true)
    }

    fun stopActiveSession(
        markStatus: BrowserAgentStatus = BrowserAgentStatus.STOPPED,
        summary: String = "",
        persist: Boolean = true
    ) {
        sessionCancelled = true
        turnInProgress = false
        idleJob?.cancel()
        idleJob = null
        approvalWaiter?.complete(false)
        approvalWaiter = null
        takeOverWaiter?.complete(Unit)
        takeOverWaiter = null
        pageLoadWaiter?.complete(false)
        pageLoadWaiter = null

        val prev = _uiState.value
        val hasTrace = prev.activeMessageId != null && (prev.trace.steps.isNotEmpty() || prev.trace.currentUrl.isNotBlank())
        if (persist && hasTrace && prev.activeConversationId != null && prev.activeMessageId != null) {
            val settled = prev.trace.copy(
                status = when {
                    prev.trace.status == BrowserAgentStatus.ERROR && markStatus == BrowserAgentStatus.COMPLETED -> BrowserAgentStatus.ERROR
                    else -> markStatus
                },
                elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
                summary = summary.ifBlank { prev.trace.summary }
            )
            _uiState.value = prev.copy(
                trace = settled,
                pendingApproval = null,
                webViewAlive = false,
                canGoBack = false,
                canGoForward = false,
                isFullscreen = false,
                previewMessageId = null,
                previewUrl = "",
                previewTitle = "",
                previewOauthNotice = "",
                previewError = ""
            )
            runCatching { onTracePersist(prev.activeConversationId, prev.activeMessageId, settled) }
        } else {
            _uiState.value = LiveUiState()
        }

        val server = bridgeServer
        bridgeServer = null
        activeCreds = null
        runCatching { server?.stop(wipeFiles = true) }
        destroyWebViewOnMain()
    }

    fun resolveApproval(requestId: String, allowed: Boolean) {
        val pending = _uiState.value.pendingApproval
        if (pending == null || pending.requestId != requestId) return
        _uiState.value = _uiState.value.copy(pendingApproval = null)
        approvalWaiter?.complete(allowed)
    }

    fun setExpanded(expanded: Boolean) {
        _uiState.value = _uiState.value.copy(isExpanded = expanded)
    }

    /**
     * Toggles the in-app fullscreen overlay reusing the exact same live WebView instance.
     * Default stays inline inside the message card (zero auto-fullscreen).
     */
    fun setFullscreen(fullscreen: Boolean) {
        val cur = _uiState.value
        if (!fullscreen) {
            _uiState.value = cur.copy(isFullscreen = false)
            return
        }
        if (!cur.webViewAlive || webView == null) return
        _uiState.value = cur.copy(isFullscreen = true, isExpanded = true)
    }

    /**
     * Opens a validated http/https URL inside the single recycled inline WebView for a message card
     * (used when tapping step rows or Sources chips instead of launching external Chrome).
     */
    fun openInlinePreview(conversationId: String, messageId: String, rawUrl: String): Boolean {
        val verdict = BrowserSecurityPolicy.validateUrl(rawUrl)
        if (!verdict.allowed) {
            return false
        }
        val normalized = verdict.normalizedUrl
        if (turnInProgress) {
            val active = _uiState.value
            // Do not steal the single recycled WebView from another message's active AI turn.
            if (active.activeMessageId != messageId) {
                return false
            }
            _uiState.value = active.copy(isExpanded = true)
            if (takeOverWaiter != null) {
                mainHandler.post {
                    ensureWebViewOnMain().loadUrl(normalized)
                }
            }
            return true
        }

        val oauthNotice = if (BrowserSecurityPolicy.isGoogleOAuthUrl(normalized)) {
            BrowserSecurityPolicy.GOOGLE_OAUTH_WEBVIEW_NOTICE
        } else {
            ""
        }
        val prev = _uiState.value
        val switchingMessage = prev.previewMessageId != null && prev.previewMessageId != messageId
        val isSamePreview = prev.previewMessageId == messageId && prev.webViewAlive
        _uiState.value = prev.copy(
            previewMessageId = messageId,
            previewUrl = BrowserSecurityPolicy.redactSecrets(normalized),
            previewTitle = if (isSamePreview) prev.previewTitle else BrowserSecurityPolicy.extractDisplayDomain(normalized),
            previewOauthNotice = oauthNotice,
            previewError = "",
            webViewAlive = true,
            isExpanded = true
        )
        mainHandler.post {
            val wv = ensureWebViewOnMain()
            if (switchingMessage) {
                wv.clearHistory()
            }
            if (wv.url != normalized || switchingMessage) {
                wv.loadUrl(normalized)
            }
            _uiState.value = _uiState.value.copy(
                webViewAlive = true,
                canGoBack = wv.canGoBack(),
                canGoForward = wv.canGoForward()
            )
        }
        return true
    }

    /** Destroys and recycles the inline WebView when collapsing a post-turn preview. */
    fun closePreviewIfIdle() {
        if (turnInProgress) return
        val prev = _uiState.value
        if (prev.previewMessageId == null && webView == null) return
        _uiState.value = prev.copy(
            previewMessageId = null,
            previewUrl = "",
            previewTitle = "",
            previewOauthNotice = "",
            previewError = "",
            webViewAlive = false,
            canGoBack = false,
            canGoForward = false,
            isExpanded = false,
            isFullscreen = false
        )
        destroyWebViewOnMain()
    }

    fun requestTakeOver() {
        val current = _uiState.value
        if (!turnInProgress || !current.webViewAlive) return
        if (takeOverWaiter == null) {
            takeOverWaiter = CompletableDeferred()
        }
        updateTrace {
            it.copy(
                status = BrowserAgentStatus.PAUSED_TAKEOVER,
                currentAction = "Paused — user in control"
            )
        }
        _uiState.value = _uiState.value.copy(isExpanded = true)
    }

    fun resumeAiFromTakeOver() {
        val waiter = takeOverWaiter
        takeOverWaiter = null
        updateTrace {
            it.copy(
                status = BrowserAgentStatus.RUNNING,
                currentAction = "Resuming AI"
            )
        }
        waiter?.complete(Unit)
    }

    fun userGoBack() {
        mainHandler.post {
            val wv = webView ?: return@post
            if (wv.canGoBack()) {
                wv.goBack()
            }
            _uiState.value = _uiState.value.copy(
                canGoBack = wv.canGoBack(),
                canGoForward = wv.canGoForward()
            )
        }
    }

    fun userGoForward() {
        mainHandler.post {
            val wv = webView ?: return@post
            if (wv.canGoForward()) {
                wv.goForward()
            }
            _uiState.value = _uiState.value.copy(
                canGoBack = wv.canGoBack(),
                canGoForward = wv.canGoForward()
            )
        }
    }

    fun userReload() {
        mainHandler.post {
            webView?.reload()
        }
    }

    /** Attaches the single recycled WebView to the inline Compose preview container. */
    fun attachWebView(container: FrameLayout) {
        mainHandler.post {
            val wv = webView ?: return@post
            val parent = wv.parent
            if (parent === container) return@post
            if (parent is ViewGroup) {
                parent.removeView(wv)
            }
            container.removeAllViews()
            container.addView(
                wv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            wv.requestLayout()
            container.requestLayout()
        }
    }

    /** Detaches without destroying so collapsed WebView keeps running smoothly. */
    fun detachWebView(container: FrameLayout) {
        mainHandler.post {
            val wv = webView
            if (wv != null && wv.parent === container) {
                container.removeView(wv)
            }
        }
    }

    fun clearAllBrowserData(onComplete: () -> Unit = {}) {
        stopActiveSession(markStatus = BrowserAgentStatus.STOPPED, persist = false)
        mainHandler.post {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
            }
            runCatching { WebStorage.getInstance().deleteAllData() }
            runCatching {
                val tmpWv = WebView(appContext)
                tmpWv.clearCache(true)
                tmpWv.clearFormData()
                tmpWv.clearHistory()
                tmpWv.destroy()
            }
            scope.launch {
                runCatching {
                    File(cliBridgeDir, BrowserBridgeProtocol.HOST_BROWSER_DIR_NAME).deleteRecursively()
                }
                mainHandler.post { onComplete() }
            }
        }
    }

    private fun resetIdleTimer() {
        idleJob?.cancel()
        if (turnInProgress) {
            idleJob = null
            return
        }
        idleJob = scope.launch {
            delay(BrowserSecurityPolicy.IDLE_DESTROY_TIMEOUT_MS)
            if (!turnInProgress && takeOverWaiter == null && approvalWaiter == null) {
                stopActiveSession(markStatus = BrowserAgentStatus.COMPLETED, persist = true)
            }
        }
    }

    private suspend fun handleBridgeRequest(
        req: BrowserBridgeProtocol.Request,
        sendHeartbeat: () -> Unit
    ): BrowserBridgeProtocol.Response {
        if (sessionCancelled) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "cancelled", errorMessage = "Turn stopped by user")
        }
        resetIdleTimer()

        // If user clicked Take Over, pause agy without tool timeout until Resume AI or Stop.
        val activeTakeOver = takeOverWaiter
        if (activeTakeOver != null && req.action != "status") {
            val heartbeatJob = scope.launch {
                while (!activeTakeOver.isCompleted && !sessionCancelled) {
                    sendHeartbeat()
                    delay(10_000L)
                }
            }
            try {
                activeTakeOver.await()
            } finally {
                heartbeatJob.cancel()
            }
            if (sessionCancelled) {
                return BrowserBridgeProtocol.Response(req.id, false, errorCode = "cancelled", errorMessage = "Turn stopped by user")
            }
            // Return fresh page state right after Resume AI so agy sees user's manual edits/login.
            val fresh = actionMutex.withLock { execReadState() }
            return BrowserBridgeProtocol.Response(req.id, true, fresh.put("resumed_from_takeover", true))
        }

        if (req.action == "status") {
            val t = _uiState.value.trace
            return BrowserBridgeProtocol.Response(
                req.id,
                true,
                JSONObject()
                    .put("status", t.status.wire)
                    .put("url", BrowserSecurityPolicy.redactSecrets(t.currentUrl))
                    .put("title", BrowserSecurityPolicy.redactSecrets(t.currentTitle))
                    .put("step_count", t.stepCount)
                    .put("max_steps", t.maxSteps)
                    .put("oauth_notice", t.oauthBlockedNotice)
                    .put("paused_takeover", takeOverWaiter != null)
            )
        }

        return actionMutex.withLock {
            val targetDesc = when (req.action) {
                "search" -> req.params.optString("query", "")
                "open" -> req.params.optString("url", "")
                "click", "type", "select" -> listOf(
                    req.params.optString("selector", ""),
                    req.params.optString("text", ""),
                    if (req.params.has("index")) "#${req.params.optInt("index")}" else ""
                ).firstOrNull { it.isNotBlank() }.orEmpty()
                else -> req.params.optString("direction", "")
            }
            val sig = BrowserSecurityPolicy.normalizeActionSignature(req.action, targetDesc)
            val loopVerdict = BrowserSecurityPolicy.checkLoopOrStepCap(
                recentSignatures = recentSignatures,
                nextSignature = sig,
                stepCount = stepCounter
            )
            if (loopVerdict.isLoop) {
                addStep(req.action, loopVerdict.reason, _uiState.value.trace.currentUrl, "blocked")
                return@withLock BrowserBridgeProtocol.Response(req.id, false, errorCode = "loop_or_cap", errorMessage = loopVerdict.reason)
            }
            recentSignatures.add(sig)
            stepCounter++

            try {
                when (req.action) {
                    "search" -> execSearch(req)
                    "open" -> execOpen(req)
                    "read_text" -> {
                        val state = execReadState()
                        addStep("read_text", "Read ${BrowserSecurityPolicy.extractDisplayDomain(state.optString("url"))}", state.optString("url"), "ok")
                        BrowserBridgeProtocol.Response(req.id, true, state)
                    }
                    "click" -> execClick(req, sendHeartbeat)
                    "type" -> execType(req, sendHeartbeat)
                    "select" -> execSelect(req, sendHeartbeat)
                    "scroll" -> execScroll(req)
                    "screenshot" -> execScreenshot(req)
                    "back" -> execBack(req)
                    else -> BrowserBridgeProtocol.Response(req.id, false, errorCode = "unsupported", errorMessage = "Unsupported action")
                }
            } catch (t: Throwable) {
                val msg = BrowserSecurityPolicy.redactSecrets(t.message ?: "Browser error")
                addStep(req.action, msg, _uiState.value.trace.currentUrl, "error")
                BrowserBridgeProtocol.Response(req.id, false, errorCode = "browser_error", errorMessage = msg)
            }
        }
    }

    private suspend fun execSearch(req: BrowserBridgeProtocol.Request): BrowserBridgeProtocol.Response {
        val query = req.params.optString("query", "").trim()
        if (query.isEmpty()) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "invalid_query", errorMessage = "Search query cannot be empty")
        }
        val maxResults = req.params.optInt("max_results", 5).coerceIn(1, 5)
        updateTrace { it.copy(currentAction = "Searching: ${query.take(40)}", stepCount = stepCounter) }

        var lastError = "No results found"
        for (engine in BrowserSearchEngine.entries) {
            if (sessionCancelled) break
            val url = engine.buildSearchUrl(query)
            val loaded = loadUrlAndWait(url, timeoutMs = 15_000L)
            if (!loaded) {
                lastError = "${engine.label} failed to load"
                continue
            }
            delay(450L)
            val pageInfo = evalJsonObject(EXTRACT_SEARCH_JS)
            val title = pageInfo.optString("title", "")
            val bodySample = pageInfo.optString("body_sample", "")
            if (BrowserSecurityPolicy.isCaptchaOrBlockedPage(title, bodySample)) {
                lastError = "${engine.label} returned CAPTCHA/block"
                addStep("search", "${engine.label} blocked — trying fallback", url, "blocked")
                continue
            }
            val rawItems = mutableListOf<Triple<String, String, String>>()
            val arr = pageInfo.optJSONArray("results")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    rawItems.add(
                        Triple(
                            o.optString("title", ""),
                            o.optString("url", ""),
                            o.optString("snippet", "")
                        )
                    )
                }
            }
            val parsed = BrowserSecurityPolicy.parseSearchResults(engine, rawItems, maxResults)
            if (parsed.isEmpty()) {
                lastError = "${engine.label} returned no readable results"
                continue
            }
            val resultsJson = JSONArray()
            parsed.forEach { r ->
                resultsJson.put(
                    JSONObject()
                        .put("title", r.title)
                        .put("url", r.url)
                        .put("snippet", r.snippet)
                )
            }
            addStep("search", "Searched '${query.take(36)}' via ${engine.label} (${parsed.size} results)", url, "ok")
            return BrowserBridgeProtocol.Response(
                req.id,
                true,
                JSONObject()
                    .put("engine", engine.label)
                    .put("query", BrowserSecurityPolicy.redactSecrets(query))
                    .put("results", resultsJson)
            )
        }
        return BrowserBridgeProtocol.Response(req.id, false, errorCode = "search_failed", errorMessage = lastError)
    }

    private suspend fun execOpen(req: BrowserBridgeProtocol.Request): BrowserBridgeProtocol.Response {
        val rawUrl = req.params.optString("url", "").trim()
        val verdict = BrowserSecurityPolicy.validateUrl(rawUrl)
        if (!verdict.allowed) {
            addStep("open", verdict.reason, rawUrl, "blocked")
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "blocked_url", errorMessage = verdict.reason)
        }
        val domain = BrowserSecurityPolicy.extractDisplayDomain(verdict.normalizedUrl)
        updateTrace { it.copy(currentAction = "Opening $domain", currentUrl = verdict.normalizedUrl, stepCount = stepCounter) }
        val loaded = loadUrlAndWait(verdict.normalizedUrl, timeoutMs = 20_000L)
        if (!loaded) {
            addStep("open", "Timed out loading $domain", verdict.normalizedUrl, "error")
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "load_timeout", errorMessage = "Timed out loading $domain")
        }
        delay(300L)
        val state = execReadState()
        addStep("open", "Opened ${state.optString("title").ifBlank { domain }}", state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state)
    }

    private suspend fun execReadState(): JSONObject {
        val data = evalJsonObject(EXTRACT_PAGE_STATE_JS)
        val url = data.optString("url", _uiState.value.trace.currentUrl)
        val title = BrowserSecurityPolicy.redactSecrets(data.optString("title", ""))
        val text = BrowserSecurityPolicy.boundText(data.optString("text", ""))
        val oauthNotice = if (BrowserSecurityPolicy.isGoogleOAuthUrl(url)) {
            BrowserSecurityPolicy.GOOGLE_OAUTH_WEBVIEW_NOTICE
        } else {
            ""
        }
        val captcha = BrowserSecurityPolicy.isCaptchaOrBlockedPage(title, text)
        if (url.isNotBlank() && BrowserSecurityPolicy.validateUrl(url).allowed && !url.contains("duckduckgo.com/html") && !url.contains("search.brave.com")) {
            if (readSources.none { it.url == url }) {
                readSources.add(BrowserSourceItem(title = title.ifBlank { BrowserSecurityPolicy.extractDisplayDomain(url) }, url = url))
            }
        }
        updateTrace {
            it.copy(
                currentUrl = url,
                currentTitle = title,
                oauthBlockedNotice = oauthNotice,
                sources = readSources.toList(),
                stepCount = stepCounter,
                elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            )
        }
        return JSONObject()
            .put("url", BrowserSecurityPolicy.redactSecrets(url))
            .put("title", title)
            .put("text", text)
            .put("elements", data.optJSONArray("elements") ?: JSONArray())
            .put("captcha_detected", captcha)
            .put("oauth_notice", oauthNotice)
            .put("step_count", stepCounter)
            .put("max_steps", BrowserSecurityPolicy.MAX_STEPS_PER_TURN)
    }

    private suspend fun execClick(
        req: BrowserBridgeProtocol.Request,
        sendHeartbeat: () -> Unit
    ): BrowserBridgeProtocol.Response {
        val paramsJson = JSONObject()
            .put("index", if (req.params.has("index")) req.params.optInt("index", -1) else -1)
            .put("selector", req.params.optString("selector", ""))
            .put("text", req.params.optString("text", ""))
        val inspect = evalJsonObject("($INSPECT_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!inspect.optBoolean("found", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "not_found", errorMessage = inspect.optString("error", "Element not found"))
        }
        val label = inspect.optString("label", "")
        val risk = BrowserSecurityPolicy.assessRisk(
            action = "click",
            targetLabel = label,
            elementType = inspect.optString("type", ""),
            isSubmit = inspect.optBoolean("is_submit", false),
            pageHasPasswordField = inspect.optBoolean("has_password", false),
            url = _uiState.value.trace.currentUrl,
            formActionText = inspect.optString("form_action", "")
        )
        if (risk.requiresApproval) {
            val allowed = requestUserApproval(
                action = "click",
                category = risk.category,
                reason = risk.reason,
                targetLabel = label,
                sendHeartbeat = sendHeartbeat
            )
            if (!allowed) {
                addStep("click", "Denied: ${label.take(40)}", _uiState.value.trace.currentUrl, "denied")
                return BrowserBridgeProtocol.Response(req.id, false, errorCode = "user_denied", errorMessage = "User denied risky action (${risk.category})")
            }
        }
        updateTrace { it.copy(currentAction = "Clicking: ${label.take(36)}", stepCount = stepCounter) }
        val res = evalJsonObject("($CLICK_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!res.optBoolean("ok", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "click_failed", errorMessage = res.optString("error", "Click failed"))
        }
        delay(650L)
        val state = execReadState()
        addStep("click", "Clicked ${label.take(40)}", state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state)
    }

    private suspend fun execType(
        req: BrowserBridgeProtocol.Request,
        sendHeartbeat: () -> Unit
    ): BrowserBridgeProtocol.Response {
        val textVal = req.params.optString("text", "")
        val submit = req.params.optBoolean("submit", false)
        val paramsJson = JSONObject()
            .put("index", if (req.params.has("index")) req.params.optInt("index", -1) else -1)
            .put("selector", req.params.optString("selector", ""))
            .put("text", textVal)
            .put("submit", submit)
        val inspect = evalJsonObject("($INSPECT_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!inspect.optBoolean("found", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "not_found", errorMessage = inspect.optString("error", "Input not found"))
        }
        val label = inspect.optString("label", "")
        val risk = BrowserSecurityPolicy.assessRisk(
            action = "type",
            targetLabel = label,
            elementType = inspect.optString("type", ""),
            isSubmit = submit,
            pageHasPasswordField = inspect.optBoolean("has_password", false),
            url = _uiState.value.trace.currentUrl,
            formActionText = inspect.optString("form_action", "")
        )
        if (risk.requiresApproval) {
            val allowed = requestUserApproval(
                action = if (submit) "type+submit" else "type",
                category = risk.category,
                reason = risk.reason,
                targetLabel = label,
                sendHeartbeat = sendHeartbeat
            )
            if (!allowed) {
                addStep("type", "Denied: ${label.take(40)}", _uiState.value.trace.currentUrl, "denied")
                return BrowserBridgeProtocol.Response(req.id, false, errorCode = "user_denied", errorMessage = "User denied risky form action (${risk.category})")
            }
        }
        val isPassword = inspect.optString("type", "").equals("password", ignoreCase = true)
        val safeSummary = if (isPassword) "Entered password (redacted)" else "Typed into ${label.take(36)}"
        updateTrace { it.copy(currentAction = safeSummary, stepCount = stepCounter) }
        val res = evalJsonObject("($TYPE_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!res.optBoolean("ok", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "type_failed", errorMessage = res.optString("error", "Type failed"))
        }
        delay(if (submit) 800L else 250L)
        val state = execReadState()
        addStep("type", safeSummary, state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state)
    }

    private suspend fun execSelect(
        req: BrowserBridgeProtocol.Request,
        sendHeartbeat: () -> Unit
    ): BrowserBridgeProtocol.Response {
        val value = req.params.optString("value", "")
        val paramsJson = JSONObject()
            .put("index", if (req.params.has("index")) req.params.optInt("index", -1) else -1)
            .put("selector", req.params.optString("selector", ""))
            .put("value", value)
        val inspect = evalJsonObject("($INSPECT_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!inspect.optBoolean("found", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "not_found", errorMessage = inspect.optString("error", "Select not found"))
        }
        val label = inspect.optString("label", "")
        val risk = BrowserSecurityPolicy.assessRisk(
            action = "select",
            targetLabel = "$label $value",
            elementType = "select",
            isSubmit = false,
            url = _uiState.value.trace.currentUrl
        )
        if (risk.requiresApproval) {
            val allowed = requestUserApproval("select", risk.category, risk.reason, "$label -> $value", sendHeartbeat)
            if (!allowed) {
                addStep("select", "Denied: ${label.take(36)}", _uiState.value.trace.currentUrl, "denied")
                return BrowserBridgeProtocol.Response(req.id, false, errorCode = "user_denied", errorMessage = "User denied selection (${risk.category})")
            }
        }
        val res = evalJsonObject("($SELECT_TARGET_JS)(${JSONObject.quote(paramsJson.toString())})")
        if (!res.optBoolean("ok", false)) {
            return BrowserBridgeProtocol.Response(req.id, false, errorCode = "select_failed", errorMessage = res.optString("error", "Select failed"))
        }
        delay(250L)
        val state = execReadState()
        addStep("select", "Selected '${value.take(28)}' in ${label.take(24)}", state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state)
    }

    private suspend fun execScroll(req: BrowserBridgeProtocol.Request): BrowserBridgeProtocol.Response {
        val dir = req.params.optString("direction", "down").lowercase()
        val amount = req.params.optInt("amount", 700).coerceIn(100, 3000)
        val js = when (dir) {
            "top" -> "window.scrollTo(0, 0); 'ok';"
            "bottom" -> "window.scrollTo(0, document.body.scrollHeight); 'ok';"
            "up" -> "window.scrollBy(0, -$amount); 'ok';"
            else -> "window.scrollBy(0, $amount); 'ok';"
        }
        evalRaw(js)
        delay(250L)
        val state = execReadState()
        addStep("scroll", "Scrolled $dir", state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state)
    }

    private suspend fun execBack(req: BrowserBridgeProtocol.Request): BrowserBridgeProtocol.Response {
        val moved = withContext(Dispatchers.Main.immediate) {
            val wv = webView ?: return@withContext false
            if (wv.canGoBack()) {
                wv.goBack()
                true
            } else {
                false
            }
        }
        if (moved) delay(450L)
        val state = execReadState()
        addStep("back", if (moved) "Navigated back" else "No prior history", state.optString("url"), "ok")
        return BrowserBridgeProtocol.Response(req.id, true, state.put("navigated_back", moved))
    }

    private suspend fun execScreenshot(req: BrowserBridgeProtocol.Request): BrowserBridgeProtocol.Response {
        val server = bridgeServer
            ?: return BrowserBridgeProtocol.Response(req.id, false, errorCode = "no_session", errorMessage = "Browser session inactive")
        val shot = withContext(Dispatchers.Main.immediate) {
            val wv = ensureWebViewOnMain()
            val srcW = wv.width.takeIf { it > 0 } ?: 1080
            val srcH = wv.height.takeIf { it > 0 } ?: 720
            val scale = (BrowserSecurityPolicy.MAX_SCREENSHOT_EDGE_PX.toFloat() / maxOf(srcW, srcH).toFloat()).coerceAtMost(1f)
            val outW = (srcW * scale).toInt().coerceAtLeast(1)
            val outH = (srcH * scale).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            wv.draw(canvas)
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, BrowserSecurityPolicy.SCREENSHOT_JPEG_QUALITY, baos)
            bmp.recycle()
            Triple(baos.toByteArray(), outW, outH)
        }
        val (bytes, w, h) = shot
        val fileName = "shot_${req.id}.jpg"
        val outFile = File(server.sessionDir, fileName)
        runCatching {
            server.sessionDir.mkdirs()
            outFile.writeBytes(bytes)
            runCatching { android.system.Os.chmod(outFile.absolutePath, 0b110_100_100) }
                .onFailure { outFile.setReadable(true, false) }
        }
        val guestPath = "${server.guestSessionDir}/$fileName"
        addStep("screenshot", "Captured screenshot (${w}x${h})", _uiState.value.trace.currentUrl, "ok")
        return BrowserBridgeProtocol.Response(
            req.id,
            true,
            JSONObject()
                .put("path", guestPath)
                .put("mime_type", "image/jpeg")
                .put("width", w)
                .put("height", h)
                .put("size_bytes", bytes.size)
                .put("image_base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        )
    }

    private suspend fun requestUserApproval(
        action: String,
        category: String,
        reason: String,
        targetLabel: String,
        sendHeartbeat: () -> Unit
    ): Boolean {
        val reqId = "ap_${UUID.randomUUID().toString().take(8)}"
        val expiresAt = System.currentTimeMillis() + BrowserSecurityPolicy.APPROVAL_TIMEOUT_MS
        val approval = BrowserApprovalRequest(
            requestId = reqId,
            action = action,
            category = category,
            reason = reason,
            targetLabel = BrowserSecurityPolicy.redactSecrets(targetLabel).take(80),
            url = BrowserSecurityPolicy.redactSecrets(_uiState.value.trace.currentUrl),
            expiresAtMs = expiresAt
        )
        val waiter = CompletableDeferred<Boolean>()
        approvalWaiter = waiter
        _uiState.value = _uiState.value.copy(
            pendingApproval = approval,
            isExpanded = true,
            trace = _uiState.value.trace.copy(
                status = BrowserAgentStatus.WAITING_APPROVAL,
                currentAction = "Approval required ($category)"
            )
        )
        val hbJob = scope.launch {
            while (!waiter.isCompleted && !sessionCancelled) {
                sendHeartbeat()
                delay(10_000L)
            }
        }
        return try {
            // Deny on timeout or doubt.
            withTimeoutOrNull(BrowserSecurityPolicy.APPROVAL_TIMEOUT_MS) { waiter.await() } ?: false
        } finally {
            hbJob.cancel()
            approvalWaiter = null
            _uiState.value = _uiState.value.copy(
                pendingApproval = null,
                trace = _uiState.value.trace.copy(status = BrowserAgentStatus.RUNNING)
            )
        }
    }

    private suspend fun loadUrlAndWait(url: String, timeoutMs: Long): Boolean {
        val waiter = CompletableDeferred<Boolean>()
        pageLoadWaiter = waiter
        withContext(Dispatchers.Main.immediate) {
            val wv = ensureWebViewOnMain()
            wv.loadUrl(url)
        }
        val ok = withTimeoutOrNull(timeoutMs) { waiter.await() } ?: false
        if (pageLoadWaiter === waiter) pageLoadWaiter = null
        return ok
    }

    private suspend fun evalRaw(script: String): String =
        withTimeoutOrNull(10_000L) {
            withContext(Dispatchers.Main.immediate) {
                val wv = ensureWebViewOnMain()
                suspendCancellableCoroutine { cont ->
                    wv.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value ?: "null")
                    }
                }
            }
        } ?: "null"

    private suspend fun evalJsonObject(script: String): JSONObject {
        val raw = evalRaw(script)
        if (raw.isBlank() || raw == "null") return JSONObject()
        return runCatching {
            val unwrapped = if (raw.startsWith("\"") && raw.endsWith("\"")) {
                JSONArray("[$raw]").getString(0)
            } else {
                raw
            }
            JSONObject(unwrapped)
        }.getOrDefault(JSONObject())
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun ensureWebViewOnMain(): WebView {
        webView?.let { return it }
        val wv = WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.loadsImagesAutomatically = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = true
            overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFocusable = true
            isFocusableInTouchMode = true
            // Match proven Canvas HTML Preview 1-finger touch pattern so parent Compose
            // LazyColumn/Drawer never steals single-finger scroll, swipe, tap, or pinch.
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
            // Untrusted pages must never receive any Kotlin JS bridge object.
            // Never spoof User-Agent for Google OAuth.
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    val verdict = BrowserSecurityPolicy.validateUrl(target)
                    if (!verdict.allowed) {
                        if (turnInProgress) {
                            addStep("nav", verdict.reason, target, "blocked")
                        } else {
                            _uiState.value = _uiState.value.copy(previewError = verdict.reason)
                        }
                        return true
                    }
                    if (BrowserSecurityPolicy.isGoogleOAuthUrl(target)) {
                        if (turnInProgress) {
                            updateTrace { it.copy(oauthBlockedNotice = BrowserSecurityPolicy.GOOGLE_OAUTH_WEBVIEW_NOTICE) }
                        } else if (_uiState.value.previewMessageId != null) {
                            _uiState.value = _uiState.value.copy(previewOauthNotice = BrowserSecurityPolicy.GOOGLE_OAUTH_WEBVIEW_NOTICE)
                        }
                    }
                    return false
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (view !== webView) return
                    _uiState.value = _uiState.value.copy(
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (view !== webView) return
                    val currentUrl = url.orEmpty()
                    val oauthNotice = if (BrowserSecurityPolicy.isGoogleOAuthUrl(currentUrl)) {
                        BrowserSecurityPolicy.GOOGLE_OAUTH_WEBVIEW_NOTICE
                    } else {
                        ""
                    }
                    val cur = _uiState.value
                    if (turnInProgress) {
                        _uiState.value = cur.copy(
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                            webViewAlive = true,
                            trace = cur.trace.copy(
                                currentUrl = currentUrl,
                                currentTitle = BrowserSecurityPolicy.redactSecrets(view?.title.orEmpty()),
                                oauthBlockedNotice = oauthNotice
                            )
                        )
                        pageLoadWaiter?.complete(true)
                    } else if (cur.previewMessageId != null) {
                        _uiState.value = cur.copy(
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                            webViewAlive = true,
                            previewUrl = BrowserSecurityPolicy.redactSecrets(currentUrl),
                            previewTitle = BrowserSecurityPolicy.redactSecrets(view?.title.orEmpty()),
                            previewOauthNotice = oauthNotice,
                            previewError = ""
                        )
                    }
                }
            }
        }
        // Provide a sensible off-screen default layout size so headless screenshots work even when collapsed.
        wv.layout(0, 0, 1080, 1600)
        webView = wv
        _uiState.value = _uiState.value.copy(webViewAlive = true, canGoBack = false, canGoForward = false)
        return wv
    }

    private fun destroyWebViewOnMain() {
        mainHandler.post {
            val wv = webView ?: return@post
            webView = null
            runCatching {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
            _uiState.value = _uiState.value.copy(
                webViewAlive = false,
                canGoBack = false,
                canGoForward = false,
                isFullscreen = false
            )
        }
    }

    private fun updateTrace(transform: (BrowserTurnTrace) -> BrowserTurnTrace) {
        val prev = _uiState.value
        val nextTrace = transform(prev.trace)
        _uiState.value = prev.copy(trace = nextTrace)
        if (prev.activeConversationId != null && prev.activeMessageId != null) {
            runCatching { onTracePersist(prev.activeConversationId, prev.activeMessageId, nextTrace) }
        }
    }

    private fun addStep(action: String, summary: String, url: String, status: String) {
        steps.add(
            BrowserStepRecord(
                id = "st_${steps.size + 1}",
                action = action,
                summary = BrowserSecurityPolicy.redactSecrets(summary),
                url = BrowserSecurityPolicy.redactSecrets(url),
                status = status,
                timestampMs = System.currentTimeMillis()
            )
        )
        updateTrace {
            it.copy(
                steps = steps.toList(),
                stepCount = stepCounter,
                elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            )
        }
    }

    companion object {
        private const val EXTRACT_SEARCH_JS = """
(function() {
  try {
    var out = [];
    var anchors = document.querySelectorAll('a.result__a, a[data-testid="result-title-a"], .snippet-title a, .w-gl__result-title, a[href]');
    for (var i = 0; i < anchors.length && out.length < 15; i++) {
      var a = anchors[i];
      var href = a.getAttribute('href') || '';
      var text = (a.innerText || a.textContent || '').trim();
      if (!href || text.length < 3) continue;
      if (href.indexOf('javascript:') === 0 || href.indexOf('#') === 0) continue;
      var container = a.closest('.result, .snippet, .w-gl__result, article, li') || a.parentElement;
      var snipEl = container ? container.querySelector('.result__snippet, .snippet-description, .w-gl__description, p') : null;
      var snip = snipEl ? (snipEl.innerText || snipEl.textContent || '').trim().slice(0, 260) : '';
      out.push({ title: text.slice(0, 140), url: href, snippet: snip });
    }
    return JSON.stringify({
      title: document.title || '',
      body_sample: (document.body ? document.body.innerText : '').slice(0, 1500),
      results: out
    });
  } catch (e) {
    return JSON.stringify({ title: '', body_sample: '', results: [], error: String(e) });
  }
})();
"""

        private const val EXTRACT_PAGE_STATE_JS = """
(function() {
  try {
    var elems = [];
    var nodes = document.querySelectorAll('a[href], button, input, textarea, select, [role="button"]');
    var idx = 0;
    for (var i = 0; i < nodes.length && elems.length < 45; i++) {
      var el = nodes[i];
      var rect = el.getBoundingClientRect();
      if (rect.width === 0 && rect.height === 0) continue;
      idx++;
      el.setAttribute('data-cg-idx', String(idx));
      var tag = el.tagName.toLowerCase();
      var type = (el.getAttribute('type') || '').toLowerCase();
      var label = (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('name') || el.value || '').trim().replace(/\s+/g, ' ').slice(0, 80);
      var item = { index: idx, tag: tag, type: type, label: label };
      if (tag === 'select') {
        var opts = [];
        for (var j = 0; j < el.options.length && j < 12; j++) {
          opts.push(el.options[j].text.slice(0, 40));
        }
        item.options = opts;
      }
      elems.push(item);
    }
    return JSON.stringify({
      url: location.href,
      title: document.title || '',
      text: (document.body ? document.body.innerText : '').slice(0, 12000),
      elements: elems
    });
  } catch (e) {
    return JSON.stringify({ url: location.href || '', title: '', text: '', elements: [], error: String(e) });
  }
})();
"""

        private const val INSPECT_TARGET_JS = """
function(rawArgs) {
  try {
    var args = JSON.parse(rawArgs);
    var el = null;
    if (args.index > 0) el = document.querySelector('[data-cg-idx="' + args.index + '"]');
    if (!el && args.selector) el = document.querySelector(args.selector);
    if (!el && args.text) {
      var wanted = String(args.text).toLowerCase();
      var cands = document.querySelectorAll('a, button, input[type="submit"], [role="button"]');
      for (var i = 0; i < cands.length; i++) {
        var t = (cands[i].innerText || cands[i].value || cands[i].getAttribute('aria-label') || '').toLowerCase();
        if (t.indexOf(wanted) !== -1) { el = cands[i]; break; }
      }
    }
    if (!el) return JSON.stringify({ found: false, error: 'Target element not found' });
    var tag = el.tagName.toLowerCase();
    var type = (el.getAttribute('type') || '').toLowerCase();
    var form = el.form || el.closest('form');
    var formAction = form ? (form.getAttribute('action') || '') : '';
    var hasPassword = !!document.querySelector('input[type="password"]');
    var isSubmit = (tag === 'button' && type !== 'button') || (tag === 'input' && (type === 'submit' || type === 'image'));
    var label = (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('name') || el.value || tag).trim().slice(0, 100);
    return JSON.stringify({ found: true, tag: tag, type: type, label: label, is_submit: isSubmit, has_password: hasPassword, form_action: formAction });
  } catch (e) {
    return JSON.stringify({ found: false, error: String(e) });
  }
}
"""

        private const val CLICK_TARGET_JS = """
function(rawArgs) {
  try {
    var args = JSON.parse(rawArgs);
    var el = null;
    if (args.index > 0) el = document.querySelector('[data-cg-idx="' + args.index + '"]');
    if (!el && args.selector) el = document.querySelector(args.selector);
    if (!el && args.text) {
      var wanted = String(args.text).toLowerCase();
      var cands = document.querySelectorAll('a, button, input[type="submit"], [role="button"]');
      for (var i = 0; i < cands.length; i++) {
        var t = (cands[i].innerText || cands[i].value || cands[i].getAttribute('aria-label') || '').toLowerCase();
        if (t.indexOf(wanted) !== -1) { el = cands[i]; break; }
      }
    }
    if (!el) return JSON.stringify({ ok: false, error: 'Target element not found' });
    el.scrollIntoView({ block: 'center', behavior: 'instant' });
    el.click();
    return JSON.stringify({ ok: true });
  } catch (e) {
    return JSON.stringify({ ok: false, error: String(e) });
  }
}
"""

        private const val TYPE_TARGET_JS = """
function(rawArgs) {
  try {
    var args = JSON.parse(rawArgs);
    var el = null;
    if (args.index > 0) el = document.querySelector('[data-cg-idx="' + args.index + '"]');
    if (!el && args.selector) el = document.querySelector(args.selector);
    if (!el) return JSON.stringify({ ok: false, error: 'Input element not found' });
    el.scrollIntoView({ block: 'center', behavior: 'instant' });
    el.focus();
    el.value = String(args.text || '');
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    if (args.submit) {
      if (el.form && typeof el.form.requestSubmit === 'function') {
        el.form.requestSubmit();
      } else if (el.form) {
        el.form.submit();
      } else {
        el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      }
    }
    return JSON.stringify({ ok: true });
  } catch (e) {
    return JSON.stringify({ ok: false, error: String(e) });
  }
}
"""

        private const val SELECT_TARGET_JS = """
function(rawArgs) {
  try {
    var args = JSON.parse(rawArgs);
    var el = null;
    if (args.index > 0) el = document.querySelector('[data-cg-idx="' + args.index + '"]');
    if (!el && args.selector) el = document.querySelector(args.selector);
    if (!el || el.tagName.toLowerCase() !== 'select') return JSON.stringify({ ok: false, error: 'Select element not found' });
    var wanted = String(args.value || '').toLowerCase();
    var matched = false;
    for (var i = 0; i < el.options.length; i++) {
      if (el.options[i].value.toLowerCase() === wanted || el.options[i].text.toLowerCase() === wanted) {
        el.selectedIndex = i;
        matched = true;
        break;
      }
    }
    if (!matched) return JSON.stringify({ ok: false, error: 'Option not found' });
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return JSON.stringify({ ok: true });
  } catch (e) {
    return JSON.stringify({ ok: false, error: String(e) });
  }
}
"""
    }
}
