package com.codegram.android.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisOrbStyle
import com.codegram.android.runtime.JarvisToolChipEvent
import com.codegram.android.runtime.JarvisToolChipStatus
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Polished futuristic **Jarvis Live Voice** stage with a 3D Glassmorphic Living Aurora Core,
 * real-time Tools Status micro-chips, active tool pulse banner, and elevated vector icon-only dock.
 * Master Prompt bottom popup sheet opens automatically on voice intent or tool call — zero manual paste button.
 * Zero Android `TextToSpeech` anywhere.
 */
@Composable
fun JarvisLiveScreen(
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleVision: () -> Unit = {},
    onInterrupt: () -> Unit,
    onApproveOnScreen: () -> Unit = {},
    onDenyPending: () -> Unit = {},
    onDismissDirectorPlan: () -> Unit = {},
    onDismissBuildRecap: () -> Unit = {},
    settingsActions: JarvisSettingsActions,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val cyan = if (c.isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val reduceMotion = LocalCodeGramReduceMotion.current

    var activeTab by remember { mutableStateOf(JarvisBottomTab.HOME) }
    var settingsEntrySection by remember { mutableStateOf(JarvisSettingsSection.HUB) }

    val isClayStage = activeTab == JarvisBottomTab.HOME &&
        (uiState.brainConfig.clayThemeEnabled || uiState.brainConfig.orbStyle == JarvisOrbStyle.CLAY_3D)
    val view = LocalView.current
    DisposableEffect(view, activeTab, isClayStage, c.isDark) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevLightStatus = controller?.isAppearanceLightStatusBars
        if (isClayStage && controller != null) {
            controller.isAppearanceLightStatusBars = true
        }
        onDispose {
            if (controller != null && prevLightStatus != null) {
                controller.isAppearanceLightStatusBars = prevLightStatus
            }
        }
    }

    val hasGeminiKey = geminiSavedKey.isNotBlank()
    val isSessionActive = uiState.connectionState in setOf(
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.LISTENING,
        JarvisConnectionState.SPEAKING,
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING,
        JarvisConnectionState.RESUMING
    )

    val statusColor = when (uiState.connectionState) {
        JarvisConnectionState.LISTENING -> emerald
        JarvisConnectionState.SPEAKING -> cyan
        JarvisConnectionState.TOOL_RUNNING, JarvisConnectionState.THINKING -> Color(0xFFA78BFA)
        JarvisConnectionState.CONNECTING, JarvisConnectionState.RESUMING, JarvisConnectionState.KEY_MISSING -> amber
        JarvisConnectionState.ERROR -> c.danger
        JarvisConnectionState.IDLE -> c.textMuted
    }

    val rootWrapper: @Composable (@Composable () -> Unit) -> Unit = { body ->
        if (isClayStage) {
            JarvisClayPastelBackground { body() }
        } else {
            AmbientGlowBackground { body() }
        }
    }

    rootWrapper {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "jarvisBottomTabs",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { tab ->
                when (tab) {
                    JarvisBottomTab.HOME -> JarvisCleanStage(
                        uiState = uiState,
                        hasGeminiKey = hasGeminiKey,
                        isSessionActive = isSessionActive,
                        isClayStage = isClayStage,
                        statusColor = statusColor,
                        emerald = emerald,
                        amber = amber,
                        cyan = cyan,
                        reduceMotion = reduceMotion,
                        onBack = onBack,
                        onOpenSettings = { section ->
                            settingsEntrySection = section
                            activeTab = JarvisBottomTab.MORE
                        },
                        onStartOrReconnect = onStartOrReconnect,
                        onStop = onStop,
                        onToggleMute = onToggleMute,
                        onToggleVision = onToggleVision,
                        onInterrupt = onInterrupt,
                        onApproveOnScreen = onApproveOnScreen,
                        onDenyPending = onDenyPending,
                        onDismissDirectorPlan = onDismissDirectorPlan,
                        onDismissBuildRecap = onDismissBuildRecap,
                        onSendTestHello = settingsActions.onSendTestHello
                    )

                    JarvisBottomTab.CHAT -> JarvisReadOnlyChatTab(
                        uiState = uiState,
                        isSessionActive = isSessionActive,
                        statusColor = statusColor,
                        onBack = onBack,
                        onCopyAll = {
                            val combined = uiState.transcripts.joinToString("\n") { entry ->
                                val speaker = if (entry.isUser) uiState.brainConfig.userName.ifBlank { "You" } else uiState.brainConfig.displayName.ifBlank { "Jarvis" }
                                "$speaker: ${entry.text}"
                            }
                            if (combined.isNotBlank()) settingsActions.onCopyText("Jarvis Transcript", combined)
                        },
                        onCopyOne = { label, text -> settingsActions.onCopyText(label, text) },
                        onClearAll = settingsActions.onClearTranscripts,
                        onCreateSession = settingsActions.onCreateVoiceSession,
                        onSwitchSession = settingsActions.onSwitchVoiceSession,
                        onRenameSession = settingsActions.onRenameVoiceSession,
                        onDeleteSession = settingsActions.onDeleteVoiceSession,
                        onOpenContextSettings = {
                            settingsEntrySection = JarvisSettingsSection.BRAIN
                            activeTab = JarvisBottomTab.MORE
                        }
                    )

                    JarvisBottomTab.MEMORY -> JarvisMemoryTab(
                        uiState = uiState,
                        emerald = emerald,
                        onBack = onBack,
                        actions = settingsActions
                    )

                    JarvisBottomTab.MORE -> JarvisSettingsRouter(
                        initialSection = settingsEntrySection,
                        uiState = uiState,
                        geminiSavedKey = geminiSavedKey,
                        isSessionActive = isSessionActive,
                        actions = settingsActions,
                        showHubBackButton = false,
                        onCloseHub = { activeTab = JarvisBottomTab.HOME }
                    )
                }
            }

            JarvisBottomNavBar(
                activeTab = activeTab,
                isClayStage = isClayStage,
                hasLiveActivity = uiState.connectionState == JarvisConnectionState.SPEAKING || uiState.transcripts.isNotEmpty(),
                memoryCount = uiState.memories.size,
                onSelectTab = { next ->
                    if (next == JarvisBottomTab.MORE && activeTab != JarvisBottomTab.MORE) {
                        settingsEntrySection = JarvisSettingsSection.HUB
                    }
                    activeTab = next
                }
            )
        }
    }
}

