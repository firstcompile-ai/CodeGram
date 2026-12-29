package com.codegram.android.pty

import android.view.KeyEvent
import java.util.Base64

enum class TerminalModifierState {
    OFF,
    ARMED,
    LOCKED;

    val isActive: Boolean get() = this != OFF

    fun nextOnSingleTap(): TerminalModifierState = when (this) {
        OFF -> ARMED
        ARMED -> OFF
        LOCKED -> OFF
    }

    fun nextOnDoubleTap(): TerminalModifierState = when (this) {
        LOCKED -> OFF
        OFF, ARMED -> LOCKED
    }

    fun consumeAfterKey(): TerminalModifierState = when (this) {
        ARMED -> OFF
        LOCKED -> LOCKED
        OFF -> OFF
    }
}

data class ExtraKeySpec(
    val id: String,
    val label: String = "",
    val isArrow: Boolean = false
)

/**
 * Pure, JUnit-testable encoder for direct-typing PTY keyboard input, sticky/lockable
 * CTRL/ALT modifiers, 2-row swipeable Termux Extra-Keys pages, font-size clamping,
 * live grid sizing, and OSC 52 / open-url IPC interception (zero localhost HTTP ports).
 */
object TerminalKeyEncoder {
    const val MIN_FONT_SIZE_SP = 6f
    const val MAX_FONT_SIZE_SP = 26f
    const val MAX_TRANSCRIPT_ROWS = 10_000

    val EXTRA_KEYS_PAGE_1: List<List<ExtraKeySpec>> = listOf(
        listOf(
            ExtraKeySpec("ESC", "ESC"),
            ExtraKeySpec("MENU_DRAWER", "MENU"),
            ExtraKeySpec("SCROLL_TOGGLE", "SCROLL"),
            ExtraKeySpec("HOME", "HOME"),
            ExtraKeySpec("UP", "UP", isArrow = true),
            ExtraKeySpec("END", "END"),
            ExtraKeySpec("PGUP", "PGUP")
        ),
        listOf(
            ExtraKeySpec("TAB", "TAB"),
            ExtraKeySpec("CTRL", "CTRL"),
            ExtraKeySpec("ALT", "ALT"),
            ExtraKeySpec("LEFT", "LEFT", isArrow = true),
            ExtraKeySpec("DOWN", "DOWN", isArrow = true),
            ExtraKeySpec("RIGHT", "RIGHT", isArrow = true),
            ExtraKeySpec("PGDN", "PGDN")
        )
    )

    val EXTRA_KEYS_PAGE_2: List<List<ExtraKeySpec>> = listOf(
        listOf(
            ExtraKeySpec("/", "/"),
            ExtraKeySpec("-", "-"),
            ExtraKeySpec("|", "|"),
            ExtraKeySpec("~", "~"),
            ExtraKeySpec("_", "_"),
            ExtraKeySpec("\\", "\\"),
            ExtraKeySpec(":", ":")
        ),
        listOf(
            ExtraKeySpec("\"", "\""),
            ExtraKeySpec("'", "'"),
            ExtraKeySpec("(", "("),
            ExtraKeySpec(")", ")"),
            ExtraKeySpec("[", "["),
            ExtraKeySpec("]", "]"),
            ExtraKeySpec("=", "=")
        )
    )

    val EXTRA_KEY_PAGES: List<List<List<ExtraKeySpec>>> = listOf(
        EXTRA_KEYS_PAGE_1,
        EXTRA_KEYS_PAGE_2
    )

    fun clampFontSizeSp(sizeSp: Float): Float =
        sizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    fun computeGridSize(
        widthPx: Int,
        heightPx: Int,
        padHPx: Float,
        padVPx: Float,
        cellWidthPx: Float,
        cellHeightPx: Float
    ): Pair<Int, Int> {
        val safeW = cellWidthPx.coerceAtLeast(4f)
        val safeH = cellHeightPx.coerceAtLeast(8f)
        val cols = ((widthPx - padHPx * 2f) / safeW).toInt().coerceIn(20, 260)
        val rows = ((heightPx - padVPx * 2f) / safeH).toInt().coerceIn(6, 160)
        return cols to rows
    }

