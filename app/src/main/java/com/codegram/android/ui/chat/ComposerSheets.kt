package com.codegram.android.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codegram.android.R
import com.codegram.android.data.AgentModelDiscoveryParser
import com.codegram.android.data.ContextEstimator
import com.codegram.android.data.Conversation
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.ModelOption
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.SapphireSkeletonRow
import com.codegram.android.ui.theme.sapphireCardShimmer

/**
 * Full-width Material 3 OLED ModalBottomSheet opened by the composer "+" button.
 * Contains strictly 6 100% real working actions in a crisp 3x2 CardView grid.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerPlusPopup(
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onBrowser: () -> Unit,
    onMentions: () -> Unit,
    onActions: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetBg = if (c.isDark) Color(0xFF11131A) else c.card
    val sheetBorder = if (c.isDark) Color(0xFF1F2636) else c.border
    val tileBg = if (c.isDark) Color(0xFF161820) else c.chip
    val tileBorder = if (c.isDark) Color(0xFF232B3E) else c.border

    val items = listOf(
        Triple(R.drawable.ic_photo, "Photos", onPhotos),
        Triple(R.drawable.ic_camera, "Camera", onCamera),
        Triple(R.drawable.ic_file_code, "Files", onFiles),
        Triple(R.drawable.ic_globe, "Browser", onBrowser),
        Triple(R.drawable.ic_at_mention, "Mentions", onMentions),
        Triple(R.drawable.ic_terminal, "Actions", onActions)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(sheetBorder)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (c.isDark) Color(0xFF2E364A) else c.borderStrong)
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 18.dp)
                .padding(top = 4.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact header with circular X close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Attach & Actions",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .pressScaleAnimation(pressedScale = 0.9f)
                        .clip(CircleShape)
                        .background(c.chip)
                        .border(1.dp, tileBorder, CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 15.dp, tint = c.textPrimary)
                }
            }

            // Clean 3x2 uniform tactile OLED CardView grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { (iconRes, label, action) ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = tileBg,
                                border = BorderStroke(1.dp, tileBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .pressScaleAnimation(pressedScale = 0.95f)
                                    .clickable {
                                        onDismiss()
                                        action()
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 16.dp, horizontal = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CodeGramSvgIcon(iconRes, label, size = 20.dp, tint = c.accent)
                                    }
                                    Text(
                                        text = label,
                                        color = c.textPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BrowserUrlDialog(
    onAttachUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var urlInput by remember { mutableStateOf("https://") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Attach web page", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Fetches page text locally via OkHttp and attaches it to your message.",
                    color = c.textMuted,
                    fontSize = 12.5.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(c.diffBg, RoundedCornerShape(10.dp))
                        .border(1.dp, c.border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SapphirePillButton(
                    text = "Fetch & Attach",
                    enabled = urlInput.startsWith("http://") || urlInput.startsWith("https://"),
                    onClick = {
                        onAttachUrl(urlInput.trim())
                        onDismiss()
                    },
                    height = 46.dp
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionsPickerSheet(
    files: List<String>,
    onSelectMention: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp)
        ) {
            Text("Mention workspace file", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(10.dp))
            if (files.isEmpty()) {
                Text(
                    "No files found in active workspace yet.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    files.forEach { relPath ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScaleAnimation(pressedScale = 0.98f)
                                .clickable {
                                    onSelectMention("@$relPath ")
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_at_mention, null, size = 15.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = relPath,
                                    color = c.textPrimary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickActionsSheet(
    onOpenTerminal: () -> Unit,
    onRunGitStatus: () -> Unit,
    onCompactContext: () -> Unit,
    onOpenFiles: () -> Unit = {},
    onOpenGit: () -> Unit = {},
    onOpenPreview: () -> Unit = {},
    isGitRepo: Boolean = false,
    isPreviewReady: Boolean = false,
    runningTerminalJobs: Int = 0,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Quick actions", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            QuickActionRow(
                iconRes = R.drawable.ic_folder,
                title = "Files",
                subtitle = "Browse project files, edit code, and search with rg"
            ) {
                onDismiss(); onOpenFiles()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_terminal,
                title = if (runningTerminalJobs > 0) "Terminal ($runningTerminalJobs active)" else "Terminal",
                subtitle = "Launch interactive Linux PTY shell"
            ) {
                onDismiss(); onOpenTerminal()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_git_branch,
                title = if (isGitRepo) "Git (Repository detected)" else "Git",
                subtitle = "Inspect status, unified diff, stage, commit, push & pull"
            ) {
                onDismiss(); onOpenGit()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_globe,
                title = if (isPreviewReady) "Preview (Ready)" else "Preview",
                subtitle = "Open in-app live HTML/WebView preview"
            ) {
                onDismiss(); onOpenPreview()
            }
            QuickActionRow(R.drawable.ic_code, "Run git status", "Ask agent to summarize workspace git status") {
                onDismiss(); onRunGitStatus()
            }
            QuickActionRow(R.drawable.ic_clear_eraser, "Compact Context", "Start a fresh context keeping saved chats") {
                onDismiss(); onCompactContext()
            }
        }
    }
}

@Composable
private fun QuickActionRow(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.98f)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeGramSvgIcon(iconRes, null, size = 19.dp, tint = c.accent)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(title, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = c.textMuted, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Select model Bottom Sheet with real inline Effort selector.
 * Lists ONLY real CLI-supported models dynamically fetched from `agy models`.
 * ZERO fake/placeholder/CLI Default entries; shows clear Error + Retry when unavailable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectModelBottomSheet(
    agentDisplayName: String,
    models: List<ModelOption>,
    rawModels: List<ModelOption> = emptyList(),
    selectedModelId: String,
    selectedEffort: EffortLevel,
    isRefreshingModels: Boolean,
    modelDiscoveryError: String? = null,
    contextPercent: Int = 0,
    onCompactContext: () -> Unit = {},
    onSelectModel: (String) -> Unit,
    onSelectEffort: (EffortLevel) -> Unit,
    onRefreshModels: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var showingEffort by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Refresh real models from `agy models` automatically whenever sheet opens.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        onRefreshModels()
    }

    val supportedEfforts = remember(selectedModelId, rawModels) {
        val exact = AgentModelDiscoveryParser.supportedEffortsForModel(selectedModelId, rawModels)
        if (exact.isNotEmpty()) exact else EffortLevel.entries
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (showingEffort) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .pressScaleAnimation()
                            .clickable { showingEffort = false }
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 20.dp, tint = c.textPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Reasoning Effort", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Select model", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(agentDisplayName, color = c.textMuted, fontSize = 12.sp)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!showingEffort) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .pressScaleAnimation(enabled = !isRefreshingModels, pressedScale = 0.9f)
                                .clip(CircleShape)
                                .background(c.chip)
                                .border(1.dp, c.border, CircleShape)
                                .clickable(enabled = !isRefreshingModels, onClick = onRefreshModels),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isRefreshingModels) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = c.accent,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh models", size = 15.dp, tint = c.accent)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScaleAnimation(pressedScale = 0.9f)
                            .clip(CircleShape)
                            .background(c.chip)
                            .border(1.dp, c.border, CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 15.dp, tint = c.textPrimary)
                    }
                }
            }

            if (showingEffort) {
                supportedEfforts.forEach { level ->
                    val active = level == selectedEffort
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) c.ctaFill.copy(alpha = 0.25f) else c.card,
                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.98f)
                            .clickable {
                                onSelectEffort(level)
                                showingEffort = false
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(level.label, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(level.description, color = c.textMuted, fontSize = 12.5.sp)
                            }
                            if (active) {
                                CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                            }
                        }
                    }
                }
            } else {
                val selectedBaseKey = AgentModelDiscoveryParser.baseModelKey(selectedModelId)
                when {
                    isRefreshingModels && models.isEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(3) { SapphireSkeletonRow(showLeadingIcon = false) }
                        }
                    }
                    models.isEmpty() || (modelDiscoveryError != null && models.isEmpty()) -> {
                        // Clear error / empty state with Retry button (ZERO fake entries)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (c.isDark) Color(0xFF161A26) else c.cardAlt,
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_warning, "Error", size = 24.dp, tint = Color(0xFFF59E0B))
                                Text(
                                    text = modelDiscoveryError ?: "No models returned by Antigravity CLI.",
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = c.ctaFill,
                                    modifier = Modifier
                                        .pressScaleAnimation()
                                        .clickable(enabled = !isRefreshingModels, onClick = onRefreshModels)
                                ) {
                                    Text(
                                        text = if (isRefreshingModels) "Retrying…" else "Retry",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        if (!modelDiscoveryError.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_warning, "Refresh warning", size = 15.dp, tint = Color(0xFFF59E0B))
                                    Text(
                                        text = modelDiscoveryError,
                                        color = c.textPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Retry",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable(enabled = !isRefreshingModels, onClick = onRefreshModels)
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .sapphireCardShimmer(cornerRadius = 16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                models.forEachIndexed { idx, option ->
                                    val active = selectedModelId.isNotBlank() && (
                                        AgentModelDiscoveryParser.baseModelKey(option.id) == selectedBaseKey ||
                                            AgentModelDiscoveryParser.baseModelKey(option.label) == selectedBaseKey
                                        )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (active) c.ctaFill.copy(alpha = 0.22f) else Color.Transparent)
                                            .pressScaleAnimation(pressedScale = 0.985f)
                                            .clickable {
                                                onSelectModel(option.id)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = option.label,
                                                color = c.textPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                            Text(
                                                text = option.id,
                                                color = c.textMuted,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (option.description.isNotBlank()) {
                                                Text(
                                                    text = option.description,
                                                    color = c.accent.copy(alpha = 0.85f),
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                        if (active) {
                                            CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                                        }
                                    }
                                    if (idx < models.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp)
                                                .height(0.7.dp)
                                                .background(c.border.copy(alpha = 0.8f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Context >= 80% Compact warning
                if (ContextEstimator.shouldShowCompactWarning(contextPercent)) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Context at $contextPercent%", color = Color(0xFFF59E0B), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text("Compact to keep responses fast & accurate", color = c.textMuted, fontSize = 11.5.sp)
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF59E0B),
                                modifier = Modifier
                                    .pressScaleAnimation()
                                    .clickable {
                                        onCompactContext()
                                        onDismiss()
                                    }
                            ) {
                                Text(
                                    text = "Compact Context",
                                    color = Color.Black,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                // Working inline Effort selector (1-tap chips + full drill-down row)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showingEffort = true },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Effort", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(selectedEffort.label, color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(modifier = Modifier.width(4.dp))
                                CodeGramSvgIcon(R.drawable.ic_chevron_right, "Choose effort", size = 16.dp, tint = c.textMuted)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            supportedEfforts.forEach { level ->
                                val active = level == selectedEffort
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (active) c.ctaFill else c.chip,
                                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                    modifier = Modifier
                                        .weight(1f)
                                        .pressScaleAnimation(pressedScale = 0.95f)
                                        .clickable { onSelectEffort(level) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = level.label,
                                            color = if (active) Color.White else c.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationActionsSheet(
    conversation: Conversation,
    onRename: (String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var renaming by remember { mutableStateOf(false) }
    var titleInput by remember(conversation.id) { mutableStateOf(conversation.title) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (renaming) {
                Text("Rename conversation", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(c.diffBg, RoundedCornerShape(10.dp))
                        .border(1.dp, c.border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 14.5.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SapphirePillButton(
                    text = "Save Title",
                    enabled = titleInput.isNotBlank(),
                    onClick = {
                        onRename(titleInput.trim())
                        onDismiss()
                    },
                    height = 46.dp
                )
            } else {
                Text(
                    text = conversation.title,
                    color = c.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                QuickActionRow(R.drawable.ic_new_chat, "Rename", "Edit conversation title") { renaming = true }
                QuickActionRow(
                    R.drawable.ic_pin,
                    if (conversation.pinned) "Unpin" else "Pin",
                    "Keep important chats at the top"
                ) {
                    onTogglePin(); onDismiss()
                }
                QuickActionRow(
                    R.drawable.ic_archive,
                    if (conversation.archived) "Unarchive" else "Archive",
                    "Move out of active history"
                ) {
                    onToggleArchive(); onDismiss()
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.danger.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleAnimation(pressedScale = 0.98f)
                        .clickable {
                            onDelete()
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_trash, null, size = 18.dp, tint = c.danger)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Delete", color = c.danger, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