enum class JarvisBottomTab(val label: String, val iconRes: Int) {
    HOME("Home", R.drawable.ic_jarvis_wave),
    CHAT("Chat", R.drawable.ic_new_chat),
    MEMORY("Memory", R.drawable.ic_brain),
    MORE("More", R.drawable.ic_more_horiz)
}

@Composable
private fun JarvisBottomNavBar(
    activeTab: JarvisBottomTab,
    isClayStage: Boolean,
    hasLiveActivity: Boolean,
    memoryCount: Int,
    onSelectTab: (JarvisBottomTab) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val barBg = when {
        isClayStage -> Color(0xF0F4F7FE)
        c.isDark -> Color(0xF2060B18)
        else -> Color(0xFAFFFFFF)
    }
    val barBorder = when {
        isClayStage -> Color.White.copy(alpha = 0.92f)
        c.isDark -> Color(0xFF38BDF8).copy(alpha = 0.16f)
        else -> c.border
    }
    val activeAccent = if (isClayStage) Color(0xFF4F6DF5) else c.accent
    val inactiveTint = if (isClayStage) Color(0xFF6B7798) else c.textMuted

    Surface(
        color = barBg,
        border = BorderStroke(1.dp, barBorder),
        shadowElevation = if (isClayStage) 10.dp else 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            JarvisBottomTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val pillBg = if (selected) activeAccent.copy(alpha = if (isClayStage || !c.isDark) 0.13f else 0.20f) else Color.Transparent
                val tint = if (selected) activeAccent else inactiveTint
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(pillBg)
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box {
                        CodeGramSvgIcon(tab.iconRes, tab.label, size = 20.dp, tint = tint)
                        if (tab == JarvisBottomTab.CHAT && hasLiveActivity && !selected) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(Color(0xFF34D399))
                            )
                        } else if (tab == JarvisBottomTab.MEMORY && memoryCount > 0 && !selected) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(activeAccent)
                            )
                        }
                    }
                    Text(
                        text = tab.label,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun JarvisReadOnlyChatTab(
    uiState: JarvisLiveUiState,
    isSessionActive: Boolean,
    statusColor: Color,
    onBack: () -> Unit,
    onCopyAll: () -> Unit,
    onCopyOne: (String, String) -> Unit,
    onClearAll: () -> Unit,
    onCreateSession: () -> Unit,
    onSwitchSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onOpenContextSettings: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val listState = rememberLazyListState()
    var showSessionsDialog by remember { mutableStateOf(false) }
    var renamingSession by remember { mutableStateOf<com.codegram.android.runtime.JarvisVoiceSessionRecord?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    LaunchedEffect(uiState.transcripts.size, uiState.transcripts.lastOrNull()?.text, uiState.toolEvents.size) {
        val lastIdx = (uiState.transcripts.size + uiState.toolEvents.size) - 1
        if (lastIdx >= 0) listState.animateScrollToItem(lastIdx)
    }

    val userLabel = uiState.brainConfig.userName.trim().ifBlank { "You" }
    val botLabel = uiState.brainConfig.displayName.trim().ifBlank { "Jarvis" }

    Column(modifier = Modifier.fillMaxSize()) {
        // Multi-Session Read-Only Live Transcript Header (NO text composer / NO send button!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { showSessionsDialog = true }, modifier = Modifier.size(48.dp)) {
                CodeGramSvgIcon(R.drawable.ic_menu, "Open voice sessions", size = 21.dp, tint = c.textPrimary)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { showSessionsDialog = true }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = uiState.activeVoiceSessionTitle.ifBlank { "New Chat" },
                        color = c.textPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                        modifier = Modifier.clickable { onOpenContextSettings() }
                    ) {
                        Text(
                            text = if (isSessionActive) "LIVE · ${uiState.brainConfig.contextPreset.shortBadge}" else uiState.brainConfig.contextPreset.shortBadge,
                            color = statusColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "${uiState.voiceSessions.size.coerceAtLeast(1)} sessions · Read-only transcript",
                    color = c.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onCreateSession, modifier = Modifier.size(44.dp)) {
                CodeGramSvgIcon(R.drawable.ic_add_box, "New voice session", size = 20.dp, tint = c.accent)
            }
            if (uiState.transcripts.isNotEmpty()) {
                IconButton(onClick = onCopyAll, modifier = Modifier.size(42.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_copy, "Copy full transcript", size = 18.dp, tint = c.textPrimary)
                }
                IconButton(onClick = onClearAll, modifier = Modifier.size(42.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Clear transcript", size = 18.dp, tint = c.danger)
                }
            }
        }

        if (showSessionsDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showSessionsDialog = false },
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Voice Sessions (${uiState.voiceSessions.size})", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        androidx.compose.material3.TextButton(onClick = {
                            showSessionsDialog = false
                            onCreateSession()
                        }) { Text("+ New") }
                    }
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val sessions = uiState.voiceSessions
                        if (sessions.isEmpty()) {
                            Text("No saved sessions yet.", color = c.textMuted, fontSize = 13.sp)
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(280.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                items(sessions, key = { it.id }) { rec ->
                                    val active = rec.id == uiState.activeVoiceSessionId
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (active) c.accent.copy(alpha = 0.14f) else c.chip,
                                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showSessionsDialog = false
                                                onSwitchSession(rec.id)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = rec.title,
                                                    color = if (active) c.accent else c.textPrimary,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${rec.transcripts.size} msgs${if (rec.rollingSummary.isNotBlank()) " · recap saved" else ""}",
                                                    color = c.textMuted,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    renameDraft = rec.title
                                                    renamingSession = rec
                                                },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                CodeGramSvgIcon(R.drawable.ic_edit, "Rename session", size = 16.dp, tint = c.textMuted)
                                            }
                                            IconButton(
                                                onClick = { onDeleteSession(rec.id) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                CodeGramSvgIcon(R.drawable.ic_trash, "Delete session", size = 16.dp, tint = c.danger)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { showSessionsDialog = false }) {
                        Text("Close")
                    }
                }
            )
        }

        val pendingRename = renamingSession
        if (pendingRename != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { renamingSession = null },
                title = { Text("Rename Session") },
                text = {
                    JarvisTextInput(
                        value = renameDraft,
                        placeholder = "Session title...",
                        onValueChange = { renameDraft = it.take(48) }
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        onRenameSession(pendingRename.id, renameDraft)
                        renamingSession = null
                    }) { Text("Save") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { renamingSession = null }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (uiState.transcripts.isEmpty() && uiState.toolEvents.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CodeGramSvgIcon(R.drawable.ic_mic, null, size = 34.dp, tint = c.textMuted.copy(alpha = 0.55f))
                Spacer(modifier = Modifier.height(10.dp))
                Text("No voice transcript yet", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Start talking on the Home tab — every spoken line from you and $botLabel plus live tool chips appear here automatically.",
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(uiState.transcripts, key = { it.id }) { entry ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (entry.isUser) Alignment.End else Alignment.Start
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (entry.isUser) userLabel else botLabel,
                                color = if (entry.isUser) c.accent else c.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            CodeGramSvgIcon(
                                R.drawable.ic_copy,
                                "Copy message",
                                size = 12.dp,
                                tint = c.textMuted.copy(alpha = 0.65f),
                                modifier = Modifier.clickable { onCopyOne("Message", entry.text) }
                            )
                        }
                        JarvisCaptionBubble(entry, uiState.brainConfig.captionSize.spValue, isClayStage = false)
                    }
                }
                items(uiState.toolEvents, key = { it.id }) { ev ->
                    JarvisToolExecutionChip(ev, isClayStage = false)
                }
                item { Spacer(modifier = Modifier.height(10.dp)) }
            }
        }

        // Crisp Read-Only Footer Banner (zero composer / zero send!)
        Surface(
            color = c.chip.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, c.border),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text(
                text = "Read-only transcript · Speak on Home tab to talk",
                color = c.textMuted,
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun JarvisMemoryTab(
    uiState: JarvisLiveUiState,
    emerald: Color,
    onBack: () -> Unit,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Long-Term Memory", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${uiState.memories.size} saved · ${uiState.memories.count { it.pinned }} pinned · per-repo SQLite",
                    color = c.textMuted,
                    fontSize = 11.5.sp
                )
            }
        }
        JarvisMemorySection(
            memories = uiState.memories,
            emerald = emerald,
            onAdd = actions.onAddMemory,
            onUpdate = actions.onUpdateMemory,
            onTogglePin = actions.onToggleMemoryPin,
            onDelete = actions.onDeleteMemory,
            onClearAll = actions.onClearAllMemories,
            onExport = actions.onExportMemories
        )
    }
}

