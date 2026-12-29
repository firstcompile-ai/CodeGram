package com.codegram.android.ui.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.CuratedOfficialSkills
import com.codegram.android.data.DiscoveredSkillEntry
import com.codegram.android.data.MultiSkillRepoScanner
import com.codegram.android.data.SkillBundleFileEntry
import com.codegram.android.data.SkillConflictAction
import com.codegram.android.data.SkillConflictCandidate
import com.codegram.android.data.SkillItem
import com.codegram.android.data.SkillUpdateStatus
import com.codegram.android.data.SkillYamlValidator
import com.codegram.android.data.SkillsLogic
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun SkillsManagerScreen(
    skills: List<SkillItem>,
    isBusy: Boolean,
    progressText: String,
    errorMessage: String,
    detailSkill: SkillItem?,
    detailMarkdown: String,
    detailBundleFiles: List<SkillBundleFileEntry>,
    detailBundleContent: Pair<String, String>?,
    updateStatus: SkillUpdateStatus?,
    updateMessage: String,
    canApplyRemoteUpdate: Boolean,
    pendingRepoPicker: Pair<String, List<DiscoveredSkillEntry>>?,
    pendingConflict: SkillConflictCandidate?,
    onImportZip: () -> Unit,
    onExportAllZip: () -> Unit,
    onExportSingleSkill: (String) -> Unit,
    onImportGitHub: (String) -> Unit,
    onConfirmRepoSelection: (Set<String>) -> Unit,
    onCancelRepoPicker: () -> Unit,
    onResolveConflict: (SkillConflictAction, String) -> Unit,
    onCreateCustomSkill: (slug: String, description: String, body: String) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onTogglePinned: (String, Boolean) -> Unit,
    onOpenDetail: (SkillItem) -> Unit,
    onCloseDetail: () -> Unit,
    onSaveDetailMarkdown: (String, String) -> Unit,
    onOpenBundleFile: (String, String) -> Unit,
    onCloseBundleFile: () -> Unit,
    onCheckUpdate: (SkillItem) -> Unit,
    onApplyUpdate: (SkillItem) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    if (detailSkill != null) {
        BackHandler(enabled = true) { onCloseDetail() }
        SkillDetailSubScreen(
            skill = detailSkill,
            markdown = detailMarkdown,
            bundleFiles = detailBundleFiles,
            bundleContent = detailBundleContent,
            isBusy = isBusy,
            updateStatus = updateStatus,
            updateMessage = updateMessage,
            canApplyRemoteUpdate = canApplyRemoteUpdate,
            onToggleEnabled = { onToggleEnabled(detailSkill.id, it) },
            onTogglePinned = { onTogglePinned(detailSkill.id, it) },
            onSaveMarkdown = { onSaveDetailMarkdown(detailSkill.id, it) },
            onOpenBundleFile = { onOpenBundleFile(detailSkill.id, it) },
            onCloseBundleFile = onCloseBundleFile,
            onCheckUpdate = { onCheckUpdate(detailSkill) },
            onApplyUpdate = { onApplyUpdate(detailSkill) },
            onExport = { onExportSingleSkill(detailSkill.id) },
            onDelete = { onDeleteSkill(detailSkill.id) },
            onBack = onCloseDetail
        )
        return
    }

    val c = CodeGramThemeTokens.colors
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }
    var showGitHubDialog by remember { mutableStateOf(false) }
    var githubUrl by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showCurated by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SkillItem?>(null) }

    val filteredSkills = remember(skills, searchQuery, selectedFilter) {
        SkillsLogic.filterSkills(skills, searchQuery, selectedFilter)
    }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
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
                Text(
                    text = "Skills (${skills.size})",
                    color = c.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onExportAllZip, enabled = !isBusy && skills.isNotEmpty()) {
                    CodeGramSvgIcon(R.drawable.ic_share, "Export backup ZIP", size = 19.dp, tint = if (skills.isNotEmpty()) c.textPrimary else c.textMuted)
                }
                IconButton(onClick = onRefresh, enabled = !isBusy) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 20.dp, tint = c.accent)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    // Compact action grid: Import ZIP | GitHub / URL | Create
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SkillActionPill(
                            iconRes = R.drawable.ic_download,
                            label = "ZIP",
                            accent = true,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            onClick = onImportZip
                        )
                        SkillActionPill(
                            iconRes = R.drawable.ic_github,
                            label = "GitHub",
                            accent = false,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                githubUrl = ""
                                showGitHubDialog = true
                            }
                        )
                        SkillActionPill(
                            iconRes = R.drawable.ic_plus,
                            label = "Create",
                            accent = false,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            onClick = { showCreateDialog = true }
                        )
                    }
                }

                if (progressText.isNotBlank()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                            Text(progressText, color = c.accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }

                if (errorMessage.isNotBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFEF4444).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorMessage,
                                color = Color(0xFFEF4444),
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }

                // Curated Official Skills expandable section
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showCurated = !showCurated },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_sparkle, null, size = 16.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Curated Official Skills (${CuratedOfficialSkills.ALL.size})",
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                CodeGramSvgIcon(
                                    resId = if (showCurated) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                                    contentDescription = "Toggle curated skills",
                                    size = 16.dp,
                                    tint = c.textMuted
                                )
                            }
                            if (showCurated) {
                                Text(
                                    text = "Live external open-source SKILL.md files fetched directly from GitHub on tap.",
                                    color = c.textMuted,
                                    fontSize = 11.sp
                                )
                                CuratedOfficialSkills.ALL.forEach { entry ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(c.chip.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(entry.name, color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${entry.repoSlug} · ${entry.license}",
                                                color = c.textMuted,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        TextButton(onClick = { onImportGitHub(entry.url) }, enabled = !isBusy) {
                                            Text("Install", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Real-time search bar + filter chips
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        leadingIcon = { CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.textMuted) },
                        label = { Text("Search skills...") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("All", "Enabled", "Pinned", "GitHub", "Custom").forEach { chip ->
                            val active = selectedFilter == chip
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.chip,
                                border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                modifier = Modifier.clickable { selectedFilter = chip }
                            ) {
                                Text(
                                    text = chip,
                                    color = if (active) c.accent else c.textMuted,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (filteredSkills.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    if (skills.isEmpty()) "No skills installed" else "No matching skills",
                                    color = c.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Import a ZIP, multi-skill GitHub repo, single SKILL.md URL, curated skill, or create your own. Type / in Chat or Task to attach.",
                                    color = c.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                } else {
                    items(filteredSkills, key = { it.id }) { skill ->
                        CleanSkillCard(
                            skill = skill,
                            onOpen = { onOpenDetail(skill) },
                            onToggleEnabled = { onToggleEnabled(skill.id, it) },
                            onTogglePinned = { onTogglePinned(skill.id, !skill.pinned) },
                            onRequestDelete = { pendingDelete = skill }
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showGitHubDialog) {
        AlertDialog(
            onDismissRequest = { showGitHubDialog = false },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Import from GitHub / URL", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Supports multi-skill repos, /blob/.../SKILL.md, and raw.githubusercontent.com URLs.",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    OutlinedTextField(
                        value = githubUrl,
                        onValueChange = { githubUrl = it },
                        singleLine = true,
                        label = { Text("https://github.com/owner/repo") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = githubUrl.isNotBlank(),
                    onClick = {
                        val url = githubUrl.trim()
                        showGitHubDialog = false
                        onImportGitHub(url)
                    }
                ) {
                    Text("Import", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showGitHubDialog = false }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    if (showCreateDialog) {
        CreateCustomSkillDialog(
            onCreate = { slug, desc, body ->
                showCreateDialog = false
                onCreateCustomSkill(slug, desc, body)
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    pendingRepoPicker?.let { (repoUrl, entries) ->
        MultiSkillChecklistDialog(
            repoUrl = repoUrl,
            entries = entries,
            onInstall = onConfirmRepoSelection,
            onDismiss = onCancelRepoPicker
        )
    }

    pendingConflict?.let { conflict ->
        SkillConflictDialog(
            conflict = conflict,
            onResolve = onResolveConflict
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Delete skill?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Remove \"${target.name}\" (/${target.id}) from ~/.codegram/skills/?", color = c.textMuted, fontSize = 13.sp)
                    if (target.pluginOwnerId.isNotBlank()) {
                        Text(
                            "Warning: This skill was installed by plugin '${target.pluginOwnerId}'. Uninstalling the plugin also manages it.",
                            color = Color(0xFFF59E0B),
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; onDeleteSkill(target.id) }) {
                    Text("Delete", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }
}

@Composable
private fun CleanSkillCard(
    skill: SkillItem,
    onOpen: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePinned: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sourceChipLabel = if (skill.pluginOwnerId.isNotBlank()) "plugin:${skill.pluginOwnerId}" else skill.sourceType.ifBlank { skill.source }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, if (skill.enabled) c.accent.copy(alpha = 0.45f) else c.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = skill.name,
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Single-line clean subtitle row (fixes multi-line wrapping glitch!)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "/${skill.id}",
                            color = c.accent,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = c.chip,
                            border = BorderStroke(0.5.dp, c.border)
                        ) {
                            Text(
                                text = sourceChipLabel,
                                color = c.textMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        if (skill.pinned) {
                            CodeGramSvgIcon(R.drawable.ic_pin, "Pinned", size = 12.dp, tint = c.accent)
                        }
                        if (skill.hasScripts) {
                            CodeGramSvgIcon(R.drawable.ic_code, "Contains untrusted scripts/", size = 12.dp, tint = Color(0xFFF59E0B))
                        }
                        if (skill.validationWarnings.isNotEmpty()) {
                            CodeGramSvgIcon(R.drawable.ic_warning, "Validation warnings", size = 12.dp, tint = Color(0xFFF59E0B))
                        }
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Switch(
                    checked = skill.enabled,
                    onCheckedChange = onToggleEnabled
                )
            }
            Text(
                text = skill.description,
                color = c.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "~${skill.approxTokens} tokens" + if (skill.isLocallyEdited) " · edited" else "",
                    color = c.textMuted.copy(alpha = 0.8f),
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onTogglePinned) {
                    Text(if (skill.pinned) "Unpin" else "Pin", color = if (skill.pinned) c.accent else c.textMuted, fontSize = 11.5.sp)
                }
                TextButton(onClick = onOpen) {
                    Text("Open", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onRequestDelete, modifier = Modifier.size(32.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Delete skill", size = 15.dp, tint = Color(0xFFEF4444))
                }
            }
        }
    }
}

@Composable
private fun SkillDetailSubScreen(
    skill: SkillItem,
    markdown: String,
    bundleFiles: List<SkillBundleFileEntry>,
    bundleContent: Pair<String, String>?,
    isBusy: Boolean,
    updateStatus: SkillUpdateStatus?,
    updateMessage: String,
    canApplyRemoteUpdate: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePinned: (Boolean) -> Unit,
    onSaveMarkdown: (String) -> Unit,
    onOpenBundleFile: (String) -> Unit,
    onCloseBundleFile: () -> Unit,
    onCheckUpdate: () -> Unit,
    onApplyUpdate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var tabIdx by remember { mutableIntStateOf(0) }
    var draftMd by remember(skill.id, markdown) { mutableStateOf(markdown) }
    var pendingDelete by remember { mutableStateOf(false) }

    val report = remember(draftMd, skill.id) { SkillYamlValidator.validate(draftMd, skill.id) }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(skill.name, color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("/${skill.id} · ~${report.approxTokens} tokens · ${skill.sourceType}", color = c.accent, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
                IconButton(onClick = onExport) {
                    CodeGramSvgIcon(R.drawable.ic_share, "Export skill ZIP", size = 18.dp, tint = c.textPrimary)
                }
                IconButton(onClick = { pendingDelete = true }) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Delete skill", size = 18.dp, tint = Color(0xFFEF4444))
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Preview", "Edit", "Bundle (${bundleFiles.size})").forEachIndexed { idx, label ->
                    val active = tabIdx == idx
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) c.accent.copy(alpha = 0.18f) else c.chip,
                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                        modifier = Modifier.clickable { tabIdx = idx }
                    ) {
                        Text(label, color = if (active) c.accent else c.textMuted, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (skill.sourceType == "github" || skill.sourceUrl.isNotBlank()) {
                    TextButton(onClick = onCheckUpdate, enabled = !isBusy) {
                        Text("Check Update", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (updateMessage.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.card,
                    border = BorderStroke(
                        1.dp,
                        when (updateStatus) {
                            SkillUpdateStatus.UP_TO_DATE -> Color(0xFF10B981).copy(alpha = 0.6f)
                            SkillUpdateStatus.LOCAL_EDITS_WITH_UPDATE, SkillUpdateStatus.UPDATE_AVAILABLE -> Color(0xFFF59E0B).copy(alpha = 0.7f)
                            else -> c.border
                        }
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(updateMessage, color = c.textPrimary, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                        if (canApplyRemoteUpdate && (updateStatus == SkillUpdateStatus.UPDATE_AVAILABLE || updateStatus == SkillUpdateStatus.LOCAL_EDITS_WITH_UPDATE)) {
                            TextButton(onClick = onApplyUpdate) {
                                Text("Replace", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (skill.hasScripts) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Contains untrusted scripts/. Never executed automatically; explicit user approval is required.",
                            color = Color(0xFFF59E0B),
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Real YAML frontmatter validator readout
                if (report.errors.isNotEmpty() || report.warnings.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, if (report.errors.isNotEmpty()) Color(0xFFEF4444).copy(alpha = 0.5f) else Color(0xFFF59E0B).copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Frontmatter Check (~${report.approxTokens} tokens)", color = c.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            report.errors.forEach { Text("- $it", color = Color(0xFFEF4444), fontSize = 11.sp) }
                            report.warnings.forEach { Text("- $it", color = Color(0xFFF59E0B), fontSize = 11.sp) }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", color = c.textPrimary, fontSize = 12.5.sp)
                    Switch(checked = skill.enabled, onCheckedChange = onToggleEnabled)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pinned always-on", color = c.textPrimary, fontSize = 12.5.sp)
                    Switch(checked = skill.pinned, onCheckedChange = onTogglePinned)
                }

                when (tabIdx) {
                    0 -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = draftMd.ifBlank { "(Empty SKILL.md)" },
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    1 -> {
                        OutlinedTextField(
                            value = draftMd,
                            onValueChange = { draftMd = it },
                            label = { Text("SKILL.md") },
                            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = c.textPrimary),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp)
                        )
                        TextButton(
                            onClick = { onSaveMarkdown(draftMd) },
                            enabled = draftMd.isNotBlank() && draftMd != markdown
                        ) {
                            Text("Save SKILL.md (marks locally edited)", color = if (draftMd != markdown) c.accent else c.textMuted, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> {
                        if (bundleFiles.isEmpty()) {
                            Text("No bundled references/ or scripts/ files.", color = c.textMuted, fontSize = 12.5.sp)
                        } else {
                            bundleFiles.forEach { entry ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.card,
                                    border = BorderStroke(1.dp, if (entry.category == "script") Color(0xFFF59E0B).copy(alpha = 0.5f) else c.border),
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenBundleFile(entry.relativePath) }
                                ) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        CodeGramSvgIcon(
                                            resId = if (entry.category == "script") R.drawable.ic_code else R.drawable.ic_file_code,
                                            contentDescription = null,
                                            size = 16.dp,
                                            tint = if (entry.category == "script") Color(0xFFF59E0B) else c.accent
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(entry.relativePath, color = c.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${entry.sizeBytes} B", color = c.textMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    bundleContent?.let { (relPath, text) ->
        AlertDialog(
            onDismissRequest = onCloseBundleFile,
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text(relPath, color = c.textPrimary, fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 2) },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (relPath.startsWith("scripts/")) {
                        Text("Read-only preview — never auto-executed.", color = Color(0xFFF59E0B), fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Text(text, color = c.textPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseBundleFile) { Text("Close", color = c.accent) }
            }
        )
    }

    if (pendingDelete) {
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Delete skill?", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("Delete /${skill.id} from ~/.codegram/skills/?", color = c.textMuted, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { pendingDelete = false; onDelete() }) {
                    Text("Delete", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = false }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }
}

@Composable
private fun MultiSkillChecklistDialog(
    repoUrl: String,
    entries: List<DiscoveredSkillEntry>,
    onInstall: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var filter by remember { mutableStateOf("") }
    // Huge-repo safety: default unselected when > 10 skills!
    var selected by remember(entries) {
        mutableStateOf(MultiSkillRepoScanner.defaultSelectedIds(entries))
    }
    val visible = remember(entries, filter) {
        val q = filter.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter { e ->
            e.suggestedId.contains(q) || e.name.lowercase().contains(q) || e.description.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF141824) else c.card,
        title = {
            Column {
                Text("Select Skills (${selected.size}/${entries.size})", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(repoUrl.removePrefix("https://github.com/"), color = c.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (entries.size > MultiSkillRepoScanner.LARGE_REPO_UNSELECTED_THRESHOLD) {
                    Text(
                        "Large repo (${entries.size} skills): defaulted unselected to protect RAM & prompt budget.",
                        color = Color(0xFFF59E0B),
                        fontSize = 11.sp
                    )
                }
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    label = { Text("Filter skills...") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { selected = selected + visible.map { it.suggestedId } }) {
                        Text("Select visible", color = c.accent, fontSize = 12.sp)
                    }
                    TextButton(onClick = { selected = emptySet() }) {
                        Text("Clear selection", color = c.textMuted, fontSize = 12.sp)
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(visible, key = { it.relativePath }) { entry ->
                        val checked = entry.suggestedId in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (checked) selected - entry.suggestedId else selected + entry.suggestedId
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selected = if (on) selected + entry.suggestedId else selected - entry.suggestedId
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(entry.name, color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (entry.hasScripts) {
                                        CodeGramSvgIcon(R.drawable.ic_code, "Contains scripts", size = 11.dp, tint = Color(0xFFF59E0B))
                                    }
                                }
                                Text(entry.description, color = c.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onInstall(selected) }, enabled = selected.isNotEmpty()) {
                Text("Install (${selected.size})", color = if (selected.isNotEmpty()) c.accent else c.textMuted, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = c.textMuted) }
        }
    )
}

@Composable
private fun CreateCustomSkillDialog(
    onCreate: (slug: String, description: String, body: String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var slug by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var showPreview by remember { mutableStateOf(false) }

    val normalized = SkillsLogic.normalizeSkillId(slug)
    val previewMd = remember(normalized, description, body) {
        SkillsLogic.formatCustomSkillMarkdown(normalized, description, body)
    }
    val valid = normalized.isNotEmpty() && description.isNotBlank() && body.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF141824) else c.card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Create Custom Skill", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showPreview = !showPreview }) {
                    Text(if (showPreview) "Edit" else "Preview", color = c.accent, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showPreview) {
                    Text(previewMd, color = c.textPrimary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                } else {
                    OutlinedTextField(
                        value = slug,
                        onValueChange = { slug = it },
                        singleLine = true,
                        label = { Text("Slug (e.g. compose-cards)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (slug.isNotBlank()) {
                        Text("ID: /$normalized", color = c.accent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        singleLine = true,
                        label = { Text("Short description") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Markdown instructions") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(normalized, description.trim(), body.trim()) }, enabled = valid) {
                Text("Create", color = if (valid) c.accent else c.textMuted, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = c.textMuted) }
        }
    )
}

@Composable
private fun SkillConflictDialog(
    conflict: SkillConflictCandidate,
    onResolve: (SkillConflictAction, String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var renameDraft by remember(conflict.incomingId) { mutableStateOf("${conflict.incomingId}-2") }

    AlertDialog(
        onDismissRequest = { onResolve(SkillConflictAction.SKIP, "") },
        containerColor = if (c.isDark) Color(0xFF141824) else c.card,
        title = { Text("Skill already exists: /${conflict.incomingId}", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (conflict.existing.isLocallyEdited) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f))
                    ) {
                        Text(
                            "Warning: Local edits detected on /${conflict.existing.id}. Replace will overwrite them.",
                            color = Color(0xFFF59E0B),
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                Text("Choose how to handle this conflict:", color = c.textMuted, fontSize = 12.5.sp)
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("New slug if renaming") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onResolve(SkillConflictAction.SKIP, "") }) {
                    Text("Skip", color = c.textMuted)
                }
                TextButton(onClick = { onResolve(SkillConflictAction.RENAME, renameDraft) }) {
                    Text("Rename", color = c.accent)
                }
                TextButton(onClick = { onResolve(SkillConflictAction.REPLACE, "") }) {
                    Text("Replace", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    )
}

@Composable
private fun SkillActionPill(
    iconRes: Int,
    label: String,
    accent: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (accent) c.ctaFill.copy(alpha = if (c.isDark) 0.25f else 0.14f) else c.card,
        border = BorderStroke(1.dp, if (accent) c.accent.copy(alpha = 0.6f) else c.borderStrong.copy(alpha = 0.7f)),
        modifier = modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            CodeGramSvgIcon(iconRes, null, size = 15.dp, tint = if (accent) c.accent else c.textPrimary)
            Spacer(modifier = Modifier.width(6.dp))
            Text(label, color = if (accent) c.accent else c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
