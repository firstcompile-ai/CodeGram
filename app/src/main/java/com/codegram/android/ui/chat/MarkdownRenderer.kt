package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
            if (trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""^\|?[\s:|-]+\|[\s:|-]*$"""))) {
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
            val headingMatch = Regex("""^(#{1,6})\s+(.+)$""").find(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val headingText = headingMatch.groupValues[2].trim()
                blocks += MarkdownBlock.Heading(level, headingText)
                i++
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

            // Bullets (supports nesting)
            val bulletMatch = Regex("""^(\s*)[-*]\s+(.+)$""").find(line)
            if (bulletMatch != null) {
                val indent = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                blocks += MarkdownBlock.BulletItem(bulletMatch.groupValues[2].trim(), indent)
                i++; continue
            }

            // Numbered list
            val numMatch = Regex("""^\s*(\d+)\.\s+(.+)$""").find(line)
            if (numMatch != null) {
                blocks += MarkdownBlock.NumberedItem(numMatch.groupValues[1], numMatch.groupValues[2].trim())
                i++; continue
            }

            // Paragraph
            val para = mutableListOf<String>()
            while (i < lines.size) {
                val ln = lines[i]
                val t = ln.trim()
                if (t.isEmpty() || t.startsWith("```") ||
                    Regex("""^#{1,6}\s+""").containsMatchIn(t) || t.startsWith(">") ||
                    Regex("""^(\s*)[-*]\s+""").containsMatchIn(ln) ||
                    Regex("""^\s*\d+\.\s+""").containsMatchIn(ln)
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

object SyntaxHighlighter {
    private val keywords = setOf(
        // Kotlin / Java / Gradle / Groovy
        "fun", "val", "var", "class", "object", "interface", "enum", "data", "sealed",
        "if", "else", "when", "for", "while", "return", "import", "package", "try", "catch",
        "finally", "throw", "true", "false", "null", "override", "private", "public", "internal",
        "protected", "suspend", "companion", "lateinit", "by", "this", "super", "in", "is", "as",
        "void", "static", "final", "new", "extends", "implements", "plugins", "android",
        "dependencies", "implementation", "testImplementation", "buildTypes", "defaultConfig", "def",
        // Python
        "from", "elif", "pass", "lambda", "with", "yield", "and", "or", "not", "None", "True", "False",
        // JS / TS
        "async", "await", "const", "let", "function", "export", "default", "switch", "case", "break",
        "type", "struct", "fn", "pub", "mut", "impl", "typeof", "undefined",
        // SQL
        "SELECT", "FROM", "WHERE", "CREATE", "TABLE", "INSERT", "UPDATE", "DELETE",
        // Bash
        "echo", "fi", "then", "done", "do", "set", "elif", "esac", "local", "exit", "if"
    )
    private val codeTokenRegex = Regex(
        """(//[^\n]*|/\*[\s\S]*?\*/|#[^\n]*)|("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|`(?:[^`\\]|\\.)*`)|\b([0-9]+(?:\.[0-9]+)?)\b|\b([A-Za-z_][A-Za-z0-9_]*)\b"""
    )
    private val markupTokenRegex = Regex(
        """(<!--[\s\S]*?-->)|(</?[A-Za-z0-9:_-]+|/?>)|(\b[A-Za-z0-9:_-]+(?=\s*=))|("[^"]*"|'[^']*')"""
    )
    private val jsonTokenRegex = Regex(
        """("(?:[^"\\]|\\.)*")(\s*:)?|\b(true|false|null)\b|\b(-?[0-9]+(?:\.[0-9]+)?)\b"""
    )
    private val cssTokenRegex = Regex(
        """(/\*[\s\S]*?\*/)|([.#][A-Za-z_-][A-Za-z0-9_-]*)|([a-z-]+(?=\s*:))|(#[0-9a-fA-F]{3,8}\b)|("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*')|\b([0-9]+(?:\.[0-9]+)?(?:px|em|rem|%|vh|vw|s|ms)?)\b"""
    )

    fun highlight(code: String, language: String, isDark: Boolean): AnnotatedString {
        val lang = language.lowercase().trim()
        val defaultColor = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1F2937)
        val kwColor = if (isDark) Color(0xFF7AA2F7) else Color(0xFF1D4ED8)
        val strColor = if (isDark) Color(0xFF9ECE6A) else Color(0xFF15803D)
        val commentColor = if (isDark) Color(0xFF6B7280) else Color(0xFF6B7280)
        val numColor = if (isDark) Color(0xFFE0AF68) else Color(0xFFB45309)
        val typeColor = if (isDark) Color(0xFF7DCFFF) else Color(0xFF0369A1)
        val attrColor = if (isDark) Color(0xFFBB9AF7) else Color(0xFF6D28D9)

        if (lang in setOf("xml", "html", "htm", "svg")) {
            return buildAnnotatedString {
                var cursor = 0
                for (m in markupTokenRegex.findAll(code)) {
                    if (m.range.first > cursor) {
                        val s = length; append(code.substring(cursor, m.range.first))
                        addStyle(SpanStyle(color = defaultColor), s, length)
                    }
                    val s = length; append(m.value)
                    val col = when {
                        m.groups[1] != null -> commentColor
                        m.groups[2] != null -> kwColor
                        m.groups[3] != null -> attrColor
                        else -> strColor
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

        if (lang == "json") {
            return buildAnnotatedString {
                var cursor = 0
                for (m in jsonTokenRegex.findAll(code)) {
                    if (m.range.first > cursor) {
                        val s = length; append(code.substring(cursor, m.range.first))
                        addStyle(SpanStyle(color = defaultColor), s, length)
                    }
                    val keyOrStr = m.groups[1]?.value
                    val colon = m.groups[2]?.value
                    if (keyOrStr != null) {
                        val s = length; append(keyOrStr)
                        addStyle(SpanStyle(color = if (colon != null) typeColor else strColor), s, length)
                        if (colon != null) {
                            val cs = length; append(colon)
                            addStyle(SpanStyle(color = defaultColor), cs, length)
                        }
                    } else {
                        val s = length; append(m.value)
                        addStyle(SpanStyle(color = if (m.groups[3] != null) kwColor else numColor), s, length)
                    }
                    cursor = m.range.last + 1
                }
                if (cursor < code.length) {
                    val s = length; append(code.substring(cursor))
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
            }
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

        val hashIsComment = lang in setOf("py", "python", "sh", "bash", "zsh", "yml", "yaml", "toml", "properties", "env", "conf")
        return buildAnnotatedString {
            var cursor = 0
            for (match in codeTokenRegex.findAll(code)) {
                val start = match.range.first
                if (start > cursor) {
                    val seg = code.substring(cursor, start)
                    val s = length
                    append(seg)
                    addStyle(SpanStyle(color = defaultColor), s, length)
                }
                val comment = match.groups[1]?.value
                val str = match.groups[2]?.value
                val num = match.groups[3]?.value
                val ident = match.groups[4]?.value
                val s = length
                val text = match.value
                append(text)
                val color = when {
                    comment != null -> if (comment.startsWith("#") && !hashIsComment && lang !in setOf("text", "")) defaultColor else commentColor
                    str != null -> strColor
                    num != null -> numColor
                    ident != null && ident in keywords -> kwColor
                    ident != null && ident.first().isUpperCase() && ident.length > 1 -> typeColor
                    else -> defaultColor
                }
                addStyle(
                    SpanStyle(
                        color = color,
                        fontWeight = if (ident != null && ident in keywords) FontWeight.Medium else FontWeight.Normal
                    ),
                    s,
                    length
                )
                cursor = match.range.last + 1
            }
            if (cursor < code.length) {
                val s = length
                append(code.substring(cursor))
                addStyle(SpanStyle(color = defaultColor), s, length)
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

@Composable
fun RichMarkdownView(
    text: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    onOpenFile: (String) -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val blocks = remember(text) { MarkdownParser.parseBlocks(text) }
    val primaryColor = if (c.isDark) Color(0xFFE6EAF2) else Color(0xFF1A202C)
    val secondaryColor = if (c.isDark) Color(0xFF94A3B8) else Color(0xFF475569)
    val accentColor = c.accent
    val tableBg = if (c.isDark) Color(0xFF0D1017) else Color(0xFFF8FAFC)
    val tableHeaderBg = if (c.isDark) Color(0xFF141925) else Color(0xFFEEF2F7)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val (size, weight) = when (block.level) {
                        1 -> 19.sp to FontWeight.SemiBold
                        2 -> 17.5.sp to FontWeight.SemiBold
                        3 -> 16.sp to FontWeight.SemiBold
                        4 -> 15.sp to FontWeight.Bold
                        5 -> 14.sp to FontWeight.Bold
                        else -> 13.sp to FontWeight.Bold
                    }
                    InlineLinkedText(
                        raw = block.text,
                        isDark = c.isDark,
                        defaultColor = primaryColor,
                        accentColor = accentColor,
                        fontSize = size,
                        lineHeight = size * 1.32f,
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
                                if (c.isDark) Color(0xFF111622) else Color(0xFFF1F5FB),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(vertical = 8.dp, horizontal = 10.dp)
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
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile
                        )
                    }
                }
                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier.padding(start = (block.indentLevel * 14 + 4).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "-",
                            color = accentColor,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        InlineLinkedText(
                            raw = block.text,
                            isDark = c.isDark,
                            defaultColor = primaryColor,
                            accentColor = accentColor,
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier.padding(start = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${block.number}.",
                            color = accentColor,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        InlineLinkedText(
                            raw = block.text,
                            isDark = c.isDark,
                            defaultColor = primaryColor,
                            accentColor = accentColor,
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Normal,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownBlock.TableBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, c.border, RoundedCornerShape(10.dp))
                            .horizontalScroll(rememberScrollState())
                            .background(tableBg)
                    ) {
                        Row(modifier = Modifier.background(tableHeaderBg)) {
                            block.headers.forEach { header ->
                                Text(
                                    text = header,
                                    color = primaryColor,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).width(124.dp)
                                )
                            }
                        }
                        block.rows.forEach { row ->
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                            Row {
                                row.forEach { cell ->
                                    InlineLinkedText(
                                        raw = cell,
                                        isDark = c.isDark,
                                        defaultColor = secondaryColor,
                                        accentColor = accentColor,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Normal,
                                        onOpenFile = onOpenFile,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp).width(124.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                is MarkdownBlock.Paragraph -> {
                    InlineLinkedText(
                        raw = block.text,
                        isDark = c.isDark,
                        defaultColor = primaryColor,
                        accentColor = accentColor,
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp,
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
            styled.getStringAnnotations(tag = "FILE_LINK", start = offset, end = offset)
                .firstOrNull()?.let { ann ->
                    onOpenFile(ann.item)
                }
        }
    )
}

@Composable
private fun FencedCodeBlockCard(language: String, code: String) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    val highlighted = remember(code, language, c.isDark) {
        SyntaxHighlighter.highlight(code, language, c.isDark)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (c.isDark) Color(0xFF0D1017) else Color(0xFFF6F8FA),
        border = BorderStroke(1.dp, if (c.isDark) Color(0xFF1F2636) else c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF141925) else Color(0xFFEBEEF3))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = com.codegram.android.data.ChatCopyButtonPolicy.formatBlockHeaderLabel(language),
                        color = if (c.isDark) Color(0xFF9BA3B4) else Color(0xFF5F6368),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp
                    )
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
                                    copied = true
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(
                                resId = if (isCopied) R.drawable.ic_check else R.drawable.ic_copy,
                                contentDescription = "Copy code",
                                size = 14.dp,
                                tint = if (isCopied) c.success else c.textMuted
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (isCopied) "Copied" else "Copy",
                                color = if (isCopied) c.success else c.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (c.isDark) Color(0xFF1F2636) else c.border)
            )
            Text(
                text = highlighted,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            )
        }
    }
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
    // Matches Markdown file links [Label](file:///...), bare file:/// URLs, `code`, **bold**, *italic*, and _italic_
    val regex = Regex("""(\[[^\]]+\]\(file://[^)\s]+\)|file://[^\s<>()\[\]]+|`[^`\n]+`|\*\*[^*\n]+\*\*|(?<!\*)\*(?!\s|\*)([^*\n]+?)(?<!\s|\*)\*(?!\*)|(?<![A-Za-z0-9_])_(?!\s|_)([^_\n]+?)(?<!\s|_)_(?![A-Za-z0-9_]))""")

    return buildAnnotatedString {
        var cursor = 0
        for (match in regex.findAll(text)) {
            if (match.range.first > cursor) {
                val s = length
                append(text.substring(cursor, match.range.first))
                addStyle(SpanStyle(color = defaultColor, fontWeight = baseWeight), s, length)
            }
            val token = match.value
            when {
                token.startsWith("[") && token.contains("](file://") -> {
                    val labelRaw = token.substringAfter("[").substringBefore("](")
                    val targetRaw = token.substringAfter("](").removeSuffix(")")
                    val cleanPath = MarkdownParser.sanitizeDisplayPath(targetRaw)
                    val displayName = MarkdownParser.extractFileNameOnly(labelRaw.ifBlank { cleanPath })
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
                token.startsWith("file://") -> {
                    val cleanPath = MarkdownParser.sanitizeDisplayPath(token)
                    val displayName = MarkdownParser.extractFileNameOnly(cleanPath)
                    pushStringAnnotation(tag = "FILE_LINK", annotation = cleanPath)
                    val s = length
                    append(displayName)
                    addStyle(
                        SpanStyle(
                            color = accentColor,
                            fontWeight = FontWeight.Medium
                        ),
                        s,
                        length
                    )
                    pop()
                }
                token.startsWith("`") -> {
                    val inner = token.removeSurrounding("`")
                    val s = length
                    append(" $inner ")
                    addStyle(
                        SpanStyle(
                            color = inlineCodeFg,
                            background = inlineCodeBg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        s,
                        length
                    )
                }
                token.startsWith("**") -> {
                    val inner = token.removeSurrounding("**")
                    val s = length
                    append(inner)
                    addStyle(SpanStyle(color = defaultColor, fontWeight = FontWeight.SemiBold), s, length)
                }
                token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                    val inner = token.removeSurrounding("*")
                    val s = length
                    append(inner)
                    addStyle(SpanStyle(color = defaultColor, fontWeight = baseWeight, fontStyle = FontStyle.Italic), s, length)
                }
                token.startsWith("_") && token.endsWith("_") && token.length > 2 -> {
                    val inner = token.removeSurrounding("_")
                    val s = length
                    append(inner)
                    addStyle(SpanStyle(color = defaultColor, fontWeight = baseWeight, fontStyle = FontStyle.Italic), s, length)
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            val s = length
            append(text.substring(cursor))
            addStyle(SpanStyle(color = defaultColor, fontWeight = baseWeight), s, length)
        }
    }
}