@Composable
private fun JarvisClayPastelBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFFEEF1FB), Color(0xFFDCE3F6))
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x66F7C9DD), Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.18f),
                    radius = w * 0.62f
                ),
                radius = w * 0.62f,
                center = Offset(w * 0.14f, h * 0.18f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x70BFE3FF), Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.34f),
                    radius = w * 0.64f
                ),
                radius = w * 0.64f,
                center = Offset(w * 0.88f, h * 0.34f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x66D3C8FF), Color.Transparent),
                    center = Offset(w * 0.48f, h * 0.86f),
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = Offset(w * 0.48f, h * 0.86f)
            )
        }
        content()
    }
}

@Composable
private fun JarvisCleanStage(
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    isSessionActive: Boolean,
    isClayStage: Boolean,
    statusColor: Color,
    emerald: Color,
    amber: Color,
    cyan: Color,
    reduceMotion: Boolean,
    onBack: () -> Unit,
    onOpenSettings: (JarvisSettingsSection) -> Unit,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleVision: () -> Unit = {},
    onInterrupt: () -> Unit,
    onApproveOnScreen: () -> Unit,
    onDenyPending: () -> Unit,
    onDismissDirectorPlan: () -> Unit,
    onDismissBuildRecap: () -> Unit,
    onSendTestHello: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val stagePrimaryText = if (isClayStage) Color(0xFF2B3350) else c.textPrimary
    val stageMutedText = if (isClayStage) Color(0xFF5F6B8C) else c.textMuted
    val headerName = uiState.brainConfig.displayName.trim().ifBlank { "Jarvis" }.uppercase(java.util.Locale.US)
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.transcripts.size, uiState.transcripts.lastOrNull()?.text, uiState.toolEvents.size) {
        val lastIdx = (uiState.transcripts.size + uiState.toolEvents.size) - 1
        if (lastIdx >= 0) {
            listState.animateScrollToItem(lastIdx)
        }
    }

    val liveToolCount = if (isSessionActive && uiState.diagnostics.setupCompleted) {
        uiState.diagnostics.enabledToolsCount
    } else {
        uiState.brainConfig.enabledTools.size
    }
    val toolChipColor = when {
        isSessionActive && uiState.diagnostics.setupCompleted && liveToolCount == 0 -> amber
        liveToolCount >= 20 -> emerald
        liveToolCount > 0 -> cyan
        else -> amber
    }
    val toolChipLabel = when {
        isSessionActive && uiState.diagnostics.setupCompleted && liveToolCount == 0 -> "Voice-only"
        isSessionActive && uiState.diagnostics.setupCompleted -> "$liveToolCount tools live"
        else -> "$liveToolCount tools ready"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Futuristic Glass Header: Back | Jarvis Wordmark | Settings Gear (zero manual paste button)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = stagePrimaryText)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenSettings(JarvisSettingsSection.MODELS) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = headerName,
                        color = stagePrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp
                    )
                    if (uiState.visionState.isEyesOpen) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFEF4444).copy(alpha = 0.16f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFEF4444))
                            )
                            Text(
                                text = "LIVE",
                                color = Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Text(
                    text = "${uiState.activeModel.displayName} · ${uiState.activeVoice.voiceName}",
                    color = stageMutedText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = { onOpenSettings(JarvisSettingsSection.HUB) },
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_settings, "Open Jarvis Settings", size = 22.dp, tint = stagePrimaryText)
            }
        }

        // Sleek Live Telemetry Micro-Chips Row (respects Customization toggle)
        if (uiState.brainConfig.showTelemetryChips) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassMicroChip(
                    text = toolChipLabel,
                    accent = toolChipColor,
                    onClick = { onOpenSettings(JarvisSettingsSection.DIAGNOSTICS) }
                )
                if (isSessionActive) {
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    GlassMicroChip(
                        text = "${formatJarvisTime(uiState.elapsedSeconds)} · ${uiState.diagnostics.audioRoute}",
                        accent = if (c.isDark) Color(0xFF93C5FD) else c.accent,
                        monospace = true,
                        onClick = { onOpenSettings(JarvisSettingsSection.VOICE) }
                    )
                } else if (uiState.memories.isNotEmpty() && uiState.brainConfig.injectMemories) {
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    GlassMicroChip(
                        text = "${uiState.memories.size} memories",
                        accent = if (c.isDark) Color(0xFFA78BFA) else c.accent,
                        onClick = { onOpenSettings(JarvisSettingsSection.MEMORY) }
                    )
                }
            }
        }

        val effectiveReduceMotion = reduceMotion || uiState.brainConfig.animIntensity == com.codegram.android.runtime.JarvisAnimIntensity.MINIMAL
        val stageOrbHeight = if (uiState.brainConfig.compactStageLayout) 196.dp else 258.dp
        // 3D Glassmorphic Living Aurora Core (honors Orb Style, Glow, Anim Intensity & Compact Layout)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stageOrbHeight),
            contentAlignment = Alignment.Center
        ) {
            if (isClayStage) {
                JarvisClay3DSphereOrb(
                    connectionState = uiState.connectionState,
                    micRms = uiState.micRms,
                    outputRms = uiState.outputRms,
                    reduceMotion = effectiveReduceMotion
                )
            } else {
                JarvisLivingAuroraOrb(
                    connectionState = uiState.connectionState,
                    micRms = uiState.micRms,
                    outputRms = uiState.outputRms,
                    isDark = c.isDark,
                    reduceMotion = effectiveReduceMotion,
                    orbStyle = uiState.brainConfig.orbStyle,
                    glowIntensity = uiState.brainConfig.glowIntensity
                )
            }
        }

        // Status Headline + Active Tool Pulse Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = uiState.connectionState.label,
                color = statusColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp
            )

            AnimatedVisibility(visible = uiState.activeToolLabel.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFFA78BFA).copy(alpha = if (c.isDark) 0.16f else 0.10f),
                    border = BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = Color(0xFFA78BFA),
                            strokeWidth = 1.8.dp
                        )
                        Text(
                            text = uiState.activeToolLabel.replaceFirstChar { it.uppercase() },
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (isSessionActive && uiState.idleSecondsRemaining != null && uiState.idleSecondsRemaining <= 60) {
                Text(
                    text = "Idle auto-pause in ${uiState.idleSecondsRemaining}s",
                    color = amber,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Quiet Inline Alert only when action is needed (zero confirmation popup card — voice-only confirm!)
        val directorPlan = uiState.directorPlan
        val finishedLedger = uiState.buildRunLedger?.takeIf { it.isFinished }
        if (finishedLedger != null) {
            JarvisRunRecapCard(
                ledger = finishedLedger,
                onDismiss = onDismissBuildRecap,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (directorPlan != null) {
            JarvisDirectorPlanCard(
                plan = directorPlan,
                onDismiss = onDismissDirectorPlan,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (!hasGeminiKey || uiState.connectionState == JarvisConnectionState.KEY_MISSING) {
            InlineNoticeCard(
                title = "Gemini API Key Needed",
                body = "Add your key inside Jarvis Settings to connect live 24 kHz voice (zero Android TTS).",
                actionLabel = "Open Models & Key",
                color = amber,
                onAction = { onOpenSettings(JarvisSettingsSection.MODELS) }
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (uiState.errorMessage.isNotBlank()) {
            InlineNoticeCard(
                title = "Connection Issue",
                body = uiState.errorMessage,
                actionLabel = "Retry",
                color = c.danger,
                secondaryLabel = "Diagnostics",
                onSecondary = { onOpenSettings(JarvisSettingsSection.DIAGNOSTICS) },
                onAction = onStartOrReconnect
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Clean Home Stage: center breathing space + live subtitle only (full transcript lives on Chat tab!)
        val liveSubtitle = com.codegram.android.runtime.JarvisLiquidSpherePhysics.resolveLiveSubtitle(
            state = uiState.connectionState,
            activeToolLabel = uiState.activeToolLabel,
            pendingTitle = uiState.pendingConfirmation?.title,
            isMuted = uiState.isMuted
        )
        val latestSnippet = uiState.transcripts.lastOrNull()?.text?.trim().orEmpty()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (latestSnippet.isNotEmpty() && uiState.activeToolLabel.isBlank()) latestSnippet else liveSubtitle,
                color = if (uiState.activeToolLabel.isNotBlank() || uiState.pendingConfirmation != null) {
                    statusColor
                } else {
                    stageMutedText
                },
                fontSize = 14.sp,
                fontWeight = if (uiState.activeToolLabel.isNotBlank()) FontWeight.Medium else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (uiState.toolEvents.isNotEmpty() && isSessionActive) {
                Spacer(modifier = Modifier.height(8.dp))
                JarvisToolExecutionChip(uiState.toolEvents.last(), isClayStage = isClayStage)
            }
        }

        // Elevated Glass Vector Icon-Only Control Dock
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isClayStage) Color(0xFFF3F6FD) else if (c.isDark) Color(0xCC09132E) else Color(0xF5FFFFFF),
                border = BorderStroke(
                    if (isClayStage) 1.5.dp else 1.dp,
                    if (isClayStage) Color.White.copy(alpha = 0.92f)
                    else if (c.isDark) Color(0xFF38BDF8).copy(alpha = 0.24f)
                    else c.borderStrong.copy(alpha = 0.7f)
                ),
                shadowElevation = if (isClayStage) 14.dp else 10.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbDockButton(
                        iconRes = if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                        contentDesc = if (uiState.isMuted) "Unmute mic" else "Mute mic",
                        bg = if (uiState.isMuted) amber.copy(alpha = 0.22f) else if (isClayStage) Color(0xFFE9EEF9) else c.chip,
                        border = if (uiState.isMuted) amber else if (isClayStage) Color.White.copy(alpha = 0.92f) else c.borderStrong,
                        tint = if (uiState.isMuted) amber else stagePrimaryText,
                        enabled = isSessionActive,
                        onClick = onToggleMute
                    )

                    OrbDockButton(
                        iconRes = if (uiState.visionState.isEyesOpen) R.drawable.ic_eye else R.drawable.ic_eye_off,
                        contentDesc = if (uiState.visionState.isEyesOpen) "Stop live screen vision" else "Start live screen vision",
                        bg = if (uiState.visionState.isEyesOpen) Color(0xFFEF4444).copy(alpha = 0.20f) else if (isClayStage) Color(0xFFE9EEF9) else c.chip,
                        border = if (uiState.visionState.isEyesOpen) Color(0xFFEF4444) else if (isClayStage) Color.White.copy(alpha = 0.92f) else c.borderStrong,
                        tint = if (uiState.visionState.isEyesOpen) Color(0xFFEF4444) else stagePrimaryText,
                        enabled = isSessionActive,
                        onClick = onToggleVision
                    )

                    Surface(
                        shape = CircleShape,
                        color = if (isSessionActive) c.danger else if (isClayStage) Color(0xFF5B7CFA) else Color(0xFF1D4ED8),
                        border = BorderStroke(
                            2.dp,
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.75f),
                                    if (isSessionActive) Color(0xFFFCA5A5) else if (isClayStage) Color(0xFF5AD7F5) else Color(0xFF38BDF8)
                                )
                            )
                        ),
                        shadowElevation = 12.dp,
                        modifier = Modifier
                            .size(66.dp)
                            .pressScaleAnimation(pressedScale = 0.92f)
                            .clip(CircleShape)
                            .clickable { if (isSessionActive) onStop() else onStartOrReconnect() }
                            .semantics {
                                contentDescription = if (isSessionActive) "End Jarvis session" else "Start Jarvis session"
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (uiState.connectionState == JarvisConnectionState.CONNECTING ||
                                uiState.connectionState == JarvisConnectionState.RESUMING
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
                            } else {
                                CodeGramSvgIcon(
                                    resId = if (isSessionActive) R.drawable.ic_close else R.drawable.ic_jarvis_wave,
                                    contentDescription = null,
                                    size = 27.dp,
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    OrbDockButton(
                        iconRes = R.drawable.ic_stop_square,
                        contentDesc = "Interrupt speaking",
                        bg = if (uiState.connectionState == JarvisConnectionState.SPEAKING) cyan.copy(alpha = 0.2f) else if (isClayStage) Color(0xFFE9EEF9) else c.chip,
                        border = if (uiState.connectionState == JarvisConnectionState.SPEAKING) cyan else if (isClayStage) Color.White.copy(alpha = 0.92f) else c.borderStrong,
                        tint = if (uiState.connectionState == JarvisConnectionState.SPEAKING) cyan else stageMutedText,
                        enabled = isSessionActive,
                        onClick = onInterrupt
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassMicroChip(
    text: String,
    accent: Color,
    monospace: Boolean = false,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = if (c.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.38f)),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = text,
                color = if (c.isDark) accent else c.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                maxLines = 1
            )
        }
    }
}

/**
 * Futuristic 3D Glassmorphic Living Aurora Core reacting smoothly to real-time mic & speaker PCM RMS.
 * Freezes gently when Android Reduce Motion (`ANIMATOR_DURATION_SCALE == 0f`) is enabled.
 */
@Composable
private fun JarvisLivingAuroraOrb(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    isDark: Boolean,
    reduceMotion: Boolean,
    orbStyle: com.codegram.android.runtime.JarvisOrbStyle = com.codegram.android.runtime.JarvisOrbStyle.AURORA_CORE,
    glowIntensity: Float = 0.85f
) {
    val energy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.24f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.08f, 1f)
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING,
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING -> 0.46f
        else -> 0.08f
    }

    val transition = rememberInfiniteTransition(label = "jarvisAurora")
    val animBreathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jarvisBreathe"
    )
    val animAngleDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "jarvisOrbit"
    )
    val breathe = if (reduceMotion) 0.5f else animBreathe
    val orbitDeg = if (reduceMotion) 0f else animAngleDeg
    val phaseRad = if (reduceMotion) 0f else (orbitDeg * PI / 180.0).toFloat()

    val palette = when (connectionState) {
        JarvisConnectionState.LISTENING -> Triple(Color(0xFF34D399), Color(0xFF06B6D4), Color(0xFF064E3B))
        JarvisConnectionState.SPEAKING -> Triple(Color(0xFF2DD4BF), Color(0xFF38BDF8), Color(0xFF0A1D4E))
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING -> Triple(Color(0xFFA78BFA), Color(0xFF38BDF8), Color(0xFF1E1B4B))
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING,
        JarvisConnectionState.KEY_MISSING -> Triple(Color(0xFFFBBF24), Color(0xFFF97316), Color(0xFF451A03))
        JarvisConnectionState.ERROR -> Triple(Color(0xFFF87171), Color(0xFFEF4444), Color(0xFF450A0A))
        JarvisConnectionState.IDLE -> if (isDark) {
            Triple(Color(0xFF38BDF8), Color(0xFF2563EB), Color(0xFF0A1638))
        } else {
            Triple(Color(0xFF2563EB), Color(0xFF0284C7), Color(0xFF1E3A8A))
        }
    }

    Canvas(modifier = Modifier.size(244.dp)) {
        val center = this.center
        val coreBase = size.minDimension * 0.24f
        val energyPx = energy * 20.dp.toPx()
        val breathePx = breathe * 6.dp.toPx()
        val coreRadius = coreBase + energyPx * 0.42f + breathePx * 0.4f

        // 1. Wide luminous aurora halo (scaled by glowIntensity preference)
        val glowAlpha = glowIntensity.coerceIn(0.3f, 1.3f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.first.copy(alpha = ((0.28f + energy * 0.20f) * glowAlpha).coerceIn(0.05f, 0.72f)),
                    palette.second.copy(alpha = ((0.12f + energy * 0.08f) * glowAlpha).coerceIn(0.02f, 0.40f)),
                    Color.Transparent
                ),
                center = center,
                radius = size.minDimension * 0.50f
            ),
            radius = size.minDimension * 0.50f,
            center = center
        )

        // 2. Dual rotating orbital glass arcs (or HUD segments / minimal ring by orbStyle)
        val arcR1 = coreRadius + 30.dp.toPx() + energyPx * 0.45f
        val arcR2 = coreRadius + 40.dp.toPx() + energyPx * 0.35f
        if (orbStyle == com.codegram.android.runtime.JarvisOrbStyle.HUD_PULSE) {
            for (seg in 0 until 6) {
                drawArc(
                    color = (if (seg % 2 == 0) palette.first else Color.White).copy(alpha = 0.72f),
                    startAngle = orbitDeg + seg * 60f,
                    sweepAngle = 34f,
                    useCenter = false,
                    topLeft = Offset(center.x - arcR1, center.y - arcR1),
                    size = Size(arcR1 * 2f, arcR1 * 2f),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        } else if (orbStyle != com.codegram.android.runtime.JarvisOrbStyle.MINIMAL_RING) {
            drawArc(
                color = palette.first.copy(alpha = 0.45f),
                startAngle = orbitDeg,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = Offset(center.x - arcR1, center.y - arcR1),
                size = Size(arcR1 * 2f, arcR1 * 2f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = palette.second.copy(alpha = 0.35f),
                startAngle = -orbitDeg * 0.7f + 160f,
                sweepAngle = 95f,
                useCenter = false,
                topLeft = Offset(center.x - arcR2, center.y - arcR2),
                size = Size(arcR2 * 2f, arcR2 * 2f),
                style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // 3. Soft harmonic inner rings
        for (ring in 0..1) {
            val offset = (ring + 1) * 14.dp.toPx()
            drawCircle(
                color = (if (ring == 0) palette.first else palette.second)
                    .copy(alpha = (0.34f - ring * 0.10f) + energy * 0.16f),
                radius = coreRadius + offset + energyPx * 0.45f + breathePx * 0.45f,
                center = center,
                style = Stroke(width = 1.3.dp.toPx())
            )
        }

        // 4. Twenty radial harmonic equalizer bars around orbit
        val tickCount = 20
        val innerOrbit = coreRadius + 15.dp.toPx() + energyPx * 0.42f
        for (i in 0 until tickCount) {
            val theta = phaseRad + (i * (2.0 * PI / tickCount)).toFloat()
            val wave = ((sin(theta * 4f + phaseRad * 2f) + 1f) * 0.5f)
            val tickLen = 2.5.dp.toPx() + wave * energy * 15.dp.toPx()
            drawLine(
                color = (if (i % 2 == 0) palette.first else palette.second)
                    .copy(alpha = 0.32f + wave * 0.50f * energy.coerceAtLeast(0.35f)),
                start = Offset(center.x + cos(theta) * innerOrbit, center.y + sin(theta) * innerOrbit),
                end = Offset(center.x + cos(theta) * (innerOrbit + tickLen), center.y + sin(theta) * (innerOrbit + tickLen)),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // 5. Twin orbiting photon nodes
        val dotR = coreRadius + 30.dp.toPx() + energyPx * 0.45f
        drawCircle(
            color = palette.first.copy(alpha = 0.92f),
            radius = 3.4.dp.toPx(),
            center = Offset(center.x + cos(phaseRad) * dotR, center.y + sin(phaseRad) * dotR)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.75f),
            radius = 2.2.dp.toPx(),
            center = Offset(center.x + cos(phaseRad + PI.toFloat()) * dotR, center.y + sin(phaseRad + PI.toFloat()) * dotR)
        )

        // 6. 3D Glassmorphic liquid inner sphere
        val shimmerOffset = Offset(
            center.x + cos(phaseRad) * coreRadius * 0.36f,
            center.y - coreRadius * 0.30f
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (isDark) 0.70f else 0.85f),
                    palette.first,
                    palette.second.copy(alpha = 0.90f),
                    palette.third
                ),
                center = shimmerOffset,
                radius = coreRadius * 1.48f
            ),
            radius = coreRadius,
            center = center
        )

        // 7. Curved top-left glass gloss reflection
        drawArc(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.80f),
                    Color.White.copy(alpha = 0f)
                )
            ),
            startAngle = 200f,
            sweepAngle = 72f,
            useCenter = false,
            topLeft = Offset(center.x - coreRadius * 0.74f, center.y - coreRadius * 0.76f),
            size = Size(coreRadius * 1.48f, coreRadius * 1.48f),
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
        )

        // 8. Crisp specular outer glass rim
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.68f),
                    palette.first.copy(alpha = 0.22f),
                    palette.second.copy(alpha = 0.45f)
                )
            ),
            radius = coreRadius,
            center = center,
            style = Stroke(width = 1.4.dp.toPx())
        )
    }
}

