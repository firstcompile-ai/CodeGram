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
    const val WORD_DELAY_MS = 30L
    const val HEADING_WORD_DELAY_MS = 68L
    const val LINE_BREAK_DELAY_MS = 42L
    const val INLINE_CODE_DELAY_MS = 32L
    const val CODE_BLOCK_LINE_DELAY_MS = 22L
    const val TABLE_ROW_DELAY_MS = 34L

    const val FADE_DURATION_MS = 220L
    const val GLIDE_OFFSET_DP = 3f
    const val MAX_FADING_WINDOW = 16
    const val MID_TURN_RESUME_SEED_THRESHOLD_CHARS = 60

    fun baseDelayMs(kind: RevealUnitKind): Long = when (kind) {
        RevealUnitKind.WORD -> WORD_DELAY_MS
        RevealUnitKind.HEADING_WORD -> HEADING_WORD_DELAY_MS
        RevealUnitKind.LINE_BREAK -> LINE_BREAK_DELAY_MS
        RevealUnitKind.INLINE_CODE -> INLINE_CODE_DELAY_MS
        RevealUnitKind.CODE_BLOCK_LINE -> CODE_BLOCK_LINE_DELAY_MS
        RevealUnitKind.TABLE_ROW -> TABLE_ROW_DELAY_MS
    }

    /**
     * Adaptive catch-up pacing: keeps normal streaming at exact reference cadence while
     * accelerating smoothly when a large burst chunk arrives from `agy` so long replies
     * never stall behind a huge backlog.
     */
    fun pacingFor(
        kind: RevealUnitKind,
        remainingUnits: Int,
        isDrainingOnDone: Boolean = false
    ): PaceStep {
        val base = baseDelayMs(kind)
        val step = when {
            remainingUnits <= 10 -> PaceStep(base, 1)
            remainingUnits <= 28 -> PaceStep(maxOf(14L, (base * 65L) / 100L), 1)
            remainingUnits <= 65 -> PaceStep(maxOf(10L, (base * 40L) / 100L), 2)
            remainingUnits <= 140 -> PaceStep(12L, 3)
            else -> PaceStep(10L, 5)
        }
        return if (isDrainingOnDone) {
            PaceStep(
                delayMs = minOf(step.delayMs, 16L),
                batchCount = if (remainingUnits > 24) maxOf(step.batchCount, 3) else step.batchCount
            )
        } else {
            step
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
     * When mounting a brand-new streaming message (<= 60 chars), start from 0 so the opening
     * words fade in smoothly. If re-attaching mid-turn to an already long reply, seed to the
     * existing length so old paragraphs never replay from scratch.
     */
    fun initialRevealedUnitCount(
        text: String,
        isStreaming: Boolean,
        units: List<RevealUnit>
    ): Int {
        if (!isStreaming) return units.size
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
