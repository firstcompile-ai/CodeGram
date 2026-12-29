package com.codegram.android.data

import java.text.BreakIterator
import java.util.Locale

enum class RevealUnitKind {
    WORD,
    HEADING_WORD,
    LINE_BREAK,
    INLINE_CODE,
    CODE_BLOCK_LINE,
    TABLE_ROW
}

data class RevealUnit(
    val startOffset: Int,
    val endOffset: Int,
    val kind: RevealUnitKind
)

data class PaceStep(
    val delayMs: Long,
    val batchCount: Int
)

enum class StreamRevealMode {
    STATIC_IMMEDIATE,
    LIVE_PROGRESSIVE,
    DRAIN_ON_DONE,
    FROZEN_ON_STOP
}

data class WordFadeSpan(
    val startOffset: Int,
    val endOffset: Int,
    val alpha: Float
)

/**
 * Pure JVM Markdown- & grapheme-aware word pacer for "Gemini Soft Word Fade-In (Fast)".
 * Zero Compose/Android framework dependencies so every boundary & timing rule is unit-testable.
 */
object StreamingWordPacer {
    const val WORD_DELAY_MS = 62L
    const val HEADING_WORD_DELAY_MS = 130L
    const val LINE_BREAK_DELAY_MS = 95L
    const val INLINE_CODE_DELAY_MS = 66L
    const val CODE_BLOCK_LINE_DELAY_MS = 52L
    const val TABLE_ROW_DELAY_MS = 78L
    const val MIN_CATCHUP_DELAY_MS = 38L
    const val CATCHUP_BACKLOG_THRESHOLD = 120

    const val FADE_DURATION_MS = 260L
    const val MAX_FADING_WINDOW = 16
    const val MID_TURN_RESUME_SEED_THRESHOLD_CHARS = 60

    /**
     * Records birth timestamp ONCE per newly revealed unit index.
     * Existing indices are NEVER overwritten, guaranteeing settled/earlier words never reset to 0f.
     */
    fun recordNewBirthTimes(
        existing: Map<Int, Long>,
        fromIndex: Int,
        toIndex: Int,
        nowMs: Long,
        durationMs: Long = FADE_DURATION_MS
    ): Map<Int, Long> {
        val out = HashMap<Int, Long>(minOf(MAX_FADING_WINDOW, existing.size + (toIndex - fromIndex).coerceAtLeast(0)))
        existing.forEach { (idx, t) ->
            if (nowMs - t < durationMs) {
                out[idx] = t
            }
        }
        for (idx in fromIndex until toIndex) {
            if (!existing.containsKey(idx)) {
                out[idx] = nowMs
            } else {
                out[idx] = existing[idx]!!
            }
        }
        if (out.size > MAX_FADING_WINDOW) {
            val keep = out.keys.sorted().takeLast(MAX_FADING_WINDOW).toSet()
            out.keys.retainAll(keep)
        }
        return out
    }

    /** Exact CubicBezier(0.22, 1.0, 0.36, 1.0) evaluator matching Compose's CubicBezierEasing. */
    fun cubicBezierSoftOut(fraction: Float): Float {
        val x = fraction.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        // Solve Bx(u) = x via bisection (12 iterations -> < 3e-4 accuracy, zero allocations).
        var lo = 0f
        var hi = 1f
        var u = x
        repeat(12) {
            u = (lo + hi) * 0.5f
            val bx = bezierCoord(u, 0.22f, 0.36f)
            if (bx < x) lo = u else hi = u
        }
        return bezierCoord(u, 1.0f, 1.0f).coerceIn(0f, 1f)
    }

    private fun bezierCoord(u: Float, p1: Float, p2: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * u * p1 + 3f * inv * u * u * p2 + u * u * u
    }