@Composable
private fun InlineNoticeCard(
    title: String,
    body: String,
    actionLabel: String,
    color: Color,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    onAction: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = if (c.isDark) 0.12f else 0.08f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(body, color = c.textPrimary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = color,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onAction)
                ) {
                    Text(
                        text = actionLabel,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.chip,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSecondary)
                    ) {
                        Text(
                            text = secondaryLabel,
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JarvisClay3DSphereOrb(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    reduceMotion: Boolean
) {
    val energy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.18f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.06f, 1f)
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING,
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING -> 0.36f
        else -> 0.04f
    }
    val transition = rememberInfiniteTransition(label = "jarvisClayOrb")
    val animBreathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "clayBreathe"
    )
    val breathe = if (reduceMotion) 0.5f else animBreathe
    val (lightTint, deepTint) = when (connectionState) {
        JarvisConnectionState.LISTENING -> Color(0xFF7BE8D2) to Color(0xFF42A5E6)
        JarvisConnectionState.THINKING, JarvisConnectionState.TOOL_RUNNING -> Color(0xFFCBB6FF) to Color(0xFF6B84F8)
        JarvisConnectionState.ERROR -> Color(0xFFFFB2B8) to Color(0xFFDF5C6A)
        else -> Color(0xFF5AD7F5) to Color(0xFF5B7CFA)
    }

    Canvas(modifier = Modifier.size(238.dp)) {
        val center = Offset(size.width / 2f, size.height * 0.45f)
        val baseR = size.minDimension * 0.30f
        val squash = energy * 0.08f
        val rx = baseR * (1f + breathe * 0.03f + squash)
        val ry = baseR * (1f + breathe * 0.03f - squash * 0.65f)

        // Soft ground shadow scaling with orb pulse
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x36475882), Color.Transparent),
                center = Offset(center.x, center.y + ry + 34.dp.toPx()),
                radius = rx * 0.88f
            ),
            topLeft = Offset(center.x - rx * 0.78f, center.y + ry + 18.dp.toPx()),
            size = Size(rx * 1.56f, 24.dp.toPx())
        )

        // Puffy 3D clay sphere (no spinning rings)
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFF6FDFF),
                    lightTint,
                    deepTint
                ),
                center = Offset(center.x - rx * 0.28f, center.y - ry * 0.30f),
                radius = maxOf(rx, ry) * 1.65f
            ),
            topLeft = Offset(center.x - rx, center.y - ry),
            size = Size(rx * 2f, ry * 2f)
        )

        // Soft top-left matte clay highlight spot
        drawOval(
            color = Color.White.copy(alpha = 0.56f),
            topLeft = Offset(center.x - rx * 0.54f, center.y - ry * 0.58f),
            size = Size(rx * 0.56f, ry * 0.36f)
        )
    }
}

