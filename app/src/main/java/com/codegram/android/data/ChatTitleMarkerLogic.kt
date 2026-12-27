package com.codegram.android.data

import java.util.Locale

/**
 * Pure Kotlin parser and code-block-aware stripper for hidden Turn-1 AI chat title markers:
 *   <!--codegram-title: Short Title Here-->
 *
 * Guarantees:
 * - Parses ONLY `<!--codegram-title:...-->` tags OUTSIDE fenced/inline code blocks.
 * - Leaves normal HTML comments (e.g. `<!-- section -->`) untouched everywhere.
 * - Leaves `<!--codegram-title:...-->` untouched inside fenced code blocks and inline code.
 * - Strips incomplete mid-stream opening tags (e.g. `<!--code`, `<!--codegram-title: Fo`)
 *   outside code blocks so markers never flicker into the visible chat bubble.
 * - Caps extracted titles cleanly at <= 48 chars at a word boundary.
 */
object ChatTitleMarkerLogic {
    const val MARKER_OPEN_PREFIX = "<!--codegram-title:"
    const val MARKER_CLOSE = "-->"
    const val MAX_TITLE_CHARS = 48

    private val SURROUNDING_QUOTES_RE = Regex("^[\"'`\\s]+|[\"'`\\s]+$")
    private val MULTI_WS_RE = Regex("\\s+")

    data class ProcessResult(
        val cleanedText: String,
        val extractedTitle: String?
    )

    fun sanitizeTitle(raw: String): String? {
        var s = raw
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(MULTI_WS_RE, " ")
            .trim()
        s = SURROUNDING_QUOTES_RE.replace(s, "").trim()
        if (s.isEmpty()) return null
        // Collapse trailing punctuation junk left by the model.
        s = s.trimEnd('.', ':', ';', ',', '-', '|').trim()
        if (s.isEmpty()) return null
        if (s.length > MAX_TITLE_CHARS) {
            val cut = s.lastIndexOf(' ', startIndex = MAX_TITLE_CHARS)
            s = if (cut > 0) s.substring(0, cut).trimEnd() else s.take(MAX_TITLE_CHARS).trimEnd()
        }
        return s.ifBlank { null }
    }

    fun extractTitle(rawText: String): String? = processText(rawText, isStreaming = false).extractedTitle

    fun stripTitleMarkers(rawText: String, isStreaming: Boolean = false): String =
        processText(rawText, isStreaming = isStreaming).cleanedText