    /** Encodes direct typed text or IME commitText applying sticky/locked CTRL and ALT. */
    fun encodeTextInput(
        rawText: String,
        ctrlState: TerminalModifierState,
        altState: TerminalModifierState
    ): String {
        if (rawText.isEmpty()) return ""
        if (rawText.length == 1) {
            val ch = rawText[0]
            var encoded = when {
                ctrlState.isActive -> encodeCtrlChar(ch)
                ch == '\n' -> "\r"
                else -> ch.toString()
            }
            if (altState.isActive && encoded.isNotEmpty()) {
                encoded = "\u001B$encoded"
            }
            return encoded
        }
        val normalized = rawText.replace("\r\n", "\r").replace("\n", "\r")
        return when {
            ctrlState.isActive -> {
                val first = encodeCtrlChar(normalized[0])
                val rest = normalized.substring(1)
                (if (altState.isActive) "\u001B$first" else first) + rest
            }
            altState.isActive -> "\u001B$normalized"
            else -> normalized
        }
    }

    fun encodeCtrlChar(ch: Char): String = when (ch) {
        in 'a'..'z' -> ((ch - 'a' + 1).toChar()).toString()
        in 'A'..'Z' -> ((ch - 'A' + 1).toChar()).toString()
        ' ', '2', '@' -> "\u0000"
        '[', '3' -> "\u001B"
        '\\', '4' -> "\u001C"
        ']', '5' -> "\u001D"
        '^', '6' -> "\u001E"
        '_', '7', '/' -> "\u001F"
        '?' -> "\u007F"
        else -> ch.toString()
    }

    /** Encodes an Extra-Key button ID into the exact VT100/xterm escape sequence. */
    fun encodeExtraKey(keyId: String, appCursor: Boolean): String? = when (keyId) {
        "ESC" -> "\u001B"
        "TAB" -> "\t"
        "UP" -> if (appCursor) "\u001BOA" else "\u001B[A"
        "DOWN" -> if (appCursor) "\u001BOB" else "\u001B[B"
        "RIGHT" -> if (appCursor) "\u001BOC" else "\u001B[C"
        "LEFT" -> if (appCursor) "\u001BOD" else "\u001B[D"
        "HOME" -> if (appCursor) "\u001BOH" else "\u001B[H"
        "END" -> if (appCursor) "\u001BOF" else "\u001B[F"
        "PGUP" -> "\u001B[5~"
        "PGDN" -> "\u001B[6~"
        "^C" -> "\u0003"
        "^D" -> "\u0004"
        "CTRL", "ALT" -> null
        else -> keyId
    }

