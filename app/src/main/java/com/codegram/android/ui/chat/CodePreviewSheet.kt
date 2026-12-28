package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ChatMessage
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodePreviewBottomSheet(
    filePath: String,
    content: String,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val ext = filePath.substringAfterLast('.', "text")
    val lines = remember(content) { content.lines() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF0D1017) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 18.dp, tint = c.accent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = filePath,
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.userBubble,
                    modifier = Modifier
                        .pressScaleAnimation()
                        .clickable { clipboard.setText(AnnotatedString(content)) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_copy, "Copy file", size = 14.dp, tint = c.textPrimary)
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Copy", color = c.textPrimary, fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
            ) {
                lines.forEachIndexed { idx, line ->
                    val highlighted = remember(line, ext, c.isDark) {
                        SyntaxHighlighter.highlight(line, ext, c.isDark)
                    }
                    Row(modifier = Modifier.padding(vertical = 1.dp)) {
                        Text(
                            text = "${idx + 1}".padStart(4, ' '),
                            color = c.textMuted.copy(alpha = 0.65f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = highlighted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsBottomSheet(
    message: ChatMessage,
    isRegenerateEnabled: Boolean = true,
    regenerateDisabledReason: String = "",
    onDismiss: () -> Unit,
    onCopyFull: () -> Unit,
    onCopyCodeOnly: (String) -> Unit,
    onEditAndResend: (String) -> Unit,
    onRetry: () -> Unit = {},
    onBranchChat: () -> Unit = {},
    onShare: () -> Unit = {},
    onDelete: () -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val codeOnly = remember(message.content) { MarkdownParser.extractCodeOnly(message.content) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(color = c.borderStrong) },
        containerColor = if (c.isDark) Color(0xFF0A1228) else Color.White,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Message actions",
                color = c.textMuted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            ActionSheetRow(iconRes = R.drawable.ic_copy, label = "Copy") {
                onCopyFull()
                onDismiss()
            }
            if (codeOnly.isNotBlank()) {
                ActionSheetRow(iconRes = R.drawable.ic_code, label = "Copy Code Only") {
                    onCopyCodeOnly(codeOnly)
                    onDismiss()
                }
            }
            ActionSheetRow(
                iconRes = R.drawable.ic_refresh,
                label = "Regenerate",
                subtitle = if (!isRegenerateEnabled && regenerateDisabledReason.isNotBlank()) regenerateDisabledReason else "",
                enabled = isRegenerateEnabled
            ) {
                onRetry()
                onDismiss()
            }
            ActionSheetRow(iconRes = R.drawable.ic_git_branch, label = "Branch Chat Here") {
                onBranchChat()
                onDismiss()
            }
            ActionSheetRow(iconRes = R.drawable.ic_share, label = "Share") {
                onShare()
                onDismiss()
            }
            if (message.role == "user") {
                ActionSheetRow(iconRes = R.drawable.ic_edit, label = "Edit & Resend") {
                    onEditAndResend(message.content)
                    onDismiss()
                }
            }
            ActionSheetRow(
                iconRes = R.drawable.ic_trash,
                label = "Delete",
                tint = c.danger
            ) {
                onDelete()
                onDismiss()
            }
        }
    }
}

@Composable
private fun ActionSheetRow(
    iconRes: Int,
    label: String,
    subtitle: String = "",
    enabled: Boolean = true,
    tint: Color? = null,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val fg = when {
        !enabled -> c.textMuted.copy(alpha = 0.45f)
        tint != null -> tint
        else -> c.textPrimary
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0E1A3C) else Color(0xFFF4F7FB),
        border = BorderStroke(1.dp, if (c.isDark) Color(0xFF1B2D63) else c.border),
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(enabled = enabled, pressedScale = 0.98f)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeGramSvgIcon(iconRes, null, size = 18.dp, tint = fg)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, color = c.textMuted.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectFolderPickerSheet(
    currentPath: String,
    folders: List<String>,
    onSelectFolder: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var newFolderName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Project Workspace", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Active folder passed to PRoot PTY & coding agents.", color = c.textMuted, fontSize = 13.sp)

            folders.forEach { path ->
                val active = path == currentPath
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (active) c.ctaFill.copy(alpha = 0.35f) else c.diffBg,
                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleAnimation(pressedScale = 0.985f)
                        .clickable {
                            onSelectFolder(path)
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(path, color = c.textPrimary, fontSize = 13.5.sp, fontFamily = FontFamily.Monospace)
                        if (active) {
                            CodeGramSvgIcon(R.drawable.ic_check, "Active", size = 16.dp, tint = c.accent)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.diffBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (newFolderName.isEmpty()) {
                        Text("New project folder name...", color = c.textMuted, fontSize = 13.5.sp)
                    }
                    BasicTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            SapphirePillButton(
                text = "Create & Switch Folder",
                enabled = newFolderName.isNotBlank(),
                onClick = {
                    onCreateFolder(newFolderName.trim())
                    newFolderName = ""
                    onDismiss()
                },
                height = 46.dp
            )
        }
    }
}