    fun processText(rawText: String, isStreaming: Boolean = false): ProcessResult {
        if (rawText.isEmpty() || !rawText.contains("<!--")) {
            return ProcessResult(rawText, null)
        }
        val out = StringBuilder(rawText.length)
        var extracted: String? = null

        var i = 0
        val n = rawText.length
        var atLineStart = true
        var activeFenceChar = '\u0000'
        var activeFenceLen = 0
        var activeInlineTickLen = 0
        var removedOpeningMarkerAtStart = false

        while (i < n) {
            // Track fenced code blocks (``` or ~~~) at line starts when not inside inline code.
            if (atLineStart && activeInlineTickLen == 0) {
                var indentEnd = i
                var spaces = 0
                while (indentEnd < n && rawText[indentEnd] == ' ' && spaces < 3) {
                    indentEnd++
                    spaces++
                }
                if (indentEnd < n && (rawText[indentEnd] == '`' || rawText[indentEnd] == '~')) {
                    val fenceCh = rawText[indentEnd]
                    var fenceEnd = indentEnd
                    while (fenceEnd < n && rawText[fenceEnd] == fenceCh) fenceEnd++
                    val runLen = fenceEnd - indentEnd
                    if (runLen >= 3) {
                        if (activeFenceChar == '\u0000') {
                            activeFenceChar = fenceCh
                            activeFenceLen = runLen
                        } else if (fenceCh == activeFenceChar && runLen >= activeFenceLen) {
                            // Closing fence check: only whitespace allowed until newline
                            var rest = fenceEnd
                            while (rest < n && (rawText[rest] == ' ' || rawText[rest] == '\t')) rest++
                            if (rest == n || rawText[rest] == '\n' || rawText[rest] == '\r') {
                                activeFenceChar = '\u0000'
                                activeFenceLen = 0
                            }
                        }
                        var lineEnd = rawText.indexOf('\n', fenceEnd)
                        if (lineEnd < 0) lineEnd = n else lineEnd += 1
                        out.append(rawText, i, lineEnd)
                        i = lineEnd
                        atLineStart = true
                        continue
                    }
                }
            }

            val ch = rawText[i]

            // Inside a fenced code block: preserve every character untouched.
            if (activeFenceChar != '\u0000') {
                out.append(ch)
                atLineStart = (ch == '\n')
                i++
                continue
            }

            // Track inline backtick spans outside fenced code blocks.
            if (ch == '`') {
                var tickEnd = i
                while (tickEnd < n && rawText[tickEnd] == '`') tickEnd++
                val tickLen = tickEnd - i
                if (activeInlineTickLen == 0) {
                    activeInlineTickLen = tickLen
                } else if (tickLen == activeInlineTickLen) {
                    activeInlineTickLen = 0
                }
                out.append(rawText, i, tickEnd)
                i = tickEnd
                atLineStart = false
                continue
            }

            // Inside an inline code span: preserve untouched.
            if (activeInlineTickLen > 0) {
                out.append(ch)
                atLineStart = (ch == '\n')
                i++
                continue
            }

            // Outside code blocks and inline code: inspect potential `<!--codegram-title:` tag.
            if (ch == '<' && rawText.startsWith("<!--", startIndex = i)) {
                val remaining = n - i
                if (remaining >= MARKER_OPEN_PREFIX.length &&
                    rawText.regionMatches(i, MARKER_OPEN_PREFIX, 0, MARKER_OPEN_PREFIX.length, ignoreCase = true)
                ) {
                    val closeIdx = rawText.indexOf(MARKER_CLOSE, startIndex = i + MARKER_OPEN_PREFIX.length)
                    if (closeIdx >= 0) {
                        val inner = rawText.substring(i + MARKER_OPEN_PREFIX.length, closeIdx)
                        if (extracted == null) {
                            extracted = sanitizeTitle(inner)
                        }
                        val wasLeading = out.all { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
                        i = closeIdx + MARKER_CLOSE.length
                        if (wasLeading) {
                            removedOpeningMarkerAtStart = true
                            // Swallow immediate blank newline(s) right after a leading title marker.
                            while (i < n && (rawText[i] == ' ' || rawText[i] == '\t')) i++
                            if (i < n && rawText[i] == '\r') i++
                            if (i < n && rawText[i] == '\n') {
                                i++
                                atLineStart = true
                            }
                        }
                        continue
                    } else if (isStreaming) {
                        // Mid-stream unclosed `<!--codegram-title:...`: hold/strip tail safely.
                        break
                    }
                } else if (isStreaming && remaining < MARKER_OPEN_PREFIX.length) {
                    val tailLower = rawText.substring(i).lowercase(Locale.US)
                    if (MARKER_OPEN_PREFIX.startsWith(tailLower)) {
                        // Partial opening tag like `<!--`, `<!--code`, `<!--codegram-t`: strip while streaming.
                        break
                    }
                }
            }

            out.append(ch)
            atLineStart = (ch == '\n')
            i++
        }

        val cleaned = if (removedOpeningMarkerAtStart) {
            out.toString().trimStart('\r', '\n')
        } else {
            out.toString()
        }
        return ProcessResult(cleanedText = cleaned, extractedTitle = extracted)
    }
}

/**
 * Stateful streaming filter that buffers ONLY a potential trailing partial
 * `<!--codegram-title:...` marker outside code blocks across chunk boundaries,
 * emitting clean visible text immediately with zero marker flicker.
 */
class StreamingTitleMarkerFilter(
    private val onTitleExtracted: (String) -> Unit
) {
    private val pending = StringBuilder()
    private var titleCaptured = false
    private var activeFenceChar = '\u0000'
    private var activeFenceLen = 0
    private var activeInlineTickLen = 0
    private var atLineStart = true
    private var emittedAnyVisible = false

    fun feed(chunk: String): String {
        if (chunk.isEmpty()) return ""
        pending.append(chunk)
        return drain(flushAll = false)
    }

    fun finish(): String = drain(flushAll = true)

    private fun drain(flushAll: Boolean): String {
        val src = pending.toString()
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        var keepFrom = n

        while (i < n) {
            if (atLineStart && activeInlineTickLen == 0 && src[i] == ' ') {
                // Peek fence start after up to 3 leading spaces.
                var peek = i
                var spaces = 0
                while (peek < n && src[peek] == ' ' && spaces < 3) {
                    peek++
                    spaces++
                }
                if (peek == n && !flushAll && spaces < 3) {
                    keepFrom = i
                    break
                }
                if (peek < n && (src[peek] == '`' || src[peek] == '~')) {
                    val fenceStart = handleFenceAt(src, i, peek, flushAll)
                    if (fenceStart == null) {
                        keepFrom = i
                        break
                    }
                    out.append(src, i, fenceStart)
                    emittedAnyVisible = emittedAnyVisible || src.substring(i, fenceStart).isNotBlank()
                    i = fenceStart
                    atLineStart = src[i - 1] == '\n'
                    continue
                }
            } else if (atLineStart && activeInlineTickLen == 0 && (src[i] == '`' || src[i] == '~')) {
                val fenceStart = handleFenceAt(src, i, i, flushAll)
                if (fenceStart == null) {
                    keepFrom = i
                    break
                }
                out.append(src, i, fenceStart)
                emittedAnyVisible = emittedAnyVisible || src.substring(i, fenceStart).isNotBlank()
                i = fenceStart
                atLineStart = src[i - 1] == '\n'
                continue
            }

            val ch = src[i]
            if (activeFenceChar != '\u0000') {
                out.append(ch)
                emittedAnyVisible = true
                atLineStart = (ch == '\n')
                i++
                continue
            }

            if (ch == '`') {
                var tickEnd = i
                while (tickEnd < n && src[tickEnd] == '`') tickEnd++
                val tickLen = tickEnd - i
                if (activeInlineTickLen == 0) activeInlineTickLen = tickLen
                else if (tickLen == activeInlineTickLen) activeInlineTickLen = 0
                out.append(src, i, tickEnd)
                emittedAnyVisible = true
                i = tickEnd
                atLineStart = false
                continue
            }

            if (activeInlineTickLen > 0) {
                out.append(ch)
                emittedAnyVisible = true
                atLineStart = (ch == '\n')
                i++
                continue
            }

            if (ch == '<') {
                val remaining = n - i
                val prefixLen = ChatTitleMarkerLogic.MARKER_OPEN_PREFIX.length
                val sub = src.substring(i)
                if (remaining < prefixLen && !flushAll &&
                    ChatTitleMarkerLogic.MARKER_OPEN_PREFIX.startsWith(sub.lowercase(Locale.US))
                ) {
                    keepFrom = i
                    break
                }
                if (remaining >= prefixLen &&
                    src.regionMatches(i, ChatTitleMarkerLogic.MARKER_OPEN_PREFIX, 0, prefixLen, ignoreCase = true)
                ) {
                    val closeIdx = src.indexOf(ChatTitleMarkerLogic.MARKER_CLOSE, startIndex = i + prefixLen)
                    if (closeIdx < 0) {
                        if (!flushAll && remaining < 256) {
                            keepFrom = i
                            break
                        }
                        // Unclosed marker at EOF or runaway (>256 chars) — drop cleanly.
                        if (flushAll) {
                            i = n
                            continue
                        }
                    } else {
                        if (!titleCaptured) {
                            val inner = src.substring(i + prefixLen, closeIdx)
                            val title = ChatTitleMarkerLogic.sanitizeTitle(inner)
                            if (title != null) {
                                titleCaptured = true
                                onTitleExtracted(title)
                            }
                        }
                        i = closeIdx + ChatTitleMarkerLogic.MARKER_CLOSE.length
                        if (!emittedAnyVisible) {
                            while (i < n && (src[i] == ' ' || src[i] == '\t')) i++
                            if (i < n && src[i] == '\r') i++
                            if (i < n && src[i] == '\n') {
                                i++
                                atLineStart = true
                            }
                        }
                        continue
                    }
                }
            }

            out.append(ch)
            if (!ch.isWhitespace()) emittedAnyVisible = true
            atLineStart = (ch == '\n')
            i++
        }

        pending.setLength(0)
        if (keepFrom < n) {
            pending.append(src, keepFrom, n)
        }
        return out.toString()
    }

    private fun handleFenceAt(src: String, lineStart: Int, fencePos: Int, flushAll: Boolean): Int? {
        val n = src.length
        val fenceCh = src[fencePos]
        var fenceEnd = fencePos
        while (fenceEnd < n && src[fenceEnd] == fenceCh) fenceEnd++
        val runLen = fenceEnd - fencePos
        if (runLen < 3) {
            if (fenceEnd == n && !flushAll) return null
            return fenceEnd
        }
        val lineEnd = src.indexOf('\n', fenceEnd)
        if (lineEnd < 0 && !flushAll) return null
        val end = if (lineEnd < 0) n else lineEnd + 1
        if (activeFenceChar == '\u0000') {
            activeFenceChar = fenceCh
            activeFenceLen = runLen
        } else if (fenceCh == activeFenceChar && runLen >= activeFenceLen) {
            var rest = fenceEnd
            while (rest < end && (src[rest] == ' ' || src[rest] == '\t' || src[rest] == '\r' || src[rest] == '\n')) rest++
            if (rest == end) {
                activeFenceChar = '\u0000'
                activeFenceLen = 0
            }
        }
        return end
    }
}