    /** Encodes Android hardware/IME KeyEvent into VT100 bytes. */
    fun encodeKeyEvent(
        keyCode: Int,
        event: KeyEvent,
        appCursor: Boolean,
        ctrlState: TerminalModifierState,
        altState: TerminalModifierState
    ): String? {
        val effCtrl = ctrlState.isActive || event.isCtrlPressed
        val effAlt = altState.isActive || event.isAltPressed
        return when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (effAlt) "\u001B\r" else "\r"
            KeyEvent.KEYCODE_DEL -> if (effAlt) "\u001B\u007F" else "\u007F"
            KeyEvent.KEYCODE_FORWARD_DEL -> "\u001B[3~"
            KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) "\u001B[Z" else "\t"
            KeyEvent.KEYCODE_ESCAPE -> "\u001B"
            KeyEvent.KEYCODE_DPAD_UP -> if (appCursor) "\u001BOA" else "\u001B[A"
            KeyEvent.KEYCODE_DPAD_DOWN -> if (appCursor) "\u001BOB" else "\u001B[B"
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (appCursor) "\u001BOC" else "\u001B[C"
            KeyEvent.KEYCODE_DPAD_LEFT -> if (appCursor) "\u001BOD" else "\u001B[D"
            KeyEvent.KEYCODE_MOVE_HOME -> if (appCursor) "\u001BOH" else "\u001B[H"
            KeyEvent.KEYCODE_MOVE_END -> if (appCursor) "\u001BOF" else "\u001B[F"
            KeyEvent.KEYCODE_PAGE_UP -> "\u001B[5~"
            KeyEvent.KEYCODE_PAGE_DOWN -> "\u001B[6~"
            KeyEvent.KEYCODE_INSERT -> "\u001B[2~"
            KeyEvent.KEYCODE_F1 -> "\u001BOP"
            KeyEvent.KEYCODE_F2 -> "\u001BOQ"
            KeyEvent.KEYCODE_F3 -> "\u001BOR"
            KeyEvent.KEYCODE_F4 -> "\u001BOS"
            KeyEvent.KEYCODE_SPACE -> if (effCtrl) "\u0000" else if (effAlt) "\u001B " else " "
            else -> {
                val uni = event.unicodeChar
                if (uni == 0) return null
                val ch = uni.toChar()
                encodeTextInput(
                    ch.toString(),
                    if (effCtrl) TerminalModifierState.ARMED else TerminalModifierState.OFF,
                    if (effAlt) TerminalModifierState.ARMED else TerminalModifierState.OFF
                )
            }
        }
    }

    /** Formats an SGR 1006 mouse wheel escape sequence for TUIs (htop/vim/tmux/less). */
    fun encodeSgrMouseWheel(up: Boolean, col1Based: Int, row1Based: Int): String {
        val btn = if (up) 64 else 65
        val c = col1Based.coerceAtLeast(1)
        val r = row1Based.coerceAtLeast(1)
        return "\u001B[<$btn;$c;${r}M"
    }

    /** Formats OSC 52 reply sent back into PTY stdin for `termux-clipboard-get`. */
    fun encodeOsc52ReplyLine(clipboardText: String): String {
        val b64 = Base64.getEncoder().encodeToString(clipboardText.toByteArray(Charsets.UTF_8))
        return "$b64\n"
    }
}

/**
 * Authentic Termux 1-step progressive pinch-zoom accumulator + gesture cooldown guard.
 * Eliminates jerky overshoot jumps and prevents lifting 2 fingers from dismissing Gboard.
 */
class TermuxPinchZoomAccumulator(
    val minFontSizeSp: Float = TerminalKeyEncoder.MIN_FONT_SIZE_SP,
    val maxFontSizeSp: Float = TerminalKeyEncoder.MAX_FONT_SIZE_SP,
    val stepSp: Float = 1f,
    val zoomInThreshold: Float = 1.07f,
    val zoomOutThreshold: Float = 0.93f,
    val cooldownMs: Long = 120L
) {
    var scaleFactorAccumulator: Float = 1.0f
        private set
    var isScaling: Boolean = false
        private set
    var multiTouchActive: Boolean = false
        private set
    private var cooldownUntilMs: Long = 0L

    fun onScaleBegin() {
        isScaling = true
        scaleFactorAccumulator = 1.0f
    }

    /**
     * Multiplies [detectorScaleFactor] into the accumulator and steps by AT MOST 1 unit
     * when crossing 1.07f (zoom in) or 0.93f (zoom out), then resets accumulator to 1.0f.
     * Returns the new clamped font size in sp if it changed, or null otherwise.
     */
    fun onScale(currentFontSizeSp: Float, detectorScaleFactor: Float): Float? {
        if (!detectorScaleFactor.isFinite() || detectorScaleFactor <= 0f) return null
        scaleFactorAccumulator *= detectorScaleFactor
        val nextRaw = when {
            scaleFactorAccumulator >= zoomInThreshold -> {
                scaleFactorAccumulator = 1.0f
                currentFontSizeSp + stepSp
            }
            scaleFactorAccumulator <= zoomOutThreshold -> {
                scaleFactorAccumulator = 1.0f
                currentFontSizeSp - stepSp
            }
            else -> return null
        }
        val clamped = nextRaw.coerceIn(minFontSizeSp, maxFontSizeSp)
        return if (clamped != currentFontSizeSp) clamped else null
    }

    fun onScaleEnd(nowMs: Long) {
        isScaling = false
        scaleFactorAccumulator = 1.0f
        cooldownUntilMs = nowMs + cooldownMs
    }

    fun onPointerCountChanged(pointerCount: Int, allPointersLifted: Boolean, nowMs: Long) {
        if (pointerCount >= 2) {
            multiTouchActive = true
        } else if (allPointersLifted) {
            if (multiTouchActive || isScaling) {
                cooldownUntilMs = nowMs + cooldownMs
            }
            multiTouchActive = false
        }
    }

    fun shouldSuppressSingleFingerGestures(nowMs: Long, pointerCount: Int = 1): Boolean {
        return isScaling || multiTouchActive || pointerCount >= 2 || nowMs < cooldownUntilMs
    }
}

