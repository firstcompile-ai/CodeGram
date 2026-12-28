package com.codegram.android.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.codegram.android.data.SkillItem
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun SkillsManagerScreen(
    skills: List<SkillItem>,
    isBusy: Boolean,
    errorMessage: String,
    previewTitle: String,
    previewContent: String,
    onDismissPreview: () -> Unit,
    onImportZip: () -> Unit,
    onImportGitHub: (String) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onPreviewSkill: (SkillItem) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var showGitHubDialog by remember { mutableStateOf(false) }
    var githubUrl by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<SkillItem?>(null) }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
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
                Text(
                    text = "Skills",
                    color = c.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, enabled = !isBusy) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 20.dp, tint = c.accent)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.ctaFill.copy(alpha = if (c.isDark) 0.25f else 0.14f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = !isBusy, onClick = onImportZip)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_plus, null, size = 16.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import ZIP", color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = !isBusy) {
                                githubUrl = ""
                                showGitHubDialog = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_github, null, size = 16.dp, tint = c.textPrimary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("From GitHub", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (errorMessage.isNotBlank()) {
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

                Text(
                    text = "Only a compact 1-line index of enabled skills is added to prompts. Full SKILL.md files live in ~/.codegram/skills/ and are loaded on demand (0 extra RAM).",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )

                if (skills.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No skills installed", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Import a ZIP containing SKILL.md or fetch one from a GitHub repo URL. Type / in chat to pick an enabled skill.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                } else {
                    skills.forEach { skill ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, if (skill.enabled) c.accent.copy(alpha = 0.45f) else c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPreviewSkill(skill) }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = skill.name,
                                            color = c.textPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "/${skill.id} · ${skill.source}",
                                            color = c.accent,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    Switch(
                                        checked = skill.enabled,
                                        onCheckedChange = { onToggleEnabled(skill.id, it) }
                                    )
                                }
                                Text(
                                    text = skill.description,
                                    color = c.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { onPreviewSkill(skill) }) {
                                        Text("Read SKILL.md", color = c.accent, fontSize = 12.sp)
                                    }
                                    IconButton(
                                        onClick = { pendingDelete = skill },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        CodeGramSvgIcon(R.drawable.ic_trash, "Delete skill", size = 16.dp, tint = Color(0xFFEF4444))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGitHubDialog) {
        AlertDialog(
            onDismissRequest = { showGitHubDialog = false },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Import skill from GitHub", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter a repository URL containing SKILL.md:",
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.canvasTop, RoundedCornerShape(10.dp))
                            .border(1.dp, c.borderStrong, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        if (githubUrl.isEmpty()) {
                            Text("https://github.com/owner/repo", color = c.textMuted.copy(alpha = 0.65f), fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = githubUrl,
                            onValueChange = { githubUrl = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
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
                TextButton(onClick = { showGitHubDialog = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    if (previewTitle.isNotBlank()) {
        AlertDialog(
            onDismissRequest = onDismissPreview,
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text(previewTitle, color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = previewContent.ifBlank { "(Empty SKILL.md)" },
                        color = c.textPrimary.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissPreview) {
                    Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Delete skill?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Remove \"${target.name}\" (/${target.id}) from ~/.codegram/skills/?",
                    color = c.textMuted,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteSkill(target.id)
                    }
                ) {
                    Text("Delete", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }
}
