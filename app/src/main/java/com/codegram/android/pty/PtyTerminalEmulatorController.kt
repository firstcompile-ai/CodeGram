package com.codegram.android.pty

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TextStyle
import java.nio.charset.StandardCharsets

/**
 * Pure-data snapshot of a single visible row inside [PtyTerminalEmulatorController].
 * Safe to pass into Compose Canvas without holding emulator locks during draw.
 */
data class TerminalStyledRun(
    val text: String,
    val startCol: Int,
    val colSpan: Int,
    val fgArgb: Int,
    val bgArgb: Int,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strikethrough: Boolean,
    val dim: Boolean
)

data class TerminalScreenSnapshot(
    val cols: Int,
    val rows: Int,
    val activeTranscriptRows: Int,
    val scrollOffsetRows: Int,
    val cursorRow: Int,
    val cursorCol: Int,
    val cursorVisible: Boolean,
    val isAlternateBuffer: Boolean,
    val defaultBgArgb: Int,
    val defaultFgArgb: Int,
    val cursorArgb: Int,
    val lines: List<List<TerminalStyledRun>>
)

/**
 * Wraps the official Apache-2.0 Termux [TerminalEmulator] (VT100 / xterm-256color / truecolor /
 * alternate screen buffer / cursor movement / capped scrollback) without replacing [DirectPtySession].
 */
