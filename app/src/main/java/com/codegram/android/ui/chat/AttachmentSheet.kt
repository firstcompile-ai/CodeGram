package com.codegram.android.ui.chat

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Premium OLED CardView ModalBottomSheet triggered by the composer "+" button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentCardSheet(
    activeFolderName: String,
    onAttachImage: () -> Unit,
    onAttachFile: () -> Unit,
    onSelectFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetBg = if (c.isDark) Color(0xFF11131A) else Color(0xFFFFFFFF)
    val sheetBorder = if (c.isDark) Color(0xFF1F2636) else c.border
    val cardBg = if (c.isDark) Color(0xFF161820) else Color(0xFFF6F8FA)
    val cardBorder = if (c.isDark) Color(0xFF232B3E) else c.border

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 10.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (c.isDark) Color(0xFF2E374C) else c.borderStrong)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Add to message",
                color = c.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AttachmentTileCard(
                    iconRes = R.drawable.ic_image_attach,
                    title = "Photo / Screenshot",
                    subtitle = "Attach UI bugs or screenshots",
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    sheetBorder = sheetBorder,
                    onClick = {
                        onDismiss()
                        onAttachImage()
                    },
                    modifier = Modifier.weight(1f)
                )
                AttachmentTileCard(
                    iconRes = R.drawable.ic_file_code,
                    title = "Attach File",
                    subtitle = "Logs, JSON, code, or docs",
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    sheetBorder = sheetBorder,
                    onClick = {
                        onDismiss()
                        onAttachFile()
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Full-width Project Folder card showing active workspace folder
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cardBg,
                border = BorderStroke(1.dp, cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScaleAnimation(pressedScale = 0.975f)
                    .clickable {
                        onDismiss()
                        onSelectFolder()
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_folder,
                            contentDescription = null,
                            size = 21.dp,
                            tint = c.accent
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Project Folder",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Active: $activeFolderName",
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_chevron_right,
                        contentDescription = null,
                        size = 18.dp,
                        tint = c.textMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentTileCard(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    cardBg: Color,
    cardBorder: Color,
    sheetBorder: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .pressScaleAnimation(pressedScale = 0.96f)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    resId = iconRes,
                    contentDescription = null,
                    size = 21.dp,
                    tint = c.accent
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    color = c.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
