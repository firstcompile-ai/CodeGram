package com.codegram.android.ui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.UnifiedDiffParser
import com.codegram.android.data.UnifiedLineKind
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.workspace.GitPorcelainEntry
import com.codegram.android.workspace.GitWorkspaceSnapshot

/**
 * Full real PRoot Git Control screen:
 * - `git status --porcelain` (Staged / Unstaged / Untracked)
 * - Colorized unified `git diff`
 * - Stage / Unstage / Stage All / Unstage All
 * - Commit, Push, Pull, Branch Switch / Create, Init Repo
 */
@Composable
fun GitControlScreen(
    workspacePath: String,
    snapshot: GitWorkspaceSnapshot,
    isBusy: Boolean,
    diffTitle: String,
    diffText: String,
    statusMessage: String,
    terminalTabCount: Int,
    showSectionTabs: Boolean = false,
    onSelectWorkspaceTab: (WorkspaceTab) -> Unit,
    onRefresh: () -> Unit,
    onInitRepo: () -> Unit,
    onStageFile: (String) -> Unit,
    onUnstageFile: (String) -> Unit,
    onStageAll: () -> Unit,
    onUnstageAll: () -> Unit,
    onInspectDiff: (path: String?, staged: Boolean) -> Unit,
    onCommit: (String) -> Unit,
    onPush: () -> Unit,
    onPull: () -> Unit,
    onCheckoutBranch: (String) -> Unit,
    onCreateBranch: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var commitMessage by remember { mutableStateOf("") }
    var showBranchMenu by remember { mutableStateOf(false) }
    var showNewBranchDialog by remember { mutableStateOf(false) }
    var newBranchName by remember { mutableStateOf("") }

    val stagedEntries = remember(snapshot.entries) { snapshot.entries.filter { it.isStaged } }
    val unstagedEntries = remember(snapshot.entries) { snapshot.entries.filter { it.isUnstaged } }
    val untrackedEntries = remember(snapshot.entries) { snapshot.entries.filter { it.isUntracked } }
    val diffLines = remember(diffText) { UnifiedDiffParser.parseHunkLines(diffText) }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
                }
                Text(
                    text = "Git",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (snapshot.isRepo) {
                    TextButton(onClick = onPull, enabled = !isBusy) {
                        Text("Pull", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onPush, enabled = !isBusy) {
                        Text("Push", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                IconButton(onClick = onRefresh, enabled = !isBusy, modifier = Modifier.size(36.dp)) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 18.dp, tint = c.textPrimary)
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showSectionTabs,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
            ) {
                WorkspaceTabBar(
                    activeTab = WorkspaceTab.GIT,
                    terminalTabCount = terminalTabCount,
                    onSelectTab = onSelectWorkspaceTab
                )
            }

            if (statusMessage.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = statusMessage,
                        color = c.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }

            if (!snapshot.isRepo) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 28.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_git_branch, null, size = 38.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Not a Git repository", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = workspacePath,
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.ctaFill,
                            modifier = Modifier
                                .pressScaleAnimation(pressedScale = 0.96f)
                                .clickable(enabled = !isBusy) { onInitRepo() }
                        ) {
                            Text(
                                text = "Initialize Git Repo",
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            } else {
                // Branch bar + ahead/behind + Stage All
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.userBubble,
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                            modifier = Modifier.clickable { showBranchMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_git_branch, null, size = 14.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = snapshot.branch.ifBlank { "HEAD" },
                                    color = c.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                CodeGramSvgIcon(R.drawable.ic_chevron_down, null, size = 12.dp, tint = c.textMuted)
                            }
                        }
                        DropdownMenu(
                            expanded = showBranchMenu,
                            onDismissRequest = { showBranchMenu = false },
                            containerColor = if (c.isDark) Color(0xFF161A24) else c.card
                        ) {
                            snapshot.branches.forEach { br ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = br,
                                            color = if (br == snapshot.branch) c.accent else c.textPrimary,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    },
                                    onClick = {
                                        showBranchMenu = false
                                        onCheckoutBranch(br)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("+ Create New Branch", color = c.accent, fontWeight = FontWeight.SemiBold) },
                                onClick = {
                                    showBranchMenu = false
                                    newBranchName = ""
                                    showNewBranchDialog = true
                                }
                            )
                        }
                    }
                    if (snapshot.ahead > 0 || snapshot.behind > 0) {
                        Text(
                            text = "+${snapshot.ahead} / -${snapshot.behind}",
                            color = c.textMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "Stage All",
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable(enabled = !isBusy) { onStageAll() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "Unstage",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(enabled = !isBusy) { onUnstageAll() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                // Commit composer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(c.card, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        if (commitMessage.isEmpty()) {
                            Text("Commit message...", color = c.textMuted, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = commitMessage,
                            onValueChange = { commitMessage = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (commitMessage.isNotBlank() && stagedEntries.isNotEmpty()) c.accent else c.chip,
                        modifier = Modifier.clickable(enabled = !isBusy && commitMessage.isNotBlank()) {
                            onCommit(commitMessage)
                            commitMessage = ""
                        }
                    ) {
                        Text(
                            text = "Commit",
                            color = if (commitMessage.isNotBlank() && stagedEntries.isNotEmpty()) Color.White else c.textMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (snapshot.entries.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = c.card,
                                border = BorderStroke(1.dp, c.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Working tree clean.",
                                    color = c.textMuted,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    if (stagedEntries.isNotEmpty()) {
                        item { GitSectionLabel("STAGED (${stagedEntries.size})", Color(0xFF4ADE80)) }
                        items(stagedEntries, key = { "st-${it.path}" }) { entry ->
                            GitEntryRow(
                                entry = entry,
                                actionLabel = "Unstage",
                                onAction = { onUnstageFile(entry.path) },
                                onClick = { onInspectDiff(entry.path, true) }
                            )
                        }
                    }

                    if (unstagedEntries.isNotEmpty()) {
                        item { GitSectionLabel("CHANGES (${unstagedEntries.size})", Color(0xFFF59E0B)) }
                        items(unstagedEntries, key = { "un-${it.path}" }) { entry ->
                            GitEntryRow(
                                entry = entry,
                                actionLabel = "Stage",
                                onAction = { onStageFile(entry.path) },
                                onClick = { onInspectDiff(entry.path, false) }
                            )
                        }
                    }

                    if (untrackedEntries.isNotEmpty()) {
                        item { GitSectionLabel("UNTRACKED (${untrackedEntries.size})", c.accent) }
                        items(untrackedEntries, key = { "ut-${it.path}" }) { entry ->
                            GitEntryRow(
                                entry = entry,
                                actionLabel = "Stage",
                                onAction = { onStageFile(entry.path) },
                                onClick = { onInspectDiff(entry.path, false) }
                            )
                        }
                    }

                    if (diffText.isNotBlank()) {
                        item {
                            Spacer(modifier = Modifier.height(6.dp))
                            GitSectionLabel("DIFF · $diffTitle", c.textMuted)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF070A10) else Color(0xFFF8FAFC),
                                border = BorderStroke(1.dp, c.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(8.dp)
                                ) {
                                    diffLines.forEach { dl ->
                                        val bg = when (dl.kind) {
                                            UnifiedLineKind.ADDED -> if (c.isDark) Color(0xFF0B2E22) else Color(0xFFDCFCE7)
                                            UnifiedLineKind.REMOVED -> if (c.isDark) Color(0xFF33141B) else Color(0xFFFEE2E2)
                                            UnifiedLineKind.HUNK -> if (c.isDark) Color(0xFF13203A) else Color(0xFFE0E7FF)
                                            UnifiedLineKind.CONTEXT -> Color.Transparent
                                        }
                                        val fg = when (dl.kind) {
                                            UnifiedLineKind.ADDED -> if (c.isDark) Color(0xFF6EE7B7) else Color(0xFF166534)
                                            UnifiedLineKind.REMOVED -> if (c.isDark) Color(0xFFFCA5A5) else Color(0xFF991B1B)
                                            UnifiedLineKind.HUNK -> c.accent
                                            UnifiedLineKind.CONTEXT -> c.textPrimary
                                        }
                                        Text(
                                            text = dl.text,
                                            color = fg,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(bg)
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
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

    if (showNewBranchDialog) {
        AlertDialog(
            onDismissRequest = { showNewBranchDialog = false },
            containerColor = c.card,
            title = { Text("Create Branch", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = newBranchName,
                    onValueChange = { newBranchName = it },
                    singleLine = true,
                    placeholder = { Text("feature/my-change") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val b = newBranchName.trim()
                    if (b.isNotEmpty()) onCreateBranch(b)
                    showNewBranchDialog = false
                }) { Text("Create", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showNewBranchDialog = false }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }
}

@Composable
private fun GitSectionLabel(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 2.dp)
    )
}

@Composable
private fun GitEntryRow(
    entry: GitPorcelainEntry,
    actionLabel: String,
    onAction: () -> Unit,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val badgeColor = when {
        entry.isUntracked -> c.accent
        entry.isStaged -> Color(0xFF4ADE80)
        else -> Color(0xFFF59E0B)
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (c.isDark) Color(0xFF0E1118) else c.card,
        border = BorderStroke(1.dp, c.border.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(5.dp),
                color = badgeColor.copy(alpha = 0.16f)
            ) {
                Text(
                    text = entry.badge,
                    color = badgeColor,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = entry.path,
                color = c.textPrimary,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = actionLabel,
                color = c.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
    }
}
