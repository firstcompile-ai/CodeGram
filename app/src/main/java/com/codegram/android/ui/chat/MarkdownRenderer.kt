package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.codegram.android.data.StreamRevealMode
import com.codegram.android.data.StreamingWordPacer
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.codegram.android.runtime.ExternalUrlDispatcher
import com.codegram.android.runtime.ExternalUrlPolicy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.FileDiff
import com.codegram.android.data.SessionMode
import com.codegram.android.data.ToolStep
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.collectAsState

/**
 * Pure display visibility guards keeping plain conversational replies spotless.
 */
object ChatDisplayGuards {
    fun shouldShowActivityCard(steps: List<ToolStep>): Boolean {
        if (steps.isEmpty()) return false
        return steps.any { step ->
            val l = step.label.trim()
            val isThinkingStep = step.kind == "thinking" || l.equals("Thinking", ignoreCase = true)
            !isThinkingStep && !(l.startsWith("Completed agy") ||
                l.startsWith("Running agy "))
        }
    }

    /** Strictly single unified card per assistant turn (never duplicate Thinking + Activity cards). */
    fun shouldShowUnifiedReasoningCard(message: ChatMessage, isStreaming: Boolean): Boolean {
        val hasThoughts = com.codegram.android.data.TurnActivityFormatter.effectiveThoughts(message).isNotBlank()
        val hasRealTools = shouldShowActivityCard(message.toolSteps)
        return hasThoughts || hasRealTools || (isStreaming && message.content.isBlank())
    }

    fun shouldShowUndoButton(message: ChatMessage): Boolean {
        return message.hasFileChanges && message.shadowGitRef.isNotBlank()
    }

    fun undoLabel(changedFileCount: Int): String {
        return if (changedFileCount == 1) "Undo (1 file)" else "Undo ($changedFileCount files)"
    }
}

/**
 * Formats 100% real streaming `agy` thoughts into a clean borderless 2-line tail preview
 * ending with trailing `...`. Never fabricates or injects placeholder text.
 */
object LiveThoughtTwoLineFormatter {
    const val MAX_TAIL_CHARS = 150

    fun shouldShowLiveThoughts(
        isStreaming: Boolean,
        activeThoughtText: String,
        finalAnswerText: String
    ): Boolean = isStreaming && finalAnswerText.isBlank() && activeThoughtText.isNotBlank()

    fun format(rawThought: String, maxTailChars: Int = MAX_TAIL_CHARS): String {
        if (rawThought.isBlank()) return ""
        val cleaned = rawThought
            .replace("\r\n", "\n")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
            .replace(Regex("[*`~]+|__+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""

        val tail = if (cleaned.length > maxTailChars) {
            val rawSlice = cleaned.takeLast(maxTailChars)
            val spaceIdx = rawSlice.indexOf(' ')
            val snapped = if (spaceIdx in 1..(rawSlice.length / 3)) {
                rawSlice.substring(spaceIdx + 1)
            } else {
                rawSlice
            }
            snapped.trim()
        } else {
            cleaned
        }
        val noTrailingDots = tail.trimEnd('.', '\u2026', ' ')
        return if (noTrailingDots.isEmpty()) "" else "$noTrailingDots..."
    }
}

/**
 * Single live updating plain-text Engineering Milestone Progress Block (zero chat spam).
 * - While running: crossfades the latest plain-text engineering update in-place.
 * - On CI pass / turn complete: auto-collapses to `Build updates · N steps >` (expandable timeline).
 */
@Composable
fun BuildMilestonesBlock(
    milestones: List<com.codegram.android.data.BuildMilestone>,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    if (milestones.isEmpty()) return
    val c = CodeGramThemeTokens.colors
    var expanded by remember(isActive) { mutableStateOf(false) }

    if (isActive) {
        val latest = milestones.last()
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (c.isDark) Color(0xFF0E1422) else Color(0xFFF3F6FC),
            border = BorderStroke(1.dp, c.border.copy(alpha = 0.75f)),
            modifier = modifier.fillMaxWidth()
        ) {
            AnimatedContent(
                targetState = latest.text,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) },
                label = "buildMilestoneCrossfade"
            ) { text ->
                Text(
                    text = text,
                    color = if (c.isDark) Color(0xFFB8C4DC) else Color(0xFF334155),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = com.codegram.android.data.BuildMilestoneTracker.collapsedHeaderLabel(milestones.size),
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                CodeGramSvgIcon(
                    resId = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                    contentDescription = "Toggle build updates",
                    size = 13.dp,
                    tint = c.textMuted
                )
            }
            androidx.compose.animation.AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, start = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    milestones.forEach { m ->
                        Text(
                            text = m.text,
                            color = c.textMuted.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}

sealed interface StreamingIndicatorState {
    data object Idle : StreamingIndicatorState

    /** Option 1 (Chat mode): borderless metallic liquid shimmer text + morphing SVG sparkle + elapsed timer. */
    data class LiquidShimmerIndicator(
        val label: String,
        val startedAtMs: Long = 0L,
        val opensDetails: Boolean = false
    ) : StreamingIndicatorState

    /** Option 5 (Task mode): borderless 3x3 micro-LED dot matrix wave + monospace stage + elapsed timer. */
    data class DotMatrixWaveIndicator(
        val stageLabel: String,
        val startedAtMs: Long = 0L,
        val opensBuildStatus: Boolean = false,
        val completedSteps: Int = 0,
        val totalSteps: Int = 0
    ) : StreamingIndicatorState {
        val progressFraction: Float?
            get() = if (totalSteps > 0) (completedSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f) else null
    }
}

/**
 * Pure JVM-testable mutually exclusive live indicator selector.
 * Ensures strictly ONE unified borderless live row per active turn (never duplicate stacked rows):
 * - Chat mode -> Option 1 (LiquidShimmerIndicator)
 * - Task mode -> Option 5 (DotMatrixWaveIndicator)
 * - Finished / Stopped / Failed -> Idle
 */
object StreamingIndicatorLogic {
    fun formatTaskStage(raw: String, completedSteps: Int = 0, totalSteps: Int = 0): String {
        val cleaned = raw
            .replace(Regex("(?i)^working in background\\s*[·•\\-:]\\s*"), "")
            .trim()
            .removeSuffix("...")
            .removeSuffix("\u2026")
            .trim()
        val base = if (cleaned.isBlank()) "PREPARING WORKSPACE" else cleaned.uppercase()
        val hasRatio = Regex("""\b\d+\s*/\s*\d+\b""").containsMatchIn(base)
        val withProgress = if (totalSteps > 0 && !hasRatio) {
            "$base ($completedSteps/$totalSteps)"
        } else {
            base
        }
        return "${withProgress}..."
    }

    fun resolve(
        sessionMode: SessionMode = SessionMode.CHAT,
        isStreaming: Boolean,
        hasTextContent: Boolean,
        isBackgroundBuildActive: Boolean,
        activeCiLabel: String,
        activeToolLabel: String,
        imageStatusLabel: String = "",
        completedSteps: Int = 0,
        totalSteps: Int = 0,
        startedAtMs: Long = 0L,
        hasRealTools: Boolean = false,
        suppressForLiveThought: Boolean = false
    ): StreamingIndicatorState {
        val effectiveBgActive = sessionMode == SessionMode.TASK && isBackgroundBuildActive
        if (!isStreaming && !effectiveBgActive) return StreamingIndicatorState.Idle
        if (suppressForLiveThought && !effectiveBgActive && activeCiLabel.isBlank()) {
            return StreamingIndicatorState.Idle
        }

        return if (sessionMode == SessionMode.CHAT) {
            // Zero fake fallbacks: never emit "Writing response..." or fake "Thinking..." text.
            val label = when {
                imageStatusLabel.isNotBlank() -> imageStatusLabel.trim()
                activeToolLabel.isNotBlank() -> activeToolLabel.trim()
                activeCiLabel.isNotBlank() -> activeCiLabel.trim()
                else -> ""
            }
            if (label.isBlank() && !hasRealTools) {
                return StreamingIndicatorState.Idle
            }
            StreamingIndicatorState.LiquidShimmerIndicator(
                label = label,
                startedAtMs = startedAtMs,
                opensDetails = hasRealTools || activeToolLabel.isNotBlank()
            )
        } else {
            val rawStage = when {
                activeCiLabel.isNotBlank() -> activeCiLabel.trim()
                imageStatusLabel.isNotBlank() -> imageStatusLabel.trim()
                activeToolLabel.isNotBlank() -> activeToolLabel.trim()
                hasTextContent && effectiveBgActive -> "Building in background"
                else -> "Preparing workspace"
            }
            StreamingIndicatorState.DotMatrixWaveIndicator(
                stageLabel = formatTaskStage(rawStage, completedSteps, totalSteps),
                startedAtMs = startedAtMs,
                opensBuildStatus = effectiveBgActive || activeCiLabel.isNotBlank(),
                completedSteps = completedSteps,
                totalSteps = totalSteps
            )
        }
    }
}

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Blockquote(val text: String) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class NumberedItem(val number: String, val text: String) : MarkdownBlock
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

enum class DiffLineKind { ADDED, REMOVED, CONTEXT }
data class ParsedDiffLine(val kind: DiffLineKind, val text: String)

object MarkdownParser {
    private val filePathRegex = Regex(
        """(?<![A-Za-z0-9_./:-])([A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+\.(?:kt|java|py|js|jsx|ts|tsx|json|xml|yml|yaml|md|sh|kts|gradle|toml|rs|go|c|cpp|h|css|html|sql|txt)|[A-Za-z0-9_-]+\.(?:kt|java|py|js|ts|json|xml|yml|yaml|md|sh|kts|gradle|toml|txt))(?![A-Za-z0-9_/-])"""
    )
    private val headingLineRegex = Regex("""^(#{1,6})\s+(.+)$""")
    private val bulletLineRegex = Regex("""^(\s*)[-*]\s+(.+)$""")
    private val numberedLineRegex = Regex("""^\s*(\d+)\.\s+(.+)$""")
    private val tableSeparatorRegex = Regex("""^\|?[\s:|-]+\|[\s:|-]*$""")

    private enum class LinkContinuationState { NONE, OPEN_LABEL, OPEN_URL }

    private fun linkContinuationState(text: String): LinkContinuationState {
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch == '`') {
                val close = text.indexOf('`', i + 1)
                if (close < 0) return LinkContinuationState.NONE
                i = close + 1
                continue
            }
            if (ch == '\\' && i + 1 < n) {
                i += 2
                continue
            }
            if (ch == '[') {
                var bracketDepth = 1
                var j = i + 1
                while (j < n && bracketDepth > 0) {
                    val c = text[j]
                    if (c == '\\' && j + 1 < n) {
                        j += 2
                        continue
                    }
                    if (c == '`') {
                        val closeTick = text.indexOf('`', j + 1)
                        if (closeTick < 0) return LinkContinuationState.OPEN_LABEL
                        j = closeTick + 1
                        continue
                    }
                    if (c == '[') bracketDepth++
                    else if (c == ']') bracketDepth--
                    j++
                }
                if (bracketDepth > 0) return LinkContinuationState.OPEN_LABEL
                if (j < n && text[j] == '(') {
                    var parenDepth = 1
                    var k = j + 1
                    while (k < n && parenDepth > 0) {
                        val c = text[k]
                        if (c == '\\' && k + 1 < n) {
                            k += 2
                            continue
                        }
                        if (c == '(') parenDepth++
                        else if (c == ')') parenDepth--
                        k++
                    }
                    if (parenDepth > 0) return LinkContinuationState.OPEN_URL
                    i = k
                    continue
                }
                i = j
                continue
            }
            i++
        }
        return LinkContinuationState.NONE
    }

    private fun hasUnclosedDoubleAsterisk(text: String): Boolean {
        var i = 0
        val n = text.length
        var count = 0
        while (i < n) {
            val ch = text[i]
            if (ch == '`') {
                val close = text.indexOf('`', i + 1)
                if (close < 0) break
                i = close + 1
                continue
            }
            if (ch == '\\' && i + 1 < n) {
                i += 2
                continue
            }
            if (ch == '[') {
                val linkEnd = findMarkdownLinkEnd(text, i)
                if (linkEnd > i) {
                    i = linkEnd
                    continue
                }
            }
            if (ch == '*' && i + 1 < n && text[i + 1] == '*') {
                count++
                i += 2
                continue
            }
            i++
        }
        return count % 2 == 1
    }

    private fun isBlockBoundaryLine(line: String, nextLine: String?): Boolean {
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("```") || headingLineRegex.containsMatchIn(t) || t.startsWith(">")) {
            return true
        }
        if (bulletLineRegex.containsMatchIn(line) || numberedLineRegex.containsMatchIn(line)) {
            return true
        }
        if (t.startsWith("|") && nextLine != null && tableSeparatorRegex.matches(nextLine.trim())) {
            return true
        }
        return false
    }

    private fun shouldContinueListItem(acc: String, nextLine: String, lineAfterNext: String?): Boolean {
        if (isBlockBoundaryLine(nextLine, lineAfterNext)) return false
        val linkState = linkContinuationState(acc)
        if (linkState != LinkContinuationState.NONE) return true
        if (hasUnclosedDoubleAsterisk(acc)) return true
        val trimmed = nextLine.trim()
        if (trimmed.startsWith("](") || trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return true
        }
        return nextLine.startsWith("  ") || nextLine.startsWith("\t")
    }

    private fun joinWrappedListLine(acc: String, nextLine: String): String {
        val trimmedNext = nextLine.trim()
        val linkState = linkContinuationState(acc)
        return when {
            linkState == LinkContinuationState.OPEN_URL -> acc + trimmedNext
            acc.endsWith("[") || acc.endsWith("(") || trimmedNext.startsWith(")") || trimmedNext.startsWith("](") ->
                acc + trimmedNext
            else -> "$acc $trimmedNext"
        }
    }

    fun parseBlocks(raw: String): List<MarkdownBlock> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.replace("\r\n", "\n").split("\n")
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim().ifBlank { "text" }
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                if (i < lines.size) i++
                blocks += MarkdownBlock.CodeBlock(lang, codeLines.joinToString("\n"))
                continue
            }

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Markdown table detection
            if (trimmed.startsWith("|") && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim())) {
                val headers = splitTableRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows += splitTableRow(lines[i].trim())
                    i++
                }
                blocks += MarkdownBlock.TableBlock(headers, rows)
                continue
            }

            // Headings H1-H6
            val headingMatch = headingLineRegex.find(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                var headingText = headingMatch.groupValues[2].trim()
                i++
                while (i < lines.size && linkContinuationState(headingText) != LinkContinuationState.NONE &&
                    !isBlockBoundaryLine(lines[i], lines.getOrNull(i + 1))
                ) {
                    headingText = joinWrappedListLine(headingText, lines[i])
                    i++
                }
                blocks += MarkdownBlock.Heading(level, headingText)
                continue
            }

            // Blockquotes
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines += lines[i].trim().removePrefix(">").trim()
                    i++
                }
                blocks += MarkdownBlock.Blockquote(quoteLines.joinToString("\n"))
                continue
            }

            // Bullets (supports nesting and wrapped links/continuations)
            val bulletMatch = bulletLineRegex.find(line)
            if (bulletMatch != null) {
                val indent = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                var itemText = bulletMatch.groupValues[2].trim()
                i++
                while (i < lines.size && shouldContinueListItem(itemText, lines[i], lines.getOrNull(i + 1))) {
                    itemText = joinWrappedListLine(itemText, lines[i])
                    i++
                }
                blocks += MarkdownBlock.BulletItem(itemText, indent)
                continue
            }

            // Numbered list (supports wrapped links/continuations)
            val numMatch = numberedLineRegex.find(line)
            if (numMatch != null) {
                val number = numMatch.groupValues[1]
                var itemText = numMatch.groupValues[2].trim()
                i++
                while (i < lines.size && shouldContinueListItem(itemText, lines[i], lines.getOrNull(i + 1))) {
                    itemText = joinWrappedListLine(itemText, lines[i])
                    i++
                }
                blocks += MarkdownBlock.NumberedItem(number, itemText)
                continue
            }

            // Paragraph
            val para = mutableListOf<String>()
            while (i < lines.size) {
                val ln = lines[i]
                val t = ln.trim()
                if (t.isEmpty() || t.startsWith("```") ||
                    headingLineRegex.containsMatchIn(t) || t.startsWith(">") ||
                    bulletLineRegex.containsMatchIn(ln) ||
                    numberedLineRegex.containsMatchIn(ln) ||
                    (t.startsWith("|") && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim()))
                ) break
                para += t
                i++
            }
            if (para.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(para.joinToString("\n"))
            } else {
                i++
            }
        }
        return blocks
    }

    fun extractCodeOnly(raw: String): String {
        return parseBlocks(raw)
            .filterIsInstance<MarkdownBlock.CodeBlock>()
            .joinToString("\n\n") { it.code }
    }

    fun sanitizeDisplayPath(rawUrlOrPath: String): String {
        return rawUrlOrPath.trim()
            .removePrefix("file://")
            .substringBefore('#')
            .substringBefore('?')
            .trimEnd('.', ',', ';', ':')
    }

    fun extractFileNameOnly(rawUrlOrPath: String): String {
        val clean = sanitizeDisplayPath(rawUrlOrPath)
        return clean.substringAfterLast('/').ifBlank { clean }
    }

    fun extractFilePaths(text: String, diffs: List<FileDiff>): List<String> {
        val found = linkedSetOf<String>()
        diffs.forEach { if (it.file.isNotBlank()) found += it.file }
        filePathRegex.findAll(text).forEach { match ->
            val p = match.groupValues[1]
            if (!p.startsWith("http") && !p.contains("..")) {
                found += p
            }
        }
        return found.toList().take(8)
    }

    fun parseDiffLines(hunk: String): List<ParsedDiffLine> {
        return hunk.lines()
            .filterNot { it.startsWith("---") || it.startsWith("+++") || it.startsWith("@@") || it.isEmpty() }
            .map { line ->
                when {
                    line.startsWith("+") -> ParsedDiffLine(DiffLineKind.ADDED, line)
                    line.startsWith("-") -> ParsedDiffLine(DiffLineKind.REMOVED, line)
                    else -> ParsedDiffLine(DiffLineKind.CONTEXT, line)
                }
            }
    }

    private fun splitTableRow(row: String): List<String> {
        return row.trim().trim('|').split('|').map { it.trim() }
    }
}

