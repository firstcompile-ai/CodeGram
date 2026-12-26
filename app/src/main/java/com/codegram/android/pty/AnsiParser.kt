package com.codegram.android.pty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

/**
 * Lightweight real ANSI SGR + CSI escape parser for the interactive Linux PTY terminal.
 * Strips cursor/OSC control sequences cleanly and applies real 16-color / 256-color SGR styles.
 */
object AnsiParser {
    private val oscRegex = Regex("\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)")
    private val csiRegex = Regex("\u001B\\[([0-9;?]*)([A-Za-z])")

    private val darkPalette = mapOf(
        30 to Color(0xFF3C4043),
        31 to Color(0xFFF28B82),
        32 to Color(0xFF4ADE80),
        33 to Color(0xFFFDD663),
        34 to Color(0xFF60A5FA),
        35 to Color(0xFFC084FC),
        36 to Color(0xFF47D1F5),
        37 to Color(0xFFE8EAED),
        90 to Color(0xFF9AA0A6),
        91 to Color(0xFFF87171),
        92 to Color(0xFF34D399),
        93 to Color(0xFFFBBF24),
        94 to Color(0xFF60A5FA),
        95 to Color(0xFFE879F9),
        96 to Color(0xFF22D3EE),
        97 to Color(0xFFFFFFFF)
    )

    private val lightPalette = mapOf(
        30 to Color(0xFF1F1F1F),
        31 to Color(0xFFD93025),
        32 to Color(0xFF1E8E3E),
        33 to Color(0xFFB06000),
        34 to Color(0xFF1A73E8),
        35 to Color(0xFF9334E6),
        36 to Color(0xFF007B83),
        37 to Color(0xFF5F6368),
        90 to Color(0xFF5F6368),
        91 to Color(0xFFC5221F),
        92 to Color(0xFF137333),
        93 to Color(0xFFEA8600),
        94 to Color(0xFF1967D2),
        95 to Color(0xFF8430CE),
        96 to Color(0xFF007B83),
        97 to Color(0xFF1F1F1F)
    )

    fun parse(raw: String, isDark: Boolean): AnnotatedString {
        val defaultColor = if (isDark) Color(0xFFE8EAED) else Color(0xFF1F1F1F)
        val palette = if (isDark) darkPalette else lightPalette

        // Normalize CR/LF and remove OSC window title escapes
        val cleaned = raw
            .replace("\r\n", "\n")
            .replace("\r", "")
            .replace(oscRegex, "")

        var currentColor = defaultColor
        var isBold = false
        var cursor = 0

        return buildAnnotatedString {
            for (match in csiRegex.findAll(cleaned)) {
                val start = match.range.first
                if (start > cursor) {
                    val segment = cleaned.substring(cursor, start)
                    val spanStart = length
                    append(segment)
                    addStyle(
                        SpanStyle(
                            color = currentColor,
                            fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        spanStart,
                        length
                    )
                }
                val command = match.groupValues[2]
                if (command == "m") {
                    val params = match.groupValues[1]
                    if (params.isEmpty()) {
                        currentColor = defaultColor
                        isBold = false
                    } else {
                        val codes = params.split(";").mapNotNull { it.toIntOrNull() }
                        var i = 0
                        while (i < codes.size) {
                            when (val c = codes[i]) {
                                0 -> {
                                    currentColor = defaultColor
                                    isBold = false
                                }
                                1 -> isBold = true
                                22 -> isBold = false
                                39 -> currentColor = defaultColor
                                in 30..37, in 90..97 -> currentColor = palette[c] ?: defaultColor
                                38 -> {
                                    if (i + 2 < codes.size && codes[i + 1] == 5) {
                                        currentColor = xterm256Color(codes[i + 2], defaultColor)
                                        i += 2
                                    } else if (i + 4 < codes.size && codes[i + 1] == 2) {
                                        currentColor = Color(codes[i + 2], codes[i + 3], codes[i + 4])
                                        i += 4
                                    }
                                }
                            }
                            i++
                        }
                    }
                }
                cursor = match.range.last + 1
            }
            if (cursor < cleaned.length) {
                val tail = cleaned.substring(cursor)
                val spanStart = length
                append(tail)
                addStyle(
                    SpanStyle(
                        color = currentColor,
                        fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    spanStart,
                    length
                )
            }
        }
    }

    fun stripAnsi(raw: String): String {
        return raw.replace(oscRegex, "").replace(csiRegex, "")
    }

    private fun xterm256Color(index: Int, fallback: Color): Color {
        return when (index) {
            in 0..7 -> darkPalette[30 + index] ?: fallback
            in 8..15 -> darkPalette[90 + (index - 8)] ?: fallback
            in 16..231 -> {
                val n = index - 16
                val r = (n / 36) * 51
                val g = ((n % 36) / 6) * 51
                val b = (n % 6) * 51
                Color(r, g, b)
            }
            in 232..255 -> {
                val v = 8 + (index - 232) * 10
                Color(v, v, v)
            }
            else -> fallback
        }
    }
}
