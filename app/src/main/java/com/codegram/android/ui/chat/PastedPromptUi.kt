package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.PastedPromptBlock
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Compact staged pasted-prompt CardView rendered inside the composer LazyRow
 * alongside image/file attachment thumbnails.
 */
@Composable
fun PastedPromptComposerCard(
    block: PastedPromptBlock,
    onPreview: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val cardBg = if (c.isDark) Color(0xFF121827) else c.card
    val borderColor = if (c.isDark) Color(0xFF2B3650) else c.borderStrong
    val pillBg = if (c.isDark) c.accent.copy(alpha = 0.16f) else c.accent.copy(alpha = 0.12f)

    Box(modifier = modifier.size(width = 156.dp, height = 82.dp)) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = cardBg,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .fillMaxSize()
                .pressScaleAnimation(pressedScale = 0.97f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onPreview)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 24.dp, top = 8.dp, bottom = 7.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = block.previewSnippet(maxLines = 3),
                    color = c.textMuted,
                    fontSize = 10.5.sp,
                    lineHeight = 13.5.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = pillBg
                ) {
                    Text(
                        text = block.badgeLabel(),
                        color = c.accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(if (c.isDark) Color.Black.copy(alpha = 0.72f) else Color(0xFF0F172A).copy(alpha = 0.72f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_close,
                contentDescription = "Remove pasted prompt",
                size = 12.dp,
                tint = Color.White
            )
        }
    }
}

/**
 * Compact read-only pasted-prompt CardView rendered inside sent user bubbles in Chat/Task history.
 */
@Composable
fun PastedPromptSentCard(
    block: PastedPromptBlock,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val cardBg = if (c.isDark) Color(0xFF141C30) else c.userBubble
    val borderColor = if (c.isDark) Color(0xFF2B3856) else c.borderStrong
    val pillBg = if (c.isDark) c.accent.copy(alpha = 0.16f) else c.accent.copy(alpha = 0.12f)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .widthIn(max = 260.dp)
            .pressScaleAnimation(pressedScale = 0.98f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onPreview)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = block.previewSnippet(maxLines = 2),
                color = c.textPrimary.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = pillBg
                ) {
                    Text(
                        text = block.badgeLabel(),
                        color = c.accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = "Tap to view",
                    color = c.textMuted,
                    fontSize = 10.sp
                )
            }
        }
    }
}

/**
 * Clean Read-Only Full-Text Preview ModalBottomSheet for any PastedPromptBlock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PastedPromptPreviewSheet(
    block: PastedPromptBlock,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF0C101A) else Color.White,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 18.dp, tint = c.accent)
                    Column {
                        Text(
                            text = "Pasted Prompt",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${block.lineCount} ${if (block.lineCount == 1) "line" else "lines"} \u00b7 ${block.charCount} chars",
                            color = c.textMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (c.isDark) Color(0xFF171E2E) else c.chip)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 17.dp, tint = c.textPrimary)
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (c.isDark) Color(0xFF070A12) else Color(0xFFF6F8FC),
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 460.dp)
            ) {
                Text(
                    text = block.content,
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