object CodeBlockLanguageFormatter {
    fun canonicalLabel(rawLanguage: String): String {
        val norm = rawLanguage.trim().lowercase(java.util.Locale.US)
        return when (norm) {
            "prompt", "master-prompt", "master_prompt" -> "MASTER PROMPT"
            "system-prompt", "system_prompt" -> "SYSTEM PROMPT"
            "kt", "kts", "kotlin" -> "KOTLIN"
            "java" -> "JAVA"
            "py", "python", "python3" -> "PYTHON"
            "sh", "bash", "zsh", "shell" -> "BASH"
            "json", "jsonc" -> "JSON"
            "xml" -> "XML"
            "html", "htm" -> "HTML"
            "svg" -> "SVG"
            "js", "javascript", "mjs", "cjs" -> "JAVASCRIPT"
            "jsx" -> "JSX"
            "ts", "typescript" -> "TYPESCRIPT"
            "tsx" -> "TSX"
            "sql", "sqlite", "postgres", "mysql" -> "SQL"
            "css", "scss" -> norm.uppercase(java.util.Locale.US)
            "md", "markdown" -> "MARKDOWN"
            "" -> "TEXT"
            else -> com.codegram.android.data.ChatCopyButtonPolicy.formatBlockHeaderLabel(rawLanguage)
        }
    }
}

object SyntaxHighlighter {
    private val codeKeywords = setOf(
        // Kotlin / Java / Gradle / Groovy
        "fun", "val", "var", "class", "object", "interface", "enum", "data", "sealed",
        "if", "else", "when", "for", "while", "return", "import", "package", "try", "catch",
        "finally", "throw", "true", "false", "null", "override", "private", "public", "internal",
        "protected", "suspend", "companion", "lateinit", "by", "this", "super", "in", "is", "as",
        "void", "static", "final", "new", "extends", "implements", "plugins", "android",
        "dependencies", "implementation", "testImplementation", "buildTypes", "defaultConfig", "def",
        "boolean", "int", "long", "double", "float", "char", "byte", "short", "abstract",
        // Python
        "from", "elif", "pass", "lambda", "with", "yield", "and", "or", "not", "None", "True", "False",
        "async", "await", "raise", "except", "global", "nonlocal", "assert",
        // JS / TS
        "const", "let", "function", "export", "default", "switch", "case", "break", "continue",
        "type", "struct", "fn", "pub", "mut", "impl", "typeof", "undefined", "instanceof", "extends",
        // Bash
        "echo", "fi", "then", "done", "do", "set", "esac", "local", "exit", "export", "source", "cd", "ls"
    )
    private val sqlKeywordsUpper = setOf(
        "SELECT", "FROM", "WHERE", "CREATE", "TABLE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
        "DELETE", "JOIN", "INNER", "LEFT", "RIGHT", "OUTER", "ON", "AND", "OR", "NOT", "NULL",
        "AS", "ORDER", "BY", "GROUP", "HAVING", "LIMIT", "OFFSET", "DISTINCT", "PRIMARY", "KEY",
        "IF", "EXISTS", "ALTER", "DROP", "INDEX", "UNIQUE", "DEFAULT", "BEGIN", "COMMIT", "ROLLBACK",
        "TEXT", "INTEGER", "REAL", "BLOB", "ASC", "DESC", "UNION", "CASE", "WHEN", "THEN", "ELSE", "END"
    )
    private val cssTokenRegex = Regex(
        """(/\*[\s\S]*?(?:\*/|$))|([.#][A-Za-z_-][A-Za-z0-9_-]*)|([a-z-]+(?=\s*:))|(#[0-9a-fA-F]{3,8}\b)|("(?:[^"\\]|\\.)*(?:"|$)|'(?:[^'\\]|\\.)*(?:'|$))|\b([0-9]+(?:\.[0-9]+)?(?:px|em|rem|%|vh|vw|s|ms)?)\b"""
    )

    fun highlight(code: String, language: String, isDark: Boolean): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        val lang = language.lowercase(java.util.Locale.US).trim()
        val defaultColor = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
        val kwColor = if (isDark) Color(0xFF7AA2F7) else Color(0xFF1D4ED8)
        val strColor = if (isDark) Color(0xFF9ECE6A) else Color(0xFF15803D)
        val commentColor = if (isDark) Color(0xFF6E7A94) else Color(0xFF64748B)
        val numColor = if (isDark) Color(0xFFE0AF68) else Color(0xFFB45309)
        val typeColor = if (isDark) Color(0xFF7DCFFF) else Color(0xFF0369A1)
        val attrColor = if (isDark) Color(0xFFBB9AF7) else Color(0xFF6D28D9)