    /** Computes a single word's alpha from its immutable birth timestamp. Settled words are strictly 1f. */
    fun computeWordAlpha(
        addedAtMs: Long,
        frameTimeMs: Long,
        durationMs: Long = FADE_DURATION_MS
    ): Float {
        if (addedAtMs <= 0L || durationMs <= 0L) return 1f
        val elapsed = (frameTimeMs - addedAtMs).coerceAtLeast(0L)
        if (elapsed >= durationMs) return 1f
        return cubicBezierSoftOut(elapsed.toFloat() / durationMs.toFloat())
    }

    /**
     * Emits fade spans strictly for newly added prose/heading/inline-code units whose alpha < 1f.
     * Code block lines, table rows, line breaks, and settled words are excluded (stay strictly alpha = 1f).
     */
    fun buildActiveWordFades(
        units: List<RevealUnit>,
        displayedLength: Int,
        birthTimestampsMs: Map<Int, Long>,
        frameTimeMs: Long,
        durationMs: Long = FADE_DURATION_MS
    ): List<WordFadeSpan> {
        if (birthTimestampsMs.isEmpty() || displayedLength <= 0 || units.isEmpty()) return emptyList()
        val spans = ArrayList<WordFadeSpan>(birthTimestampsMs.size)
        birthTimestampsMs.keys.sorted().forEach { idx ->
            val unit = units.getOrNull(idx) ?: return@forEach
            if (unit.kind == RevealUnitKind.CODE_BLOCK_LINE ||
                unit.kind == RevealUnitKind.TABLE_ROW ||
                unit.kind == RevealUnitKind.LINE_BREAK
            ) {
                return@forEach
            }
            if (unit.endOffset > displayedLength) return@forEach
            val addedAt = birthTimestampsMs[idx] ?: return@forEach
            val alpha = computeWordAlpha(addedAt, frameTimeMs, durationMs)
            if (alpha < 1f) {
                spans += WordFadeSpan(unit.startOffset, unit.endOffset, alpha)
            }
        }
        return spans
    }

    fun baseDelayMs(kind: RevealUnitKind): Long = when (kind) {
        RevealUnitKind.WORD -> WORD_DELAY_MS
        RevealUnitKind.HEADING_WORD -> HEADING_WORD_DELAY_MS
        RevealUnitKind.LINE_BREAK -> LINE_BREAK_DELAY_MS
        RevealUnitKind.INLINE_CODE -> INLINE_CODE_DELAY_MS
        RevealUnitKind.CODE_BLOCK_LINE -> CODE_BLOCK_LINE_DELAY_MS
        RevealUnitKind.TABLE_ROW -> TABLE_ROW_DELAY_MS
    }

    /**
     * Calm, clearly visible live word-by-word pacing.
     * Keeps `batchCount = 1` ALWAYS — never dumps whole paragraphs or bursts in one frame,
     * even after `TurnDone` arrives with buffered words remaining.
     * Only applies a mild speedup (strictly floored at 38ms) when backlog exceeds 120 units.
     */
    fun pacingFor(
        kind: RevealUnitKind,
        remainingUnits: Int,
        @Suppress("UNUSED_PARAMETER") isDrainingOnDone: Boolean = false
    ): PaceStep {
        val base = baseDelayMs(kind)
        return if (remainingUnits <= CATCHUP_BACKLOG_THRESHOLD) {
            PaceStep(base, 1)
        } else {
            PaceStep(maxOf(MIN_CATCHUP_DELAY_MS, (base * 65L) / 100L), 1)
        }
    }

    fun resolveRevealMode(
        isStreaming: Boolean,
        everStreamedHere: Boolean,
        wasStoppedOrErrored: Boolean,
        reduceMotion: Boolean,
        hasBacklog: Boolean
    ): StreamRevealMode = when {
        reduceMotion -> StreamRevealMode.STATIC_IMMEDIATE
        !everStreamedHere -> StreamRevealMode.STATIC_IMMEDIATE
        isStreaming -> StreamRevealMode.LIVE_PROGRESSIVE
        wasStoppedOrErrored -> StreamRevealMode.FROZEN_ON_STOP
        hasBacklog -> StreamRevealMode.DRAIN_ON_DONE
        else -> StreamRevealMode.STATIC_IMMEDIATE
    }

