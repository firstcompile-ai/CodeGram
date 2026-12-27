package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codegram.android.R
import com.codegram.android.data.DeviceAuthChallenge
import com.codegram.android.data.GitBranchInfo
import com.codegram.android.data.GitHubRepo
import com.codegram.android.data.GitHubRestClient
import com.codegram.android.data.LocalProjectInfo
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.SapphireSkeletonList
import com.codegram.android.ui.theme.sapphireCardShimmer

/**
 * Compact 2-item OLED popup shown when tapping the active project pill:
 *   1. Change branch
 *   2. Change project
 */
@Composable
fun ProjectPillPopup(
    projectLabel: String,
    onChangeBranch: () -> Unit,
    onChangeProject: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (c.isDark) Color(0xFF181A20) else c.card,
            border = BorderStroke(1.dp, if (c.isDark) Color(0xFF282E40) else c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = projectLabel,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
                SheetMenuRow(
                    iconRes = R.drawable.ic_git_branch,
                    title = "Change branch",
                    subtitle = "Switch or inspect git branches",
                    onClick = {
                        onDismiss()
                        onChangeBranch()
                    }
                )
                SheetMenuRow(
                    iconRes = R.drawable.ic_folder,
                    title = "Change project",
                    subtitle = "Local folders or GitHub repos",
                    onClick = {
                        onDismiss()
                        onChangeProject()
                    }
                )
            }
        }
    }
}