        val knownCodeLangs = setOf(
            "kt", "kts", "kotlin", "java", "groovy", "gradle",
            "py", "python", "python3",
            "sh", "bash", "zsh", "shell",
            "js", "javascript", "mjs", "cjs", "jsx", "ts", "typescript", "tsx",
            "sql", "sqlite", "postgres", "mysql"
        )
        if (lang in setOf("xml", "html", "htm", "svg")) {
            return scanMarkup(code, defaultColor, kwColor, attrColor, strColor, commentColor)
        }
        if (lang in setOf("json", "jsonc")) {
            return scanJson(code, defaultColor, kwColor, typeColor, strColor, numColor, commentColor)
        }
        if (lang in setOf("css", "scss")) {
            return buildAnnotatedString {
                var cursor = 0
                for (m in cssTokenRegex.findAll(code)) {
                    if (m.range.first > cursor) {
                        val s = length; append(code.substring(cursor, m.range.first))
                        addStyle(SpanStyle(color = defaultColor), s, length)
                    }
                    val s = length; append(m.value)
                    val col = when {
                        m.groups[1] != null -> commentColor
                        m.groups[2] != null -> attrColor
                        m.groups[3] != null -> typeColor
                        m.groups[4] != null -> numColor
                        m.groups[5] != null -> strColor
                        else -> numColor
                    }
                    addStyle(SpanStyle(color = col), s, length)
                    cursor = m.range.last + 1
                }
                if (cursor < code.length) {
                    val s = length; append(code.substring(cursor))
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
            }
        }
        if (lang in setOf("md", "markdown")) {
            return buildAnnotatedString {
                code.split('\n').forEachIndexed { idx, line ->
                    if (idx > 0) append('\n')
                    val s = length; append(line)
                    val t = line.trimStart()
                    val style = when {
                        t.startsWith("#") -> SpanStyle(color = kwColor, fontWeight = FontWeight.SemiBold)
                        t.startsWith("```") -> SpanStyle(color = attrColor)
                        t.startsWith(">") -> SpanStyle(color = commentColor)
                        t.startsWith("- ") || t.startsWith("* ") -> SpanStyle(color = typeColor)
                        else -> SpanStyle(color = defaultColor)
                    }
                    addStyle(style, s, length)
                }
            }
        }
        if (lang !in knownCodeLangs) {
            // Clean monospace fallback for empty or unknown languages.
            return buildAnnotatedString {
                append(code)
                addStyle(SpanStyle(color = defaultColor), 0, code.length)
            }
        }
        val isSql = lang in setOf("sql", "sqlite", "postgres", "mysql")
        val hashIsComment = lang in setOf("py", "python", "python3", "sh", "bash", "zsh", "shell")
        val slashIsComment = !hashIsComment && !isSql
        val dashDashIsComment = isSql
        return scanCode(
            code = code,
            isSql = isSql,
            hashIsComment = hashIsComment,
            slashIsComment = slashIsComment,
            dashDashIsComment = dashDashIsComment,
            defaultColor = defaultColor,
            kwColor = kwColor,
            strColor = strColor,
            commentColor = commentColor,
            numColor = numColor,
            typeColor = typeColor
        )
    }

    private fun scanCode(
        code: String,
        isSql: Boolean,
        hashIsComment: Boolean,
        slashIsComment: Boolean,
        dashDashIsComment: Boolean,
        defaultColor: Color,
        kwColor: Color,
        strColor: Color,
        commentColor: Color,
        numColor: Color,
        typeColor: Color
    ): AnnotatedString = buildAnnotatedString {
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            val next = if (i + 1 < n) code[i + 1] else '\u0000'
            when {
                // Single-line // comment
                slashIsComment && ch == '/' && next == '/' -> {
                    val start = i
                    while (i < n && code[i] != '\n') i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = commentColor), s, length)
                }
                // Block /* ... */ comment (handles unclosed gracefully through EOF)
                (slashIsComment || isSql) && ch == '/' && next == '*' -> {
                    val start = i
                    i += 2
                    while (i < n) {
                        if (code[i] == '*' && i + 1 < n && code[i + 1] == '/') {
                            i += 2
                            break
                        }
                        i++
                    }
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = commentColor), s, length)
                }
                // SQL -- comment
                dashDashIsComment && ch == '-' && next == '-' -> {
                    val start = i
                    while (i < n && code[i] != '\n') i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = commentColor), s, length)
                }
                // Python/Bash # comment
                hashIsComment && ch == '#' -> {
                    val start = i
                    while (i < n && code[i] != '\n') i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = commentColor), s, length)
                }
                // Quoted strings (handles unclosed quotes cleanly through newline/EOF)
                ch == '"' || ch == '\'' || ch == '`' -> {
                    val quote = ch
                    val start = i
                    i++
                    while (i < n) {
                        val c = code[i]
                        if (c == '\\' && i + 1 < n) {
                            i += 2
                            continue
                        }
                        i++
                        if (c == quote) break
                        if (c == '\n' && quote != '`') break
                    }
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = strColor), s, length)
                }
                // Numbers
                ch.isDigit() -> {
                    val start = i
                    while (i < n && (code[i].isDigit() || code[i] == '.' || code[i] == '_' || code[i] == 'x' || code[i] == 'X' || code[i] in 'a'..'f' || code[i] in 'A'..'F')) {
                        i++
                    }
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = numColor), s, length)
                }
                // Identifiers / keywords / types
                ch.isLetter() || ch == '_' -> {
                    val start = i
                    while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                    val word = code.substring(start, i)
                    val isKw = if (isSql) word.uppercase(java.util.Locale.US) in sqlKeywordsUpper else word in codeKeywords
                    val isType = !isKw && word.length > 1 && word[0].isUpperCase()
                    val color = when {
                        isKw -> kwColor
                        isType -> typeColor
                        else -> defaultColor
                    }
                    val s = length; append(word)
                    addStyle(
                        SpanStyle(
                            color = color,
                            fontWeight = if (isKw) FontWeight.Medium else FontWeight.Normal
                        ),
                        s,
                        length
                    )
                }
                else -> {
                    val start = i
                    i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
            }
        }
    }

    private fun scanJson(
        code: String,
        defaultColor: Color,
        kwColor: Color,
        keyColor: Color,
        strColor: Color,
        numColor: Color,
        commentColor: Color
    ): AnnotatedString = buildAnnotatedString {
        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            val next = if (i + 1 < n) code[i + 1] else '\u0000'
            when {
                ch == '/' && next == '/' -> {
                    val start = i
                    while (i < n && code[i] != '\n') i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = commentColor), s, length)
                }
                ch == '"' -> {
                    val start = i
                    i++
                    while (i < n) {
                        val c = code[i]
                        if (c == '\\' && i + 1 < n) {
                            i += 2
                            continue
                        }
                        i++
                        if (c == '"' || c == '\n') break
                    }
                    var probe = i
                    while (probe < n && (code[probe] == ' ' || code[probe] == '\t')) probe++
                    val isKey = probe < n && code[probe] == ':'
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = if (isKey) keyColor else strColor), s, length)
                }
                ch == '-' && next.isDigit() || ch.isDigit() -> {
                    val start = i
                    if (ch == '-') i++
                    while (i < n && (code[i].isDigit() || code[i] == '.')) i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = numColor), s, length)
                }
                ch.isLetter() -> {
                    val start = i
                    while (i < n && code[i].isLetterOrDigit()) i++
                    val word = code.substring(start, i)
                    val s = length; append(word)
                    addStyle(
                        SpanStyle(color = if (word == "true" || word == "false" || word == "null") kwColor else defaultColor),
                        s,
                        length
                    )
                }
                else -> {
                    val s = length; append(ch); i++
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
            }
        }
    }

    private fun scanMarkup(
        code: String,
        defaultColor: Color,
        tagColor: Color,
        attrColor: Color,
        strColor: Color,
        commentColor: Color
    ): AnnotatedString = buildAnnotatedString {
        val n = code.length
        var i = 0
        var insideTag = false
        while (i < n) {
            val ch = code[i]
            when {
                code.startsWith("<!--", i) -> {
                    val close = code.indexOf("-->", i + 4)
                    val end = if (close < 0) n else close + 3
                    val s = length; append(code, i, end)
                    addStyle(SpanStyle(color = commentColor), s, length)
                    i = end
                }
                ch == '<' -> {
                    insideTag = true
                    val start = i
                    i++
                    if (i < n && code[i] == '/') i++
                    while (i < n && (code[i].isLetterOrDigit() || code[i] == ':' || code[i] == '_' || code[i] == '-')) i++
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = tagColor), s, length)
                }
                insideTag && ch == '>' -> {
                    val s = length; append(ch); i++; insideTag = false
                    addStyle(SpanStyle(color = tagColor), s, length)
                }
                insideTag && ch == '/' && i + 1 < n && code[i + 1] == '>' -> {
                    val s = length; append("/>"); i += 2; insideTag = false
                    addStyle(SpanStyle(color = tagColor), s, length)
                }
                insideTag && (ch == '"' || ch == '\'') -> {
                    val quote = ch
                    val start = i
                    i++
                    while (i < n) {
                        val c = code[i++]
                        if (c == quote || c == '\n') break
                    }
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = strColor), s, length)
                }
                insideTag && (ch.isLetter() || ch == '_' || ch == ':') -> {
                    val start = i
                    while (i < n && (code[i].isLetterOrDigit() || code[i] == ':' || code[i] == '_' || code[i] == '-')) i++
                    var probe = i
                    while (probe < n && (code[probe] == ' ' || code[probe] == '\t')) probe++
                    val isAttr = probe < n && code[probe] == '='
                    val s = length; append(code, start, i)
                    addStyle(SpanStyle(color = if (isAttr) attrColor else defaultColor), s, length)
                }
                else -> {
                    val s = length; append(ch); i++
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
            }
        }
    }
}

@Composable
fun ThinkingPill() {
    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "thinkingDots")
    val dot1 by infinite.animateFloat(0.28f, 1f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "d1")
    val dot2 by infinite.animateFloat(0.28f, 1f, infiniteRepeatable(tween(520, delayMillis = 140), RepeatMode.Reverse), label = "d2")
    val dot3 by infinite.animateFloat(0.28f, 1f, infiniteRepeatable(tween(520, delayMillis = 280), RepeatMode.Reverse), label = "d3")
    val sparkleAlpha by infinite.animateFloat(0.55f, 1f, infiniteRepeatable(tween(820), RepeatMode.Reverse), label = "sp")

    Row(
        modifier = Modifier.padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        com.codegram.android.ui.components.CodeGramSvgIcon(
            resId = com.codegram.android.R.drawable.ic_sparkle,
            contentDescription = null,
            size = 13.dp,
            tint = c.textMuted.copy(alpha = sparkleAlpha)
        )
        Text(
            text = "Thinking\u2026",
            color = c.textMuted,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(3.5.dp).alpha(dot1).clip(CircleShape).background(c.textMuted))
            Box(Modifier.size(3.5.dp).alpha(dot2).clip(CircleShape).background(c.textMuted))
            Box(Modifier.size(3.5.dp).alpha(dot3).clip(CircleShape).background(c.textMuted))
        }
    }
}

/**
 * Zero-blink live-only word-by-word pacer around [RichMarkdownView].
 * - Pure crisp alpha = 1f word pacing with zero per-frame alpha or offset loops.
 * - Every word renders immediately at crisp alpha = 1f on calm cadence (62ms word, 130ms heading, 95ms break).
 * - Never re-animates history/persisted messages, thread switches, or screen rotations.
 * - Immediately freezes on Stop/Cancel/Error; smoothly drains queued words on TurnDone.
 */
