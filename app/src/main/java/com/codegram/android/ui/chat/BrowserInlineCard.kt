package com.codegram.android.ui.chat

import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codegram.android.R
import com.codegram.android.data.BrowserAgentStatus
import com.codegram.android.data.BrowserApprovalRequest
import com.codegram.android.data.BrowserSecurityPolicy
import com.codegram.android.data.BrowserTurnTrace
import com.codegram.android.runtime.ExternalUrlDispatcher
import com.codegram.android.runtime.LiveBrowserController
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.util.Locale

/**
 * Inline Live Browser Agent card rendered strictly inside an assistant message bubble.
 * Old persisted messages only render summary/steps/sources and NEVER create a WebView.
 */
@Composable
fun BrowserInlineCard(
    trace: BrowserTurnTrace,
    isLiveForThisMessage: Boolean,
    webViewAlive: Boolean,
    canGoBack: Boolean,
    pendingApproval: BrowserApprovalRequest?,
    controller: LiveBrowserController?,
    conversationId: String = "",
    messageId: String = "",
    isPreviewForThisMessage: Boolean = false,
    previewUrl: String = "",
    previewOauthNotice: String = "",
    previewError: String = "",
    canGoForward: Boolean = false,
    isFullscreen: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    val isLive = isLiveForThisMessage && (
        trace.status == BrowserAgentStatus.RUNNING ||
            trace.status == BrowserAgentStatus.WAITING_APPROVAL ||
            trace.status == BrowserAgentStatus.PAUSED_TAKEOVER
        )
    val showWebPreview = (isLiveForThisMessage || isPreviewForThisMessage) && webViewAlive && controller != null
    val activeDisplayUrl = if (isPreviewForThisMessage && previewUrl.isNotBlank()) {
        previewUrl
    } else {
        trace.currentUrl
    }
    val activeDisplayDomain = BrowserSecurityPolicy.extractDisplayDomain(activeDisplayUrl)
        .ifBlank { trace.domain }
    val effectiveOauthNotice = if (isPreviewForThisMessage && previewOauthNotice.isNotBlank()) {
        previewOauthNotice
    } else {
        trace.oauthBlockedNotice
    }
    val canOpenExternal = activeDisplayUrl.startsWith("http://") || activeDisplayUrl.startsWith("https://")
    var webExpanded by remember(messageId, isLive) { mutableStateOf(isLive || isPreviewForThisMessage) }
    var stepsExpanded by remember(messageId) { mutableStateOf(isLive) }
    val openUrlInline: (String) -> Unit = { rawUrl ->
        if (controller != null && BrowserSecurityPolicy.validateUrl(rawUrl).allowed) {
            if (controller.openInlinePreview(conversationId, messageId, rawUrl)) {
                webExpanded = true
            }
        }
    }

    LaunchedEffect(pendingApproval?.requestId, trace.status) {
        if (pendingApproval != null || trace.status == BrowserAgentStatus.PAUSED_TAKEOVER) {
            webExpanded = true
        }
    }
    LaunchedEffect(isPreviewForThisMessage, previewUrl, webViewAlive) {
        if (isPreviewForThisMessage && webViewAlive) {
            webExpanded = true
        }
    }

    val cardBg = if (c.isDark) Color(0xFF0A1638) else Color(0xFFFFFFFF)
    val subBg = if (c.isDark) Color(0xFF10204D) else Color(0xFFF1F5F9)
    val accentInk = if (c.isDark) Color(0xFF60A5FA) else c.accent
    val borderColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.24f) else Color(0xFFE2E8F0)
    val statusColor = when (trace.status) {
        BrowserAgentStatus.RUNNING -> accentInk
        BrowserAgentStatus.WAITING_APPROVAL, BrowserAgentStatus.PAUSED_TAKEOVER -> Color(0xFFF59E0B)
        BrowserAgentStatus.COMPLETED -> Color(0xFF10B981)
        BrowserAgentStatus.ERROR -> Color(0xFFEF4444)
        else -> c.textMuted
    }

    val elapsedSec = (trace.elapsedMs / 1000L).coerceAtLeast(0L)
    val elapsedText = if (elapsedSec >= 60L) {
        String.format(Locale.US, "%dm %02ds", elapsedSec / 60L, elapsedSec % 60L)
    } else {
        "${elapsedSec}s"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header: action, domain, step count, elapsed time, status pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { stepsExpanded = !stepsExpanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (trace.status == BrowserAgentStatus.RUNNING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = accentInk
                    )
                } else {
                    CodeGramSvgIcon(
                        R.drawable.ic_globe,
                        "Browser",
                        size = 16.dp,
                        tint = statusColor
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trace.currentAction.ifBlank { "Browser Agent" },
                        color = c.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        if (trace.domain.isNotBlank()) append(trace.domain).append(" · ")
                        append("${trace.stepCount}/${trace.maxSteps} steps")
                        if (elapsedSec > 0L) append(" · $elapsedText")
                    }
                    Text(
                        text = meta,
                        color = c.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = trace.status.label,
                        color = statusColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (trace.steps.isNotEmpty()) {
                    CodeGramSvgIcon(
                        if (stepsExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                        "Toggle steps",
                        size = 16.dp,
                        tint = c.textMuted
                    )
                }
            }

            // Honest Google OAuth WebView block notice (zero User-Agent spoofing)
            if (effectiveOauthNotice.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                        .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_warning, "Notice", size = 16.dp, tint = Color(0xFFF59E0B))
                    Text(
                        text = effectiveOauthNotice,
                        color = c.textPrimary,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (isPreviewForThisMessage && previewError.isNotBlank()) {
                Text(
                    text = previewError,
                    color = Color(0xFFEF4444),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 6.dp)
                )
            }

            // Inline Kotlin-enforced Safety Approval Card (payment, password submit, delete, account change)
            if (pendingApproval != null && isLiveForThisMessage && controller != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFEF4444).copy(alpha = if (c.isDark) 0.14f else 0.08f))
                        .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.48f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_shield_alert, "Approval required", size = 16.dp, tint = Color(0xFFEF4444))
                        Text(
                            text = "Confirm ${pendingApproval.category} action",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "${pendingApproval.reason}\nTarget: ${pendingApproval.targetLabel}",
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = subBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { controller.resolveApproval(pendingApproval.requestId, allowed = false) }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text("Deny", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFEF4444),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { controller.resolveApproval(pendingApproval.requestId, allowed = true) }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text("Allow once", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Collapsible Step Log
            AnimatedVisibility(
                visible = stepsExpanded && trace.steps.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(subBg)
                        .heightIn(max = 150.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    trace.steps.forEach { step ->
                        val dotColor = when (step.status) {
                            "ok" -> Color(0xFF10B981)
                            "blocked", "denied" -> Color(0xFFF59E0B)
                            "error" -> Color(0xFFEF4444)
                            else -> accentInk
                        }
                        val stepHasValidUrl = controller != null && BrowserSecurityPolicy.validateUrl(step.url).allowed
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .let { base ->
                                    if (stepHasValidUrl) base.clickable { openUrlInline(step.url) } else base
                                }
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = step.summary.ifBlank { step.action },
                                color = c.textPrimary,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (stepHasValidUrl) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_chevron_right,
                                    "Open inline preview",
                                    size = 13.dp,
                                    tint = accentInk.copy(alpha = 0.78f)
                                )
                            }
                        }
                    }
                }
            }

            // Collapsible Live / Preview WebView (only mounted when controller owns the single recycled WebView!)
            if (showWebPreview && controller != null) {
                val isPaused = isLive && trace.status == BrowserAgentStatus.PAUSED_TAKEOVER
                // Clean 2-line inline toolbar so domain stays readable and all touch targets stay spacious.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(subBg)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CodeGramSvgIcon(
                            if (activeDisplayUrl.startsWith("https://")) R.drawable.ic_lock else R.drawable.ic_globe,
                            null,
                            size = 13.dp,
                            tint = if (activeDisplayUrl.startsWith("https://")) Color(0xFF10B981) else c.textMuted
                        )
                        Text(
                            text = activeDisplayDomain.ifBlank { "Loading..." },
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = when {
                                isPaused -> Color(0xFF10B981)
                                isLive -> accentInk
                                else -> accentInk.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.clickable(enabled = isLive) {
                                if (isPaused) controller.resumeAiFromTakeOver() else controller.requestTakeOver()
                            }
                        ) {
                            Text(
                                text = if (isPaused) "Resume AI" else "Take Over",
                                color = Color.White.copy(alpha = if (isLive) 1f else 0.7f),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = canGoBack) { controller.userGoBack() },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_arrow_left,
                                    "Back",
                                    size = 15.dp,
                                    tint = if (canGoBack) c.textPrimary else c.textMuted.copy(alpha = 0.45f)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = canGoForward) { controller.userGoForward() },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_arrow_right,
                                    "Forward",
                                    size = 15.dp,
                                    tint = if (canGoForward) c.textPrimary else c.textMuted.copy(alpha = 0.45f)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { controller.userReload() },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_refresh, "Reload", size = 15.dp, tint = c.textPrimary)
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = canOpenExternal) {
                                        ExternalUrlDispatcher.openManual(context, activeDisplayUrl)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_external_link,
                                    "Open in Chrome",
                                    size = 15.dp,
                                    tint = if (canOpenExternal) accentInk else c.textMuted.copy(alpha = 0.45f)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { controller.setFullscreen(true) },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_fullscreen,
                                    "Fullscreen",
                                    size = 15.dp,
                                    tint = accentInk
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        if (webExpanded) {
                                            webExpanded = false
                                            if (isLive) {
                                                controller.setExpanded(false)
                                            } else {
                                                controller.closePreviewIfIdle()
                                            }
                                        } else {
                                            webExpanded = true
                                            controller.setExpanded(true)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    if (webExpanded) R.drawable.ic_chevron_up else R.drawable.ic_expand,
                                    if (webExpanded) "Collapse preview" else "Expand preview",
                                    size = 15.dp,
                                    tint = c.textPrimary
                                )
                            }
                        }
                    }
                }

                // Detach-only WebView container: unmounted while fullscreen overlay owns the exact same instance.
                if (webExpanded && !isFullscreen) {
                    var holder by remember { mutableStateOf<FrameLayout?>(null) }
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).also { frame ->
                                holder = frame
                                controller.attachWebView(frame)
                            }
                        },
                        update = { frame ->
                            controller.attachWebView(frame)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .padding(horizontal = 10.dp)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                    )
                    DisposableEffect(controller) {
                        onDispose {
                            holder?.let { controller.detachWebView(it) }
                        }
                    }
                }
            }

            // Clickable Sources strip (strictly pages actually read)
            if (trace.sources.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sources",
                        color = c.textMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    trace.sources.forEach { src ->
                        val domain = BrowserSecurityPolicy.extractDisplayDomain(src.url).ifBlank { src.title }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = subBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier.clickable { openUrlInline(src.url) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_globe, null, size = 11.dp, tint = accentInk)
                                Text(
                                    text = domain,
                                    color = c.textPrimary,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen in-app Browser Agent overlay that reparents and reuses the exact same live
 * WebView instance from the inline card (preserving page, scroll, cookies, Back/Forward,
 * Reload, Take Over, and Open in Chrome with zero reload).
 */
@Composable
fun BrowserFullscreenOverlay(
    state: LiveBrowserController.LiveUiState,
    controller: LiveBrowserController,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    val isLive = state.trace.status == BrowserAgentStatus.RUNNING ||
        state.trace.status == BrowserAgentStatus.WAITING_APPROVAL ||
        state.trace.status == BrowserAgentStatus.PAUSED_TAKEOVER
    val isPaused = isLive && state.trace.status == BrowserAgentStatus.PAUSED_TAKEOVER
    val isPreview = state.previewMessageId != null
    val activeUrl = if (isPreview && state.previewUrl.isNotBlank()) state.previewUrl else state.trace.currentUrl
    val activeDomain = BrowserSecurityPolicy.extractDisplayDomain(activeUrl).ifBlank { state.trace.domain }
    val oauthNotice = if (isPreview && state.previewOauthNotice.isNotBlank()) {
        state.previewOauthNotice
    } else {
        state.trace.oauthBlockedNotice
    }
    val canOpenExternal = activeUrl.startsWith("http://") || activeUrl.startsWith("https://")
    val barBg = if (c.isDark) Color(0xFF0A1638) else Color(0xFFFFFFFF)
    val surfaceBg = if (c.isDark) Color(0xFF000000) else Color(0xFFF8FAFC)
    val accentInk = if (c.isDark) Color(0xFF60A5FA) else c.accent
    val dividerColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.22f) else Color(0xFFE2E8F0)

    BackHandler(enabled = true) {
        controller.setFullscreen(false)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        // Top header bar: Exit Fullscreen, lock/domain, Take Over / Resume AI
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(barBg)
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable { controller.setFullscreen(false) },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    R.drawable.ic_fullscreen_exit,
                    "Exit fullscreen",
                    size = 18.dp,
                    tint = c.textPrimary
                )
            }
            CodeGramSvgIcon(
                if (activeUrl.startsWith("https://")) R.drawable.ic_lock else R.drawable.ic_globe,
                null,
                size = 14.dp,
                tint = if (activeUrl.startsWith("https://")) Color(0xFF10B981) else c.textMuted
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = activeDomain.ifBlank { "Browser" },
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (activeUrl.isNotBlank()) {
                    Text(
                        text = activeUrl,
                        color = c.textMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = when {
                    isPaused -> Color(0xFF10B981)
                    isLive -> accentInk
                    else -> accentInk.copy(alpha = 0.35f)
                },
                modifier = Modifier.clickable(enabled = isLive) {
                    if (isPaused) controller.resumeAiFromTakeOver() else controller.requestTakeOver()
                }
            ) {
                Text(
                    text = if (isPaused) "Resume AI" else "Take Over",
                    color = Color.White.copy(alpha = if (isLive) 1f else 0.7f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor)
        )

        if (oauthNotice.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_warning, "Notice", size = 16.dp, tint = Color(0xFFF59E0B))
                Text(
                    text = oauthNotice,
                    color = c.textPrimary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Reuse the EXACT same live WebView instance (zero reload, scroll/cookies preserved).
        var holder by remember { mutableStateOf<FrameLayout?>(null) }
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).also { frame ->
                    holder = frame
                    controller.attachWebView(frame)
                }
            },
            update = { frame ->
                controller.attachWebView(frame)
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
        DisposableEffect(controller) {
            onDispose {
                holder?.let { controller.detachWebView(it) }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor)
        )
        // Bottom navigation bar: Back, Forward, Reload, Open in Chrome, Exit Fullscreen
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(barBg)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = state.canGoBack) { controller.userGoBack() },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    R.drawable.ic_arrow_left,
                    "Back",
                    size = 18.dp,
                    tint = if (state.canGoBack) c.textPrimary else c.textMuted.copy(alpha = 0.4f)
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = state.canGoForward) { controller.userGoForward() },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    R.drawable.ic_arrow_right,
                    "Forward",
                    size = 18.dp,
                    tint = if (state.canGoForward) c.textPrimary else c.textMuted.copy(alpha = 0.4f)
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { controller.userReload() },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(R.drawable.ic_refresh, "Reload", size = 18.dp, tint = c.textPrimary)
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canOpenExternal) {
                        ExternalUrlDispatcher.openManual(context, activeUrl)
                    },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    R.drawable.ic_external_link,
                    "Open in Chrome",
                    size = 18.dp,
                    tint = if (canOpenExternal) accentInk else c.textMuted.copy(alpha = 0.4f)
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { controller.setFullscreen(false) },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    R.drawable.ic_fullscreen_exit,
                    "Exit fullscreen",
                    size = 18.dp,
                    tint = c.textPrimary
                )
            }
        }
    }
}