/**
 * "Select branch" Bottom Sheet with real git checkout inside PRoot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectBranchBottomSheet(
    repoSubtitle: String,
    branches: List<GitBranchInfo>,
    isLoading: Boolean,
    checkingOutBranch: String?,
    onSelectBranch: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var search by remember { mutableStateOf("") }
    val filtered = remember(branches, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) branches else branches.filter { it.name.lowercase().contains(q) }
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
            SheetHeaderRow(
                title = "Select branch",
                subtitle = repoSubtitle.ifBlank { "Active git repository" },
                onClose = onDismiss
            )

            SheetSearchBar(
                query = search,
                placeholder = "Search branches",
                onQueryChange = { search = it }
            )

            if (isLoading && branches.isEmpty()) {
                SapphireSkeletonList(count = 4)
            } else if (filtered.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("No matching branches found.", color = c.textMuted, fontSize = 13.5.sp)
                    Text(
                        "Refresh",
                        color = c.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onRefresh)
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        filtered.forEachIndexed { idx, branch ->
                            val isBusy = checkingOutBranch == branch.name
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pressScaleAnimation(enabled = checkingOutBranch == null, pressedScale = 0.98f)
                                    .clickable(enabled = checkingOutBranch == null) {
                                        onSelectBranch(branch.name)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_git_branch,
                                    contentDescription = null,
                                    size = 17.dp,
                                    tint = if (branch.isCurrent) c.accent else c.textMuted
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = branch.name,
                                    color = c.textPrimary,
                                    fontSize = 14.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (branch.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (branch.isDefault) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = c.chip,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier.padding(end = 8.dp)
                                    ) {
                                        Text(
                                            text = "Default",
                                            color = c.textMuted,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = c.accent,
                                        strokeWidth = 2.dp
                                    )
                                } else if (branch.isCurrent) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_check,
                                        contentDescription = "Active branch",
                                        size = 17.dp,
                                        tint = c.accent
                                    )
                                }
                            }
                            if (idx < filtered.lastIndex) {
                                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class ProjectSheetPage { MAIN, NEW_EMPTY, NEW_GITHUB_REPO, GITHUB_AUTH, GITHUB_REPOS }

/**
 * "Project" Bottom Sheet ("Local & GitHub") supporting:
 *   - All Files Access permission prompt (MANAGE_EXTERNAL_STORAGE)
 *   - Empty local project creation
 *   - GitHub Device OAuth (8-char code) + Encrypted PAT + gh auth login fallback
 *   - Live GitHub REST repo browser + real git clone
 *   - Existing local & cloned projects list + Open in Terminal + Clear to "No project"
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectBottomSheet(
    currentWorkspacePath: String,
    projects: List<LocalProjectInfo>,
    hasAllFilesAccess: Boolean,
    isGitHubAuthorized: Boolean,
    githubRepos: List<GitHubRepo>,
    isLoadingRepos: Boolean,
    cloningRepoFullName: String?,
    githubOAuthClientId: String,
    deviceAuthChallenge: DeviceAuthChallenge?,
    deviceAuthBusy: Boolean,
    githubNeedsReconnect: Boolean = false,
    createRepoStep: com.codegram.android.data.CreateRepoStep = com.codegram.android.data.CreateRepoStep.IDLE,
    githubError: String?,
    onRequestAllFilesAccess: () -> Unit,
    onSelectProject: (LocalProjectInfo) -> Unit,
    onClearProject: () -> Unit,
    onCreateEmptyProject: (String) -> Unit,
    onCreateGitHubRepoProject: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenTerminalInProject: (String) -> Unit,
    onSaveGitHubPat: (String) -> Unit,
    onSignOutGitHub: () -> Unit,
    onStartDeviceOAuth: (String) -> Unit,
    onOpenBrowserUrl: (String) -> Unit,
    onLaunchGhAuthInTerminal: () -> Unit,
    onLoadGitHubRepos: () -> Unit,
    onCloneGitHubRepo: (GitHubRepo) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var page by remember { mutableStateOf(ProjectSheetPage.MAIN) }
    var search by remember { mutableStateOf("") }
    var newFolderName by remember { mutableStateOf("") }
    var newRepoName by remember { mutableStateOf("") }
    var newRepoDesc by remember { mutableStateOf("") }
    var newRepoPrivate by remember { mutableStateOf(true) }
    var patInput by remember { mutableStateOf("") }
    var clientIdInput by remember(githubOAuthClientId) {
        mutableStateOf(githubOAuthClientId.ifBlank { com.codegram.android.data.GitHubDeviceAuthManager.DEFAULT_CLIENT_ID })
    }

    val filteredProjects = remember(projects, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) projects else projects.filter {
            it.name.lowercase().contains(q) ||
                it.repoSlug.lowercase().contains(q) ||
                it.guestPath.lowercase().contains(q)
        }
    }
    val filteredRepos = remember(githubRepos, search) {
        GitHubRestClient.filterRepos(githubRepos, search)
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
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (page) {
                ProjectSheetPage.MAIN -> {
                    SheetHeaderRow(
                        title = "Project",
                        subtitle = "Local & GitHub",
                        onClose = onDismiss
                    )
                    SheetSearchBar(
                        query = search,
                        placeholder = "Search projects",
                        onQueryChange = { search = it }
                    )

                    if (!hasAllFilesAccess) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.accent.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScaleAnimation(pressedScale = 0.98f)
                                .clickable(onClick = onRequestAllFilesAccess)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_folder, null, size = 18.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Enable All Files Access", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Use /sdcard/CodeGramProjects across PRoot & files", color = c.textMuted, fontSize = 12.sp)
                                }
                                CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 16.dp, tint = c.accent)
                            }
                        }
                    }

                    Text("NEW PROJECT", color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SheetActionRow(
                                iconRes = R.drawable.ic_add_box,
                                title = "Empty project",
                                subtitle = "Start fresh in a new folder",
                                onClick = { page = ProjectSheetPage.NEW_EMPTY }
                            )
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                            SheetActionRow(
                                iconRes = R.drawable.ic_add_box,
                                title = "Create GitHub repo...",
                                subtitle = if (isGitHubAuthorized) "Create via GitHub API & clone locally" else "Authorize GitHub first",
                                onClick = {
                                    page = if (isGitHubAuthorized) ProjectSheetPage.NEW_GITHUB_REPO else ProjectSheetPage.GITHUB_AUTH
                                }
                            )
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                            SheetActionRow(
                                iconRes = R.drawable.ic_github,
                                title = "From GitHub repo...",
                                subtitle = "Clone a repo into this environment",
                                onClick = {
                                    search = ""
                                    if (isGitHubAuthorized) {
                                        onLoadGitHubRepos()
                                        page = ProjectSheetPage.GITHUB_REPOS
                                    } else {
                                        page = ProjectSheetPage.GITHUB_AUTH
                                    }
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("EXISTING PROJECTS", color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
                        if (currentWorkspacePath != "/root/workspace" && currentWorkspacePath != "/sdcard/CodeGramProjects") {
                            Text(
                                text = "Clear to No project",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    onClearProject()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (filteredProjects.isEmpty()) {
                        Text(
                            text = "No local projects found yet.",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                filteredProjects.forEachIndexed { idx, proj ->
                                    val active = proj.guestPath == currentWorkspacePath
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pressScaleAnimation(pressedScale = 0.98f)
                                            .clickable {
                                                onSelectProject(proj)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CodeGramSvgIcon(
                                            resId = if (proj.repoSlug.isNotBlank() || proj.isGitRepo) R.drawable.ic_github else R.drawable.ic_folder,
                                            contentDescription = null,
                                            size = 19.dp,
                                            tint = if (active) c.accent else c.textMuted
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = proj.name,
                                                color = c.textPrimary,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = proj.repoSlug.ifBlank { proj.guestPath },
                                                color = c.textMuted,
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (active) {
                                            CodeGramSvgIcon(R.drawable.ic_check, "Active", size = 18.dp, tint = c.accent)
                                        }
                                    }
                                    if (idx < filteredProjects.lastIndex) {
                                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                                    }
                                }
                            }
                        }
                    }

                    // 1-tap Open in Terminal
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.98f)
                            .clickable {
                                onOpenTerminalInProject(currentWorkspacePath)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_terminal, null, size = 17.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open in Terminal", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                ProjectSheetPage.NEW_EMPTY -> {
                    SheetBackHeader(title = "Empty project", onBack = { page = ProjectSheetPage.MAIN }, onClose = onDismiss)
                    Text(
                        text = if (hasAllFilesAccess) "Creates folder in /sdcard/CodeGramProjects" else "Creates folder in /root/workspace",
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    SheetTextInput(
                        value = newFolderName,
                        placeholder = "my-app",
                        onValueChange = { newFolderName = it }
                    )
                    SapphirePillButton(
                        text = "Create Project",
                        enabled = newFolderName.isNotBlank(),
                        onClick = {
                            onCreateEmptyProject(newFolderName.trim())
                            onDismiss()
                        },
                        height = 48.dp
                    )
                }

                ProjectSheetPage.NEW_GITHUB_REPO -> {
                    SheetBackHeader(title = "New GitHub Repo", onBack = { page = ProjectSheetPage.MAIN }, onClose = onDismiss)
                    Text(
                        text = "Creates a real repository on GitHub (with README on main) and selects it immediately.",
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    SheetTextInput(
                        value = newRepoName,
                        placeholder = "my-new-repo",
                        onValueChange = { newRepoName = it }
                    )
                    SheetTextInput(
                        value = newRepoDesc,
                        placeholder = "Optional description",
                        onValueChange = { newRepoDesc = it }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(true to "Private", false to "Public").forEach { (isPriv, lbl) ->
                            val selected = newRepoPrivate == isPriv
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) c.ctaFill.copy(alpha = 0.4f) else c.chip,
                                border = BorderStroke(1.dp, if (selected) c.accent else c.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { newRepoPrivate = isPriv }
                            ) {
                                Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                    Text(lbl, color = if (selected) c.textPrimary else c.textMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                    if (!githubError.isNullOrBlank()) {
                        Text(githubError, color = c.danger, fontSize = 12.5.sp)
                    }
                    val isBusy = createRepoStep != com.codegram.android.data.CreateRepoStep.IDLE
                    val btnLabel = if (isBusy) createRepoStep.label else "Create & Open Repo"
                    SapphirePillButton(
                        text = btnLabel,
                        enabled = newRepoName.isNotBlank() && !isBusy,
                        onClick = {
                            onCreateGitHubRepoProject(newRepoName.trim(), newRepoDesc.trim(), newRepoPrivate)
                        },
                        height = 48.dp
                    )
                }

                ProjectSheetPage.GITHUB_AUTH -> {
                    SheetBackHeader(title = "Authorize GitHub", onBack = { page = ProjectSheetPage.MAIN }, onClose = onDismiss)
                    Text(
                        "Connect directly with GitHub via Device OAuth or an encrypted Personal Access Token (PAT). Zero backend or MCP used.",
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )

                    // (A) Personal Access Token (AES-256-GCM Keystore encrypted)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CodeGramSvgIcon(R.drawable.ic_lock, null, size = 16.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Personal Access Token (Encrypted)", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            SheetTextInput(
                                value = patInput,
                                placeholder = "ghp_... or github_pat_...",
                                isPassword = true,
                                onValueChange = { patInput = it }
                            )
                            SapphirePillButton(
                                text = "Save Token & Load Repos",
                                enabled = patInput.trim().length >= 12,
                                onClick = {
                                    onSaveGitHubPat(patInput.trim())
                                    patInput = ""
                                    page = ProjectSheetPage.GITHUB_REPOS
                                },
                                height = 44.dp
                            )
                        }
                    }

                    // (B) Direct GitHub Device OAuth (github.com/login/device)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("GitHub Device OAuth", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            if (deviceAuthChallenge != null) {
                                Text("Enter this 8-character code on GitHub:", color = c.textMuted, fontSize = 12.sp)
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.diffBg,
                                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = deviceAuthChallenge.userCode,
                                            color = c.textPrimary,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = c.chip,
                                            modifier = Modifier.clickable {
                                                clipboard.setText(AnnotatedString(deviceAuthChallenge.userCode))
                                            }
                                        ) {
                                            Text("Copy", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                                        }
                                    }
                                }
                                SapphirePillButton(
                                    text = "Open github.com/login/device",
                                    leadingIcon = R.drawable.ic_external_link,
                                    onClick = { onOpenBrowserUrl(deviceAuthChallenge.verificationUri) },
                                    height = 44.dp
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Waiting for authorization...", color = c.textMuted, fontSize = 12.sp)
                                }
                            } else {
                                SheetTextInput(
                                    value = clientIdInput,
                                    placeholder = "OAuth App Client ID (Iv1... / Ov23...)",
                                    onValueChange = { clientIdInput = it }
                                )
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = c.chip,
                                    border = BorderStroke(1.dp, c.borderStrong),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .pressScaleAnimation(enabled = !deviceAuthBusy && clientIdInput.isNotBlank())
                                        .clickable(enabled = !deviceAuthBusy && clientIdInput.isNotBlank()) {
                                            onStartDeviceOAuth(clientIdInput.trim())
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (deviceAuthBusy) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp)
                                        } else {
                                            Text("Start Device OAuth", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "Or run gh auth login in Terminal",
                                color = c.accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    onLaunchGhAuthInTerminal()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (!githubError.isNullOrBlank()) {
                        Text(githubError, color = c.danger, fontSize = 12.5.sp)
                    }
                }

                ProjectSheetPage.GITHUB_REPOS -> {
                    SheetBackHeader(
                        title = "GitHub Repositories",
                        onBack = { page = ProjectSheetPage.MAIN },
                        onClose = onDismiss
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${filteredRepos.size} repositories", color = c.textMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Refresh", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onLoadGitHubRepos))
                            Text(
                                "Sign out",
                                color = c.danger,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    onSignOutGitHub()
                                    page = ProjectSheetPage.GITHUB_AUTH
                                }
                            )
                        }
                    }
                    SheetSearchBar(query = search, placeholder = "Search repositories", onQueryChange = { search = it })

                    if (githubNeedsReconnect) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (c.isDark) Color(0xFF10172A) else c.card,
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "GitHub session expired",
                                    color = c.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Reconnect your GitHub account with Device OAuth to reload repositories immediately.",
                                    color = c.textMuted,
                                    fontSize = 12.sp
                                )
                                SapphirePillButton(
                                    text = "Reconnect GitHub",
                                    enabled = !deviceAuthBusy,
                                    onClick = {
                                        onStartDeviceOAuth(githubOAuthClientId)
                                        page = ProjectSheetPage.GITHUB_AUTH
                                    },
                                    height = 44.dp
                                )
                            }
                        }
                    } else if (!githubError.isNullOrBlank()) {
                        Text(githubError, color = c.danger, fontSize = 12.5.sp)
                    }

                    if (isLoadingRepos && githubRepos.isEmpty()) {
                        SapphireSkeletonList(count = 4)
                    } else {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                filteredRepos.forEachIndexed { idx, repo ->
                                    val isCloning = cloningRepoFullName == repo.fullName
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pressScaleAnimation(enabled = cloningRepoFullName == null, pressedScale = 0.98f)
                                            .clickable(enabled = cloningRepoFullName == null) { onCloneGitHubRepo(repo) }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CodeGramSvgIcon(R.drawable.ic_github, null, size = 18.dp, tint = c.textPrimary)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = repo.fullName,
                                                color = c.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = repo.defaultBranch,
                                                color = c.textMuted,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = c.chip,
                                            border = BorderStroke(1.dp, c.border),
                                            modifier = Modifier.padding(end = 8.dp)
                                        ) {
                                            Text(
                                                text = if (repo.isPrivate) "Private" else "Public",
                                                color = c.textMuted,
                                                fontSize = 10.5.sp,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (isCloning) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp)
                                        } else {
                                            CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 16.dp, tint = c.textMuted)
                                        }
                                    }
                                    if (idx < filteredRepos.lastIndex) {
                                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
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

@Composable
internal fun SheetHeaderRow(
    title: String,
    subtitle: String,
    onClose: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = c.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = c.textMuted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .pressScaleAnimation(pressedScale = 0.9f)
                .clip(CircleShape)
                .background(c.chip)
                .border(1.dp, c.border, CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 15.dp, tint = c.textPrimary)
        }
    }
}

@Composable
private fun SheetBackHeader(title: String, onBack: () -> Unit, onClose: () -> Unit) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.pressScaleAnimation().clickable(onClick = onBack)
        ) {
            CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 20.dp, tint = c.textPrimary)
            Spacer(modifier = Modifier.width(8.dp))
            Text(title, color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .pressScaleAnimation(pressedScale = 0.9f)
                .clip(CircleShape)
                .background(c.chip)
                .border(1.dp, c.border, CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 15.dp, tint = c.textPrimary)
        }
    }
}

@Composable
internal fun SheetSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(c.card, RoundedCornerShape(22.dp))
            .border(1.dp, c.borderStrong.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.textMuted)
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(placeholder, color = c.textMuted, fontSize = 13.5.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
internal fun SheetTextInput(
    value: String,
    placeholder: String,
    isPassword: Boolean = false,
    onValueChange: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(c.diffBg, RoundedCornerShape(10.dp))
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = c.textMuted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SheetActionRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.98f)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(iconRes, null, size = 19.dp, tint = c.accent)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = c.textMuted, fontSize = 12.sp)
        }
        CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 16.dp, tint = c.textMuted)
    }
}

@Composable
private fun SheetMenuRow(
    iconRes: Int,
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
        SheetActionRow(iconRes = iconRes, title = title, subtitle = subtitle, onClick = onClick)
    }
}