@Composable
fun LiveStreamingMarkdownBlock(
    messageId: String,
    text: String,
    isStreaming: Boolean,
    isStoppedOrErrored: Boolean = false,
    startedFromBlank: Boolean = false,
    onOpenFile: (String) -> Unit = {},
    onRevealedLengthChanged: ((Int) -> Unit)? = null,
    onRevealActiveChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalCodeGramReduceMotion.current
    val everStreamedHere = remember(messageId) { mutableStateOf(isStreaming) }
    if (isStreaming && !isStoppedOrErrored) {
        everStreamedHere.value = true
    }

    val units = remember(text) {
        if (everStreamedHere.value && !reduceMotion) {
            StreamingWordPacer.splitUnits(text)
        } else {
            emptyList()
        }
    }
    var revealedCount by remember(messageId) {
        mutableIntStateOf(
            if (everStreamedHere.value && !reduceMotion) {
                StreamingWordPacer.initialRevealedUnitCount(
                    text = text,
                    isStreaming = isStreaming,
                    units = units,
                    startedFromBlank = startedFromBlank
                )
            } else {
                0
            }
        )
    }
    var frozenEndOffset by remember(messageId) { mutableIntStateOf(-1) }
    var lastReportedRevealing by remember(messageId) { mutableStateOf(false) }

    val hasBacklog = everStreamedHere.value && !reduceMotion && revealedCount < units.size
    val mode = StreamingWordPacer.resolveRevealMode(
        isStreaming = isStreaming,
        everStreamedHere = everStreamedHere.value,
        wasStoppedOrErrored = isStoppedOrErrored,
        reduceMotion = reduceMotion,
        hasBacklog = hasBacklog
    )
    val isVisuallyRevealing = mode == StreamRevealMode.LIVE_PROGRESSIVE || mode == StreamRevealMode.DRAIN_ON_DONE

    val latestUnits by rememberUpdatedState(units)
    val latestText by rememberUpdatedState(text)
    val latestOnRevealedLen by rememberUpdatedState(onRevealedLengthChanged)
    val latestOnRevealActive by rememberUpdatedState(onRevealActiveChanged)

    // Fire onRevealActiveChanged strictly on false -> true or true -> false edge transitions.
    LaunchedEffect(messageId, isVisuallyRevealing) {
        if (lastReportedRevealing != isVisuallyRevealing) {
            lastReportedRevealing = isVisuallyRevealing
            latestOnRevealActive?.invoke(isVisuallyRevealing)
        }
    }

    // Capture exact visual prefix immediately on Stop / Cancel / Error.
    if (mode == StreamRevealMode.FROZEN_ON_STOP && frozenEndOffset < 0) {
        val currentEnd = when {
            revealedCount <= 0 -> 0
            units.isEmpty() -> text.length
            else -> units[(revealedCount - 1).coerceIn(0, units.lastIndex)].endOffset
        }
        frozenEndOffset = currentEnd.coerceIn(0, text.length)
    }

    // Key strictly on stable flags (never on `text`), so incoming chunks never cancel delay(62ms).
    LaunchedEffect(messageId, isVisuallyRevealing, isStreaming, isStoppedOrErrored, reduceMotion) {
        when (mode) {
            StreamRevealMode.STATIC_IMMEDIATE -> {
                if (everStreamedHere.value) {
                    revealedCount = latestUnits.size
                }
            }
            StreamRevealMode.FROZEN_ON_STOP -> Unit
            StreamRevealMode.LIVE_PROGRESSIVE,
            StreamRevealMode.DRAIN_ON_DONE -> {
                val draining = (mode == StreamRevealMode.DRAIN_ON_DONE)
                while (true) {
                    val curUnits = latestUnits
                    val curText = latestText
                    if (revealedCount > curUnits.size) {
                        revealedCount = curUnits.size
                    }
                    if (revealedCount < curUnits.size) {
                        val remaining = curUnits.size - revealedCount
                        val pace = StreamingWordPacer.pacingFor(
                            kind = curUnits[revealedCount].kind,
                            remainingUnits = remaining,
                            isDrainingOnDone = draining
                        )
                        val nextCount = minOf(curUnits.size, revealedCount + pace.batchCount)
                        revealedCount = nextCount
                        val endOff = curUnits[nextCount - 1].endOffset.coerceAtMost(curText.length)
                        latestOnRevealedLen?.invoke(endOff)
                        delay(pace.delayMs)
                    } else if (draining) {
                        break
                    } else {
                        delay(20L)
                    }
                }
            }
        }
    }

    val displayedText = when (mode) {
        StreamRevealMode.STATIC_IMMEDIATE -> text
        StreamRevealMode.FROZEN_ON_STOP -> {
            val end = if (frozenEndOffset >= 0) frozenEndOffset else text.length
            text.substring(0, end.coerceIn(0, text.length))
        }
        StreamRevealMode.LIVE_PROGRESSIVE,
        StreamRevealMode.DRAIN_ON_DONE -> {
            if (revealedCount <= 0 || units.isEmpty()) {
                ""
            } else {
                val safeEnd = units[(revealedCount - 1).coerceIn(0, units.lastIndex)].endOffset
                text.substring(0, safeEnd.coerceIn(0, text.length))
            }
        }
    }

    if (displayedText.isNotEmpty()) {
        RichMarkdownView(
            text = displayedText,
            isStreaming = isStreaming,
            modifier = modifier,
            onOpenFile = onOpenFile
        )
    }
}

