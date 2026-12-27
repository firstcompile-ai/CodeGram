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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.BrainCategory
import com.codegram.android.data.BrainMemory
import com.codegram.android.data.BrainScope
import com.codegram.android.data.BrainStats
import com.codegram.android.ui.components.AmbientGlowBackground
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens

enum class BrainFilterTab(val label: String) {
    PERSONAL("Personal"),
    PROJECTS("Projects"),
    RULES_FIXES("Rules & Fixes"),
    ARCHIVED("Archived")
}

@Composable
fun BrainMemoryScreen(
    brainEnabled: Boolean,
    memories: List<BrainMemory>,
    stats: BrainStats,
    searchQuery: String,
    activeRepoSlug: String,
    onToggleEnabled: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onAddMemory: (BrainScope, String?, BrainCategory, String, String, Boolean) -> Unit,
    onUpdateMemory: (BrainMemory) -> Unit,
    onTogglePin: (BrainMemory) -> Unit,
    onRestoreMemory: (BrainMemory) -> Unit,
    onDeleteMemory: (BrainMemory) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var selectedTab by remember { mutableStateOf(BrainFilterTab.PERSONAL) }
    var editingMemory by remember { mutableStateOf<BrainMemory?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<BrainMemory?>(null) }

    val filtered = remember(memories, selectedTab) {
        when (selectedTab) {
            BrainFilterTab.PERSONAL -> memories.filter { !it.isArchived && it.category == BrainCategory.PERSONAL }
            BrainFilterTab.PROJECTS -> memories.filter { !it.isArchived && it.category == BrainCategory.PROJECT }
            BrainFilterTab.RULES_FIXES -> memories.filter { !it.isArchived && it.category == BrainCategory.RULE_FIX }
            BrainFilterTab.ARCHIVED -> memories.filter { it.isArchived }
        }.sortedWith(compareByDescending<BrainMemory> { it.isPinned }.thenByDescending { it.updatedAt })
    }

    AmbientGlowBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI Brain & Memory",
                            color = c.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = if (brainEnabled) "On-device SQLite + FTS5" else "Paused",
                            color = c.textMuted,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = brainEnabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = c.accent
                        )
                    )
                }

                // Live Stats Header + Export / Import pills
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (c.isDark) Color(0xFF0E1422) else c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stats.formatCompact(),
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = c.accent.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onExportJson)
                            ) {
                                Text("Export", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = c.chip,
                                border = BorderStroke(1.dp, c.border),
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onImportJson)
                            ) {
                                Text("Import", color = c.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                            }
                        }
                    }
                }

                // FTS5 Live Search Bar
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (c.isDark) Color(0xFF101521) else c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.textMuted)
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text("Search memories...", color = c.textMuted, fontSize = 13.5.sp)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            CodeGramSvgIcon(
                                R.drawable.ic_close,
                                "Clear",
                                size = 16.dp,
                                tint = c.textMuted,
                                modifier = Modifier.clickable { onSearchChange("") }
                            )
                        }
                    }
                }

                // Category Filter Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BrainFilterTab.entries.forEach { tab ->
                        val selected = tab == selectedTab
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.chip,
                            border = BorderStroke(1.dp, if (selected) c.accent else c.border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { selectedTab = tab }
                        ) {
                            Text(
                                text = tab.label,
                                color = if (selected) c.accent else c.textMuted,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Memories List
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CodeGramSvgIcon(R.drawable.ic_sparkle, null, size = 28.dp, tint = c.textMuted.copy(alpha = 0.6f))
                            Text(
                                text = if (selectedTab == BrainFilterTab.ARCHIVED) "No archived memories" else "No memories in ${selectedTab.label} yet",
                                color = c.textMuted,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filtered, key = { it.id }) { mem ->
                            BrainMemoryCard(
                                memory = mem,
                                isArchivedTab = selectedTab == BrainFilterTab.ARCHIVED,
                                onTogglePin = { onTogglePin(mem) },
                                onEdit = { editingMemory = mem },
                                onRestore = { onRestoreMemory(mem) },
                                onDelete = { pendingDelete = mem }
                            )
                        }
                    }
                }
            }

            // Floating Add Memory Button
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = c.accent,
                contentColor = Color.White,
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 18.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_plus, "Add Memory", size = 22.dp, tint = Color.White)
            }
        }
    }

    if (showAddDialog) {
        BrainMemoryEditorDialog(
            initial = null,
            defaultRepo = activeRepoSlug,
            onDismiss = { showAddDialog = false },
            onSave = { scope, repo, cat, title, content, pinned ->
                onAddMemory(scope, repo, cat, title, content, pinned)
                showAddDialog = false
            }
        )
    }

    editingMemory?.let { mem ->
        BrainMemoryEditorDialog(
            initial = mem,
            defaultRepo = mem.repoKey ?: activeRepoSlug,
            onDismiss = { editingMemory = null },
            onSave = { scope, repo, cat, title, content, pinned ->
                onUpdateMemory(
                    mem.copy(
                        scope = scope,
                        repoKey = if (scope == BrainScope.REPO) repo else null,
                        category = cat,
                        title = title,
                        content = content,
                        isPinned = pinned,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                editingMemory = null
            }
        )
    }

    pendingDelete?.let { mem ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete memory?") },
            text = { Text("Remove \"${mem.title}\" permanently from the local AI Brain?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteMemory(mem)
                    pendingDelete = null
                }) {
                    Text("Delete", color = c.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BrainMemoryCard(
    memory: BrainMemory,
    isArchivedTab: Boolean,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF101521) else c.card,
        border = BorderStroke(1.dp, if (memory.isPinned) c.accent.copy(alpha = 0.55f) else c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = memory.title,
                    color = c.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.11f)
                ) {
                    Text(
                        text = memory.scopeBadge(),
                        color = c.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = memory.content,
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isArchivedTab) {
                    IconButton(onClick = onRestore, modifier = Modifier.size(32.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_undo, "Restore", size = 16.dp, tint = c.accent)
                    }
                } else {
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp)) {
                        CodeGramSvgIcon(
                            R.drawable.ic_pin,
                            if (memory.isPinned) "Unpin" else "Pin",
                            size = 16.dp,
                            tint = if (memory.isPinned) c.accent else c.textMuted
                        )
                    }
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_edit, "Edit", size = 16.dp, tint = c.textMuted)
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Delete", size = 16.dp, tint = c.danger)
                }
            }
        }
    }
}