@Composable
private fun JarvisToolExecutionChip(event: JarvisToolChipEvent, isClayStage: Boolean) {
    val c = CodeGramThemeTokens.colors
    val fg = when (event.status) {
        JarvisToolChipStatus.RUNNING -> if (isClayStage) Color(0xFF9A6700) else Color(0xFFFBBF24)
        JarvisToolChipStatus.SUCCESS -> if (isClayStage) Color(0xFF0B6B4D) else Color(0xFF34D399)
        JarvisToolChipStatus.FAILED -> if (isClayStage) Color(0xFF9F1239) else Color(0xFFF87171)
    }
    val bg = when (event.status) {
        JarvisToolChipStatus.RUNNING -> if (isClayStage) Color(0xFFFEF3C7) else Color(0xFFFBBF24).copy(alpha = 0.14f)
        JarvisToolChipStatus.SUCCESS -> if (isClayStage) Color(0xFFD1FAE5) else Color(0xFF34D399).copy(alpha = 0.14f)
        JarvisToolChipStatus.FAILED -> if (isClayStage) Color(0xFFFFE4E6) else Color(0xFFF87171).copy(alpha = 0.14f)
    }
    val shape = RoundedCornerShape(if (isClayStage) 28.dp else 999.dp)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(
            shape = shape,
            color = bg,
            border = BorderStroke(
                1.dp,
                if (isClayStage) Color.White.copy(alpha = 0.85f) else fg.copy(alpha = 0.38f)
            ),
            shadowElevation = if (isClayStage) 4.dp else 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                when (event.status) {
                    JarvisToolChipStatus.RUNNING -> CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        color = fg,
                        strokeWidth = 1.8.dp
                    )
                    JarvisToolChipStatus.SUCCESS -> CodeGramSvgIcon(
                        R.drawable.ic_check_circle,
                        "Tool succeeded",
                        size = 14.dp,
                        tint = fg
                    )
                    JarvisToolChipStatus.FAILED -> CodeGramSvgIcon(
                        R.drawable.ic_error_circle,
                        "Tool failed",
                        size = 14.dp,
                        tint = fg
                    )
                }
                Text(
                    text = "${event.toolName}: ${event.resultText}",
                    color = if (isClayStage) Color(0xFF2B3350) else c.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 260.dp)
                )
            }
        }
    }
}

