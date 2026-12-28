package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.codegram.android.pty.PromptQueueState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.flow.StateFlow

/**
 * Compact queued-prompt strip shown directly above the composer.
 * The queue StateFlow is collected ONLY inside this leaf composable so queue edits never
 * recompose the message list or the rest of the chat screen.
 */
@Composable
fun PromptQueueStrip(
    queueStateFlow: StateFlow<PromptQueueState>?,
    isGenerating: Boolean,
    isStopping: Boolean,
    onEditQueuedPrompt: (String) -> Unit,
    onRemoveQueuedPrompt: (String) -> Unit,
    onSendNextQueuedPrompt: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (queueStateFlow == null) return
    val queueState by queueStateFlow.collectAsState()
    val items = queueState.items
    if (items.isEmpty()) return
    val c = CodeGramThemeTokens.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 6.dp)
    ) {
        if (queueState.isPaused) {
            val canSendNext = !isGenerating && !isStopping
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Paused",
                    color = Color(0xFFF59E0B),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canSendNext) { onSendNextQueuedPrompt() },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_send_up,
                        contentDescription = "Send next",
                        size = 18.dp,
                        tint = if (canSendNext) c.accent else c.textMuted.copy(alpha = 0.45f)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (c.isDark) Color(0xFF0B1120) else c.chip,
            border = BorderStroke(1.dp, if (c.isDark) Color(0xFF1B2D63) else c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 132.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                items.forEachIndexed { index, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onEditQueuedPrompt(item.id) }
                            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (items.size > 1) {
                            Text(
                                text = "${index + 1}/${items.size}",
                                color = c.textMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                        Text(
                            text = item.previewLine(),
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onRemoveQueuedPrompt(item.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_close,
                                contentDescription = "Remove",
                                size = 14.dp,
                                tint = c.textMuted
                            )
                        }
                    }
                    if (index != items.lastIndex) {
                        Box(
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(c.border.copy(alpha = 0.45f))
                        )
                    }
                }
            }
        }
    }
}
