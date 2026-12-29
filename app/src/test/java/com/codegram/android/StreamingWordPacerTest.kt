package com.codegram.android

import com.codegram.android.data.RevealUnitKind
import com.codegram.android.data.StreamRevealMode
import com.codegram.android.data.StreamingMemoryMarkerFilter
import com.codegram.android.data.StreamingTitleMarkerFilter
import com.codegram.android.data.StreamingWordPacer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StreamingWordPacerTest {

    private fun resolveSource(relPath: String): File {
        val candidates = listOf(
            File("src/main/$relPath"),
            File("app/src/main/$relPath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Source file not found: $relPath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun splitUnits_preservesExactText_handlesHeadingsInlineCodeFencesAndTables() {
        val sample = """
            # Quick Setup Guide
            Use `npm install` and run the app.

            ```kotlin
            fun greet() = "hi"
            println(greet())
            ```

            | Option | Value |
            | --- | --- |
            | Fast | Yes |
        """.trimIndent()

        val units = StreamingWordPacer.splitUnits(sample)
        val reconstructed = units.joinToString("") { sample.substring(it.startOffset, it.endOffset) }
        assertEquals(sample, reconstructed)

        // Verify contiguous non-overlapping offsets
        var cursor = 0
        units.forEach { u ->
            assertEquals(cursor, u.startOffset)
            assertTrue(u.endOffset > u.startOffset)
            cursor = u.endOffset
        }
        assertEquals(sample.length, cursor)

        // Headings get HEADING_WORD cadence (68ms)
        val headingUnits = units.filter { it.kind == RevealUnitKind.HEADING_WORD }
        assertTrue(headingUnits.isNotEmpty())
        assertEquals(68L, StreamingWordPacer.baseDelayMs(RevealUnitKind.HEADING_WORD))

        // Inline code stays atomic
        val inlineCode = units.filter { it.kind == RevealUnitKind.INLINE_CODE }
        assertEquals(1, inlineCode.size)
        assertTrue(sample.substring(inlineCode[0].startOffset, inlineCode[0].endOffset).contains("`npm install`"))

        // Fenced code lines stay whole lines (no flicker)
        val codeLines = units.filter { it.kind == RevealUnitKind.CODE_BLOCK_LINE }
        assertEquals(4, codeLines.size)

        // Table rows stay whole rows
        val tableRows = units.filter { it.kind == RevealUnitKind.TABLE_ROW }
        assertEquals(3, tableRows.size)

        // Reference normal word & line break cadences
        assertEquals(30L, StreamingWordPacer.baseDelayMs(RevealUnitKind.WORD))
        assertEquals(42L, StreamingWordPacer.baseDelayMs(RevealUnitKind.LINE_BREAK))
    }

    @Test
    fun splitUnits_preservesDevanagariHindiCombiningMarksAndGraphemes() {
        val hindi = "नमस्ते कोडग्राम! ऑथेंटिकेशन सेटअप पूरा हुआ और परीक्षण सफल रहा।"
        val units = StreamingWordPacer.splitUnits(hindi)
        val rebuilt = units.joinToString("") { hindi.substring(it.startOffset, it.endOffset) }
        assertEquals(hindi, rebuilt)

        // Every unit must start and end on a clean word/grapheme boundary — never splitting matras/virama
        units.forEach { u ->
            assertEquals(u.endOffset, StreamingWordPacer.clampToGraphemeBoundary(hindi, u.endOffset))
            val slice = hindi.substring(u.startOffset, u.endOffset)
            val trimmed = slice.trim()
            if (trimmed.isNotEmpty()) {
                val firstCp = trimmed.codePointAt(0)
                val firstType = Character.getType(firstCp)
                assertFalse(
                    "Unit started with dangling combining mark: '$slice'",
                    firstType == Character.NON_SPACING_MARK.toInt() ||
                        firstType == Character.COMBINING_SPACING_MARK.toInt()
                )
            }
        }
    }

    @Test
    fun adaptiveCatchUp_acceleratesOnGiantBurstAndDrainsFastOnTurnDone() {
        val normal = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 5, isDrainingOnDone = false)
        assertEquals(30L, normal.delayMs)
        assertEquals(1, normal.batchCount)

        val medium = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 20, isDrainingOnDone = false)
        assertTrue(medium.delayMs < 30L)
        assertEquals(1, medium.batchCount)

        val large = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 50, isDrainingOnDone = false)
        assertTrue(large.delayMs <= 15L)
        assertTrue(large.batchCount >= 2)

        val giant = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 200, isDrainingOnDone = false)
        assertTrue(giant.delayMs <= 12L)
        assertTrue(giant.batchCount >= 5)

        val draining = StreamingWordPacer.pacingFor(RevealUnitKind.HEADING_WORD, remainingUnits = 30, isDrainingOnDone = true)
        assertTrue(draining.delayMs <= 16L)
        assertTrue(draining.batchCount >= 3)
    }

    @Test
    fun revealMode_neverReanimatesHistory_freezesOnStop_flushesOnDone_respectsReduceMotion() {
        // History / persisted / rotated / thread-switched message: NEVER animate
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = false,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        // Old stopped/error chat opened from SQLite: show full saved text immediately
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = false,
                wasStoppedOrErrored = true,
                reduceMotion = false,
                hasBacklog = false
            )
        )
        // Active live streaming
        assertEquals(
            StreamRevealMode.LIVE_PROGRESSIVE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = true,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        // Stop / Cancel / Error mid-stream: freeze immediately (zero ghost text)
        assertEquals(
            StreamRevealMode.FROZEN_ON_STOP,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = true,
                wasStoppedOrErrored = true,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        // Clean completion with remaining tail: smooth drain
        assertEquals(
            StreamRevealMode.DRAIN_ON_DONE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        // Reduce Animations ON (ANIMATOR_DURATION_SCALE == 0f): immediate static output
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = true,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = true,
                hasBacklog = true
            )
        )

        // Mid-turn resume guard: long already-streaming reply seeds to end instead of replaying from 0
        val shortText = "Hello world"
        val shortUnits = StreamingWordPacer.splitUnits(shortText)
        assertEquals(0, StreamingWordPacer.initialRevealedUnitCount(shortText, isStreaming = true, shortUnits))

        val longText = "Existing paragraph already streamed while viewing another thread. ".repeat(3)
        val longUnits = StreamingWordPacer.splitUnits(longText)
        assertEquals(longUnits.size, StreamingWordPacer.initialRevealedUnitCount(longText, isStreaming = true, longUnits))
        assertEquals(shortUnits.size, StreamingWordPacer.initialRevealedUnitCount(shortText, isStreaming = false, shortUnits))
    }

    @Test
    fun markerFilters_passNormalProseAndAngleBracketsImmediatelyWithoutBuffering() {
        val capturedMemory = mutableListOf<String>()
        val capturedTitles = mutableListOf<String>()
        val memFilter = StreamingMemoryMarkerFilter { capturedMemory += it }
        val titleFilter = StreamingTitleMarkerFilter { capturedTitles += it }

        val chunk1 = "First sentence with a < b comparison. "
        val chunk2 = "Use <AuthProvider> inside Compose.\nSecond paragraph."
        val out1 = titleFilter.feed(memFilter.feed(chunk1))
        val out2 = titleFilter.feed(memFilter.feed(chunk2))
        assertEquals(chunk1, out1)
        assertEquals(chunk2, out2)
        assertEquals("", memFilter.finish() + titleFilter.finish())
        assertTrue(capturedMemory.isEmpty())
        assertTrue(capturedTitles.isEmpty())
    }

    @Test
    fun upstreamPythonAndUiWiring_useUnbufferedReadlineAndLiveStreamingBlock() {
        val acpPy = resolveSource("assets/runtime/agy_acp_client.py").readText()
        assertTrue(acpPy.contains("raw = proc.stdout.readline()"))
        assertFalse(acpPy.contains("for raw in proc.stdout:"))

        val runnerPy = resolveSource("assets/runtime/agent_stdio_runner.py").readText()
        assertTrue(runnerPy.contains("line = proc.stdout.readline()"))
        assertFalse(runnerPy.contains("for line in proc.stdout:"))

        val chatSrc = resolveSource("java/com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("LiveStreamingMarkdownBlock("))
        assertTrue(chatSrc.contains("liveRevealedCharCount"))
        assertFalse(chatSrc.contains("moveTaskToBack("))

        val mdSrc = resolveSource("java/com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertTrue(mdSrc.contains("CubicBezierEasing(0.22f, 1f, 0.36f, 1f)"))
        assertTrue(mdSrc.contains("withFrameNanos"))
    }
}