    /**
     * When a live turn was observed starting from blank (`startedFromBlank = true`), ALWAYS start
     * from unit 0 even if the very first chunk arriving from `agy` is large (prevents frame-0 dump).
     * If re-attaching mid-turn to an already-long reply without seeing it blank, seed to the end
     * so earlier paragraphs never replay from scratch.
     */
    fun initialRevealedUnitCount(
        text: String,
        isStreaming: Boolean,
        units: List<RevealUnit>,
        startedFromBlank: Boolean = false
    ): Int {
        if (!isStreaming) return units.size
        if (startedFromBlank) return 0
        return if (text.length > MID_TURN_RESUME_SEED_THRESHOLD_CHARS) units.size else 0
    }

    /**
     * Splits [text] into exact, contiguous, non-overlapping reveal units covering `0..text.length`.
     * - Fenced code blocks emit whole lines (no syntax flicker).
     * - Markdown table rows emit whole rows (no column jump).
     * - Headings emit word-by-word with [RevealUnitKind.HEADING_WORD].
     * - Closed inline code spans emit atomically with [RevealUnitKind.INLINE_CODE].
     * - Devanagari/Hindi combining marks, ZWJ sequences, and UTF-16 surrogates are never split.
     */
    fun splitUnits(text: String): List<RevealUnit> {
        if (text.isEmpty()) return emptyList()
        val n = text.length
        val out = ArrayList<RevealUnit>(minOf(512, (n / 5).coerceAtLeast(8)))
        var i = 0
        var inFenceChar = '\u0000'
        var inFenceLen = 0

        while (i < n) {
            val nl = text.indexOf('\n', i)
            val lineContentEnd = if (nl < 0) n else nl
            val line = text.substring(i, lineContentEnd)
            val fenceInfo = detectFence(line)

            if (inFenceChar != '\u0000') {
                // Inside a fenced code block: emit entire line atomically.
                out += RevealUnit(i, lineContentEnd, RevealUnitKind.CODE_BLOCK_LINE)
                if (fenceInfo != null && fenceInfo.first == inFenceChar && fenceInfo.second >= inFenceLen && fenceInfo.third) {
                    inFenceChar = '\u0000'
                    inFenceLen = 0
                }
            } else if (fenceInfo != null) {
                // Opening fence line: emit atomically and enter fence mode.
                inFenceChar = fenceInfo.first
                inFenceLen = fenceInfo.second
                out += RevealUnit(i, lineContentEnd, RevealUnitKind.CODE_BLOCK_LINE)
            } else if (isTableRow(line)) {
                out += RevealUnit(i, lineContentEnd, RevealUnitKind.TABLE_ROW)
            } else if (isHeadingLine(line)) {
                splitProseLine(text, i, lineContentEnd, RevealUnitKind.HEADING_WORD, out)
            } else if (i < lineContentEnd) {
                splitProseLine(text, i, lineContentEnd, RevealUnitKind.WORD, out)
            }

            if (nl >= 0) {
                out += RevealUnit(nl, nl + 1, RevealUnitKind.LINE_BREAK)
                i = nl + 1
            } else {
                i = n
            }
        }
        return out
    }

    /**
     * Ensures an arbitrary offset never lands in the middle of a Unicode grapheme cluster
     * (such as Devanagari matra/halant sequences) or UTF-16 surrogate pair.
     */
    fun clampToGraphemeBoundary(text: String, rawOffset: Int): Int {
        if (text.isEmpty()) return 0
        val clamped = rawOffset.coerceIn(0, text.length)
        if (clamped == 0 || clamped == text.length) return clamped
        val iter = BreakIterator.getCharacterInstance(Locale.ROOT)
        iter.setText(text)
        return if (iter.isBoundary(clamped)) {
            clamped
        } else {
            val next = iter.following(clamped)
            if (next == BreakIterator.DONE) text.length else next
        }
    }