@Composable
private fun BrainMemoryEditorDialog(
    initial: BrainMemory?,
    defaultRepo: String,
    onDismiss: () -> Unit,
    onSave: (BrainScope, String?, BrainCategory, String, String, Boolean) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var scope by remember { mutableStateOf(initial?.scope ?: BrainScope.GLOBAL) }
    var repoText by remember { mutableStateOf(initial?.repoKey ?: defaultRepo) }
    var category by remember { mutableStateOf(initial?.category ?: BrainCategory.PERSONAL) }
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var content by remember { mutableStateOf(initial?.content.orEmpty()) }
    var isPinned by remember { mutableStateOf(initial?.isPinned ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Memory" else "Edit Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BrainScope.entries.forEach { s ->
                        val sel = s == scope
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (sel) c.accent.copy(alpha = 0.2f) else c.chip,
                            border = BorderStroke(1.dp, if (sel) c.accent else c.border),
                            modifier = Modifier.clickable { scope = s }
                        ) {
                            Text(s.label, color = if (sel) c.accent else c.textMuted, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
                if (scope == BrainScope.REPO) {
                    OutlinedTextField(
                        value = repoText,
                        onValueChange = { repoText = it },
                        label = { Text("owner/repo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BrainCategory.entries.forEach { cat ->
                        val sel = cat == category
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (sel) c.accent.copy(alpha = 0.2f) else c.chip,
                            border = BorderStroke(1.dp, if (sel) c.accent else c.border),
                            modifier = Modifier.clickable { category = cat }
                        ) {
                            Text(cat.label, color = if (sel) c.accent else c.textMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Memory fact / rule") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = isPinned, onCheckedChange = { isPinned = it })
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pin (protected from archiving)", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && content.isNotBlank(),
                onClick = {
                    val repo = if (scope == BrainScope.REPO) repoText.trim().takeIf { it.isNotBlank() } else null
                    onSave(scope, repo, category, title.trim(), content.trim(), isPinned)
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