/**
 * Pure JUnit-testable helpers for Termux-grade multi-line text selection:
 *  - Auto-swap range normalization when dragging start handle past end handle
 *  - Word/token boundary expansion on long-press
 *  - Real http/https URL extraction for "Select URL"
 *  - Non-overlapping floating bar Y positioning (above selection, or below at top edge)
 */
object TerminalSelectionHelper {
    private val URL_REGEX = Regex("https?://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+")

    fun normalizeRange(startRow: Int, startCol: Int, endRow: Int, endCol: Int): IntArray {
        var r1 = startRow
        var c1 = startCol
        var r2 = endRow
        var c2 = endCol
        if (r1 > r2 || (r1 == r2 && c1 > c2)) {
            val tr = r1; val tc = c1
            r1 = r2; c1 = c2; r2 = tr; c2 = tc
        }
        return intArrayOf(r1, c1, r2, c2)
    }

    /** Expands left & right around [col] to whitespace boundaries to select the exact word/token. */
    fun findWordBounds(rowText: String, col: Int): Pair<Int, Int> {
        if (rowText.isEmpty()) return 0 to 0
        val maxIdx = rowText.lastIndex
        val safeCol = col.coerceIn(0, maxIdx)
        if (rowText[safeCol].isWhitespace()) {
            // If user tapped whitespace, try nearest non-whitespace char within 2 cols; else select cell
            val near = listOf(safeCol - 1, safeCol + 1, safeCol - 2, safeCol + 2)
                .firstOrNull { it in 0..maxIdx && !rowText[it].isWhitespace() }
                ?: return safeCol to safeCol
            return findWordBounds(rowText, near)
        }
        var start = safeCol
        while (start > 0 && !rowText[start - 1].isWhitespace()) start--
        var end = safeCol
        while (end < maxIdx && !rowText[end + 1].isWhitespace()) end++
        return start to end
    }

    fun extractUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '>', '\'', '"') }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .toList()
    }

    fun computeFloatingBarOffsetYPx(
        selTopY: Float,
        selBottomY: Float,
        barHeightPx: Float,
        viewHeightPx: Float,
        gapPx: Float = 16f,
        handleBottomMarginPx: Float = 44f
    ): Float {
        val aboveY = selTopY - barHeightPx - gapPx
        return if (aboveY >= gapPx) {
            aboveY
        } else {
            (selBottomY + handleBottomMarginPx + gapPx)
                .coerceAtMost((viewHeightPx - barHeightPx - gapPx).coerceAtLeast(gapPx))
        }
    }
}

/**
 * Pure JUnit-testable Gboard / Android IME bridge handler used by NativeTermuxView's
 * BaseInputConnection. Ensures EVERY typing path (commitText, setComposingText,
 * finishComposingText, deleteSurroundingText, performEditorAction, and sendKeyEvent)
 * streams characters immediately to live PTY stdin in exact order.
 */