@Composable
fun RichMarkdownView(
    text: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    onOpenFile: (String) -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val blocks = remember(text) { MarkdownParser.parseBlocks(text) }
    val primaryColor = if (c.isDark) Color(0xFFEAF0FA) else Color(0xFF1A202C)
    val secondaryColor = if (c.isDark) Color(0xFF9FB0CC) else Color(0xFF475569)
    val accentColor = c.accent
    val tableBg = if (c.isDark) Color(0xFF060E26) else Color(0xFFF4F7FB)
    val tableHeaderBg = if (c.isDark) Color(0xFF0B1944) else Color(0xFFE8EEF7)

    Column(modifier = modifier.fillMaxWidth()) {
        blocks.forEachIndexed { idx, block ->
            val prev = if (idx > 0) blocks[idx - 1] else null
            val topGap = when {
                idx == 0 -> 0.dp
                block is MarkdownBlock.Heading -> 16.dp
                prev is MarkdownBlock.Heading -> 6.dp
                block is MarkdownBlock.BulletItem && prev is MarkdownBlock.BulletItem -> 6.dp
                block is MarkdownBlock.NumberedItem && prev is MarkdownBlock.NumberedItem -> 6.dp
                else -> 12.dp
            }
            if (topGap > 0.dp) Spacer(modifier = Modifier.height(topGap))
            when (block) {
                is MarkdownBlock.Heading -> {
                    val (size, weight) = when (block.level) {
                        1 -> 20.sp to FontWeight.Bold
                        2 -> 18.sp to FontWeight.SemiBold
                        3 -> 16.sp to FontWeight.SemiBold
                        4 -> 15.sp to FontWeight.SemiBold
                        5 -> 14.5.sp to FontWeight.SemiBold
                        else -> 14.sp to FontWeight.SemiBold
                    }
                    InlineLinkedText(
                        raw = block.text,
                        isDark = c.isDark,
                        defaultColor = primaryColor,
                        accentColor = accentColor,
                        fontSize = size,
                        lineHeight = size * 1.4f,
                        fontWeight = weight,
                        onOpenFile = onOpenFile
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    FencedCodeBlockCard(language = block.language, code = block.code)
                }
                is MarkdownBlock.Blockquote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .background(
                                if (c.isDark) Color(0xFF0A1432) else Color(0xFFF1F5FB),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(vertical = 9.dp, horizontal = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(accentColor, RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        InlineLinkedText(
                            raw = block.text,
                            isDark = c.isDark,
                            defaultColor = secondaryColor,
                            accentColor = accentColor,
                            fontSize = 14.5.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile
                        )
                    }
                }
                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier.padding(start = (block.indentLevel * 14).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier.width(18.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Text(
                                text = "\u2022",
                                color = accentColor,
                                fontSize = 15.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        InlineLinkedText(
                            raw = block.text,
                            isDark = c.isDark,
                            defaultColor = primaryColor,
                            accentColor = accentColor,
                            fontSize = 15.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${block.number}.",
                            color = accentColor,
                            fontSize = 15.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.widthIn(min = 24.dp).padding(end = 6.dp)
                        )
                        InlineLinkedText(
                            raw = block.text,
                            isDark = c.isDark,
                            defaultColor = primaryColor,
                            accentColor = accentColor,
                            fontSize = 15.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownBlock.TableBlock -> {
                    MarkdownTableCard(
                        headers = block.headers,
                        rows = block.rows,
                        primaryColor = primaryColor,
                        secondaryColor = secondaryColor,
                        accentColor = accentColor,
                        tableBg = tableBg,
                        tableHeaderBg = tableHeaderBg,
                        onOpenFile = onOpenFile
                    )
                }
                is MarkdownBlock.Paragraph -> {
                    InlineLinkedText(
                        raw = block.text,
                        isDark = c.isDark,
                        defaultColor = primaryColor,
                        accentColor = accentColor,
                        fontSize = 15.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Normal,
                        onOpenFile = onOpenFile
                    )
                }
            }
        }
    }
}

/**
 * Option 1 (Chat mode) — borderless Liquid Shimmer Text row.
 * Morphing/rotating 4-point SVG sparkle + continuous metallic gradient sweep (2100ms) + monospace elapsed timer.
 */
@Composable
fun LiquidShimmerIndicatorRow(
    state: StreamingIndicatorState.LiquidShimmerIndicator,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    var elapsedSec by remember(state.startedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(state.startedAtMs) {
        val origin = if (state.startedAtMs > 0L) state.startedAtMs else System.currentTimeMillis()
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - origin) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val infinite = rememberInfiniteTransition(label = "liquidShimmerChat")
    val shimmerX by infinite.animateFloat(
        initialValue = -220f,
        targetValue = 780f,
        animationSpec = infiniteRepeatable(tween(2100, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerSweepX"
    )
    val sparkleScale by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "sparkleScale"
    )
    val sparkleRot by infinite.animateFloat(
        initialValue = -16f,
        targetValue = 16f,
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "sparkleRot"
    )

    val shimmerColors = if (c.isDark) {
        listOf(
            Color(0xFF64748B),
            Color(0xFFE2F1FF),
            Color(0xFF60A5FA),
            Color(0xFF64748B)
        )
    } else {
        listOf(
            Color(0xFF475569),
            Color(0xFF1D4ED8),
            Color(0xFF3B82F6),
            Color(0xFF475569)
        )
    }
    val shimmerBrush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(shimmerX - 200f, 0f),
        end = Offset(shimmerX + 200f, 0f)
    )
    val sparkleTint = if (c.isDark) Color(0xFF60A5FA) else c.accent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = state.opensDetails, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CodeGramSvgIcon(
            resId = R.drawable.ic_sparkle,
            contentDescription = null,
            size = 18.dp,
            tint = sparkleTint,
            modifier = Modifier.graphicsLayer {
                scaleX = sparkleScale
                scaleY = sparkleScale
                rotationZ = sparkleRot
            }
        )
        AnimatedContent(
            targetState = state.label,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            modifier = Modifier.weight(1f),
            label = "liquidShimmerLabel"
        ) { label ->
            Text(
                text = label,
                style = TextStyle(
                    brush = shimmerBrush,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "${elapsedSec}s",
            color = c.textMuted.copy(alpha = 0.85f),
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Option 5 (Task mode) — borderless 3x3 micro-LED Dot Matrix Wave row (Pro Dev style).
 * Diagonal cascade wave via Compose Canvas + crisp monospace stage label + elapsed timer.
 */
/**
 * Option 5: Crisp 3x3 Sapphire Dot Matrix Wave + continuous Neon Sapphire Glint sweep
 * directly on 100% real `agy` thought text (maxLines = 2, trailing `...`, 180ms fade swap).
 * When no real thought has arrived yet, renders ONLY the 3x3 sapphire dot matrix (zero fake text).
 */
@Composable
fun MatrixNeonGlintThoughtRow(
    realThoughtText: String,
    modifier: Modifier = Modifier,
    liveStatusText: String = "",
    startedAtMs: Long = 0L,
    liveStatusFlow: StateFlow<String>? = null,
    startedAtMsFlow: StateFlow<Long>? = null
) {
    val c = CodeGramThemeTokens.colors
    val collectedStatus = if (liveStatusFlow != null) liveStatusFlow.collectAsState().value else liveStatusText
    val collectedStartedAt = if (startedAtMsFlow != null) {
        val v = startedAtMsFlow.collectAsState().value
        if (v > 0L) v else startedAtMs
    } else {
        startedAtMs
    }
    var elapsedSec by remember(collectedStartedAt) { mutableLongStateOf(0L) }
    LaunchedEffect(collectedStartedAt, collectedStatus.isNotBlank()) {
        if (collectedStatus.isNotBlank()) {
            val origin = if (collectedStartedAt > 0L) collectedStartedAt else System.currentTimeMillis()
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - origin) / 1000L).coerceAtLeast(0L)
                delay(1_000L)
            }
        }
    }
    val infinite = rememberInfiniteTransition(label = "matrixNeonGlint")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "matrixWavePhase"
    )
    val glintShift by infinite.animateFloat(
        initialValue = -220f,
        targetValue = 820f,
        animationSpec = infiniteRepeatable(tween(1850, easing = LinearEasing), RepeatMode.Restart),
        label = "neonGlintSweep"
    )

    val mutedDot = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.28f) else Color(0xFF94A3B8).copy(alpha = 0.35f)
    val brightDot = if (c.isDark) Color(0xFFBFDBFE) else Color(0xFF2563EB)
    val glintBrush = if (c.isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF7E92B8),
                Color(0xFF38BDF8),
                Color(0xFFFFFFFF),
                Color(0xFF7E92B8)
            ),
            start = Offset(glintShift, 0f),
            end = Offset(glintShift + 260f, 0f)
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF475569),
                Color(0xFF2563EB),
                Color(0xFF0F172A),
                Color(0xFF475569)
            ),
            start = Offset(glintShift, 0f),
            end = Offset(glintShift + 260f, 0f)
        )
    }

    val showPlainLiveStatus = collectedStatus.isNotBlank()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = if (showPlainLiveStatus) Alignment.CenterVertically else Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .padding(top = if (showPlainLiveStatus) 0.dp else 2.dp)
                    .size(18.dp)
            ) {
                val dotPx = 4.dp.toPx()
                val gapPx = 3.dp.toPx()
                val radiusPx = dotPx / 2f
                for (row in 0..2) {
                    for (col in 0..2) {
                        val diag = row + col
                        val wave = ((sin((phase * 2.0 * PI) - (diag * 0.85)) + 1.0) / 2.0).toFloat()
                        val dotColor = lerp(mutedDot, brightDot, wave)
                        val cx = col * (dotPx + gapPx) + radiusPx
                        val cy = row * (dotPx + gapPx) + radiusPx
                        drawCircle(
                            color = dotColor,
                            radius = radiusPx * (0.82f + 0.20f * wave),
                            center = Offset(cx, cy)
                        )
                    }
                }
            }
            if (showPlainLiveStatus) {
                Text(
                    text = collectedStatus,
                    color = c.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${elapsedSec}s",
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            } else if (realThoughtText.isNotBlank()) {
                AnimatedContent(
                    targetState = realThoughtText,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                    modifier = Modifier.weight(1f),
                    label = "realThoughtHoldSwap"
                ) { thought ->
                    Text(
                        text = thought,
                        style = TextStyle(
                            brush = glintBrush,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (showPlainLiveStatus && realThoughtText.isNotBlank()) {
            AnimatedContent(
                targetState = realThoughtText,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                modifier = Modifier.padding(start = 28.dp),
                label = "chatRealThoughtBelowStatus"
            ) { thought ->
                Text(
                    text = thought,
                    style = TextStyle(
                        brush = glintBrush,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun DotMatrixWaveIndicatorRow(
    state: StreamingIndicatorState.DotMatrixWaveIndicator,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    var elapsedSec by remember(state.startedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(state.startedAtMs) {
        val origin = if (state.startedAtMs > 0L) state.startedAtMs else System.currentTimeMillis()
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - origin) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val infinite = rememberInfiniteTransition(label = "dotMatrixWave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "matrixPhase"
    )

    val mutedDot = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.28f) else Color(0xFF94A3B8).copy(alpha = 0.35f)
    val brightDot = if (c.isDark) Color(0xFFE0F2FE) else Color(0xFF2563EB)
    val stageColor = if (c.isDark) Color(0xFFCBD5E1) else Color(0xFF1E293B)
    val timerColor = if (c.isDark) Color(0xFF60A5FA) else c.accent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 3x3 micro-LED dot matrix: 4dp dots with 3dp spacing = 18dp total
        Canvas(modifier = Modifier.size(18.dp)) {
            val dotPx = 4.dp.toPx()
            val gapPx = 3.dp.toPx()
            val radiusPx = dotPx / 2f
            for (row in 0..2) {
                for (col in 0..2) {
                    val diag = row + col
                    val wave = ((sin((phase * 2.0 * PI) - (diag * 0.85)) + 1.0) / 2.0).toFloat()
                    val dotColor = lerp(mutedDot, brightDot, wave)
                    val cx = col * (dotPx + gapPx) + radiusPx
                    val cy = row * (dotPx + gapPx) + radiusPx
                    drawCircle(
                        color = dotColor,
                        radius = radiusPx * (0.82f + 0.20f * wave),
                        center = Offset(cx, cy)
                    )
                }
            }
        }
        AnimatedContent(
            targetState = state.stageLabel,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            modifier = Modifier.weight(1f),
            label = "dotMatrixStage"
        ) { stage ->
            Text(
                text = stage,
                color = stageColor,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "${elapsedSec}s",
            color = timerColor,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InlineLinkedText(
    raw: String,
    isDark: Boolean,
    defaultColor: Color,
    accentColor: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val styled = remember(raw, isDark, defaultColor, accentColor, fontWeight) {
        buildInlineStyled(raw, isDark, defaultColor, accentColor, fontWeight)
    }
    ClickableText(
        text = styled,
        style = androidx.compose.ui.text.TextStyle(
            color = defaultColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight
        ),
        modifier = modifier,
        onClick = { offset ->
            val webLink = styled.getStringAnnotations(tag = "URL_LINK", start = offset, end = offset).firstOrNull()
            if (webLink != null) {
                val safeUrl = ExternalUrlPolicy.sanitize(webLink.item)
                if (safeUrl != null) {
                    if (!ExternalUrlDispatcher.openManual(context, safeUrl)) {
                        runCatching { uriHandler.openUri(safeUrl) }
                    }
                }
                return@ClickableText
            }
            styled.getStringAnnotations(tag = "FILE_LINK", start = offset, end = offset)
                .firstOrNull()?.let { ann ->
                    onOpenFile(ann.item)
                }
        }
    )
}

object MarkdownTableFormatter {
    fun toMarkdown(headers: List<String>, rows: List<List<String>>): String = buildString {
        if (headers.isNotEmpty()) {
            append("| ").append(headers.joinToString(" | ")).append(" |")
            append('\n')
            append("| ").append(headers.joinToString(" | ") { "---" }).append(" |")
        }
        for (row in rows) {
            if (isNotEmpty()) append('\n')
            append("| ").append(row.joinToString(" | ")).append(" |")
        }
    }

    fun rowToText(row: List<String>): String = row.joinToString(" | ")
}

object CodeLineSearchHelper {
    /** Returns 1-based line numbers and matching lines (case-insensitive). */
    fun filterMatchingLines(code: String, query: String): List<Pair<Int, String>> {
        val lines = code.split('\n')
        val q = query.trim()
        if (q.isEmpty()) return lines.mapIndexed { idx, line -> (idx + 1) to line }
        return buildList {
            lines.forEachIndexed { idx, line ->
                if (line.contains(q, ignoreCase = true)) {
                    add((idx + 1) to line)
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    primaryColor: Color,
    secondaryColor: Color,
    accentColor: Color,
    tableBg: Color,
    tableHeaderBg: Color,
    onOpenFile: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var tableCopied by remember { mutableStateOf(false) }
    var copiedRowIdx by remember { mutableIntStateOf(-1) }
    val emerald = Color(0xFF10B981)

    LaunchedEffect(tableCopied) {
        if (tableCopied) {
            delay(1_600L)
            tableCopied = false
        }
    }
    LaunchedEffect(copiedRowIdx) {
        if (copiedRowIdx >= 0) {
            delay(1_400L)
            copiedRowIdx = -1
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .background(tableBg)
    ) {
        DisableSelection {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tableHeaderBg.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${rows.size} rows \u00B7 ${headers.size} cols",
                    color = c.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(MarkdownTableFormatter.toMarkdown(headers, rows)))
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            tableCopied = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = if (tableCopied) R.drawable.ic_check else R.drawable.ic_copy,
                        contentDescription = if (tableCopied) "Table copied" else "Copy table",
                        size = 13.dp,
                        tint = if (tableCopied) emerald else c.textMuted
                    )
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Row(modifier = Modifier.background(tableHeaderBg), verticalAlignment = Alignment.CenterVertically) {
                headers.forEach { header ->
                    InlineLinkedText(
                        raw = header,
                        isDark = c.isDark,
                        defaultColor = primaryColor,
                        accentColor = accentColor,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        onOpenFile = onOpenFile,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).width(128.dp)
                    )
                }
                Spacer(modifier = Modifier.width(34.dp))
            }
            rows.forEachIndexed { rIdx, row ->
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    row.forEach { cell ->
                        InlineLinkedText(
                            raw = cell,
                            isDark = c.isDark,
                            defaultColor = secondaryColor,
                            accentColor = accentColor,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp).width(128.dp)
                        )
                    }
                    DisableSelection {
                        val isRowCopied = copiedRowIdx == rIdx
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    clipboard.setText(AnnotatedString(MarkdownTableFormatter.rowToText(row)))
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    copiedRowIdx = rIdx
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                resId = if (isRowCopied) R.drawable.ic_check else R.drawable.ic_copy,
                                contentDescription = if (isRowCopied) "Row copied" else "Copy row",
                                size = 12.5.dp,
                                tint = if (isRowCopied) emerald else c.textMuted.copy(alpha = 0.72f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FencedCodeBlockCard(language: String, code: String) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    var showLineNumbers by remember { mutableStateOf(false) }
    var wrapLines by remember { mutableStateOf(false) }
    var showFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

    val highlighted = remember(code, language, c.isDark) {
        SyntaxHighlighter.highlight(code, language, c.isDark)
    }
    val lineCount = remember(code) { code.count { it == '\n' } + 1 }
    val cardBg = if (c.isDark) Color(0xFF060E26) else Color(0xFFF4F7FB)
    val headerBg = if (c.isDark) Color(0xFF0B1944) else Color(0xFFE8EEF7)
    val borderCol = if (c.isDark) Color(0xFF1B2D63) else Color(0xFFCBD5E1)
    val emerald = Color(0xFF10B981)
    val gutterColor = if (c.isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
    val headerLabelColor = if (c.isDark) Color(0xFF9FB4DA) else Color(0xFF475569)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = CodeBlockLanguageFormatter.canonicalLabel(language),
                        color = headerLabelColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).padding(end = 6.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CodeHeaderActionChip(
                            iconRes = R.drawable.ic_line_numbers,
                            label = "Lines",
                            active = showLineNumbers,
                            onClick = { showLineNumbers = !showLineNumbers }
                        )
                        CodeHeaderActionChip(
                            iconRes = R.drawable.ic_text_wrap,
                            label = "Wrap",
                            active = wrapLines,
                            onClick = { wrapLines = !wrapLines }
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showFullscreen = true },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_fullscreen,
                                contentDescription = "Expand code viewer",
                                size = 13.dp,
                                tint = headerLabelColor
                            )
                        }
                        AnimatedContent(
                            targetState = copied,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                            label = "copyCodeMorph"
                        ) { isCopied ->
                            Row(
                                modifier = Modifier
                                    .pressScaleAnimation(pressedScale = 0.92f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        clipboard.setText(AnnotatedString(code))
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        copied = true
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(
                                    resId = if (isCopied) R.drawable.ic_check else R.drawable.ic_copy,
                                    contentDescription = if (isCopied) "Copied" else "Copy code",
                                    size = 13.dp,
                                    tint = if (isCopied) emerald else headerLabelColor
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isCopied) "Copied" else "Copy",
                                    color = if (isCopied) emerald else headerLabelColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(borderCol)
            )
            val bodyModifier = if (wrapLines) {
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)
            } else {
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 12.dp)
            }
            Row(modifier = bodyModifier, verticalAlignment = Alignment.Top) {
                if (showLineNumbers) {
                    DisableSelection {
                        val gutterText = remember(lineCount) {
                            (1..lineCount).joinToString("\n")
                        }
                        Text(
                            text = gutterText,
                            color = gutterColor,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                    }
                }
                Text(
                    text = highlighted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    softWrap = wrapLines,
                    modifier = if (wrapLines) Modifier.weight(1f) else Modifier
                )
            }
        }
    }

    if (showFullscreen) {
        FullscreenCodeViewerDialog(
            language = language,
            code = code,
            onDismiss = { showFullscreen = false }
        )
    }
}

@Composable
private fun FullscreenCodeViewerDialog(
    language: String,
    code: String,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var query by remember { mutableStateOf("") }
    var showLineNumbers by remember { mutableStateOf(true) }
    var wrapLines by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600L)
            copied = false
        }
    }

    val allLineCount = remember(code) { code.count { it == '\n' } + 1 }
    val filteredLines = remember(code, query) { CodeLineSearchHelper.filterMatchingLines(code, query) }
    val displayCode = remember(filteredLines) { filteredLines.joinToString("\n") { it.second } }
    val gutterText = remember(filteredLines) { filteredLines.joinToString("\n") { it.first.toString() } }
    val highlighted = remember(displayCode, language, c.isDark) {
        SyntaxHighlighter.highlight(displayCode, language, c.isDark)
    }
    val bgCol = if (c.isDark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val barCol = if (c.isDark) Color(0xFF0A1638) else Color(0xFFF1F5FB)
    val emerald = Color(0xFF10B981)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .padding(horizontal = 10.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(1.dp, if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.34f) else c.border, RoundedCornerShape(18.dp))
                .background(bgCol)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(barCol)
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = CodeBlockLanguageFormatter.canonicalLabel(language),
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (query.isBlank()) "$allLineCount lines" else "${filteredLines.size}/$allLineCount matches",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                CodeHeaderActionChip(R.drawable.ic_line_numbers, "Lines", showLineNumbers) { showLineNumbers = !showLineNumbers }
                Spacer(modifier = Modifier.width(4.dp))
                CodeHeaderActionChip(R.drawable.ic_text_wrap, "Wrap", wrapLines) { wrapLines = !wrapLines }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            clipboard.setText(AnnotatedString(code))
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            copied = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                        contentDescription = if (copied) "Copied" else "Copy code",
                        size = 18.dp,
                        tint = if (copied) emerald else c.textPrimary
                    )
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_close,
                        contentDescription = "Close code viewer",
                        size = 19.dp,
                        tint = c.textPrimary
                    )
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF060E26) else Color(0xFFF8FAFC))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_search, "Search code", size = 16.dp, tint = c.textMuted)
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Filter lines...", color = c.textMuted, fontSize = 12.5.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier.size(28.dp).clip(CircleShape).clickable { query = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_close, "Clear search", size = 14.dp, tint = c.textMuted)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
            val bodyScroll = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
            val innerRowMod = if (wrapLines) {
                bodyScroll.padding(12.dp)
            } else {
                bodyScroll.horizontalScroll(rememberScrollState()).padding(12.dp)
            }
            Row(modifier = innerRowMod, verticalAlignment = Alignment.Top) {
                if (showLineNumbers && filteredLines.isNotEmpty()) {
                    DisableSelection {
                        Text(
                            text = gutterText,
                            color = c.textMuted.copy(alpha = 0.72f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                }
                Text(
                    text = if (filteredLines.isEmpty()) AnnotatedString("No matching lines.") else highlighted,
                    color = if (filteredLines.isEmpty()) c.textMuted else Color.Unspecified,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    softWrap = wrapLines,
                    modifier = if (wrapLines) Modifier.weight(1f) else Modifier
                )
            }
        }
    }
}

@Composable
private fun CodeHeaderActionChip(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val tint = if (active) c.accent else if (c.isDark) Color(0xFF9FB4DA) else Color(0xFF475569)
    val bg = if (active) c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else Color.Transparent
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(resId = iconRes, contentDescription = label, size = 13.dp, tint = tint)
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

private data class ParsedMarkdownLink(
    val label: String,
    val target: String,
    val endIndex: Int
)

private fun parseMarkdownLinkAt(text: String, start: Int): ParsedMarkdownLink? {
    val n = text.length
    if (start >= n || text[start] != '[') return null
    var j = start + 1
    var bracketDepth = 1
    while (j < n && bracketDepth > 0) {
        val ch = text[j]
        if (ch == '\\' && j + 1 < n) {
            j += 2
            continue
        }
        if (ch == '`') {
            val closeTick = text.indexOf('`', j + 1)
            if (closeTick < 0) return null
            j = closeTick + 1
            continue
        }
        if (ch == '[') bracketDepth++
        else if (ch == ']') bracketDepth--
        j++
    }
    if (bracketDepth != 0 || j >= n || text[j] != '(') return null
    val labelRaw = text.substring(start + 1, j - 1)
    if (labelRaw.contains("\n\n")) return null

    var k = j + 1
    while (k < n && text[k].isWhitespace()) k++
    if (k >= n) return null

    val rawTarget: String
    val endIndex: Int
    if (text[k] == '<') {
        val closeAngle = text.indexOf('>', k + 1)
        if (closeAngle < 0) return null
        val insideAngle = text.substring(k + 1, closeAngle)
        var afterAngle = closeAngle + 1
        while (afterAngle < n && text[afterAngle] != ')') {
            if (text[afterAngle] == '\n' && afterAngle + 1 < n && text[afterAngle + 1] == '\n') return null
            afterAngle++
        }
        if (afterAngle >= n) return null
        rawTarget = insideAngle
        endIndex = afterAngle + 1
    } else {
        var parenDepth = 1
        var p = k
        while (p < n && parenDepth > 0) {
            val ch = text[p]
            if (ch == '\\' && p + 1 < n) {
                p += 2
                continue
            }
            if (ch == '\n' && p + 1 < n && text[p + 1] == '\n') return null
            if (ch == '(') parenDepth++
            else if (ch == ')') parenDepth--
            p++
        }
        if (parenDepth != 0) return null
        rawTarget = text.substring(k, p - 1)
        endIndex = p
    }

    val cleanedTarget = cleanLinkTarget(rawTarget) ?: return null
    val label = labelRaw.replace(Regex("""\s*\n\s*"""), " ").trim()
    return ParsedMarkdownLink(label = label, target = cleanedTarget, endIndex = endIndex)
}

private fun findMarkdownLinkEnd(text: String, start: Int): Int =
    parseMarkdownLinkAt(text, start)?.endIndex ?: -1

private fun cleanLinkTarget(raw: String): String? {
    var s = raw.trim()
    if (s.isEmpty()) return null
    // Strip optional CommonMark title ("title" or 'title') after whitespace
    val titleSplit = Regex("""\s+(?:"[^"]*"|'[^']*')\s*$""").find(s)
    if (titleSplit != null) {
        s = s.substring(0, titleSplit.range.first).trim()
    }
    // Collapse line-wrap whitespace inside wrapped URLs (never turn mid-URL prose into a link)
    if (s.contains('\n')) {
        s = s.replace(Regex("""\s*\n\s*"""), "")
    }
    if (s.any { it.isWhitespace() }) return null
    return when {
        s.startsWith("https://") || s.startsWith("http://") || s.startsWith("file://") -> s
        else -> null
    }
}

/**
 * Pure JVM formatter for simple inline LaTeX tokens (`$GL_n$`, `$\lambda = 1/4$`, `\frac{1}{4}`, etc.).
 * Strictly leaves prices (`$5`, `$5 and $10`, `$5-$10`) and shell variables (`$HOME`, `$HOME/$USER`) untouched.
 */
object InlineMathFormatter {
    private val LATEX_COMMANDS: Map<String, String> = mapOf(
        // Greek lowercase
        "alpha" to "\u03B1",
        "beta" to "\u03B2",
        "gamma" to "\u03B3",
        "delta" to "\u03B4",
        "epsilon" to "\u03B5",
        "varepsilon" to "\u03B5",
        "zeta" to "\u03B6",
        "eta" to "\u03B7",
        "theta" to "\u03B8",
        "vartheta" to "\u03D1",
        "iota" to "\u03B9",
        "kappa" to "\u03BA",
        "lambda" to "\u03BB",
        "mu" to "\u03BC",
        "nu" to "\u03BD",
        "xi" to "\u03BE",
        "pi" to "\u03C0",
        "rho" to "\u03C1",
        "sigma" to "\u03C3",
        "tau" to "\u03C4",
        "upsilon" to "\u03C5",
        "phi" to "\u03C6",
        "varphi" to "\u03C6",
        "chi" to "\u03C7",
        "psi" to "\u03C8",
        "omega" to "\u03C9",
        // Greek uppercase
        "Gamma" to "\u0393",
        "Delta" to "\u0394",
        "Theta" to "\u0398",
        "Lambda" to "\u039B",
        "Xi" to "\u039E",
        "Pi" to "\u03A0",
        "Sigma" to "\u03A3",
        "Upsilon" to "\u03A5",
        "Phi" to "\u03A6",
        "Psi" to "\u03A8",
        "Omega" to "\u03A9",
        // Relations & operators
        "leq" to "\u2264",
        "le" to "\u2264",
        "geq" to "\u2265",
        "ge" to "\u2265",
        "neq" to "\u2260",
        "ne" to "\u2260",
        "approx" to "\u2248",
        "equiv" to "\u2261",
        "sim" to "\u223C",
        "propto" to "\u221D",
        "times" to "\u00D7",
        "cdot" to "\u00B7",
        "div" to "\u00F7",
        "pm" to "\u00B1",
        "mp" to "\u2213",
        "infty" to "\u221E",
        "to" to "\u2192",
        "rightarrow" to "\u2192",
        "leftarrow" to "\u2190",
        "leftrightarrow" to "\u2194",
        "Rightarrow" to "\u21D2",
        "implies" to "\u21D2",
        "Leftarrow" to "\u21D0",
        "Leftrightarrow" to "\u21D4",
        "iff" to "\u21D4",
        "mapsto" to "\u21A6",
        "in" to "\u2208",
        "notin" to "\u2209",
        "subset" to "\u2282",
        "subseteq" to "\u2286",
        "supset" to "\u2283",
        "supseteq" to "\u2287",
        "cup" to "\u222A",
        "cap" to "\u2229",
        "setminus" to "\u2216",
        "emptyset" to "\u2205",
        "varnothing" to "\u2205",
        "forall" to "\u2200",
        "exists" to "\u2203",
        "partial" to "\u2202",
        "nabla" to "\u2207",
        "sum" to "\u2211",
        "prod" to "\u220F",
        "int" to "\u222B",
        "angle" to "\u2220",
        "perp" to "\u22A5",
        "parallel" to "\u2225",
        "degree" to "\u00B0",
        "circ" to "\u2218",
        "ldots" to "\u2026",
        "dots" to "\u2026",
        "cdots" to "\u2026",
        "quad" to " ",
        "qquad" to " ",
        "left" to "",
        "right" to "",
        "big" to "",
        "Big" to "",
        "bigg" to "",
        "Bigg" to ""
    )

    private val BLACKBOARD_BOLD: Map<String, String> = mapOf(
        "R" to "\u211D",
        "Z" to "\u2124",
        "N" to "\u2115",
        "Q" to "\u211A",
        "C" to "\u2102"
    )

    private val PLAIN_FUNC_COMMANDS = setOf(
        "log", "ln", "exp", "sin", "cos", "tan", "cot", "sec", "csc",
        "lim", "max", "min", "sup", "inf", "det", "dim", "ker", "deg",
        "gcd", "lcm", "mod", "rank", "tr", "span", "sgn", "arg", "hom", "im"
    )

    private val UNWRAP_BRACE_COMMANDS = setOf(
        "text", "mathrm", "mathbf", "mathit", "mathcal", "mathsf", "mathtt", "operatorname", "boldsymbol"
    )

    private val CURRENCY_PAIR_INNER_RE = Regex("""^\d+(?:[.,]\d+)?[\s,;/\-–—]*$""")
    private val PROSE_WORD_RE = Regex("""\b(?:and|or|to|for|per|from|of|in|the|is|are|was)\b""", RegexOption.IGNORE_CASE)
    private val LATEX_CMD_RE = Regex("""\\([A-Za-z]+)""")
    private val BRACED_SUB_SUP_RE = Regex("""([_^])\{([A-Za-z0-9,+\-]+)\}""")
    private val SINGLE_TOKEN_SQRT_RE = Regex("""^[A-Za-z0-9\u0391-\u03C9]{1,2}$""")

    data class InlineMathMatch(val formatted: String, val endIndex: Int)

    fun tryParseAt(text: String, start: Int): InlineMathMatch? {
        val n = text.length
        if (start >= n || text[start] != '$') return null
        if (start > 0) {
            val prev = text[start - 1]
            if (prev == '$' || prev == '\\' || prev.isLetterOrDigit() || prev == '_') return null
        }

        val isDouble = start + 1 < n && text[start + 1] == '$'
        val openLen = if (isDouble) 2 else 1
        val contentStart = start + openLen
        if (contentStart >= n) return null
        if (!isDouble && text[contentStart].isWhitespace()) return null

        val maxEnd = minOf(n, contentStart + 140)
        var closePos = -1
        var p = contentStart
        while (p < maxEnd) {
            val ch = text[p]
            if (ch == '\\' && p + 1 < n) {
                p += 2
                continue
            }
            if (ch == '\n' && p + 1 < n && text[p + 1] == '\n') return null
            if (!isDouble && ch == '\n') return null
            if (isDouble) {
                if (ch == '$' && p + 1 < n && text[p + 1] == '$') {
                    closePos = p
                    break
                }
            } else {
                if (ch == '$') {
                    closePos = p
                    break
                }
            }
            p++
        }
        if (closePos <= contentStart) return null
        if (!isDouble && text[closePos - 1].isWhitespace()) return null

        val endIndex = closePos + openLen
        if (endIndex < n) {
            val next = text[endIndex]
            if (!isDouble && (next.isLetterOrDigit() || next == '_' || next == '$')) return null
        }

        val rawInner = text.substring(contentStart, closePos)
        if (!looksLikeInlineMath(rawInner, isDouble)) return null
        val formatted = format(rawInner)
        if (formatted.isBlank()) return null
        return InlineMathMatch(formatted = formatted, endIndex = endIndex)
    }

    private fun looksLikeInlineMath(rawInner: String, isDouble: Boolean): Boolean {
        val inner = rawInner.trim()
        if (inner.isEmpty() || inner.length > 120) return false
        if (inner.contains("http://") || inner.contains("https://") || inner.contains("file://")) return false
        if (!isDouble && CURRENCY_PAIR_INNER_RE.matches(inner)) return false
        // Pure number / price like `$5$` or `$10.99$` stays untouched
        if (!isDouble && inner.all { it.isDigit() || it == '.' || it == ',' }) return false

        val hasLatexCmd = inner.contains('\\')
        val hasMathOp = inner.any { it == '=' || it == '^' || it == '_' || it == '+' || it == '<' || it == '>' || it == '|' }
        if (!isDouble && inner.contains(' ') && !hasLatexCmd && !hasMathOp) {
            if (inner.first().isDigit() || PROSE_WORD_RE.containsMatchIn(inner)) return false
        }
        // Reject shell-style `$VAR:$OTHER` or `$VAR/$OTHER` remnants when no LaTeX/math cues exist
        if (!isDouble && !hasLatexCmd && !hasMathOp && inner.endsWith(":")) return false
        val hasAlphaOrCmd = hasLatexCmd || inner.any { it.isLetter() }
        return hasAlphaOrCmd || hasMathOp
    }

    fun format(expr: String): String {
        var s = expr.replace(Regex("""\s*\n\s*"""), " ").trim()
        if (s.isEmpty()) return ""

        // 1. \frac{a}{b} -> Unicode vulgar fraction for common ratios, else a/b
        s = replaceCommandTwoArgs(s, "frac") { num, den ->
            val fNum = format(num)
            val fDen = format(den)
            COMMON_FRACTIONS["$fNum/$fDen"] ?: run {
                val nPart = if (fNum.any { it == '+' || it == '-' || it == ' ' }) "($fNum)" else fNum
                val dPart = if (fDen.any { it == '+' || it == '-' || it == ' ' || it == '/' }) "($fDen)" else fDen
                "$nPart/$dPart"
            }
        }

        // 2. \sqrt{x} -> √x or √(x)
        s = replaceCommandOneArg(s, "sqrt") { body ->
            val fb = format(body)
            if (SINGLE_TOKEN_SQRT_RE.matches(fb)) "\u221A$fb" else "\u221A($fb)"
        }

        // 3. \mathbb{R} -> ℝ
        s = replaceCommandOneArg(s, "mathbb") { body ->
            val t = body.trim()
            BLACKBOARD_BOLD[t] ?: t
        }

        // 4. \text{...}, \mathrm{...}, \mathbf{...}, etc.
        for (cmd in UNWRAP_BRACE_COMMANDS) {
            s = replaceCommandOneArg(s, cmd) { body -> body }
        }

        // 5. Common escaped punctuation / spacing commands
        s = s
            .replace("\\,", " ")
            .replace("\\;", " ")
            .replace("\\:", " ")
            .replace("\\!", "")
            .replace("\\ ", " ")
            .replace("\\{", "{")
            .replace("\\}", "}")
            .replace("\\%", "%")
            .replace("\\$", "$")

        // 6. Replace LaTeX commands (Greek letters, operators, plain math functions)
        s = LATEX_CMD_RE.replace(s) { m ->
            val name = m.groupValues[1]
            when {
                name in LATEX_COMMANDS -> LATEX_COMMANDS[name]!!
                name in PLAIN_FUNC_COMMANDS -> name
                else -> name
            }
        }

        // 7. Convert simple standalone ratios (e.g. 1/2, 1/4, 3/4) to Unicode vulgar fractions
        s = STANDALONE_FRACTION_RE.replace(s) { m ->
            COMMON_FRACTIONS[m.value] ?: m.value
        }

        // 8. Convert supported sub/superscripts to clean Unicode (with safe fallback)
        s = SUB_SUP_RE.replace(s) { m ->
            val op = m.groupValues[1]
            val body = m.groupValues[2].ifEmpty { m.groupValues[3] }
            if (op == "^") {
                toUnicodeSuperscript(body) ?: "^$body"
            } else {
                toUnicodeSubscript(body) ?: "_$body"
            }
        }

        return s.replace(Regex("""\s{2,}"""), " ").trim()
    }

    private val COMMON_FRACTIONS: Map<String, String> = mapOf(
        "1/2" to "\u00BD",
        "1/4" to "\u00BC",
        "3/4" to "\u00BE",
        "1/3" to "\u2153",
        "2/3" to "\u2154",
        "1/5" to "\u2155",
        "1/8" to "\u215B"
    )

    private val SUPERSCRIPT_MAP: Map<Char, Char> = mapOf(
        '0' to '\u2070', '1' to '\u00B9', '2' to '\u00B2', '3' to '\u00B3',
        '4' to '\u2074', '5' to '\u2075', '6' to '\u2076', '7' to '\u2077',
        '8' to '\u2078', '9' to '\u2079', '+' to '\u207A', '-' to '\u207B',
        '=' to '\u207C', '(' to '\u207D', ')' to '\u207E', 'n' to '\u207F',
        'i' to '\u2071'
    )

    private val SUBSCRIPT_MAP: Map<Char, Char> = mapOf(
        '0' to '\u2080', '1' to '\u2081', '2' to '\u2082', '3' to '\u2083',
        '4' to '\u2084', '5' to '\u2085', '6' to '\u2086', '7' to '\u2087',
        '8' to '\u2088', '9' to '\u2089', '+' to '\u208A', '-' to '\u208B',
        '=' to '\u208C', '(' to '\u208D', ')' to '\u208E', ',' to ',',
        'a' to '\u2090', 'e' to '\u2091', 'h' to '\u2095', 'i' to '\u1D62',
        'j' to '\u2C7C', 'k' to '\u2096', 'l' to '\u2097', 'm' to '\u2098',
        'n' to '\u2099', 'o' to '\u2092', 'p' to '\u209A', 'r' to '\u1D63',
        's' to '\u209B', 't' to '\u209C', 'u' to '\u1D64', 'v' to '\u1D65',
        'x' to '\u2093'
    )

    private val STANDALONE_FRACTION_RE = Regex("""(?<![A-Za-z0-9/])(?:1/2|1/4|3/4|1/3|2/3|1/5|1/8)(?![A-Za-z0-9/])""")
    private val SUB_SUP_RE = Regex("""([_^])(?:\{([A-Za-z0-9,+\-]+)\}|([A-Za-z0-9]))""")

    private fun toUnicodeSuperscript(body: String): String? {
        if (body.isEmpty()) return null
        val sb = StringBuilder(body.length)
        for (ch in body) {
            val mapped = SUPERSCRIPT_MAP[ch] ?: return null
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun toUnicodeSubscript(body: String): String? {
        if (body.isEmpty()) return null
        val sb = StringBuilder(body.length)
        for (ch in body) {
            val mapped = SUBSCRIPT_MAP[ch] ?: return null
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun readBalancedBraces(text: String, openBraceIdx: Int): Pair<String, Int>? {
        if (openBraceIdx >= text.length || text[openBraceIdx] != '{') return null
        var depth = 1
        var i = openBraceIdx + 1
        while (i < text.length && depth > 0) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (ch == '{') depth++
            else if (ch == '}') depth--
            i++
        }
        if (depth != 0) return null
        return text.substring(openBraceIdx + 1, i - 1) to i
    }

    private fun replaceCommandOneArg(input: String, command: String, transform: (String) -> String): String {
        val needle = "\\$command"
        var out = input
        var searchFrom = 0
        while (true) {
            val idx = out.indexOf(needle, searchFrom)
            if (idx < 0) break
            val afterCmd = idx + needle.length
            if (afterCmd < out.length && out[afterCmd].isLetter()) {
                searchFrom = afterCmd
                continue
            }
            var braceStart = afterCmd
            while (braceStart < out.length && out[braceStart].isWhitespace()) braceStart++
            val arg = readBalancedBraces(out, braceStart)
            if (arg == null) {
                searchFrom = afterCmd
                continue
            }
            val replacement = transform(arg.first)
            out = out.substring(0, idx) + replacement + out.substring(arg.second)
            searchFrom = idx + replacement.length
        }
        return out
    }

    private fun replaceCommandTwoArgs(input: String, command: String, transform: (String, String) -> String): String {
        val needle = "\\$command"
        var out = input
        var searchFrom = 0
        while (true) {
            val idx = out.indexOf(needle, searchFrom)
            if (idx < 0) break
            val afterCmd = idx + needle.length
            if (afterCmd < out.length && out[afterCmd].isLetter()) {
                searchFrom = afterCmd
                continue
            }
            var b1 = afterCmd
            while (b1 < out.length && out[b1].isWhitespace()) b1++
            val arg1 = readBalancedBraces(out, b1)
            if (arg1 == null) {
                searchFrom = afterCmd
                continue
            }
            var b2 = arg1.second
            while (b2 < out.length && out[b2].isWhitespace()) b2++
            val arg2 = readBalancedBraces(out, b2)
            if (arg2 == null) {
                searchFrom = afterCmd
                continue
            }
            val replacement = transform(arg1.first, arg2.first)
            out = out.substring(0, idx) + replacement + out.substring(arg2.second)
            searchFrom = idx + replacement.length
        }
        return out
    }
}

private fun findClosingDoubleAsterisk(text: String, contentStart: Int): Int {
    val n = text.length
    var i = contentStart
    while (i < n) {
        val ch = text[i]
        if (ch == '\n' && i + 1 < n && text[i + 1] == '\n') return -1
        if (ch == '\\' && i + 1 < n) {
            i += 2
            continue
        }
        if (ch == '`') {
            val closeTick = text.indexOf('`', i + 1)
            if (closeTick < 0) return -1
            i = closeTick + 1
            continue
        }
        if (ch == '[') {
            val linkEnd = findMarkdownLinkEnd(text, i)
            if (linkEnd > i) {
                i = linkEnd
                continue
            }
        }
        if (ch == '$') {
            val math = InlineMathFormatter.tryParseAt(text, i)
            if (math != null) {
                i = math.endIndex
                continue
            }
        }
        if (ch == '*' && i + 1 < n && text[i + 1] == '*' && i > contentStart) {
            return i
        }
        i++
    }
    return -1
}

private fun findClosingSingleDelimiter(text: String, contentStart: Int, delim: Char): Int {
    val n = text.length
    var i = contentStart
    while (i < n) {
        val ch = text[i]
        if (ch == '\n') return -1
        if (ch == '\\' && i + 1 < n) {
            i += 2
            continue
        }
        if (ch == '`') {
            val closeTick = text.indexOf('`', i + 1)
            if (closeTick < 0) return -1
            i = closeTick + 1
            continue
        }
        if (ch == '[') {
            val linkEnd = findMarkdownLinkEnd(text, i)
            if (linkEnd > i) {
                i = linkEnd
                continue
            }
        }
        if (ch == '$') {
            val math = InlineMathFormatter.tryParseAt(text, i)
            if (math != null) {
                i = math.endIndex
                continue
            }
        }
        if (ch == delim && i > contentStart) {
            val prev = text[i - 1]
            val next = if (i + 1 < n) text[i + 1] else '\u0000'
            val validPrev = !prev.isWhitespace() && prev != delim
            val validNext = if (delim == '_') {
                !(next.isLetterOrDigit() || next == '_')
            } else {
                next != '*'
            }
            if (validPrev && validNext) return i
        }
        i++
    }
    return -1
}

private fun scanBareUrlEnd(text: String, start: Int): Int {
    val n = text.length
    var p = start
    var parenDepth = 0
    while (p < n) {
        val ch = text[p]
        if (ch.isWhitespace() || ch == '<' || ch == '>' || ch == '[' || ch == ']' || ch == '"') break
        if (ch == '(') {
            parenDepth++
        } else if (ch == ')') {
            if (parenDepth == 0) break
            parenDepth--
        }
        p++
    }
    return p
}

fun buildInlineStyled(
    text: String,
    isDark: Boolean,
    defaultColor: Color,
    accentColor: Color = if (isDark) Color(0xFF4F8BFF) else Color(0xFF2563EB),
    baseWeight: FontWeight = FontWeight.Normal
): AnnotatedString {
    val inlineCodeBg = if (isDark) Color(0xFF171E2E) else Color(0xFFE9EFF8)
    val inlineCodeFg = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
    val boldDefaultColor = if (isDark) Color.White else Color(0xFF0F172A)
    val italicDefaultColor = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)

    fun AnnotatedString.Builder.appendPlain(
        s: String,
        segColor: Color,
        segWeight: FontWeight,
        segStyle: FontStyle?,
        segDecoration: TextDecoration?
    ) {
        if (s.isEmpty()) return
        val startIdx = length
        append(s)
        addStyle(
            SpanStyle(
                color = segColor,
                fontWeight = segWeight,
                fontStyle = segStyle,
                textDecoration = segDecoration
            ),
            startIdx,
            length
        )
    }

    fun AnnotatedString.Builder.appendStyledSegments(
        segment: String,
        segColor: Color,
        segWeight: FontWeight,
        segStyle: FontStyle?,
        segDecoration: TextDecoration?,
        insideLink: Boolean,
        depth: Int
    ) {
        if (depth > 4 || segment.isEmpty()) {
            appendPlain(segment, segColor, segWeight, segStyle, segDecoration)
            return
        }
        val n = segment.length
        val plainBuf = StringBuilder()
        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                appendPlain(plainBuf.toString(), segColor, segWeight, segStyle, segDecoration)
                plainBuf.clear()
            }
        }

        var i = 0
        while (i < n) {
            val ch = segment[i]

            // 1. Inline code (`...`) — literal monospace, never parses links/math/italics inside
            if (ch == '`') {
                val closeTick = segment.indexOf('`', i + 1)
                if (closeTick > i + 1 && !segment.substring(i + 1, closeTick).contains('\n')) {
                    flushPlain()
                    val inner = segment.substring(i + 1, closeTick)
                    val s = length
                    append(" $inner ")
                    addStyle(
                        SpanStyle(
                            color = if (insideLink) accentColor else inlineCodeFg,
                            background = inlineCodeBg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal,
                            textDecoration = segDecoration
                        ),
                        s,
                        length
                    )
                    i = closeTick + 1
                    continue
                }
            }

            // 2. Markdown link [label](url) — balanced brackets/parens, nested formatting in label
            if (!insideLink && ch == '[') {
                val link = parseMarkdownLinkAt(segment, i)
                if (link != null) {
                    flushPlain()
                    if (link.target.startsWith("https://") || link.target.startsWith("http://")) {
                        val safeUrl = ExternalUrlPolicy.sanitize(link.target)
                        if (safeUrl != null) {
                            val displayLabel = link.label.ifBlank { ExternalUrlPolicy.host(safeUrl) ?: safeUrl }
                            val linkWeight = if (segWeight == FontWeight.SemiBold || segWeight == FontWeight.Bold) {
                                segWeight
                            } else {
                                FontWeight.Medium
                            }
                            pushStringAnnotation(tag = "URL_LINK", annotation = safeUrl)
                            appendStyledSegments(
                                segment = displayLabel,
                                segColor = accentColor,
                                segWeight = linkWeight,
                                segStyle = segStyle,
                                segDecoration = TextDecoration.Underline,
                                insideLink = true,
                                depth = depth + 1
                            )
                            pop()
                        } else {
                            appendPlain(link.label.ifBlank { link.target }, segColor, segWeight, segStyle, segDecoration)
                        }
                    } else {
                        // file:// link
                        val cleanPath = MarkdownParser.sanitizeDisplayPath(link.target)
                        val displayName = MarkdownParser.extractFileNameOnly(link.label.ifBlank { cleanPath })
                        pushStringAnnotation(tag = "FILE_LINK", annotation = cleanPath)
                        val s = length
                        append(displayName)
                        addStyle(
                            SpanStyle(
                                color = accentColor,
                                background = inlineCodeBg.copy(alpha = 0.65f),
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.5.sp
                            ),
                            s,
                            length
                        )
                        pop()
                    }
                    i = link.endIndex
                    continue
                }
            }

            // 3. Bare http://, https://, file:// URLs
            if (!insideLink && (ch == 'h' || ch == 'f')) {
                val prevOk = i == 0 || !segment[i - 1].isLetterOrDigit()
                if (prevOk && (segment.startsWith("https://", i) || segment.startsWith("http://", i))) {
                    val urlEnd = scanBareUrlEnd(segment, i)
                    val token = segment.substring(i, urlEnd)
                    val trimmedUrl = token.trimEnd('.', ',', ';', ':', '!', '?')
                    val safeUrl = ExternalUrlPolicy.sanitize(trimmedUrl)
                    if (safeUrl != null) {
                        flushPlain()
                        val trailingPunct = token.removePrefix(trimmedUrl)
                        pushStringAnnotation(tag = "URL_LINK", annotation = safeUrl)
                        val linkWeight = if (segWeight == FontWeight.SemiBold || segWeight == FontWeight.Bold) {
                            segWeight
                        } else {
                            FontWeight.Medium
                        }
                        appendPlain(trimmedUrl, accentColor, linkWeight, segStyle, TextDecoration.Underline)
                        pop()
                        if (trailingPunct.isNotEmpty()) {
                            appendPlain(trailingPunct, segColor, segWeight, segStyle, segDecoration)
                        }
                        i = urlEnd
                        continue
                    }
                } else if (prevOk && segment.startsWith("file://", i)) {
                    val urlEnd = scanBareUrlEnd(segment, i)
                    val token = segment.substring(i, urlEnd)
                    flushPlain()
                    val cleanPath = MarkdownParser.sanitizeDisplayPath(token)
                    val displayName = MarkdownParser.extractFileNameOnly(cleanPath)
                    pushStringAnnotation(tag = "FILE_LINK", annotation = cleanPath)
                    val s = length
                    append(displayName)
                    addStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Medium), s, length)
                    pop()
                    i = urlEnd
                    continue
                }
            }

            // 4. Inline LaTeX math ($GL_n$, $\lambda = 1/4$, $$...$$) — never touches prices or shell vars
            if (ch == '$') {
                val math = InlineMathFormatter.tryParseAt(segment, i)
                if (math != null) {
                    flushPlain()
                    appendPlain(math.formatted, segColor, segWeight, segStyle, segDecoration)
                    i = math.endIndex
                    continue
                }
            }

            // 5. Bold **...** (handles nested links containing * or _ inside URLs)
            if (ch == '*' && i + 1 < n && segment[i + 1] == '*') {
                val closeBold = findClosingDoubleAsterisk(segment, i + 2)
                if (closeBold > i + 2) {
                    flushPlain()
                    val inner = segment.substring(i + 2, closeBold)
                    val nextColor = if (insideLink) segColor else boldDefaultColor
                    appendStyledSegments(
                        segment = inner,
                        segColor = nextColor,
                        segWeight = FontWeight.SemiBold,
                        segStyle = segStyle,
                        segDecoration = segDecoration,
                        insideLink = insideLink,
                        depth = depth + 1
                    )
                    i = closeBold + 2
                    continue
                }
            }

            // 6. Italic *...*
            if (ch == '*' && (i + 1 < n && !segment[i + 1].isWhitespace() && segment[i + 1] != '*')) {
                val prevNotStar = i == 0 || segment[i - 1] != '*'
                if (prevNotStar) {
                    val closeItalic = findClosingSingleDelimiter(segment, i + 1, '*')
                    if (closeItalic > i + 1) {
                        flushPlain()
                        val inner = segment.substring(i + 1, closeItalic)
                        val nextColor = if (insideLink) segColor else italicDefaultColor
                        appendStyledSegments(
                            segment = inner,
                            segColor = nextColor,
                            segWeight = segWeight,
                            segStyle = FontStyle.Italic,
                            segDecoration = segDecoration,
                            insideLink = insideLink,
                            depth = depth + 1
                        )
                        i = closeItalic + 1
                        continue
                    }
                }
            }

            // 7. Italic _..._ (strict word-boundary guard keeps snake_case_var & GL_n literal)
            if (ch == '_' && (i + 1 < n && !segment[i + 1].isWhitespace() && segment[i + 1] != '_')) {
                val prevOk = i == 0 || !(segment[i - 1].isLetterOrDigit() || segment[i - 1] == '_')
                if (prevOk) {
                    val closeUnder = findClosingSingleDelimiter(segment, i + 1, '_')
                    if (closeUnder > i + 1) {
                        flushPlain()
                        val inner = segment.substring(i + 1, closeUnder)
                        val nextColor = if (insideLink) segColor else italicDefaultColor
                        appendStyledSegments(
                            segment = inner,
                            segColor = nextColor,
                            segWeight = segWeight,
                            segStyle = FontStyle.Italic,
                            segDecoration = segDecoration,
                            insideLink = insideLink,
                            depth = depth + 1
                        )
                        i = closeUnder + 1
                        continue
                    }
                }
            }

            plainBuf.append(ch)
            i++
        }
        flushPlain()
    }

    return buildAnnotatedString {
        appendStyledSegments(
            segment = text,
            segColor = defaultColor,
            segWeight = baseWeight,
            segStyle = null,
            segDecoration = null,
            insideLink = false,
            depth = 0
        )
    }
}
