package com.codegram.android.ui.workspace

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import java.io.File
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.chat.SyntaxHighlighter
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.workspace.RgSearchMatch
import com.codegram.android.workspace.WorkspaceFileEntry
import com.codegram.android.workspace.WorkspaceFileManager

/**
 * Full File Explorer, project-wide `rg` search, and built-in editable syntax-highlighted
 * Code Editor with line numbers, Undo/Redo, dirty indicator, real disk Save, and "Ask Agent".
 */
@Composable
fun FilesEditorScreen(
    activeWorkspacePath: String,
    currentBrowseDir: String,
    entries: List<WorkspaceFileEntry>,
    isLoadingDir: Boolean,
    hasAllFilesAccess: Boolean,
    terminalTabCount: Int,
    searchQuery: String,
    searchMatches: List<RgSearchMatch>,
    isSearching: Boolean,
    openFilePath: String?,
    editorFileKind: com.codegram.android.workspace.FileViewerKind = com.codegram.android.workspace.FileViewerKind.TEXT_EDITABLE,
    editorBinaryHostPath: String = "",
    editorBinarySizeBytes: Long = 0L,
    editorBinaryReason: String = "",
    editorText: String,
    isEditorDirty: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    highlightLine: Int?,
    isSaving: Boolean,
    showSectionTabs: Boolean = false,
    onSelectWorkspaceTab: (WorkspaceTab) -> Unit,
    onBrowseDir: (String) -> Unit,
    onRefreshDir: () -> Unit,
    onCreateFile: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameEntry: (WorkspaceFileEntry, String) -> Unit,
    onDeleteEntry: (WorkspaceFileEntry) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRunSearch: (String) -> Unit,
    onOpenFile: (String, Int?) -> Unit,
    onCloseEditor: () -> Unit,
    onEditorTextChange: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSaveFile: () -> Unit,
    onAskAgentAboutFile: (String, Int?) -> Unit,
    onPreviewHtmlFile: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    var menuEntryPath by remember { mutableStateOf<String?>(null) }
    var dialogText by remember { mutableStateOf("") }
    var showSearchPanel by remember { mutableStateOf(false) }
    var confirmDiscardClose by remember { mutableStateOf(false) }

    // Priority 1 (inside Files): close open editor or inline search panel before leaving Files.
    BackHandler(enabled = openFilePath != null) {
        if (isEditorDirty) confirmDiscardClose = true else onCloseEditor()
    }
    BackHandler(enabled = showSearchPanel && openFilePath == null) {
        showSearchPanel = false
    }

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
                IconButton(
                    onClick = {
                        if (openFilePath != null) {
                            if (isEditorDirty) confirmDiscardClose = true else onCloseEditor()
                        } else {
                            onBack()
                        }
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
                }
                if (openFilePath == null) {
                    Text(
                        text = "Files",
                        color = c.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showSearchPanel = !showSearchPanel }, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(
                            R.drawable.ic_search,
                            "Search with ripgrep",
                            size = 18.dp,
                            tint = if (showSearchPanel) c.accent else c.textPrimary
                        )
                    }
                    IconButton(onClick = { dialogText = ""; showCreateFileDialog = true }, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_file_code, "New file", size = 18.dp, tint = c.textPrimary)
                    }
                    IconButton(onClick = { dialogText = ""; showCreateFolderDialog = true }, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_add_box, "New folder", size = 18.dp, tint = c.textPrimary)
                    }
                    IconButton(onClick = onRefreshDir, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 18.dp, tint = c.textPrimary)
                    }
                } else {
                    val fileName = openFilePath.substringAfterLast('/')
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = fileName,
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isEditorDirty) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFF59E0B))
                            )
                        }
                    }
                    IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(34.dp)) {
                        CodeGramSvgIcon(
                            R.drawable.ic_undo,
                            "Undo",
                            size = 17.dp,
                            tint = if (canUndo) c.textPrimary else c.textMuted.copy(alpha = 0.4f)
                        )
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = canRedo,
                        modifier = Modifier.size(34.dp)
                    ) {
                        CodeGramSvgIcon(
                            R.drawable.ic_arrow_right,
                            "Redo",
                            size = 17.dp,
                            tint = if (canRedo) c.textPrimary else c.textMuted.copy(alpha = 0.4f)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isEditorDirty) c.accent else c.chip,
                        border = BorderStroke(1.dp, if (isEditorDirty) c.accent else c.border),
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clickable(enabled = !isSaving) { onSaveFile() }
                    ) {
                        Text(
                            text = if (isSaving) "..." else "Save",
                            color = if (isEditorDirty) Color.White else c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Unified Workspace Mode Strip (hidden unless "Show section tabs" is ON)
            androidx.compose.animation.AnimatedVisibility(
                visible = showSectionTabs,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
            ) {
                WorkspaceTabBar(
                    activeTab = WorkspaceTab.FILES,
                    terminalTabCount = terminalTabCount,
                    onSelectTab = onSelectWorkspaceTab
                )
            }

            if (openFilePath == null) {
                // Quick root switcher pills (Project | /root/workspace | /sdcard)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val roots = buildList {
                        add("Project" to activeWorkspacePath)
                        if (activeWorkspacePath != "/root/workspace") add("workspace" to "/root/workspace")
                        if (hasAllFilesAccess) add("/sdcard" to "/sdcard")
                    }
                    roots.forEach { (label, path) ->
                        val active = currentBrowseDir == path || currentBrowseDir.startsWith("$path/")
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) c.userBubble else c.chip,
                            border = BorderStroke(1.dp, if (active) c.accent.copy(alpha = 0.6f) else c.border),
                            modifier = Modifier.clickable { onBrowseDir(path) }
                        ) {
                            Text(
                                text = label,
                                color = if (active) c.textPrimary else c.textMuted,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (currentBrowseDir != "/" && currentBrowseDir != "/root") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.chip,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.clickable {
                                onBrowseDir(WorkspaceFileManager.parentGuestPath(currentBrowseDir))
                            }
                        ) {
                            Text(
                                text = "..",
                                color = c.accent,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Current path bar
                Text(
                    text = currentBrowseDir,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                )

                // ripgrep search bar
                if (showSearchPanel) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(c.card, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search in project with rg...",
                                        color = c.textMuted,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = c.textPrimary,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    cursorBrush = SolidColor(c.accent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { onRunSearch(searchQuery) }),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text(
                                text = "Find",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onRunSearch(searchQuery) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        if (isSearching) {
                            Row(
                                modifier = Modifier.padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Searching with ripgrep...", color = c.textMuted, fontSize = 12.sp)
                            }
                        } else if (searchMatches.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = c.card,
                                border = BorderStroke(1.dp, c.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height((searchMatches.size * 52).coerceAtMost(220).dp)
                                ) {
                                    items(searchMatches, key = { "${it.guestPath}:${it.lineNumber}:${it.snippet}" }) { m ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onOpenFile(m.guestPath, m.lineNumber) }
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = "${m.relativePath}:${m.lineNumber}",
                                                color = c.accent,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = m.snippet,
                                                color = c.textPrimary,
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(c.border))
                                    }
                                }
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

                if (isLoadingDir) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp)
                    }
                } else if (entries.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CodeGramSvgIcon(R.drawable.ic_folder, null, size = 34.dp, tint = c.textMuted)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Empty folder", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Tap the file or folder icon above to create one.", color = c.textMuted, fontSize = 12.sp)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(entries, key = { it.guestPath }) { entry ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (c.isDark) Color(0xFF0E1118) else c.card,
                                border = BorderStroke(1.dp, c.border.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pressScaleAnimation(pressedScale = 0.985f)
                                    .clickable {
                                        if (entry.isDirectory) onBrowseDir(entry.guestPath)
                                        else onOpenFile(entry.guestPath, null)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CodeGramSvgIcon(
                                        resId = if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_file_code,
                                        contentDescription = null,
                                        size = 18.dp,
                                        tint = if (entry.isDirectory) c.accent else c.textMuted
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            color = c.textPrimary,
                                            fontSize = 13.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!entry.isDirectory) {
                                            Text(
                                                text = entry.formattedSize(),
                                                color = c.textMuted,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { menuEntryPath = entry.guestPath },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            CodeGramSvgIcon(R.drawable.ic_more_vert, "Actions", size = 16.dp, tint = c.textMuted)
                                        }
                                        DropdownMenu(
                                            expanded = menuEntryPath == entry.guestPath,
                                            onDismissRequest = { menuEntryPath = null },
                                            containerColor = if (c.isDark) Color(0xFF161A24) else c.card
                                        ) {
                                            if (!entry.isDirectory && (entry.extension == "html" || entry.extension == "htm")) {
                                                DropdownMenuItem(
                                                    text = { Text("Preview in WebView", color = c.accent) },
                                                    onClick = {
                                                        menuEntryPath = null
                                                        onPreviewHtmlFile(entry.guestPath)
                                                    }
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Copy Path", color = c.textPrimary) },
                                                onClick = {
                                                    menuEntryPath = null
                                                    clipboard.setText(AnnotatedString(entry.guestPath))
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Rename", color = c.textPrimary) },
                                                onClick = {
                                                    menuEntryPath = null
                                                    dialogText = entry.name
                                                    renameTarget = entry
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Ask Agent", color = c.textPrimary) },
                                                onClick = {
                                                    menuEntryPath = null
                                                    onAskAgentAboutFile(entry.guestPath, null)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete", color = Color(0xFFEF4444)) },
                                                onClick = {
                                                    menuEntryPath = null
                                                    deleteTarget = entry
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (editorFileKind == com.codegram.android.workspace.FileViewerKind.IMAGE) {
                val ctx = LocalContext.current
                val imgName = openFilePath.substringAfterLast('/')
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF05070B) else Color(0xFFFAFAFC))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$imgName · ${WorkspaceFileManager.formatBytes(editorBinarySizeBytes)}",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (c.isDark) Color(0xFF142142) else c.accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                            modifier = Modifier.clickable { onAskAgentAboutFile(openFilePath, null) }
                        ) {
                            Text(
                                text = "Ask Agent",
                                color = c.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (c.isDark) Color(0xFF0B0F1A) else c.card),
                        contentAlignment = Alignment.Center
                    ) {
                        if (editorBinaryHostPath.isNotBlank() && File(editorBinaryHostPath).isFile) {
                            AsyncImage(
                                model = ImageRequest.Builder(ctx)
                                    .data(File(editorBinaryHostPath))
                                    .size(1600)
                                    .crossfade(180)
                                    .dispatcher(Dispatchers.IO)
                                    .build(),
                                contentDescription = imgName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(8.dp)
                            )
                        } else {
                            Text("Image preview unavailable for this path.", color = c.textMuted, fontSize = 13.sp)
                        }
                    }
                }
            } else if (editorFileKind == com.codegram.android.workspace.FileViewerKind.BINARY_UNSUPPORTED ||
                editorFileKind == com.codegram.android.workspace.FileViewerKind.TOO_LARGE
            ) {
                val fileName = openFilePath.substringAfterLast('/')
                val fileExt = fileName.substringAfterLast('.', "bin").uppercase()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF05070B) else Color(0xFFFAFAFC))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(c.accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 24.dp, tint = c.accent)
                            }
                            Text(
                                text = fileName,
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$fileExt · ${WorkspaceFileManager.formatBytes(editorBinarySizeBytes)}",
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = editorBinaryReason.ifBlank {
                                    "Cannot open this file in the text editor to keep CodeGram fast and responsive."
                                },
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (c.isDark) Color(0xFF142142) else c.accent.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                                modifier = Modifier.clickable { onAskAgentAboutFile(openFilePath, null) }
                            ) {
                                Text(
                                    text = "Ask Agent",
                                    color = c.accent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                // Built-in Editable Syntax-Highlighted Code Editor
                val ext = openFilePath.substringAfterLast('.', "text").lowercase()
                val isDark = c.isDark
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                val lineCount = remember(editorText) { editorText.count { it == '\n' } + 1 }
                val syntaxTransform = remember(ext, isDark) {
                    VisualTransformation { text ->
                        TransformedText(
                            SyntaxHighlighter.highlight(text.text, ext, isDark),
                            OffsetMapping.Identity
                        )
                    }
                }

                LaunchedEffect(highlightLine, openFilePath) {
                    if (highlightLine != null && highlightLine > 1) {
                        val approxPx = (highlightLine - 1) * 44
                        vScroll.animateScrollTo(approxPx.coerceAtLeast(0))
                    }
                }

                // Action strip under editor header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.canvasTop.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$lineCount lines · $ext",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    if (ext == "html" || ext == "htm") {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.chip,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.clickable { onPreviewHtmlFile(openFilePath) }
                        ) {
                            Text(
                                text = "Preview",
                                color = c.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.clickable {
                            clipboard.setText(AnnotatedString(openFilePath))
                        }
                    ) {
                        Text(
                            text = "Copy Path",
                            color = c.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (c.isDark) Color(0xFF142142) else c.accent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                        modifier = Modifier.clickable { onAskAgentAboutFile(openFilePath, highlightLine) }
                    ) {
                        Text(
                            text = "Ask Agent",
                            color = c.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

                val gutterNumbers = remember(lineCount) {
                    (1..lineCount).joinToString("\n") { it.toString().padStart(3, ' ') }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF05070B) else Color(0xFFFAFAFC))
                        .verticalScroll(vScroll)
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = gutterNumbers,
                        color = c.textMuted.copy(alpha = 0.55f),
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .padding(start = 10.dp, end = 10.dp)
                    )
                    Box(modifier = Modifier.width(1.dp).height((lineCount * 19 + 40).dp).background(c.border.copy(alpha = 0.4f)))
                    BasicTextField(
                        value = editorText,
                        onValueChange = onEditorTextChange,
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        cursorBrush = SolidColor(c.accent),
                        visualTransformation = syntaxTransform,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(hScroll)
                            .padding(horizontal = 10.dp)
                    )
                }
            }
        }
    }

    if (showCreateFileDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFileDialog = false },
            containerColor = c.card,
            title = { Text("New File", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = dialogText,
                    onValueChange = { dialogText = it },
                    singleLine = true,
                    placeholder = { Text("example.kt") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = dialogText.trim()
                    if (n.isNotEmpty()) onCreateFile(n)
                    showCreateFileDialog = false
                }) { Text("Create", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFileDialog = false }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            containerColor = c.card,
            title = { Text("New Folder", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = dialogText,
                    onValueChange = { dialogText = it },
                    singleLine = true,
                    placeholder = { Text("src") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = dialogText.trim()
                    if (n.isNotEmpty()) onCreateFolder(n)
                    showCreateFolderDialog = false
                }) { Text("Create", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = c.card,
            title = { Text("Rename", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = dialogText,
                    onValueChange = { dialogText = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = dialogText.trim()
                    if (n.isNotEmpty() && n != target.name) onRenameEntry(target, n)
                    renameTarget = null
                }) { Text("Rename", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.card,
            title = { Text("Delete ${if (target.isDirectory) "Folder" else "File"}?", color = c.textPrimary) },
            text = { Text("Permanently delete \"${target.name}\"?", color = c.textMuted) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteEntry(target)
                    deleteTarget = null
                }) { Text("Delete", color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    if (confirmDiscardClose) {
        AlertDialog(
            onDismissRequest = { confirmDiscardClose = false },
            containerColor = c.card,
            title = { Text("Unsaved changes", color = c.textPrimary) },
            text = { Text("Save your changes before closing this file?", color = c.textMuted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscardClose = false
                    onSaveFile()
                    onCloseEditor()
                }) { Text("Save & Close", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDiscardClose = false
                    onCloseEditor()
                }) { Text("Discard", color = Color(0xFFEF4444)) }
            }
        )
    }
}