@Composable
private fun JarvisCaptionBubble(entry: JarvisTranscriptEntry, fontSizeSp: Float = 13.5f, isClayStage: Boolean = false) {
    val c = CodeGramThemeTokens.colors
    val shape = RoundedCornerShape(if (isClayStage) 28.dp else 16.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (entry.isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = shape,
            color = if (isClayStage) {
                if (entry.isUser) Color(0xFFD9EEFF) else Color(0xFFF6F8FE)
            } else if (entry.isUser) {
                if (c.isDark) Color(0xFF10214A) else Color(0xFFEFF5FF)
            } else {
                if (c.isDark) Color(0xFF0A142D) else c.card
            },
            border = BorderStroke(
                if (isClayStage) 1.5.dp else 1.dp,
                if (isClayStage) Color.White.copy(alpha = 0.90f)
                else if (entry.isUser) Color(0xFF38BDF8).copy(alpha = 0.40f)
                else c.borderStrong.copy(alpha = 0.55f)
            ),
            shadowElevation = if (isClayStage) 7.dp else 0.dp,
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Text(
                text = entry.text,
                color = if (isClayStage) Color(0xFF2B3350) else c.textPrimary,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp + 5.5f).sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun OrbDockButton(
    iconRes: Int,
    contentDesc: String,
    bg: Color,
    border: Color,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (enabled) bg else bg.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (enabled) border else border.copy(alpha = 0.4f)),
        modifier = Modifier
            .size(50.dp)
            .pressScaleAnimation(enabled = enabled, pressedScale = 0.92f)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = contentDesc }
    ) {
        Box(contentAlignment = Alignment.Center) {
            CodeGramSvgIcon(
                resId = iconRes,
                contentDescription = null,
                size = 21.dp,
                tint = if (enabled) tint else tint.copy(alpha = 0.42f)
            )
        }
    }
}

private fun formatJarvisTime(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
private fun JarvisDirectorPlanCard(
    plan: com.codegram.android.runtime.JarvisProjectPlan,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0B142C) else Color(0xFFF4F7FF),
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.38f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${plan.brief.projectName.ifBlank { "New Project" }} · ${plan.pipeline.label}",
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Dismiss plan card", size = 15.dp, tint = c.textMuted)
                }
            }
            Text(
                text = "${plan.phase.label} · ${plan.steps.size} steps" +
                    if (plan.assignedWorkers > 0) " · ${plan.assignedWorkers} workers" else "",
                color = if (plan.isApproved) emerald else c.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (plan.statusMessage.isNotBlank()) {
                Text(
                    text = plan.statusMessage,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