class PtyTerminalEmulatorController(
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val maxTranscriptRows: Int = DEFAULT_TRANSCRIPT_ROWS,
    private val onSendToPty: (String) -> Unit = {},
    private val onTitleChanged: (String) -> Unit = {}
) {
    private val lock = Any()
    private val bracketedPasteTracker = BracketedPasteModeTracker()
    private val termOutput = object : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {
            if (count > 0) {
                val reply = String(data, offset, count, StandardCharsets.UTF_8)
                onSendToPty(reply)
            }
        }

        override fun titleChanged(oldTitle: String?, newTitle: String?) {
            if (!newTitle.isNullOrBlank()) onTitleChanged(newTitle)
        }

        override fun onCopyTextToClipboard(text: String?) = Unit
        override fun onPasteTextFromClipboard() = Unit
        override fun onBell() = Unit
        override fun onColorsChanged() = Unit
    }

    private val emulator = TerminalEmulator(
        termOutput,
        initialCols.coerceIn(10, 300),
        initialRows.coerceIn(4, 200),
        10,
        20,
        maxTranscriptRows,
        null
    )

    val cols: Int get() = synchronized(lock) { emulator.mColumns }
    val rows: Int get() = synchronized(lock) { emulator.mRows }

    fun appendOutput(chunk: String) {
        if (chunk.isEmpty()) return
        val bytes = chunk.toByteArray(StandardCharsets.UTF_8)
        synchronized(lock) {
            bracketedPasteTracker.processOutput(chunk)
            emulator.append(bytes, bytes.size)
        }
    }

    fun resize(newCols: Int, newRows: Int): Boolean {
        val c = newCols.coerceIn(10, 300)
        val r = newRows.coerceIn(4, 200)
        synchronized(lock) {
            if (emulator.mColumns == c && emulator.mRows == r) return false
            emulator.resize(c, r, 10, 20)
            return true
        }
    }

    fun clear() {
        synchronized(lock) {
            bracketedPasteTracker.reset()
            emulator.reset()
            val seq = "\u001B[2J\u001B[3J\u001B[H".toByteArray(StandardCharsets.UTF_8)
            emulator.append(seq, seq.size)
            emulator.screen.clearTranscript()
        }
    }

    fun isBracketedPasteModeEnabled(): Boolean = synchronized(lock) {
        bracketedPasteTracker.isEnabled
    }

    /** Formats a clipboard paste respecting DECSET 2004 and sanitizing embedded end-paste markers. */
    fun formatPastePayload(text: String): String = synchronized(lock) {
        formatBracketedPastePayload(text, bracketedPasteTracker.isEnabled)
    }

    fun paste(text: String) {
        if (text.isEmpty()) return
        val payload = formatPastePayload(text)
        if (payload.isEmpty()) return
        chunkUtf8Strings(payload, MAX_PASTE_CHUNK_BYTES).forEach { chunk ->
            onSendToPty(chunk)
        }
    }

    fun isAlternateBufferActive(): Boolean = synchronized(lock) {
        emulator.isAlternateBufferActive
    }

    fun isMouseTrackingActive(): Boolean = synchronized(lock) {
        emulator.isMouseTrackingActive
    }

    fun isCursorKeysApplicationMode(): Boolean = synchronized(lock) {
        emulator.isCursorKeysApplicationMode
    }

    fun activeTranscriptRows(): Int = synchronized(lock) {
        emulator.screen.activeTranscriptRows
    }

    fun getCopyableText(): String = synchronized(lock) {
        emulator.screen.transcriptText.orEmpty()
    }

    /** Extracts exact text between two character-grid coordinates in the current viewport/scrollback. */
    fun getGridTextRange(
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int,
        scrollOffsetRows: Int
    ): String = synchronized(lock) {
        val screen = emulator.screen
        val totalCols = emulator.mColumns
        val totalRows = emulator.mRows
        val transcript = if (emulator.isAlternateBufferActive) 0 else screen.activeTranscriptRows
        val clampedScroll = scrollOffsetRows.coerceIn(0, transcript)

        val (r1Raw, c1Raw, r2Raw, c2Raw) = TerminalSelectionHelper.normalizeRange(
            startRow.coerceIn(0, totalRows - 1),
            startCol.coerceIn(0, totalCols - 1),
            endRow.coerceIn(0, totalRows - 1),
            endCol.coerceIn(0, totalCols - 1)
        )
        val r1 = r1Raw
        val c1 = c1Raw
        val r2 = r2Raw
        val c2 = c2Raw

        val sb = StringBuilder()
        for (row in r1..r2) {
            val externalRow = row - clampedScroll
            val internalRow = screen.externalToInternalRow(externalRow)
            val lineObj = screen.allocateFullLineIfNecessary(internalRow)
            val rawLine = String(lineObj.mText, 0, lineObj.spaceUsed)
            val isSoftWrapped = runCatching {
                screen.javaClass.getMethod("getLineWrap", Int::class.javaPrimitiveType)
                    .invoke(screen, internalRow) as? Boolean ?: false
            }.getOrDefault(false)
            val from = if (row == r1) c1.coerceAtMost(rawLine.length) else 0
            val to = if (row == r2) (c2 + 1).coerceAtMost(rawLine.length) else rawLine.length
            if (from < to) {
                val slice = rawLine.substring(from, to)
                sb.append(if (isSoftWrapped && row < r2) slice else slice.trimEnd())
            }
            if (row < r2 && !isSoftWrapped) sb.append('\n')
        }
        sb.toString()
    }

    fun getPlainVisibleText(): String = synchronized(lock) {
        val screen = emulator.screen
        val c = emulator.mColumns
        val r = emulator.mRows
        buildString {
            for (row in 0 until r) {
                val tr = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row))
                val line = String(tr.mText, 0, tr.spaceUsed).trimEnd()
                append(line)
                if (row < r - 1) append('\n')
            }
        }
    }

    fun snapshot(scrollOffsetRows: Int, isDark: Boolean): TerminalScreenSnapshot {
        val defaultFg = if (isDark) 0xFFE6EDF3.toInt() else 0xFF111827.toInt()
        val defaultBg = if (isDark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val cursorColor = if (isDark) 0xFF60A5FA.toInt() else 0xFF1D4ED8.toInt()
        val palette = synchronized(lock) { emulator.mColors.mCurrentColors.copyOf() }

        synchronized(lock) {
            val screen = emulator.screen
            val totalCols = emulator.mColumns
            val totalRows = emulator.mRows
            val alt = emulator.isAlternateBufferActive
            val transcript = if (alt) 0 else screen.activeTranscriptRows
            val clampedScroll = scrollOffsetRows.coerceIn(0, transcript)
            val lines = ArrayList<List<TerminalStyledRun>>(totalRows)

            for (screenRow in 0 until totalRows) {
                val externalRow = screenRow - clampedScroll
                val internalRow = screen.externalToInternalRow(externalRow)
                val tr = screen.allocateFullLineIfNecessary(internalRow)
                val chars = tr.mText
                val spaceUsed = tr.spaceUsed
                if (spaceUsed <= 0) {
                    lines.add(emptyList())
                    continue
                }
                val runs = mutableListOf<TerminalStyledRun>()
                var charIdx = 0
                var col = 0
                var runStartCol = 0
                var runFg = defaultFg
                var runBg = defaultBg
                var runEffect = 0
                val sb = StringBuilder()

                fun flushRun() {
                    if (sb.isNotEmpty()) {
                        val inv = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0
                        val fg = if (inv) runBg else runFg
                        val bg = if (inv) runFg else runBg
                        runs += TerminalStyledRun(
                            text = sb.toString(),
                            startCol = runStartCol,
                            colSpan = (col - runStartCol).coerceAtLeast(1),
                            fgArgb = fg,
                            bgArgb = bg,
                            bold = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0,
                            italic = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0,
                            underline = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0,
                            strikethrough = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0,
                            dim = (runEffect and TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0
                        )
                        sb.setLength(0)
                    }
                }

                while (charIdx < spaceUsed && col < totalCols) {
                    val cp = Character.codePointAt(chars, charIdx, spaceUsed)
                    val charCount = Character.charCount(cp)
                    val style = tr.getStyle(col)
                    val fgIdx = TextStyle.decodeForeColor(style)
                    val bgIdx = TextStyle.decodeBackColor(style)
                    val eff = TextStyle.decodeEffect(style)
                    val fg = resolveTermuxColor(fgIdx, palette, isDark, isFg = true)
                    val bg = resolveTermuxColor(bgIdx, palette, isDark, isFg = false)
                    val width = if (cp >= 0x1100 && isWideCodePoint(cp)) 2 else 1

                    if (sb.isNotEmpty() && (fg != runFg || bg != runBg || eff != runEffect)) {
                        flushRun()
                    }
                    if (sb.isEmpty()) {
                        runStartCol = col
                        runFg = fg
                        runBg = bg
                        runEffect = eff
                    }
                    sb.append(chars, charIdx, charCount)
                    charIdx += charCount
                    col += width
                }
                flushRun()
                lines.add(runs)
            }

            val cursorVisible = emulator.shouldCursorBeVisible() && clampedScroll == 0
            return TerminalScreenSnapshot(
                cols = totalCols,
                rows = totalRows,
                activeTranscriptRows = transcript,
                scrollOffsetRows = clampedScroll,
                cursorRow = emulator.cursorRow,
                cursorCol = emulator.cursorCol,
                cursorVisible = cursorVisible,
                isAlternateBuffer = alt,
                defaultBgArgb = defaultBg,
                defaultFgArgb = defaultFg,
                cursorArgb = cursorColor,
                lines = lines
            )
        }
    }

    companion object {
        const val DEFAULT_TRANSCRIPT_ROWS = TerminalKeyEncoder.MAX_TRANSCRIPT_ROWS
        const val MAX_PASTE_CHUNK_BYTES = 1024
        const val BRACKETED_PASTE_START = "\u001B[200~"
        const val BRACKETED_PASTE_END = "\u001B[201~"

        /**
         * Sanitizes embedded `\x1b[200~` / `\x1b[201~` (preventing paste-escape injection),
         * normalizes CRLF/LF -> CR (matching Termux), and wraps inside DECSET 2004 delimiters
         * only when bracketed paste mode is enabled.
         */
        fun formatBracketedPastePayload(rawText: String, bracketedPasteEnabled: Boolean): String {
            if (rawText.isEmpty()) return ""
            val sanitized = rawText
                .replace(BRACKETED_PASTE_END, "")
                .replace(BRACKETED_PASTE_START, "")
                .replace("\r\n", "\r")
                .replace("\n", "\r")
            return if (bracketedPasteEnabled) {
                "$BRACKETED_PASTE_START$sanitized$BRACKETED_PASTE_END"
            } else {
                sanitized
            }
        }

        /** Splits a UTF-8 string into chunks <= [maxChunkBytes] without breaking code points. */
        fun chunkUtf8Strings(payload: String, maxChunkBytes: Int = MAX_PASTE_CHUNK_BYTES): List<String> {
            if (payload.isEmpty()) return emptyList()
            val limit = maxChunkBytes.coerceAtLeast(16)
            val result = mutableListOf<String>()
            val sb = StringBuilder()
            var curBytes = 0
            var idx = 0
            while (idx < payload.length) {
                val cp = payload.codePointAt(idx)
                val charCount = Character.charCount(cp)
                val cpBytes = when {
                    cp <= 0x7F -> 1
                    cp <= 0x7FF -> 2
                    cp <= 0xFFFF -> 3
                    else -> 4
                }
                if (sb.isNotEmpty() && curBytes + cpBytes > limit) {
                    result += sb.toString()
                    sb.setLength(0)
                    curBytes = 0
                }
                sb.append(payload, idx, idx + charCount)
                curBytes += cpBytes
                idx += charCount
            }
            if (sb.isNotEmpty()) result += sb.toString()
            return result
        }

        /** Resolves Termux indexed (0..258) or 24-bit ARGB (0xFF000000 mask) colors safely for Dark & Light mode. */
        fun resolveTermuxColor(
            colorCode: Int,
            palette: IntArray?,
            isDark: Boolean,
            isFg: Boolean
        ): Int {
            val defaultFg = if (isDark) 0xFFE6EDF3.toInt() else 0xFF111827.toInt()
            val defaultBg = if (isDark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            val cursorCol = if (isDark) 0xFF60A5FA.toInt() else 0xFF1D4ED8.toInt()
            // 24-bit truecolor encoded by Termux has high byte 0xFF000000 set.
            if ((colorCode and 0xFF000000.toInt()) == 0xFF000000.toInt()) {
                return colorCode
            }
            return when (colorCode) {
                TextStyle.COLOR_INDEX_FOREGROUND -> defaultFg
                TextStyle.COLOR_INDEX_BACKGROUND -> defaultBg
                TextStyle.COLOR_INDEX_CURSOR -> cursorCol
                in 0..15 -> if (isDark) {
                    DARK_ANSI_16[colorCode]
                } else {
                    LIGHT_ANSI_16[colorCode]
                }
                in 16..255 -> if (palette != null && colorCode < palette.size && palette[colorCode] != 0) {
                    palette[colorCode] or 0xFF000000.toInt()
                } else {
                    xterm256ToArgb(colorCode)
                }
                else -> if (isFg) defaultFg else defaultBg
            }
        }

        private fun xterm256ToArgb(index: Int): Int {
            if (index in 16..231) {
                val n = index - 16
                val r = (n / 36) * 51
                val g = ((n % 36) / 6) * 51
                val b = (n % 6) * 51
                return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val v = (8 + (index - 232) * 10).coerceIn(0, 255)
            return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

        internal fun isWideCodePoint(cp: Int): Boolean {
            return (cp in 0x1100..0x115F) ||
                (cp in 0x2E80..0xA4CF) ||
                (cp in 0xAC00..0xD7A3) ||
                (cp in 0xF900..0xFAFF) ||
                (cp in 0xFE10..0xFE19) ||
                (cp in 0xFE30..0xFE6F) ||
                (cp in 0xFF00..0xFF60) ||
                (cp in 0xFFE0..0xFFE6)
        }

        private val DARK_ANSI_16 = intArrayOf(
            0xFF1F2430.toInt(), 0xFFF28B82.toInt(), 0xFF4ADE80.toInt(), 0xFFFDD663.toInt(),
            0xFF60A5FA.toInt(), 0xFFC084FC.toInt(), 0xFF47D1F5.toInt(), 0xFFE8EAED.toInt(),
            0xFF6B7280.toInt(), 0xFFF87171.toInt(), 0xFF34D399.toInt(), 0xFFFBBF24.toInt(),
            0xFF93C5FD.toInt(), 0xFFE879F9.toInt(), 0xFF22D3EE.toInt(), 0xFFFFFFFF.toInt()
        )

        private val LIGHT_ANSI_16 = intArrayOf(
            0xFF1F2937.toInt(), 0xFFDC2626.toInt(), 0xFF15803D.toInt(), 0xFFB45309.toInt(),
            0xFF1D4ED8.toInt(), 0xFF7E22CE.toInt(), 0xFF0E7490.toInt(), 0xFF4B5563.toInt(),
            0xFF6B7280.toInt(), 0xFFB91C1C.toInt(), 0xFF16A34A.toInt(), 0xFFD97706.toInt(),
            0xFF2563EB.toInt(), 0xFF9333EA.toInt(), 0xFF0891B2.toInt(), 0xFF111827.toInt()
        )
    }
}

/**
 * Stateful DECSET 2004 tracker supporting split chunk boundaries, combined CSI private
 * mode lists (`\x1b[?1;2004h`), disable (`\x1b[?2004l`), and full reset RIS (`\x1bc`).
 */
class BracketedPasteModeTracker {
    @Volatile
    var isEnabled: Boolean = false
        private set

    private val pending = StringBuilder()

    private val eventRegex = Regex("\\u001B(?:\\[\\?([0-9;]+)([hl])|c)")

    fun reset() {
        isEnabled = false
        pending.setLength(0)
    }

    fun processOutput(chunk: String) {
        if (chunk.isEmpty()) return
        val combined = if (pending.isNotEmpty()) {
            val s = pending.toString() + chunk
            pending.setLength(0)
            s
        } else chunk

        for (m in eventRegex.findAll(combined)) {
            val raw = m.value
            if (raw == "\u001Bc") {
                isEnabled = false
            } else {
                val params = m.groupValues[1].split(';')
                val action = m.groupValues[2]
                if ("2004" in params) {
                    isEnabled = (action == "h")
                }
            }
        }

        // Preserve incomplete trailing ESC sequence across PTY read chunks.
        val lastEsc = combined.lastIndexOf('\u001B')
        if (lastEsc >= 0 && combined.length - lastEsc <= 32) {
            val tail = combined.substring(lastEsc)
            if (tail == "\u001B" || tail.startsWith("\u001B[") && tail.none { it in 'A'..'Z' || it in 'a'..'z' }) {
                pending.append(tail)
            }
        }
    }
}