    private fun splitProseLine(
        text: String,
        start: Int,
        end: Int,
        wordKind: RevealUnitKind,
        out: MutableList<RevealUnit>
    ) {
        var i = start
        while (i < end) {
            // Attach leading spaces/tabs to the next word (or emit trailing spaces cleanly).
            val unitStart = i
            while (i < end && isInlineSpace(text[i])) i++
            if (i >= end) {
                out += RevealUnit(unitStart, end, wordKind)
                break
            }

            // Closed inline code span (`...`) emitted as a single atomic unit.
            if (text[i] == '`') {
                var tickEnd = i
                while (tickEnd < end && text[tickEnd] == '`') tickEnd++
                val tickLen = tickEnd - i
                val closeMarker = "`".repeat(tickLen)
                val closeIdx = findClosingTicks(text, tickEnd, end, closeMarker)
                if (closeIdx >= 0) {
                    val spanEnd = closeIdx + tickLen
                    out += RevealUnit(unitStart, spanEnd, RevealUnitKind.INLINE_CODE)
                    i = spanEnd
                    continue
                }
            }

            // Consume one full non-whitespace word (Devanagari/combining marks/ZWJ/surrogates stay intact).
            while (i < end && !isInlineSpace(text[i])) {
                val cp = text.codePointAt(i)
                val charCount = Character.charCount(cp)
                // Stop before a fresh inline code span mid-word only if already consumed text.
                if (text[i] == '`' && i > unitStart && !isInlineSpace(text[i - 1])) {
                    val peekClose = findClosingTicks(text, i + 1, end, "`")
                    if (peekClose >= 0) break
                }
                i += charCount
            }
            val safeEnd = clampToGraphemeBoundary(text, i).coerceAtMost(end)
            val finalEnd = if (safeEnd > unitStart) safeEnd else minOf(end, i.coerceAtLeast(unitStart + 1))
            out += RevealUnit(unitStart, finalEnd, wordKind)
            i = finalEnd
        }
    }

    private fun findClosingTicks(text: String, from: Int, limit: Int, marker: String): Int {
        var pos = from
        val mLen = marker.length
        while (pos <= limit - mLen) {
            val found = text.indexOf(marker, pos)
            if (found < 0 || found + mLen > limit) return -1
            val beforeOk = found == from || text[found - 1] != '`'
            val afterOk = found + mLen >= limit || text[found + mLen] != '`'
            if (beforeOk && afterOk) return found
            pos = found + 1
        }
        return -1
    }

    private fun isInlineSpace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\u00A0'

    private fun isHeadingLine(line: String): Boolean {
        var i = 0
        while (i < line.length && line[i] == ' ' && i < 3) i++
        var hashes = 0
        while (i < line.length && line[i] == '#') {
            hashes++
            i++
        }
        return hashes in 1..6 && i < line.length && line[i] == ' '
    }

    private fun isTableRow(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.startsWith("|") && trimmed.indexOf('|', 1) > 0
    }

    /**
     * Returns `(fenceChar, runLength, isPureClosingFence)` when [line] is a Markdown code fence.
     */
    private fun detectFence(line: String): Triple<Char, Int, Boolean>? {
        var i = 0
        while (i < line.length && line[i] == ' ' && i < 3) i++
        if (i >= line.length) return null
        val ch = line[i]
        if (ch != '`' && ch != '~') return null
        var end = i
        while (end < line.length && line[end] == ch) end++
        val runLen = end - i
        if (runLen < 3) return null
        val rest = line.substring(end).trim()
        return Triple(ch, runLen, rest.isEmpty())
    }
}
