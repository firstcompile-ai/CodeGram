package com.codegram.android.ui.terminal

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.pty.AnsiParser
import com.codegram.android.ui.components.ChatTerminalTogglePill
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Exact 1:1 Full Interactive Linux PTY Terminal matching screen-09.png.
 */
@Composable
fun FullTerminalScreen(
    output: String,
    ctrlActive: Boolean,
    altActive: Boolean,
    onBack: () -> Unit,
    onSwitchToChat: () -> Unit,
    onNewSession: () -> Unit,
    onClear: () -> Unit,
    onSendInput: (String) -> Unit,
    onExtraKey: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val scrollState = rememberScrollState()
    var commandLine by remember { mutableStateOf("") }

    val rendered = remember(output, c.isDark) {
        AnsiParser.parse(output, c.isDark)
    }

    LaunchedEffect(output.length) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    AmbientGlowBackground(terminalSurface = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar matching screen-09.png
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_back,
                        contentDescription = "Back",
                        size = 22.dp,
                        tint = c.textPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Linux Terminal",
                    color = c.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.borderStrong)
                ) {
                    Text(
                        text = "bash · arm64",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onNewSession) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_plus,
                        contentDescription = "New terminal session",
                        size = 22.dp,
                        tint = c.textPrimary
                    )
                }
                IconButton(onClick = onClear) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_clear_eraser,
                        contentDescription = "Clear terminal",
                        size = 21.dp,
                        tint = c.textPrimary
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )

            // ANSI-rendered PTY scrollback
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = rendered,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (output.isNotEmpty() && !output.endsWith("\n")) {
                        Box(
                            modifier = Modifier
                                .padding(start = 2.dp, bottom = 2.dp)
                                .size(width = 8.dp, height = 16.dp)
                                .background(c.accent)
                        )
                    }
                }
            }

            // Direct keyboard input line sent verbatim to live PTY stdin
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .background(c.card.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$",
                    color = c.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (commandLine.isEmpty()) {
                        Text(
                            text = "Type command or input...",
                            color = c.textMuted.copy(alpha = 0.7f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = commandLine,
                        onValueChange = { commandLine = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.5.sp
                        ),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            onSendInput(commandLine + "\r")
                            commandLine = ""
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = "RET",
                    color = c.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            onSendInput(commandLine + "\r")
                            commandLine = ""
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Centered Chat | Terminal toggle pill (Terminal active)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                ChatTerminalTogglePill(
                    isTerminalActive = true,
                    onSelectChat = onSwitchToChat,
                    onSelectTerminal = {}
                )
            }

            // Extra-Keys Bar matching screen-09.png
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.75f))
            )
            val keys = listOf(
                "ESC" to "ESC",
                "TAB" to "TAB",
                "CTRL" to "CTRL",
                "ALT" to "ALT",
                "UP" to "\u2191",
                "DOWN" to "\u2193",
                "LEFT" to "\u2190",
                "RIGHT" to "\u2192",
                "|" to "|",
                "/" to "/"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.drawerBg)
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                keys.forEach { (id, label) ->
                    val highlighted = (id == "CTRL" && ctrlActive) || (id == "ALT" && altActive)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (highlighted) c.ctaFill else c.drawerBg)
                            .clickable { onExtraKey(id) }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (highlighted) c.textPrimary else c.textPrimary.copy(alpha = 0.88f),
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