class TerminalImeHandler(
    private val onSendText: (String) -> Unit,
    private val onSendPaste: (String) -> Unit,
    private val onSendRawKey: (String) -> Unit
) {
    private var lastComposing: String = ""

    fun handleCommitText(raw: CharSequence?): Boolean {
        val s = raw?.toString().orEmpty()
        if (s.isEmpty()) return true
        // If keyboard commits a word that was previously composing, send only the uncommitted tail
        val delta = if (lastComposing.isNotEmpty() && s.startsWith(lastComposing)) {
            s.substring(lastComposing.length)
        } else if (lastComposing.isNotEmpty() && s == lastComposing) {
            ""
        } else if (lastComposing.isNotEmpty()) {
            val common = commonPrefixLength(lastComposing, s)
            val deletes = lastComposing.length - common
            if (deletes > 0) onSendRawKey("\u007F".repeat(deletes))
            s.substring(common)
        } else {
            s
        }
        lastComposing = ""
        if (delta.isNotEmpty()) {
            if (delta.length > 1 && (delta.contains('\n') || delta.contains('\r'))) {
                onSendPaste(delta)
            } else {
                onSendText(delta)
            }
        }
        return true
    }

    fun handleSetComposingText(raw: CharSequence?): Boolean {
        val s = raw?.toString().orEmpty()
        if (s == lastComposing) return true
        val common = commonPrefixLength(lastComposing, s)
        val deletes = lastComposing.length - common
        if (deletes > 0) {
            onSendRawKey("\u007F".repeat(deletes))
        }
        val added = s.substring(common)
        if (added.isNotEmpty()) {
            onSendText(added)
        }
        lastComposing = s
        return true
    }

    fun handleFinishComposingText(): Boolean {
        lastComposing = ""
        return true
    }

    fun handleDeleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        @Suppress("UNUSED_PARAMETER")
        val unused = afterLength
        if (beforeLength > 0) {
            lastComposing = if (beforeLength >= lastComposing.length) "" else lastComposing.dropLast(beforeLength)
            onSendRawKey("\u007F".repeat(beforeLength))
        } else if (beforeLength == 0 && afterLength == 0) {
            onSendRawKey("\u007F")
        }
        return true
    }

    fun handlePerformEditorAction(): Boolean {
        lastComposing = ""
        onSendText("\r")
        return true
    }

    fun reset() {
        lastComposing = ""
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }
}

/**
 * Stateful interceptor parsing OSC 52 (clipboard set/get) and OSC 777 (`codegram-open-url`)
 * sequences directly from the live PTY output stream — ZERO localhost HTTP ports.
 */
class TermuxOscInterceptor(
    private val onClipboardSet: (String) -> Unit,
    private val onClipboardGet: () -> Unit,
    private val onOpenUrl: (String) -> Unit
) {
    private val pending = StringBuilder()

    private val osc52Regex = Regex("\\u001B\\]52;[^;]*;([^\\u0007\\u001B]*)(?:\\u0007|\\u001B\\\\)")
    private val openUrlRegex = Regex("\\u001B\\]777;codegram-open-url;([^\\u0007\\u001B]*)(?:\\u0007|\\u001B\\\\)")

    fun filter(chunk: String): String {
        if (chunk.isEmpty()) return ""
        val combined = if (pending.isNotEmpty()) {
            val s = pending.toString() + chunk
            pending.setLength(0)
            s
        } else chunk

        var out = osc52Regex.replace(combined) { m ->
            val payload = m.groupValues[1]
            if (payload == "?") {
                onClipboardGet()
            } else {
                runCatching {
                    val decoded = String(Base64.getDecoder().decode(payload.trim()), Charsets.UTF_8)
                    onClipboardSet(decoded)
                }
            }
            ""
        }

        out = openUrlRegex.replace(out) { m ->
            val url = com.codegram.android.data.TerminalUrlBridge.parseOscOpenUrlPayload(m.groupValues[1])
            if (url != null) {
                onOpenUrl(url)
            }
            ""
        }

        // Hold back incomplete trailing OSC 52 / OSC 777 across read boundaries.
        val tailStart = maxOf(out.lastIndexOf("\u001B]52;"), out.lastIndexOf("\u001B]777;codegram-open-url;"))
        if (tailStart >= 0 && out.length - tailStart < 8192) {
            val tail = out.substring(tailStart)
            if (!tail.contains('\u0007') && !tail.contains("\u001B\\")) {
                pending.append(tail)
                return out.substring(0, tailStart)
            }
        }
        return out
    }
}
