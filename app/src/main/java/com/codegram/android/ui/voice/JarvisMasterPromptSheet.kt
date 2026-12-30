package com.codegram.android.ui.voice

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisBuildRunLedger
import com.codegram.android.runtime.JarvisMasterPromptIntake
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Root-level bottom popup sheet that opens over ANY CodeGram screen when Jarvis requests
 * a detailed Master Prompt (`request_master_prompt_sheet`) or when the user taps Paste.
 * Sends the 100% EXACT verbatim prompt directly to Antigravity CLI (`agy`) with zero STT distortion,
 * while giving Jarvis only a redacted compact summary for live monitoring & end-to-end recap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JarvisMasterPromptSheet(
    noteFromJarvis: String,
    onConfirmSend: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    var promptText by remember { mutableStateOf("") }
    val meta = remember(promptText) { JarvisMasterPromptIntake.inspect(promptText) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF0A1228) else Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Paste Master Prompt",
                        color = c.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = noteFromJarvis.ifBlank {
                            "Exact prompt goes straight to agy. Jarvis will monitor live and report start-to-end."
                        },
                        color = c.textMuted,
                        fontSize = 12.sp
                    )
                }
                IconButton(
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        if (pasted.isNotBlank()) promptText = pasted
                    },
                    modifier = Modifier.size(44.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_paste, "Paste from clipboard", size = 20.dp, tint = c.accent)
                }
                IconButton(
                    onClick = { promptText = "" },
                    modifier = Modifier.size(44.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Clear prompt", size = 19.dp, tint = c.textMuted)
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (c.isDark) Color(0xFF050A18) else c.chip,
                border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 300.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    if (promptText.isEmpty()) {
                        Text(
                            text = "Paste your complete master prompt here...",
                            color = c.textMuted.copy(alpha = 0.75f),
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        ),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 136.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${meta.wordCount} words · ${meta.charCount} chars · ${meta.detectedPipeline.label}",
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (meta.hasPotentialSecret) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, amber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Possible secret/key detected: it will be redacted from Jarvis voice context automatically.",
                        color = amber,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onDismiss)
                ) {
                    Box(modifier = Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("Cancel", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val canSend = promptText.trim().length >= 5
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (canSend) c.accent else c.accent.copy(alpha = 0.35f),
                    modifier = Modifier
                        .weight(1.4f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canSend) { onConfirmSend(promptText.trim()) }
                ) {
                    Box(modifier = Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("Confirm & Start Build", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Compact factual start-to-end recap card shown after a Master Prompt / Director run finishes.
 */
@Composable
fun JarvisRunRecapCard(
    ledger: JarvisBuildRunLedger,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val textColor = if (ledger.errorsSeen.isEmpty()) emerald else c.accent
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0A1638) else Color(0xFFF3F7FF),
        border = BorderStroke(1.dp, textColor.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Build Recap",
                    color = textColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Dismiss recap", size = 15.dp, tint = c.textMuted)
                }
            }
            Text(
                text = ledger.finalRecapText,
                color = c.textPrimary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}
