package com.codegram.android.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.BrainCategory
import com.codegram.android.data.BrainFtsMode
import com.codegram.android.data.BrainMaintenanceWorker
import com.codegram.android.data.BrainMemory
import com.codegram.android.data.BrainScope
import com.codegram.android.data.BrainSecretDetector
import com.codegram.android.data.BrainStats
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.delay

enum class BrainTab(val label: String) {
    PERSONAL("Personal"),
    PROJECTS("Projects"),
    RULES_FIXES("Rules & Fixes"),
    ARCHIVED("Archived");

    fun toCategoryOrNull(): BrainCategory? = when (this) {
        PERSONAL -> BrainCategory.PERSONAL
        PROJECTS -> BrainCategory.PROJECT
        RULES_FIXES -> BrainCategory.RULE_FIX
        ARCHIVED -> null
    }
}

data class MemoryBrainUiState(
    val smartAutoSaveEnabled: Boolean = false,
    val stats: BrainStats = BrainStats(),
    val ftsMode: BrainFtsMode = BrainFtsMode.LIKE,
    val activeTab: BrainTab = BrainTab.PERSONAL,
    val searchQuery: String = "",
    val memories: List<BrainMemory> = emptyList(),
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val statusMessage: String = "",
    val errorMessage: String = "",
    val activeRepoKey: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryBrainScreen(
    uiState: MemoryBrainUiState,
    onToggleSmartAutoSave: (Boolean) -> Unit,
    onSelectTab: (BrainTab) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onLoadMore: () -> Unit,
    onSaveMemory: (
        existing: BrainMemory?,
        scope: BrainScope,
        category: BrainCategory,
        content: String,
        keywords: String,
        importanceLevel: Int,
        isPinned: Boolean
    ) -> String?,
    onTogglePin: (BrainMemory) -> Unit,
    onToggleArchive: (BrainMemory) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var localSearch by remember(uiState.searchQuery) { mutableStateOf(uiState.searchQuery) }
    var showEditorSheet by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<BrainMemory?>(null) }
    var pendingDelete by remember { mutableStateOf<BrainMemory?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(localSearch) {
        if (localSearch == uiState.searchQuery) return@LaunchedEffect
        delay(250L)
        onSearchQueryChange(localSearch)
    }

    AmbientGlowBackground {
        Scaffold(
            containerColor = Color.Transparent,
            floatingActionButton = {
                FloatingActionButton(
                    onClick = {
                        editingMemory = null
                        showEditorSheet = true
                    },
                    containerColor = c.ctaFill,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_plus, null, size = 18.dp, tint = Color.White)
                        Text("Add Memory", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        ) { innerPad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPad)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.canvasTop.copy(alpha = 0.85f))
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Memory & Project Brain",
                            color = c.textPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = uiState.stats.formatCapSummary(BrainMaintenanceWorker.DEFAULT_SOFT_CAP),
                            color = c.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (c.isDark) Color(0xFF0A163D) else c.chip,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Text(
                            text = uiState.ftsMode.label,
                            color = c.accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(c.border.copy(alpha = 0.65f))
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "header_switch") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleSmartAutoSave(!uiState.smartAutoSaveEnabled) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Smart Auto-Save & Recall",
                                        color = c.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (uiState.smartAutoSaveEnabled) {
                                            "Active: recalls matching notes and saves evidence-backed facts on clean turns."
                                        } else {
                                            "Off by default: no hidden context is recalled and no memories are auto-saved."
                                        },
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Switch(
                                    checked = uiState.smartAutoSaveEnabled,
                                    onCheckedChange = onToggleSmartAutoSave
                                )
                            }
                        }
                    }

                    item(key = "backup_actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF0A163D) else c.chip,
                                border = BorderStroke(1.dp, c.borderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !uiState.isBusy) { showExportDialog = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_download, null, size = 16.dp, tint = c.accent)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Export JSON", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF0A163D) else c.chip,
                                border = BorderStroke(1.dp, c.borderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !uiState.isBusy) { onImportJson() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_upload, null, size = 16.dp, tint = c.accent)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Import JSON", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    if (uiState.errorMessage.isNotBlank()) {
                        item(key = "error_banner") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF2D1216) else Color(0xFFFEE2E2),
                                border = BorderStroke(1.dp, c.danger.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = uiState.errorMessage,
                                    color = if (c.isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C),
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    } else if (uiState.statusMessage.isNotBlank()) {
                        item(key = "status_banner") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF0A2E22) else Color(0xFFDCFCE7),
                                border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = uiState.statusMessage,
                                    color = if (c.isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    item(key = "search_bar") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_search, null, size = 18.dp, tint = c.textMuted)
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (localSearch.isEmpty()) {
                                        Text(
                                            text = "Search memories (English, Hindi, Hinglish)...",
                                            color = c.textMuted,
                                            fontSize = 13.5.sp
                                        )
                                    }
                                    BasicTextField(
                                        value = localSearch,
                                        onValueChange = { localSearch = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp),
                                        cursorBrush = SolidColor(c.accent),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (localSearch.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                localSearch = ""
                                                onSearchQueryChange("")
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CodeGramSvgIcon(R.drawable.ic_close, "Clear search", size = 15.dp, tint = c.textMuted)
                                    }
                                }
                            }
                        }
                    }

                    item(key = "tabs_row") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BrainTab.entries.forEach { tab ->
                                val selected = tab == uiState.activeTab
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) {
                                        if (c.isDark) Color(0xFF13255E) else Color(0xFFE7EEF8)
                                    } else {
                                        c.card
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) c.accent.copy(alpha = 0.65f) else c.border
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 38.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onSelectTab(tab) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = tab.label,
                                            color = if (selected) c.accent else c.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (uiState.isLoading && uiState.memories.isEmpty()) {
                        item(key = "loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                            }
                        }
                    } else if (uiState.memories.isEmpty()) {
                        item(key = "empty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = c.card,
                                border = BorderStroke(1.dp, c.border)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_brain, null, size = 28.dp, tint = c.textMuted)
                                    Text(
                                        text = if (uiState.searchQuery.isNotBlank()) {
                                            "No memories matched your search"
                                        } else {
                                            "No memories in ${uiState.activeTab.label}"
                                        },
                                        color = c.textPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (uiState.searchQuery.isNotBlank()) {
                                            "Try a different keyword in English, Hindi, or Hinglish."
                                        } else {
                                            "Tap + Add Memory to save a note manually, or turn on Smart Auto-Save & Recall."
                                        },
                                        color = c.textMuted,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                        }
                    } else {
                        items(uiState.memories, key = { it.id }) { mem ->
                            BrainMemoryCard(
                                memory = mem,
                                onTogglePin = { onTogglePin(mem) },
                                onEdit = {
                                    editingMemory = mem
                                    showEditorSheet = true
                                },
                                onToggleArchive = { onToggleArchive(mem) },
                                onDelete = { pendingDelete = mem }
                            )
                        }

                        if (uiState.hasMore) {
                            item(key = "load_more") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (c.isDark) Color(0xFF0A163D) else c.chip,
                                    border = BorderStroke(1.dp, c.borderStrong),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !uiState.isLoading) { onLoadMore() }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = if (uiState.isLoading) "Loading..." else "Load more",
                                            color = c.accent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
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

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = c.card,
            title = { Text("Export Unencrypted Backup?", color = c.textPrimary, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "CodeGram will save a plain JSON file to Download/CodeGram/brain/codegram-brain-<timestamp>.json. This file is unencrypted — keep it private and avoid storing secrets.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExportDialog = false
                        onExportJson()
                    }
                ) {
                    Text("Export", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    pendingDelete?.let { mem ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = c.card,
            title = { Text("Delete memory?", color = c.textPrimary, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "This permanently removes \"${mem.content.take(80)}\" from local storage.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = mem.id
                        pendingDelete = null
                        onDeleteMemory(id)
                    }
                ) {
                    Text("Delete", color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    if (showEditorSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showEditorSheet = false },
            sheetState = sheetState,
            containerColor = if (c.isDark) Color(0xFF0A1228) else Color.White
        ) {
            MemoryEditorSheetContent(
                existing = editingMemory,
                activeRepoKey = uiState.activeRepoKey,
                defaultCategory = uiState.activeTab.toCategoryOrNull() ?: BrainCategory.PERSONAL,
                onSave = { scope, cat, content, keywords, imp, pinned ->
                    val err = onSaveMemory(editingMemory, scope, cat, content, keywords, imp, pinned)
                    if (err == null) showEditorSheet = false
                    err
                },
                onCancel = { showEditorSheet = false }
            )
        }
    }
}

@Composable
private fun BrainMemoryCard(
    memory: BrainMemory,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(
            1.dp,
            if (memory.isPinned) c.accent.copy(alpha = 0.55f) else c.borderStrong.copy(alpha = 0.65f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallBadge(label = memory.scopeBadge(), accentTint = memory.scope == BrainScope.REPO)
                SmallBadge(label = "Imp ${memory.importanceLevel}/5", accentTint = false)
                if (memory.isPinned) SmallBadge(label = "Pinned", accentTint = true)
                if (memory.isManual) SmallBadge(label = "Manual", accentTint = false)
                if (!memory.supersedesId.isNullOrBlank()) SmallBadge(label = "Updated", accentTint = false)
            }
            Text(
                text = memory.content,
                color = c.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(end = 8.dp)
            )
            if (memory.keywords.isNotBlank()) {
                Text(
                    text = memory.keywords,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionIconButton(
                    iconRes = R.drawable.ic_pin,
                    desc = if (memory.isPinned) "Unpin memory" else "Pin memory",
                    tint = if (memory.isPinned) c.accent else c.textMuted,
                    onClick = onTogglePin
                )
                ActionIconButton(
                    iconRes = R.drawable.ic_edit,
                    desc = "Edit memory",
                    tint = c.textMuted,
                    onClick = onEdit
                )
                ActionIconButton(
                    iconRes = R.drawable.ic_archive,
                    desc = if (memory.isArchived) "Restore memory" else "Archive memory",
                    tint = if (memory.isArchived) c.accent else c.textMuted,
                    onClick = onToggleArchive
                )
                ActionIconButton(
                    iconRes = R.drawable.ic_trash,
                    desc = "Delete memory",
                    tint = c.danger,
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
private fun SmallBadge(label: String, accentTint: Boolean) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (accentTint) {
            if (c.isDark) Color(0xFF13255E) else Color(0xFFE7EEF8)
        } else {
            if (c.isDark) Color(0xFF0E162B) else c.chip
        },
        border = BorderStroke(1.dp, if (accentTint) c.accent.copy(alpha = 0.4f) else c.border)
    ) {
        Text(
            text = label,
            color = if (accentTint) c.accent else c.textMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ActionIconButton(
    iconRes: Int,
    desc: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center
    ) {
        CodeGramSvgIcon(resId = iconRes, contentDescription = desc, size = 18.dp, tint = tint)
    }
}

@Composable
private fun MemoryEditorSheetContent(
    existing: BrainMemory?,
    activeRepoKey: String?,
    defaultCategory: BrainCategory,
    onSave: (BrainScope, BrainCategory, String, String, Int, Boolean) -> String?,
    onCancel: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val canPickRepo = !activeRepoKey.isNullOrBlank() || !existing?.repoKey.isNullOrBlank()
    var scope by remember(existing?.id) {
        mutableStateOf(
            if (existing != null) existing.scope else BrainScope.GLOBAL
        )
    }
    var category by remember(existing?.id) {
        mutableStateOf(existing?.category ?: defaultCategory)
    }
    var content by remember(existing?.id) { mutableStateOf(existing?.content.orEmpty()) }
    var keywords by remember(existing?.id) { mutableStateOf(existing?.keywords.orEmpty()) }
    var importance by remember(existing?.id) { mutableIntStateOf(existing?.importanceLevel ?: 3) }
    var isPinned by remember(existing?.id) { mutableStateOf(existing?.isPinned ?: false) }
    var inlineError by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (existing == null) "Add Memory" else "Edit Memory",
            color = c.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Text("Scope", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterPill("Global", scope == BrainScope.GLOBAL) { scope = BrainScope.GLOBAL }
            if (canPickRepo) {
                val repoLabel = existing?.repoKey?.takeIf { it.isNotBlank() } ?: activeRepoKey.orEmpty()
                FilterPill("Repo ($repoLabel)", scope == BrainScope.REPO) { scope = BrainScope.REPO }
            }
        }
        if (!canPickRepo) {
            Text("No active git project — Global scope only.", color = c.textMuted, fontSize = 11.5.sp)
        }

        Text("Category", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BrainCategory.entries.forEach { cat ->
                FilterPill(cat.label, category == cat) { category = cat }
            }
        }

        Text("Content", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong)
        ) {
            Box(modifier = Modifier.padding(12.dp).heightIn(min = 84.dp)) {
                if (content.isEmpty()) {
                    Text(
                        text = "Write a concise preference, project fact, or rule...",
                        color = c.textMuted,
                        fontSize = 13.5.sp
                    )
                }
                BasicTextField(
                    value = content,
                    onValueChange = {
                        content = it
                        inlineError = ""
                    },
                    textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Text("Keywords (optional)", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong)
        ) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (keywords.isEmpty()) {
                    Text("Comma-separated search terms", color = c.textMuted, fontSize = 13.sp)
                }
                BasicTextField(
                    value = keywords,
                    onValueChange = {
                        keywords = it
                        inlineError = ""
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Text("Importance (1-5)", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..5).forEach { lvl ->
                FilterPill("$lvl", importance == lvl) { importance = lvl }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isPinned = !isPinned }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Pin memory", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("Pinned entries are never auto-archived or replaced.", color = c.textMuted, fontSize = 11.5.sp)
            }
            Switch(checked = isPinned, onCheckedChange = { isPinned = it })
        }

        if (inlineError.isNotBlank()) {
            Text(inlineError, color = c.danger, fontSize = 12.5.sp)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Cancel", color = c.textMuted)
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.ctaFill,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        val trimmed = content.trim()
                        if (trimmed.isEmpty()) {
                            inlineError = "Content cannot be empty."
                            return@clickable
                        }
                        if (BrainSecretDetector.containsSecret(trimmed) || BrainSecretDetector.containsSecret(keywords)) {
                            inlineError = BrainSecretDetector.REJECTED_MESSAGE
                            return@clickable
                        }
                        val err = onSave(scope, category, trimmed, keywords.trim(), importance, isPinned)
                        if (err != null) inlineError = err
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("Save", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) {
            if (c.isDark) Color(0xFF13255E) else Color(0xFFE7EEF8)
        } else {
            c.card
        },
        border = BorderStroke(1.dp, if (selected) c.accent.copy(alpha = 0.7f) else c.border),
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) c.accent else c.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
